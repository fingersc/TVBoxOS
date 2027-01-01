package com.github.tvbox.osc.server;

import android.os.SystemClock;

import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.util.M3u8PrefetchPlan;
import com.github.tvbox.osc.util.OkGoHelper;
import com.github.tvbox.osc.util.PrefetchController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.orhanobut.hawk.Hawk;

import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * A′ 方案核心：本地分片代理 + 跨切片滚动预取。
 *
 * <p>工作方式：</p>
 * <ol>
 *   <li>播放开始解析 m3u8 时，{@link #prepare} 把切片行改写成本地
 *       {@code /seg?sk=<sessionKey>&i=<序号>}（见 {@link M3u8PrefetchPlan}）；</li>
 *   <li>播放器请求某一 {@code /seg} 时：该片已下载完 ⇒ 直接回整片；正在下载 ⇒
 *       <b>边下边发</b>（chunked，首字节到就返回）；没下 ⇒ 最多等
 *       {@link #FIRST_BYTE_WAIT_FIRST_MS}（起播后为 {@link #FIRST_BYTE_WAIT_AFTER_MS}）
 *       拿首字节，拿不到就 302 回源。
 *       窗口宽度由 {@link PrefetchController} 自适应；</li>
 *   <li>任何异常/超时/不支持 → {@link SegResult#redirect} 让播放器 302 回源，等同于旧行为，
 *       绝不让「加速」成为新的故障点。</li>
 * </ol>
 */
public final class PrefetchManager {

    /** 单设备同时在飞的切片上限（r235：8→10，二档 7 路预取 + 头片 + 余量）。 */
    public static final int MAX_GLOBAL_INFLIGHT = 10;
    /** 单 host 同时在飞的切片上限（r235：6→8，二档预取 7 路 + 头片 1）。 */
    public static final int MAX_PER_HOST = 8;
    /** 每个播放会话的切片缓存上限（字节）。 */
    public static final long SESSION_MEMORY_BUDGET = 16L * 1024 * 1024;
    /**
     * r201：预取缓冲（播放头之前的就绪切片）允许占用的字节上限。
     *
     * <p>与会话总预算分开：总预算里还要给「正在下/正在发的那一片」留位置。</p>
     *
     * <p>r202：8MB → 12MB。取舍是「复用优先」——多留几片，回跳/切播放器时能直接命中，
     * 不必重新向源站要（实测一次 Exo→IJK 切换白重下了约 61MB）。会话总预算仍是
     * {@link #SESSION_MEMORY_BUDGET} 16MB 的硬顶，这里只是把「预取可占的部分」放宽。</p>
     */
    private static final long PREFETCH_MEM_BUDGET = 12L * 1024 * 1024;

    /**
     * r202：预取并发上限（与自适应窗口 W <b>解耦</b>）。
     *
     * <p>W 的语义是「开几条连接才喂得饱码率」，源站越快 W 越小（实测常掉到 1）。
     * 但预取要的是「把深度尽快铺满」，用 W 当并发会让深度只能一片一片串行推进：
     * 深度 4 片 × 每片 3s 下载 = 12s 才能铺满，期间播放头早就把缓冲吃掉了。
     * 所以预取并发单独给一个值，只受 {@link #MAX_PER_HOST}（要给播放头留一个名额）
     * 与近期错误情况约束。</p>
     */
    private static final int PREFETCH_CONCURRENCY = 3;
    /** 单个切片下落上限（防御异常大文件）。 */
    private static final int MAX_SEGMENT_BYTES = 4 * 1024 * 1024;

    private static final int MAX_SESSIONS = 2;
    /**
     * r225-B4：首字节等待上限（分档）。
     *
     * <p>原实现一刀切 1500ms。实测（22:33 / 22:56 / 23:16 三轮真机）：
     * 能下的会话 {@code waitAvg=117ms / waitMax=1247ms / served%=100}——首字节早就在；
     * 而拿不到的会话 {@code waitAvg=1501ms / dl=0/0}，那 1.5s 是纯损失。
     * 所以<b>只下调"已在播之后"那一档</b>（1500→800ms），首片保持 1500ms 不动：
     * 首片调大只会把"死源"的等待拉长，反而更晚 302 回源。</p>
     */
    private static final long FIRST_BYTE_WAIT_FIRST_MS = 1500;
    /**
     * r225-B4 已回退（2026-11-15 23:35 日志实证）：起播后从 1500 降到 800 **会制造卡顿**。
     * 该轮 4 次「起播后卡顿」（3507 / 2149 / 2258 / 4935ms）**全部**紧跟在一次
     * {@code d=redir wait=80x} 之后 —— 800ms 一到就把播放器踢回源站，此后它只能自己
     * 串行下载，慢源因此更慢，缓冲吃穿即卡；而 cold=1（1500ms 档）的会话一次都没卡。
     * 故两档统一回 1500。
     */
    private static final long FIRST_BYTE_WAIT_AFTER_MS = 1500;
    /**
     * ★ r234：慢源自适应（依据 1549 日志：非高峰也有慢站，如 ad1116 的 ffm3u8 线
     * {@code dlKBps=69 @inflight=3 cap=3 errs=0}，单连接约 23KB/s；内容码率 1306kbps
     * 需 ~163KB/s，3 路喂不饱，8.6s 卡顿；且 wait=1500ms 边界常被触发 → 302 回源变单连接）。
     *
     * <p>信号（连续累计，见到快分片清零）：</p>
     * <ul>
     *   <li>单片下载墙钟 &gt; 媒体时长×1.05（{@code dt > seg.durationSec*1000*1.05}），或
     *       码率未知时吞吐 &lt; 估算码率×0.8；</li>
     *   <li>serveSegment 等满首字节仍为 0 → 算一次慢信号（对应 302 回源）。</li>
     * </ul>
     * <p><b>r235（依据 2006 晚间高峰日志）</b>：高峰时网络一快一慢交替，r234 的
     * 「连续 2 个慢 → on / 连续 3 个快 → off」会在 3–5 秒内反复横跳（实测 8 个会话
     * `slowBoost on` 21 次、`cap 3->5 / 5->3` 各 10 次），收益只吃到一半。故改为
     * <b>时间窗判定 + 滞回（防抖）+ 二档</b>：</p>
     * <ul>
     *   <li>进入一档：最近 {@link #SLOW_BOOST_ENTER_WINDOW_MS} 内慢信号数 ≥ {@link #SLOW_BOOST_ENTER_SLOW}
     *       （同时保留「连续 2 个慢」的即时进入，起播阶段能尽快提并发）→ 并发 3→5；</li>
     *   <li>退出：最近 {@link #SLOW_BOOST_EXIT_QUIET_MS} 内没有慢信号 → 回 3；</li>
     *   <li>二档：一档状态下，最近 {@link #SLOW_BOOST_ENTER_WINDOW_MS} 内慢信号数 ≥
     *       {@link #SLOW_BOOST_ENTER_SLOW2} → 并发 5→7（+头片 1 = 8 = MAX_PER_HOST）。</li>
     * </ul>
     * <p>慢信号 = 单片下载墙钟 &gt; 媒体时长×1.05（码率未知时吞吐 &lt; 估算×0.8），
     * 或 serveSegment 等满首字节仍为 0（302 回源）。只影响预取并发与首字节等待，
     * 不改内容码率/ABR。</p>
     */
    /** ★ r235：慢信号时间窗（兼作二档判定窗）。 */
    private static final long SLOW_BOOST_ENTER_WINDOW_MS = 10_000L;
    /** ★ r235：一档（cap 5）进入阈值 —— 窗内慢信号数。 */
    private static final int SLOW_BOOST_ENTER_SLOW = 2;
    /** ★ r235：二档（cap 7）进入阈值 —— 窗内慢信号数。 */
    private static final int SLOW_BOOST_ENTER_SLOW2 = 4;
    /** ★ r235：退出条件 —— 这段时间内没有任何慢信号才回落。 */
    private static final long SLOW_BOOST_EXIT_QUIET_MS = 12_000L;
    /** ★ r235：一档预取并发（+头片 1 = 6）。 */
    private static final int SLOW_BOOST_CONCURRENCY = 5;
    /** ★ r235：二档预取并发（+头片 1 = 8 = MAX_PER_HOST）。 */
    private static final int SLOW_BOOST_CONCURRENCY_HI = 7;
    /** ★ r235：一档与二档之间的滞回宽度（防止在 5/7 之间抖动）。 */
    private static final int SLOW_BOOST_HELDOWN_SLOW = 3;
    /**
     * ★ r236：perIpSuspect 同段对照参数。
     * 旧判定（sampleW4 < sampleW2 × 0.575，sampleW2 是 window==2 首样本、sampleW4 是后期 EWMA）
     * 用的是两个不同时段的样本 → 高峰前快后慢就误报，252 并发压到 2 且保留 120s。
     * 新判定：在最近 {@link #IP_RING_SIZE} 片的同一窗口里比较「相邻两段」
     * （近 2 片均值 vs 前 2 片均值），须连续 {@link #IP_SUSPECT_STREAK} 次低于
     * {@link #IP_SUSPECT_RATIO} 才置真；保留 {@link #IP_SUSPECT_HOLD_MS}（已改为 60s）自愈。
     */
    private static final int IP_RING_SIZE = 8;
    private static final double IP_SUSPECT_RATIO = 0.575;
    private static final int IP_SUSPECT_STREAK = 2;
    /** ★ r238：聚合吞吐判据的分组阈值与「加了连接聚合却没涨」的门限。 */
    private static final int IP_HIGH_CONC = 5;
    private static final int IP_LOW_CONC = 3;
    private static final double IP_SCALE_RATIO = 1.05;
    /** ★ r234：慢源时首字节等待上限（慢站 TTFB 常 &gt;1.5s，太短会 302 回源丢掉并发）。 */
    private static final long SLOW_FIRST_BYTE_WAIT_MS = 3000;
    /**
     * r225-B1：冷启动窗口。会话创建后这段时间内不预取，只下播放头点名的那一片——
     * 避免 4 条流（1 播放头 + 3 预取）去抢同一条瓶颈链路、或对 H1 源一次开 4 条连接。
     * 超过窗口仍未起播则恢复预取，防止播放头真卡住时把预取永久压制。
     */
    private static final long COLD_WINDOW_MS = 8000;
    /**
     * r225-B3：预取有效性熔断门限。
     * 样本 ≥ {@link #SUPPRESS_MIN_REQ} 次、{@code served% < 20} 且 {@code redir% > 50}
     * ⇒ 判定"预取在空跑"，本会话停止预取，只保留下发/回源。
     */
    private static final int SUPPRESS_MIN_REQ = 12;
    private static final int SUPPRESS_SERVED_PCT = 20;
    private static final int SUPPRESS_REDIR_PCT = 50;
    /** 单个切片下载的墙钟上限（慢速滴流服务器保护）。 */
    private static final long SEG_DOWNLOAD_DEADLINE_MS = 45000;

    /**
     * ★ r229：错误惩罚时间窗 —— 只统计最近这段时间内的失败。
     *
     * <p>旧实现 {@code recentErrors()} 是「最近 10 次」的布尔环：一次失败会一直占着
     * 名额直到被 10 次完成覆盖；而 {@link #prefetchCap} 在 ≥1 错时把预取并发降到 2、
     * ≥2 错时降到 1。高峰期错误不断时 cap 会长期停在 1–2（cap=1 从 1 回满要等 10 片
     * 成功 ≈ 30–50s，期间再错一次又清零重来）→ 表现为「偶尔冲到峰值、之后长时间低速」。
     * 改为时间窗后：10s 内没有新失败即自动恢复满并发。</p>
     */
    private static final long ERROR_WINDOW_MS = 10_000L;
    /**
     * ★ r237：成功分片对错误窗口的加速衰减 —— 每成功 N 片把窗口里最老的一个失败作废。
     *
     * <p>2359 日志：`prefetchCap` 的 `errs>=2 → cap 1`、`>=1 → cap 2` 是「一次连接失败
     * （`failed to connect tsb3.bdzybf22.com` / `SSL handshake timed out` / `read deadline`）
     * 就把 7 路砍到 2 路」——真机 00:02:15 砍、00:02:27 才回 7。源站在抖动但后续分片仍成功时，
     * 旧实现要等满 10s 时间窗才恢复。改为：成功 2 片 = 抵消 1 个历史失败（时间窗仍是硬上限）。</p>
     */
    private static final int ERROR_DECAY_OK_PER_FAIL = 2;
    /**
     * ★ r229：per-IP 限速误判的保留时长 —— 到期自动清除并丢弃旧样本后重评。
     * 旧实现一旦置真本会话永久 ≤2；且用的是不同时段的 W2/W4 样本做对照，
     * 高峰期网络整体变慢也会被误判成「按 IP 限速」。
     */
    private static final long IP_SUSPECT_HOLD_MS = 60_000L;
    /** ★ r229：预取被抑制（suppress）后的冷却时间；到点放 1 片试探。 */
    private static final long SUPPRESS_RETRY_MS = 20_000L;
    /** ★ r229：冷却后连续试探成功的片数 → 解除抑制（旧实现一票永久停预取）。 */
    private static final int SUPPRESS_RECOVER_OK = 2;
    /** ★ r229：单片下载总尝试次数（初次 + 2 次重试；旧实现只重试 1 次）。 */
    private static final int MAX_SEG_ATTEMPTS = 3;
    /** ★ r229：失败重试前的短退避。 */
    private static final long RETRY_BACKOFF_MS = 250L;
    /** ★ r229：窗口内被淘汰 / 最终失败的分片，冷却后可重新排队（旧实现永久 FAILED）。 */
    private static final long SEG_RETRY_AFTER_MS = 15_000L;
    /** ★ r229：周期吞吐日志间隔（[pref] rate）。 */
    private static final long RATE_LOG_MS = 10_000L;
    /** ★ r229：初始预取深度的保守假设（拿到首片真实字节后由 adapt() 收敛）。 */
    private static final long INITIAL_SEG_BYTES_ASSUMED = 2L * 1024 * 1024;

    private static volatile float playbackSpeed = 1.0f;

    private static volatile PrefetchManager instance;

    /**
     * r200：当前播放使用的播放器标签（ijk / exo / ext），用于把分片度量分播放器归集。
     * 由 {@code PlayFragment.goPlayUrl} 在选定播放器后写入。
     */
    private static volatile String playerTag = "?";

    /**
     * r200：分片度量（服务端口径，Exo / IJK 通用）。
     *
     * <p>放在服务端而不是播放器侧的理由：ffmpeg（IJK）用自己的 HTTP 栈发请求，
     * 不经过 OkHttp 拦截器，客户端日志里<b>完全看不到</b> /seg 请求；
     * 只有在代理服务端记账，才能对两种播放器用同一把尺子比较。</p>
     */
    public static final class SegStat {
        /** 播放器请求的切片数。 */
        final AtomicLong req = new AtomicLong();
        /** 命中内存缓冲，直接 200/206 回整片。 */
        final AtomicLong hit = new AtomicLong();
        /** 等到首字节后边下边发（chunked）。 */
        final AtomicLong stream = new AtomicLong();
        /** 302 回源（本地拿不到）。 */
        final AtomicLong redirect = new AtomicLong();
        /** 预取提交过的下载任务数。 */
        final AtomicLong dlReq = new AtomicLong();
        /** 下载成功 / 失败。 */
        final AtomicLong dlOk = new AtomicLong();
        final AtomicLong dlFail = new AtomicLong();
        /** 预取下载的字节数。 */
        final AtomicLong dlBytes = new AtomicLong();
        /** 等待首字节的耗时（毫秒）。 */
        final AtomicLong waitMs = new AtomicLong();
        final AtomicLong waitMaxMs = new AtomicLong();
        /** 命中缓存直接回给播放器的字节数。 */
        final AtomicLong servedBytes = new AtomicLong();
        /** r202：重复下载的字节数（同一片在本会话里被下过两次以上，例如回跳/切播放器）。 */
        final AtomicLong dupBytes = new AtomicLong();

        void addWait(long ms) {
            if (ms <= 0) {
                return;
            }
            waitMs.addAndGet(ms);
            long old;
            do {
                old = waitMaxMs.get();
                if (ms <= old) {
                    break;
                }
            } while (!waitMaxMs.compareAndSet(old, ms));
        }

        void merge(SegStat o) {
            req.addAndGet(o.req.get());
            hit.addAndGet(o.hit.get());
            stream.addAndGet(o.stream.get());
            redirect.addAndGet(o.redirect.get());
            dlReq.addAndGet(o.dlReq.get());
            dlOk.addAndGet(o.dlOk.get());
            dlFail.addAndGet(o.dlFail.get());
            dlBytes.addAndGet(o.dlBytes.get());
            servedBytes.addAndGet(o.servedBytes.get());
            dupBytes.addAndGet(o.dupBytes.get());
            waitMs.addAndGet(o.waitMs.get());
            long old;
            do {
                old = waitMaxMs.get();
                if (o.waitMaxMs.get() <= old) {
                    break;
                }
            } while (!waitMaxMs.compareAndSet(old, o.waitMaxMs.get()));
        }

        /** 一行摘要，便于在日志里横向比较 Exo 与 IJK。 */
        public String summary() {
            long r = req.get();
            long w = waitMs.get();
            long dl = dlBytes.get();
            long sv = servedBytes.get();
            double mb = dl / 1024.0 / 1024.0;
            return "req=" + r
                    + " hit=" + hit.get()
                    + " stream=" + stream.get()
                    + " redir=" + redirect.get()
                    + " dl=" + dlOk.get() + "/" + (dlOk.get() + dlFail.get())
                    + " dlMB=" + String.format(java.util.Locale.US, "%.1f", mb)
                    + " waitAvg=" + (r > 0 ? (w / r) : 0) + "ms"
                    + " waitMax=" + waitMaxMs.get() + "ms"
                    + " servedMB=" + String.format(java.util.Locale.US, "%.1f", sv / 1024.0 / 1024.0)
                    + " dupMB=" + String.format(java.util.Locale.US, "%.1f", dupBytes.get() / 1024.0 / 1024.0)
                    // r225（A4）：预取有效性判据。served% 低 + redir% 高 ⇒ 预取在"白下"
                    //   （实测 22:33 会话 dlMB=15.1 / servedMB=0.7 = 4.6%、redir 3/4）。
                    + " served%=" + (dl > 0 ? (sv * 100 / dl) : 0)
                    + " redir%=" + (r > 0 ? (redirect.get() * 100 / r) : 0);
        }
    }

    /** 全局（按播放器标签分桶）的分片度量。 */
    private static final Map<String, SegStat> globalStats = new ConcurrentHashMap<>();

    /** 取（或建）某个播放器标签对应的全局度量桶。 */
    private static SegStat globalStat(String tag) {
        SegStat s = globalStats.get(tag);
        if (s == null) {
            synchronized (globalStats) {
                s = globalStats.get(tag);
                if (s == null) {
                    s = new SegStat();
                    globalStats.put(tag, s);
                }
            }
        }
        return s;
    }

    /** r200：设置当前播放器标签（ijk / exo / ext），用于度量分桶。 */
    public void setPlayerTag(String tag) {
        if (tag != null && !tag.isEmpty()) {
            playerTag = tag;
        }
    }

    public static PrefetchManager get() {
        if (instance == null) {
            synchronized (PrefetchManager.class) {
                if (instance == null) {
                    instance = new PrefetchManager();
                }
            }
        }
        return instance;
    }

    /** 功能开关：默认开启，可在设置里关闭。 */
    public static boolean isEnabled() {
        try {
            return Hawk.get(HawkConfig.M3U8_PREFETCH, true);
        } catch (Throwable t) {
            return true;
        }
    }

    /** 播放器切换倍速时同步（需求按倍速放大）。 */
    public static void setPlaybackSpeed(float speed) {
        if (speed > 0 && speed < 8) {
            playbackSpeed = speed;
        }
    }

    private final OkHttpClient http;
    private final ExecutorService pool;
    private final Semaphore global = new Semaphore(MAX_GLOBAL_INFLIGHT, true);
    private final Map<String, Semaphore> hostSem = new ConcurrentHashMap<>();

    /** 会话表（访问序，便于淘汰最久未用的会话）。 */
    private final Map<String, Session> sessions =
            Collections.synchronizedMap(new LinkedHashMap<String, Session>(4, 0.75f, true));

    private PrefetchManager() {
        OkHttpClient base;
        try {
            base = OkGoHelper.getItvClient();
        } catch (Throwable t) {
            base = null;
        }
        OkHttpClient.Builder b = base != null ? base.newBuilder() : new OkHttpClient.Builder();
        http = b.connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build();
        final AtomicInteger n = new AtomicInteger();
        pool = Executors.newFixedThreadPool(12, new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "seg-prefetch-" + n.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
    }

    /** 播放列表改写结果（供上层放进 /proxyM3u8）。 */
    public static final class Prepared {
        public String rewritten;
    }

    /** /seg 的响应数据。 */
    public static final class SegResult {
        public int code;              // 200/206/302/404
        public String mime;
        public byte[] data;
        /** 非 null 时走 chunked 边下边发；与 {@link #data} 二选一。 */
        public InputStream stream;
        public boolean partial;
        public long rangeStart;
        public long rangeEnd;
        public long rangeTotal;
        public String redirectUrl;

        static SegResult full(String mime, byte[] data) {
            SegResult r = new SegResult();
            r.code = 200;
            r.mime = mime;
            r.data = data;
            r.rangeTotal = data.length;
            return r;
        }

        static SegResult partial(String mime, byte[] data, long start, long end, long total) {
            SegResult r = new SegResult();
            r.code = 206;
            r.mime = mime;
            r.data = data;
            r.partial = true;
            r.rangeStart = start;
            r.rangeEnd = end;
            r.rangeTotal = total;
            return r;
        }

        static SegResult redirect(String url) {
            SegResult r = new SegResult();
            if (url == null) {
                r.code = 404;
                r.mime = "text/plain";
                r.data = new byte[]{'n', 'o'};
            } else {
                r.code = 302;
                r.redirectUrl = url;
            }
            return r;
        }

        /** 边下边发：返回已拿到首字节的流，由 NanoHTTPD chunked 写给播放器。 */
        static SegResult stream(String mime, InputStream in) {
            SegResult r = new SegResult();
            r.code = 200;
            r.mime = mime;
            r.stream = in;
            return r;
        }
    }

    private static final class Seg {
        static final int EMPTY = 0;
        static final int LOADING = 1;
        static final int DONE = 2;
        static final int FAILED = 3;

        int state = EMPTY;
        byte[] data;
        /** 下载中的增量缓冲（边下边发用）；DONE 后与 data 指向同一数组（长度一致时）。 */
        byte[] grow;
        int length;
        long size;
        int attempts;
        /**
         * r194：正在读这一片的 {@link SegStream} 读者数。
         * &gt;0 时禁止淘汰该片——否则会把正在流式发送的数组清掉，播放器读到半截。
         */
        int readers;
        /**
         * r201：已提交下载任务但尚未结束（防止同一片被重复排队）。
         */
        boolean queued;
        /**
         * r225-B2β：这一片已经 302 交给播放器自己去源站取了。
         * 之后不再为它排预取（避免同一条瓶颈链路上下两遍）。
         */
        volatile boolean playerOwned;   // r229：下载线程也要读（302 后取消在飞下载）
        /** r229：最终失败的时刻（冷却 SEG_RETRY_AFTER_MS 后允许重排）。 */
        long failedAt;
        /** r229：因内存预算被淘汰的时刻（冷却后允许重排，不再永久 FAILED）。 */
        long evictedAt;
    }

    private final class Session {
        final String sk;
        final String baseUrl;
        final List<M3u8PrefetchPlan.Segment> segs;
        final Headers okHeaders;
        final String host;
        final Object lock = new Object();
        final Map<Integer, Seg> states = new HashMap<>();
        final LinkedHashMap<Integer, Long> lru = new LinkedHashMap<>(16, 0.75f, true);
        final boolean[] recent = new boolean[10];
        /** r200：本会话的分片度量（会话级，release 时汇总）。 */
        final SegStat stat = new SegStat();
        /** r200：本会话度量是否已并入全局桶（避免重复计）。 */
        volatile boolean statMerged = false;

        int window = 2;
        /**
         * r201：预取深度（片）——播放头之前希望已就绪的片数。
         *
         * <p>与 {@link #window}（同时在飞的下载数）<b>解耦</b>：自适应窗口回答的是
         * 「开几条连接才喂得饱码率」，深度回答的是「播放头之前留多少缓冲」。</p>
         */
        int depth = 2;
        /** r201：预取在飞数（不含播放头正在点名的那一片）。 */
        int prefetchInflight = 0;
        /** r201：已下载片的字节累计（用于按内存预算算深度）。 */
        long segBytesSum = 0;
        int segCount = 0;
        /** r201：实测最大片字节（深度预算按它算，避免最坏情况超预算）。 */
        long segBytesMax = 0;
        /** r201：平均片长（秒），来自播放列表的 EXTINF。 */
        double avgSegSec = 0;
        /**
         * r202：哪些片在本会话里已经下载成功过（下标 = 播放列表序号 1..n）。
         *
         * <p>用位图而不是挂在 {@link Seg} 上：{@code Seg} 实例会被淘汰删掉
         * （{@code states.remove}），挂在它上面的「下过没」会随之丢失，
         * 重复下载就统计不出来了。n 通常一两千，占用可忽略。</p>
         */
        final boolean[] doneOnce;

        volatile int cursor = 1;
        volatile long lastAccess = System.currentTimeMillis();
        volatile boolean closed = false;

        /** r225-B1：本会话是否已经成功把一片交给播放器（=起播完成）。冷启动判定用。 */
        volatile boolean mediaServed = false;
        /** r225-B1：会话创建时间，配合 {@link #COLD_WINDOW_MS} 做冷启动窗口兜底。 */
        final long createdAt = System.currentTimeMillis();
        /** r225-B3：预取有效性熔断——served% 低 + redir% 高时置真，本会话只保留下发/回源。 */
        volatile boolean prefetchSuppressed = false;
        /** r229：最近失败时间戳（elapsedRealtime）；只统计 ERROR_WINDOW_MS 内的失败。 */
        final ArrayDeque<Long> errTimes = new ArrayDeque<>();
        /** ★ r237：自上次作废失败以来的成功片数（用于加速衰减，见 ERROR_DECAY_OK_PER_FAIL）。 */
        int okSinceErrDecay = 0;
        /** r229/r236：perIpSuspect 置真时刻（到期自动清除重评）。 */
        long perIpSuspectAt = 0L;
        /**
         * ★ r236：perIpSuspect 的「同段」对照样本（替代旧 sampleW2 早期 / sampleW4 晚期比较）。
         * 每次分片成功把「本片吞吐」存进 8 槽环；环满后用「最新 2 片均值 vs 更早 2 片均值」，
         * 两者相邻且同属最近 8 片（同一时段），比值 < 0.575 且连续 2 次才判 suspect
         * （避免高峰一快一慢的单片抖动误报）。
         * 2315 日志：`ipSuspect set w2=100 w4=54`、`w2=659 w4=117` —— 旧判据是拿早期 W2 首样本
         * 与后期 W4 EWMA 比，非同段，高峰前快后慢就误报 → cap 7→2 且保留 120s。
         */
        final double[] r236RateRing = new double[8];
        /** ★ r238：与 r236RateRing 同槽并发的并发数（用于聚合吞吐口径）。 */
        final int[] r236ConcRing = new int[8];
        int r236RingPos = 0;
        int r236RingCount = 0;
        int r236LowStreak = 0;
        /** ★ r236：最近一次 suspect 判定用的「近期/前期」均值（日志与单测用）。 */
        double r236RecentBpm = 0;
        double r236PrevBpm = 0;
        /** r229：suppress 冷却截止时刻 / 冷却后试探成功计数。 */
        long suppressProbeAt = 0L;
        int suppressProbeOk = 0;
        /** r229：suppress 评估基线（只看置真/重置之后的增量，恢复后不会被旧数据立刻再压死）。 */
        long supBaseReq = 0L;
        long supBaseDl = 0L;
        long supBaseServed = 0L;
        long supBaseRedir = 0L;
        /** r229：[pref] rate 周期吞吐日志。 */
        long lastRateAt = SystemClock.elapsedRealtime();
        long lastRateBytes = 0L;
        /** r229：最近一次打出的 cap（只在变化时打 [pref] cap）。 */
        int lastLoggedCap = -1;
        /**
         * ★ r234/r235：慢源加速状态。
         * 时间窗（slowSigMs）+ 滞回：一档 cap 5（>=2 慢信号 / 10s），二档 cap 7（>=4），
         * 12s 内无慢信号才回落。slowBoost 保留为「一档及以上」的布尔（沿用旧口径/测试兼容）。
         */
        volatile boolean slowBoost = false;
        /** ★ r235：最近一次慢信号时刻（elapsedRealtime）；-1=还没有。 */
        volatile long lastSlowSigMs = -1L;
        /** ★ r235：最近 10s 内慢信号数（由 slowSigMs 时间窗推算）。 */
        volatile int slowSigCount = 0;
        /** ★ r235：二档（cap 7）是否生效。 */
        volatile boolean slowBoostHi = false;
        /** ★ r235：最近一次慢信号描述（日志用）。 */
        volatile String lastSlowDesc = "";

        long totalBytes = 0;
        double ewmaBpm = 0;          // bytes/ms（单连接）
        double bitrateMbps;          // 运行中估算
        double sampleW2 = -1;
        double sampleW4 = -1;
        boolean perIpSuspect = false;
        int recentPos = 0;

        Session(String sk, String baseUrl, M3u8PrefetchPlan.Plan plan, HashMap<String, String> headers) {
            this.sk = sk;
            this.baseUrl = baseUrl;
            this.segs = plan.segments;
            this.doneOnce = new boolean[plan.segments.size() + 1];
            this.bitrateMbps = plan.bitrateMbps;
            this.host = hostOf(plan.segments.isEmpty() ? baseUrl : plan.segments.get(0).url);
            Headers.Builder hb = new Headers.Builder();
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        try {
                            hb.add(e.getKey(), e.getValue());
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            if (hb.get("User-Agent") == null) {
                try {
                    hb.add("User-Agent", okhttp3.internal.Version.userAgent());
                } catch (Throwable ignored) {
                }
            }
            this.okHeaders = hb.build();
        }

        float speed() {
            return playbackSpeed;
        }

        synchronized void record(boolean err) {
            recent[recentPos % recent.length] = err;
            recentPos++;
            if (err) {
                errTimes.addLast(SystemClock.elapsedRealtime());
            } else if (!errTimes.isEmpty()) {
                // ★ r237：源站抖动后若连续成功，就把窗口里最老的失败作废（避免单次连接失败
                //   把并发压满 10s）；时间窗仍是硬上限（pruneErrors）。
                okSinceErrDecay++;
                if (okSinceErrDecay >= ERROR_DECAY_OK_PER_FAIL) {
                    okSinceErrDecay = 0;
                    errTimes.pollFirst();
                }
            }
            pruneErrors();
        }

        synchronized void pruneErrors() {
            long cut = SystemClock.elapsedRealtime() - ERROR_WINDOW_MS;
            while (!errTimes.isEmpty() && errTimes.peekFirst() < cut) {
                errTimes.pollFirst();
            }
        }

        synchronized int recentErrors() {
            pruneErrors();
            return errTimes.size();
        }
    }

    private static String hostOf(String url) {
        try {
            String h = new URL(url).getHost();
            return h == null ? "?" : h;
        } catch (Throwable t) {
            return "?";
        }
    }

    private Semaphore hostSemaphore(String host) {
        Semaphore s = hostSem.get(host);
        if (s == null) {
            synchronized (hostSem) {
                s = hostSem.get(host);
                if (s == null) {
                    s = new Semaphore(MAX_PER_HOST, true);
                    hostSem.put(host, s);
                }
            }
        }
        return s;
    }

    /**
     * 解析并注册一个预取会话；返回改写后的播放列表。不支持/关闭时返回 null（调用方保持原行为）。
     */
    public Prepared prepare(String sk, String baseUrl, String content, HashMap<String, String> headers) {
        if (!isEnabled() || sk == null || sk.isEmpty() || content == null) {
            return null;
        }
        M3u8PrefetchPlan.Plan plan = M3u8PrefetchPlan.parse(baseUrl, content, "/seg?sk=" + sk + "&i=");
        if (!plan.supported || plan.segments.isEmpty()) {
            LOG.d("prefetch skip (" + plan.reason + ") segs=" + plan.segments.size());
            return null;
        }
        Session s = new Session(sk, baseUrl, plan, headers);
        // r201：平均片长（来自播放列表的 EXTINF）——折算预取深度要用
        double durSum = 0;
        int durCount = 0;
        for (M3u8PrefetchPlan.Segment seg : plan.segments) {
            if (seg.durationSec > 0) {
                durSum += seg.durationSec;
                durCount++;
            }
        }
        if (durCount > 0) {
            s.avgSegSec = durSum / durCount;
        }
        // ★ r229：初始深度用保守的 2MB/片估计（旧实现 bitrate 未知时按 2MB、已知时按 bitrate 折算，
        //   遇到 3–4MB 大分片时会在拿到真实字节前就排下过多预取 → 触发 12MB 预算淘汰）。
        //   首片下载完 adapt() 会用实测 segBytesMax 重新收敛。
        s.depth = PrefetchController.targetDepth(plan.bitrateMbps, s.avgSegSec,
                INITIAL_SEG_BYTES_ASSUMED, PREFETCH_MEM_BUDGET);
        synchronized (sessions) {
            Session old = sessions.remove(sk);
            if (old != null) {
                abort(old);
            }
            sessions.put(sk, s);
            while (sessions.size() > MAX_SESSIONS) {
                Iterator<Map.Entry<String, Session>> it = sessions.entrySet().iterator();
                if (!it.hasNext()) {
                    break;
                }
                Map.Entry<String, Session> eldest = it.next();
                it.remove();
                abort(eldest.getValue());
            }
        }
        LOG.d("prefetch session " + shortSk(sk) + " segs=" + plan.segments.size()
                + " bitrate=" + plan.bitrateMbps + " host=" + s.host);
        // ★ r187：不再从第 1 片盲预取——续播/seek 时起播点是任意 i，
        //   盲下 1、2、3 既浪费流量又抢同 host 并发，反而拖慢真正要的那片。
        //   由第一次 /seg 请求的 index 驱动预取（见 serveSegment）。
        Prepared p = new Prepared();
        p.rewritten = plan.rewritten;
        return p;
    }

    /** 释放会话（切源/退出播放时调用），立即停止下载并释放缓冲。 */
    public void release(String sk) {
        if (sk == null || sk.isEmpty()) {
            return;
        }
        Session s;
        synchronized (sessions) {
            s = sessions.remove(sk);
        }
        if (s != null) {
            abort(s);
            LOG.d("prefetch release " + shortSk(sk));
            // r200：会话收尾时打一行汇总（并入全局桶的动作在 abort 里做，避免重复计）。
            LOG.i("[pref] stat tag=" + playerTag + " sk=" + shortSk(sk)
                    + " END " + s.stat.summary());
        }
    }

    private static String shortSk(String sk) {
        return sk.length() > 6 ? sk.substring(0, 6) : sk;
    }

    /**
     * 处理播放器的 /seg 请求：
     * <ul>
     *   <li>整片已在内存 ⇒ 200/206 直接回（支持 Range）；</li>
     *   <li>正在下载/刚发起 ⇒ 最多等 {@code FIRST_BYTE_WAIT_FIRST_MS}
     *       （起播后降到 {@code FIRST_BYTE_WAIT_AFTER_MS}）拿首字节，
     *       拿到就 chunked 边下边发；</li>
     *   <li>拿不到 ⇒ 302 回源，绝不阻塞。</li>
     * </ul>
     */
    public SegResult serveSegment(String sk, int index, String rangeHeader) {
        Session s;
        synchronized (sessions) {
            s = sessions.get(sk);
        }
        if (s == null) {
            return SegResult.redirect(null);
        }
        s.lastAccess = System.currentTimeMillis();
        maybeLogRate(s);    // r229：每 10s 一行 [pref] rate（吞吐/cap/errs/sup/inflight）
        // r200：服务端口径度量（Exo / IJK 同尺子）
        SegStat g = globalStat(playerTag);
        s.stat.req.incrementAndGet();
        g.req.incrementAndGet();
        if (index < 1 || index > s.segs.size()) {
            s.stat.redirect.incrementAndGet();
            g.redirect.incrementAndGet();
            return SegResult.redirect(null);
        }
        String mime = mimeFor(s.segs.get(index - 1).url);
        byte[] ready = readyData(s, index);
        if (ready != null) {
            s.cursor = index;
            s.stat.hit.incrementAndGet();
            g.hit.incrementAndGet();
            s.stat.servedBytes.addAndGet(ready.length);
            g.servedBytes.addAndGet(ready.length);
            // r201：命中也要补深度——否则缓冲被播放头吃空后没人再往前铺，
            // 下一次未命中时又回到「点名才开下」的零提前量。
            schedule(s, index);
            logStatIfDue(s, index);
            s.mediaServed = true;               // r225-B1：已把整片交给播放器，冷启动结束
            logSeg(s, index, "hit", 0, ready.length);
            return applyRange(mime, ready, rangeHeader);
        }
        if (rangeHeader != null && !rangeHeader.isEmpty()) {
            // 区间请求只从完整缓冲服务（HLS 极少走这条）；未就绪就回源
            s.cursor = index;
            schedule(s, index);
            s.stat.redirect.incrementAndGet();
            g.redirect.incrementAndGet();
            logStatIfDue(s, index);
            markPlayerOwned(s, index);          // r225-B2β：交给播放器自取，不再重复预取
            logSeg(s, index, "redir-range", 0, 0);
            return SegResult.redirect(s.segs.get(index - 1).url);
        }
        s.cursor = index;
        schedule(s, index);
        long t0 = System.currentTimeMillis();
        // ★ r234：慢源时首字节等待自适应拉长（1500→3000ms），避免 TTFB 超时 302 丢掉并发
        final long waitMs = firstByteWaitMs(s, !s.mediaServed);
        Seg st = awaitFirstByte(s, index, waitMs);
        long waited = System.currentTimeMillis() - t0;
        s.stat.addWait(waited);
        g.addWait(waited);
        if (st == null || st.length <= 0) {
            s.stat.redirect.incrementAndGet();
            g.redirect.incrementAndGet();
            logStatIfDue(s, index);
            markPlayerOwned(s, index);          // r225-B2β：等不到首字节就 302，该片归播放器
            logSeg(s, index, "redir", waited, 0);
            // ★ r234/r235：等满首字节仍为 0 → 记一次慢信号（时间窗判定，见 noteSlowSignal）
            synchronized (s.lock) {
                noteSlowSignal(s, "ttfbTimeout wait=" + waitMs + "ms");
            }
            return SegResult.redirect(s.segs.get(index - 1).url);
        }
        s.stat.stream.incrementAndGet();
        g.stream.incrementAndGet();
        logStatIfDue(s, index);
        s.mediaServed = true;                   // r225-B1：首字节已到并开始边下边发
        logSeg(s, index, "stream", waited, st.length);
        return SegResult.stream(mime, new SegStream(s, index, st));
    }

    /**
     * r200：每若干片打一行进度度量（不逐片打，避免日志噪声）。
     * 每行都带播放器标签，Exo / IJK 可以直接对照。
     */
    private void logStatIfDue(Session s, int index) {
        long n = s.stat.req.get();
        if (n == 0) {
            return;
        }
        // r225-B3：每 10 次评估一次预取有效性（样本够了才判，避免刚起播就误杀）
        if (n % 10 == 0) {
            maybeSuppress(s);
        }
        if (n % 20 != 0) {
            return;
        }
        LOG.i("[pref] stat tag=" + playerTag + " sk=" + shortSk(s.sk)
                + " i=" + index
                + " win=" + s.window
                + " depth=" + s.depth
                + " cap=" + prefetchCapNow(s)
                + " errs=" + s.recentErrors()
                + " preKB=" + (prefetchRetained(s) / 1024)
                + " bitrate=" + String.format(java.util.Locale.US, "%.2f", s.bitrateMbps)
                + " cold=" + (s.mediaServed ? 0 : 1)
                + " sup=" + (s.prefetchSuppressed ? 1 : 0)
                + " boost=" + (s.slowBoost ? (s.slowBoostHi ? 2 : 1) : 0)
                + " " + s.stat.summary());
    }

    /**
     * ★ r229：每 {@link #RATE_LOG_MS} 打一行当前吞吐与预取状态（[pref] rate）。
     *
     * <p>旧版只有每 20 片一行累计 [pref] stat 与 END 汇总，看不出「什么时候掉速、
     * 掉速时 cap/suppress/errs 各是多少」。加这条后，一份高峰日志就能直接区分
     * 「我们自己的预取被降档」与「源站整体限速」。</p>
     */
    private synchronized void maybeLogRate(Session s) {
        long now = SystemClock.elapsedRealtime();
        if (now - s.lastRateAt < RATE_LOG_MS) {
            return;
        }
        long bytes = s.stat.dlBytes.get();
        long dt = Math.max(1L, now - s.lastRateAt);
        long kbPerSec = (bytes - s.lastRateBytes) * 1000L / dt / 1024L;
        s.lastRateAt = now;
        s.lastRateBytes = bytes;
        LOG.i("[pref] rate sk=" + shortSk(s.sk) + " dlKBps=" + kbPerSec
                + " inflight=" + s.prefetchInflight
                + " cap=" + prefetchCapNow(s)
                + " depth=" + s.depth
                + " errs=" + s.recentErrors()
                + " suspect=" + (s.perIpSuspect ? 1 : 0)
                + " sup=" + (s.prefetchSuppressed ? 1 : 0)
                + " boost=" + (s.slowBoost ? (s.slowBoostHi ? 2 : 1) : 0)
                + " sig=" + s.slowSigCount
                + " sigAgeMs=" + (s.lastSlowSigMs < 0 ? -1
                        : (SystemClock.elapsedRealtime() - s.lastSlowSigMs))
                + " req=" + s.stat.req.get()
                + " hit=" + s.stat.hit.get()
                + " stream=" + s.stat.stream.get()
                + " redir=" + s.stat.redirect.get()
                + " dlFail=" + s.stat.dlFail.get());
    }

    /**
     * r225-B2β：把这一片标记为「播放器自己取」——之后 {@link #schedule} 不再为它排预取，
     * {@link #download} 也不会再下第二遍。仅在本会话内有效（Seg 随淘汰/会话结束消失）。
     */
    private static void markPlayerOwned(Session s, int index) {
        try {
            synchronized (s.lock) {
                Seg st = s.states.get(index);
                if (st == null) {
                    st = new Seg();
                    s.states.put(index, st);
                }
                st.playerOwned = true;
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * r225-B3 / ★ r229：预取有效性熔断评估。
     *
     * <p>样本 ≥ {@link #SUPPRESS_MIN_REQ} 且 {@code served% < 20} + {@code redir% > 50}
     * ⇒ 判定"预取在空跑"，抑制预取。r229 起：①只看「上次基线之后」的增量，避免恢复后
     * 被旧的低命中数据立刻再压死；②抑制后不是永久死刑，冷却 {@link #SUPPRESS_RETRY_MS}
     * 到点由 {@link #prefetchCapNow} 放 1 片试探，连续成功 {@link #SUPPRESS_RECOVER_OK} 片
     * 即解除（见 download() 成功路径）。</p>
     */
    private void maybeSuppress(Session s) {
        long req = s.stat.req.get();
        long dl = s.stat.dlBytes.get();
        long served = s.stat.servedBytes.get();
        long redir = s.stat.redirect.get();
        long reqDelta = req - s.supBaseReq;
        if (reqDelta < SUPPRESS_MIN_REQ) {
            return;
        }
        long dlDelta = dl - s.supBaseDl;
        if (dlDelta <= 0) {
            return;
        }
        long servedPct = (served - s.supBaseServed) * 100 / dlDelta;
        long redirPct = (redir - s.supBaseRedir) * 100 / Math.max(1, reqDelta);
        if (servedPct < SUPPRESS_SERVED_PCT && redirPct > SUPPRESS_REDIR_PCT) {
            if (!s.prefetchSuppressed) {
                long now = SystemClock.elapsedRealtime();
                s.prefetchSuppressed = true;
                s.suppressProbeAt = now + SUPPRESS_RETRY_MS;
                s.suppressProbeOk = 0;
                LOG.i("[pref] suppress on sk=" + shortSk(s.sk)
                        + " reqDelta=" + reqDelta + " served%=" + servedPct
                        + " redir%=" + redirPct + " probeIn=" + SUPPRESS_RETRY_MS + "ms");
            }
            resetSuppressBaseline(s);
        }
    }

    /**
     * r225-E1：逐片决策日志（hit / stream / redir / redir-range），只在调试模式输出。
     * 用于 A/B 与定位"这一片为什么没给预取服务"。
     */
    private void logSeg(Session s, int index, String d, long waitMs, long bytes) {
        try {
            long age = System.currentTimeMillis() - s.createdAt;
            boolean cold = !s.mediaServed && age < COLD_WINDOW_MS;
            LOG.d("[pref] i=" + index + " d=" + d + " wait=" + waitMs + "ms"
                    + (bytes > 0 ? " bytes=" + bytes : "")
                    + " cold=" + (cold ? 1 : 0)
                    + " sup=" + (s.prefetchSuppressed ? 1 : 0));
        } catch (Throwable ignored) {
        }
    }

    private static byte[] readyData(Session s, int index) {
        synchronized (s.lock) {
            Seg st = s.states.get(index);
            if (st != null && st.state == Seg.DONE && st.data != null) {
                return st.data;
            }
            return null;
        }
    }

    private Seg awaitFirstByte(Session s, int index, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (s.lock) {
            while (true) {
                if (s.closed) {
                    return null;
                }
                Seg st = s.states.get(index);
                if (st != null) {
                    // r194：只认「正在下」或「已下完」的片，避免把淘汰后残留的旧片当成新片发出去
                    if (st.length > 0 && (st.state == Seg.LOADING || st.state == Seg.DONE)) {
                        return st;
                    }
                    if (st.state == Seg.FAILED) {
                        return null;
                    }
                }
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) {
                    return null;
                }
                try {
                    s.lock.wait(Math.min(remain, 200));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
    }

    /** 把共享的下载缓冲当流读；下载线程往里追加，本流从头消费。 */
    private static final class SegStream extends InputStream {
        private final Session s;
        private final int index;
        /** r194：构造时锁定的那一片（读者计数挂在它上面，避免换对象后计数漂移）。 */
        private final Seg seg;
        private int pos;
        private boolean closed;
        private boolean released;

        SegStream(Session s, int index) {
            this(s, index, null);
        }

        /**
         * r194：直接锁定调用方已确认的那一片（{@code known}），避免「拿到 Seg 后又被淘汰移除」
         * 导致读者计数挂在一个已不在 states 里的对象上。
         */
        SegStream(Session s, int index, Seg known) {
            this.s = s;
            this.index = index;
            Seg st = known;
            synchronized (s.lock) {
                if (st == null) {
                    st = s.states.get(index);
                }
                if (st != null) {
                    st.readers++;
                }
            }
            this.seg = st;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (b == null) {
                throw new NullPointerException();
            }
            if (off < 0 || len < 0 || off + len > b.length) {
                throw new IndexOutOfBoundsException();
            }
            if (len == 0) {
                return 0;
            }
            synchronized (s.lock) {
                while (true) {
                    if (closed || s.closed) {
                        throw new IOException("segment stream closed");
                    }
                    Seg st = seg != null ? seg : s.states.get(index);
                    if (st == null) {
                        throw new IOException("segment gone");
                    }
                    if (pos > st.length) {
                        throw new IOException("segment reset");
                    }
                    if (pos < st.length) {
                        // r194：增量缓冲可能已被释放（读者走完后），退回整片缓冲读
                        byte[] src = st.grow != null ? st.grow : st.data;
                        if (src == null) {
                            throw new IOException("segment buffer released");
                        }
                        int n = Math.min(len, st.length - pos);
                        System.arraycopy(src, pos, b, off, n);
                        pos += n;
                        // r202：边下边发实际送达播放器的字节也要计入 servedBytes。
                        //   之前只统计「命中整片」路径，于是 dlMB 远大于 servedMB，
                        //   看起来像「下了一堆没人用」，其实是 stream 路径没记账。
                        s.stat.servedBytes.addAndGet(n);
                        globalStat(playerTag).servedBytes.addAndGet(n);
                        return n;
                    }
                    if (st.state == Seg.DONE) {
                        releaseReader(st);
                        return -1;
                    }
                    if (st.state == Seg.FAILED) {
                        releaseReader(st);
                        throw new IOException("segment download failed");
                    }
                    if (st.state == Seg.EMPTY) {
                        // r194：该片已被淘汰/重试释放，不能再干等下去（否则这个请求线程会永久挂住）
                        releaseReader(st);
                        throw new IOException("segment released");
                    }
                    try {
                        s.lock.wait(500);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("interrupted");
                    }
                }
            }
        }

        @Override
        public void close() {
            closed = true;
            Seg st = seg;
            synchronized (s.lock) {
                releaseReader(st);
                s.lock.notifyAll();
            }
        }

        /** r194：读者退场 → 计数减一；无人再读且该片已下完时释放下载增量缓冲。 */
        private void releaseReader(Seg st) {
            if (released) {
                return;
            }
            released = true;
            if (st == null) {
                return;
            }
            synchronized (s.lock) {
                if (st.readers > 0) {
                    st.readers--;
                }
                if (st.readers == 0 && st.state != Seg.LOADING) {
                    // grow 与 data 可能是同一数组：置空 grow 不影响 data 持有的整片
                    st.grow = null;
                }
                s.lock.notifyAll();
            }
        }
    }

    /**
     * r201：调度下载——<b>深度（缓冲余量）与并发（连接数）解耦</b>。
     *
     * <p>旧实现只有一个「窗口 W」：既当并发数用，又当缓冲深度用，
     * 而自适应公式算出来的 W 回答的是「要开几条连接才喂得饱码率」。
     * CDN 越快 ⇒ W 越小 ⇒ 缓冲越薄：W=1 时每片都是「播放头点名才开下」，
     * 提前量≈0，源站一抖就卡顿（IJK/ffmpeg 串行消费切片，正是最吃亏的那个）。</p>
     *
     * <p>现在拆成两件事：</p>
     * <ul>
     *   <li><b>并发</b>：预取同时在飞数 = 自适应窗口 W（再留一个名额给播放头）；</li>
     *   <li><b>深度</b>：播放头之前铺多少片已就绪 = {@code s.depth}
     *       （按目标缓冲秒数换算，再受预取内存预算约束）。</li>
     * </ul>
     *
     * <p>播放头点名的那一片永远优先开下，不与预取抢名额。</p>
     */
    private void schedule(Session s, int from) {
        List<Integer> head = new ArrayList<>();
        List<Integer> pre = new ArrayList<>();
        int capLogged = -1;
        int capPrev = -1;
        synchronized (s.lock) {
            if (s.closed) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            // ① 播放头要点名的那一片：优先开下
            Seg hs = s.states.get(from);
            if (hs == null) {
                hs = new Seg();
                s.states.put(from, hs);
            }
            // ★ r229：失败的片冷却后可重试（旧实现 FAILED 永久跳过，播放头到它只能 302 回源）
            if (hs.state == Seg.FAILED && now - hs.failedAt >= SEG_RETRY_AFTER_MS) {
                hs.state = Seg.EMPTY;
                hs.attempts = 0;
                hs.queued = false;
            }
            // ★ r229：playerOwned 的片不再排头片下载（302 已交给播放器，避免重复下载）
            if (hs.state == Seg.EMPTY && !hs.queued && !hs.playerOwned) {
                hs.queued = true;
                head.add(from);
            }
            // ② 深度预取：铺到 from+depth 为止，并发不超过自适应窗口
            int limit = Math.min(s.segs.size(), from + Math.max(1, s.depth));
            int cap = prefetchCapNow(s);
            if (cap != s.lastLoggedCap) {
                capPrev = s.lastLoggedCap;
                capLogged = cap;
                s.lastLoggedCap = cap;
            }
            for (int i = from + 1; i <= limit && s.prefetchInflight < cap; i++) {
                Seg st = s.states.get(i);
                if (st == null) {
                    st = new Seg();
                    s.states.put(i, st);
                }
                // r225-B2β：已 302 交给播放器的片不再预取
                if (st.playerOwned) {
                    continue;
                }
                // ★ r229：最终失败的片冷却后重新排队（不再永久 FAILED）
                if (st.state == Seg.FAILED && now - st.failedAt >= SEG_RETRY_AFTER_MS) {
                    st.state = Seg.EMPTY;
                    st.attempts = 0;
                    st.queued = false;
                }
                // ★ r229：刚被内存预算淘汰（窗口内）的片有冷却期，避免 淘汰→重排→再淘汰 抖动
                if (st.state == Seg.EMPTY && st.evictedAt > 0
                        && now - st.evictedAt < SEG_RETRY_AFTER_MS) {
                    continue;
                }
                if (st.state == Seg.EMPTY && !st.queued) {
                    st.queued = true;
                    pre.add(i);
                    s.prefetchInflight++;
                }
            }
        }
        if (capLogged >= 0) {
            LOG.i("[pref] cap " + capPrev + "->" + capLogged + " sk=" + shortSk(s.sk)
                    + " errs=" + s.recentErrors()
                    + " suspect=" + (s.perIpSuspect ? 1 : 0)
                    + " sup=" + (s.prefetchSuppressed ? 1 : 0)
                    + " boost=" + (s.slowBoost ? (s.slowBoostHi ? 2 : 1) : 0)
                    + " depth=" + s.depth);
        }
        for (final Integer i : head) {
            submitDownload(s, i, false);
        }
        for (final Integer i : pre) {
            submitDownload(s, i, true);
        }
    }

    /**
     * r225-D1：最近活跃会话的估算码率（Mbps），未知返回 0。
     *
     * <p>预取在每次下载完一片后用 {@code 片字节*8/EXTINF时长} 估出 {@code s.bitrateMbps}，
     * 这是 HLS 源唯一可靠的「内容码率」来源（清单无 BANDWIDTH、Exo 在代理路径下不给 media 时长）。
     * Exo 侧 {@code [seg]} 的 {@code segKbps} 拿不到时用它补位，避免 {@code cls} 永远是 unknown。</p>
     */
    public static double currentBitrateMbps() {
        try {
            PrefetchManager m = get();
            if (m == null) {
                return 0;
            }
            double best = 0;
            synchronized (m.sessions) {
                for (Session s : m.sessions.values()) {
                    if (s != null && s.bitrateMbps > best) {
                        best = s.bitrateMbps;
                    }
                }
            }
            return best;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * r201：预取并发上限。
     *
     * <p>r202：不再由自适应窗口 W 推导。原来的 {@code cap = W - 1}（下限 1）在源站很快时
     * 会退化成 {@code cap = 1}——实测 {@code win=1} 恒定，于是深度 4 片只能串行铺，
     * 缓冲永远补不满。现在预取并发独立取 {@link #PREFETCH_CONCURRENCY}，
     * 只受单 host 名额（给播放头留一个）与近期错误约束。</p>
     */
    private static int prefetchCap(Session s) {
        // ★ r225-B1 已删除（2026-11-16 用户拍板）：原先「冷启动 8s 内不预取」。
        //   实测无收益（有/无 B1 的首帧中位数都是 4.2s），也无害（23:35 的 4 次起播后卡顿
        //   全部发生在 cold=0 的窗口，真凶是 B4 的 800ms 回源，已另行回退）。
        //   故回到「一开始就正常预取」，减少一层状态判断。COLD_WINDOW_MS 仅保留给 cold= 日志。
        // ★ r234/r235：慢源一档 3→5、二档 5→7（+头片 1 ≤ MAX_PER_HOST=8），
        //   12s 无慢信号 / 错误恢复后回落 3。
        int base = s.slowBoostHi ? SLOW_BOOST_CONCURRENCY_HI
                : (s.slowBoost ? SLOW_BOOST_CONCURRENCY : PREFETCH_CONCURRENCY);
        int cap = Math.min(base, MAX_PER_HOST - 1);
        if (cap < 1) {
            cap = 1;
        }
        // 源站不稳时收敛并发，避免「一片失败带崩一片」。
        // ★ r237：从「一刀切砍到 1/2」改为「每次失败只降一档」：
        //   2359 日志里一次 `failed to connect` / `SSL handshake timed out` / `read deadline`
        //   就把 7 路砍到 2 路，整段峰值后掉速；实际上同片重试（MAX_SEG_ATTEMPTS=3）后多数能成功。
        //   现在 errs=1 → 7→5、errs>=2 → 7→3（一档 cap 5 时是 5→3 / 5→2；基线 3 → 2 / 1）。
        //   错误窗口本身在 r229 是 10s，并在 r237 加了「成功 2 片抵消 1 个失败」的加速衰减。
        int errs = s.recentErrors();
        if (errs >= 2) {
            cap = Math.min(cap, Math.max(1, (cap * 2) / 3));
        } else if (errs >= 1) {
            cap = Math.min(cap, Math.max(2, cap - 2));
        }
        // ★ r238：per-IP 疑似时下限从 2 提到 3 —— 032 实证 cap=2 的聚合吞吐(371/382KB/s)
        //   比 cap=7(484KB/s) 更差；既然加了连接聚合没涨，就没必要砍到 2。
        if (s.perIpSuspect) {
            cap = Math.min(cap, Math.max(3, cap / 2));
        }
        return cap;
    }

    /**
     * ★ r235：记录一次慢信号（时间窗用；调用方需持有 s.lock）。
     */
    private static void noteSlowSignal(Session s, String desc) {
        s.lastSlowSigMs = SystemClock.elapsedRealtime();
        s.slowSigCount = Math.min(9, s.slowSigCount + 1);
        s.lastSlowDesc = desc;
    }

    /**
     * ★ r235：按「时间窗 + 滞回」刷新慢源加速档位（调用方需持有 s.lock）。
     *
     * <ul>
     *   <li>一档（cap 5）：最近 {@link #SLOW_BOOST_ENTER_WINDOW_MS} 内慢信号 ≥
     *       {@link #SLOW_BOOST_ENTER_SLOW}，或连续 2 个慢信号（起播即慢时尽快提并发）；</li>
     *   <li>二档（cap 7）：一档已生效且窗内慢信号 ≥ {@link #SLOW_BOOST_ENTER_SLOW2}；
     *       回落需降到 {@link #SLOW_BOOST_HELDOWN_SLOW} 以下（滞回）；</li>
     *   <li>退出：距最近一次慢信号超过 {@link #SLOW_BOOST_EXIT_QUIET_MS} → 回 3。</li>
     * </ul>
     */
    private static void refreshSlowBoost(Session s) {
        long now = SystemClock.elapsedRealtime();
        if (s.lastSlowSigMs < 0 || now - s.lastSlowSigMs > SLOW_BOOST_ENTER_WINDOW_MS) {
            s.slowSigCount = 0;
        }
        if (s.prefetchSuppressed || s.recentErrors() >= 2) {
            // 抑制/错误优先：由 prefetchCapNow / prefetchCap 降档接管
            s.slowBoost = false;
            s.slowBoostHi = false;
            return;
        }
        boolean quiet = s.lastSlowSigMs < 0 || now - s.lastSlowSigMs > SLOW_BOOST_EXIT_QUIET_MS;
        if (quiet) {
            if (s.slowBoost) {
                s.slowBoost = false;
                s.slowBoostHi = false;
                LOG.i("[pref] slowBoost tier=0 sk=" + shortSk(s.sk)
                        + " reason=quiet " + SLOW_BOOST_EXIT_QUIET_MS + "ms");
            }
            return;
        }
        int n = s.slowSigCount;
        boolean enter = s.slowBoost || n >= SLOW_BOOST_ENTER_SLOW;
        if (!enter) {
            return;
        }
        if (!s.slowBoost) {
            s.slowBoost = true;
            s.slowBoostHi = false;
            LOG.i("[pref] slowBoost tier=1 sk=" + shortSk(s.sk) + " sig=" + n
                    + " cap=" + SLOW_BOOST_CONCURRENCY + " " + s.lastSlowDesc);
        }
        boolean up = !s.slowBoostHi && n >= SLOW_BOOST_ENTER_SLOW2;
        boolean down = s.slowBoostHi && n < SLOW_BOOST_HELDOWN_SLOW;
        if (up) {
            s.slowBoostHi = true;
            LOG.i("[pref] slowBoost tier=2 sk=" + shortSk(s.sk) + " sig=" + n
                    + " cap=" + SLOW_BOOST_CONCURRENCY_HI);
        } else if (down) {
            s.slowBoostHi = false;
            LOG.i("[pref] slowBoost tier=1 sk=" + shortSk(s.sk) + " sig=" + n
                    + " cap=" + SLOW_BOOST_CONCURRENCY + " reason=holddown");
        }
    }

    /**
     * ★ r234：慢源自适应首字节等待。
     * 检测到慢源（slowBoost，含一/二档）时 1500→{@link #SLOW_FIRST_BYTE_WAIT_MS}：
     * 1549 日志里 7 次 redir 全是 wait=1500–1504ms（命中上限），且慢站（ffzy 线）TTFB 长，
     * 1.5s 一到就 302 回源 → 播放器单连接直连 + r229 取消在飞预取 ⇒ 丢掉唯一的并发。
     * 健康源仍然维持原 1500ms 两档（不改变原有低延迟回退）。
     */
    private static long firstByteWaitMs(Session s, boolean first) {
        if (s.slowBoost) {
            return SLOW_FIRST_BYTE_WAIT_MS;
        }
        return first ? FIRST_BYTE_WAIT_FIRST_MS : FIRST_BYTE_WAIT_AFTER_MS;
    }

    /**
     * ★ r229：此刻实际允许的预取并发（含 suppress 冷却 / 试探）。
     *
     * <p>旧实现：{@code prefetchSuppressed=true} 后整个会话 {@code cap=0} 永久停止预取
     * （高峰期前几片等不到首字节被 302 后恰好命中 suppress 条件，之后全由播放器单连接直连
     * 源站 → 长时间低速 + 卡顿）。现在冷却 {@link #SUPPRESS_RETRY_MS} 后放 1 片试探，
     * 连续成功 {@link #SUPPRESS_RECOVER_OK} 片即解除抑制；试探失败则回到冷却。</p>
     */
    private static int prefetchCapNow(Session s) {
        if (s.prefetchSuppressed) {
            return SystemClock.elapsedRealtime() < s.suppressProbeAt ? 0 : 1;
        }
        return prefetchCap(s);
    }

    /** r229：把 suppress 评估基线挪到当前（恢复后不会被旧的低命中数据立刻再压死）。 */
    private static void resetSuppressBaseline(Session s) {
        s.supBaseReq = s.stat.req.get();
        s.supBaseDl = s.stat.dlBytes.get();
        s.supBaseServed = s.stat.servedBytes.get();
        s.supBaseRedir = s.stat.redirect.get();
    }

    /** r201：预取任务收尾——释放名额并把深度补回去。 */
    private void onPrefetchDone(Session s) {
        synchronized (s.lock) {
            if (s.prefetchInflight > 0) {
                s.prefetchInflight--;
            }
        }
        try {
            schedule(s, s.cursor);
        } catch (Throwable ignored) {
        }
    }

    /** r201：把下载任务丢进线程池（r200：预取下载任务计数）。 */
    private void submitDownload(final Session s, final int index, final boolean prefetch) {
        s.stat.dlReq.incrementAndGet();
        globalStat(playerTag).dlReq.incrementAndGet();
        try {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    download(s, index, prefetch);
                }
            });
        } catch (Throwable t) {
            LOG.d("prefetch submit fail: " + t.getMessage());
            synchronized (s.lock) {
                Seg st = s.states.get(index);
                if (st != null) {
                    st.queued = false; // r201：提交失败要放开排队标记，否则这一片永远排不上
                }
            }
            if (prefetch) {
                onPrefetchDone(s);
            }
        }
    }

    private void download(final Session s, final int index, final boolean prefetch) {
        Seg st = null;
        boolean skip = false;
        synchronized (s.lock) {
            if (s.closed) {
                skip = true;
            } else {
                st = s.states.get(index);
                if (st == null) {
                    st = new Seg();
                    s.states.put(index, st);
                }
                if (st.state != Seg.EMPTY || st.playerOwned) {
                    skip = true; // 已经有人在下了 / 已经下过 / 已交给播放器自取（r229：头片也不再重复下）
                } else {
                    st.state = Seg.LOADING;
                    st.evictedAt = 0;
                }
            }
        }
        if (skip) {
            synchronized (s.lock) {
                if (st != null) {
                    st.queued = false;
                }
            }
            if (prefetch) {
                // r201：名额释放（放在锁外，避免在锁内做调度）
                onPrefetchDone(s);
            }
            return;
        }

        M3u8PrefetchPlan.Segment seg = s.segs.get(index - 1);
        Semaphore hs = hostSemaphore(s.host);
        boolean globalHeld = false;
        boolean hostHeld = false;
        try {
            if (!global.tryAcquire(30, TimeUnit.SECONDS)) {
                throw new IOException("global busy");
            }
            globalHeld = true;
            if (!hs.tryAcquire(30, TimeUnit.SECONDS)) {
                throw new IOException("host busy");
            }
            hostHeld = true;

            long t0 = System.currentTimeMillis();
            byte[] data = fetchStreaming(s, st, seg.url);
            long dt = Math.max(1, System.currentTimeMillis() - t0);
            // r200：下载侧度量（成功/字节）
            s.stat.dlOk.incrementAndGet();
            s.stat.dlBytes.addAndGet(data.length);
            globalStat(playerTag).dlOk.incrementAndGet();
            globalStat(playerTag).dlBytes.addAndGet(data.length);
            // r202：同一片第二次下载（曾被淘汰后又回跳/切播放器要用）记为重复下载，
            //   用于量化「缓存不跨 seek 复用」到底浪费了多少流量。
            if (index >= 1 && index < s.doneOnce.length && s.doneOnce[index]) {
                s.stat.dupBytes.addAndGet(data.length);
                globalStat(playerTag).dupBytes.addAndGet(data.length);
            } else if (index >= 1 && index < s.doneOnce.length) {
                s.doneOnce[index] = true;
            }

            synchronized (s.lock) {
                st.state = Seg.DONE;
                st.data = data;
                st.size = data.length;
                st.queued = false; // r201：下载结束，释放排队标记（失败重试需要能再次被调度）
                st.failedAt = 0;
                st.evictedAt = 0;
                // ★ r229：suppress 冷却后试探成功 → 连续 N 片即解除抑制（旧实现一票永久停预取）
                if (s.prefetchSuppressed) {
                    s.suppressProbeOk++;
                    if (s.suppressProbeOk >= SUPPRESS_RECOVER_OK) {
                        s.prefetchSuppressed = false;
                        s.suppressProbeOk = 0;
                        resetSuppressBaseline(s);
                        LOG.i("[pref] suppress off sk=" + shortSk(s.sk)
                                + " after=" + SUPPRESS_RECOVER_OK + " probe ok");
                    }
                }
                // r201：实测平均/最大片字节（供 targetDepth 按内存预算算深度）
                s.segBytesSum += data.length;
                s.segCount++;
                if (data.length > s.segBytesMax) {
                    s.segBytesMax = data.length;
                }
                if (st.readers == 0) {
                    // r194：没人读这一片 → 释放下载增量缓冲（data 已持有整片）
                    st.grow = null;
                }
                double bpm = data.length / (double) dt;
                s.ewmaBpm = s.ewmaBpm <= 0 ? bpm : (s.ewmaBpm * 0.7 + bpm * 0.3);
                if (seg.durationSec > 0) {
                    double est = data.length * 8.0 / (seg.durationSec * 1e6);
                    s.bitrateMbps = s.bitrateMbps <= 0 ? est : (s.bitrateMbps * 0.85 + est * 0.15);
                }
                store(s, index, data.length, data);
                s.record(false);
                // ★ r234：慢分片检测 —— 单片下载墙钟 > 媒体时长×1.05（或码率未知时吞吐 < 估算×0.8）
                //   r235：改为时间窗 + 滞回 + 二档（见 noteSlowSignal / refreshSlowBoost）
                boolean slowSeg;
                if (seg.durationSec > 0) {
                    slowSeg = dt > (long) (seg.durationSec * 1000L * 1.05);
                } else {
                    double kbps = data.length * 8.0 / dt;
                    slowSeg = s.bitrateMbps > 0 && kbps < s.bitrateMbps * 1000 * 0.8;
                }
                if (slowSeg) {
                    noteSlowSignal(s, "segSlow dt=" + dt + "ms dur=" + (long) (seg.durationSec * 1000) + "ms");
                }
                refreshSlowBoost(s);
                // ★ r236/r238：速率+并发环（同段对照、聚合吞吐口径）；见 evaluateIpSuspect
                notePerConnRate(s, data.length / (double) dt, s.prefetchInflight + 1);
                adapt(s);
                s.lock.notifyAll();
            }
        } catch (Throwable e) {
            // ★ r229：302 回源后主动取消本片在飞的预取——不算失败、不计错误窗口、不重试。
            final boolean ownedCancel = st.playerOwned && e != null && "player owned".equals(e.getMessage());
            if (!ownedCancel) {
                s.stat.dlFail.incrementAndGet();
                globalStat(playerTag).dlFail.incrementAndGet();
            }
            boolean retryBackoff = false;
            synchronized (s.lock) {
                st.attempts++;
                st.queued = false; // r201：失败也要释放排队标记，否则这一片再也不会被重新调度
                if (ownedCancel) {
                    // 这一片已交给播放器自取：释放增量缓冲，状态回 EMPTY（playerOwned 保持）
                    st.grow = null;
                    st.length = 0;
                    if (st.state != Seg.DONE) {
                        st.state = Seg.EMPTY;
                    }
                } else if (st.attempts < MAX_SEG_ATTEMPTS && !s.closed) {
                    st.state = Seg.EMPTY; // r229：初次 + 2 次重试（旧实现只重试 1 次）
                    st.evictedAt = 0;
                    retryBackoff = true;
                } else {
                    st.state = Seg.FAILED;
                    st.failedAt = SystemClock.elapsedRealtime(); // r229：冷却后可重排，不再永久 FAILED
                    if (st.readers == 0) {
                        // r194：失败的片不再需要增量缓冲
                        st.grow = null;
                    }
                }
                if (!ownedCancel) {
                    s.record(true);
                    // ★ r234/r235：近期错误 ≥2 → 立即解除慢源加速（错误降档由 prefetchCap 接管，cap→1）
                    if (s.slowBoost && s.recentErrors() >= 2) {
                        s.lastSlowSigMs = -1L;
                        s.slowSigCount = 0;
                        s.slowBoost = false;
                        s.slowBoostHi = false;
                        LOG.i("[pref] slowBoost tier=0 sk=" + shortSk(s.sk)
                                + " reason=errs:" + s.recentErrors());
                    }
                }
                if (s.prefetchSuppressed && !ownedCancel) {
                    // 试探失败：回到冷却，等下一轮（不解除抑制）
                    s.suppressProbeOk = 0;
                    s.suppressProbeAt = SystemClock.elapsedRealtime() + SUPPRESS_RETRY_MS;
                }
                adapt(s);
                s.lock.notifyAll();
            }
            if (retryBackoff) {
                try {
                    Thread.sleep(RETRY_BACKOFF_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
            if (!ownedCancel) {
                LOG.d("prefetch seg " + index + " fail: " + e.getMessage());
            }
        } finally {
            if (hostHeld) {
                hs.release();
            }
            if (globalHeld) {
                global.release();
            }
            if (prefetch) {
                // r201：预取任务收尾——释放名额，并把深度补回去（否则名额永远卡住，深度形同虚设）
                onPrefetchDone(s);
            }
        }
    }

    /** 下载整片，同时把到达的字节追加进 {@code st.grow}，让 /seg 可以边下边发。 */
    private byte[] fetchStreaming(Session s, Seg st, String url) throws IOException {
        Request.Builder rb = new Request.Builder().url(url).headers(s.okHeaders).get();
        Response resp = http.newCall(rb.build()).execute();
        try {
            int code = resp.code();
            if (code != 200 && code != 206) {
                throw new IOException("HTTP " + code);
            }
            ResponseBody body = resp.body();
            if (body == null) {
                throw new IOException("empty body");
            }
            long len = body.contentLength();
            int cap = len > 0 && len <= MAX_SEGMENT_BYTES ? (int) len : 65536;
            synchronized (s.lock) {
                st.grow = new byte[cap];
                st.length = 0;
            }
            InputStream in = body.byteStream();
            byte[] buf = new byte[16384];
            int total = 0;
            long deadline = System.currentTimeMillis() + SEG_DOWNLOAD_DEADLINE_MS;
            int n;
            // ★ r229：等待响应头期间已被 302 交给播放器 → 直接放弃（避免同片下两遍）
            if (st.playerOwned) {
                throw new IOException("player owned");
            }
            while ((n = in.read(buf)) > 0) {
                if (s.closed) {
                    throw new IOException("session closed");
                }
                if (st.playerOwned) {
                    throw new IOException("player owned");
                }
                synchronized (s.lock) {
                    if (st.grow == null || total + n > st.grow.length) {
                        int want = total + n;
                        int next = Math.max(want, st.grow == null ? 65536 : st.grow.length + st.grow.length / 2);
                        byte[] bigger = new byte[next];
                        if (st.grow != null) {
                            System.arraycopy(st.grow, 0, bigger, 0, total);
                        }
                        st.grow = bigger;
                    }
                    System.arraycopy(buf, 0, st.grow, total, n);
                    total += n;
                    st.length = total;
                    s.lock.notifyAll();
                }
                if (total > MAX_SEGMENT_BYTES) {
                    throw new IOException("segment too large");
                }
                if (System.currentTimeMillis() > deadline) {
                    throw new IOException("read deadline");
                }
            }
            if (total == 0) {
                throw new IOException("empty segment");
            }
            // r225（A1）：st.grow 可能已被 releaseSeg() / releaseReader() / abort() 置 null，
            //   旧代码在 s.lock 之外读 st.grow.length ⇒ NullPointerException（"Attempt to get length of null array"）。
            //   真机已两次复现（Log-1 20:56:40 seg 636/637、Log-3 21:36:17 seg 411）：
            //   整片字节其实已经收完，却因为这个 NPE 走 catch → 置回 EMPTY → 再下一遍，白烧带宽。
            //   改为锁内取引用：要么正常返回，要么抛语义明确的 "buffer released"。
            synchronized (s.lock) {
                if (st.grow == null) {
                    throw new IOException("buffer released");
                }
                return st.grow.length == total ? st.grow : Arrays.copyOf(st.grow, total);
            }
        } finally {
            resp.close();
        }
    }

    private void store(Session s, int index, long size, byte[] data) {
        synchronized (s.lock) {
            Seg st = s.states.get(index);
            if (st == null) {
                // r194：该片已被淘汰或会话已重置 —— 不再缓存，直接丢弃（否则又挂回 states）
                return;
            }
            st.data = data;
            s.lru.put(index, retainedOf(st));
            evictIfNeeded(s);
        }
    }

    /** r194：该片当前真实占用的堆字节（data 与 grow 指向同一数组时只算一次）。 */
    private static long retainedOf(Seg st) {
        if (st == null) {
            return 0;
        }
        long n = 0;
        if (st.data != null) {
            n += st.data.length;
        }
        if (st.grow != null && st.grow != st.data) {
            n += st.grow.length;
        }
        return n;
    }

    /** r194：会话内真实占用合计（直接扫 states，不再依赖可能漂移的记账值）。 */
    private static long totalRetained(Session s) {
        long n = 0;
        for (Seg st : s.states.values()) {
            n += retainedOf(st);
        }
        return n;
    }

    /**
     * r194：超出 {@link #SESSION_MEMORY_BUDGET} 时淘汰播放头之后的旧片，并**真正释放字节**。
     *
     * <p>旧实现只把 {@code st.data} 置空，而 {@code st.grow} 仍引用着同一个数组
     * （Content-Length 命中时 data 与 grow 就是同一块），一字节都没释放；
     * 同时 {@code s.states} 只增不减，于是整部已播视频的分片全部滞留在堆上，
     * 按码率线性增长（实测约 13MB/min），最终 Java 堆 OOM、进程被杀。</p>
     */
    /**
     * r201：超出内存预算时淘汰。
     *
     * <p>r202：改成<b>「离播放头最远优先」</b>的单级策略（r201 是「先已播、再窗口外、最后窗口内」）。
     * 理由：旧的「已播过的一律先扔」在回跳/seek 时会立刻把刚播过的片全丢掉，
     * 而 r202 的取舍是<b>复用优先</b>——回跳、切播放器（Exo↔IJK）都希望附近几片还在内存里。
     * 按距离淘汰天然满足两点：</p>
     * <ul>
     *   <li>播放头<b>前后各留一片近邻</b>，回跳一两片不用回源；</li>
     *   <li>内存吃紧时先丢最远的（无论是往前预取的尾巴，还是很久以前播过的老片）。</li>
     * </ul>
     */
    private void evictIfNeeded(Session s) {
        // ① 预取缓冲单独有预算（12MB）：超了先丢「播放头之前」里离得最远的那片。
        while (prefetchRetained(s) > PREFETCH_MEM_BUDGET) {
            if (!evictFarthest(s, true)) {
                break; // 剩下的都在发送/下载中，动不了
            }
        }
        // ② 会话总预算（16MB 硬顶）：这时才允许动播放头之前的片（远的先走）。
        while (true) {
            s.totalBytes = totalRetained(s);
            if (s.totalBytes <= SESSION_MEMORY_BUDGET) {
                return;
            }
            if (!evictFarthest(s, false)) {
                return; // 没有可淘汰的（都在播放头附近，或正在发送/下载）
            }
        }
    }

    /**
     * r201：预取缓冲（index &gt; cursor 的已就绪片）当前占用的字节。
     *
     * <p>要持锁读：{@code s.lru} 是普通 LinkedHashMap，可能正在被下载线程改。</p>
     */
    private static long prefetchRetained(Session s) {
        synchronized (s.lock) {
            long n = 0;
            for (Map.Entry<Integer, Long> e : s.lru.entrySet()) {
                if (e.getKey() > s.cursor) {
                    n += e.getValue() == null ? 0L : e.getValue();
                }
            }
            return n;
        }
    }

    /**
     * r202：淘汰「离播放头最远」的一片。
     *
     * <p>距离＝{@code |index - cursor|}，播放头前后一视同仁——这样回跳复用与
     * 预取深度是同一把尺子，不需要两套规则。</p>
     *
     * <p>r229：淘汰后若这一片仍落在「会被重新调度」的区间（{@code cursor < idx <= cursor+depth}），
     * 保留条目并置 EMPTY + {@code evictedAt}，<b>冷却 SEG_RETRY_AFTER_MS 后可重排</b>
     * （旧实现标 FAILED 永久不再预取；大码率片触发 12MB 预算淘汰后，那些片到播放头时
     * 永远只能 302 回源 → 一段好一段差）。区间外的直接移出 states（r194 语义，避免无界增长）。</p>
     *
     * @param aheadOnly true＝只在 {@code idx > cursor} 的预取片里挑（预取预算超了时用，
     *                  避免把播放头之前的回跳复用片也一起清掉）
     */
    private boolean evictFarthest(Session s, boolean aheadOnly) {
        int worst = -1;
        int worstDist = -1;
        for (Map.Entry<Integer, Long> e : s.lru.entrySet()) {
            int idx = e.getKey();
            if (aheadOnly && idx <= s.cursor) {
                continue;
            }
            Seg st = s.states.get(idx);
            if (st != null && (st.readers > 0 || st.state == Seg.LOADING)) {
                continue; // 正在流式发送 / 正在下载，不能动
            }
            int dist = Math.abs(idx - s.cursor);
            if (dist > worstDist || (dist == worstDist && idx > worst)) {
                worstDist = dist;
                worst = idx;
            }
        }
        if (worst < 0) {
            return false;
        }
        boolean inScheduleWindow = worst > s.cursor
                && worst <= s.cursor + Math.max(1, s.depth);
        s.lru.remove(worst);
        if (inScheduleWindow) {
            LOG.i("[pref] evictInWindow idx=" + worst + " cursor=" + s.cursor
                    + " dist=" + worstDist + " depth=" + s.depth
                    + " preKB=" + (prefetchRetained(s) / 1024));
        }
        releaseSeg(s, s.states.get(worst), worst, inScheduleWindow);
        return true;
    }

    /**
     * r201：真正释放一片的字节（r194 的语义，抽成方法便于复用）。
     *
     * @param failed true＝<b>保留</b>条目并置 EMPTY + {@code evictedAt}——它还在深度窗口里，
     *               r229 起冷却 {@link #SEG_RETRY_AFTER_MS} 后可重排（不再永久 FAILED；
     *               冷却期防止「淘汰 → 重排 → 再淘汰」的抖动）。
     *               false＝回到 EMPTY 并把条目移出 states（r194：条目真正移出，避免 states 无界增长）。
     */
    private void releaseSeg(Session s, Seg st, int idx, boolean failed) {
        if (st == null) {
            return;
        }
        st.data = null;
        st.grow = null;
        st.length = 0;
        st.size = 0;
        st.queued = false;
        if (failed) {
            st.state = Seg.EMPTY;   // r229：不再是永久 FAILED，冷却后可重排
            st.evictedAt = SystemClock.elapsedRealtime();
            return; // 保留条目，只放掉字节
        }
        st.state = Seg.EMPTY;
        s.states.remove(idx); // r194：条目真正移出，避免 states 无界增长
    }

    /**
     * ★ r236/r238：记录一片的「单连接吞吐 + 当时的并发数」到环（调用方需持有 s.lock）。
     *
     * <p>r238 起同时记并发数：per-IP 限速的本质是「聚合吞吐不随并发增长」，
     * 只看单连接吞吐会把「链路总带宽饱和（多开连接自然按比例分薄）」误判成限速
     * —— 032 日志实证 `sk=6bedcb cap=7 时聚合 484KB/s，压到 cap=2 反而 371/382KB/s`。</p>
     */
    private static void notePerConnRate(Session s, double bpm, int conc) {
        if (bpm <= 0 || Double.isNaN(bpm) || Double.isInfinite(bpm)) {
            return;
        }
        int i = s.r236RingPos % s.r236RateRing.length;
        s.r236RateRing[i] = bpm;
        s.r236ConcRing[i] = conc <= 0 ? 1 : conc;
        s.r236RingPos++;
        if (s.r236RingCount < s.r236RateRing.length) {
            s.r236RingCount++;
        }
    }

    /**
     * ★ r236：重做 perIpSuspect 判定（调用方需持有 s.lock）。
     *
     * <p>旧实现（r202 起）：{@code sampleW4 < sampleW2 * 0.575}，其中 sampleW2 是 window==2 时的
     * <b>首样本</b>、sampleW4 是 window&gt;=4 时的 EWMA —— 两者不是同一时段（高峰前快、后慢
     * 会被误报，2315 日志两次：w2=100 w4=54 / w2=659 w4=117），一旦置真 cap 压到 2 且保留 120s。</p>
     *
     * <p>r236：同段相邻两段比较（替代早期/后期非同段样本）。</p>
     *
     * <p>★ r238：<b>改成聚合吞吐口径</b>。per-IP 限速的判据应是「并发上去、聚合没上去」，
     * 而不是「单连接变慢」——链路饱和时后者必然发生。做法：取环里最近样本，
     * 按并发分组：高并发（≥{@link #IP_HIGH_CONC}）与低并发（≤{@link #IP_LOW_CONC}）各算
     * 聚合吞吐 = 单连接吞吐 × 并发；仅当两组样本都 ≥2 片、且
     * {@code aggHigh < aggLow × IP_SCALE_RATIO(1.05)}（加了连接聚合却没涨）且连续 2 次成立才置真。</p>
     *
     * <p>置真后保留 {@link #IP_SUSPECT_HOLD_MS}(60s) 自动清除并清空环重采；
     * 抑制时 `cap` 下限从 2 提高到 3（032 实证 cap=2 比 cap=7 更慢，没必要砍那么狠）。</p>
     */
    private static void evaluateIpSuspect(Session s) {
        long now = SystemClock.elapsedRealtime();
        boolean suspect = s.perIpSuspect;
        if (suspect && s.perIpSuspectAt > 0 && now - s.perIpSuspectAt >= IP_SUSPECT_HOLD_MS) {
            suspect = false;
            s.perIpSuspect = false;
            s.perIpSuspectAt = 0L;
            s.r236RingPos = 0;
            s.r236RingCount = 0;
            s.r236LowStreak = 0;
            LOG.i("[pref] ipSuspect clear sk=" + shortSk(s.sk) + " hold=" + IP_SUSPECT_HOLD_MS + "ms");
        }
        if (!suspect && s.r236RingCount >= IP_RING_SIZE) {
            int n = s.r236RateRing.length;
            double hiSum = 0, loSum = 0;
            int hiN = 0, loN = 0;
            for (int k = 0; k < n; k++) {
                double bpm = s.r236RateRing[k];
                int conc = s.r236ConcRing[k];
                if (bpm <= 0 || conc <= 0) {
                    continue;
                }
                if (conc >= IP_HIGH_CONC) {
                    hiSum += bpm * conc;
                    hiN++;
                } else if (conc <= IP_LOW_CONC) {
                    loSum += bpm * conc;
                    loN++;
                }
            }
            if (hiN >= 2 && loN >= 2) {
                double aggHigh = hiSum / hiN;
                double aggLow = loSum / loN;
                s.r236RecentBpm = aggHigh;
                s.r236PrevBpm = aggLow;
                if (aggLow > 0 && aggHigh < aggLow * IP_SCALE_RATIO) {
                    s.r236LowStreak++;
                    if (s.r236LowStreak >= IP_SUSPECT_STREAK) {
                        suspect = true;
                        s.perIpSuspect = true;
                        s.perIpSuspectAt = now;
                        s.r236LowStreak = 0;
                        LOG.i("[pref] ipSuspect set sk=" + shortSk(s.sk)
                                + " aggHigh=" + String.format(java.util.Locale.US, "%.0f", aggHigh)
                                + " aggLow=" + String.format(java.util.Locale.US, "%.0f", aggLow)
                                + " scale=" + String.format(java.util.Locale.US, "%.2f", aggHigh / aggLow)
                                + " hiN=" + hiN + " loN=" + loN);
                    }
                } else {
                    s.r236LowStreak = 0;
                }
            } else {
                // 并发分组样本不足 → 不在本轮下结论（避免只剩单并发时的误判）
                s.r236LowStreak++;
                if (s.r236LowStreak >= IP_SUSPECT_STREAK * 4) {
                    s.r236LowStreak = 0;
                    s.r236RingPos = 0;
                    s.r236RingCount = 0;
                }
            }
        }
        if (suspect) {
            s.perIpSuspect = true;
        }
    }

    private void adapt(Session s) {
        // ★ r236：perIpSuspect 改同段对照（见 evaluateIpSuspect）
        evaluateIpSuspect(s);
        boolean suspect = s.perIpSuspect;
        int target = PrefetchController.targetWindow(s.bitrateMbps, s.speed(), s.ewmaBpm,
                s.window, s.recentErrors(), suspect);
        s.window = PrefetchController.clamp(target, 1, M3u8PrefetchPlan.HARD_MAX_WINDOW);
        // r201：深度单独算——按目标缓冲秒数换算成片数，再受预取内存预算约束。
        //   注意：这里用的是「实测片字节」，不是自适应窗口；
        //   窗口回答「几条连接喂得饱码率」，深度回答「播放头之前留多少缓冲」。
        //   用实测最大片字节算（而不是平均），保证最坏情况也不超内存预算。
        long segBytes = s.segBytesMax > 0 ? s.segBytesMax
                : (s.segCount > 0 ? s.segBytesSum / s.segCount : 0L);
        s.depth = PrefetchController.targetDepth(s.bitrateMbps, s.avgSegSec, segBytes,
                PREFETCH_MEM_BUDGET);
    }

    private static String mimeFor(String url) {
        String u = url == null ? "" : url.toLowerCase();
        int q = u.indexOf('?');
        if (q >= 0) {
            u = u.substring(0, q);
        }
        if (u.endsWith(".m4s") || u.endsWith(".mp4") || u.endsWith(".m4a")) {
            return "video/mp4";
        }
        if (u.endsWith(".aac")) {
            return "audio/aac";
        }
        if (u.endsWith(".vtt")) {
            return "text/vtt";
        }
        if (u.endsWith(".key") || u.endsWith(".bin")) {
            return "application/octet-stream";
        }
        return "video/mp2t";
    }

    /** 应用 Range；无 Range 返回 200 全量，有 Range 返回 206 片段。 */
    private static SegResult applyRange(String mime, byte[] data, String rangeHeader) {
        if (rangeHeader == null || !rangeHeader.startsWith("bytes=")) {
            return SegResult.full(mime, data);
        }
        try {
            String spec = rangeHeader.substring("bytes=".length()).trim();
            int dash = spec.indexOf('-');
            if (dash < 0) {
                return SegResult.full(mime, data);
            }
            String a = spec.substring(0, dash).trim();
            String b = spec.substring(dash + 1).trim();
            long total = data.length;
            long start;
            long end;
            if (a.isEmpty()) {
                // bytes=-N 取末尾 N 字节
                long n = Long.parseLong(b);
                start = Math.max(0, total - n);
                end = total - 1;
            } else {
                start = Long.parseLong(a);
                end = b.isEmpty() ? total - 1 : Long.parseLong(b);
            }
            if (start < 0) {
                start = 0;
            }
            if (end >= total) {
                end = total - 1;
            }
            if (start > end || start >= total) {
                return SegResult.full(mime, data);
            }
            byte[] slice = Arrays.copyOfRange(data, (int) start, (int) end + 1);
            return SegResult.partial(mime, slice, start, end, total);
        } catch (Throwable t) {
            return SegResult.full(mime, data);
        }
    }

    private void abort(Session s) {
        // r200：会话结束（释放 / 被新会话顶掉 / LRU 淘汰）时把度量并进全局桶，
        //   保证 Exo 与 IJK 的对比数据不会因为会话被顶掉而丢。
        if (!s.statMerged) {
            s.statMerged = true;
            globalStat(playerTag).merge(s.stat);
        }
        s.closed = true;
        synchronized (s.lock) {
            for (Seg st : s.states.values()) {
                st.data = null;
                st.grow = null; // r194：增量缓冲一并释放
                st.length = 0;
                st.size = 0;
                st.state = Seg.EMPTY;
            }
            s.states.clear();
            s.lru.clear();
            s.totalBytes = 0;
            s.lock.notifyAll();
        }
    }
}
