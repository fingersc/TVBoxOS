package com.github.tvbox.osc.ui.fragment;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.DiffUtil;

import com.github.catvod.crawler.Spider;
import com.google.gson.JsonObject;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.api.DanmakuApi;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.base.BaseLazyFragment;
import com.github.tvbox.osc.bean.ParseBean;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.Subtitle;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cache.CacheManager;
import com.github.tvbox.osc.cache.PlayProgressManager;
import com.github.tvbox.osc.cache.RoomDataManger;
import com.github.tvbox.osc.dlna.CastVideo;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.player.ExoPlayer;
import com.github.tvbox.osc.player.IjkMediaPlayer;
import com.github.tvbox.osc.player.MyVideoView;
import com.github.tvbox.osc.player.MusicPlaybackService;
import com.github.tvbox.osc.player.TrackInfo;
import com.github.tvbox.osc.player.TrackInfoBean;
import com.github.tvbox.osc.player.controller.VodController;
import com.github.tvbox.osc.player.danmu.DanmuLoadController;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.server.PrefetchManager;
import com.github.tvbox.osc.ui.adapter.SelectDialogAdapter;
import com.github.tvbox.osc.ui.activity.DetailActivity;
import com.github.tvbox.osc.ui.dialog.CastDeviceDialog;
import com.github.tvbox.osc.ui.dialog.DanmuSettingDialog;
import com.github.tvbox.osc.ui.dialog.EpisodeDialog;
import com.github.tvbox.osc.ui.dialog.SearchDanmuDialog;
import com.github.tvbox.osc.ui.dialog.SearchSubtitleDialog;
import com.github.tvbox.osc.ui.dialog.SelectDialog;
import com.github.tvbox.osc.ui.dialog.SubtitleDialog;
import com.github.tvbox.osc.util.AdBlocker;
import com.github.tvbox.osc.util.DefaultConfig;
import com.github.tvbox.osc.util.EpisodeDict;
import com.github.tvbox.osc.util.EpisodeMatchCore;
import com.github.tvbox.osc.util.EpisodeNameMatcher;
import com.github.tvbox.osc.util.EpisodeOnlineResolver;
import com.github.tvbox.osc.util.EpisodeResolveInitializer;
import com.github.tvbox.osc.util.FileUtils;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.sync.HistorySyncManager;
import com.github.tvbox.osc.sync.SyncScheduler;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.PlayerHelper;
import com.github.tvbox.osc.util.SourceQualityStore;
import com.github.tvbox.osc.util.SubtitleHelper;
import com.github.tvbox.osc.util.VideoParseRuler;
import com.github.tvbox.osc.util.XWalkUtils;
import com.github.tvbox.osc.util.parser.SuperParse;
import com.github.tvbox.osc.util.thunder.Jianpian;
import com.github.tvbox.osc.util.thunder.Thunder;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.lzy.okgo.OkGo;
import com.lzy.okgo.callback.AbsCallback;
import com.lzy.okgo.model.HttpHeaders;
import com.lzy.okgo.model.Response;
import com.obsez.android.lib.filechooser.ChooserDialog;
import com.orhanobut.hawk.Hawk;
import com.google.android.exoplayer2.text.Cue;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import org.jetbrains.annotations.NotNull;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.xwalk.core.XWalkJavascriptResult;
import org.xwalk.core.XWalkResourceClient;
import org.xwalk.core.XWalkSettings;
import org.xwalk.core.XWalkUIClient;
import org.xwalk.core.XWalkView;
import org.xwalk.core.XWalkWebResourceRequest;
import org.xwalk.core.XWalkWebResourceResponse;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.io.File;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import me.jessyan.autosize.AutoSize;
import master.flame.danmaku.ui.widget.DanmakuView;
import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkTimedText;
import xyz.doikki.videoplayer.player.AbstractPlayer;
import xyz.doikki.videoplayer.player.ProgressManager;
import xyz.doikki.videoplayer.player.VideoView;

import java.util.Collections;

public class PlayFragment extends BaseLazyFragment {
    private static final int MSG_PARSE_TIMEOUT = 100;
    private static final int MSG_RESOLVE_PLAY_URL_TIMEOUT = 101;
    private static final int MSG_SWITCH_LINE_PLAY_TIMEOUT = 102;
    /** 解析停滞检查：页面加载完仍探不到视频地址时，提前兜底换线路/换源。 */
    private static final int MSG_PARSE_STALL_CHECK = 103;
    /** P2（r153）：单次长卡顿（≥15s）即时检查 —— 不等恢复，卡满阈值就直接换源。 */
    private static final int MSG_STALL_SWITCH_CHECK = 104;
    private static final long RESOLVE_PLAY_URL_TIMEOUT_MS = 15 * 1000L;
    /**
     * r190：切线的"等到出画面"上限，20s → 10s。
     *
     * <p>1449 日志里两条 {@code switchLineTimeout cost=20095ms / 20059ms} 就吃掉
     * 了 40 秒，而同一份日志里成功起播的真实首帧是 1766~3267ms（新源）、
     * 慢源也只有 6114~12775ms —— 20s 纯属白等。10s 仍比最慢的成功首帧（12.8s）
     * 短一点，但配合 parseStall(5s) 与 stalls 自动切源，已经够用；
     * 继续拉长只会让用户多盯黑屏。</p>
     */
    private static final long SWITCH_LINE_PLAY_TIMEOUT_MS = 10 * 1000L;

    /**
     * ★ r215：「已建连但一直没出画面」的容忍轮数。
     *
     * <p><b>为什么需要</b>：把 {@code STATE_BUFFERING} 也算成「连上了」（见
     * {@link #isPlaybackAlive(int)}）之后，起播看门狗到点会放过它。若源正好停在
     * BUFFERING 且永远不出画面，这条看门狗就再也不判失败了；而卡顿看门狗的
     * {@code stallGateOpen} 只在 {@code STATE_PLAYING} 才置真，同样不生效 ——
     * 两条兜底同时失效，用户会无限黑屏。所以必须给一个<b>有界</b>容忍。</p>
     *
     * <p><b>取值 1</b>：最多再等一个 {@link #SWITCH_LINE_PLAY_TIMEOUT_MS} 窗口，
     * 总计 ≤20s。慢源全屏后重新缓冲通常在几秒内恢复，1 轮足够；
     * 取 2 会把最坏等待拉到 30s，反而比 r190 调短超时的初衷更差。</p>
     */
    private static final int MAX_BUFFERING_GRACE = 1;

    /*
     * ★ r225-C1：起播「进度感知」宽限。
     *
     * 为什么需要：r218b 撤掉「PREPARING 3s / dither 500ms」两个分支是对的 —— 它们只看
     *   **播放器状态**，无法区分「慢但在连」和「彻底不通」，实测四次超时一次没救下、净亏 7s。
     *   本轮补上当时缺的**可判定信号：字节增量**。状态不可判定，字节可判定。
     *
     * 判据：本轮看门狗武装后，HttpSegStats 的累计媒体字节同比涨了 ≥64KB，且播放器仍在
     *   STATE_PREPARING（已拿到 URL、正在取首片、还没出画面）⇒ 允许再等 5s，**最多一次**。
     *   最坏总等待 10s → 15s；只有"真的有字节在进"才触发，"彻底不通"仍是 10s 判死。
     */
    private static final long PROGRESS_GRACE_BYTES = 64 * 1024L;
    private static final long PROGRESS_GRACE_MS = 5000L;
    private static final int MAX_PROGRESS_GRACE = 1;

    /*
     * ★ r218b（方案 A）：r218 的「PREPARING 3s 短容忍」与「dither 500ms 复查」已全部撤除。
     *
     * 真机 1442 日志（r218a 构建）实测：两者串联后每次超时都是
     *   10s(到) → +3s(PREPARING) → +0.5s(dither) → 判死  = 13.5s
     * 四次超时（ffm3u8 / gsm3u8 / 1080zyk / ukm3u8）一次都没救下源，净亏 7 秒。
     * 而 1112 那次 dither 真的救下 9474ms 首帧 —— 区别是那一次 state 在窗口内变化过。
     * 结论：这两个分支无法区分「慢但在连」与「彻底不通」，只能一律延后 3.5s，纯亏损。
     * 已恢复 r217 的「10s 到点即判」；要容忍慢源应直接调 SWITCH_LINE_PLAY_TIMEOUT_MS，
     * 不再靠不可判定的中间态分支堆时间。
     *
     * 决策 B（「无地址」用更短预算）同样作废：SWITCH_LINE_PLAY_TIMEOUT_MS 只在 playUrl()
     * 之后武装（地址已拿到），而「连地址都没有」由 RESOLVE_PLAY_URL_TIMEOUT_MS（15s）与
     * parseStall（5s）兜底，更短的预算落不到目标场景。正确定位点是 RESOLVE_PLAY_URL_TIMEOUT_MS。
     */

    /**
     * ★ r218（决策 B）：解析层「探到地址却迟迟不 {@code [vod] start}」的宽限。
     *
     * <p>原来 {@code handleParseStallCheck()} 只要 {@code loadFoundCount>0} 就直接 return，
     * 于是「探到一堆不可播地址」时 parseStall 永久失效，只剩 10s 的 switchLinePlay 兜底。
     * 改为：首次探到地址起算，给 3s 去真正 start；超时仍未 start 就照常判停滞。</p>
     */
    private static final long URL_FOUND_GRACE_MS = 3000L;
    /**
     * 解析停滞宽限：页面 onPageFinished 之后再等这么久，仍无视频地址就判停滞。
     *
     * <p>取值考虑：正常站点在页面加载完后 1~3 秒内即可探到 m3u8
     * （实测 sanliuling/wujin/xinlang 均是 1 秒左右），5 秒足够宽松，
     * 又能把原 20 秒的干等压缩到 5 秒左右。
     */
    private static final long PARSE_STALL_TIMEOUT_MS = 5 * 1000L;
    private MyVideoView mVideoView;
    private TextView mPlayLoadTip;
    private ImageView mPlayLoadErr;
    private ProgressBar mPlayLoading;
    private VodController mController;
    private SourceViewModel sourceViewModel;
    private Observer<JSONObject> playResultObserver;
    private JSONObject qualityResult;
    private Handler mHandler;
    private boolean exitingPreview = false;
    private boolean audioPlayback;
    private boolean switchingPlayback;
    /**
     * 用户是否「主动暂停」了播放。
     *
     * <p>背景（实测复现）：暂停视频后按 Home 回到桌面，再切回 TVBox，视频会自己
     * 又播起来。根因是 {@link #onResume()} / {@link #onHiddenChanged(boolean)} 里
     * 无条件调 {@code mVideoView.resume()} —— 播放器回到前台就恢复，完全不记得
     * 「用户刚才是主动暂停的」。
     *
     * <p>Android 框架不会自己恢复已暂停的播放器，一定是应用自己调的 resume，
     * 因此这里必须维护「用户意图」这一个状态位：
     * <ul>
     *   <li>用户按播放/暂停键暂停 → 置 true（见 {@link #onPlayPauseStateChanged(boolean)}）</li>
     *   <li>用户再次按播放键 / 切集 / 切源 / 换解析 → 置 false（用户表达了要播）</li>
     * </ul>
     * 生命周期回调只在 {@code !userPaused} 时才恢复播放。
     */
    private volatile boolean userPaused;
    /**
     * 最近一次「程序化暂停」（退后台 / 可见性变化 / 退出预览）的时间戳。
     *
     * <p>这类暂停同样会触发控制器的 STATE_PAUSED 回调，必须与「用户按暂停键」
     * 区分开，否则会被误记成用户意图，导致回到前台后永远不恢复播放。
     * 用时间窗（{@link #PROGRAMMATIC_PAUSE_WINDOW_MS}）判定即可，无需在多个
     * 回调间维护易残留的布尔标记。
     */
    private long lastProgrammaticPauseMs;
    /** 程序化暂停的识别窗口：主动调 pause() 后这段时间内到达的 STATE_PAUSED 不算用户意图。 */
    private static final long PROGRAMMATIC_PAUSE_WINDOW_MS = 500L;
    /** {@link #onHiddenChanged(boolean)} 的防抖时间戳：抑制「隐藏后立刻显示」造成的瞬停瞬播。 */
    private long lastHiddenChangeMs;
    /** 分片可见性变化的防抖窗口：小于该间隔的 隐藏→显示 视为同一次抖动，不做恢复。 */
    private static final long HIDDEN_CHANGE_DEBOUNCE_MS = 300L;

    /**
     * ★ onPause 之后延迟多久才真正暂停播放。
     *
     * <p>要解决的问题：Android TV 上播放过程中，系统覆盖层闪现、其它应用短暂抢占
     * 前台、HDMI-CEC 事件等都会让 Activity 走一遍 onPause → onResume。而 onPause
     * 会 pause 播放器，画面上随之闪一次暂停浮层（{@code vod_control_pause}，
     * 该浮层只在 STATE_PAUSED 显示），紧接着又被 onResume 播起来 ——
     * 表现为「一瞬间暂停画面闪过，但不影响继续播放」。</p>
     *
     * <p>改成延迟确认：失焦短于这个窗口就不算真的离开，<b>根本不暂停</b>；
     * 真的切后台 / 退出时，延迟到期照样暂停；而退出路径另有
     * {@link #onDestroyView()} 的 release() 兜底，声音不会因此残留。</p>
     */
    private static final long PAUSE_CONFIRM_DELAY_MS = 300L;

    /** 落盘节流：距上次保存不足该间隔、且位置变化不足 {@link #PROGRESS_SAVE_MIN_DELTA_MS} 就不重复写库。 */
    private static final long PROGRESS_SAVE_MIN_INTERVAL_MS = 1_000L;
    /** 落盘节流的最小位置变化。 */
    private static final long PROGRESS_SAVE_MIN_DELTA_MS = 5_000L;
    /** 上次落盘的时间戳与位置，仅用于节流判定。 */
    private long lastProgressSaveMs = 0L;
    private long lastProgressSavePos = -1L;

    /**
     * ★ v99-r14：播放中的周期落盘间隔。
     *
     * <p><b>为什么需要：</b>原先进度只在 {@code onPause / onHiddenChanged / onDestroyView /
     * 换集换源} 时落盘，播放过程中没有任何定时保存。一旦进程被「不走生命周期」的方式杀掉
     * （系统 LMKD 回收内存、进程崩溃、个别 ROM 直接杀），
     * 丢失的是「自上次落盘以来的全部时长」——连续播放 40 分钟不切后台就可能整段回退。</p>
     *
     * <p>有了周期落盘，最坏丢失从「整段」降到「一个周期」。</p>
     *
     * <p>取 30 秒的理由：项目数据库开了 {@code allowMainThreadQueries}，写盘发生在主线程；
     * 30 秒一次的主线程开销可以忽略，而 30 秒的进度回退对用户几乎无感。</p>
     */
    private static final long PROGRESS_TICK_MS = 30_000L;

    /** v99-r14：播放中的周期落盘任务（自续期，见 {@link #progressTickRun}）。 */
    private final Runnable progressTickRun = new Runnable() {
        @Override
        public void run() {
            // ★ v99-r16：markDirty = false —— 周期落盘只写本地库，不触发同步。
            //
            //   它的目的是「进程被强杀时不丢进度」，而本地 Room 写了就已经达成。
            //   若这里也标脏，每 60 秒防抖窗口就会同步一次，每次完整上传整个
            //   progress.bin（33~55KB）⇒ 月流量可达 1.7GB，超出坚果云免费版 1GB 限额。
            //
            //   退出播放页 / 切后台的上传由 onDestroyView（saveCurrentProgressNow +
            //   onPlaybackExit）与 onStop（onBackground）兜底，不会漏。
            //
            // 节流版落盘：位置没怎么变时是空操作，不会重复写库
            saveProgressOnInterrupt(false);
            if (mHandler != null) {
                mHandler.postDelayed(this, PROGRESS_TICK_MS);
            }
        }
    };

    /** 延迟确认的暂停动作：只有失焦持续超过 {@link #PAUSE_CONFIRM_DELAY_MS} 才会执行。 */
    private final Runnable deferredPauseRun = new Runnable() {
        @Override
        public void run() {
            if (mVideoView != null && !hasAudioOnlyPlayback()) {
                // ★ 时间戳必须在这里打，不能提前到 onPause：
                //   这个时间窗用于把随后到达的 STATE_PAUSED 与「用户主动暂停」区分开，
                //   提前打会让窗口在真正暂停之前就过期，导致误判成用户暂停
                //   （后果：回到前台不再自动续播）。
                lastProgrammaticPauseMs = System.currentTimeMillis();
                mVideoView.pause();
            }
        }
    };

    private boolean reusePlayerOnSwitch;
    private boolean releasePlayerOnSwitch;
    private boolean previewMode;
    private String playLyric;
    private String lyricCacheKey;
    private String playArtwork;
    private DanmakuView mDanmuView;
    private DanmuLoadController danmuLoadController;
    private final List<Cue> exoCues = new ArrayList<>();
    private boolean exoInternalSubtitle;


    @Override
    protected int getLayoutResID() {
        return R.layout.activity_play;
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void refresh(RefreshEvent event) {
        if (event.type == RefreshEvent.TYPE_SUBTITLE_SIZE_CHANGE) {
            mController.mSubtitleView.setTextSize((int) event.obj);
        }
        if (event.type == RefreshEvent.TYPE_SET_DANMU_SETTINGS) {
            setDanmuViewSettings(event.obj instanceof Boolean && (Boolean) event.obj);
        } else if (event.type == RefreshEvent.TYPE_DANMU_REFRESH) {
            checkDanmu(event.obj instanceof String ? (String) event.obj : "");
        }
    }

    @Override
    protected void init() {
        initView();
        initDanmuView();
        initViewModel();
        initData();
    }

    private void initDanmuView() {
        mDanmuView = findViewById(R.id.danmaku);
        danmuLoadController = new DanmuLoadController(mVideoView, mController, mDanmuView);
    }

    private void setDanmuViewSettings(boolean reload) {
        if (danmuLoadController != null) danmuLoadController.applySettings(reload);
    }

    private void checkDanmu(String danmu) {
        checkDanmu(danmu, null);
    }

    private void checkDanmu(String danmu, DanmuLoadController.LoadCallback callback) {
        if (danmuLoadController != null) {
            VodInfo.VodSeries series = mVodInfo == null ? null : getCurrentSeries(mVodInfo.playFlag, mVodInfo.playIndex);
            danmuLoadController.check(danmu, mVodInfo == null ? "" : mVodInfo.name, series == null ? "" : series.name, callback);
        }
    }

    private void startDanmuIfReady() {
        if (danmuLoadController != null) danmuLoadController.startIfReady();
    }

    private void resetDanmuState() {
        if (danmuLoadController != null) danmuLoadController.reset();
    }

    private void reloadDanmuForPlayback() {
        if (danmuLoadController != null) danmuLoadController.reloadForPlayback();
    }

    public long getSavedProgress(String url) {
        int st = 0;
        try {
            st = mVodPlayerCfg.getInt("st");
        } catch (JSONException e) {
            e.printStackTrace();
        }
        long skip = st * 1000L;
        long rec = 0;
        if (!TextUtils.isEmpty(pkVodId)) {
            rec = PlayProgressManager.get(pkSourceKey, pkVodId, pkFlag, pkPlayIndex, pkEpName);
        } else {
            Object theCache = CacheManager.getCache(MD5.string2MD5(url));
            if (theCache instanceof Long) {
                rec = (Long) theCache;
            } else if (theCache instanceof String) {
                try {
                    rec = Long.parseLong((String) theCache);
                } catch (NumberFormatException e) {
                }
            }
        }
        // ★ v99-r71：取证日志 —— 起播 seek 用的就是本方法返回值。
        //   真机现象"同片切源后从 0 开始"：迁移明明把旧进度写进了新源（migrate oldTime>0），
        //   但这里如果读到的 rec=0 或 key 与写入侧不一致 ⇒ 写入与读取的键不同源。
        //   拿到一份日志就能钉死根因，不用再猜。
        LOG.sw("[FB] progressRead key=" + pkSourceKey + "/" + pkVodId + "/" + pkFlag
                + "/" + pkPlayIndex + "/" + pkEpName
                + " rec=" + rec + " skip=" + skip + " => " + Math.max(rec, skip));
        return Math.max(rec, skip);
    }

    /**
     * 切源/换线路前调用：立即把当前播放位置写入缓存。
     * 播放器只在 release/onPause 时才自动保存进度，切源时迁移逻辑读到的
     * 是滞后值或 0，导致时间记忆丢失。此方法强制落盘实时位置。
     */
    public void saveCurrentProgressNow() {
        try {
            if (mVideoView == null) return;
            long pos = mVideoView.getCurrentPosition();
            if (pos <= 0) return;
            if (!TextUtils.isEmpty(pkVodId)) {
                PlayProgressManager.save(pkSourceKey, pkVodId, pkFlag, pkPlayIndex, pkEpName, pos);
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
    }

    /**
     * 中断（退出 / 切后台）时的落盘，带节流。
     *
     * <p>与 {@link #saveCurrentProgressNow()} 的区别：那个是无条件落盘，用在
     * 「这一轮播放确定结束」的入口（detach / hidden / destroyView）；这个用在
     * {@link #onPause()} 与播放中的周期落盘，而 onPause 会被<b>系统瞬时抢焦点</b>反复触发
     * （覆盖层闪现 / 其它应用短暂前台 / HDMI-CEC）。本项目数据库开了
     * {@code allowMainThreadQueries}，写盘就发生在主线程 —— 抖动期间位置几乎没变，
     * 每次都同步写同一个值只是白白拖慢主线程。</p>
     *
     * <p><b>★ v99-r16 修了一个 AND/OR 写反的节流。</b>
     * 改前两个跳过条件是 <b>AND</b>：</p>
     * <pre>
     *   if (距上次 &lt; 1s &amp;&amp; 位置变化 &lt; 5s) return;   // 跳过
     * </pre>
     * <p>⇒ <b>只要距上次 ≥ 1 秒就永不跳过，不管位置有没有变</b>。
     * 而上面注释说的明明是「位置几乎没变就别写」—— 那个意图从未兑现过。</p>
     *
     * <p>在只有 onPause 调用它时这个问题被掩盖（用户手动暂停播放不会触发 onPause）；
     * v99-r14 加了周期落盘后，{@link #progressTickRun} 每 30 秒无条件调它一次，
     * 于是<b>暂停时位置不变也照样写库 + 标脏</b>，60 秒防抖一到就同步一次
     * —— 表现为「视频暂停了还在一分钟同步一次进度」，
     * 且每次同步都要完整上传整个 progress.bin（实测月流量可达 1.7GB，超坚果云免费版限额）。</p>
     *
     * <p>改为 <b>OR</b> 后语义才与注释一致：</p>
     * <pre>
     *   if (距上次 &lt; 1s <b>||</b> 位置变化 &lt; 5s) return;   // 跳过
     * </pre>
     * <ul>
     *   <li><b>暂停时</b>位置不变 ⇒ 直接跳过，不写库、不标脏、不同步；</li>
     *   <li><b>播放中</b>位置在变（30s 周期内必超过 5s）⇒ 照常落盘；</li>
     *   <li><b>onPause 瞬时抖动</b>位置没变 ⇒ 跳过（这才是原本想要的行为）。</li>
     * </ul>
     *
     * <p>节流不影响正确性：真正的退出还有 {@link #onDestroyView()} 那次
     * 无条件落盘兜底，退出时刻的位置照样会被记下。</p>
     *
     * @param markDirty false = 只写本地库、不触发同步（仅周期落盘用，见
     *                  {@link PlayProgressManager#save(String, String, String, int, String, long, boolean)}）
     */
    private void saveProgressOnInterrupt(boolean markDirty) {
        try {
            if (mVideoView == null) return;
            long pos = mVideoView.getCurrentPosition();
            // ★ 位置取不到就绝不写：PlayProgressManager 对 position<=0 的语义是
            //   「删除该集记忆」，拿 0 覆盖会把已有进度抹掉。
            if (pos <= 0) return;
            long now = System.currentTimeMillis();
            if (lastProgressSavePos >= 0
                    && (now - lastProgressSaveMs < PROGRESS_SAVE_MIN_INTERVAL_MS
                        || Math.abs(pos - lastProgressSavePos) < PROGRESS_SAVE_MIN_DELTA_MS)) {
                return;
            }
            lastProgressSaveMs = now;
            lastProgressSavePos = pos;
            if (!TextUtils.isEmpty(pkVodId)) {
                PlayProgressManager.save(pkSourceKey, pkVodId, pkFlag, pkPlayIndex, pkEpName, pos, markDirty);
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
    }

    /**
     * 撤销 onPause / onHiddenChanged 排下的「延迟确认暂停」。
     *
     * <p>凡是会自己接管播放器状态的入口（回到前台、页面切走、Activity 销毁）都要先撤销，
     * 否则那个延迟任务会在这些入口执行完之后才落地，在已经暂停 / 已经释放的播放器上
     * 再 pause 一次 —— 虽然 dkplayer 的 pause() 有 isInPlaybackState() 守卫不会出错，
     * 但会盖掉「用户已手动暂停」之类的状态，属于无谓的竞态。</p>
     */
    private void cancelDeferredPause() {
        if (mHandler != null) {
            mHandler.removeCallbacks(deferredPauseRun);
        }
    }

    private void initView() {
        EventBus.getDefault().register(this);
        mHandler = new Handler(new Handler.Callback() {
            @Override
            public boolean handleMessage(@NonNull Message msg) {
                switch (msg.what) {
                    case MSG_PARSE_TIMEOUT:
                        stopParse();
                        errorWithRetry("嗅探错误", false);
                        break;
                    case MSG_RESOLVE_PLAY_URL_TIMEOUT:
                        handleResolvePlayUrlTimeout();
                        break;
                    case MSG_SWITCH_LINE_PLAY_TIMEOUT:
                        handleSwitchLinePlayTimeout();
                        break;
                    case MSG_PARSE_STALL_CHECK:
                        handleParseStallCheck();
                        break;
                    case MSG_STALL_SWITCH_CHECK:
                        handleLongStallCheck();
                        break;
                }
                return false;
            }
        });
        mVideoView = findViewById(R.id.mVideoView);
        mPlayLoadTip = findViewById(R.id.play_load_tip);
        mPlayLoading = findViewById(R.id.play_loading);
        mPlayLoadErr = findViewById(R.id.play_load_error);
        mController = new VodController(requireContext());
        View.OnTouchListener passThroughTouch = new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return mController != null && mController.onTouchEvent(event);
            }
        };
        mPlayLoadTip.setOnTouchListener(passThroughTouch);
        mPlayLoadErr.setOnTouchListener(passThroughTouch);
        mController.mLyricView.setTextSize(previewMode ? 16 : 24);
        mController.setCanChangePosition(true);
        mController.setEnableInNormal(true);
        mController.setGestureEnabled(true);
        ProgressManager progressManager = new ProgressManager() {
            @Override
            public void saveProgress(String url, long progress) {
                if (!TextUtils.isEmpty(pkVodId)) {
                    PlayProgressManager.save(pkSourceKey, pkVodId, pkFlag, pkPlayIndex, pkEpName, progress);
                } else {
                    CacheManager.save(MD5.string2MD5(url), progress);
                }
                if (webPlayUrl != null && progress > 0) {
                    markPlaybackStarted();
                    hideTipOnUiThread();
                }
            }

            @Override
            public long getSavedProgress(String url) {
                return PlayFragment.this.getSavedProgress(url);
            }
        };
        mVideoView.setProgressManager(progressManager);
        mVideoView.addOnStateChangeListener(new VideoView.SimpleOnStateChangeListener() {
            @Override
            public void onPlayStateChanged(int playState) {
                trackPlayStall(playState);
                if (webPlayUrl != null && isStartedPlayState(playState)) {
                    markPlaybackStarted();
                    hideTipOnUiThread();
                } else if (playState == VideoView.STATE_ERROR) {
                    // 播放器层报错（解码失败 / 拉流中断），记为一次失败尝试
                    recordPlaybackFailureOnce("playerError");
                }
                if (switchingPlayback) {
                    if (playState == VideoView.STATE_PLAYBACK_COMPLETED) {
                        return;
                    } else if (playState == VideoView.STATE_ERROR) {
                        switchingPlayback = false;
                        audioPlayback = false;
                    } else if (isStartedPlayState(playState)) {
                        Boolean audioOnly = getAudioOnlyPlayback();
                        if (audioOnly != null) {
                            switchingPlayback = false;
                            audioPlayback = audioOnly;
                        }
                    }
                }
                if (!switchingPlayback) updateMusicSession();
                startDanmuIfReady();
            }
        });
        mController.setListener(new VodController.VodControlListener() {
            @Override
            public void showDanmuSetting() {
                DanmuSettingDialog dialog = new DanmuSettingDialog(requireContext());
                dialog.setDanmuSearchListener(new DanmuSettingDialog.DanmuSearchListener() {
                    @Override
                    public void openSearchDanmuDialog() {
                        SearchDanmuDialog searchDanmuDialog = new SearchDanmuDialog(requireContext());
                        searchDanmuDialog.setDanmuLoader(new SearchDanmuDialog.DanmuLoader() {
                            @Override
                            public void loadDanmu(String danmu) {
                                if (!isAdded()) return;
                                checkDanmu(danmu);
                            }
                        });
                        VodInfo.VodSeries series = mVodInfo == null ? null : getCurrentSeries(mVodInfo.playFlag, mVodInfo.playIndex);
                        searchDanmuDialog.setEpisode(series == null ? "" : series.name);
                        searchDanmuDialog.setSearchWord(mVodInfo == null ? "" : mVodInfo.name);
                        searchDanmuDialog.show();
                    }
                });
                dialog.show();
            }

            @Override
            public boolean toggleDanmu() {
                return danmuLoadController != null && danmuLoadController.toggle();
            }

            @Override
            public void searchDanmuUi(boolean longClick) {
                VodInfo.VodSeries series = mVodInfo == null ? null : getCurrentSeries(mVodInfo.playFlag, mVodInfo.playIndex);
                ApiConfig.get().searchDanmuUi(mVodInfo == null ? "" : mVodInfo.name, series == null ? "" : series.name, longClick);
            }

            @Override
            public void playNext(boolean rmProgress) {
                String preSrc = pkSourceKey, preVod = pkVodId, preFlag = pkFlag, preEp = pkEpName;
                int preIdx = pkPlayIndex;
                PlayFragment.this.playNext(rmProgress);
                if (rmProgress && !TextUtils.isEmpty(preVod))
                    PlayProgressManager.delete(preSrc, preVod, preFlag, preIdx, preEp);
            }

            @Override
            public void playPre() {
                PlayFragment.this.playPrevious();
            }

            @Override
            public void showEpisodeDialog() {
                PlayFragment.this.showEpisodeDialog();
            }

            @Override
            public void changeParse(ParseBean pb) {
                autoRetryCount = 0;
                hasAutoSwitchedPlayer = false;
                triedLineFlags.clear();
                doParse(pb);
            }

            @Override
            public void updatePlayerCfg() {
                mVodInfo.playerCfg = mVodPlayerCfg.toString();
                EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH, mVodPlayerCfg));
            }

            @Override
            public void replay(boolean replay) {
                autoRetryCount = 0;
                hasAutoSwitchedPlayer = false;
                triedLineFlags.clear();
                if(replay){
                    play(true);
                }else {
                    reloadDanmuForPlayback();
                    if(webPlayUrl!=null && !webPlayUrl.isEmpty()) {
                        stopParse();
                        initParseLoadFound();
                        if(mVideoView!=null) mVideoView.release();
                        goPlayUrl(webPlayUrl,webHeaderMap);
                    }else {
                        play(false);
                    }
                }
            }

            @Override
            public void errReplay() {
                // ★ r204 方案 A：这是播放器层 STATE_ERROR（解码失败/拉流中断），
                //   唯一允许“换播放器重试同一 URL”的入口。
                errorWithRetryOnPlayerError("视频播放出错", false);
            }

            @Override
            public void selectSubtitle() {
                try {
                    selectMySubtitle();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }

            @Override
            public void selectAudioTrack() {
                selectMyAudioTrack();
            }

            @Override
            public void selectVideoTrack() {
                selectMyVideoTrack();
            }

            @Override
            public void prepared() {
                initSubtitleView();
                if (mVideoView != null) mVideoView.prepared();
                startDanmuIfReady();
            }
            @Override
            public void startPlayUrl(String url, HashMap<String, String> headers) {
                if (!TextUtils.isEmpty(m3u8SourceUrl) && !isM3u8ProxyUrl(url)) clearM3u8ProxyUrl();
                goPlayUrl(url, headers);
            }

            @Override
            public void onM3u8ProxyUrl(String proxyUrl, String sourceUrl) {
                m3u8ProxyUrl = proxyUrl;
                m3u8SourceUrl = sourceUrl;
            }

            @Override
            public void clickCast() {
                showCastDialog();
            }

            @Override
            public void setAllowSwitchPlayer(boolean isAllow){allowSwitchPlayer=isAllow;}

            @Override
            public void onPlayPauseStateChanged(boolean pausedByUser) {
                PlayFragment.this.onPlayPauseStateChanged(pausedByUser);
            }
        });
        mVideoView.setVideoController(mController);
    }

    private void showCastDialog() {
        if (TextUtils.isEmpty(webPlayUrl)) {
            Toast.makeText(mContext, "暂无可投屏播放地址", Toast.LENGTH_SHORT).show();
            return;
        }
        HashMap<String, String> headers = webHeaderMap == null ? null : new HashMap<>(webHeaderMap);
        CastVideo video = new CastVideo(getCastUrl(webPlayUrl), getCastTitle(), headers, getCastPosition());
        CastDeviceDialog dialog = new CastDeviceDialog(requireActivity(), video);
        dialog.setOnCastListener(new CastDeviceDialog.OnCastListener() {
            @Override
            public void onCastSuccess() {
                if (mVideoView != null) mVideoView.pause();
            }

            @Override
            public void onCastFailed() {
            }
        });
        dialog.show();
    }

    private String getCastTitle() {
        if (mVodInfo == null) return "TVBox";
        String fallback = TextUtils.isEmpty(mVodInfo.name) ? "TVBox" : mVodInfo.name;
        List<VodInfo.VodSeries> list = getPlayingSeriesList();
        if (list.isEmpty()) return fallback;
        VodInfo.VodSeries series = list.get(clampIndex(mVodInfo.playIndex, list));
        return mVodInfo.name + " " + series.name;
    }

    private long getCastPosition() {
        try {
            return mVideoView == null ? 0 : mVideoView.getCurrentPosition();
        } catch (Exception e) {
            return 0;
        }
    }

    private String getCastUrl(String url) {
        if (TextUtils.isEmpty(url)) return url;
        if (isM3u8ProxyUrl(url) && !TextUtils.isEmpty(m3u8SourceUrl)) return m3u8SourceUrl;
        String local = ControlManager.get().getAddress(true);
        String server = ControlManager.get().getAddress(false);
        if (!TextUtils.isEmpty(local) && !TextUtils.isEmpty(server) && url.startsWith(local)) {
            return server + url.substring(local.length());
        }
        return url;
    }

    private boolean isM3u8ProxyUrl(String url) {
        return !TextUtils.isEmpty(m3u8ProxyUrl) && url.equals(m3u8ProxyUrl);
    }

    private void clearM3u8ProxyUrl() {
        // A′：播放会话结束/切走时释放预取会话（缓冲与在途请求），避免内存滞留。
        if (!TextUtils.isEmpty(m3u8SourceUrl)) {
            try {
                PrefetchManager.get().release(MD5.string2MD5(m3u8SourceUrl));
            } catch (Throwable ignored) {
            }
        }
        m3u8ProxyUrl = null;
        m3u8SourceUrl = null;
    }

    //设置字幕
    void setSubtitle(String path) {
        if (path != null && path .length() > 0) {
            hideExoInternalSubtitle();
            // 设置字幕
            mController.mSubtitleView.setVisibility(View.GONE);
            mController.mSubtitleView.setSubtitlePath(path);
            mController.mSubtitleView.setVisibility(View.VISIBLE);
        }
    }

    void selectMySubtitle() throws Exception {
        SubtitleDialog subtitleDialog = new SubtitleDialog(getActivity());
        AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
        boolean hasInternal = mController.mSubtitleView.hasInternal || hasExoInternalSubtitle(mediaPlayer);
        if (hasInternal) {
            subtitleDialog.selectInternal.setVisibility(View.VISIBLE);
        } else {
            subtitleDialog.selectInternal.setVisibility(View.GONE);
        }
        subtitleDialog.setExoInternalSubtitle(mediaPlayer instanceof ExoPlayer && exoInternalSubtitle);
        subtitleDialog.setSubtitleViewListener(new SubtitleDialog.SubtitleViewListener() {
            @Override
            public void setTextSize(int size) {
                mController.mSubtitleView.setTextSize(size);
            }
            @Override
            public void setSubtitleDelay(int milliseconds) {
                if (mediaPlayer instanceof ExoPlayer && exoInternalSubtitle) {
                    ((ExoPlayer) mediaPlayer).setInternalSubtitleDelay(SubtitleHelper.getTimeDelay());
                } else {
                    mController.mSubtitleView.setSubtitleDelay(milliseconds);
                }
            }
            @Override
            public void selectInternalSubtitle() {
                selectMyInternalSubtitle();
            }
            @Override
            public void setTextStyle(int style) {
                setSubtitleViewTextStyle(style);
            }

            @Override
            public void setSubtitleScale(int scale) {
                if (mediaPlayer instanceof ExoPlayer && exoInternalSubtitle) {
                    applyExoSubtitleSettings();
                }
            }

            @Override
            public void moveSubtitle(float offset) {
                if (mediaPlayer instanceof ExoPlayer && exoInternalSubtitle) {
                    applyExoSubtitleSettings();
                }
            }
        });
        subtitleDialog.setSearchSubtitleListener(new SubtitleDialog.SearchSubtitleListener() {
            @Override
            public void openSearchSubtitleDialog() {
                SearchSubtitleDialog searchSubtitleDialog = new SearchSubtitleDialog(getActivity());
                searchSubtitleDialog.setSubtitleLoader(new SearchSubtitleDialog.SubtitleLoader() {
                    @Override
                    public void loadSubtitle(Subtitle subtitle) {
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                String zimuUrl = subtitle.getUrl();
                                setSubtitle(zimuUrl);//设置字幕
                                searchSubtitleDialog.dismiss();
                            }
                        });
                    }
                });
                if(mVodInfo.playFlag.contains("Ali")||mVodInfo.playFlag.contains("parse")){
                    searchSubtitleDialog.setSearchWord(mVodInfo.playNote);
                }else {
                    searchSubtitleDialog.setSearchWord(mVodInfo.name);
                }
                searchSubtitleDialog.show();
            }
        });
        subtitleDialog.setLocalFileChooserListener(new SubtitleDialog.LocalFileChooserListener() {
            @Override
            public void openLocalFileChooserDialog() {
                new ChooserDialog(getActivity())
                        .withFilter(false, false, "srt", "ass", "scc", "stl", "ttml")
                        .withStartFile("/storage/emulated/0/Download")
                        .withChosenListener(new ChooserDialog.Result() {
                            @Override
                            public void onChoosePath(String path, File pathFile) {
                                setSubtitle(path);//设置字幕
                            }
                        })
                        .build()
                        .show();
            }
        });
        subtitleDialog.show();
    }

    @SuppressLint("UseCompatLoadingForColorStateLists")
    void setSubtitleViewTextStyle(int style) {
        if (style == 0) {
            mController.mSubtitleView.setTextColor(getContext().getResources().getColorStateList(R.color.color_FFFFFF));
        } else if (style == 1) {
            mController.mSubtitleView.setTextColor(getContext().getResources().getColorStateList(R.color.color_FFB6C1));
        }
    }

    private boolean isSameTrack(TrackInfoBean left, TrackInfoBean right) {
        return left.renderId == right.renderId
                && left.trackGroupId == right.trackGroupId
                && left.trackId == right.trackId;
    }

    void selectMyAudioTrack() {
        AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
        TrackInfo trackInfo = null;
        if (mediaPlayer instanceof IjkMediaPlayer) {
            trackInfo = ((IjkMediaPlayer)mediaPlayer).getTrackInfo();
        }
        if (mediaPlayer instanceof ExoPlayer) {
            trackInfo = ((ExoPlayer)mediaPlayer).getTrackInfo();
        }
        if (trackInfo == null) {
            Toast.makeText(mContext, "没有音轨", Toast.LENGTH_SHORT).show();
            return;
        }
        List<TrackInfoBean> bean = trackInfo.getAudio();
        if (bean.size() < 1) return;
        SelectDialog<TrackInfoBean> dialog = new SelectDialog<>(getActivity());
        dialog.setTip("切换音轨");
        dialog.setAdapter(new SelectDialogAdapter.SelectDialogInterface<TrackInfoBean>() {
            @Override
            public void click(TrackInfoBean value, int pos) {
                try {
                    for (TrackInfoBean audio : bean) {
                        audio.selected = isSameTrack(audio, value);
                    }
                    mediaPlayer.pause();
                    long progress = mediaPlayer.getCurrentPosition();//保存当前进度，ijk 切换轨道 会有快进几秒
                    if (mediaPlayer instanceof IjkMediaPlayer)((IjkMediaPlayer)mediaPlayer).setTrack(value.trackId,progressKey);
                    if (mediaPlayer instanceof ExoPlayer)((ExoPlayer)mediaPlayer).setTrack(value,progressKey);
                    new Handler().postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if(mediaPlayer instanceof IjkMediaPlayer)mediaPlayer.seekTo(progress);
                            mediaPlayer.start();
                        }
                    }, 200);
                    dialog.dismiss();
                } catch (Exception e) {
                    LOG.e("切换音轨出错");
                }
            }

            @Override
            public String getDisplay(TrackInfoBean val) {
                return val.name;
            }
        }, new DiffUtil.ItemCallback<TrackInfoBean>() {
            @Override
            public boolean areItemsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return isSameTrack(oldItem, newItem);
            }

            @Override
            public boolean areContentsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return isSameTrack(oldItem, newItem);
            }
        }, bean, trackInfo.getAudioSelected(false));
        dialog.show();
    }

    void selectMyVideoTrack() {
        AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
        TrackInfo trackInfo = null;
        if (mediaPlayer instanceof IjkMediaPlayer) {
            trackInfo = ((IjkMediaPlayer) mediaPlayer).getTrackInfo();
        } else if (mediaPlayer instanceof ExoPlayer) {
            trackInfo = ((ExoPlayer) mediaPlayer).getTrackInfo();
        }
        if (trackInfo == null || trackInfo.getVideo().isEmpty()) {
            Toast.makeText(mContext, "没有视轨", Toast.LENGTH_SHORT).show();
            return;
        }
        List<TrackInfoBean> tracks = trackInfo.getVideo();
        SelectDialog<TrackInfoBean> dialog = new SelectDialog<>(getActivity());
        dialog.setTip("切换视轨");
        dialog.setAdapter(new SelectDialogAdapter.SelectDialogInterface<TrackInfoBean>() {
            @Override
            public void click(TrackInfoBean value, int pos) {
                try {
                    for (TrackInfoBean track : tracks) {
                        track.selected = isSameTrack(track, value);
                    }
                    mediaPlayer.pause();
                    long progress = mediaPlayer.getCurrentPosition();
                    if (mediaPlayer instanceof IjkMediaPlayer) {
                        ((IjkMediaPlayer) mediaPlayer).setTrack(value.trackId);
                    } else if (mediaPlayer instanceof ExoPlayer) {
                        ((ExoPlayer) mediaPlayer).setTrack(value, "");
                    }
                    new Handler().postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            mediaPlayer.seekTo(progress);
                            mediaPlayer.start();
                        }
                    }, 200);
                    dialog.dismiss();
                } catch (Exception e) {
                    LOG.e("echo-switch-video-track-error:" + e.getMessage());
                }
            }

            @Override
            public String getDisplay(TrackInfoBean val) {
                return val.name;
            }
        }, new DiffUtil.ItemCallback<TrackInfoBean>() {
            @Override
            public boolean areItemsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return isSameTrack(oldItem, newItem);
            }

            @Override
            public boolean areContentsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return isSameTrack(oldItem, newItem);
            }
        }, tracks, trackInfo.getVideoSelected(false));
        dialog.show();
    }

    void selectMyInternalSubtitle() {
        AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
        TrackInfo trackInfo = null;
        if (mediaPlayer instanceof IjkMediaPlayer) {
            trackInfo = ((IjkMediaPlayer) mediaPlayer).getTrackInfo();
        } else if (mediaPlayer instanceof ExoPlayer) {
            trackInfo = ((ExoPlayer) mediaPlayer).getTrackInfo();
        }
        if (trackInfo == null) {
            Toast.makeText(mContext, "没有内置字幕", Toast.LENGTH_SHORT).show();
            return;
        }
        List<TrackInfoBean> bean = trackInfo.getSubtitle();
        if (bean.size() < 1) return;
        SelectDialog<TrackInfoBean> dialog = new SelectDialog<>(getActivity());
        dialog.setTip("切换内置字幕");
        dialog.setAdapter(new SelectDialogAdapter.SelectDialogInterface<TrackInfoBean>() {
            @Override
            public void click(TrackInfoBean value, int pos) {
                try {
                    for (TrackInfoBean subtitle : bean) {
                        subtitle.selected = isSameTrack(subtitle, value);
                    }
                    if (mediaPlayer instanceof IjkMediaPlayer) {
                        mediaPlayer.pause();
                        long progress = mediaPlayer.getCurrentPosition();
                        mController.mSubtitleView.destroy();
                        mController.mSubtitleView.clearSubtitleCache();
                        mController.mSubtitleView.isInternal = true;
                        ((IjkMediaPlayer) mediaPlayer).setTrack(value.trackId);
                        new Handler().postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                mediaPlayer.seekTo(progress);
                                mediaPlayer.start();
                            }
                        }, 800);
                    } else if (mediaPlayer instanceof ExoPlayer) {
                        mController.mSubtitleView.setVisibility(View.GONE);
                        mController.mSubtitleView.destroy();
                        mController.mSubtitleView.clearSubtitleCache();
                        mController.mSubtitleView.isInternal = false;
                        exoInternalSubtitle = true;
                        ((ExoPlayer) mediaPlayer).setTrack(value, "");
                        ((ExoPlayer) mediaPlayer).setInternalSubtitleDelay(SubtitleHelper.getTimeDelay());
                        mController.mExoSubtitleView.setVisibility(View.VISIBLE);
                        applyExoSubtitleSettings();
                    }
                    dialog.dismiss();
                } catch (Exception e) {
                    LOG.e("echo-switch-internal-subtitle-error:" + e.getMessage());
                }
            }

            @Override
            public String getDisplay(TrackInfoBean val) {
                return val.name;
            }
        }, new DiffUtil.ItemCallback<TrackInfoBean>() {
            @Override
            public boolean areItemsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return isSameTrack(oldItem, newItem);
            }

            @Override
            public boolean areContentsTheSame(@NonNull @NotNull TrackInfoBean oldItem, @NonNull @NotNull TrackInfoBean newItem) {
                return isSameTrack(oldItem, newItem);
            }
        }, bean, trackInfo.getSubtitleSelected(false));
        dialog.show();
    }

    private boolean hasExoInternalSubtitle(AbstractPlayer mediaPlayer) {
        if (!(mediaPlayer instanceof ExoPlayer)) return false;
        TrackInfo trackInfo = ((ExoPlayer) mediaPlayer).getTrackInfo();
        return trackInfo != null && !trackInfo.getSubtitle().isEmpty();
    }

    private void hideExoInternalSubtitle() {
        exoInternalSubtitle = false;
        exoCues.clear();
        if (mController != null && mController.mExoSubtitleView != null) {
            mController.mExoSubtitleView.setCues(exoCues);
            mController.mExoSubtitleView.setVisibility(View.GONE);
        }
    }

    private void onExoCues(List<Cue> cues) {
        if (!isAdded() || !exoInternalSubtitle) return;
        exoCues.clear();
        if (cues != null) exoCues.addAll(cues);
        requireActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                applyExoSubtitleSettings();
            }
        });
    }

    private void applyExoSubtitleSettings() {
        if (!exoInternalSubtitle || mController == null || mController.mExoSubtitleView == null) return;
        float scale = SubtitleHelper.getExoSubtitleScale() / 100f;
        float position = SubtitleHelper.getExoSubtitlePosition();
        mController.mExoSubtitleView.setFractionalTextSize(0.0533f * scale);
        mController.mExoSubtitleView.setBottomPaddingFraction(limit(0.08f + position / 100f, 0f, 0.9f));

        List<Cue> displayCues = new ArrayList<>();
        for (Cue cue : exoCues) {
            if (cue.bitmap == null) {
                displayCues.add(cue);
                continue;
            }
            Cue.Builder builder = cue.buildUpon();
            if (cue.size != Cue.DIMEN_UNSET) {
                builder.setSize(limit(cue.size * scale, 0f, 1f));
            }
            if (cue.bitmapHeight != Cue.DIMEN_UNSET) {
                builder.setBitmapHeight(limit(cue.bitmapHeight * scale, 0f, 1f));
            }
            if (cue.line != Cue.DIMEN_UNSET) {
                builder.setLine(limit(cue.line - position / 100f, 0f, 1f), cue.lineType);
            }
            displayCues.add(builder.build());
        }
        mController.mExoSubtitleView.setCues(displayCues);
    }

    private float limit(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    void setTip(String msg, boolean loading, boolean err) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(new Runnable() { //影魔
            @Override
            public void run() {
                mPlayLoadTip.setText(msg);
                mPlayLoadTip.setVisibility(View.VISIBLE);
                mPlayLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
                mPlayLoadErr.setVisibility(err ? View.VISIBLE : View.GONE);
            }
        });
    }

    void hideTip() {
        mPlayLoadTip.setVisibility(View.GONE);
        mPlayLoading.setVisibility(View.GONE);
        mPlayLoadErr.setVisibility(View.GONE);
    }

    void hideTipOnUiThread() {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                hideTip();
            }
        });
    }

    void errorWithRetry(String err, boolean finish) {
        errorWithRetry(err, finish, false);
    }

    /**
     * ★ r204 方案 A：只有“播放器自身报错”（STATE_ERROR → errReplay）才允许换内核。
     * 起播超时 / 嗅探失败 / 解析错误一律只换线路、换源，不再换播放器。
     *
     * <p>★ r225（004 日志实证）：再细分一层——若这次错误是 <b>IO/传输类</b>
     * （{@code ERROR_CODE_IO_*}，或异常链里有 {@link java.io.IOException}，典型如 SSL 被 reset、
     * manifest 拉不下来），换内核不可能解决，一律只换线。004 那次正是如此：切到 IJK 空转 6s 后回滚。
     * 只有解码/解析/渲染类错误才继续允许换内核（那才是换内核有意义的场景）。</p>
     */
    void errorWithRetryOnPlayerError(String err, boolean finish) {
        boolean ioLike = false;
        try {
            int pl = mVodPlayerCfg == null ? -1 : mVodPlayerCfg.optInt("pl", -1);
            // pl==1 是 IJK：Exo 侧的错误标记对 IJK 无效，保持原行为
            ioLike = pl != 1 && xyz.doikki.videoplayer.exo.ExoMediaPlayer.lastErrorWasIo(3000L);
        } catch (Throwable ignored) {
        }
        if (ioLike) {
            LOG.i("echo-autoRetry player error is IO-like, line-only (no kernel switch)");
        }
        errorWithRetry(err, finish, !ioLike);
    }

    private void errorWithRetry(String err, boolean finish, boolean allowSwitchPlayer) {
        if (isPlaybackStarted()) {
            cancelPlayTimeout();
            hideTipOnUiThread();
            return;
        }
        boolean retried = allowSwitchPlayer ? autoRetry() : autoRetryLineOnly();
        if (!retried) {
            stopMusicSessionForFailedPlayback();
            if (!isAdded()) return;
            requireActivity().runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (finish) {
                        setTip(err, false, true);
                        Toast.makeText(mContext, err, Toast.LENGTH_SHORT).show();
                    } else {
                        setTip(err, false, true);
                    }
                }
            });
        }
    }

    private void stopMusicSessionForFailedPlayback() {
        switchingPlayback = false;
        audioPlayback = false;
        MusicPlaybackService.stop(getContext(), this);
    }

    void playUrl(String url, HashMap<String, String> headers) {
        // ★ r218a：进到这里就说明「本轮已经拿到可播地址」—— 必须在下面的武装**之前**置位。
        //   原实现把置位放在 [vod] start 那行旁边（更晚），而 playUrl 入口就已经武装了一次，
        //   于是那次武装永远读到 url=false、永远按 6s 算。真机 1406 日志：
        //   `echo-switchLinePlay start timeout budget=6000 url=false` 与 `[vod] start` 同一毫秒。
        roundUrlDelivered = true;
        startSwitchLinePlayTimeout();
        url = attachProxySiteKey(url);
        if(!url.startsWith("data:application"))EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH, url));//更新播放地址
        boolean prefetchOn = PrefetchManager.isEnabled();
        if (!Hawk.get(HawkConfig.M3U8_PURIFY, false) && !prefetchOn) {
            goPlayUrl(url,headers);
            return;
        }
        if (url.startsWith("http://127.0.0.1") || !url.contains(".m3u8")) {
            goPlayUrl(url,headers);
            return;
        }
        if(DefaultConfig.noAd(mVodInfo.playFlag)){
            goPlayUrl(url,headers);
            return;
        }
        mController.playM3u8(url,headers);
    }
    public void goPlayUrl(String url, HashMap<String, String> headers) {
        if (TextUtils.isEmpty(url)) {
            handleResolvePlayUrlFailed("获取播放地址为空");
            return;
        }
        if(autoRetryCount==0)webPlayUrl=url;
        if (mActivity == null) return;
        if (!isAdded()) return;
        final String finalUrl = url;
        requireActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                stopParse();
                if (mVideoView != null) {
                    if (finalUrl != null) {
                        String url = finalUrl;
                        try {
                            int playerType = mVodPlayerCfg.getInt("pl");
                            if (playerType >= 10) {
                                mVideoView.release();
                                List<VodInfo.VodSeries> list = getPlayingSeriesList();
                                VodInfo.VodSeries vs = list.isEmpty() ? null : list.get(clampIndex(mVodInfo.playIndex, list));
                                String playTitle = mVodInfo.name + (vs == null ? "" : " " + vs.name);
                                setTip("调用外部播放器" + PlayerHelper.getPlayerName(playerType) + "进行播放", true, false);
                                boolean callResult = false;
                                long progress = getSavedProgress(progressKey);
                                callResult = PlayerHelper.runExternalPlayer(playerType, requireActivity(), url, playTitle, playSubtitle, headers, progress);
                                setTip("调用外部播放器" + PlayerHelper.getPlayerName(playerType) + (callResult ? "成功" : "失败"), callResult, !callResult);
                                return;
                            }
                        } catch (JSONException e) {
                            e.printStackTrace();
                        }
                        playTimeoutBasePosition = getSavedProgress(progressKey);
                        boolean forceExoPlayer = url.startsWith("data:application/dash+xml;base64,")
                                || url.contains(".mpd") || url.contains("type=mpd");
                        // r200：给服务端分片度量打上播放器标签（ijk / exo），
                        //   这样两种播放器用的是同一把尺子，可以直接横向比较。
                        try {
                            int pl = mVodPlayerCfg.optInt("pl", Hawk.get(HawkConfig.PLAY_TYPE, 2));
                            PrefetchManager.get().setPlayerTag(pl == 1 ? "ijk" : "exo");
                        } catch (Throwable ignored) {
                        }
                        if (url.startsWith("data:application/dash+xml;base64,")) {
                            PlayerHelper.updateCfg(mVideoView, mVodPlayerCfg, 2);
                            App.getInstance().setDashData(url.split("base64,")[1]);
                            url = ControlManager.get().getAddress(true) + "dash/proxy.mpd";
                        } else if (url.contains(".mpd") || url.contains("type=mpd")) {
                            PlayerHelper.updateCfg(mVideoView, mVodPlayerCfg, 2);
                        } else {
                            PlayerHelper.updateCfg(mVideoView, mVodPlayerCfg);
                        }
                        mController.hidePauseRoot();
                        boolean reusePlayer = !forceExoPlayer && mVideoView.getMediaPlayer() != null;
                        if (!reusePlayer) hideTip();
                        if (!reusePlayer && mVideoView.getMediaPlayer() != null) {
                            mVideoView.release();
                        }
                        mVideoView.setProgressKey(progressKey);
                        if (headers != null) {
                            mVideoView.setUrl(url, headers);
                        } else {
                            mVideoView.setUrl(url);
                        }
                        startSwitchLinePlayTimeout();
                        LOG.i("[vod] start reuse=" + reusePlayer + " url=" + url);
                        // ★ r218：地址已下发 ⇒ 本轮用完整预算（10s），而不是 6s 的「没地址」预算。
                        roundUrlDelivered = true;
                        vodFirstFrameLogged = false;
                        if (reusePlayer) {
                            mVideoView.skipPositionWhenPlay((int) playTimeoutBasePosition);
                            mVideoView.replay(false);
                        } else {
                            mVideoView.start();
                        }
                        mController.resetSpeed();
                    }
                }
            }
        });
    }

    private String attachProxySiteKey(String url) {
        if (TextUtils.isEmpty(url) || TextUtils.isEmpty(sourceKey)) return url;
        if (!url.startsWith(ControlManager.get().getAddress(true) + "proxy?")) return url;
        if (url.contains("siteKey=")) return url;
        try {
            return url + (url.contains("?") ? "&" : "?") + "siteKey=" + URLEncoder.encode(sourceKey, "UTF-8");
        } catch (Throwable th) {
            return url + (url.contains("?") ? "&" : "?") + "siteKey=" + sourceKey;
        }
    }

    private void initSubtitleView() {
        TrackInfo trackInfo = null;
        AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
        mController.mLyricView.setTextSize(previewMode ? 16 : 24);
        mController.mLyricView.setVisibility(View.GONE);
        mController.mLyricView.reset();
        mController.mLyricView.bindToMediaPlayer(mediaPlayer);
        mController.mLyricView.setMergeSameTime(true);
        mController.mLyricView.setLyricMode(true);
        mController.mLyricView.setPlaySubtitleCacheKey(lyricCacheKey);
        mController.mSubtitleView.hasInternal = false;
        mController.mSubtitleView.isInternal = false;
        hideExoInternalSubtitle();
        if (mediaPlayer instanceof IjkMediaPlayer) {
            trackInfo = ((IjkMediaPlayer)mediaPlayer).getTrackInfo();
            if (trackInfo != null && trackInfo.getSubtitle().size() > 0) {
                mController.mSubtitleView.hasInternal = true;
            }
            //默认选中第一个音轨 一般第一个音轨是国语 && 加载上一次选中的
            ((IjkMediaPlayer)mediaPlayer).loadDefaultTrack(trackInfo,progressKey);
            ((IjkMediaPlayer)mediaPlayer).setOnTimedTextListener(new IMediaPlayer.OnTimedTextListener() {
                @Override
                public void onTimedText(IMediaPlayer mp, IjkTimedText text) {
                    if(text==null)return;
                    if (mController.mSubtitleView.isInternal) {
                        com.github.tvbox.osc.subtitle.model.Subtitle subtitle = new com.github.tvbox.osc.subtitle.model.Subtitle();
                        subtitle.content = text.getText();
                        mController.mSubtitleView.onSubtitleChanged(subtitle);
                    }
                }
            });
        }
        if (mediaPlayer instanceof ExoPlayer) {
            ExoPlayer exoPlayer = (ExoPlayer) mediaPlayer;
            trackInfo = exoPlayer.getTrackInfo();
            if (trackInfo != null && !trackInfo.getSubtitle().isEmpty()) {
                mController.mSubtitleView.hasInternal = true;
                exoInternalSubtitle = true;
                mController.mExoSubtitleView.setVisibility(View.VISIBLE);
                exoPlayer.setInternalSubtitleDelay(SubtitleHelper.getTimeDelay());
                exoPlayer.setOnCuesListener(new ExoPlayer.OnCuesListener() {
                    @Override
                    public void onCues(List<Cue> cues) {
                        onExoCues(cues);
                    }
                });
                applyExoSubtitleSettings();
            }
            exoPlayer.loadDefaultTrack(progressKey);
        }
        if (!TextUtils.isEmpty(playLyric)) {
            mController.mLyricView.setSubtitlePath(playLyric);
            mController.mLyricView.setVisibility(View.VISIBLE);
        }
        mController.mSubtitleView.bindToMediaPlayer(mVideoView.getMediaPlayer());
        mController.mSubtitleView.setPlaySubtitleCacheKey(subtitleCacheKey);
        String subtitlePathCache = (String)CacheManager.getCache(MD5.string2MD5(subtitleCacheKey));
        if (subtitlePathCache != null && !subtitlePathCache.isEmpty()) {
            hideExoInternalSubtitle();
            mController.mSubtitleView.setSubtitlePath(subtitlePathCache);
        } else {
            if (playSubtitle != null && playSubtitle .length() > 0) {
                hideExoInternalSubtitle();
                mController.mSubtitleView.setSubtitlePath(playSubtitle);
            } else {
                if (mController.mSubtitleView.hasInternal) {
                    if (mediaPlayer instanceof ExoPlayer) {
                        ((ExoPlayer) mediaPlayer).setInternalSubtitleDelay(SubtitleHelper.getTimeDelay());
                        exoInternalSubtitle = true;
                        mController.mExoSubtitleView.setVisibility(View.VISIBLE);
                        applyExoSubtitleSettings();
                    } else if (mediaPlayer instanceof IjkMediaPlayer && trackInfo != null && trackInfo.getSubtitle().size() > 0) {
                        mController.mSubtitleView.isInternal = true;
                        List<TrackInfoBean> subtitleTrackList = trackInfo.getSubtitle();
                        int selectedIndex = trackInfo.getSubtitleSelected(true);
                        boolean hasMandarin = false;
                        for (TrackInfoBean subtitleTrackInfoBean : subtitleTrackList) {
                            if ("国语".equals(subtitleTrackInfoBean.language)) {
                                hasMandarin = true;
                                if (selectedIndex != subtitleTrackInfoBean.trackId) {
                                    ((IjkMediaPlayer) mediaPlayer).setTrack(subtitleTrackInfoBean.trackId);
                                    break;
                                }
                            }
                        }
                        if (!hasMandarin) {
                            ((IjkMediaPlayer) mediaPlayer).setTrack(subtitleTrackList.get(0).trackId);
                        }
                    }
                }
            }
        }
    }

    private String getSubtitleUrl(JSONObject object) {
        if (object == null) return "";
        String url = object.optString("url", "");
        if (!TextUtils.isEmpty(url) && !FileUtils.hasExtension(url)) {
            String format = object.optString("format", "");
            String name = object.optString("name", "字幕");
            String ext = ".srt";
            if ("text/x-ssa".equals(format)) {
                ext = ".ass";
            } else if ("text/vtt".equals(format)) {
                ext = ".vtt";
            } else if ("text/lrc".equals(format)) {
                ext = ".lrc";
            }
            String filename = name + (name.toLowerCase(Locale.ROOT).endsWith(ext) ? "" : ext);
            url += "#" + mController.encodeUrl(filename);
        }
        return url;
    }

    private boolean isLyricSubtitle(String name) {
        if (TextUtils.isEmpty(name)) return false;
        String value = name.toLowerCase(Locale.ROOT);
        return value.contains("lyric") || value.contains("lrc") || name.contains("歌词");
    }

    private void clearLyricView() {
        if (mController == null || mController.mLyricView == null) return;
        mController.mLyricView.setVisibility(View.GONE);
        mController.mLyricView.destroy();
        mController.mLyricView.setText("");
    }

    private void initViewModel() {
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        playResultObserver = new Observer<JSONObject>() {
            @Override
            public void onChanged(JSONObject info) {
                if (info == null) publishQuality(null);
                if (info != null) {
                    try {
                        if (isStalePlayResult(info)) {
                            LOG.i("echo-ignore stale play result");
                            return;
                        }
                        // ★ v99-r44：起播连发节流 —— 同一播放项的播放信息结果只放行第一个。
                        //
                        // 实测（真机日志 2026-10-24，两份日志同构）：进详情起播后 0.3 秒内
                        // `playResult.setValue` 被触发 14~25 次（getPlay 串行完成，seq 检查
                        // 全部通过），每次都跑完整解析链（initParse → doParse → loadWebView
                        // → WebView.loadUrl）。窗口内**没有任何 play 网络请求** ⇒ 这些是本地
                        // spider 路径的重复结果，对用户体验只有坏处：
                        //   · 主线程被 25 轮完整解析链打满 ⇒ 用户感知「切源卡卡的」；
                        //   · WebView 被密集导航 ⇒ 推高系统 WebView native 崩溃概率
                        //     （崩溃日志与无崩溃日志在这一段完全同构，差别只在设备 GPU 偶发）。
                        //
                        // 判据用 progressKey（源+id+线路+下标+集名，服务端原样回带）：
                        // 同一个 key 已经起播过，后续重复结果直接丢弃。
                        // 失败结果（info == null）不记账 ⇒ 自动重试/换线后的成功仍能放行；
                        // 用户主动重播（play(true)）会清账，不会被误挡。
                        if (!TextUtils.isEmpty(progressKey)
                                && TextUtils.equals(progressKey, lastResolvedProgressKey)) {
                            LOG.i("echo-ignore duplicate play result key=" + progressKey);
                            return;
                        }
                        mHandler.removeMessages(MSG_RESOLVE_PLAY_URL_TIMEOUT);
                        publishQuality(info);
                        webPlayUrl = null;
                        progressKey = info.optString("proKey", null);
                        boolean parse = info.optString("parse", "1").equals("1");
                        boolean jx = info.optString("jx", "0").equals("1");
                        playSubtitle = info.optString("subt", "");
                        playLyric = info.optString("lyric", "");
                        lyricCacheKey = info.optString("lyricKey", null);
                        if (TextUtils.isEmpty(lyricCacheKey) && !TextUtils.isEmpty(progressKey)) {
                            lyricCacheKey = progressKey + "-lyric";
                        }
                        JSONArray lyrics = info.optJSONArray("lyrics");
                        if (lyrics != null && lyrics.length() > 0) {
                            playLyric = getSubtitleUrl(lyrics.optJSONObject(0));
                        }
                        JSONArray subtitles = info.optJSONArray("subs");
                        if (subtitles != null) {
                            for (int i = 0; i < subtitles.length(); i++) {
                                JSONObject obj = subtitles.optJSONObject(i);
                                if (obj == null) continue;
                                String url = getSubtitleUrl(obj);
                                String name = obj.optString("name", "");
                                if (isLyricSubtitle(name)) {
                                    if (TextUtils.isEmpty(playLyric)) playLyric = url;
                                } else if (TextUtils.isEmpty(playSubtitle)) {
                                    playSubtitle = url;
                                }
                            }
                        }
                        subtitleCacheKey = info.optString("subtKey", null);
                        String playUrl = info.optString("playUrl", "");
                        String flag = info.optString("flag");
                        Object rawUrl = info.opt("url");
                        String url = rawUrl instanceof JSONArray ? rawUrl.toString() : String.valueOf(rawUrl);
                        if(url.startsWith("[")){
                            url=mController.firstUrlByArray(url);
                        }
                        String artwork = info.optString("artwork", "");
                        if (TextUtils.isEmpty(artwork) && !TextUtils.isEmpty(playLyric) && mVodInfo != null) {
                            artwork = mVodInfo.pic;
                        }
                        playArtwork = artwork;
                        mVideoView.setArtwork(playArtwork);
                        String msg = info.optString("msg", "");
                        if (!TextUtils.isEmpty(msg)) {
                            handleResolvePlayUrlFailed(msg);
                            return;
                        }
                        String danmaku = info.optString("danmaku", "").trim();
                        final String danmuProgressKey = progressKey;
                        HashMap<String, String> headers = null;
                        webUserAgent = null;
                        webHeaderMap = null;
                        headers = getHeaders(info);
                        if (headers != null) {
                            webHeaderMap = headers;
                            webUserAgent = getHeaderValue(headers, "user-agent");
                            if (webUserAgent != null) webUserAgent = webUserAgent.trim();
                        }
                        if (parse || jx) {
                            boolean userJxList = (playUrl.isEmpty() && ApiConfig.get().getVipParseFlags().contains(flag)) || jx;
                            // 记账放在起播动作之前：这一 key 的解析链从此只跑一次
                            lastResolvedProgressKey = progressKey;
                            initParse(flag, userJxList, playUrl, url);
                        } else {
                            lastResolvedProgressKey = progressKey;
                            mController.showParse(false);
                            playUrl(playUrl + url, headers);
                        }
                        if (TextUtils.isEmpty(danmaku)) {
                            checkDanmu("");
                            searchDanmu("");
                        } else {
                            checkDanmu(danmaku, () -> {
                                if (TextUtils.equals(danmuProgressKey, progressKey)) {
                                    searchDanmu("");
                                }
                            });
                        }
                    } catch (Throwable th) {
                        handleResolvePlayUrlFailed("获取播放信息错误");
                    }
                } else {
//                    获取播放信息错误后只需再重试一次
                    handleResolvePlayUrlFailed("获取播放信息错误");
                }
            }
        };
        sourceViewModel.playResult.observeForever(playResultObserver);
    }

    public boolean selectQuality(int position) {
        if (qualityResult == null) return false;
        try {
            JSONArray urls = new JSONArray(qualityResult.optString("url"));
            String url = urls.optString(position * 2 + 1);
            if (TextUtils.isEmpty(url)) return false;
            String playUrl = qualityResult.optString("playUrl", "");
            String flag = qualityResult.optString("flag");
            boolean parse = qualityResult.optString("parse", "1").equals("1");
            boolean jx = qualityResult.optString("jx", "0").equals("1");
            HashMap<String, String> headers = getHeaders(qualityResult);
            if (parse || jx) {
                boolean userJxList = (playUrl.isEmpty() && ApiConfig.get().getVipParseFlags().contains(flag)) || jx;
                initParse(flag, userJxList, playUrl, url);
            } else {
                mController.showParse(false);
                playUrl(playUrl + url, headers);
            }
            return true;
        } catch (Throwable th) {
            return false;
        }
    }

    private void publishQuality(JSONObject info) {
        try {
            JSONArray urls = new JSONArray(info == null ? "" : info.optString("url"));
            if (urls.length() < 4 || urls.length() % 2 != 0) throw new JSONException("invalid quality urls");
            qualityResult = new JSONObject(info.toString());
            EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_PLAY_QUALITY, qualityResult));
        } catch (Throwable th) {
            qualityResult = null;
            EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_PLAY_QUALITY, null));
        }
    }

    private void searchDanmu(String danmaku) {
        if (!TextUtils.isEmpty(danmaku) || !DanmakuApi.canSearch() || mVodInfo == null) return;
        VodInfo.VodSeries series = getCurrentSeries(mVodInfo.playFlag, mVodInfo.playIndex);
        String key = progressKey;
        DanmakuApi.search(mVodInfo.name, series == null ? "" : series.name, new DanmakuApi.SearchCallback() {
            @Override
            public void onFound(String url) {
                if (!TextUtils.equals(key, progressKey)) return;
                checkDanmu(url);
            }

            @Override
            public void onNotFound() {
                if (!TextUtils.equals(key, progressKey)) return;
                checkDanmu("");
            }
        });
    }

    boolean isStalePlayResult(JSONObject info) {
        if (mVodInfo == null || mVodInfo.seriesMap == null || TextUtils.isEmpty(progressKey)) return false;
        String resultKey = info.optString("proKey", "");
        if (!TextUtils.isEmpty(resultKey) && !progressKey.equals(resultKey)) return true;
        String resultFlag = info.optString("flag", "");
        if (!TextUtils.isEmpty(resultFlag) && !resultFlag.equals(mVodInfo.playFlag)) return true;
        String sourceUrl = info.optString("key", "");
        if (!TextUtils.isEmpty(sourceUrl)) {
            VodInfo.VodSeries vs = getCurrentSeries(mVodInfo.playFlag, mVodInfo.playIndex);
            return vs != null && !sourceUrl.equals(vs.url);
        }
        return false;
    }

    public void setData(Bundle bundle) {
//        mVodInfo = (VodInfo) bundle.getSerializable("VodInfo");
        mVodInfo = App.getInstance().getVodInfo();
        sourceKey = bundle.getString("sourceKey");
        sourceBean = ApiConfig.get().getSource(sourceKey);
        ApiConfig.get().setCurrentPlaySourceKey(sourceKey);
        // ★ r226-P3：换线路 / 换源 ⇒ 播放器引擎回到「源默认」。
        //   setData 是**所有**起播入口的唯一汇聚点（首次 / 换集 / 详情页手动切线路 / 换源 / 预览全屏），
        //   而 PlayFragment 实例在详情页内是复用的（ensurePlayFragment 只创建一次），
        //   所以用「sourceKey|playFlag」作身份：身份变了就是换线路或换源。
        //   同一线路内换集（playFlag 不变）不动引擎 —— 避免每集都把用户手选的软解顶掉。
        String nowEngineKey = engineKey();
        boolean lineOrSourceChanged = lastEngineKey != null && !nowEngineKey.equals(lastEngineKey);
        initPlayerCfg();
        if (lineOrSourceChanged) {
            resetPlayerEngineForNewSource();
            LOG.i("echo-reset player engine on lineOrSource change: " + lastEngineKey + " -> " + nowEngineKey);
        }
        lastEngineKey = nowEngineKey;
        triedLineFlags.clear();
        play(false);
    }

    /** r226-P3：当前「流身份」= 源 + 线路。用于判断本次 setData 是否属于换线路/换源。 */
    private String engineKey() {
        String sk = sourceKey == null ? "" : sourceKey;
        String fl = (mVodInfo == null || mVodInfo.playFlag == null) ? "" : mVodInfo.playFlag;
        return sk + "|" + fl;
    }

    private void initData() {
        /*Intent intent = getIntent();
        if (intent != null && intent.getExtras() != null) {

        }*/
    }

    void initPlayerCfg() {
        try {
            mVodPlayerCfg = new JSONObject(mVodInfo.playerCfg);
        } catch (Throwable th) {
            mVodPlayerCfg = new JSONObject();
        }
        try {
            if (!mVodPlayerCfg.has("pl")) {
                mVodPlayerCfg.put("pl", (sourceBean.getPlayerType() == -1) ? (int)Hawk.get(HawkConfig.PLAY_TYPE, 2) : sourceBean.getPlayerType());
            }
            if (mVodPlayerCfg.optInt("pl", 2) == 0) {
                mVodPlayerCfg.put("pl", 2);
            }
            // ★ v99-r82：默认渲染方式 = SurfaceView（只影响新安装设备，不迁移旧值）
            mVodPlayerCfg.put("pr", Hawk.get(HawkConfig.PLAY_RENDER, 1));
            if (!mVodPlayerCfg.has("ijk")) {
                mVodPlayerCfg.put("ijk", Hawk.get(HawkConfig.IJK_CODEC, "硬解码"));
            }
            if (!mVodPlayerCfg.has("sc")) {
                mVodPlayerCfg.put("sc", Hawk.get(HawkConfig.PLAY_SCALE, 0));
            }
            if (!mVodPlayerCfg.has("sp")) {
                mVodPlayerCfg.put("sp", 1.0f);
            }
            if (!mVodPlayerCfg.has("st")) {
                mVodPlayerCfg.put("st", 0);
            }
            if (!mVodPlayerCfg.has("et")) {
                mVodPlayerCfg.put("et", 0);
            }
        } catch (Throwable th) {

        }
        // r226：让日志能直接看到"这次起播用的是哪个引擎"（切站走这里重建配置）
        try {
            LOG.i("echo-player cfg init pl=" + mVodPlayerCfg.optInt("pl", 2)
                    + " src=" + (sourceKey == null ? "" : sourceKey));
        } catch (Throwable ignored) {
        }
        mController.setPlayerConfig(mVodPlayerCfg);
    }

    public boolean onBackPressed() {
        int requestedOrientation = requireActivity().getRequestedOrientation();
        if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT || requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT || requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT) {
            requireActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            mController.mLandscapePortraitBtn.setText("竖屏");
        }
        if (mController.onBackPressed()) {
            return true;
        }
        return false;
    }

    public void setExitingPreview(boolean exitingPreview) {
        this.exitingPreview = exitingPreview;
    }

    /**
     * 宿主 Activity 即将销毁时调用的**无条件停止**入口。
     *
     * <p>与 {@link #onPause()} 的区别：onPause 会尊重「纯音频后台播放」这一产品能力
     * （{@code hasAudioOnlyPlayback()} 为真时不暂停），而这里代表"播放生命周期彻底
     * 结束"，任何情况下都必须让播放器停下来，避免声音留在后台。</p>
     *
     * <p>之所以单独开一个方法，而不是直接复用 onPause：两者语义不同 ——
     * 一旦混用，将来任何一处调整都可能再次让"退出后仍有声音"回归。
     * 这个方法不读任何状态标记（exitingPreview / userPaused 都不看），
     * 只做一件事：停。</p>
     */
    public void stopPlaybackForDetach() {
        cancelDeferredPause();
        if (mVideoView == null) return;
        // 宿主 Activity 要销毁了 —— 先把实时进度落盘，再去停播放器。
        // 这里保存而非依赖 release() 内部的 saveProgress()：release() 里那次用的是
        // VideoView 缓存的 mCurrentPosition，而这才是当前的真实位置。
        saveCurrentProgressNow();
        try {
            lastProgrammaticPauseMs = System.currentTimeMillis();
            mVideoView.pause();
        } catch (Throwable th) {
            LOG.i("echo-lifecycle stopPlaybackForDetach pause failed: " + th.getMessage());
        }
        // VideoView.pause() 在「未进入播放态」时（IDLE / PREPARING / BUFFERING）
        // 只还焦点、不真正停下解码；而 release() 会无条件清理音频焦点、关闭
        // 屏幕常亮并释放播放器，是这里唯一能保证"绝不留声音"的手段。
        // release() 本身幂等（内部对 STATE_IDLE 有保护），且在 onDestroyView 中
        // 还会再调一次，重复调用是安全的。
        try {
            mVideoView.release();
        } catch (Throwable th) {
            LOG.i("echo-lifecycle stopPlaybackForDetach release failed: " + th.getMessage());
        }
        LOG.i("echo-lifecycle stopPlaybackForDetach done");
    }

    /**
     * 控制器上报的播放/暂停状态变化（见 VodController.onPlayStateChanged）。
     *
     * <p>只有「退后台」或「切集/切源重建播放器」引起的暂停才允许恢复播放；
     * 用户在暂停态下按 Home 再切回，必须保持暂停。
     *
     * <p>判定依据：
     * <ul>
     *   <li>距最近一次程序化暂停（{@link #lastProgrammaticPauseMs}）不足
     *       {@link #PROGRAMMATIC_PAUSE_WINDOW_MS} → 是退后台/可见性变化引起，忽略</li>
     *   <li>{@code exitingPreview} → 退出预览，忽略</li>
     *   <li>其余情况收到 {@code STATE_PAUSED} → 判定为用户主动暂停，置 {@code userPaused=true}</li>
     * </ul>
     *
     * @param pausedByUser 控制器观察到的「进入了暂停态」这一事实
     */
    public void onPlayPauseStateChanged(boolean pausedByUser) {
        if (!pausedByUser) {
            // 播放态 → 用户表达了想播，清除暂停意图
            userPaused = false;
            return;
        }
        // 程序化暂停（退后台 / 可见性变化 / 退出预览）会在极短时间内触发 STATE_PAUSED，
        // 用时间窗判定：距我们主动调 pause() 以内的，都不算用户意图。
        if (exitingPreview
                || System.currentTimeMillis() - lastProgrammaticPauseMs < PROGRAMMATIC_PAUSE_WINDOW_MS) {
            return;
        }
        userPaused = true;
        LOG.i("echo-lifecycle userPaused=true");
    }

    private boolean hasAudioOnlyPlayback() {
        return Boolean.TRUE.equals(getAudioOnlyPlayback());
    }

    private Boolean getAudioOnlyPlayback() {
        if (mVideoView == null) return null;
        try {
            AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
            TrackInfo trackInfo = null;
            if (mediaPlayer instanceof IjkMediaPlayer) {
                trackInfo = ((IjkMediaPlayer) mediaPlayer).getTrackInfo();
            } else if (mediaPlayer instanceof ExoPlayer) {
                trackInfo = ((ExoPlayer) mediaPlayer).getTrackInfo();
            }
            if (trackInfo == null) return null;
            return !trackInfo.getAudio().isEmpty() && trackInfo.getVideo().isEmpty();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void updateMusicSession() {
        if (!MusicPlaybackService.isSupported(getContext())) return;
        if (switchingPlayback) return;
        Boolean audioOnly = getAudioOnlyPlayback();
        if (audioOnly != null) audioPlayback = audioOnly;
        if (audioPlayback && TextUtils.isEmpty(playArtwork) && mVodInfo != null && !TextUtils.isEmpty(mVodInfo.pic)) {
            playArtwork = mVodInfo.pic;
            mVideoView.setArtwork(playArtwork);
        }
        if (mVodInfo == null || mVideoView == null || !audioPlayback
                || mVideoView.getCurrentPlayState() == VideoView.STATE_ERROR
                || mVideoView.getCurrentPlayState() == VideoView.STATE_PLAYBACK_COMPLETED) {
            MusicPlaybackService.stop(getContext(), this);
            audioPlayback = false;
            return;
        }
        VodInfo.VodSeries currentSeries = getCurrentSeries(mVodInfo.playFlag, mVodInfo.playIndex);
        String episode = currentSeries == null || TextUtils.isEmpty(currentSeries.name) ? "" : currentSeries.name;
        MusicPlaybackService.update(getContext(), this,
                TextUtils.isEmpty(mVodInfo.name) ? "TVBox" : mVodInfo.name,
                episode, mVodInfo.pic, mVideoView.getCurrentPosition(),
                mVideoView.getDuration(), mVideoView.isPlaying());
    }

    public void resumeFromMediaSession() {
        if (mVideoView != null) {
            mVideoView.start();
            updateMusicSession();
        }
    }

    public void pauseFromMediaSession() {
        if (mVideoView != null) {
            mVideoView.pause();
            updateMusicSession();
        }
    }

    public void stopFromMediaSession() {
        if (mVideoView != null) mVideoView.pause();
        MusicPlaybackService.stop(getContext(), this);
    }

    public void seekFromMediaSession(long position) {
        if (mVideoView != null) {
            mVideoView.seekTo(position);
            updateMusicSession();
        }
    }

    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null) {
            if (mController.onKeyEvent(event)) {
                return true;
            }
        }
        return false;
    }

    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event !=null) {
            if (mController.onKeyDown(keyCode,event)) {
                return true;
            }
        }
        return false;
    }

    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (event !=null) {
            if (mController.onKeyUp(keyCode,event)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onPause() {
        super.onPause();
        // ★ 这里曾经有 `!exitingPreview` 这个前置条件，是「退出到首页声音还在」的直接原因。
        //
        //   exitingPreview 的本意只是「从全屏退回详情页小窗预览」，此时确实不该暂停。
        //   但它是 DetailActivity.onBackPressed() 无条件置 true、只有本 Fragment 的
        //   onResume() 才会清掉的**残留布尔标记**。于是出现这条路径：
        //     全屏播放 → 返回（置 true）→ 详情页可见但 PlayFragment 不触发 onResume
        //     → 再返回一次退到 TVBox 首页 → onPause 因 exitingPreview 为真而**跳过暂停**
        //     → 播放器仍在后台出声，音频焦点也没还。
        //   小米盒子 3 增强版上「退出到首页还有声音」即由此而来（TV 上
        //   MusicPlaybackService.isSupported() 为 false，声音只可能来自播放器本体）。
        //
        //   修复：不再依赖该布尔标记，改用与 onPlayPauseStateChanged() 完全相同的
        //   时间窗口语义 —— 退出预览引起的那次 STATE_PAUSED 会落在窗口内被自然忽略，
        //   无需在暂停路径上看 exitingPreview。这样暂停与否只取决于「是否在播」，
        //   不会因为一个标记的残留而失效。
        // ★ 退出 / 切后台时，先把手上的实时进度落盘，再去暂停。
        //
        //   进度原本只在 VideoView.release() 内部的 saveProgress() 才写库，
        //   而 release() 挂在 onDestroyView 上。只要进程没能正常走完销毁流程，
        //   这一整段的观看位置就彻底丢失，下次打开读到的还是上一次保存的旧值 ——
        //   典型表现：「播放中直接退出（然后清理后台）」以后，时间点回退到上一次。
        //
        //   走不到 onDestroy 的场景比想象中多：
        //     · 用户在最近任务里划掉应用 → 系统直接杀进程，无任何生命周期回调；
        //     · HomeActivity 退出时先 finishAllActivity() 再 killProcess()+exit(0)，
        //       而 finish() 是异步的，onDestroy 常常来不及执行就被杀掉；
        //     · 设备断电 / 强制关机。
        //   onPause 是除「进程被强杀」之外必然会执行的一道关卡，在这里先落盘。
        //   必须在 pause() 之前调用：暂停后 getCurrentPosition() 虽仍可读，
        //   但越早取越接近用户实际看到的画面。
        //
        // ★ 这里用节流版：系统瞬时抢焦点会让 onPause/onResume 反复触发，
        //   每次都同步写库（本项目开了 allowMainThreadQueries，写盘就发生在主线程）
        //   会白白拖慢主线程。抖动期间位置几乎没变，重复写同一个值没有意义。
        //   真正的退出由 onDestroyView() 那次无条件落盘兜底，不会漏记。
        //
        // ★ v99-r16：这里必须标脏（markDirty = true）。
        //   onPause 是「用户真的要离开播放画面」的信号（按 Home / 切到别的应用 /
        //   退到详情页），此时应当让进度尽快同步，否则会出现
        //   「电视上看的进度，手机上要等下次打开播放页才看得到」。
        //   位置没变时节流会直接跳过，所以瞬时抖动依然不会触发同步。
        saveProgressOnInterrupt(true);
        // v4.3 混合版：同集播放时历史 dataJson 不变，若只等 onStop 标 HISTORY 脏，
        // 用户直接划掉任务（onStop 未执行）就永远不会把该片顶到最近观看第一位。
        // 这里只做一次本机单行 HLC/updateTime 推进（无网络、不标脏），
        // 由 onStop 或下次启动的 reconcilePushedHlc 兜底上传。
        try {
            if (mVodInfo != null && mVideoView != null && mVideoView.getCurrentPosition() > 0
                    && !TextUtils.isEmpty(pkSourceKey) && !TextUtils.isEmpty(pkVodId)) {
                historyTouchedOnPause = RoomDataManger.touchVodRecordPlayback(pkSourceKey, pkVodId);
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        // P2：离开前台就不再因卡顿触发切源（回到前台会自动恢复）
        stallSwitchAllowed = false;
        // ★ 不立即暂停，改成「延迟确认」。
        //
        //   播放过程中 Activity 会被系统短暂抢走焦点（覆盖层闪现 / 其它应用短暂前台 /
        //   HDMI-CEC），随即又 onResume。若在这里直接 pause，画面上会闪一次暂停浮层
        //   （vod_control_pause 只在 STATE_PAUSED 显示），紧接着又被 onResume 播起来 ——
        //   「一瞬间暂停画面闪过」即由此而来，属于上游既有行为，与设备无关。
        //
        //   延迟确认后，短于窗口的抖动根本不会暂停；真的切后台则延迟到期照常暂停；
        //   退出场景另有 onDestroyView() 的 release() 兜底，不会把声音留在后台。
        if (mHandler != null) {
            mHandler.removeCallbacks(deferredPauseRun);
            mHandler.postDelayed(deferredPauseRun, PAUSE_CONFIRM_DELAY_MS);
        }
        LOG.i("echo-lifecycle onPause userPaused=" + userPaused + " exitingPreview=" + exitingPreview);
    }

    @Override
    public void onResume() {
        super.onResume();
        // ★ 回到前台 → 撤销 onPause 排下的「延迟确认暂停」。
        //   抖动窗口内回来时它还没执行，取消后播放器从未暂停，画面不会闪那一下；
        //   若已经暂停过（超过窗口），下面的 resume() 会照常把它播回来。
        if (mHandler != null) {
            mHandler.removeCallbacks(deferredPauseRun);
            // ★ v99-r14：启动播放中的周期落盘。放在 onResume 而不是「开始播放」回调里，
            //   是因为落盘本身有节流（位置没变就是空操作），不需要精确对齐播放状态；
            //   而 onResume 是「本 Fragment 真的在前台」的唯一可靠信号。
            mHandler.removeCallbacks(progressTickRun);
            mHandler.postDelayed(progressTickRun, PROGRESS_TICK_MS);
        }
        // ★ v99-r18：播放页可见 ⇒ App 在前台。
        //
        // 播放页在 DetailActivity 里，打开详情页时 HomeActivity 已经 onStop，于是
        // 「用户正盯着屏幕看片」被判成后台：armIdle 不排轮询、skipped() 也不重试脏数据，
        // 整部片子期间云端有变更完全拉不到。
        //
        // r17 直接复用 setForeground(true)，但被 HomeActivity.onStop 的 false 覆盖掉了 ——
        // 真实顺序是 Play.onResume(true) → Home.onStop(false)，后者必然赢（实测命中率 100%）。
        // 所以改成独立的 setPlaying()，由调度器把「首页可见」与「播放页可见」取或，互不覆盖。
        // 对应的 setPlaying(false) 在 onStop 里，见下方。
        SyncScheduler.setPlaying(true);
        // 与首页 onResume 同一套：onForeground 内部会 request("fg")，
        // 把被 HomeActivity.onStop 取消掉的自适应轮询链条重新接上。
        HistorySyncManager.onForeground();
        exitingPreview = false;
        // P2：回到前台，恢复「卡顿自动切源」能力
        stallSwitchAllowed = true;
        // ★ 关键闸门：用户主动暂停过 → 回到前台也不恢复播放，保持暂停画面。
        // 之前这里无条件 resume()，导致「暂停 → 回桌面 → 切回来自动播放」。
        if (mVideoView != null && !userPaused) {
            mVideoView.resume();
        }
        LOG.i("echo-lifecycle onResume userPaused=" + userPaused
                + " state=" + (mVideoView == null ? -1 : mVideoView.getCurrentPlayState()));
    }

    /**
     * ★ v99-r14：界面不可见 ⇒ 立刻排一次同步。
     *
     * <p><b>为什么必须放在 onStop 而不是原先设想的 onPause：</b></p>
     *
     * <p>onPause 会被系统<b>瞬时抢焦点</b>反复触发（覆盖层闪现 / HDMI-CEC / 其它应用短暂前台），
     * 在那里直接发同步会把这些抖动全变成同步请求；而原先打算用的
     * {@link #deferredPauseRun}（300ms 延迟确认）又有一个致命问题 ——
     * {@link #onDestroyView()} 末尾的 {@code mHandler.removeCallbacksAndMessages(null)}
     * 会把所有在排消息一起取消。<b>「上滑到多任务 → 划掉」这个手势通常 300ms 内就完成</b>，
     * 于是 deferredPauseRun 根本来不及执行，同步请求从未发出。</p>
     *
     * <p>onStop 恰好避开这两点：</p>
     * <ul>
     *   <li>它不被瞬时抢焦点触发（那是 onPause only）⇒ 不会因弹窗抖动发同步；</li>
     *   <li>它在「界面不可见」时就触发 —— <b>上滑手势一开始、recents 一可见就触发</b>，
     *       远早于划掉那一下，给上传留出了时间；</li>
     *   <li>Fragment 生命周期是 onPause → <b>onStop</b> → onDestroyView → onDestroy，
     *       onStop 早于那句 removeCallbacksAndMessages，<b>不会被它取消</b>。</li>
     * </ul>
     *
     * <p>覆盖的场景：按 Home、上滑到多任务（含随后划掉）、被全屏 Activity 覆盖、
     * 正常退出播放页。四种情况下脏数据都会在进程还活着的时候就开始上传。</p>
     *
     * <p>用 {@link HistorySyncManager#onBackground()}（capMs=0 立即档）而不是
     * {@link HistorySyncManager#onPlaybackExit()}（60 秒防抖）：后者等轮到的时候进程早死了。</p>
     */
    @Override
    public void onStop() {
        super.onStop();
        // 周期落盘：离开界面就不需要了（onDestroyView 的 removeCallbacksAndMessages 也会兜底）
        if (mHandler != null) {
            mHandler.removeCallbacks(progressTickRun);
        }
        // v4.3 混合版：onPause 已在本机推进历史 HLC（同集播放也有顺序变化）→ 退出前标脏，
        // onBackground 的 0ms 补传即可把这条历史带上；若 onStop 没来得及执行，
        // 下次启动 reconcilePushedHlc 会发现 DB max HLC > pushedHlc 并补标脏。
        if (historyTouchedOnPause) {
            HistorySyncManager.markDirty(com.github.tvbox.osc.sync.SyncScope.HISTORY);
            historyTouchedOnPause = false;
        }
        HistorySyncManager.onBackground();
        LOG.i("echo-lifecycle onStop -> requestBackgroundSync");
        // ★ v99-r18：播放页不可见 ⇒ 撤掉「播放」这个前台来源。
        // 必须在 onBackground() 之后 —— 补传请求要借这一刻的前台状态排上队。
        // 返回首页时 HomeActivity.onResume 已先把「首页可见」置真，合并结果仍是前台；
        // 直接退到桌面则两个来源都为假，正确地落入后台。
        SyncScheduler.setPlaying(false);
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        // ★ 防抖：隐藏后极短时间内又显示（系统覆盖层闪现 / 遥控器抖动），
        // 不视为一次「暂停→恢复」，避免画面瞬停瞬播。
        long now = System.currentTimeMillis();
        boolean tooFast = now - lastHiddenChangeMs < HIDDEN_CHANGE_DEBOUNCE_MS;
        lastHiddenChangeMs = now;
        if (hidden) {
            // ★ 隐藏侧改为与 onPause 同一套「延迟确认」，不再隐藏即暂停。
            //
            //   原实现两侧不对称：隐藏侧无条件立即暂停，恢复侧却带 tooFast 防抖。
            //   一旦「隐藏 → 显示」的间隔小于防抖窗口，就会出现
            //   **暂停了但恢复被跳过**，画面永久卡住（只能手动按播放）。
            //   改成延迟确认后：短于窗口的隐藏根本不暂停，显示时自然无需恢复；
            //   超过窗口则延迟到期照常暂停，显示时由下面的 resume() 播回来。
            //
            //   注：当前全仓没有对 PlayFragment 做过 FragmentTransaction 的
            //   show()/hide()（只有 add/remove），本方法实际不会触发；
            //   此处修的是对称性隐患，避免将来一旦启用就直接踩坑。
            if (mHandler != null) {
                mHandler.removeCallbacks(deferredPauseRun);
                mHandler.postDelayed(deferredPauseRun, HIDDEN_CHANGE_DEBOUNCE_MS);
            }
        } else {
            if (mHandler != null) {
                mHandler.removeCallbacks(deferredPauseRun);
            }
            if (mVideoView != null && !userPaused && !tooFast) {
                mVideoView.resume();
            }
        }
        super.onHiddenChanged(hidden);
    }

    @Override
    public void onDestroyView() {
        cancelDeferredPause();
        audioPlayback = false;
        switchingPlayback = false;
        stallSwitchAllowed = false;
        stallHistories.clear();
        recentlyStallSwitchedFlags.clear();
        MusicPlaybackService.stop(getContext(), this);
        if (sourceViewModel != null && playResultObserver != null) {
            sourceViewModel.playResult.removeObserver(playResultObserver);
            playResultObserver = null;
        }
        lastResolvedProgressKey = null;
        super.onDestroyView();
        ApiConfig.get().setCurrentPlaySourceKey("");
        cancelPlayTimeout();
        EventBus.getDefault().unregister(this);
        if (danmuLoadController != null) {
            danmuLoadController.destroy();
            danmuLoadController = null;
        }
        if (mVideoView != null) {
            // 最后一道：release() 内部的 saveProgress() 用的是 VideoView 缓存的
            // mCurrentPosition（只在 getCurrentPosition() 被调用时更新），
            // 这里先按真实位置落一次盘，再释放。
            saveCurrentProgressNow();
            // v4.2：另一台设备可能在本次播放期间删除了这条历史；本机仍在本片播放页
            // 说明用户还在使用它，退出时若历史已不存在则按当前 VodInfo 重建一条，
            // 以“后播放者为准”覆盖墓碑（HLC 由 RoomDataManger 内部生成）。
            //
            // ★ v4.2.8：必须限定在「本次真的出过首帧」。否则「详情页点了播放、
            //   片源没起来就直接退出」也会在这里重建一条历史 —— 用户看到的就是
            //   「没起播的片子进了历史记录」，而且因为拿了新 HLC 还会被传到云端
            //   （真机日志 2026-11-07 20:33:44.595 `history revive ... vodId=13073`，
            //   紧跟着 20:34:14 就 `uploaded scope=HISTORY bytes=8437`）。
            //   deferInsertVod 只管住 insertVod 那条路，revive 是第二个写入口。
            if (mVodInfo != null && !TextUtils.isEmpty(pkSourceKey) && everPlayedThisCycle) {
                try {
                    RoomDataManger.reviveVodRecordIfMissing(pkSourceKey, mVodInfo);
                } catch (Throwable th) {
                    th.printStackTrace();
                }
            }
            // v73：退出播放页时进度刚落盘，立即补一次同步（60 秒门槛内部判断），
            // 避免「看完就退出 App」时只能等下次启动补传。
            HistorySyncManager.onPlaybackExit();
            mVideoView.release();
            mVideoView = null;
        }
        stopLoadWebView(true);
        stopParse();
        mController.stopOther();
        // ★ 兜底：视图销毁后，任何仍排队的延迟消息（解析超时 / 停滞检查 / 换线超时）
        //   一律作废。它们的 Runnable 经匿名 Callback 持有本 Fragment，
        //   即使 Fragment 已 remove 也会照常投递，只能在已置空的 mVideoView
        //   与已 detach 的 UI 上乱碰 —— 「一退页面就闪退」的根源。
        //   放在最后：前面的 cancelPlayTimeout() / stopParse() 还要用 mHandler。
        if (mHandler != null) mHandler.removeCallbacksAndMessages(null);
    }

    private VodInfo mVodInfo;
    /** v4.3 混合版：本次 onPause 是否已在本机推进历史 HLC；onStop 据此决定是否标脏 HISTORY。 */
    private boolean historyTouchedOnPause;
    /** ★ r144：日期表缓存守卫——同一部剧/同一套线路只建一次。 */
    private VodInfo dateTableBuiltVod;
    private String dateTableBuiltShow = "";
    private int dateTableBuiltSignature = 0;
    private JSONObject mVodPlayerCfg;
    private String sourceKey;
    private SourceBean sourceBean;

    public void playNext(boolean isProgress) {
        triedLineFlags.clear();
        List<VodInfo.VodSeries> list = getPlayingSeriesList();
        boolean hasNext = mVodInfo != null && mVodInfo.playIndex + 1 < list.size();
        if (!hasNext) {
            Toast.makeText(requireContext(), "已经是最后一集了!", Toast.LENGTH_SHORT).show();
            return;
        }else {
            mVodInfo.playIndex++;
        }
        reusePlayerOnSwitch = true;
        play(false);
    }

    public void playPrevious() {
        triedLineFlags.clear();
        List<VodInfo.VodSeries> list = getPlayingSeriesList();
        boolean hasPre = mVodInfo != null && !list.isEmpty() && mVodInfo.playIndex - 1 >= 0;
        if (!hasPre) {
            Toast.makeText(requireContext(), "已经是第一集了!", Toast.LENGTH_SHORT).show();
            return;
        }
        mVodInfo.playIndex--;
        reusePlayerOnSwitch = true;
        play(false);
    }

    private void showEpisodeDialog() {
        if (!isAdded() || mVodInfo == null || mVodInfo.seriesMap == null || TextUtils.isEmpty(mVodInfo.playFlag)) return;
        List<VodInfo.VodSeries> episodes = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        if (episodes == null || episodes.isEmpty()) return;
        final int episodeCount = episodes.size();
        final int currentPosition = Math.max(0, Math.min(mVodInfo.playIndex, episodeCount - 1));
        final int groupStart;
        final List<VodInfo.VodSeries> dialogEpisodes;
        final int selectedPosition;
        if (episodeCount > 200) {
            int groupCount = episodeCount <= 400 ? 60 : 120;
            groupStart = (currentPosition / groupCount) * groupCount;
            int groupEnd = Math.min(groupStart + groupCount, episodeCount);
            dialogEpisodes = new ArrayList<>(episodes.subList(groupStart, groupEnd));
            selectedPosition = currentPosition - groupStart;
        } else {
            groupStart = 0;
            dialogEpisodes = episodes;
            selectedPosition = currentPosition;
        }
        String title = TextUtils.isEmpty(mVodInfo.name) ? "选集" : mVodInfo.name + " 选集";
        EpisodeDialog dialog = new EpisodeDialog(requireContext(), title, dialogEpisodes, selectedPosition, new EpisodeDialog.EpisodeSelectListener() {
            @Override
            public void selectEpisode(int position) {
                int actualPosition = groupStart + position;
                if (position < 0 || position >= dialogEpisodes.size()
                        || actualPosition >= episodes.size() || actualPosition == mVodInfo.playIndex) return;
                triedLineFlags.clear();
                mVodInfo.playIndex = actualPosition;
                reusePlayerOnSwitch = true;
                play(false);
            }
        });
        dialog.show();
    }

    private int autoRetryCount = 0;
    private long lastRetryTime = 0;  // 记录上次调用时间（毫秒）
    /** ★ r238：瞬时网络错误的宽限重试记录（同一 URL 20s 内只宽限一次）。 */
    private String lastTransientGraceUrl = "";
    private long lastTransientGraceAt = 0;

    private boolean allowSwitchPlayer = true;
    private boolean hasAutoSwitchedPlayer = false;
    private int autoSwitchedPlayerType = -1;
    /** r226-P3：上一次起播的「源|线路」身份；用于在换线路/换源时把引擎重置为源默认。 */
    private String lastEngineKey;
    private boolean allowAutoSwitchLine = true;
    private boolean playbackStarted = false;
    /**
     * ★ r215：本轮起播已经用掉几次「已建连但没出画面」的容忍（上限 {@link #MAX_BUFFERING_GRACE}）。
     *
     * <p>每次 {@link #play(boolean)} 开新一轮、以及首帧真正到达时清零 ——
     * 否则切到新源后会继承上一个源用掉的额度，等于永久少一次兜底。</p>
     */
    private int bufferingGraceCount;
    /** ★ r225-C1：本轮起播已用掉的「进度感知宽限」次数（上限 {@link #MAX_PROGRESS_GRACE}）。 */
    private int progressGraceCount;
    /** ★ r225-C1：本轮看门狗武装时的累计字节快照，用于判断这段时间是否真有字节进入。 */
    private long progressGraceBaseBytes;
    /**
     * ★ r218：本轮是否已经把播放地址交给播放器（即打过 {@code [vod] start}）。
     * 仅用于日志排查（{@code switchTimeout} 那行标出本轮走到过哪一步）；
     * 判死逻辑本身已不再依赖它（r218b 撤掉了 dither 复查）。
     */
    private boolean roundUrlDelivered;
    /** ★ r218b：本轮首次探到播放地址的时刻（{@code elapsedRealtime}）；0 = 还没探到。 */
    private long urlFoundAtMs;
    /**
     * ★ r218b/r218c：失败去重窗口的键（{@code 源key|片id}），null = 窗口未打开。
     *
     * <p>只由两件事改变：① 结算成功 ⇒ 清空（{@link #recordPlaybackReady}）；
     * ② 换到别的源或别的片 ⇒ 键自然变化（见 {@link #lastFailedWindowKey()}）。</p>
     *
     * <p><b>不由 {@code play()} 重置</b>：同源换线也会走 {@code play()}，那样会让去重完全失效
     * —— r218b 的实测教训，见 {@link #recordPlaybackFailureOnce(String)}。</p>
     */
    private String lastFailedSourceKey;
    /** ★ r218e：上次记失败的时刻（{@code elapsedRealtime}），配合 {@link #FAIL_DEDUPE_WINDOW_MS}。 */
    private long lastFailedAtMs;
    /**
     * ★ r218e：同源同片同集「失败去重」的时间窗。
     *
     * <p><b>为什么必须加</b>：r218c 的窗口只在<b>成功</b>时关闭，没有时间上限。真机 1608 日志
     * 的提示语暴露了这一点——「该源该片该集<b>自上次成功以来</b>已记过一次失败」。
     * 若用户 20 分钟后切回同一个源、仍然是同一集、仍然从头到尾播不成，
     * 那么第二次、第三次尝试都会被吞掉，{@code SourceQualityStore} 对该源只留 1 笔失败，
     * 成功率被系统性<b>高估</b>（慢源反而更容易被优先选中）。</p>
     *
     * <p><b>取值 60s</b>：一次切源里「换线 → 再失败」的实测间隔是 10 秒量级
     * （1608：16:09:27.930 → 16:09:38.114，10.2s；1442：21.4s），60s 足够覆盖
     * 同一次尝试内的全部连续失败，又不会把「二十多分钟后重新点开」的独立失败误吞。</p>
     */
    private static final long FAIL_DEDUPE_WINDOW_MS = 60 * 1000L;
    /**
     * ★ v4.2.8：本轮播放是否<b>真的出过首帧</b>（只增不减，{@link #pauseForHidden()} 不清）。
     *
     * <p>与 {@link #playbackStarted} 的区别：后者会被 {@code pauseForHidden()} / 换源重置清零，
     * 到 {@code onDestroyView()} 时往往已经是 false；而历史复活只看「这次进来到底有没有播出画面」。
     * 用它挡住「详情页点了播放、首帧没出就退出」被 {@code reviveVodRecordIfMissing} 补出一条假历史。</p>
     */
    private boolean everPlayedThisCycle = false;

    /**
     * ★ v64：卡顿统计闸门 —— 只有<b>真正出过画面</b>（{@code STATE_PLAYING}，
     * 由 "渲染开始" 触发）之后才统计播放中卡顿。
     *
     * <p>不能直接用 {@link #playbackStarted}：后者由 {@link #isStartedPlayState}
     * 触发，而它把 {@code STATE_PREPARED / STATE_BUFFERED} 也算进去
     * —— 那时画面还没出来，这段等待已经计入 {@code firstFrameMs} 了，
     * 再记一次卡顿就是<b>重复扣分</b>。</p>
     */
    private boolean stallGateOpen = false;

    /**
     * ★ v64：本次卡顿的开始时刻（elapsedRealtime）；&lt;0 表示当前没在卡顿。
     *
     * <p>哨兵取 -1 而不是 0：{@code SystemClock.elapsedRealtime()} 在设备刚启动时
     * 就是 0，若用 0 当哨兵，「卡顿恰好从 0 时刻开始」会被误判成「没在卡顿」
     * —— 重复 BUFFERING 会重置计时、结算入口会把它当空直接跳过（丢样本）。</p>
     */
    private long stallStartAtMs = -1L;

    /** ★ v64：卡顿开始那一刻的源 key —— 卡顿期间可能已经切源，结账要对真实源头记账。 */
    private String stallSourceKey = null;
    /** P2（r153）：卡顿开始那一刻的「站点|线路」账 key（与 stallSourceKey 不同，后者只给质量分用）。 */
    private String stallAccountKey = null;

    // ═══════════════════════════════════════════════════════════════════════
    // P2（r153）：慢源自动切源
    //
    // 触发口径（用户拍板）：
    //   · 10 分钟滚动窗口内 ≥3 次卡顿（每次 ≥1s），或累计 ≥15s；
    //   · 单次 ≥15s 直接切（不等它恢复，走 MSG_STALL_SWITCH_CHECK）；
    //   · 首播 5s 内就卡 → 该源明显不行，累计 2 次即切。
    //
    // 保护口径（用户明确否决了「每切后 3 分钟冷却 / 每集最多 3 次」）：
    //   · 不设全局冷却、不设每集次数上限；
    //   · 每个新源独立窗口（切过去后重新累计，不继承上一个源）；
    //   · 60s 内不切回「刚因卡顿离开」的线路（防乒乓），但允许连续切到其他线路；
    //   · 线路轮完 → 走既有站点兜底换源；全轮完仍卡 → 停并提示；
    //   · seek 后 2s 内的 buffering 不计（见 STALL_SEEK_GRACE_MS），不做改动。
    // ═══════════════════════════════════════════════════════════════════════
    private static final long STALL_WINDOW_MS = 10 * 60 * 1000L;
    private static final long STALL_COUNT_MIN_MS = 1000L;
    private static final int STALL_COUNT_THRESHOLD = 3;
    private static final long STALL_TOTAL_MS_THRESHOLD = 15_000L;
    private static final long STALL_SINGLE_SWITCH_MS = 15_000L;
    private static final long STALL_QUICK_FAIL_WINDOW_MS = 5_000L;
    private static final int STALL_QUICK_FAIL_COUNT = 2;
    private static final long STALL_SWITCH_BACK_BLOCK_MS = 60_000L;

    /** 每个「站点|线路」的卡顿账（滚动窗口内 count / 累计时长 / 首播快卡次数）。 */
    private static final class StallHistory {
        long windowStartMs;
        int count;
        long totalMs;
        int quickCount;
    }

    private final java.util.Map<String, StallHistory> stallHistories = new java.util.HashMap<>();
    /** 线路 flag → 上次因卡顿切走的 elapsedRealtime（60s 内不切回）。 */
    private final java.util.Map<String, Long> recentlyStallSwitchedFlags = new java.util.HashMap<>();
    /** 卡顿触发的切源是否正在执行（防重入）。 */
    private boolean stallSwitchInFlight = false;
    /** 页面在前台且允许因卡顿自动切源。 */
    private boolean stallSwitchAllowed = true;
    /** 本次起播的首帧时刻（elapsedRealtime），0=尚未出首帧。 */
    private long firstFrameAtMs = 0L;

    private long playTimeoutBasePosition = 0;
    private java.util.Set<String> triedLineFlags = new java.util.HashSet<>();  // 记录已尝试过的线路

    private void restoreAutoSwitchedPlayer() {
        if (autoSwitchedPlayerType < 0) return;
        releasePlayerOnSwitch = true;
        try {
            LOG.i("echo-autoRetry restore player: " + mVodPlayerCfg.optInt("pl", -1) + " -> " + autoSwitchedPlayerType);
            mVodPlayerCfg.put("pl", autoSwitchedPlayerType);
            mVodInfo.playerCfg = mVodPlayerCfg.toString();
            mController.setPlayerConfig(mVodPlayerCfg);
            EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH, mVodPlayerCfg));
        } catch (Throwable th) {
            th.printStackTrace();
        } finally {
            autoSwitchedPlayerType = -1;
        }
    }

    /**
     * r226：换线/换源后把播放器引擎重置为「该源的默认」。
     *
     * <p>默认 = {@code sourceBean.getPlayerType()}（源声明）&gt; {@code HawkConfig.PLAY_TYPE}（全局，默认 2=EXO）。
     * 目的：不让上一条线路/上一部片残留的引擎（含自动降级、甚至手动选择）带到新线路。</p>
     *
     * <p>切站（新 VodInfo → 新 PlayFragment）本来就会重建配置，无需本方法；本方法只补「同一 VodInfo 换线」这个缺口。
     * 重置后 {@code hasAutoSwitchedPlayer=false}，新线路若仍失败，自动降级照常可用。</p>
     */
    private void resetPlayerEngineForNewSource() {
        try {
            if (mVodPlayerCfg == null) return;
            int def = -1;
            try {
                def = sourceBean == null ? -1 : sourceBean.getPlayerType();
            } catch (Throwable ignored) {
            }
            if (def <= 0) def = Hawk.get(HawkConfig.PLAY_TYPE, 2);
            if (def == 0) def = 2;
            mVodPlayerCfg.put("pl", def);
            if (mVodInfo != null) {
                mVodInfo.playerCfg = mVodPlayerCfg.toString();
            }
            autoSwitchedPlayerType = -1;
            hasAutoSwitchedPlayer = false;
            LOG.i("echo-reset player engine on line switch -> pl=" + def
                    + " src=" + (sourceKey == null ? "" : sourceKey));
        } catch (Throwable ignored) {
        }
    }

    boolean autoRetry() {
        long currentTime = System.currentTimeMillis();
        if (currentTime - lastRetryTime > 60_000){
            LOG.i("echo-reset-autoRetryCount");
            autoRetryCount = 0;
            allowSwitchPlayer = true;
            hasAutoSwitchedPlayer = false;
            triedLineFlags.clear();
        }

        lastRetryTime = currentTime;  // 更新上次调用时间
        if (loadFoundVideoUrls != null && loadFoundVideoUrls.size() > 0) {
            autoRetryFromLoadFoundVideoUrls();
            return true;
        }
        if (webPlayUrl != null) {
            if (allowSwitchPlayer && !hasAutoSwitchedPlayer) {
                LOG.i("echo-autoRetry switch player and replay current url");
                int playerType = mVodPlayerCfg.optInt("pl", -1);
                boolean switchSkipped = mController.switchPlayer();
                hasAutoSwitchedPlayer = true;
                allowSwitchPlayer = false;
                if (!switchSkipped) {
                    autoSwitchedPlayerType = playerType;
                    stopParse();
                    initParseLoadFound();
                    if(mVideoView!=null) mVideoView.release();
                    playUrl(webPlayUrl, webHeaderMap);
                    return true;
                }
            }
            LOG.i("echo-autoRetry current url failed after player switch, try next line");
            return tryNextLineIfEnabled();
        }
        return tryNextLineIfEnabled();
    }

    /**
     * ★ r204 方案 A：只换线路/换源，绝不切换播放器。
     *
     * <p>与 {@link #autoRetry()} 共用 60s 重试预算重置与 loadFoundVideoUrls 续播逻辑，
     * 但跳过“switchPlayer + 重播同一 URL”那一步。适用于：起播超时、嗅探失败、
     * 解析错误——这些都属于“这个站/这条线路这次没播成”，换播放器解决不了，
     * 只会白等一轮（日志 924 实测 Exo→IJK 重播 12 秒后仍失败）。
     */
    boolean autoRetryLineOnly() {
        long currentTime = System.currentTimeMillis();
        // ★ r238：瞬时网络/DNS 错误（UnknownHostException / SSL handshake timed out / reset by peer）
        //   不再立刻判「线路耗尽」换站 —— 先对同一 URL 宽限重试一次（1.5s 后），
        //   同一 URL 20s 内只宽限一次，避免死循环。
        //   真机证据：2315 23:19:01、032 00:33:48 切源后 1.0–1.2s 内 manifest UnknownHost 即被判死。
        try {
            boolean transientNet = webPlayUrl != null && !webPlayUrl.isEmpty()
                    && xyz.doikki.videoplayer.exo.ExoMediaPlayer.lastErrorWasTransientNet(5000L);
            boolean graceOnceForUrl = !webPlayUrl.equals(lastTransientGraceUrl)
                    || currentTime - lastTransientGraceAt > 20000;
            if (transientNet && graceOnceForUrl) {
                lastTransientGraceUrl = webPlayUrl;
                lastTransientGraceAt = currentTime;
                LOG.sw("[FB] autoRetry transientNet grace retry in 1500ms url=" + webPlayUrl);
                final String u = webPlayUrl;
                final HashMap<String, String> h = webHeaderMap;
                if (mHandler != null) {
                    mHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (mVideoView != null && u != null && u.equals(webPlayUrl)) {
                                playUrl(u, h);
                            }
                        }
                    }, 1500);
                }
                return true;
            }
        } catch (Throwable ignored) {
        }
        if (currentTime - lastRetryTime > 60_000) {
            LOG.i("echo-reset-autoRetryCount");
            autoRetryCount = 0;
            allowSwitchPlayer = true;
            hasAutoSwitchedPlayer = false;
            triedLineFlags.clear();
        }
        lastRetryTime = currentTime;
        if (loadFoundVideoUrls != null && loadFoundVideoUrls.size() > 0) {
            autoRetryFromLoadFoundVideoUrls();
            return true;
        }
        LOG.i("echo-autoRetry line-only (policy A: no player switch)");
        return tryNextLineIfEnabled();
    }

    boolean tryNextLineIfEnabled() {
        // 本处曾有一段「打印调用栈区分换源入口」的诊断代码。
        // Thread.getStackTrace() 开销可观，而它挂在换线路/换源这条路径上，
        // 播放失败自动重试时会被反复触发；排查已结束，整体移除。
        // 需要再次定位入口时，用 TAG「TVBox-switch」的切源日志即可（不受 release 门控）。
        LOG.sw("[FB] tryNextLineIfEnabled retry=" + autoRetryCount
                + " allowLine=" + allowAutoSwitchLine + " triedLines=" + triedLineFlags.size());
        // ★ 视图已销毁 → 一律不做换线路/换源。
        //   换线路的终点是 play()，而 play() 要操作 mVideoView（已置空）；
        //   这里统一收口，任何调用方（超时/停滞/失败/自动重试）都拦得住。
        if (mVideoView == null) {
            autoRetryCount = 0;
            allowSwitchPlayer = true;
            hasAutoSwitchedPlayer = false;
            triedLineFlags.clear();
            return false;
        }
        restoreAutoSwitchedPlayer();
        if (allowAutoSwitchLine && Hawk.get(HawkConfig.AUTO_SWITCH_LINE, true)) return tryNextLine();
        LOG.i("echo-autoRetry line switching disabled");
        autoRetryCount = 0;
        allowSwitchPlayer = true;
        hasAutoSwitchedPlayer = false;
        triedLineFlags.clear();
        return false;
    }

    boolean tryNextLine() {
        if (mVodInfo == null || mVodInfo.seriesMap == null || mVodInfo.seriesMap.isEmpty()) {
            autoRetryCount = 0;
            triedLineFlags.clear();
            return false;
        }
        // r226：换线/换源后把引擎重置为该源默认（上一层已 restore 自动切换，这里以"源默认"为最终值）
        resetPlayerEngineForNewSource();
        // 将当前线路标记为已尝试
        String currentFlag = mVodInfo.playFlag;
        int currentIndex = Math.max(mVodInfo.playIndex, 0);
        VodInfo.VodSeries currentSeries = getCurrentSeries(currentFlag, currentIndex);
        if (!TextUtils.isEmpty(currentFlag)) {
            triedLineFlags.add(currentFlag);
        }
        List<String> lineFlags = getLineFlagsInDisplayOrder();
        int currentLineIndex = findLineFlagIndex(lineFlags, currentFlag);
        int startLineIndex = currentLineIndex >= 0 ? currentLineIndex + 1 : 0;
        // r156：按播放 URL 去重 —— 有些线路（如 hnyun / hnm3u8）会解析到同一个地址，
        // 换过去等于没换。这里把「当前集 URL」和「已解析出的当前播放 URL」都收集起来，
        // 候选线路若指向同一 URL 直接跳过，避免白切一次。
        java.util.Set<String> triedUrls = new java.util.HashSet<>();
        if (currentSeries != null && !TextUtils.isEmpty(currentSeries.url)) {
            triedUrls.add(currentSeries.url.trim());
        }
        if (!TextUtils.isEmpty(webPlayUrl)) {
            triedUrls.add(webPlayUrl.trim());
        }
        // 查找下一条未尝试过、且**确实含有当前集**的线路。
        // 关键：匹配不上（返回 -1）时跳过该线路，继续往后找，
        // 绝不退回 findSameEpisodeIndex 的"按下标兜底"——那会静默切到不相干的集。
        String nextFlag = null;
        int nextIndex = 0;
        // P2：第一遍跳过「60s 内刚因卡顿离开」的线路（防乒乓）；若那样会导致无路可走，
        // 第二遍忽略这个屏蔽再找 —— 保证不会因为屏蔽而提前走向站点兜底。
        for (int pass = 0; pass < 2 && nextFlag == null; pass++) {
            boolean ignoreStallBlock = (pass == 1);
            for (int i = startLineIndex; i < lineFlags.size(); i++) {
                String flag = lineFlags.get(i);
                List<VodInfo.VodSeries> seriesList = mVodInfo.seriesMap.get(flag);
                if (triedLineFlags.contains(flag) || seriesList == null || seriesList.isEmpty()) {
                    continue;
                }
                if (!ignoreStallBlock && isRecentlyStallSwitched(flag)) {
                    LOG.i("echo-autoRetry skip recently-stall line: " + flag);
                    continue;
                }
                int located = locateEpisodeOnFlag(currentSeries, seriesList);
                if (located < 0) {
                    // 该线路没有这一集：标记为已尝试并跳过
                    triedLineFlags.add(flag);
                    LOG.i("echo-autoRetry skip line(no such episode): " + flag);
                    continue;
                }
                // r156：候选线路解析到的集 URL 与当前相同 → 换过去也是同一地址，跳过
                VodInfo.VodSeries candSeries = seriesList.get(located);
                String candUrl = candSeries == null ? null : candSeries.url;
                if (!TextUtils.isEmpty(candUrl) && triedUrls.contains(candUrl.trim())) {
                    triedLineFlags.add(flag);
                    LOG.i("echo-autoRetry skip line(same url): " + flag);
                    continue;
                }
                nextFlag = flag;
                nextIndex = located;
                break;
            }
        }
        if (nextFlag == null) {
            // 所有线路都已尝试过
            LOG.i("echo-autoRetry all lines exhausted");
            triedLineFlags.clear();
            autoRetryCount = 0;
            return requestDetailFallbackAfterLinesExhausted();
        }
        final String flagToSwitch = nextFlag;
        final String preProgressKey = progressKey;
        final long savedProgress = TextUtils.isEmpty(preProgressKey) ? 0 : getSavedProgress(preProgressKey);
        final long preProgress = Math.max(savedProgress, mVideoView == null ? 0 : mVideoView.getCurrentPosition());
        LOG.i("echo-autoRetry switch line: " + mVodInfo.playFlag + " -> " + flagToSwitch);
        // 显示切换线路提示
        if (isAdded()) {
            requireActivity().runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(mContext, "线路切换至" + flagToSwitch, Toast.LENGTH_SHORT).show();
                }
            });
        }
        // 切换到新线路
        mVodInfo.playFlag = flagToSwitch;
        // 保守落地：nextIndex 来自 locateEpisodeOnFlag，只在命中（>=0）时才会被选中，
        // 这里仍走统一入口，语义与"匹配失败不落地"保持一致。
        if (!safeLandPlayIndex(nextIndex, mVodInfo.seriesMap.get(flagToSwitch))) {
            // 理论上不可达：命中的线路必然带合法下标。真发生则放弃本次切换。
            triedLineFlags.add(flagToSwitch);
            autoRetryCount = 0;
            return false;
        }
        // 第3层：跨域（日期↔期数）且本地未命中时，异步联网精确重定位（成功后自动重播正确集）
        tryOnlineCrossDomainResolve(currentSeries == null ? "" : currentSeries.name, flagToSwitch,
                mVodInfo.seriesMap.get(flagToSwitch), nextIndex);
        autoRetryCount = 0;
        allowSwitchPlayer = true;
        hasAutoSwitchedPlayer = false;
        inheritProgressKey = preProgressKey;
        inheritProgress = preProgress;
        reusePlayerOnSwitch = true;
        play(false);
        return true;
    }

    private boolean requestDetailFallbackAfterLinesExhausted() {
        Activity activity = getActivity();
        if (!(activity instanceof DetailActivity)) {
            return false;
        }
        return ((DetailActivity) activity).startDetailFallbackAfterLinesExhausted();
    }

    private List<String> getLineFlagsInDisplayOrder() {
        List<String> lineFlags = new java.util.ArrayList<>();
        if (mVodInfo == null || mVodInfo.seriesMap == null) {
            return lineFlags;
        }
        if (mVodInfo.seriesFlags != null) {
            for (VodInfo.VodSeriesFlag flag : mVodInfo.seriesFlags) {
                if (flag != null && !TextUtils.isEmpty(flag.name) && mVodInfo.seriesMap.containsKey(flag.name) && !lineFlags.contains(flag.name)) {
                    lineFlags.add(flag.name);
                }
            }
        }
        for (String flag : mVodInfo.seriesMap.keySet()) {
            if (!TextUtils.isEmpty(flag) && !lineFlags.contains(flag)) {
                lineFlags.add(flag);
            }
        }
        return lineFlags;
    }

    private int findLineFlagIndex(List<String> lineFlags, String currentFlag) {
        if (lineFlags == null || TextUtils.isEmpty(currentFlag)) {
            return -1;
        }
        for (int i = 0; i < lineFlags.size(); i++) {
            if (currentFlag.equals(lineFlags.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private VodInfo.VodSeries getCurrentSeries(String flag, int index) {
        if (flag == null || mVodInfo == null || mVodInfo.seriesMap == null) {
            return null;
        }
        List<VodInfo.VodSeries> currentList = mVodInfo.seriesMap.get(flag);
        if (currentList == null || currentList.isEmpty()) {
            return null;
        }
        int safeIndex = Math.max(0, Math.min(index, currentList.size() - 1));
        return currentList.get(safeIndex);
    }

    private List<VodInfo.VodSeries> getPlayingSeriesList() {
        if (mVodInfo == null || mVodInfo.seriesMap == null || TextUtils.isEmpty(mVodInfo.playFlag)) {
            return Collections.emptyList();
        }
        List<VodInfo.VodSeries> list = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        return list == null ? Collections.emptyList() : list;
    }

    /**
     * 把索引钳位到列表合法范围内，越界返回 0。
     *
     * <p><b>本方法只做范围收敛，不做语义转换</b>：传入 -1 会返回 0。
     * 因此<b>绝不能用它来消化"匹配失败"</b>——那会把 -1 静默变成第 0 集。
     * 匹配失败请用 {@link #safeLandPlayIndex}。</p>
     */
    private int clampIndex(int index, List<?> list) {
        if (list == null || list.isEmpty()) return 0;
        return Math.max(0, Math.min(index, list.size() - 1));
    }

    /**
     * <b>保守落地</b>（播放页版）：切线路时把"内容匹配得到的新下标"安全地写回 {@code playIndex}。
     *
     * <p>语义与 {@code DetailActivity#safeLandPlayIndex} 完全一致：
     * {@code newIndex >= 0} 正常写入；{@code newIndex < 0} 时<b>保持原下标不动</b>，
     * 绝不交给 {@link #clampIndex} 把 -1 伪造成第 0 集。</p>
     *
     * @param newIndex 内容匹配得到的下标，-1 表示匹配失败
     * @param list     目标列表（用于边界校验）
     * @return true 表示已写入合法下标；false 表示匹配失败、未做任何改动
     */
    private boolean safeLandPlayIndex(int newIndex, List<?> list) {
        if (mVodInfo == null) return false;
        if (newIndex >= 0 && list != null && !list.isEmpty() && newIndex < list.size()) {
            mVodInfo.playIndex = newIndex;
            return true;
        }
        return false;
    }

    private int findSameEpisodeIndex(VodInfo.VodSeries currentSeries, List<VodInfo.VodSeries> targetList, int fallbackIndex) {
        if (targetList == null || targetList.isEmpty()) {
            return 0;
        }
        if (targetList.size() == 1) {
            return 0;
        }
        if (currentSeries == null || TextUtils.isEmpty(currentSeries.name)) {
            return Math.max(0, Math.min(fallbackIndex, targetList.size() - 1));
        }
        int matchedIndex = findMatchingEpisodeIndex(currentSeries, targetList);
        if (matchedIndex >= 0) {
            return matchedIndex;
        }
        // 裸下标兜底前做正片保护：当前集是正片时，绝不落在特辑/花絮等非正片条目上
        // （实测曾把「第5期上」兜底到下标恰为「20260508泳池特辑」的位置）
        return EpisodeNameMatcher.sanitizeMainFeatureFallback(
                currentSeries.name, fallbackIndex, seriesNames(targetList));
    }

    /**
     * 在指定线路的列表里定位与 {@code currentSeries} 对应的集。
     *
     * <p>与 {@link #findSameEpisodeIndex} 的关键区别：<b>匹配不上时返回 -1，不按下标兜底</b>。
     * 用于"跳过没有这一集的线路"——回到错误的集上比不切线路糟糕得多。</p>
     *
     * @return 命中索引；该线路确实没有这一集时返回 -1
     */
    private int locateEpisodeOnFlag(VodInfo.VodSeries currentSeries, List<VodInfo.VodSeries> list) {
        if (list == null || list.isEmpty()) {
            return -1;
        }
        if (list.size() == 1) {
            return 0;
        }
        if (currentSeries == null || TextUtils.isEmpty(currentSeries.name)) {
            return -1;
        }
        return findMatchingEpisodeIndex(currentSeries, list);
    }

    /**
     * 播放页跨源定位"同一集"的索引。
     *
     * <p><b>分层策略（有网优先）</b>：
     * <ol>
     *   <li><b>第1层 本地同域匹配</b>：两侧命名方式相同（都是日期或都是"第N期"）时毫秒级命中，
     *       含前导零（第8集 ↔ 第08集、001集）与多字少字容错；</li>
     *   <li><b>第2层 跨域直连</b>：一侧日期、一侧期数时本地无法换算，交给
     *       {@link EpisodeOnlineResolver} 用站点权威数据回答（缓存命中 0ms，未命中约 800ms，
     *       超预算立即放弃）；</li>
     *   <li><b>第3层 本地按序兜底</b>：按旧源下标对齐——该猜测仅在两源列表构成一致时成立，
     *       故仅用于同域，作为最后手段。</li>
     * </ol>
     * 全程失败返回 -1，由调用方兜底，<b>绝不阻塞播放</b>。</p>
     *
     * @return 目标源下标；无法可靠匹配返回 -1
     */
    /** ★ r144：当前剧集所有线路的轻量指纹（线路列表身份 + 条数）。 */
    private int dateTableSignature() {
        if (mVodInfo == null || mVodInfo.seriesMap == null) return 0;
        int sig = 17;
        for (java.util.Map.Entry<String, java.util.List<VodInfo.VodSeries>> en : mVodInfo.seriesMap.entrySet()) {
            java.util.List<VodInfo.VodSeries> l = en.getValue();
            sig = sig * 31 + System.identityHashCode(l);
            sig = sig * 31 + (l == null ? 0 : l.size());
        }
        return sig;
    }

    /** ★ r124 建表可靠化：切源前用整部剧所有线路列表建「期号↔日期」表（幂等）。 */
    private void ensureDateTablesBuilt() {
        try {
            if (mVodInfo == null || mVodInfo.seriesMap == null || mVodInfo.seriesMap.size() < 2) return;
            String showKey = mVodInfo.name == null ? "" : mVodInfo.name.trim();
            int sig = dateTableSignature();
            // ★ r144：同一部剧、同一套线路已建过表就直接复用。
            if (mVodInfo == dateTableBuiltVod && sig == dateTableBuiltSignature
                    && TextUtils.equals(showKey, dateTableBuiltShow)) {
                return;
            }
            java.util.List<java.util.List<String>> all = new java.util.ArrayList<>();
            for (java.util.List<VodInfo.VodSeries> l : mVodInfo.seriesMap.values()) {
                if (l == null) continue;
                all.add(seriesNames(l));
            }
            EpisodeNameMatcher.buildDateTableForVod(showKey, all);
            // ★ r239（方案B）：注册本剧每条线路的集名，供「剧内频率」判定
            //   「某个栏目词是否在多个不同编号下反复出现」——反复出现 ⇒ 栏目 ⇒ 衍生；
            //   只出现 1~2 次 ⇒ 内容标题 ⇒ 正片。与 DetailActivity.ensureDateTablesBuilt()
            //   保持同一套接入口径（两入口必须一致，否则播放页内切集的同集确认会漂移）。
            try {
                for (int i = 0; i < all.size(); i++) {
                    java.util.List<String> one = all.get(i);
                    if (one == null || one.isEmpty()) continue;
                    EpisodeNameMatcher.registerShowList(showKey, one);
                }
            } catch (Throwable ignored) {
            }
            dateTableBuiltVod = mVodInfo;
            dateTableBuiltShow = showKey;
            dateTableBuiltSignature = sig;
        } catch (Throwable ignored) {
        }
    }

    private int findMatchingEpisodeIndex(VodInfo.VodSeries currentSeries, List<VodInfo.VodSeries> targetList) {
        // ★ r124：切源前保险——确保「期号↔日期」表已按整部剧所有线路建好（幂等，含历史跳播场景）
        ensureDateTablesBuilt();
        // ---------- 第-1.5层 r131（方案B）：区间合集条目「第1-20集」——只认完全同名 ----------
        // 与 DetailActivity.findMatchingEpisodeIndex 同一套规则，两个入口必须一致：
        //   区间条目（第A-B集）解析不到任何域、会被判成「非正片」从而被 nonMainSafe 恒 -1 拦死，
        //   上层误判成「目标源没有这一集」→ 逐源轮转。这里只做"完全同名"定位，找不到就 -1。
        if (currentSeries != null && targetList != null && !targetList.isEmpty()
                && EpisodeNameMatcher.isEpisodeRangeLabel(currentSeries.name)) {
            int byExact = -1;
            for (int i = 0; i < targetList.size(); i++) {
                VodInfo.VodSeries s = targetList.get(i);
                if (s != null && TextUtils.equals(currentSeries.name, s.name)) {
                    byExact = i;
                    break;
                }
            }
            LOG.sw("[FB] rangeExact ep=" + currentSeries.name
                    + (byExact >= 0 ? " -> idx=" + byExact + " tgt=" + targetList.get(byExact).name
                                    : " miss -> -1 (区间条目无同名，放弃该源)"));
            return byExact;
        }
        // ---------- 第-1层 r117：非正片（衍生集）安全入口（r145 与 DA 对齐）----------
        int totalEp = 0;
        if (mVodInfo != null && mVodInfo.seriesMap != null) {
            for (List<VodInfo.VodSeries> l : mVodInfo.seriesMap.values()) {
                if (l != null && l.size() > totalEp) totalEp = l.size();
            }
        }
        boolean currentIsMovie = EpisodeNameMatcher.isMovieMain(
                currentSeries == null ? null : currentSeries.name, totalEp);
        if (currentSeries != null && !TextUtils.isEmpty(currentSeries.name)
                && targetList != null && targetList.size() > 1
                && EpisodeNameMatcher.isNonMainEntryName(currentSeries.name)
                && !currentIsMovie) {
            String anchorShowName = mVodInfo == null || mVodInfo.name == null ? "" : mVodInfo.name;
            int byNonMain = EpisodeNameMatcher.findIndexForNonMain(
                    currentSeries.name, seriesNames(targetList), anchorShowName);
            LOG.sw("[FB] nonMainSafe ep=" + currentSeries.name + (byNonMain >= 0
                    ? " -> idx=" + byNonMain + " tgt=" + targetList.get(byNonMain).name
                    : " miss -> -1"));
            return byNonMain;
        }
        // ---------- 第0.95层 r115：纯期号正片 → 目标「日期(第N期)」同期正片（r145 与 DA 对齐）----------
        try {
            if (currentSeries != null && !TextUtils.isEmpty(currentSeries.name)
                    && targetList != null && targetList.size() > 1) {
                int curOrdR = EpisodeNameMatcher.extractOrdinal(currentSeries.name);
                if (curOrdR > 0 && EpisodeNameMatcher.dateOf(currentSeries.name) <= 0
                        && !EpisodeNameMatcher.isNonMainEntryName(currentSeries.name)) {
                    int byPeriod = EpisodeNameMatcher.findDatePeriodMain(curOrdR,
                            EpisodeNameMatcher.extractPart(currentSeries.name), seriesNames(targetList));
                    if (byPeriod >= 0 && byPeriod < targetList.size()) {
                        LOG.sw("[FB] datePeriodAnchor ep=" + currentSeries.name + " ord=" + curOrdR
                                + " -> idx=" + byPeriod + " tgt=" + targetList.get(byPeriod).name);
                        return byPeriod;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        int resolved = findMatchingEpisodeIndexRaw(currentSeries, targetList);
        if (currentSeries == null || TextUtils.isEmpty(currentSeries.name)
                || targetList == null || targetList.isEmpty()) {
            return resolved;
        }
        try {
            List<String> srcNames = getPlayingSeriesList() == null
                    ? null : seriesNames(getPlayingSeriesList());
            List<String> tgtNames = seriesNames(targetList);
            // ★ 冷启动探路（与 DetailActivity 同一机制，两个入口必须一致）：
            //   落点"不可信"时先从其它线路把「第N期 = 某日期」建起来，再精确落位。
            //   注意触发条件是「落点不可信」而非「没落上」——冷启动的典型症状是
            //   错切到一个**存在的**条目，必须能识别"落了但不可信"。
            if (!EpisodeNameMatcher.isMatchTrusted(currentSeries.name,
                    resolved >= 0 && resolved < targetList.size()
                            ? targetList.get(resolved).name : null,
                    srcNames, tgtNames)) {
                int retry = probeFromOtherSources(currentSeries, targetList, srcNames);
                if (retry >= 0 && retry < targetList.size()) {
                    resolved = retry;
                }
            }
            // ★ v99-r35：落点落在【衍生条目】上时纠正为正片；纠正不到就不落（-1）。
            //   与 DetailActivity 同一机制，两个入口必须一致。
            //   实测：旧源「20260815第1期上」→「预热直播第1期」（该列表里衍生排在正片之前、
            //   期号同为 1、模糊分相同 ⇒ 取到衍生）。取不到正片就 -1，保持原集不动。
            // ★ v99-r39：当前集【本身也是衍生栏目】时不做纠正（与 DetailActivity 同一机制，
            //   两个入口必须一致）。否则「聚乐部第2期」这类衍生内容会被硬纠正到正片上。
            // ★ v99-r42：落点是「同日期确定性命中」时不做纠正（与 DetailActivity 同一机制，
            //   两个入口必须一致）。"只给日期不写内容"的源（{@code 第20260831期}）落到
            //   写了内容的源（{@code 第20260831期加更版}）时，落点会被判成衍生且找不到
            //   同期号正片 ⇒ 直接 -1，上层退回按原下标就近落地 = 切错集。
            if (resolved >= 0 && resolved < targetList.size()
                    && EpisodeNameMatcher.isNonMainEntryName(targetList.get(resolved).name)
                    && !EpisodeNameMatcher.isNonMainEntryName(currentSeries.name)
                    && !EpisodeNameMatcher.isDateCertainLanding(
                            currentSeries.name, targetList.get(resolved).name, tgtNames)) {
                int mainIdx = EpisodeNameMatcher.findMainCounterpart(currentSeries.name, tgtNames);
                if (mainIdx >= 0 && mainIdx < targetList.size()) {
                    resolved = mainIdx;
                } else {
                    resolved = -1;
                }
            }
            // 跨源事实记忆：本次成功落位即一条"期号↔日期"的双侧强证据。
            if (resolved >= 0 && resolved < targetList.size()) {
                // ★ 传入两侧列表，让事实层做"序关系守卫"（与 DetailActivity 同一机制）
                String learnShow = mVodInfo == null || mVodInfo.name == null ? "" : mVodInfo.name.trim();
                EpisodeNameMatcher.learnCrossDomainFact(learnShow,
                        currentSeries.name, targetList.get(resolved).name,
                        srcNames, tgtNames);
            }
        } catch (Throwable ignored) {
            // 记忆/探路失败绝不影响主流程
        }
        return resolved;
    }

    /**
     * 冷启动探路：把 {@code mVodInfo.seriesMap} 里其它线路的完整集名列表交给匹配器。
     *
     * <p>必须传<b>完整列表</b>：{@code rankConsistent} 依赖列表的正片序列规模做校验，
     * 单元素列表会让它把正确结果也判成不可信。详见
     * {@link EpisodeNameMatcher#probeFactFromOtherSources}。</p>
     */
    private int probeFromOtherSources(VodInfo.VodSeries currentSeries,
                                      List<VodInfo.VodSeries> targetList,
                                      List<String> srcNames) {
        try {
            if (srcNames == null || srcNames.isEmpty() || mVodInfo == null
                    || mVodInfo.seriesMap == null || mVodInfo.seriesMap.isEmpty()) {
                return -1;
            }
            // 只探「期号式 → 日期式」这一方向：源侧不带期号时建不出事实
            if (EpisodeNameMatcher.leadingOrdinalOf(currentSeries.name) <= 0) {
                return -1;
            }
            List<List<String>> others = new ArrayList<>();
            for (Map.Entry<String, List<VodInfo.VodSeries>> e : mVodInfo.seriesMap.entrySet()) {
                if (e.getKey() == null || e.getKey().equals(mVodInfo.playFlag)) {
                    continue;
                }
                List<VodInfo.VodSeries> l = e.getValue();
                if (l == null || l.isEmpty() || l == targetList) {
                    continue;
                }
                others.add(seriesNames(l));
            }
            if (others.isEmpty()) {
                return -1;
            }
            String probeShow = mVodInfo == null || mVodInfo.name == null ? "" : mVodInfo.name.trim();
            return EpisodeNameMatcher.probeFactFromOtherSources(probeShow,
                    currentSeries.name, srcNames, seriesNames(targetList), others);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private int findMatchingEpisodeIndexRaw(VodInfo.VodSeries currentSeries, List<VodInfo.VodSeries> targetList) {
        if (currentSeries == null || TextUtils.isEmpty(currentSeries.name)) {
            return -1;
        }
        final List<String> targetNames = seriesNames(targetList);
        final List<VodInfo.VodSeries> playList = getPlayingSeriesList();
        int playIndex = indexOfSeries(playList, currentSeries);
        if (playIndex < 0 && mVodInfo != null && mVodInfo.playIndex >= 0 && mVodInfo.playIndex < playList.size()) {
            playIndex = mVodInfo.playIndex;
        }
        String showName = mVodInfo == null || mVodInfo.name == null ? "" : mVodInfo.name;
        // ★ r145：与 DetailActivity 共用唯一原始层栈，禁止再在本文件复制匹配规则。
        return EpisodeMatchCore.resolveRaw(
                showName,
                showName,
                currentSeries.name,
                currentSeries.url,
                playIndex,
                seriesNames(playList),
                seriesNames(playList),
                targetNames,
                this::resolveByOfflineDict,
                this::tryResolveCrossDomainNow);
    }

    /**
     * 跨域同步换算：给直连一个有限的等待预算，拿到就用，拿不到立刻放行进兜底。
     * 缓存命中时开销为 0；无网/慢网超时后立即返回 -1。
     *
     * <p><b>两个方向都要处理</b>：</p>
     * <ul>
     *   <li><b>正向</b>（当前名有日期，目标源是期数式）：用日期查期数，再找 {@code 第N期}。</li>
     *   <li><b>反向</b>（当前名是期数式、无日期，目标源是日期式）：用期数查日期，再按日期定位。</li>
     * </ul>
     * <p>早期实现只有正向，反向（{@code 第1期上} → {@code 20260404上}）因取不到日期而
     * 整条链路失效，只能退到"按位置猜"导致错配。</p>
     *
     * @return 目标源下标；未命中/超时返回 -1
     */
    private int tryResolveCrossDomainNow(String currentName, List<String> targetNames) {
        try {
            if (!EpisodeOnlineResolver.OnlineResolveConfig.isEnabled()) return -1;
            String showName = mVodInfo == null || mVodInfo.name == null ? "" : mVodInfo.name.trim();
            if (TextUtils.isEmpty(showName)) return -1;

            long budget = EpisodeResolveInitializer.getCrossDomainTimeoutMs();
            if (budget <= 0) return -1;

            // 正向：当前名含日期 → 查期数
            final String date = EpisodeDict.extractDate(currentName);
            if (!TextUtils.isEmpty(date)) {
                // ① 优先按日期直接落位，覆盖日期式与 第YYYYMMDD期 式
                int byDate = EpisodeNameMatcher.findIndexByDate(date, targetNames, currentName);
                if (byDate >= 0) {
                    return byDate;
                }
                // ② 目标源是"第N期"式：优先用<b>目标源自己的日期锚</b>换算。
                //    站点(zyshow)的"第N期"按自然周编号，与源侧"按播出次数"口径不同，
                //    直接套站点期数会错配（20260411→第2期上）。日期锚不依赖外部口径。
                int byAnchor = EpisodeNameMatcher.findIndexByDateAnchor(date, targetNames, currentName);
                if (byAnchor >= 0) {
                    return byAnchor;
                }
                // ③ 目标源自身无日期可用时，才退回站点期数（尽力而为）
                int episode = EpisodeOnlineResolver.resolveWithin(showName, date, budget);
                if (episode <= 0) return -1;
                int byEpisode = EpisodeNameMatcher.findIndexByEpisode(currentName, episode, targetNames);
                if (byEpisode >= 0) {
                    return byEpisode;
                }
                // ④ 兜底：目标源写「第YYYYMMDD期」时 findIndexByEpisode 会跳过
                return EpisodeNameMatcher.findIndexByDate(date, targetNames, currentName);
            }

            // 反向：当前名是期数式（无日期）→ 查日期
            return resolveBackwardCrossDomain(showName, currentName, targetNames, budget);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /**
     * 反向跨域换算：当前名是<b>期数式</b>（如 {@code 第1期上}，不含日期），
     * 而目标源是<b>日期式</b>（如 {@code 20260404上}）时，
     * 用"期数 → 播出日期"反查，再在目标源里按日期定位。
     *
     * <p>锚点日期取目标列表里第一条可识别日期——它必然属于本季节目，
     * 从它出发前后扫描最容易命中。</p>
     *
     * @return 目标源下标；未命中/超时返回 -1
     */
    private int resolveBackwardCrossDomain(String showName, String currentName,
                                           List<String> targetNames, long budget) {
        if (targetNames == null || targetNames.isEmpty()) return -1;
        // ★ 用 extractOrdinal 而非 parse().domain：「第20260612期」这类"期数里嵌日期"
        //   的写法会被 parse 按「日期优先」判成 DOMAIN_DATE，严格判断会把这整类切源
        //   挡在反向联网之外 —— 而它正是 feifan / 360zy 侧最常见的形态。
        int curOrdinal = EpisodeNameMatcher.extractOrdinal(currentName);
        if (curOrdinal <= 0) return -1;
        if (!EpisodeNameMatcher.isDateDominated(targetNames)) return -1;

        String anchor = EpisodeNameMatcher.firstDate(targetNames);
        if (TextUtils.isEmpty(anchor)) return -1;

        long reverseBudget = Math.max(budget, 1800L);
        // ★ 多日期查询：一个「期」可能跨越两天（上/下分段分两天播，如
        //   第2期上=20260411、第2期下=20260412）。只取单个日期会丢掉分段归属，
        //   于是"第2期上"可能被对到 20260412上。
        java.util.List<String> dates = EpisodeOnlineResolver.resolveDatesWithin(
                showName, curOrdinal, anchor, reverseBudget);
        if (dates != null && !dates.isEmpty()) {
            // 按「日期顺序 + 分集后缀」精确落位（第N期上→第1天、第N期下→第2天…）
            int byDates = EpisodeNameMatcher.findIndexByDates(dates, targetNames, currentName);
            if (byDates >= 0) {
                return byDates;
            }
            for (String d : dates) {
                int byDate = EpisodeNameMatcher.findIndexByDate(d, targetNames, currentName);
                if (byDate >= 0) {
                    return byDate;
                }
            }
            return -1;
        }
        // 兼容回退：多日期查询不可用时，仍走原来的单日期路径
        String date = EpisodeOnlineResolver.resolveDateWithin(
                showName, curOrdinal, anchor, reverseBudget);
        if (TextUtils.isEmpty(date)) return -1;
        // 带入 currentName 保持正片/非正片口径一致（避免正片落到同日的特辑上）
        return EpisodeNameMatcher.findIndexByDate(date, targetNames, currentName);
    }

    /**
     * 离线字典换算（<b>默认不参与链路</b>）：把"当前集的播出日期"换算成"期数"，
     * 再去目标源里找对应的"第N期"。仅跨域（日期→期数）时有意义。
     *
     * <p>默认关闭时恒返回 -1，链路顺序不受影响；如需长期无网部署，
     * 可用 {@link EpisodeResolveInitializer#setOfflineDictEnabled(boolean)} 打开。</p>
     */
    private int resolveByOfflineDict(String currentName, List<String> targetNames) {
        if (!EpisodeResolveInitializer.isOfflineDictEnabled()) return -1;
        if (!EpisodeDict.isReady() || TextUtils.isEmpty(currentName) || targetNames == null) return -1;
        String showName = mVodInfo == null || mVodInfo.name == null ? "" : mVodInfo.name.trim();
        if (TextUtils.isEmpty(showName)) return -1;
        if (!EpisodeNameMatcher.needsCrossDomainResolve(currentName, targetNames)) return -1;
        String date = EpisodeDict.extractDate(currentName);
        if (TextUtils.isEmpty(date)) return -1;
        int episode = EpisodeDict.lookup(showName, date);
        if (episode <= 0) {
            episode = EpisodeDict.lookupBySeriesName(showName, currentName);
        }
        if (episode <= 0) return -1;
        int byEpisode = EpisodeNameMatcher.findIndexByEpisode(currentName, episode, targetNames);
        if (byEpisode >= 0) {
            return byEpisode;
        }
        // 目标源若写「第YYYYMMDD期」，findIndexByEpisode 会跳过（判为日期域）；
        // 这里用当前名自带的日期兜一次，覆盖该写法。
        return EpisodeNameMatcher.findIndexByDate(date, targetNames, currentName);
    }

    /**
     * 跨域直连的<b>异步后置修正</b>入口：同步预算用尽后，仍让正确答案最终生效。
     *
     * <p>先按旧源下标落地播出（保证切源不断流），直连结果回来后回主线程静默改写到正确集。
     * 任何失败静默放弃，不阻塞播放。</p>
     *
     * @param currentName 发起查询时"正在播的那一集"的集名（旧源写法）
     * @param targetFlag  目标线路名
     * @param landedIndex 本次切源后本地匹配落地的下标；用于回调时确认用户未再操作
     */
    /**
     * 最近一次「在线校正」实际改写的落点，格式 {@code playFlag|playIndex}。
     *
     * <p>★ v99-r40：自激循环熔断。与 DetailActivity 侧同源同语义。</p>
     */
    private String lastOnlineAppliedKey = null;

    private void tryOnlineCrossDomainResolve(final String currentName, final String targetFlag,
                                             final List<VodInfo.VodSeries> targetList, final int landedIndex) {
        if (TextUtils.isEmpty(currentName)) return;
        if (targetList == null || targetList.size() < 2) return;
        if (!EpisodeOnlineResolver.OnlineResolveConfig.isEnabled()) return;
        // ★ v99-r40：这个落点已经是在线校正的结果，再查只会得到同一个答案。
        if (lastOnlineAppliedKey != null && lastOnlineAppliedKey.equals(targetFlag + "|" + landedIndex)) {
            return;
        }
        final List<String> targetNames = seriesNames(targetList);
        if (!EpisodeNameMatcher.needsCrossDomainResolve(currentName, targetNames)) return;
        final String showName = mVodInfo == null || mVodInfo.name == null ? "" : mVodInfo.name.trim();
        if (TextUtils.isEmpty(showName)) return;
        final String date = EpisodeDict.extractDate(currentName);
        if (TextUtils.isEmpty(date)) return;
        final long scheduledAtMs = System.currentTimeMillis();
        EpisodeOnlineResolver.resolveAsync(showName, date, parseThreadPool, new EpisodeOnlineResolver.Callback() {
            @Override
            public void onResult(final int episode) {
                if (episode <= 0) return;
                // 先按期数找；找不到再用日期兜（目标源可能是 第YYYYMMDD期 式）
                int idx = EpisodeNameMatcher.findIndexByEpisode(currentName, episode, targetNames);
                if (idx < 0) {
                    idx = EpisodeNameMatcher.findIndexByDate(date, targetNames, currentName);
                }
                if (idx < 0) return;
                applyOnlineResolvedIndex(targetFlag, targetList, landedIndex, idx, scheduledAtMs);
            }
        });
    }

    /**
     * 在线查询命中后回主线程应用。
     *
     * <p>防串台校验：只有仍停留在本次切源落地的位置（线路与下标都未变）时才改写；
     * 用户已手动切线路或选集则丢弃本次结果。</p>
     *
     * <p><b>与 DetailActivity 侧保持同一套语义</b>：结果迟到<b>不丢弃</b>，
     * 只要用户没动过就应用并重播 —— 项目决策是「正确性优先于无感」，
     * 宁可跳一下也要落到正确的集。唯一例外是迟到超过
     * {@link EpisodeOnlineResolver#ASYNC_APPLY_DEADLINE_MS}（防病态延迟）。</p>
     */
    private void applyOnlineResolvedIndex(final String targetFlag, final List<VodInfo.VodSeries> targetList,
                                          final int landedIndex, final int index, final long scheduledAtMs) {
        if (getActivity() == null) return;
        getActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (mVodInfo == null || targetList == null || index < 0 || index >= targetList.size()) return;
                if (!TextUtils.equals(mVodInfo.playFlag, targetFlag)) return;
                if (mVodInfo.playIndex != landedIndex) return;
                // ★ v99-r40：解析结果就是当前所在集 ⇒ 无需改写、更无需重驱播放。
                if (index == mVodInfo.playIndex) return;
                // 安全网：迟到过久（网络重试等异常）才放弃，避免用户看了很久被突然拽走。
                // 与 DetailActivity.applyOnlineResolvedIndex 同源（取值见 EpisodeOnlineResolver）。
                if (scheduledAtMs > 0
                        && System.currentTimeMillis() - scheduledAtMs
                        > EpisodeOnlineResolver.ASYNC_APPLY_DEADLINE_MS) {
                    LOG.sw("[FB] onlineBackfill drop(stale) -> " + targetFlag + "/" + index);
                    return;
                }
                final boolean wasStarted = isPlaybackStarted();
                mVodInfo.playIndex = index;
                // ★ v99-r40：记账，供 tryOnlineCrossDomainResolve 熔断同一落点的重复解析。
                lastOnlineAppliedKey = targetFlag + "|" + index;
                LOG.sw("[FB] onlineBackfill applied -> " + targetFlag + "/" + index
                        + " name=" + targetList.get(index).name + " wasStarted=" + wasStarted);
                // 已在播时会有一次可见的跳集，配一句提示让它可被理解
                if (wasStarted && getContext() != null) {
                    try {
                        Toast.makeText(getContext(),
                                "已校正到 " + targetList.get(index).name, Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    playUrl(targetList.get(index).url, null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private int indexOfSeries(List<VodInfo.VodSeries> list, VodInfo.VodSeries series) {
        if (list == null || series == null) return -1;
        for (int i = 0; i < list.size(); i++) {
            VodInfo.VodSeries s = list.get(i);
            if (s == series) return i;
            if (s != null && series.url != null && series.url.equals(s.url)) return i;
        }
        return -1;
    }

    private List<String> seriesNames(List<VodInfo.VodSeries> list) {
        List<String> names = new ArrayList<>();
        if (list == null) return names;
        for (VodInfo.VodSeries s : list) {
            names.add(s == null || s.name == null ? "" : s.name);
        }
        return names;
    }

    private int getEpisodeMatchScore(String currentName, int currentEpisode, String targetName) {
        // 统一委托 EpisodeNameMatcher：日期/第N期分域比较，避免 20260809期 与 第8期 无法互认
        return EpisodeNameMatcher.score(currentName, targetName);
    }

    private int extractEpisodeNumber(String name) {
        // 统一委托 EpisodeNameMatcher：日期优先识别，避免 8 位日期被当成集数号
        return EpisodeNameMatcher.extractOrdinal(name);
    }

    void autoRetryFromLoadFoundVideoUrls() {
        String videoUrl = loadFoundVideoUrls.poll();
        HashMap<String,String> header = loadFoundVideoUrlsHeader.get(videoUrl);
        playUrl(videoUrl, header);
    }

    void initParseLoadFound() {
        loadFoundCount.set(0);
        loadFoundVideoUrls = new LinkedList<String>();
        loadFoundVideoUrlsHeader = new HashMap<String, HashMap<String, String>>();
    }

    public void setPlayTitle(boolean show)
    {
        if(show){
            String playTitleInfo = "";
            if (mVodInfo != null) {
                List<VodInfo.VodSeries> list = getPlayingSeriesList();
                VodInfo.VodSeries vs = list.isEmpty() ? null : list.get(clampIndex(mVodInfo.playIndex, list));
                playTitleInfo = mVodInfo.name + (vs == null ? "" : " " + vs.name);
            }
            mController.setTitle(playTitleInfo);
        }else {
            mController.setTitle("");
        }
    }

    public void play(boolean reset) {
        if(mVodInfo==null)return;
        // ★ r215 诊断：每次「新一轮起播」都留痕，用于事后判定是谁把播放推倒重来的
        //   （全屏 firstReverse / 选集 / 切源 / 自动换线 / 在线回填）。
        LOG.sw("[FB] playRound reset=" + reset
                + " flag=" + mVodInfo.playFlag
                + " index=" + mVodInfo.playIndex
                + " reuse=" + (reusePlayerOnSwitch && !releasePlayerOnSwitch)
                + " started=" + playbackStarted
                + " state=" + (mVideoView == null ? -1 : mVideoView.getCurrentPlayState()));
        // ★ v99-r44：用户主动重播（replay/errReplay 走 reset=true）必须清掉同 key 节流账，
        //   否则「同一集再播一次」的结果会被当成重复而丢弃。
        if (reset) {
            lastResolvedProgressKey = null;
        }
        boolean reusePlayer = reusePlayerOnSwitch && !releasePlayerOnSwitch;
        reusePlayerOnSwitch = false;
        releasePlayerOnSwitch = false;
        switchingPlayback = true;
        audioPlayback = false;
        playArtwork = "";
        exitingPreview = false;
        List<VodInfo.VodSeries> playList = getPlayingSeriesList();
        if (playList.isEmpty()) {
            setTip("当前线路无可播放内容", false, true);
            switchingPlayback = false;
            return;
        }
        VodInfo.VodSeries vs = playList.get(clampIndex(mVodInfo.playIndex, playList));
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH, mVodInfo));
        if (reusePlayer) {
            mPlayLoadTip.setVisibility(View.GONE);
            mPlayLoadErr.setVisibility(View.GONE);
            mPlayLoading.setVisibility(View.VISIBLE);
        } else {
            setTip("正在获取播放信息", true, false);
        }
        String playTitleInfo = mVodInfo.name + " " + vs.name;
        mController.setTitle(playTitleInfo);

        stopParse();
        // ★ v64：新一轮开始前先把上一轮没结算的卡顿记账 ——
        //   用户往往正是因为卡了才切源/换线路走的，这种样本恰恰最值得记。
        //   allowSwitch=false：这是「换新一轮」的收尾，不允许据此再触发一次切源（防递归）。
        settlePendingStall(false);
        playbackStarted = false;
        // ★ v4.2.8：换源/换线开始新一轮 ⇒ 首帧标记也要重头算，
        //   否则「A 播过 → 切到 B 但 B 没出画面」会被当成播过。
        everPlayedThisCycle = false;
        stallGateOpen = false;
        firstFrameAtMs = 0L;
        stallSwitchAllowed = true;
        // ★ r215：新一轮起播重置容忍额度（不继承上一个源用掉的次数）。
        bufferingGraceCount = 0;
        progressGraceCount = 0;
        // ★ r218：本轮地址标记随新一轮清零（仅日志用；判死逻辑见 r218b 注释）。
        roundUrlDelivered = false;
        urlFoundAtMs = 0L;
        // ★ r218c：这里**不能**重置 lastFailedSourceKey —— 同源换线也会走本方法
        //   （autoRetry switch line → playRound），无条件重置会让去重完全失效。
        //   去重窗口只由「源 key 变化」与「成功」两条路径控制，见 recordPlaybackFailureOnce()。
        playTimeoutBasePosition = 0;
        webPlayUrl = null;
        webHeaderMap = null;
        initParseLoadFound();
        allowSwitchPlayer=true;
        hasAutoSwitchedPlayer=false;
        mController.stopOther();
        resetDanmuState();
        clearLyricView();
        // ★ 判空：本方法可能在「视图已销毁」之后被延迟消息间接触发
        //   （onDestroyView 已把 mVideoView 置空）。原实现这一行漏了判空，
        //   而紧邻的下一行却有 —— 一旦命中就是 NPE 直接崩回首页。
        if (mVideoView != null) mVideoView.clearArtwork();
        if(mVideoView!=null) {
            if (reusePlayer) {
                long previousPosition = mVideoView.getCurrentPosition();
                if (previousPosition > 0 && !TextUtils.isEmpty(pkVodId)) {
                    PlayProgressManager.save(pkSourceKey, pkVodId, pkFlag, pkPlayIndex, pkEpName, previousPosition);
                }
                AbstractPlayer mediaPlayer = mVideoView.getMediaPlayer();
                if (mediaPlayer != null) {
                    mediaPlayer.stop();
                }
            } else {
                mVideoView.release();
            }
        }
        ImgUtil.clearMemoryCache();
        subtitleCacheKey = mVodInfo.sourceKey + "-" + mVodInfo.id + "-" + mVodInfo.playFlag + "-" + mVodInfo.playIndex+ "-" + vs.name + "-subt";
        progressKey = mVodInfo.sourceKey + mVodInfo.id + mVodInfo.playFlag + mVodInfo.playIndex + vs.name;
        pkSourceKey = mVodInfo.sourceKey;
        pkVodId = mVodInfo.id;
        pkFlag = mVodInfo.playFlag;
        pkPlayIndex = mVodInfo.playIndex;
        pkEpName = vs.name;
        startResolvePlayUrlTimeout();
        //重新播放清除现有进度
        if (reset) {
            PlayProgressManager.delete(pkSourceKey, pkVodId, pkFlag, pkPlayIndex, pkEpName);
            CacheManager.delete(MD5.string2MD5(subtitleCacheKey), 0);
        }else{
            inheritProgressIfNeeded();
            try{
                int playerType = mVodPlayerCfg.getInt("pl");
                if(playerType==1){
                    mController.mSubtitleView.setVisibility(View.VISIBLE);
                }else {
                    mController.mSubtitleView.setVisibility(View.GONE);
                }
            }catch (JSONException e) {
                e.printStackTrace();
            }
        }

        if(Jianpian.isJpUrl(vs.url)){//荐片地址特殊判断
            String jp_url= vs.url;
            mController.showParse(false);
            if(vs.url.startsWith("tvbox-xg:")){
                playUrl(Jianpian.JPUrlDec(jp_url.substring(9)), null);
            }else {
                playUrl(Jianpian.JPUrlDec(jp_url), null);
            }
            return;
        }
        if (Thunder.play(vs.url, new Thunder.ThunderCallback() {
            @Override
            public void status(int code, String info) {
                if (code < 0) {
                    setTip(info, false, true);
                } else {
                    setTip(info, true, false);
                }
            }

            @Override
            public void list(Map<Integer, String> urlMap) {
            }

            @Override
            public void play(String url) {
                playUrl(url, null);
            }
        })) {
            mController.showParse(false);
            return;
        }
        // 播放画质数据采集：从这里开始计时（连接资源站 → 播放器出画面）
        startPlayQualityTimer();
        sourceViewModel.getPlay(sourceKey, mVodInfo.playFlag, progressKey, vs.url, subtitleCacheKey);
    }

    private void inheritProgressIfNeeded() {
        try {
            if (TextUtils.isEmpty(inheritProgressKey) || TextUtils.isEmpty(progressKey)) return;
            if (TextUtils.equals(inheritProgressKey, progressKey)) return;
            if (inheritProgress <= 0) return;
            PlayProgressManager.save(pkSourceKey, pkVodId, pkFlag, pkPlayIndex, pkEpName, inheritProgress);
        } finally {
            inheritProgressKey = null;
            inheritProgress = 0;
        }
    }

    private String playSubtitle;
    private String subtitleCacheKey;
    private String progressKey;
    /** ★ v99-r44：已放行过解析链的 progressKey（起播连发节流，见 playResultObserver）。 */
    private String lastResolvedProgressKey;
    // 当前进度元组快照：与 progressKey 同时赋值（P2），供新表按列读写
    private String pkSourceKey;
    private String pkVodId;
    private String pkFlag;
    private int pkPlayIndex;
    private String pkEpName;
    private String inheritProgressKey;
    private long inheritProgress;
    private String parseFlag;
    private String webUrl;
    private String webUserAgent;
    private HashMap<String, String > webHeaderMap;
    private String webPlayUrl;
    private String m3u8ProxyUrl;
    private String m3u8SourceUrl;

    private void initParse(String flag, boolean useParse, String playUrl, final String url) {
        parseFlag = flag;
        webUrl = url;
        ParseBean parseBean = null;
        mController.showParse(useParse);
        if (useParse) {
            parseBean = ApiConfig.get().getDefaultParse();
        } else {
            if (playUrl.startsWith("json:")) {
                parseBean = new ParseBean();
                parseBean.setType(1);
                parseBean.setUrl(playUrl.substring(5));
            } else if (playUrl.startsWith("parse:")) {
                String parseRedirect = playUrl.substring(6);
                for (ParseBean pb : ApiConfig.get().getParseBeanList()) {
                    if (pb.getName().equals(parseRedirect)) {
                        parseBean = pb;
                        break;
                    }
                }
            }
            if (parseBean == null) {
                parseBean = new ParseBean();
                parseBean.setType(0);
                parseBean.setUrl(playUrl);
            }
        }
        doParse(parseBean);
    }

    JSONObject jsonParse(String input, String json) throws JSONException {
        JSONObject jsonPlayData = new JSONObject(json);
        JSONObject playData = jsonPlayData.optJSONObject("data");
        if (playData == null) {
            playData = jsonPlayData;
        }
        String url = playData.optString("url", jsonPlayData.optString("url", ""));
        if (url.startsWith("//")) {
            url = "http:" + url;
        }
        boolean parse = false;
        if (url.startsWith("video://")) {
            url = url.substring(8);
            parse = true;
        }
        url = DefaultConfig.checkReplaceProxy(url);
        if (!url.startsWith("http") && !url.startsWith("data:application")) {
            return null;
        }
        parse = parse || playData.optInt("parse", jsonPlayData.optInt("parse", 0)) == 1;
        JSONObject headers = new JSONObject();
        HashMap<String, String> headerMap = getHeaders(jsonPlayData);
        HashMap<String, String> dataHeaderMap = getHeaders(playData);
        if (headerMap != null) putHeaders(headers, headerMap);
        if (dataHeaderMap != null) putHeaders(headers, dataHeaderMap);
        String ua = playData.optString("user-agent", jsonPlayData.optString("user-agent", ""));
        if (ua.trim().length() > 0) {
            headers.put("User-Agent", " " + ua);
        }
        String referer = playData.optString("referer", jsonPlayData.optString("referer", ""));
        if (referer.trim().length() > 0) {
            headers.put("Referer", " " + referer);
        }
        JSONObject taskResult = new JSONObject();
        taskResult.put("header", headers);
        taskResult.put("url", url);
        taskResult.put("parse", parse ? 1 : 0);
        return taskResult;
    }

    private HashMap<String, String> getHeaders(JSONObject object) {
        if (object == null) return null;
        HashMap<String, String> headers = new HashMap<>();
        appendHeaders(headers, object.opt("header"));
        appendHeaders(headers, object.opt("headers"));
        return headers.isEmpty() ? null : headers;
    }

    private void appendHeaders(HashMap<String, String> headers, Object rawHeaders) {
        if (rawHeaders == null || rawHeaders == JSONObject.NULL) return;
        try {
            JSONObject json = null;
            if (rawHeaders instanceof JSONObject) {
                json = (JSONObject) rawHeaders;
            } else if (rawHeaders instanceof String) {
                String text = ((String) rawHeaders).trim();
                if (!TextUtils.isEmpty(text)) {
                    json = new JSONObject(text);
                }
            }
            if (json == null) return;
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (!TextUtils.isEmpty(key)) {
                    headers.put(key, json.optString(key, ""));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void putHeaders(JSONObject target, HashMap<String, String> headers) throws JSONException {
        if (target == null || headers == null) return;
        for (String key : headers.keySet()) {
            target.put(key, headers.get(key));
        }
    }

    private String getHeaderValue(HashMap<String, String> headers, String name) {
        if (headers == null || name == null) return null;
        for (String key : headers.keySet()) {
            if (name.equalsIgnoreCase(key)) {
                return headers.get(key);
            }
        }
        return null;
    }

    void startResolvePlayUrlTimeout() {
        cancelPlayTimeout();
        mHandler.sendEmptyMessageDelayed(MSG_RESOLVE_PLAY_URL_TIMEOUT, getResolvePlayUrlTimeoutMs());
    }

    private long getResolvePlayUrlTimeoutMs() {
        if (sourceBean == null) return RESOLVE_PLAY_URL_TIMEOUT_MS;
        return Math.max(RESOLVE_PLAY_URL_TIMEOUT_MS, (sourceBean.getPlayTimeoutSeconds() + 1L) * 1000L);
    }

    void startSwitchLinePlayTimeout() {
        if (!allowAutoSwitchLine) {
            cancelPlayTimeout();
            return;
        }
        // ★ r218a 撤回：这里恢复「恒定 10s」，不再按 roundUrlDelivered 分 6s/10s。
        //
        //   原因（真机 1406/1414 日志实测）：本闸门的两个武装点都在 playUrl() 之后 ——
        //   1301 行（playUrl 入口）与 1383 行（setUrl 之后），也就是说它**只在「已经拿到
        //   播放地址」之后才开始计时**，管的是「URL 已知 → 播放器起播 → 出首帧」这一段。
        //   「连地址都没解析出来」根本不由它兜底：那条路是
        //   MSG_RESOLVE_PLAY_URL_TIMEOUT（{@link #RESOLVE_PLAY_URL_TIMEOUT_MS}，15s）
        //   与 parseStall（5s）。
        //
        //   所以 r218 把它砍到 6s 是砍错了闸门：实测 17 次成功起播里有 2 次首帧 > 9.4s
        //   （9474ms 靠 dither 窗口 18ms 之差救下、10040ms 靠一次中途重排意外救下），
        //   属于「砍了不该砍的」。决策 B 要收紧的是「无地址」那条闸门，另开一版再动。
        // ★ r225-C1：每轮武装时记下字节快照并清零进度宽限计数（每轮最多用一次）。
        progressGraceBaseBytes = xyz.doikki.videoplayer.exo.HttpSegStats.totalBytesEver();
        progressGraceCount = 0;
        rearmSwitchLinePlayTimeout(SWITCH_LINE_PLAY_TIMEOUT_MS);
    }

    /**
     * ★ r218：按指定预算重排起播看门狗。
     *
     * <p>内部重排（BUFFERING 容忍 / PREPARING 短容忍 / 抖动复查）必须走这里，<b>不能</b>再调
     * {@link #startSwitchLinePlayTimeout()} —— 那个会按 {@code roundUrlDelivered} 重算预算，
     * 把「BUFFERING 一整轮 10s 容忍」错算成 6s。</p>
     */
    private void rearmSwitchLinePlayTimeout(long budgetMs) {
        cancelPlayTimeout();
        LOG.i("echo-switchLinePlay start timeout budget=" + budgetMs
                + " url=" + roundUrlDelivered);
        mHandler.sendEmptyMessageDelayed(MSG_SWITCH_LINE_PLAY_TIMEOUT, budgetMs);
    }

    void cancelSwitchLinePlayTimeout() {
        cancelPlayTimeout();
    }

    void cancelPlayTimeout() {
        mHandler.removeMessages(MSG_RESOLVE_PLAY_URL_TIMEOUT);
        mHandler.removeMessages(MSG_SWITCH_LINE_PLAY_TIMEOUT);
    }

    public void setAutoSwitchLineEnabled(boolean enabled) {
        allowAutoSwitchLine = enabled;
        if (!enabled) {
            cancelPlayTimeout();
            triedLineFlags.clear();
        }
    }

    public void setPreviewMode(boolean previewMode) {
        this.previewMode = previewMode;
        if (mController != null) {
            mController.setPreviewMode(previewMode);
            mController.mLyricView.setTextSize(previewMode ? 16 : 24);
        }
    }

    /**
     * ★ r215：宿主查询「现在已经有画面在播」。
     *
     * <p>供 DetailActivity 的全屏点击入口使用：已经有画面时只切布局，
     * 不要再走 {@code jumpToPlay() → setData() → play(false)} 把整轮播放重来一遍
     * （那会黑屏 loading 并重新解析地址，用户看到的正是「刚进全屏就黑屏，过一会才重播」）。</p>
     *
     * <p>口径用 {@link #isPlaybackStarted()}（含 BUFFERING 的「已建连」语义）：
     * 无论已经出画面还是在缓冲，都不该为了「切个全屏」把整轮播放推倒重来 ——
     * 重新 setData 只会让本来快好的缓冲从零开始，正是用户不能接受的那次黑屏。</p>
     */
    public boolean isPlayingNow() {
        try {
            return isPlaybackStarted();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * ★ r218：切源/换集<b>开始</b>时调用 —— 放弃本轮，但保留播放器。
     *
     * <p><b>为什么必须做</b>：真机 1113 日志
     * {@code 00:20:43.503 switchStart manual=1} → {@code 00:20:44.293 switchTimeout
     * state=0 flag=ukm3u8} → {@code 00:20:44.300 switchStart manual=0} ——
     * 用户手动切源后 0.79 秒，<b>上一轮</b>的起播看门狗照常到点，又跑了一次
     * 「全部线路耗尽 → 自动换源」，把手动那轮在途的 detailResult 抢走。
     * 换个时机就是「刚切过去又被切走」。</p>
     *
     * <p><b>不做什么</b>：不 {@code release()} 播放器（那是 {@link #pauseForHidden()} 的事）、
     * 不记 PQ（用户主动切源既不是成功也不是失败）、不清 {@code playbackStarted}
     * （新的一轮 {@link #play(boolean)} 会自己重置）。</p>
     */
    public void abandonCurrentRound() {
        cancelPlayTimeout();
        stopParse();
        discardPlayQualityTimer();
    }

    public void pauseForHidden() {
        cancelDeferredPause();
        cancelPlayTimeout();
        // 注意：这里【不能】记为播放失败。
        // pauseForHidden 是「页面切走/预览收起」触发的，属于正常的中断，
        // 把它计入 playFail 会污染 SourceQualityStore 的播放成功率，
        // 进而让切源选站和搜索排序依据的数据越用越不准。
        // 未结算的计时直接作废即可（不写任何统计）。
        discardPlayQualityTimer();
        // P2：页面切走属于正常中断，不允许据此触发自动切源
        stallSwitchAllowed = false;
        settlePendingStall(false);
        stopParse();
        playbackStarted = false;
        stallGateOpen = false;
        firstFrameAtMs = 0L;
        if (mVideoView != null) {
            // 页面切走前先落盘：下面紧接着就要 release()，那次保存用的是缓存位置
            saveCurrentProgressNow();
            // 页面切走引起的暂停，不是用户意图 —— 打时间戳避免被误记。
            lastProgrammaticPauseMs = System.currentTimeMillis();
            mVideoView.pause();
            mVideoView.release();
        }
        mController.stopOther();
        resetDanmuState();
        webPlayUrl = null;
        webHeaderMap = null;
        initParseLoadFound();
    }

    void markPlaybackStarted() {
        playbackStarted = true;
        everPlayedThisCycle = true;
        // ★ r215：真出画面了 ⇒ 容忍额度作废（本轮已成功，不该再占着额度）。
        bufferingGraceCount = 0;
        progressGraceCount = 0;
        cancelPlayTimeout();
        recordPlaybackReady("firstFrame");
        // ★ v4.2.6：首帧到达才让详情页落历史 —— 详情页的 jumpToPlay() 现在只挂起写入，
        //   起播失败（无片源 / 解析失败）不会在历史里留一条假记录，也不会因此改动
        //   「最近观看」的顺序。
        try {
            android.app.Activity a = getActivity();
            if (a instanceof DetailActivity) {
                ((DetailActivity) a).onPlaybackStarted();
            }
        } catch (Throwable ignore) {
            // 回调失败不影响播放
        }
        // ★ 起播保护窗收尾：首帧已出，聚合搜索可以立刻恢复派发
        //   （不必再等 5s 兜底）。见 SearchSession.STARTUP_GUARD_MAX_MS。
        if (startupGuardListener != null) {
            startupGuardListener.onFirstFrame();
        }
    }

    /**
     * 首帧回调：用于结束「起播保护窗」。
     *
     * <p>搜索与播放共用同一条 QuickJS 队列，起播阶段的 spider 解析
     * （{@code playerContent}）会被搜索的 {@code searchContent} 抢占。
     * 窗口期内暂停搜索派发，首帧一出来就恢复 —— 这比固定等待更精准。</p>
     */
    public interface StartupGuardListener {
        void onFirstFrame();
    }

    private StartupGuardListener startupGuardListener;

    public void setStartupGuardListener(StartupGuardListener listener) {
        this.startupGuardListener = listener;
    }

    // ==================== 播放质量数据采集（第 1 阶段）====================
    // 目的：为切源选站 / 聚合搜索排序提供「这个源起播快不快、稳不稳」的实测依据。
    // 计时口径：从「向资源站发起解析请求」到「播放器真正出画面（PREPARED/BUFFERED/PLAYING）」。
    // 中断影响：中途换线路/换集/暂停都会重置起点，避免把上一次的等待时间算到本次头上。

    /** 本次播放请求的起点（毫秒时间戳），0 表示当前没有在计时。 */
    private long playReqStartMs;
    /** 本次播放请求对应的源 key（防止播放过程中 sourceKey 被切走导致记错账）。 */
    private String playReqSourceKey;

    /**
     * 开始为「一次播放尝试」计时。
     *
     * <p>调用点：向资源站发起 getPlay 请求之前。若上一次尝试尚未结算（例如换线途中），
     * 先按失败结算掉，保证每个源每次尝试都有且仅有一条记录。</p>
     *
     * <p>★ v62：这里的结算<b>套用最短等待约束</b>（{@link #PLAY_QUALITY_ABANDON_MIN_MS}）。
     * 用户在源列表里快速点过时，上一个源常常还<b>没收到请求</b>就被切走了（实测多在 300ms 内），
     * 那种「用户主动放弃」不是源的锅 —— 记一次 playFail 等于惩罚「用户没耐心」，
     * 而不是这个源慢。只有等够了还没出画面的，才算这个源没播成。</p>
     */
    void startPlayQualityTimer() {
        settlePlayQualityIfPending(false, 0, "superseded", true);
        playReqStartMs = System.currentTimeMillis();
        playReqSourceKey = sourceKey;
    }

    /**
     * 播放器出画面时调用：把本次尝试记为成功，并记录首帧耗时。
     *
     * @param reason 触发来源（仅用于排查，不影响计分）
     */
    void recordPlaybackReady(String reason) {
        // ★ r218c：出画面 ⇒ 关闭失败去重窗口。
        //   此后这个源再失败必须重新记账（「失败→成功→又失败」是三条独立信息）。
        lastFailedSourceKey = null;
        settlePlayQualityIfPending(true, 0, reason);
    }

    /**
     * ★ r218b：同一次换源尝试内，一个源只记<b>一次</b>失败。
     *
     * <p><b>问题</b>：真机 1442 日志里同一源被记两次——</p>
     * <pre>
     *   14:44:16.055  jumpToPlay flag=feifan        ← 一次换源开始
     *   14:44:21.388  [PQ] fail 4d6422f0... reason=parseStall          (5.0s)
     *   14:44:21.391  echo-autoRetry switch line: feifan -> ffm3u8     ← 同源换线
     *   14:44:43.137  [PQ] fail 4d6422f0... reason=switchLineTimeout   (21.7s)
     * </pre>
     * <p>本场 {@code 4d6422f0}、{@code api_10}、{@code api_6} 各被记 2 次。这两次其实是
     * <b>同一个源在同一次尝试里先后两次失败</b>（先解析不出地址、换线后起播超时），
     * 对 {@code SourceQualityStore} 却等于「这个源失败了两回」，成功率被系统性低估 ——
     * 慢源因此被双重惩罚，切源时更容易被排到后面，形成「越慢越不用、越不用越慢」。</p>
     *
     * <p><b>口径</b>：以「<b>同一个目标源、且自上次成功以来</b>」为窗口。判定只有两条：</p>
     * <ul>
     *   <li><b>成功</b>（{@link #recordPlaybackReady}）⇒ 清空窗口。此后这个源再失败要重新记
     *       「同源先失败→又成功→再失败」是三条独立信息，不能合并。</li>
     *   <li><b>失败且源 key 与上次相同</b> ⇒ 只打 {@code [PQ] dedupe}，不进统计；
     *       <b>源 key 不同</b> ⇒ 正常记账并更新窗口。</li>
     * </ul>
     *
     * <p><b>★ r218c 修正（r218b 的边界写错了）</b>：r218b 把「重置窗口」放在
     * {@link #play(boolean)} 里，理由是「jumpToPlay = 新一轮换源」。但真机 1525 日志证明
     * <b>同源换线也会走 play()</b>：</p>
     * <pre>
     *   15:27:46.749  [PQ] fail 4d6422f0... reason=switchLineTimeout
     *   15:27:46.765  echo-autoRetry switch line: feifan -> ffm3u8     ← 同源换线
     *   15:27:46.771  [FB] playRound ... flag=ffm3u8                    ← 又进 play()，窗口被清
     *   15:27:56.909  [PQ] fail 4d6422f0... reason=switchLineTimeout    ← 没被去重
     * </pre>
     * <p>于是 {@code [PQ] dedupe} 全场 0 条，去重完全没生效。现在改为**不由 play() 重置**，
     * 只按「源 key 是否相同」判定 —— 换线时 {@code sourceKey} 不变，窗口自然延续；
     * 换源时 {@code sourceKey} 变化，窗口自然翻篇。</p>
     *
     * <p><b>为什么不在 {@code settlePlayQualityIfPending} 里做</b>：那里是所有结算的唯一入口，
     * 包括成功（{@code recordPlaybackReady}）。成功必须每次都能记（同源重试成功是有价值的信息），
     * 只有「同一尝试内的连续失败」才需要去重，因此放在失败专用的入口上。</p>
     */
    void recordPlaybackFailureOnce(String reason) {
        String key = lastFailedWindowKey();
        if (TextUtils.isEmpty(key)) {
            // 没有待结算的尝试（计时器已清）⇒ 本来就记不了账，别去动窗口
            settlePlayQualityIfPending(false, 0, reason);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean sameWindow = TextUtils.equals(key, lastFailedSourceKey)
                && lastFailedAtMs > 0
                && (now - lastFailedAtMs) < FAIL_DEDUPE_WINDOW_MS;
        if (sameWindow) {
            LOG.i("[PQ] dedupe " + key + " reason=" + reason
                    + "（同源同片同集 " + (now - lastFailedAtMs) + "ms 内已记过一次失败）");
            // 计时器仍要清掉，否则下一次 startPlayQualityTimer 会把它当「未结算」再补一次
            discardPlayQualityTimer();
            return;
        }
        lastFailedSourceKey = key;
        lastFailedAtMs = now;
        settlePlayQualityIfPending(false, 0, reason);
    }

    /**
     * ★ r218c：失败去重窗口的键 = <b>源 key + 片 id + 集下标</b>。
     *
     * <p>为什么必须带片 id 与集下标：窗口不由 {@code play()} 重置之后，只有 {@code sourceKey}
     * 做键会把三类<b>相互独立</b>的真实失败误吞掉 ——</p>
     * <ul>
     *   <li>同一个源刷完 A 片失败、再打开 B 片也失败（{@code sourceKey} 不变）；</li>
     *   <li>同一部剧在第 1 集失败、用户换到第 2 集也失败（{@code sourceKey} 与片 id 都不变）。</li>
     * </ul>
     * <p>带上 {@code pkVodId} 与 {@code pkPlayIndex} 后，换片/换集天然换窗口；
     * 而「同源同片同集换线」三者都不变，正是要去重的那种情形。</p>
     */
    private String lastFailedWindowKey() {
        String src = playReqSourceKey;
        if (TextUtils.isEmpty(src)) {
            return null;
        }
        String vod = TextUtils.isEmpty(pkVodId) ? "" : pkVodId;
        return src + "|" + vod + "|" + pkPlayIndex;
    }

    /**
     * 丢弃本次计时，不产生任何统计记录。
     *
     * <p>用于「正常中断」场景（页面切走、预览收起、用户主动换集等）：
     * 这些既不是成功也不是失败，记进任何一边都会污染统计。
     */
    void discardPlayQualityTimer() {
        playReqStartMs = 0;
        playReqSourceKey = null;
    }

    /**
     * 结算本次播放尝试（不套用最短等待约束）。
     *
     * <p>用于有明确结论的场合：出画面（成功）或解析失败/超时/播放报错（失败）。
     * 这些结论与等待长短无关，短也不该被丢弃。</p>
     *
     * @param elapsedHint 调用方已知的耗时；<=0 时用当前时间减去起点
     */
    private void settlePlayQualityIfPending(boolean ok, long elapsedHint, String reason) {
        settlePlayQualityIfPending(ok, elapsedHint, reason, false);
    }

    /**
     * 结算本次播放尝试。
     *
     * <p>只有「有起点、有源 key」才记账；结算后立即清空起点，
     * 因此重复调用（例如 PREPARED 后又收到 BUFFERED）不会重复计数。</p>
     *
     * <p><b>★ v99-r15（P3-6）：什么算 playFail —— 口径在此明确。</b></p>
     *
     * <p>本方法是 {@code SourceQualityStore.recordPlay(key, ok, ...)} 的<b>唯一</b>入口，
     * 所以「一次尝试算成功还是失败」完全由调用方传进来的 {@code ok} 决定。
     * 三个调用点的语义如下：</p>
     *
     * <table border="1">
     *   <caption>playFail 记账口径</caption>
     *   <tr><th>场景</th><th>调用点</th><th>记什么</th></tr>
     *   <tr><td>出首帧（播放器回调）</td><td>{@link #recordPlaybackReady}</td>
     *       <td><b>playOk</b> + 首帧耗时</td></tr>
     *   <tr><td>解析失败 / 起播超时 / 播放器报错</td>
     *       <td>{@link #recordPlaybackFailureOnce(String)}</td><td><b>playFail</b>（不计耗时）</td></tr>
     *   <tr><td>还没起播就被切走，且没等够</td>
     *       <td>{@code settlePlayQualityIfPending(false, 0, "superseded", true)}</td>
     *       <td><b>不记账</b>（用户主动放弃，见 {@link #PLAY_QUALITY_ABANDON_MIN_MS}）</td></tr>
     *   <tr><td>耗时明显不合理（被系统挂起数分钟）</td><td>本方法内</td>
     *       <td><b>不记账</b>（{@code [PQ] drop}，避免污染均值）</td></tr>
     * </table>
     *
     * <p><b>「解析成功但一直转圈」算不算 fail？</b>算 —— 但它不是由本方法判定的，
     * 而是由调用方在<b>超时后</b>主动调 {@link #recordPlaybackFailureOnce(String)}：
     * 播放页对「拿到地址却迟迟不出首帧」有起播超时兜底
     * （{@code cancelPlayTimeout} 一族），超时即按失败结算，
     * 于是「解析成功但转圈到超时」记 playFail，与「解析直接失败」同等对待。
     * 这是刻意的：对用户而言两者体验相同（都没看到画面）。</p>
     *
     * <p><b>起播成功之后的卡顿不算 fail</b>：它走
     * {@code SourceQualityStore.recordStall}，只影响流畅度系数，不动成功率。
     * 「能播但卡」与「播不了」是两种不同的失败，不该混在一个计数器里。</p>
     *
     * @param elapsedHint      调用方已知的耗时；<=0 时用当前时间减去起点
     * @param abandonIfTooFast 为 true 时，耗时短于 {@link #PLAY_QUALITY_ABANDON_MIN_MS}
     *                         视为「用户主动放弃」，直接作废不记账（仅 superseded 场景使用）
     */
    private void settlePlayQualityIfPending(boolean ok, long elapsedHint, String reason, boolean abandonIfTooFast) {
        try {
            if (playReqStartMs <= 0) {
                return;
            }
            String key = playReqSourceKey;
            long cost = elapsedHint > 0 ? elapsedHint : (System.currentTimeMillis() - playReqStartMs);
            playReqStartMs = 0;
            playReqSourceKey = null;
            if (TextUtils.isEmpty(key) || cost < 0) {
                return;
            }
            // ★ v62：还没起播就被切走、且根本没等够 —— 这是用户主动放弃，不是源播不成。
            //   记入 playFail 会让「快速浏览源」这个纯操作凭空拉低一批源的成功率。
            if (abandonIfTooFast && cost < PLAY_QUALITY_ABANDON_MIN_MS) {
                LOG.i("[PQ] abandon " + key + " cost=" + cost + "ms reason=" + reason);
                return;
            }
            // 明显不合理的耗时（比如被系统挂起数分钟）直接丢弃，避免污染均值
            if (cost > PLAY_QUALITY_MAX_VALID_MS) {
                LOG.i("[PQ] drop " + key + " cost=" + cost + "ms reason=" + reason);
                return;
            }
            SourceQualityStore.recordPlay(key, ok, ok ? cost : 0);
            if (ok) {
                LOG.i("[PQ] ok " + key + " firstFrame=" + cost + "ms reason=" + reason);
            } else {
                LOG.i("[PQ] fail " + key + " cost=" + cost + "ms reason=" + reason);
            }
        } catch (Throwable th) {
            LOG.e("[PQ] settle fail: " + th);
        }
    }

    /**
     * ★ v64：统计「播放过程中的卡顿」。
     *
     * <p><b>为什么要补这个</b>：SourceQualityStore 此前只有三项（成功率 / 起播速度 /
     * 搜索速度），全是<b>开门那一刻</b>的快照。起播之后无论卡成什么样都不影响分数，
     * 于是「起播飞快但播五分钟卡八次」的源能压过「起播稍慢但全程流畅」的源。
     * 这里把「门后面的体验」补上。</p>
     *
     * <p><b>判定为一次卡顿需要同时满足三个条件</b>：
     * <ol>
     *   <li><b>已经出过画面</b>（{@link #stallGateOpen}）：首帧之前的等待已经计入
     *       {@code firstFrameMs}，不能再算一遍（见该字段注释）。</li>
     *   <li><b>不是 seek 引起的</b>：见 {@link #STALL_SEEK_GRACE_MS}。</li>
     *   <li><b>短抖动不算</b>：{@code STATE_BUFFERING} 已经在
     *       {@code VideoView} 里过了 300ms 防抖才上报（见那里
     *       {@code BUFFERING_DEBOUNCE_MS} 的注释），所以不需要在这里再做一次。</li>
     * </ol>
     */
    /** v84：点播首帧是否已记录（每次起播重置） */
    private boolean vodFirstFrameLogged;

    private void trackPlayStall(int playState) {
        try {
            if (playState == VideoView.STATE_PLAYING) {
                if (!vodFirstFrameLogged) {
                    vodFirstFrameLogged = true;
                    LOG.i("[vod] first frame");
                }
                // 记录首帧时刻（用于「首播 5s 内快卡」判定）——只在真正出画面那一刻记一次
                if (!stallGateOpen) {
                    firstFrameAtMs = SystemClock.elapsedRealtime();
                }
                // 开始渲染 = 出画面了。此后才允许统计卡顿。
                stallGateOpen = true;
                settlePendingStall(true);          // 保险：能播就说明卡顿已经结束
                return;
            }
            if (playState == VideoView.STATE_ERROR || playState == VideoView.STATE_IDLE) {
                if (playState == VideoView.STATE_ERROR) {
                    LOG.i("[vod] error state");
                }
                // 卡到报错 / 播放器释放：把没结算的那次补记上
                // （用户往往正是因为卡了才退出的，这种样本最该被记录）
                settlePendingStall(false);
                stallGateOpen = false;
                return;
            }
            if (!stallGateOpen) {
                return;
            }
            if (playState == VideoView.STATE_BUFFERING) {
                if (stallStartAtMs >= 0) {
                    return;                     // 已经在卡顿中，不重复计时
                }
                if (mVideoView != null
                        && mVideoView.sinceLastSeekMs() < STALL_SEEK_GRACE_MS) {
                    LOG.i("[PQ] stall skipped: just seeked");
                    return;
                }
                stallStartAtMs = SystemClock.elapsedRealtime();
                stallSourceKey = sourceKey;
                stallAccountKey = currentStallAccountKey();
                // P2：卡满 15s 仍没恢复就立刻切（不等它恢复再算账）
                scheduleLongStallCheck();
            } else if (playState == VideoView.STATE_BUFFERED) {
                settlePendingStall(true);
            }
        } catch (Throwable th) {
            LOG.e("[PQ] trackPlayStall fail: " + th);
        }
    }

    /** 结算一次已完成的卡顿（当前没在卡顿则什么都不做）。allowSwitch=是否允许据此触发自动切源。 */
    private void settlePendingStall(boolean allowSwitch) {
        if (stallStartAtMs < 0) {
            return;
        }
        long ms = SystemClock.elapsedRealtime() - stallStartAtMs;
        stallStartAtMs = -1L;
        String key = stallSourceKey;
        stallSourceKey = null;
        String acc = stallAccountKey;
        stallAccountKey = null;
        cancelLongStallCheck();
        if (TextUtils.isEmpty(key) || ms <= 0) {
            return;
        }
        // 单次封顶在 recordStall 内部做（避免「挂后台半天回来还在转」的畸高样本）
        SourceQualityStore.recordStall(key, ms);
        LOG.i("[PQ] stall " + key + " " + ms + "ms");
        if (allowSwitch) {
            onStallSettledForSwitch(acc, ms);
        }
    }

    /** 「站点|线路」复合 key —— 切源以线路为单位，卡顿账也按线路独立累计。 */
    private String currentStallAccountKey() {
        String flag = mVodInfo == null ? "" : mVodInfo.playFlag;
        return (sourceKey == null ? "" : sourceKey) + "|" + (flag == null ? "" : flag);
    }

    private void scheduleLongStallCheck() {
        if (mHandler == null) return;
        mHandler.removeMessages(MSG_STALL_SWITCH_CHECK);
        mHandler.sendEmptyMessageDelayed(MSG_STALL_SWITCH_CHECK, STALL_SINGLE_SWITCH_MS);
    }

    private void cancelLongStallCheck() {
        if (mHandler != null) mHandler.removeMessages(MSG_STALL_SWITCH_CHECK);
    }

    /** 单次长卡顿兜底：卡满 15s 仍未恢复 → 立即切（在 BUFFERING 中就切，不等恢复）。 */
    private void handleLongStallCheck() {
        if (!stallSwitchAllowed || switchingPlayback || mVideoView == null) return;
        if (stallStartAtMs < 0) return;
        long ms = SystemClock.elapsedRealtime() - stallStartAtMs;
        if (ms < STALL_SINGLE_SWITCH_MS) return;
        LOG.i("[PS] long stall " + ms + "ms, switch now");
        triggerStallSwitch(stallAccountKey, "longStall=" + ms + "ms");
    }

    /** 一次卡顿结算后更新该线路的账，够阈值就切源。 */
    private void onStallSettledForSwitch(String accountKey, long ms) {
        try {
            if (!stallSwitchAllowed || switchingPlayback || mVideoView == null) return;
            if (TextUtils.isEmpty(accountKey)) return;
            long now = SystemClock.elapsedRealtime();
            StallHistory h = stallHistories.get(accountKey);
            if (h == null) {
                h = new StallHistory();
                h.windowStartMs = now;
                stallHistories.put(accountKey, h);
            }
            if (now - h.windowStartMs > STALL_WINDOW_MS) {
                h.windowStartMs = now;
                h.count = 0;
                h.totalMs = 0;
                h.quickCount = 0;
            }
            if (ms >= STALL_COUNT_MIN_MS) h.count++;
            h.totalMs += ms;
            // 「首播 5s 内就卡」按卡顿【开始】时刻判定（now-ms），而不是按结算时刻
            long stallStartMs = now - ms;
            if (firstFrameAtMs > 0 && stallStartMs >= firstFrameAtMs
                    && stallStartMs - firstFrameAtMs <= STALL_QUICK_FAIL_WINDOW_MS) {
                h.quickCount++;
            }
            LOG.i("[PS] stall-acc " + accountKey + " n=" + h.count
                    + " sum=" + h.totalMs + "ms quick=" + h.quickCount);
            boolean hit = h.count >= STALL_COUNT_THRESHOLD
                    || h.totalMs >= STALL_TOTAL_MS_THRESHOLD
                    || ms >= STALL_SINGLE_SWITCH_MS
                    || h.quickCount >= STALL_QUICK_FAIL_COUNT;
            if (hit) {
                String reason = "n=" + h.count + " sum=" + h.totalMs
                        + "ms single=" + ms + "ms quick=" + h.quickCount;
                // 清账，避免切走后在新源上又因旧账立刻触发
                h.count = 0;
                h.totalMs = 0;
                h.quickCount = 0;
                h.windowStartMs = now;
                // ★ 不要在本方法内同步切源：本方法经 trackPlayStall 在
                //   onPlayStateChanged 回调里执行，同步 play()/release() 会在播放器
                //   自己的回调栈里重建播放器，易触发竞态。post 到主线程队列再切。
                final String acc2 = accountKey;
                final String reason2 = reason;
                if (mHandler != null) {
                    mHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            triggerStallSwitch(acc2, reason2);
                        }
                    });
                } else {
                    triggerStallSwitch(accountKey, reason);
                }
            }
        } catch (Throwable th) {
            LOG.e("[PS] stall-acc fail: " + th);
        }
    }

    /**
     * 因卡顿触发一次自动切源。
     *
     * <p>直接复用既有的换线路/换源链路（{@link #tryNextLineIfEnabled()} → {@link #tryNextLine()}）：
     * 它已处理「同集对齐、进度继承、线路轮完转站点兜底」。这里只额外把「刚离开的线路」
     * 记进 60s 黑名单（防乒乓），并在没有下一条线路时给出明确提示，而不是无声停住。</p>
     */
    private void triggerStallSwitch(String accountKey, String reason) {
        if (stallSwitchInFlight) return;
        if (!stallSwitchAllowed || switchingPlayback || mVideoView == null) return;
        if (!allowAutoSwitchLine || !Hawk.get(HawkConfig.AUTO_SWITCH_LINE, true)) {
            LOG.i("[PS] stall-switch disabled");
            return;
        }
        stallSwitchInFlight = true;
        try {
            String flag = mVodInfo == null ? null : mVodInfo.playFlag;
            LOG.i("[PS] stall-switch from=" + accountKey + " flag=" + flag + " reason=" + reason);
            if (!TextUtils.isEmpty(flag)) {
                recentlyStallSwitchedFlags.put(flag, SystemClock.elapsedRealtime());
            }
            boolean ok = tryNextLineIfEnabled();
            if (!ok) {
                setTip("已尝试全部可用线路，仍较慢", false, true);
            }
        } catch (Throwable th) {
            LOG.e("[PS] stall-switch fail: " + th);
        } finally {
            stallSwitchInFlight = false;
        }
    }

    private boolean isRecentlyStallSwitched(String flag) {
        if (TextUtils.isEmpty(flag)) return false;
        Long at = recentlyStallSwitchedFlags.get(flag);
        return at != null && SystemClock.elapsedRealtime() - at < STALL_SWITCH_BACK_BLOCK_MS;
    }

    /** 超过这个耗时就认为不是正常的起播等待（例如应用被切到后台），不计入统计。 */
    private static final long PLAY_QUALITY_MAX_VALID_MS = 120 * 1000L;

    /**
     * 「还没起播就被切走」时，等待短于这个时长视为<b>用户主动放弃</b>，不计入统计。
     *
     * <p><b>取值依据</b>：实测 firstFrame 样本最快的也要 1868ms（见
     * {@code SourceQualityStore} 的实测样本注释），也就是说正常解析+起播不可能在
     * 1.2 秒内完成；而在源列表里连续点过源时，切走往往发生在 300ms 内 ——
     * 那时请求可能都还没发出去。取 1200ms 能把「纯扫源」干净地切掉，
     * 又不会误伤真正在等但慢的源（那种情况用户会多等一会儿）。</p>
     *
     * <p>只作用于 superseded（被切走）这一个入口；解析失败 / 超时 / 播放报错
     * 有明确结论，不受此约束。要调松紧改这一个常量即可。</p>
     */
    private static final long PLAY_QUALITY_ABANDON_MIN_MS = 1200L;

    /**
     * ★ v64：seek（拖进度条）之后这么久内的 buffering 不计为卡顿。
     *
     * <p>拖动进度条后播放器<b>必然</b>重新缓冲一轮，那是用户主动行为的结果，
     * 不是源卡了。不排除的话，看剧时多拖几次就把这个源的卡顿分扣没了。</p>
     *
     * <p>取 2 秒：够覆盖 seek 后重新拉取到恢复播放的正常耗时，
     * 又不至于把「拖到新位置后真的卡了」也一并吃掉。</p>
     */
    private static final long STALL_SEEK_GRACE_MS = 2000L;

    /**
     * ★ r215：严格口径 —— 与 r215 之前 {@code isPlaybackStarted()} 的返回值完全等价。
     *
     * <p>「真出过画面」或「播放器已就绪/在播」。<b>不含 {@code STATE_BUFFERING}</b>。
     * 起播看门狗的「已成功，不必判失败」分支必须用它，才能保证除 BUFFERING 之外的
     * 所有情形行为与改动前逐字一致。</p>
     */
    boolean isPlaybackStrictlyStarted() {
        if (playbackStarted) return true;
        if (mVideoView == null) return false;
        int state = mVideoView.getCurrentPlayState();
        return isStartedPlayState(state) || hasPlaybackProgress(mVideoView.getCurrentPosition()) || mVideoView.isPlaying();
    }

    boolean isPlaybackStarted() {
        if (isPlaybackStrictlyStarted()) return true;
        if (mVideoView == null) return false;
        // ★ r215：比严格口径多认一个 BUFFERING（已建连、正在取流）。
        return isPlaybackAlive(mVideoView.getCurrentPlayState());
    }

    /**
     * ★ r215：**严格口径** —— 「确实已就绪/已出画面」，不含 {@code STATE_BUFFERING}。
     *
     * <p>本方法在 r215 中<b>一行未改</b>，继续服务两类「必须真有画面」的语义：</p>
     * <ul>
     *   <li><b>同步侧</b>：{@code markPlaybackStarted()} 据此落历史、关起播保护窗 ——
     *       BUFFERING 时还没出首帧，若算作已起播，「点了播放但没出画面就退出」会落假历史；</li>
     *   <li><b>会话记账</b>：{@code switchingPlayback} 状态机据此判定本轮是否真的播起来了。</li>
     * </ul>
     *
     * <p>播放侧「要不要因为超时而放弃这个源」请用 {@link #isPlaybackAlive(int)}
     * （宽一档、含 BUFFERING），两者的区别见那里的说明。</p>
     */
    boolean isStartedPlayState(int state) {
        return state == VideoView.STATE_PREPARED || state == VideoView.STATE_BUFFERED || state == VideoView.STATE_PLAYING;
    }

    /**
     * ★ r215：播放侧的「已建连」判定 —— 比 {@link #isStartedPlayState(int)} 宽一档。
     *
     * <p><b>为什么必须和同步侧分开</b>：{@code STATE_BUFFERING} 意味着解码器已 prepare、
     * 正在向源站取流 —— 连接是成功的，只是还没吐够数据出画面。把它判成「这个源播不成」
     * 就会在用户已经看到画面、只是进全屏触发了一轮重新缓冲时，被起播看门狗当成失败而换源，
     * 表现就是「全屏后立刻黑屏 loading，过一会又重播」。</p>
     *
     * <p><b>但它不能拿来落历史</b>：那时还没出首帧。所以本方法只允许用在
     * 超时/报错这类「要不要放弃这个源」的判断上，不要外溢到同步语义。</p>
     *
     * <p><b>有界容忍</b>：只放宽判定还不够 —— 若源停在 BUFFERING 且永不出画面，
     * 超时看门狗会一直放过、长卡顿看门狗又因 {@code stallGateOpen} 未开而不生效，
     * 用户会永远盯黑屏。因此 {@link #handleSwitchLinePlayTimeout()} 里配了
     * {@link #MAX_BUFFERING_GRACE} 次上限，等满仍不出画面就照常换源。</p>
     */
    boolean isPlaybackAlive(int state) {
        return isStartedPlayState(state) || state == VideoView.STATE_BUFFERING;
    }

    boolean hasPlaybackProgress(long progress) {
        return progress > Math.max(playTimeoutBasePosition, 0) + 1000;
    }

    void handleResolvePlayUrlTimeout() {
        LOG.i("echo-resolvePlayUrl timeout, try next line");
        recordPlaybackFailureOnce("resolveTimeout");
        if (sourceViewModel != null) sourceViewModel.cancelPlayRequest();
        stopParse();
        if (!tryNextLineIfEnabled()) {
            stopMusicSessionForFailedPlayback();
            setTip("获取播放地址超时", false, true);
        }
    }

    void handleResolvePlayUrlFailed(String err) {
        LOG.i("echo-resolvePlayUrl failed, try next line: " + err);
        recordPlaybackFailureOnce("resolveFailed");
        if (sourceViewModel != null) sourceViewModel.cancelPlayRequest();
        stopParse();
        if (tryNextLineIfEnabled()) return;
        cancelPlayTimeout();
        stopMusicSessionForFailedPlayback();
        setTip(err, false, true);
    }

    void handleSwitchLinePlayTimeout() {
        int state = mVideoView == null ? -1 : mVideoView.getCurrentPlayState();
        LOG.i("echo-switchLinePlay timeout state: " + state + ", started: " + playbackStarted
                + ", alive: " + isPlaybackAlive(state) + ", grace: " + bufferingGraceCount);
        LOG.sw("[FB] switchTimeout state=" + state
                + " started=" + playbackStarted
                + " alive=" + isPlaybackAlive(state)
                + " grace=" + bufferingGraceCount + "/" + MAX_BUFFERING_GRACE
                + " flag=" + (mVodInfo == null ? "" : mVodInfo.playFlag));
        // ① 严格口径：本轮真的出过画面 / 播放器已就绪在播 ⇒ 与 r215 之前逐字一致地放过。
        //    （这里不能用含 BUFFERING 的宽口径，否则会把「只在缓冲」也当成已成功。）
        if (isPlaybackStrictlyStarted()) {
            cancelPlayTimeout();
            hideTipOnUiThread();
            return;
        }
        // ①.5 ★ r225-C1：还没出画面，但**这一轮确实有字节进来**、且播放器仍停在 PREPARING
        //    （已拿 URL、正在取首片）⇒ 这是"慢但在连"，给一次有界宽限再等 5s。
        //    与 r218b 撤掉的两个分支的区别：这里判的是**字节增量**（可判定），不是状态（不可判定）。
        long graceBytes = xyz.doikki.videoplayer.exo.HttpSegStats.totalBytesEver() - progressGraceBaseBytes;
        if (state == VideoView.STATE_PREPARING
                && graceBytes >= PROGRESS_GRACE_BYTES
                && progressGraceCount < MAX_PROGRESS_GRACE) {
            progressGraceCount++;
            progressGraceBaseBytes += graceBytes;      // 下一轮只认新增字节
            LOG.i("echo-switchLinePlay extend(progress) " + progressGraceCount + "/" + MAX_PROGRESS_GRACE
                    + " bytes=" + (graceBytes / 1024) + "KB state=" + state);
            rearmSwitchLinePlayTimeout(PROGRESS_GRACE_MS);
            return;
        }
        // ② 还没出过画面，但播放器已经建连并在缓冲（PREPARED/BUFFERED/BUFFERING）⇒
        //    给一次有界容忍再等一轮。BUFFERING 表示「连上了但在取流」，
        //    不能等同于「这个源播不成」；但也不能无限等，见 MAX_BUFFERING_GRACE。
        if (isPlaybackAlive(state) && bufferingGraceCount < MAX_BUFFERING_GRACE) {
            bufferingGraceCount++;
            LOG.i("echo-switchLinePlay extend(buffering) " + bufferingGraceCount
                    + "/" + MAX_BUFFERING_GRACE + " state=" + state);
            rearmSwitchLinePlayTimeout(SWITCH_LINE_PLAY_TIMEOUT_MS);
            return;
        }
        // ★ r218b（方案 A）：撤掉 r218 的「PREPARING 3s 短容忍」与「dither 500ms 复查」。
        //
        //   真机 1442 日志（r218a 构建）实测：两者串联后，每次超时都是
        //   10s(到) → +3s(PREPARING) → +0.5s(dither) → 判死，共 13.5s；
        //   四次超时（ffm3u8 / gsm3u8 / 1080zyk / ukm3u8）**一次都没救下源**，
        //   净亏 7 秒。对比 1112 那次 dither 真的救下 9474ms 首帧，
        //   区别在于那一次 state 在窗口内变化过（说明源还活着），
        //   而这两次 state 从 10s 到 13s 一动不动（CDN 完全无响应）。
        //
        //   结论：这两个分支无法可靠区分「慢但在连」与「彻底不通」，
        //   只能一律延后 3.5s，属于纯亏损。按方案 A 全部撤回，
        //   恢复 r217 的「10s 到点即判」；真要容忍慢源应调 SWITCH_LINE_PLAY_TIMEOUT_MS 本身，
        //   而不是靠不可判定的中间态分支堆时间。
        // ★ r204 方案 A：起播超时按「这个站/这条线路这次没播成」处理，只换线/换源，
        //   不再先把 Exo 切到 IJK 重播同一 URL。换播放器只保留给播放器自身
        //   STATE_ERROR（errReplay → errorWithRetryOnPlayerError）。
        LOG.i("echo-switchLinePlay timeout, try next line only (policy A)");
        // ★ 与 resolveTimeout / resolveFailed / parseStall 三个入口对齐：
        //   起播超时同样是「这个站这次没播成」，不记的话 SourceQualityStore 会
        //   少掉一大半失败样本，站点质量分被系统性高估 → 切源优先挑到的仍是慢站。
        recordPlaybackFailureOnce("switchLineTimeout");
        stopParse();
        if (!tryNextLineIfEnabled()) {
            stopMusicSessionForFailedPlayback();
            setTip("播放超时", false, true);
        }
    }

    /**
     * 解析停滞兜底：页面加载完仍未探到视频地址时，不再干等 20 秒。
     *
     * <p>触发场景（实测日志）：切到某源后 {@code onPageFinished} 之后再无任何进展，
     * 既没有 m3u8 也没有错误回调，静默卡住 14 秒以上，用户只能手动切走。
     *
     * <p>本方法在宽限期到时做一次确认，只有「确实没探到地址、且还没起播」才判失败，
     * 因此不会误伤慢站点（慢站点在这段时间里通常会先探到地址）。
     */
    void handleParseStallCheck() {
        // ★ 视图已销毁 → 本检查作废。
        //   本检查是"解析停滞就换线路"的兜底，必然要重建播放器；
        //   视图没了就没有可切的线路，必须直接退出。
        //   原实现没有这个守卫，而它下面的第三个判断写成
        //   `mVideoView != null && ...` —— 于是 mVideoView == null 时**反而不返回**，
        //   null 被当成"没在播"，一路走到 tryNextLineIfEnabled → tryNextLine → play()，
        //   在已置空的 mVideoView 上取字段 → NPE（实测：解析开始约 5s 后触发，
        //   正好是 PARSE_STALL_TIMEOUT_MS，崩溃日志里它在 tryNextLine 之前最后一条）。
        if (mVideoView == null) return;
        // 已经探到可播地址 → 解析成功，本次检查作废
        //
        // ★ r218（决策 B）：探到地址 ≠ 真的能播。原实现只要 loadFoundCount>0 就无条件作废，
        //   于是「探到一堆不可播地址、始终没走到 [vod] start」时 parseStall 永久失效，
        //   只剩 10s 的 switchLinePlay 兜底（1113 日志第二轮就是这样白等 10s）。
        //   改为：从「本轮首次探到地址」起算，给 URL_FOUND_GRACE_MS 去真正 start；
        //   超时仍未 start 就照常判停滞。注意时刻只在**首次**赋值，不随每次探到刷新，
        //   否则「反复探到不可播地址」会把判定无限延后。
        if (loadFoundCount.get() > 0) {
            long nowMs = SystemClock.elapsedRealtime();
            if (urlFoundAtMs <= 0L) {
                urlFoundAtMs = nowMs;
                return;
            }
            if (nowMs - urlFoundAtMs < URL_FOUND_GRACE_MS) {
                return;
            }
            LOG.i("echo-parseStall url found but no [vod] start for "
                    + (nowMs - urlFoundAtMs) + "ms, try next line");
        }
        // 已经起播 → 正常播放中，绝不能打断
        if (isPlaybackStarted()) {
            return;
        }
        // 播放器已在加载/播放（webPlayUrl 已被本次解析写入且播放器就绪）→ 不打断
        // 注意：不能用 webPlayUrl != null 判断 —— 它可能残留上一个源的地址，
        // 会导致本检查被无脑跳过（这正是「解析停滞无人兜底」的坑）。
        if (mVideoView != null && mVideoView.getCurrentPlayState() != VideoView.STATE_IDLE
                && mVideoView.getCurrentPlayState() != VideoView.STATE_ERROR) {
            return;
        }
        LOG.i("echo-parseStall no video url after " + PARSE_STALL_TIMEOUT_MS
                + "ms, try next line");
        recordPlaybackFailureOnce("parseStall");
        stopParse();
        if (!tryNextLineIfEnabled()) {
            stopMusicSessionForFailedPlayback();
            setTip("解析超时", false, true);
        }
    }

    void stopParse() {
        mHandler.removeMessages(MSG_PARSE_TIMEOUT);
        // ★ MSG_PARSE_STALL_CHECK 同属"解析"生命周期，必须一并作废。
        //   此前只清了 MSG_PARSE_TIMEOUT，于是它成了唯一能活过 onDestroyView 的消息：
        //   视图销毁（mVideoView 置空）后仍会按时投递，在死 Fragment 上执行换线路。
        //   doParse() 里的调用顺序是 stopParse() → scheduleParseStallCheck()，不会误伤。
        mHandler.removeMessages(MSG_PARSE_STALL_CHECK);
        stopLoadWebView(false);
        OkGo.getInstance().cancelTag("play");
        OkGo.getInstance().cancelTag("json_jx");
        if (parseThreadPool != null) {
            try {
                parseThreadPool.shutdown();
                parseThreadPool = null;
            } catch (Throwable th) {
                th.printStackTrace();
            }
        }
    }

    ExecutorService parseThreadPool;

    /**
     * 安排一次「解析停滞」检查。
     *
     * <p>仅在「尚未探到可播地址」时生效；一旦解析成功、已经起播，或已进入播放，
     * 本次检查会自行作废（见 {@link #handleParseStallCheck()}），不会误伤正常播放。
     */
    private void scheduleParseStallCheck() {
        mHandler.removeMessages(MSG_PARSE_STALL_CHECK);
        mHandler.sendEmptyMessageDelayed(MSG_PARSE_STALL_CHECK, PARSE_STALL_TIMEOUT_MS);
    }

    private void doParse(ParseBean pb) {
        stopParse();
        initParseLoadFound();
        // ★ 解析停滞探测：从这里起算，PARSE_STALL_TIMEOUT_MS 内没探到可播地址就判停滞。
        //
        // 为什么挂这里而不是 onPageFinished：实测多数站点最终停在 about:blank，
        // 而 onPageFinished 里有 if(!url.equals("about:blank")) 的排除，检查压根不会被安排。
        //
        // 背景：某些站点解析页加载成功却始终找不到 m3u8，既没有成功回调、
        // 也不触发错误，只能干等 MSG_PARSE_TIMEOUT（20 秒）。
        // 实测日志：切到 zuida 后 onPageFinished 之后再无任何进展，静默卡 14 秒以上
        // （用户等不及手动切走），表现为「切源不立即成功」。
        scheduleParseStallCheck();
        if (pb.getType() == 4) {
            parseMix(pb,true);
        }
        else if (pb.getType() == 0) {
            setTip("正在嗅探播放地址", true, false);
            mHandler.removeMessages(MSG_PARSE_TIMEOUT);
            mHandler.sendEmptyMessageDelayed(MSG_PARSE_TIMEOUT, 20 * 1000);
            if(pb.getExt()!=null){
                // 解析ext
                try {
                    HashMap<String, String> reqHeaders = new HashMap<>();
                    JSONObject jsonObject = new JSONObject(pb.getExt());
                    HashMap<String, String> headerMap = getHeaders(jsonObject);
                    if (headerMap != null) {
                        for (String key : headerMap.keySet()) {
                            String headerValue = headerMap.get(key);
                            if (headerValue == null) continue;
                            if (key.equalsIgnoreCase("user-agent")) {
                                webUserAgent = headerValue.trim();
                            } else {
                                reqHeaders.put(key, headerValue);
                            }
                        }
                        if(reqHeaders.size()>0)webHeaderMap = reqHeaders;
                    }
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
            loadWebView(pb.getUrl() + webUrl);

        } else if (pb.getType() == 1) { // json 解析
            setTip("正在解析播放地址", true, false);
            // 解析ext
            HttpHeaders reqHeaders = new HttpHeaders();
            try {
                JSONObject jsonObject = new JSONObject(pb.getExt());
                HashMap<String, String> headerMap = getHeaders(jsonObject);
                if (headerMap != null) {
                    for (String key : headerMap.keySet()) {
                        reqHeaders.put(key, headerMap.get(key));
                    }
                }
            } catch (Throwable e) {
                e.printStackTrace();
            }
            OkGo.<String>get(pb.getUrl() + mController.encodeUrl(webUrl))
                    .tag("json_jx")
                    .headers(reqHeaders)
                    .execute(new AbsCallback<String>() {
                        @Override
                        public String convertResponse(okhttp3.Response response) throws Throwable {
                            if (response.body() != null) {
                                return response.body().string();
                            } else {
                                throw new IllegalStateException("网络请求错误");
                            }
                        }

                        @Override
                        public void onSuccess(Response<String> response) {
                            String json = response.body();
                            try {
                                JSONObject rs = jsonParse(webUrl, json);
                                HashMap<String, String> headers = getHeaders(rs);
                                if (rs.optInt("parse", 0) == 1) {
                                    webHeaderMap = headers;
                                    if (headers != null) {
                                        webUserAgent = getHeaderValue(headers, "user-agent");
                                        if (webUserAgent != null) webUserAgent = webUserAgent.trim();
                                    }
                                    loadWebView(DefaultConfig.checkReplaceProxy(rs.getString("url")));
                                } else {
                                    playUrl(rs.getString("url"), headers);
                                }
                            } catch (Throwable e) {
                                e.printStackTrace();
                                errorWithRetry("解析错误", false);
//                                setTip("解析错误", false, true);
                            }
                        }

                        @Override
                        public void onError(Response<String> response) {
                            super.onError(response);
                            errorWithRetry("解析错误", false);
//                            setTip("解析错误", false, true);
                        }
                    });
        } else if (pb.getType() == 2) { // json 扩展
            setTip("正在解析播放地址", true, false);
            parseThreadPool = Executors.newSingleThreadExecutor();
            LinkedHashMap<String, String> jxs = new LinkedHashMap<>();
            for (ParseBean p : ApiConfig.get().getParseBeanList()) {
                if (p.getType() == 1) {
                    jxs.put(p.getName(), p.mixUrl());
                }
            }
            parseThreadPool.execute(new Runnable() {
                @Override
                public void run() {
                    JSONObject rs = ApiConfig.get().jsonExt(pb.getUrl(), jxs, webUrl);
                    if (rs == null || !rs.has("url") || rs.optString("url").isEmpty()) {
//                        errorWithRetry("解析错误", false);
                        setTip("解析错误", false, true);
                    } else {
                        HashMap<String, String> headers = getHeaders(rs);
                        if (rs.has("jxFrom")) {
                            if(!isAdded())return;
                            requireActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Toast.makeText(mContext, "解析来自:" + rs.optString("jxFrom"), Toast.LENGTH_SHORT).show();
                                }
                            });
                        }
                        boolean parseWV = rs.optInt("parse", 0) == 1;
                        if (parseWV) {
                            String wvUrl = DefaultConfig.checkReplaceProxy(rs.optString("url", ""));
                            loadUrl(wvUrl);
                        } else {
                            playUrl(rs.optString("url", ""), headers);
                        }
                    }
                }
            });
        } else if (pb.getType() == 3) { // json 聚合
             parseMix(pb,false);
        }
    }

    private void parseMix(ParseBean pb,boolean isSuper)
    {
        setTip("正在解析播放地址", true, false);
        parseThreadPool = Executors.newSingleThreadExecutor();
        LinkedHashMap<String, HashMap<String, String>> jxs = new LinkedHashMap<>();
        LinkedHashMap<String, String> json_jxs = new LinkedHashMap<>();
        String extendName = "";
        for (ParseBean p : ApiConfig.get().getParseBeanList()) {
            HashMap<String, String> data = new HashMap<String, String>();
            data.put("url", p.getUrl());
            if (p.getUrl().equals(pb.getUrl())) {
                extendName = p.getName();
            }
            data.put("type", p.getType() + "");
            data.put("ext", p.getExt());
            jxs.put(p.getName(), data);

            if (p.getType() == 1) {
                json_jxs.put(p.getName(), p.mixUrl());
            }
        }
        String finalExtendName = extendName;
        parseThreadPool.execute(new Runnable() {
            @Override
            public void run() {
                if(isSuper){
                    //并发执行 嗅探和json
                    JSONObject rs = SuperParse.parse(jxs, parseFlag+"123", webUrl);
                    if (!rs.has("url") || rs.optString("url").isEmpty()) {
                        setTip("解析错误", false, true);
                    } else {
                        if (rs.has("parse") && rs.optInt("parse", 0) == 1) {
                            if (rs.has("ua")) {
                                webUserAgent = rs.optString("ua").trim();
                            }
                            setTip("超级解析中", true, false);

                            if(!isAdded())return;
                            requireActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    String mixParseUrl = DefaultConfig.checkReplaceProxy(rs.optString("url", ""));
                                    stopParse();
                                    mHandler.removeMessages(MSG_PARSE_TIMEOUT);
                                    mHandler.sendEmptyMessageDelayed(MSG_PARSE_TIMEOUT, 20 * 1000);
                                    loadWebView(mixParseUrl);
                                }
                            });
                            parseThreadPool.execute(new Runnable() {
                                @Override
                                public void run() {
                                    JSONObject res = SuperParse.doJsonJx(webUrl);
                                    rsJsonJX(res, true);
                                }
                            });
                        } else {
                            rsJsonJX(rs,false);
                        }
                    }
                }else {
                    JSONObject rs = ApiConfig.get().jsonExtMix(parseFlag + "111", pb.getUrl(), finalExtendName, jxs, webUrl);
                    if (rs == null || !rs.has("url") || rs.optString("url").isEmpty()) {
//                        errorWithRetry("解析错误", false);
                        setTip("解析错误", false, true);
                    } else {
                        if (rs.has("parse") && rs.optInt("parse", 0) == 1) {
                            if (rs.has("ua")) {
                                webUserAgent = rs.optString("ua").trim();
                            }
                            if(!isAdded())return;
                            requireActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    String mixParseUrl = DefaultConfig.checkReplaceProxy(rs.optString("url", ""));
                                    stopParse();
                                    setTip("正在嗅探播放地址", true, false);
                                    mHandler.removeMessages(MSG_PARSE_TIMEOUT);
                                    mHandler.sendEmptyMessageDelayed(MSG_PARSE_TIMEOUT, 20 * 1000);
                                    loadWebView(mixParseUrl);
                                }
                            });
                        } else {
                            rsJsonJX(rs,false);
                        }
                    }
                }
            }
        });
    }

    private void rsJsonJX(JSONObject rs,boolean isSuper){
        if(isSuper){
            if(rs==null || !rs.has("url"))return;
            stopLoadWebView(false);
        }
        HashMap<String, String> headers = getHeaders(rs);
        if (rs.has("jxFrom")) {
            if(!isAdded())return;
            requireActivity().runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(mContext, "解析来自:" + rs.optString("jxFrom"), Toast.LENGTH_SHORT).show();
                }
            });
        }
        playUrl(rs.optString("url", ""), headers);
    }
    public MyVideoView getPlayer() {
        return mVideoView;
    }

    public JsonObject getMediaInfo() {
        JsonObject info = new JsonObject();
        if (mVideoView == null) return info;
        try {
            int playState = mVideoView.getCurrentPlayState();
            int state;
            if (mVideoView.isPlaying()) state = 3;
            else if (playState == VideoView.STATE_BUFFERING) state = 1;
            else if (playState == VideoView.STATE_PAUSED || playState == VideoView.STATE_PREPARED
                    || playState == VideoView.STATE_BUFFERED) state = 2;
            else state = -1;
            info.addProperty("state", state);
            info.addProperty("speed", mVideoView.getSpeed());
            info.addProperty("duration", mVideoView.getDuration());
            info.addProperty("position", mVideoView.getCurrentPosition());
            info.addProperty("url", webPlayUrl == null ? "" : webPlayUrl);
            String title = "";
            String artist = "";
            String artwork = "";
            if (mVodInfo != null) {
                title = TextUtils.isEmpty(mVodInfo.name) ? "" : mVodInfo.name;
                VodInfo.VodSeries series = getCurrentSeries(mVodInfo.playFlag, mVodInfo.playIndex);
                if (series != null && !TextUtils.isEmpty(series.name)) artist = series.name;
                artwork = TextUtils.isEmpty(mVodInfo.pic) ? "" : mVodInfo.pic;
            }
            if (!TextUtils.isEmpty(playArtwork)) artwork = playArtwork;
            info.addProperty("title", title);
            info.addProperty("artist", artist);
            info.addProperty("artwork", artwork);
        } catch (Throwable th) {
            LOG.e("echo-media getMediaInfo error: " + th.getMessage());
        }
        return info;
    }

    // webview
    private XWalkView mXwalkWebView;
    private WebView mSysWebView;
    private final Map<String, Boolean> loadedUrls = new HashMap<>();
    private LinkedList<String> loadFoundVideoUrls = new LinkedList<>();
    private HashMap<String, HashMap<String, String>> loadFoundVideoUrlsHeader = new HashMap<>();
    private final AtomicInteger loadFoundCount = new AtomicInteger(0);

    void loadWebView(String url) {
        if (mSysWebView == null && mXwalkWebView == null) {
            boolean useSystemWebView = Hawk.get(HawkConfig.PARSE_WEBVIEW, true);
            if (!useSystemWebView) {
                XWalkUtils.tryUseXWalk(mContext, new XWalkUtils.XWalkState() {
                    @Override
                    public void success() {
                        initWebView(false);
                        loadUrl(url);
                    }

                    @Override
                    public void fail() {
                        Toast.makeText(mContext, "XWalkView不兼容，已替换为系统自带WebView", Toast.LENGTH_SHORT).show();
                        initWebView(true);
                        loadUrl(url);
                    }

                    @Override
                    public void ignore() {
                        Toast.makeText(mContext, "XWalkView运行组件未下载，已替换为系统自带WebView", Toast.LENGTH_SHORT).show();
                        initWebView(true);
                        loadUrl(url);
                    }
                });
            } else {
                initWebView(true);
                loadUrl(url);
            }
        } else {
            loadUrl(url);
        }
    }

    void initWebView(boolean useSystemWebView) {
        if (useSystemWebView) {
            mSysWebView = new MyWebView(mContext);
            configWebViewSys(mSysWebView);
        } else {
            mXwalkWebView = new MyXWalkView(mContext);
            configWebViewX5(mXwalkWebView);
        }
    }

    void loadUrl(String url) {
        if(!isAdded())return;
        requireActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (mXwalkWebView != null) {
                    mXwalkWebView.stopLoading();
                    if(webUserAgent != null) {
                        mXwalkWebView.getSettings().setUserAgentString(webUserAgent);
                    }
                    //mXwalkWebView.clearCache(true);
                    if(webHeaderMap != null){
                        mXwalkWebView.loadUrl(url,webHeaderMap);
                    }else {
                        mXwalkWebView.loadUrl(url);
                    }
                }
                if (mSysWebView != null) {
                    mSysWebView.stopLoading();
                    if(webUserAgent != null) {
                        mSysWebView.getSettings().setUserAgentString(webUserAgent);
                    }
                    //mSysWebView.clearCache(true);
                    if(webHeaderMap != null){
                        mSysWebView.loadUrl(url,webHeaderMap);
                    }else {
                        mSysWebView.loadUrl(url);
                    }
                }
            }
        });
    }

    void stopLoadWebView(boolean destroy) {
        if (mActivity == null) return;
        if(!isAdded())return;
        requireActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {

                if (mXwalkWebView != null) {
                    mXwalkWebView.stopLoading();
                    mXwalkWebView.loadUrl("about:blank");
                    if (destroy) {
                        // v99-r4：destroy 时把它从窗口上摘下来（configWebView* 是 addContentView
                        //         挂上去的，不移除就一直浮在所有视图之上）
                        detachWebView(mXwalkWebView);
                        mXwalkWebView.clearCache(true);
                        mXwalkWebView.removeAllViews();
                        mXwalkWebView.onDestroy();
                        mXwalkWebView = null;
                    }
                }
                if (mSysWebView != null) {
                    mSysWebView.stopLoading();
                    mSysWebView.loadUrl("about:blank");
                    if (destroy) {
                        detachWebView(mSysWebView);
                        mSysWebView.clearCache(true);
                        mSysWebView.removeAllViews();
                        mSysWebView.destroy();
                        mSysWebView = null;
                    }
                }
            }
        });
    }

    /** v99-r4：把 addContentView 挂上去的 WebView 从窗口移除（destroy 前必须先摘下来）。 */
    private void detachWebView(View webView) {
        try {
            if (webView == null) {
                return;
            }
            android.view.ViewParent p = webView.getParent();
            if (p instanceof ViewGroup) {
                ((ViewGroup) p).removeView(webView);
            }
        } catch (Throwable t) {
            LOG.e("[play] detach webview failed", t);
        }
    }

    boolean checkVideoFormat(String url) {
        try{
            if (url.contains("url=http") || url.contains(".html")) {
                return false;
            }
            if (sourceBean.getType() == 3) {
                Spider sp = ApiConfig.get().getCSP(sourceBean);
                if (sp != null && sp.manualVideoCheck()){
                    return sp.isVideoFormat(url);
                }
            }
            return VideoParseRuler.checkIsVideoForParse(webUrl, url);
        }catch (Exception e){
            return false;
        }
    }

    class MyWebView extends WebView {
        public MyWebView(@NonNull Context context) {
            super(context);
        }

        @Override
        public void setOverScrollMode(int mode) {
            super.setOverScrollMode(mode);
            if (mContext instanceof Activity)
                AutoSize.autoConvertDensityOfCustomAdapt((Activity) mContext, PlayFragment.this);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return false;
        }
    }

    class MyXWalkView extends XWalkView {
        public MyXWalkView(Context context) {
            super(context);
        }

        @Override
        public void setOverScrollMode(int mode) {
            super.setOverScrollMode(mode);
            if (mContext instanceof Activity)
                AutoSize.autoConvertDensityOfCustomAdapt((Activity) mContext, PlayFragment.this);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return false;
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configWebViewSys(WebView webView) {
        if (webView == null) {
            return;
        }
        // v99-r4：WebView 用 addContentView 挂在窗口最上层。原版在「调试模式」下故意把它
        //          放大成 800x400 方便看解析过程 —— 但 addContentView 永远在最上层，
        //          又从不移除，于是开调试模式就会在屏幕左上角出现一块
        //          「位置固定的 800x400 纯黑长方形」（viewtree 里显示为混淆类 o），
        //          盖住视频画面和控制条的时间标，切源后一直都在。
        //          解析过程本来就有日志可看，这里一律按 1x1 处理，不再遮挡画面。
        ViewGroup.LayoutParams layoutParams = new ViewGroup.LayoutParams(1, 1);
        webView.setFocusable(false);
        webView.setFocusableInTouchMode(false);
        webView.clearFocus();
        webView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        if(!isAdded())return;
        requireActivity().addContentView(webView, layoutParams);
        /* 添加webView配置 */
        final WebSettings settings = webView.getSettings();
        settings.setNeedInitialFocus(false);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccess(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setDatabaseEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptEnabled(true);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            settings.setMediaPlaybackRequiresUserGesture(false);
        }
        if (Hawk.get(HawkConfig.DEBUG_OPEN, false)) {
            settings.setBlockNetworkImage(false);
        } else {
            settings.setBlockNetworkImage(true);
        }
        settings.setUseWideViewPort(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setSupportZoom(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
//        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        /* 添加webView配置 */
        //设置编码
        settings.setDefaultTextEncodingName("utf-8");
        settings.setUserAgentString(webView.getSettings().getUserAgentString());
//         settings.setUserAgentString(ANDROID_UA);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                return false;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, JsPromptResult result) {
                return true;
            }
        });
        SysWebClient mSysWebClient = new SysWebClient();
        webView.setWebViewClient(mSysWebClient);
        webView.setBackgroundColor(Color.BLACK);
    }

    private class SysWebClient extends WebViewClient {

        @SuppressLint("WebViewClientOnReceivedSslError")
        @Override
        public void onReceivedSslError(WebView webView, SslErrorHandler sslErrorHandler, SslError sslError) {
            sslErrorHandler.proceed();
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return false;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return false;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted( view,  url, favicon);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            if(!url.equals("about:blank")){
                mController.evaluateScript(sourceBean,url,view,null);
            }
        }

        WebResourceResponse checkIsVideo(String url, HashMap<String, String> headers) {
            if (url.endsWith("/favicon.ico")) {
                if (url.startsWith("http://127.0.0.1")) {
                    return new WebResourceResponse("image/x-icon", "UTF-8", null);
                }
                return null;
            }

            boolean isFilter = VideoParseRuler.isFilter(webUrl, url);
            if (isFilter) {
                LOG.i( "shouldInterceptLoadRequest filter:" + url);
                return null;
            }

            boolean ad;
            if (!loadedUrls.containsKey(url)) {
                ad = AdBlocker.isAd(url);
                loadedUrls.put(url, ad);
            } else {
                ad = Boolean.TRUE.equals(loadedUrls.get(url));
            }

            if (!ad) {
                if (checkVideoFormat(url)) {
                    loadFoundVideoUrls.add(url);
                    loadFoundVideoUrlsHeader.put(url, headers);
                    if (loadFoundCount.incrementAndGet() == 1) {
                        stopLoadWebView(false);
                        SuperParse.stopJsonJx();
                        url = loadFoundVideoUrls.poll();
                        mHandler.removeMessages(MSG_PARSE_TIMEOUT);
                        // 已探到地址 → 撤掉解析停滞检查，避免宽限期到点误判
                        mHandler.removeMessages(MSG_PARSE_STALL_CHECK);
                        String cookie = CookieManager.getInstance().getCookie(url);
                        if(!TextUtils.isEmpty(cookie))headers.put("Cookie", " " + cookie);//携带cookie
                        playUrl(url, headers);
                    }
                }
            }

            return ad || loadFoundCount.get() > 0 ?
                    AdBlocker.createEmptyResource() :
                    null;
        }

        @Nullable
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
//            WebResourceResponse response = checkIsVideo(url, new HashMap<>());
            return null;
        }

        @Nullable
        @Override
        @TargetApi(Build.VERSION_CODES.LOLLIPOP)
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            HashMap<String, String> webHeaders = new HashMap<>();
            Map<String, String> hds = request.getRequestHeaders();
            if (hds != null && hds.keySet().size() > 0) {
                for (String k : hds.keySet()) {
                    if (k.equalsIgnoreCase("user-agent")
                            || k.equalsIgnoreCase("referer")
                            || k.equalsIgnoreCase("origin")) {
                        webHeaders.put(k," " + hds.get(k));
                    }
                }
            }
            return checkIsVideo(url, webHeaders);
        }

        @Override
        public void onLoadResource(WebView webView, String url) {
            super.onLoadResource(webView, url);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configWebViewX5(XWalkView webView) {
        if (webView == null) {
            return;
        }
        // v99-r4：与 configWebViewSys 同因 —— 调试模式下 800x400 的黑 WebView 会盖住画面
        ViewGroup.LayoutParams layoutParams = new ViewGroup.LayoutParams(1, 1);
        webView.setFocusable(false);
        webView.setFocusableInTouchMode(false);
        webView.clearFocus();
        webView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        if(!isAdded())return;
        requireActivity().addContentView(webView, layoutParams);
        /* 添加webView配置 */
        final XWalkSettings settings = webView.getSettings();
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccess(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setDatabaseEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptEnabled(true);

        if (Hawk.get(HawkConfig.DEBUG_OPEN, false)) {
            settings.setBlockNetworkImage(false);
        } else {
            settings.setBlockNetworkImage(true);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            settings.setMediaPlaybackRequiresUserGesture(false);
        }
        settings.setUseWideViewPort(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setSupportZoom(false);
//        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        // settings.setUserAgentString(ANDROID_UA);

        webView.setBackgroundColor(Color.BLACK);
        webView.setUIClient(new XWalkUIClient(webView) {
            @Override
            public boolean onConsoleMessage(XWalkView view, String message, int lineNumber, String sourceId, ConsoleMessageType messageType) {
                return false;
            }

            @Override
            public boolean onJsAlert(XWalkView view, String url, String message, XWalkJavascriptResult result) {
                return true;
            }

            @Override
            public boolean onJsConfirm(XWalkView view, String url, String message, XWalkJavascriptResult result) {
                return true;
            }

            @Override
            public boolean onJsPrompt(XWalkView view, String url, String message, String defaultValue, XWalkJavascriptResult result) {
                return true;
            }
        });
        XWalkWebClient mX5WebClient = new XWalkWebClient(webView);
        webView.setResourceClient(mX5WebClient);
    }

    private class XWalkWebClient extends XWalkResourceClient {
        public XWalkWebClient(XWalkView view) {
            super(view);
        }

        @Override
        public void onDocumentLoadedInFrame(XWalkView view, long frameId) {
            super.onDocumentLoadedInFrame(view, frameId);
        }

        @Override
        public void onLoadStarted(XWalkView view, String url) {
            super.onLoadStarted(view, url);
        }

        @Override
        public void onLoadFinished(XWalkView view, String url) {
            super.onLoadFinished(view, url);
            if(!url.equals("about:blank")){
                mController.evaluateScript(sourceBean,url,null,view);
            }
        }

        @Override
        public void onProgressChanged(XWalkView view, int progressInPercent) {
            super.onProgressChanged(view, progressInPercent);
        }

        @Override
        public XWalkWebResourceResponse shouldInterceptLoadRequest(XWalkView view, XWalkWebResourceRequest request) {
            String url = request.getUrl().toString();
            // suppress favicon requests as we don't display them anywhere
            if (url.endsWith("/favicon.ico")) {
                if (url.startsWith("http://127.0.0.1")) {
                    return createXWalkWebResourceResponse("image/x-icon", "UTF-8", null);
                }
                return null;
            }

            boolean isFilter = VideoParseRuler.isFilter(webUrl, url);
            if (isFilter) {
                LOG.i( "shouldInterceptLoadRequest filter:" + url);
                return null;
            }

            boolean ad;
            if (!loadedUrls.containsKey(url)) {
                ad = AdBlocker.isAd(url);
                loadedUrls.put(url, ad);
            } else {
                ad = Boolean.TRUE.equals(loadedUrls.get(url));
            }
            if (!ad ) {
                if (checkVideoFormat(url)) {
                    HashMap<String, String> webHeaders = new HashMap<>();
                    Map<String, String> hds = request.getRequestHeaders();
                    if (hds != null && hds.keySet().size() > 0) {
                        for (String k : hds.keySet()) {
                            if (k.equalsIgnoreCase("user-agent")
                                    || k.equalsIgnoreCase("referer")
                                    || k.equalsIgnoreCase("origin")) {
                                webHeaders.put(k," " + hds.get(k));
                            }
                        }
                    }
                    loadFoundVideoUrls.add(url);
                    loadFoundVideoUrlsHeader.put(url, webHeaders);
                    if (loadFoundCount.incrementAndGet() == 1) {
                        stopLoadWebView(false);
                        SuperParse.stopJsonJx();
                        mHandler.removeMessages(MSG_PARSE_TIMEOUT);
                        // 已探到地址 → 撤掉解析停滞检查，避免宽限期到点误判
                        mHandler.removeMessages(MSG_PARSE_STALL_CHECK);
                        url = loadFoundVideoUrls.poll();
                        String cookie = CookieManager.getInstance().getCookie(url);
                        if(!TextUtils.isEmpty(cookie))webHeaders.put("Cookie", " " + cookie);//携带cookie
                        playUrl(url, webHeaders);
                    }
                }
            }
            return ad || loadFoundCount.get() > 0 ?
                    createXWalkWebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream("".getBytes())) :
                    null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(XWalkView view, String s) {
            return false;
        }

        @Override
        public void onReceivedSslError(XWalkView view, ValueCallback<Boolean> callback, SslError error) {
            callback.onReceiveValue(true);
        }
    }

}
