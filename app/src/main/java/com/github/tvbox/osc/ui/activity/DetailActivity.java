package com.github.tvbox.osc.ui.activity;

import android.annotation.SuppressLint;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Html;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.KeyEvent;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.content.ClipboardManager;
import android.content.ClipData;

import androidx.fragment.app.FragmentContainerView;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearSmoothScroller;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cache.CacheManager;
import com.github.tvbox.osc.cache.RoomDataManger;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.ui.adapter.SeriesAdapter;
import com.github.tvbox.osc.ui.adapter.SeriesFlagAdapter;
import com.github.tvbox.osc.ui.dialog.DescDialog;
import com.github.tvbox.osc.ui.dialog.QuickSearchDialog;
import com.github.tvbox.osc.ui.fragment.PlayFragment;
import com.github.tvbox.osc.util.DefaultConfig;
import com.github.tvbox.osc.util.EpisodeDict;
import com.github.tvbox.osc.util.EpisodeMatchCore;
import com.github.tvbox.osc.util.EpisodeNameMatcher;
import com.github.tvbox.osc.util.EpisodeOnlineResolver;
import com.github.tvbox.osc.util.EpisodeResolveInitializer;
import com.github.tvbox.osc.util.FastClickCheckUtil;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.HistoryHelper;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.NetEventListener;
import com.github.tvbox.osc.util.OkGoHelper;
import com.github.tvbox.osc.util.SearchHelper;
import com.github.tvbox.osc.util.FilmIdentity;
import com.github.tvbox.osc.util.ShowTitleKey;
import com.github.tvbox.osc.util.SourceQualityStore;
import com.github.tvbox.osc.util.SubtitleHelper;
import com.github.tvbox.osc.util.SwitchBudget;
import com.github.tvbox.osc.viewmodel.SearchSession;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.lzy.okgo.OkGo;
import com.orhanobut.hawk.Hawk;
import com.owen.tvrecyclerview.widget.TvRecyclerView;
import com.owen.tvrecyclerview.widget.V7GridLayoutManager;
import com.owen.tvrecyclerview.widget.V7LinearLayoutManager;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import me.jessyan.autosize.utils.AutoSizeUtils;

import android.graphics.Paint;

import com.github.tvbox.osc.cache.PlayProgressManager;

import java.util.Collections;
import java.util.Comparator;

/**
 * @author pj567
 * @date :2020/12/22
 * @description:
 */

public class DetailActivity extends BaseActivity {
    private static final String STATE_FULL_WINDOWS = "detail_full_windows";
    /** r156：片名尾部年份后缀（九门(2023) / 九门（2023） / 九门2023），仅用于电影片名比较前剥离。 */
    private static final java.util.regex.Pattern YEAR_SUFFIX =
            java.util.regex.Pattern.compile("[（(]?(?:19|20)[0-9]{2}[)）]?$");
    private static final String DETAIL_FALLBACK_SEARCH_TAG = "detail_fallback_search";
    /**
     * ★ v99-r57：后台（静默预热 / 主搜索超时移交的剩余源）专用请求 tag。
     *
     * <p>必须与 {@link #DETAIL_FALLBACK_SEARCH_TAG} 分开：主搜索收尾会
     * {@code cancelTag(DETAIL_FALLBACK_SEARCH_TAG)}，同 tag 的后台请求会被一起取消。</p>
     */
    // ★ P2-4：EXTRA_DETAIL_FALLBACK_CANDIDATES 已删除。旧的「候选快照」Intent 通道
    //   （限 20 条、严格 Equals 匹配、序列化后可能超 Binder 1MB）已被下方标题路径取代，
    //   是后者的真子集，故读写两侧一并移除，彻底消除 TransactionTooLargeException 风险面。
    /**
     * 候选池读取键（标题）。
     *
     * <p>取代了旧的「候选快照」通道：旧通道传的是「点击搜索结果那一刻的快照」，
     * 而聚合搜索当时仍在分批跑，快照必然残缺，表现为「切源只有两三个站，
     * 返回一趟再进才变多」。</p>
     *
     * <p>现在只传一个标题，详情页凭它去
     * {@code SourceViewModel.getSearchSession()} 的候选池读取<b>当前最新</b>集合。
     * 池子由搜索会话单一持有、边搜边补，因此进详情页时看到的就是完整候选，
     * 且后续新增的也会自然可见。</p>
     */
    public static final String EXTRA_DETAIL_FALLBACK_TITLE = "detailFallbackTitle";
    /**
     * 全网搜索时的<b>并发上限</b>（滑动窗口大小），不再是"每批固定发这么多个"。
     *
     * <p><b>历史包袱</b>：原实现是"凑满 20 个发一批，等这批全部回来或超时才发下一批"。
     * 实测日志（09:02:08 → 09:02:16）显示第 1、2 批各耗满 3.5s —— 批次要等<b>最慢</b>的
     * 那个源，哪怕同批 19 个源 243ms 就失败了也照样干等 3.5s。结果是：40 个源花了 7s 才
     * 试完，第一个命中要到第 3 批，进入详情页后<b>空白 8.1s</b> 才有内容。</p>
     *
     * <p><b>现在</b>：改为固定并发上限的滑动窗口 —— 只要有源返回（成功/失败/超时）腾出名额，
     * 立刻补发列表里的下一个源。于是：
     * <ul>
     *   <li>不再为最慢的源陪跑，快源能持续把列表往前推；</li>
     *   <li>所有源的总发完时间 ≈ ⌈列表长度 ÷ 并发⌉ × 平均单源耗时，而不是"批次数 × 3.5s"。</li>
     * </ul>
     * 上限取 20：与上一版（锁步分批时的批大小）<b>完全相同</b>，也就是这台设备与网络
     * 已经跑通过的并发量，不引入新的带宽风险；变快的部分全部来自「不再等最慢的源」。</p>
     */
    private static final int DETAIL_FALLBACK_MAX_SEARCH = 20;
    /*
     * ★ r218b：r218 曾在这里加过 POOL_SWITCH_BOOST_MS（切源提档 5s 后回落）与配套 Runnable。
     * 真机 1442 日志证明它从未生效（boost-timeout 0 次），原因见
     * detailFallbackPoolConcurrency 字段上的注释 —— 已被 resetDetailFallbackKeepCache()
     * 与 finishDetailFallbackSearchOnTimeout() 抢先降档，属死代码，已整体删除。
     */
    private static final long DETAIL_FALLBACK_SEARCH_TIMEOUT_MS = SwitchBudget.SEARCH_TIMEOUT_MS;
    /**
     * ★ v99-r57：正在加载候选详情（{@code detailFallbackLoadingCandidate}）时的补位并发上限。
     *
     * <p><b>为什么必须有这一档</b>：改动前 {@link #scheduleDetailFallbackSearch()} 开头是
     * {@code if (detailFallbackLoadingCandidate) return;} —— 加载详情期间<b>一律不补位</b>，
     * 且没有重试。真机实测（2026-10-25 04:10，冷启动）101 个源只发出 25 个就永久停摆：
     * <pre>
     * 04:10:12.553  dispatch n=20
     * 04:10:12.744~13.190  dispatch n=1 ×5        （累计 25）
     * 04:10:13.224  loadDetail -> api_23           ← 进入 loadingCandidate
     * 04:10:15~38   pick ×8（2 个站来回）           ← 期间 dispatch 0 次
     * </pre>
     * 于是候选池被锁死在 2，用户只能在这 2 个站之间打转。</p>
     *
     * <p><b>取值 8 的依据</b>（设备：小米盒子3增强版，无有线网口、纯 802.11ac 2×2）：
     * 加载窗口实测约 2.4s（loadDetail 04:10:13.224 → pick 04:10:15.644），
     * 该窗口内并发 8 可问约 {@code 2.4s ÷ 0.8s(中位) × 8 ≈ 24} 个源（改前是 <b>0</b>）。
     * 8 = 空闲 20 的 40%，对 WiFi 与主线程回调频率的压力均可控；窗口一过即回到 20。</p>
     */
    private static final int DETAIL_FALLBACK_MAX_SEARCH_BUSY = 8;
    /**
     * ★ v99-r57：忙时被挡下的补位，延迟这么久后重试一次。
     *
     * <p>保证「没问过的源最终一定会被问到」—— 补位不再依赖"结果回调恰好落在空闲时刻"
     * 这种运气（第二次能发 65 个只是碰巧，不是设计）。</p>
     */
    private static final long DETAIL_FALLBACK_BUSY_REFILL_DELAY_MS = SwitchBudget.BUSY_REFILL_DELAY_MS;
    /**
     * ★ v99-r58：攒池引擎的<b>后台并发档</b>（取代原 {@code DETAIL_FALLBACK_PREHEAT_MAX_SEARCH}）。
     *
     * <p>r58 把「切源主搜索」与「静默预热」合并成一条常驻队列，唯一的变量就是并发档位。
     * 后台档 5 是与<b>前台播放</b>并存的那档：请求都是一次性小报文，但并发太高仍会与视频流
     * 抢 WiFi（设备：小米盒子3增强版，纯 802.11ac 2×2，无有线口），故维持原预热的值 5。</p>
     */
    private static final int DETAIL_FALLBACK_POOL_CONC_BACKGROUND = 5;
    /**
     * ★ v66：攒池启动延迟（详情加载成功后）。
     *
     * <p>错开「起播高峰」：详情返回 → 解析 → 拉流起播的前 1.5 秒是带宽最紧的
     * 窗口，此刻扎进去会拖慢首帧。等首帧出来、播放进入稳态再慢慢补，
     * 用户点切源时池子通常已经攒了一部分。</p>
     */
    private static final long DETAIL_FALLBACK_PREHEAT_DELAY_MS = SwitchBudget.PREHEAT_DELAY_MS;
    /**
     * ★ v99-r58：攒池任务的<b>兜底硬闸</b>（取代原 {@code DETAIL_FALLBACK_PREHEAT_TIMEOUT_MS}）。
     *
     * <p>攒池是尽力而为的后台优化，不能无限期挂着：到点还没问完就停止派发、掐断在途，
     * 已收回来的候选照常入池。退出详情页（彻底复位）仍会立刻掐断，不会在后台空跑。</p>
     *
     * <p><b>取值 120s（用户拍板）</b>。真机实测（2026-10-25 05:23，101 个源，并发 5）：
     * 20s 只问到 28/101，反推平均单源占用 {@code 5 × 20s ÷ 28 ≈ 3.6s}，
     * 走完 101 个源需要 {@code 101 ÷ 5 × 3.6 ≈ 73s}。取 120s 是为了覆盖更差的网络，
     * 正常情况下由队列跑空自然收尾，硬闸只是异常慢网的保险。</p>
     */
    private static final long DETAIL_FALLBACK_POOL_FILL_TIMEOUT_MS = SwitchBudget.POOL_FILL_TIMEOUT_MS;
    /**
     * ★ v99-r58：单部影片候选池的<b>条数软上限</b>（用户拍板 40）。
     *
     * <p><b>为什么必须加上限</b>：r58 让池子趋向"问满全部源"，热门片可能攒到五六十条。
     * 落盘是精简三元组（约 40 字节/条）尚可控，但
     * {@link #detailFallbackCache} 里存的是完整 {@code Movie.Video}，且
     * {@link #FALLBACK_CACHE_MAX_ENTRIES}(40) 是<b>部数</b>上限 —— 两者相乘才决定真实占用。
     * 取 40：一圈切源根本用不到这么多站（超过 40 说明该片到处都有，多存无益），
     * 超出部分按 {@link #detailFallbackSourceScore} 从低到高剔除。</p>
     */
    private static final int DETAIL_FALLBACK_POOL_MAX_CANDIDATES = 40;
    /**
     * 「提前消费」等待窗口：第一个候选进缓存后等这么久就立刻放起来。
     *
     * <p><b>这是空白期的真正主因</b>。原流程规定：搜索阶段（collecting）只负责把候选池灌满，
     * <b>第一个候选要等搜索阶段结束才被消费</b>。而搜索阶段只有两条结束路径：
     * <ol>
     *   <li>全部源发完（旧实现 = 5 批 × 3.5s ≈ 17.5s）；</li>
     *   <li>{@link #DETAIL_FALLBACK_SEARCH_TIMEOUT_MS} 全局超时（8s）。</li>
     * </ol>
     * 实测日志里 {@code pollPick}（第一个候选被选中的那一刻）发生在 startSearch 之后
     * <b>8.1s</b> —— 正好是第 2 条路径，也就是"干等了 8 秒全局超时"。这 8 秒就是用户看到的
     * "只有背景"，和源快慢基本无关。</p>
     *
     * <p>现在：第一个候选落进缓存后再等 1.2s（让另外几个快源也落地，
     * 便于 {@code pollNextCycledSource()} 按质量挑，而不是闭眼拿第一个回来的），
     * 就提前放起来。搜索阶段在后台继续跑，照样把整圈缓存补满 —— 两者互不冲突。</p>
     */
    private static final long DETAIL_FALLBACK_FIRST_CONSUME_DELAY_MS = SwitchBudget.FIRST_CONSUME_DELAY_MS;
    private static final long DETAIL_FALLBACK_DETAIL_TIMEOUT_MS = SwitchBudget.DETAIL_TIMEOUT_MS;
    /**
     * r209：切源相位「停摆」看门狗窗口。
     *
     * <p>实测（星际穿越 11-11 18:35 日志）：候选轮转途中 {@code resetDetailFallback(true)} 把
     * {@code detailFallbackActive} 清成 false，随后 {@code loadDetail} 既不挂单候选超时、
     * 又以 fallback=false 命中详情内存缓存，缓存响应被观察者静默丢弃 ——
     * 状态机停在 {@code detailFallbackLoadingCandidate=true} + phase=MATCHING，
     * 没有任何超时接管，「播放地址：获取中…」一直不收敛（41.9s 直到用户退出）。</p>
     *
     * <p>这里按「最后一次进展」计时：只要超过该窗口既没有新候选、也没有详情回调，
     * 就认定停摆，强制自愈并走超时续切，保证「获取中」一定会收敛。</p>
     */
    private static final long DETAIL_FALLBACK_STALL_MS = 12_000L;
    // ★ r203：首屏详情看门狗。首次进入详情页时若 5s 内没有任何详情返回，换新连接重发一次；
    //   再过 5s 仍无 → 转入切源搜索。详情只是小段文本，单次预算 5s、合计 10s
    //   （与视频起播的大数据量预算区分开）。用于兜住「请求永不回调」导致的无限 loading。
    private static final long DETAIL_FIRST_LOAD_TIMEOUT_MS = 5_000L;
    /**
     * r212：慢建连判定阈值。建连（DNS 之后 TCP+TLS）超过它就认为「预算被建连吃掉」，
     * 给首屏补足等额预算。
     *
     * <p>取 1.5s 的依据：22:18 日志里正常源建连 0.3–0.5s，出问题的两个 Cloudflare 采集站
     * 是 2.2s / 3.0s（TLS 单项 1.8–2.0s），中间有明显空档。</p>
     */
    private static final long DETAIL_SLOW_CONNECT_MS = 1_500L;
    /** r212：慢建连补足额上限。防止极慢建连把首屏拖成十几秒。 */
    private static final long DETAIL_SLOW_CONNECT_GRANT_MAX_MS = 4_000L;
    /**
     * r212：首屏预算的<b>绝对</b>天花板（从进页起算）。
     *
     * <p>补足只发生在「慢建连」时，而重试会重新挂一次 5s 预算。若两轮都碰上慢建连，
     * 不设顶最长会到 ~14.5s。取 14s 兜住：既容纳「一次 5s + 一次补足 + 一次 5s 重试」，
     * 又保证死在死源上也不至于无限等下去。</p>
     */
    private static final long DETAIL_FIRST_LOAD_TOTAL_MAX_MS = 14_000L;
    /**
     * r212：换新连接重试前的等待。
     *
     * <p>{@code cancel()} 之后 socket 关闭是异步的；不等这一拍就发新请求，
     * 新连接可能仍走旧 socket 或干脆复用同一条 h2 连接。150ms 只占首屏预算的一小部分，
     * 且已计入预算（见 {@link #retryDetailWithFreshConnection}）。</p>
     */
    private static final long DETAIL_FRESH_CONN_DELAY_MS = 150L;
    // ===== 方案A：探路请求 =====
    private static final String DETAIL_FALLBACK_PROBE_TAG = "detail_fallback_probe";
    private static final long DETAIL_FALLBACK_PROBE_TIMEOUT_MS = SwitchBudget.PROBE_TIMEOUT_MS;
    // ===== 方案B：按源超时（替代 8s 全局超时）=====
    private static final long DETAIL_FALLBACK_SOURCE_TIMEOUT_MS = SwitchBudget.SOURCE_TIMEOUT_MS;

    /**
     * 一次切源里，因「候选不可用」而<b>自动续切</b>的次数上限。
     *
     * <p>续切触发点有三：详情为空、详情无剧集、详情超时。网络差时（DNS 失败、
     * 整片站点不可达）这三个条件会连续成立，状态机于是一路往下试，
     * 表现为用户点一次切源却「连跳好几个站」，且期间无法中断。</p>
     *
     * <p>达到上限即停止并保留当前画面，由用户决定是否再点一次——
     * 连跳十几个站对用户毫无价值，只会让人以为应用失控。</p>
     */
    private static final int DETAIL_FALLBACK_MAX_FAILOVER = SwitchBudget.MAX_FAILOVER;
    // ===== 方案D：缓存持久化 =====
    // 抽出去是为了让 RoomDataManger（删除历史连带清池）能直接依赖仓储层，
    // 而不是反向依赖 UI 层的 Activity。
    /**
     * 候选池最多保留多少部片。
     *
     * <p>每部片一个 Hawk key，若只靠 24h TTL 被动清理，看过的片子多了就会在
     * Hawk（SharedPreferences）里堆出成百上千条 key，读写都变慢。这里按写入
     * 顺序保留最近这么多部，超出即删最旧的。</p>
     */
    private static final int FALLBACK_CACHE_MAX_ENTRIES = 40;
    // ===== 方案E：站点命中率统计 =====
    // 已统一到 SourceQualityStore（key 前缀 fb_stat_，6 字段格式），与搜索页/播放页共用。
    // 不再在本类里维护自有前缀，避免两套格式互相覆盖。
    private LinearLayout llLayout;
    private FragmentContainerView llPlayerFragmentContainer;
    private View llPlayerFragmentContainerBlock;
    private View llPlayerPlace;
    private PlayFragment playFragment = null;
    /**
     * r211：本页持有的起播保护窗标记。
     *
     * <p>保护窗是进程级单例，而「jumpToPlay」这个 reason 每个详情页都一样，
     * 光靠 reason 无法在 onDestroy 时区分「这个窗口是我开的」还是「已被下一个页面接管」。
     * 用 Activity 实例级唯一标记做持有者，销毁时只关自己那一份。</p>
     */
    private final String startupGuardOwner = "detail@" + Integer.toHexString(System.identityHashCode(this));
    private View thumbContainer;
    private ImageView ivThumb;
    private TextView tvName;
    private TextView tvYear;
    private TextView tvSite;
    private TextView tvArea;
    private TextView tvLang;
    private TextView tvType;
    private TextView tvActor;
    private TextView tvDirector;
    private TextView tvPlayUrl;
    private TextView tvDes;
    private TextView tvPlay;
//    private TextView tvSort;
    private TextView tvDesc;
    private TextView tvSeriesSort;
    private TextView tvQuickSearch;
    private TextView tvChangeSource;
    private TextView tvCollect;
    /**
     * 当前详情页是否为「索引源」（只提供影片资料、不提供任何播放线路的源，例如豆瓣影视库）。
     *
     * <p>由 spider 在 {@code detailContent} 里以 {@code action=indexOnly} 自报，见
     * {@link #applyIndexOnlyUi(boolean)}。为 false 时下面所有新增逻辑一律不生效，
     * 行为与本补丁之前逐字节一致。
     */
    private boolean indexOnlyDetail = false;
    /** 剧集区空占位里的提示文案控件；索引源下改写成「点搜索片源」。 */
    private TextView tvEmptyPlaylistTip;
    /** 「正在切换片源…」提示最长驻留时长；超时自动关闭，避免候选源全挂时弹窗永久残留。 */
    private static final long SWITCHING_SOURCE_TOAST_TIMEOUT_MS = 8000L;
    /** 切源进行中的提示弹窗实例（同一会话内复用，避免连点堆叠）。 */
    private Toast switchingSourceToast = null;
    private final Runnable hideSwitchingSourceToast = new Runnable() {
        @Override
        public void run() {
            dismissSwitchingSourceToast();
        }
    };
    private TvRecyclerView mGridViewFlag;
    private TvRecyclerView mGridViewQuality;
    private TvRecyclerView mGridView;
    private TvRecyclerView mSeriesGroupView;
    private LinearLayout mEmptyPlayList;
    private LinearLayout tvSeriesGroup;
    private SourceViewModel sourceViewModel;
    private Movie.Video mVideo;
    private VodInfo vodInfo;
    private SeriesFlagAdapter seriesFlagAdapter;
    private BaseQuickAdapter<String, BaseViewHolder> qualityAdapter;
    private BaseQuickAdapter<String, BaseViewHolder> seriesGroupAdapter;
    private SeriesAdapter seriesAdapter;
    public String vodId;
    public String sourceKey;
    public String firstsourceKey;
    private boolean fromCollect;
    boolean seriesSelect = false;
    private View seriesFlagFocus = null;
    private boolean isReverse;
    private String preFlag="";
    private VodInfo.VodSeries routeSwitchSeries;
    private boolean firstReverse;
    private V7GridLayoutManager mGridViewLayoutMgr = null;
    private HashMap<String, String> mCheckSources = null;
    private final ArrayList<String> seriesGroupOptions = new ArrayList<>();
    private final ArrayList<String> qualityOptions = new ArrayList<>();
    private View currentSeriesGroupView;
    private int selectedSeriesGroupPosition;
    private int GroupCount;
    private int qualityPosition;
    boolean showPreview = Hawk.get(HawkConfig.SHOW_PREVIEW, true);; // true 开启 false 关闭

    private LinearSmoothScroller smoothScroller;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (savedInstanceState != null) {
            fullWindows = savedInstanceState.getBoolean(STATE_FULL_WINDOWS, false);
        }
        // ★ r163：super.onCreate 内部会 setContentView(activity_detail)（BaseActivity.onCreate），
        //   这是"进详情 2.6s"空档的第一嫌疑段；与 init() 分段计时一起定位到底是布局还是初始化。
        com.github.tvbox.osc.util.PerfTrace.begin("detail.superOnCreate_incl_setContentView");
        super.onCreate(savedInstanceState);
        com.github.tvbox.osc.util.PerfTrace.end("detail.superOnCreate_incl_setContentView");
    }

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_detail;
    }

    @Override
    protected void init() {
        EventBus.getDefault().register(this);
        // r212：建连耗时监听必须在 initData()（发首屏详情请求）之前注册，
        //   否则第一次首屏的 connectEnd 会漏掉。注销见 onDestroy。
        NetEventListener.setConnectCostListener(detailConnectCostListener);
        com.github.tvbox.osc.util.PerfTrace.begin("detail.initView");
        initView();
        com.github.tvbox.osc.util.PerfTrace.end("detail.initView");
        com.github.tvbox.osc.util.PerfTrace.begin("detail.initViewModel");
        initViewModel();
        com.github.tvbox.osc.util.PerfTrace.end("detail.initViewModel");
        com.github.tvbox.osc.util.PerfTrace.begin("detail.initData");
        initData();
        com.github.tvbox.osc.util.PerfTrace.end("detail.initData");
    }

    private void initView() {
        llLayout = findViewById(R.id.llLayout);
        llPlayerPlace = findViewById(R.id.previewPlayerPlace);
        llPlayerFragmentContainer = findViewById(R.id.previewPlayer);
        llPlayerFragmentContainerBlock = findViewById(R.id.previewPlayerBlock);
        applyPreviewRoundCorners();
        thumbContainer = findViewById(R.id.thumbContainer);
        ivThumb = findViewById(R.id.ivThumb);
        applyThumbPreviewStyle();
        tvName = findViewById(R.id.tvName);
        tvYear = findViewById(R.id.tvYear);
        tvSite = findViewById(R.id.tvSite);
        tvArea = findViewById(R.id.tvArea);
        tvLang = findViewById(R.id.tvLang);
        tvType = findViewById(R.id.tvType);
        tvActor = findViewById(R.id.tvActor);
        tvDirector = findViewById(R.id.tvDirector);
        tvPlayUrl = findViewById(R.id.tvPlayUrl);
        tvDes = findViewById(R.id.tvDes);
        tvPlay = findViewById(R.id.tvPlay);
//        tvSort = findViewById(R.id.tvSort);
        tvDesc = findViewById(R.id.tvDesc);
        tvSeriesSort = findViewById(R.id.mSeriesSortTv);
        tvCollect = findViewById(R.id.tvCollect);
        tvQuickSearch = findViewById(R.id.tvQuickSearch);
        tvChangeSource = findViewById(R.id.tvChangeSource);
        mEmptyPlayList = findViewById(R.id.mEmptyPlaylist);
        tvEmptyPlaylistTip = findViewById(R.id.tvEmptyPlaylistTip);
        mGridView = findViewById(R.id.mGridView);
        mGridView.setHasFixedSize(false);
        this.mGridViewLayoutMgr = new V7GridLayoutManager(this.mContext, 6);
        mGridView.setLayoutManager(this.mGridViewLayoutMgr);
//        mGridView.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));

        smoothScroller = new LinearSmoothScroller(mContext) {
            @Override
            protected float calculateSpeedPerPixel(DisplayMetrics displayMetrics) {
                return 100f / displayMetrics.densityDpi;
            }
            @Override
            public PointF computeScrollVectorForPosition(int targetPosition) {
                return mGridViewLayoutMgr.computeScrollVectorForPosition(targetPosition);
            }
        };

        seriesAdapter = new SeriesAdapter(this.mGridViewLayoutMgr);
        mGridView.setAdapter(seriesAdapter);
        mGridViewFlag = findViewById(R.id.mGridViewFlag);
        mGridViewFlag.setHasFixedSize(true);
        mGridViewFlag.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));
        seriesFlagAdapter = new SeriesFlagAdapter();
        mGridViewFlag.setAdapter(seriesFlagAdapter);
        mGridViewQuality = findViewById(R.id.mGridViewQuality);
        mGridViewQuality.setHasFixedSize(true);
        mGridViewQuality.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));
        qualityAdapter = new BaseQuickAdapter<String, BaseViewHolder>(R.layout.item_series_flag, qualityOptions) {
            @Override
            protected void convert(BaseViewHolder helper, String item) {
                helper.setText(R.id.tvSeriesFlag, item);
                helper.getView(R.id.tvSeriesFlagSelect).setVisibility(helper.getLayoutPosition() == qualityPosition ? View.VISIBLE : View.GONE);
                helper.itemView.setNextFocusUpId(tvSeriesGroup.getVisibility() == View.VISIBLE ? R.id.mSeriesSortTv : R.id.mGridViewFlag);
                helper.itemView.setNextFocusDownId(R.id.mGridView);
            }
        };
        mGridViewQuality.setAdapter(qualityAdapter);
        mGridViewQuality.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {
                if (playFragment == null) return;
                if (position == qualityPosition) {
                    if (showPreview && !fullWindows && playFragment.getPlayer().isPlaying()) enterFullPreview();
                    return;
                }
                if (playFragment.selectQuality(position)) {
                    qualityPosition = position;
                    qualityAdapter.notifyDataSetChanged();
                }
            }
        });
        isReverse = false;
        firstReverse = false;
        preFlag = "";
        if (showPreview) {
            // ★ r163：不再在 onCreate 内同步创建预览 PlayFragment。ensurePlayFragment() 用的
            //   commitNowAllowingStateLoss() 会同步执行 Fragment 生命周期、内联 inflate 播放器布局，
            //   是进详情首帧前的关键阻塞。改为由 jumpToPlay() 按需创建，并在详情页首帧之后再触发。
            tvPlay.setText("全屏");
        }
        llPlayerFragmentContainerBlock.setFocusable(showPreview);

        mSeriesGroupView = findViewById(R.id.mSeriesGroupView);
        tvSeriesGroup = findViewById(R.id.mSeriesGroupTv);
        mSeriesGroupView.setHasFixedSize(true);
        mSeriesGroupView.setLayoutManager(new V7LinearLayoutManager(this.mContext, 0, false));
        seriesGroupAdapter = new BaseQuickAdapter<String, BaseViewHolder>(R.layout.item_series_flag, seriesGroupOptions) {
            @Override
            protected void convert(BaseViewHolder helper, String item) {
                TextView tvSeries = helper.getView(R.id.tvSeriesFlag);
                tvSeries.setText(item);
                helper.getView(R.id.tvSeriesFlagSelect).setVisibility(helper.getLayoutPosition() == selectedSeriesGroupPosition ? View.VISIBLE : View.GONE);
                helper.itemView.setNextFocusUpId(R.id.mGridViewFlag);
                if (helper.getLayoutPosition() == getData().size() - 1) {
                    helper.itemView.setId(View.generateViewId());
                    helper.itemView.setNextFocusRightId(helper.itemView.getId());
                }else {
                    helper.itemView.setNextFocusRightId(View.NO_ID);
                }
            }
        };
        mSeriesGroupView.setAdapter(seriesGroupAdapter);

        llPlayerFragmentContainerBlock.setOnClickListener(v -> {
            enterFullPreview();
            if (firstReverse) {
                // ★ r215：已经在播/已在缓冲时不要再 jumpToPlay()。
                //   那条路径会 setData() → play(false)，把整轮播放推倒重来，
                //   表现就是「刚进全屏立刻黑屏 loading，过一会才重新开播」。
                //   firstReverse 只在点过「倒序」后置真且只消费一次，所以这是低频路径。
                if (!isPlayFragmentAlive()) {
                    LOG.sw("[FB] jumpToPlay trigger=firstReverseBlock playing=false");
                    jumpToPlay();
                } else {
                    LOG.sw("[FB] skip jumpToPlay trigger=firstReverseBlock playing=true");
                }
                firstReverse=false;
            }
        });

        tvPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                // ★ 索引源没有播放线路：「立即播放」在这里的含义是"我要马上看"，
                //   即去全网自动找一个能播的站跳过去（走切源流程；到目标站后由用户起播）。
                //   不能落到下面的 jumpToPlay()：它剧集列表为空会静默 return，
                //   而 showPreview 为真时还会先 enterFullPreview() 进一个空播放器黑屏。
                if (indexOnlyDetail) {
                    LOG.sw("[IDX] 立即播放 -> 切源 key=" + sourceKey + " id=" + vodId);
                    startDetailFallbackFromMenu();
                    return;
                }
                if (showPreview) {
                    enterFullPreview();
                    if(firstReverse){
                        // ★ r215：同上 —— 已在播就不要重设数据重播。
                        if (!isPlayFragmentAlive()) {
                            LOG.sw("[FB] jumpToPlay trigger=firstReversePlay playing=false");
                            jumpToPlay();
                        } else {
                            LOG.sw("[FB] skip jumpToPlay trigger=firstReversePlay playing=true");
                        }
                        firstReverse=false;
                    }
                } else {
                    // ★ r239：关闭预览（showPreview=false）时，点「全屏」原先是**无条件** jumpToPlay()，
                    //   而 jumpToPlay() 会 setData() → play(false)，把正在播的这一轮推倒重来。
                    //   用户现象：「视频正常起播后点全屏，打断播放、重新切源（黑屏 loading 后再开播）」。
                    //   这里与 r215 的 firstReverse 分支保持一致：已有活跃播放会话时，
                    //   只切全屏布局（enterFullPreview），不重设数据。
                    if (isPlayFragmentAlive()) {
                        LOG.sw("[FB] skip jumpToPlay trigger=tvPlay playing=true full=" + fullWindows);
                        enterFullPreview();
                    } else {
                        jumpToPlay();
                    }
                }
            }
        });

        tvQuickSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openQuickSearchDialog();
            }
        });
        tvChangeSource.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                FastClickCheckUtil.check(v);
                // ★ 索引源下这个按钮的文案是「搜索片源」：改为弹聚合搜索，由用户自己挑站点。
                //   （"自动帮你挑一个站跳过去"放在「立即播放」上，见 tvPlay 的索引源分支。）
                //   非索引源一律走原来的切源，行为不变。
                if (indexOnlyDetail) {
                    // ★ 直接进聚合搜索的**结果页**（FastSearchActivity）：
                    //   它带 title 进去就立即对全部已选源开搜，直接出各站命中列表，
                    //   不经过 SearchActivity 的选词页（键盘/热门/历史那层）。
                    //   其 LAST_SEARCH_KEYWORD 兜底只在 title 为空时生效，传了片名不会被覆盖。
                    LOG.sw("[IDX] 搜索片源 -> 聚合搜索结果页 title=" + (mVideo == null ? "" : mVideo.name));
                    // ★ 匿名监听器里 this 是 Listener 不是 Context，必须 DetailActivity.this
                    Intent searchIntent = new Intent(DetailActivity.this, FastSearchActivity.class);
                    searchIntent.putExtra("title", mVideo == null ? "" : mVideo.name);
                    searchIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(searchIntent);
                    return;
                }
                startDetailFallbackFromMenu();
            }
        });
        tvCollect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = tvCollect.getText().toString();
                if ("加入收藏".equals(text)) {
                    RoomDataManger.insertVodCollect(sourceKey, vodInfo);
                    Toast.makeText(DetailActivity.this, "已加入收藏夹", Toast.LENGTH_SHORT).show();
                    tvCollect.setText("取消收藏");
                } else {
                    RoomDataManger.deleteVodCollect(sourceKey, vodInfo);
                    Toast.makeText(DetailActivity.this, "已移除收藏夹", Toast.LENGTH_SHORT).show();
                    tvCollect.setText("加入收藏");
                }
            }
        });
        tvPlayUrl.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                //获取剪切板管理器
                ClipboardManager cm = (ClipboardManager)getSystemService(mContext.CLIPBOARD_SERVICE);
                //设置内容到剪切板
                cm.setPrimaryClip(ClipData.newPlainText(null, tvPlayUrl.getText().toString().replace("播放地址：","")));
                Toast.makeText(DetailActivity.this, "已复制", Toast.LENGTH_SHORT).show();
            }
        });


        tvSeriesSort.setOnClickListener(new View.OnClickListener() {
            @SuppressLint("NotifyDataSetChanged")
            @Override
            public void onClick(View v) {
                // ★ seriesMap 可能为 null（索引源 / 详情没带回任何线路）。
                //   原写法直接 .size() 会 NPE：过去空详情会被自动切走、用户点不到这，
                //   现在索引源页面会原地停住并可交互，这条路径从此真的会被点到，故补判空。
                if (vodInfo != null && vodInfo.seriesMap != null && vodInfo.seriesMap.size() > 0) {
                    vodInfo.reverseSort = !vodInfo.reverseSort;
                    isReverse = !isReverse;
                    tvSeriesSort.setText(isReverse?"倒序":"正序");
                    vodInfo.reverse();
                    List<VodInfo.VodSeries> revList = getPlayingSeriesList();
                    if (vodInfo.playIndex >= 0 && !revList.isEmpty()) {
                        vodInfo.playIndex = (revList.size() - 1) - vodInfo.playIndex;
                    }
                    firstReverse = !firstReverse;
                    setSeriesGroupOptions();
                    seriesAdapter.notifyDataSetChanged();

                    if (vodInfo.playIndex >= 0) customSeriesScrollPos(vodInfo.playIndex);
                    if(currentSeriesGroupView != null) {
                        TextView txtView = currentSeriesGroupView.findViewById(R.id.tvSeriesFlag);
                        txtView.setTextColor(Color.WHITE);
                    }
                }
            }
        });
        tvDesc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        FastClickCheckUtil.check(v);
                        DescDialog dialog = new DescDialog(mContext);
                        dialog.setDescribe(removeHtmlTag(mVideo.des));
                        dialog.show();
                    }
                });
            }
        });

        mGridView.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
                seriesSelect = false;
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
                seriesSelect = true;
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {
            }
        });
        mGridViewFlag.setOnItemListener(new TvRecyclerView.OnItemListener() {
            private void refresh(View itemView, int position) {
                String clickedFlag = seriesFlagAdapter.getData().get(position).name;
                if (vodInfo != null && !vodInfo.playFlag.equals(clickedFlag)) {
                    String oldFlag = vodInfo.playFlag;
                    int oldIndex = vodInfo.playIndex;
                    // 预览模式下实际在播对象是 previewVodInfo，旧进度 key 要按它拼
                    String actualOldFlag = (previewVodInfo != null && !TextUtils.isEmpty(previewVodInfo.playFlag)) ? previewVodInfo.playFlag : oldFlag;
                    int actualOldIndex = previewVodInfo != null ? previewVodInfo.playIndex : oldIndex;
                    VodInfo.VodSeries currentSeries = getPlayingSeries(previewVodInfo, previewVodInfo == null ? null : previewVodInfo.playFlag);
                    List<VodInfo.VodSeries> oldSeriesList = vodInfo.seriesMap.get(oldFlag);
                    if (currentSeries == null && previewVodInfo == null && oldIndex >= 0 && oldSeriesList != null && !oldSeriesList.isEmpty()) {
                        int safeOldIndex = Math.max(0, Math.min(oldIndex, oldSeriesList.size() - 1));
                        currentSeries = oldSeriesList.get(safeOldIndex);
                    }
                    if (currentSeries == null) {
                        currentSeries = routeSwitchSeries;
                    }
                    // 清理旧线路的集选中态
                    if (oldSeriesList != null && oldIndex >= 0 && oldSeriesList.size() > oldIndex) {
                        oldSeriesList.get(oldIndex).selected = false;
                    }

                    // ---------------- 选源：跳过"没有这一集"的站点 ----------------
                    // 需求：点击的目标源若不含当前集，不应静默切到第0集（会覆盖播放记录），
                    // 而应从点击位置开始沿线路轮询，找到第一条真正含有该集的源；
                    // 全部都没有才放弃切源，保持原线路与进度不变。
                    FlagMatch hit = findFirstFlagWithEpisode(currentSeries, position);
                    if (hit == null) {
                        // 所有线路都没有这一集：放弃切源，还原选中态，明确告知用户
                        updateFlagSelectionUi(oldFlag);
                        android.widget.Toast.makeText(DetailActivity.this,
                                "该剧集在所切换的源中未找到，已保持当前播放",
                                android.widget.Toast.LENGTH_SHORT).show();
                        seriesFlagFocus = itemView;
                        return;
                    }
                    final String newFlag = hit.flag;
                    final int matchedIndex = hit.index;

                    updateFlagSelectionUi(newFlag);
                    vodInfo.playFlag = newFlag;
                    List<VodInfo.VodSeries> newSeriesList = vodInfo.seriesMap.get(newFlag);
                    if (newSeriesList != null && !newSeriesList.isEmpty()
                            && matchedIndex >= 0 && matchedIndex < newSeriesList.size()) {
                        // 保守落地：matchedIndex 一定 >= 0（findFirstFlagWithEpisode 只返回命中的线路），
                        // 走 safeLandPlayIndex 统一入口，语义与"匹配失败不落地"保持一致。
                        if (!safeLandPlayIndex(matchedIndex, newSeriesList, false)) {
                            // 理论上不可达：命中线路必然带合法下标。真发生则放弃切源，保持原状态。
                            updateFlagSelectionUi(oldFlag);
                            vodInfo.playFlag = actualOldFlag;
                            seriesFlagFocus = itemView;
                            return;
                        }
                        // 跨域（日期↔期数）且本地未命中时，异步联网精确重定位（成功后自动刷新播放地址）
                        tryOnlineCrossDomainResolve(currentSeries == null ? "" : currentSeries.name, newFlag,
                                newSeriesList, vodInfo.playIndex);
                        for (VodInfo.VodSeries series : newSeriesList) {
                            series.selected = false;
                        }
                        VodInfo.VodSeries switchedSeries = newSeriesList.get(vodInfo.playIndex);
                        switchedSeries.selected = true;
                        routeSwitchSeries = switchedSeries;
                        // 跨线路迁移播放时间（hhyun -> hhm3u8 等）：先落盘实时进度，再把旧线路 key 的时间复制到新线路 key
                        if (playFragment != null) playFragment.saveCurrentProgressNow();
                        // ★ v99-r10/r11：换线路与换源同义（都为更快的播放）——
                        //   旧线路「最近 N 条」进度迁到新线路（覆盖新线路原有），然后旧线路整个抛弃。
                        //   否则同一集会同时留下「旧线路 + 新线路」两条记录，
                        //   而裁剪是按「每片最多 N 条记录」算的，等于白占一半名额。
                        //   ★ 迁移要在 saveCurrentProgressNow() 之后：当前这一集的进度是刚写的，
                        //     必须能被当作「最近的一条」一起迁走。
                        try {
                            List<String> epNames = new ArrayList<>();
                            for (VodInfo.VodSeries s : newSeriesList) {
                                if (s != null && !TextUtils.isEmpty(s.name)) {
                                    epNames.add(s.name);
                                }
                            }
                            PlayProgressManager.migrateByFlag(sourceKey, vodId, actualOldFlag, newFlag, epNames);
                        } catch (Throwable th) {
                            LOG.e("migrateByFlag fail", th);
                        }
                        migratePlaybackTimeAcrossFlags(actualOldFlag, actualOldIndex,
                                currentSeries == null ? "" : currentSeries.name,
                                newFlag, vodInfo.playIndex, switchedSeries.name);
                    } else if (currentSeries != null) {
                        routeSwitchSeries = currentSeries;
                    }
                    refreshList();
                }
                seriesFlagFocus = itemView;
            }

            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
//                seriesSelect = false;
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
                refresh(itemView, position);
//                if(isReverse)vodInfo.reverse();
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) {
                refresh(itemView, position);
//                if(isReverse)vodInfo.reverse();
            }
        });
        seriesAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                List<VodInfo.VodSeries> clickList = getPlayingSeriesList();
                if (vodInfo != null && !clickList.isEmpty()) {
                    boolean reload = false;
                    for (int j = 0; j < clickList.size(); j++) {
                        seriesAdapter.getData().get(j).selected = false;
                        seriesAdapter.notifyItemChanged(j);
                    }
                    //解决倒叙不刷新
                    if (vodInfo.playIndex != position) {
                        // 同片多版本切换（如"HD中字"↔"HD国语"）：先落盘实时进度，再把旧版本时间迁移到新版本
                        List<VodInfo.VodSeries> curSeriesList = getPlayingSeriesList();
                        if (position >= 0 && position < curSeriesList.size()) {
                            VodInfo playingInfo = getActualPlayingVodInfo();
                            VodInfo.VodSeries oldSeries = getCurrentSeriesOf(playingInfo);
                            VodInfo.VodSeries newSeries = curSeriesList.get(position);
                            if (isSameContentVariant(oldSeries, newSeries)) {
                                if (playFragment != null) playFragment.saveCurrentProgressNow();
                                migrateSameContentPlaybackTime(playingInfo, oldSeries, vodInfo.playFlag, position, newSeries);
                            }
                        }
                        seriesAdapter.getData().get(position).selected = true;
                        seriesAdapter.notifyItemChanged(position);
                        vodInfo.playIndex = position;
                        routeSwitchSeries = seriesAdapter.getData().get(position);

                        reload = true;
                    }
                    //解决当前集不刷新的BUG
                    if (!preFlag.isEmpty() && !vodInfo.playFlag.equals(preFlag)) {
                        reload = true;
                    }
                    boolean isCurrentPlaying = !showPreview || isCurrentPreviewPlaying(position);
                    if (showPreview && !isCurrentPlaying) {
                        reload = true;
                    }

                    seriesAdapter.getData().get(vodInfo.playIndex).selected = true;
                    seriesAdapter.notifyItemChanged(vodInfo.playIndex);
                    //选集全屏 想选集不全屏的注释下面一行
                    if (showPreview && !fullWindows && previewVodInfo != null && TextUtils.equals(vodInfo.playFlag, previewVodInfo.playFlag) && (playFragment.getPlayer().isPlaying() || isCurrentPlaying)) enterFullPreview();
                    if (!showPreview || reload) {
                        jumpToPlay();
                        firstReverse=false;
                    }
                }
            }
        });

        mSeriesGroupView.setOnItemListener(new TvRecyclerView.OnItemListener() {
            @Override
            public void onItemPreSelected(TvRecyclerView parent, View itemView, int position) {
                TextView txtView = itemView.findViewById(R.id.tvSeriesFlag);
                txtView.setTextColor(Color.WHITE);
//                currentSeriesGroupView = null;
            }

            @Override
            public void onItemSelected(TvRecyclerView parent, View itemView, int position) {
                selectSeriesGroup(itemView, position);
                if (vodInfo != null && !getPlayingSeriesList().isEmpty()) {
                    int targetPos = position * GroupCount;
//                    mGridView.smoothScrollToPosition(targetPos);
                    customSeriesScrollPos(targetPos);
                }
                currentSeriesGroupView = itemView;
                currentSeriesGroupView.isSelected();
            }

            @Override
            public void onItemClick(TvRecyclerView parent, View itemView, int position) { }
        });
        tvSeriesSort.setOnFocusChangeListener((view, hasFocus) -> {
            if (hasFocus) {
                if (vodInfo != null && !getPlayingSeriesList().isEmpty()) {
                    int firstVisible = mGridView.getFirstVisiblePosition();
                    int lastVisible = mGridView.getLastVisiblePosition();
                    if (vodInfo.playIndex >= 0 && (vodInfo.playIndex < firstVisible || vodInfo.playIndex > lastVisible)) {
                        customSeriesScrollPos(vodInfo.playIndex);
                    }
                }
            } else {
                tvSeriesSort.setTextColor(Color.WHITE);
            }
        });
        seriesGroupAdapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                FastClickCheckUtil.check(view);
                selectSeriesGroup(view, position);
                if (vodInfo != null && !getPlayingSeriesList().isEmpty()) {
                    int targetPos =  position * GroupCount+1;

                    customSeriesScrollPos(targetPos);
                }
                if(currentSeriesGroupView != null) {
                    TextView txtView = currentSeriesGroupView.findViewById(R.id.tvSeriesFlag);
                    txtView.setTextColor(Color.WHITE);
                }
                currentSeriesGroupView = view;
                currentSeriesGroupView.isSelected();
            }
        });

        if(showPreview){
            // ★ r205：预览块在详情到达前是 GONE，requestFocus 会失败导致首屏无焦点；
            //   失败时退回按钮行，保证遥控器第一个按键就有效。
            if (!llPlayerFragmentContainerBlock.requestFocus()) {
                tvPlay.requestFocus();
            }
        }else {
            tvPlay.requestFocus();
        }
        setLoadSir(llLayout);
        if (fullWindows) {
            // r208：恢复态下此时 playFragment 尚未创建，延后一拍再进全屏，
            // 让 setFullPreview 的自愈逻辑在视图树就绪后建好 Fragment。
            llPlayerFragmentContainer.post(new Runnable() {
                @Override
                public void run() {
                    setFullPreview(true);
                }
            });
        }
    }

    //解决类似海贼王的超长动漫 焦点滚动失败的问题
    private void selectSeriesGroup(View selectedView, int position) {
        if (selectedSeriesGroupPosition == position) return;
        View previousView = mSeriesGroupView.getLayoutManager().findViewByPosition(selectedSeriesGroupPosition);
        if (previousView != null) previousView.findViewById(R.id.tvSeriesFlagSelect).setVisibility(View.GONE);
        selectedSeriesGroupPosition = position;
        selectedView.findViewById(R.id.tvSeriesFlagSelect).setVisibility(View.VISIBLE);
    }

    void customSeriesScrollPos(int targetPos)
    {
        if (targetPos < 0) return;
        mGridViewLayoutMgr.scrollToPositionWithOffset(targetPos>10?targetPos - 10:0, 0);
        mGridView.postDelayed(() -> {
            this.smoothScroller.setTargetPosition(targetPos);
            mGridViewLayoutMgr.startSmoothScroll(smoothScroller);
            mGridView.smoothScrollToPosition(targetPos);
        }, 50);
    }

    private void initCheckedSourcesForSearch() {
        mCheckSources = SearchHelper.getSourcesForSearch();
    }

    private List<Runnable> pauseRunnable = null;

    // ★ v4.2.6：历史改为「起播成功才落库」。
    //
    //   旧行为：jumpToPlay() 在把播放地址塞进 Bundle 之前就 insertVod()，
    //   于是「点了播放但没起播」（无片源 / 解析失败 / 秒退）也会在历史里留一条，
    //   而且它会把 updateTime 抬到当下 ⇒ 首页「最近观看」的顺序被这条假记录改掉，
    //   同步侧又因为内容没变而不标脏 ⇒ 本地顺序变了、云端毫无变化（用户实测
    //   2026-11-07 00:00 日志：17:48:09.801 `histWrite …/99871`，全程没有 `[vod] start`）。
    //
    //   现在：jumpToPlay() 只挂起，等 PlayFragment 首帧回调 markPlaybackStarted()
    //   再真正落库；playbackStartedOnce 之后的下一次 jumpToPlay（换集/切源续播）
    //   走原来的立即写入，保证后续行为不变。
    private boolean pendingHistWrite = false;
    private String pendingHistSourceKey = null;
    private VodInfo pendingHistVodInfo = null;
    private boolean playbackStartedOnce = false;

    /** 挂起一次历史写入，等首帧到达再落库；本会话已起播过则保持旧行为立即写。 */
    private void deferInsertVod(String sourceKey, VodInfo info) {
        if (TextUtils.isEmpty(sourceKey) || info == null) {
            return;
        }
        if (playbackStartedOnce) {
            insertVod(sourceKey, info);
            return;
        }
        pendingHistWrite = true;
        pendingHistSourceKey = sourceKey;
        pendingHistVodInfo = info;
    }

    private void cancelPendingHistWrite() {
        pendingHistWrite = false;
        pendingHistSourceKey = null;
        pendingHistVodInfo = null;
    }

    /**
     * 由 {@code PlayFragment.markPlaybackStarted()}（首帧 / 正式开始播放）回调。
     *
     * <p>可能来自播放器回调线程，统一 post 回主线程，避免在非 UI 线程碰 Room。</p>
     */
    public void onPlaybackStarted() {
        if (isFinishing()) {
            return;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                playbackStartedOnce = true;
                if (!pendingHistWrite) {
                    return;
                }
                String sk = pendingHistSourceKey;
                VodInfo info = pendingHistVodInfo;
                cancelPendingHistWrite();
                if (TextUtils.isEmpty(sk) || info == null) {
                    return;
                }
                insertVod(sk, info);
            }
        });
    }

    private void jumpToPlay() {
        com.github.tvbox.osc.util.PerfTrace.begin("detail.jumpToPlay");
        List<VodInfo.VodSeries> jumpList = getPlayingSeriesList();
        if (vodInfo != null && !jumpList.isEmpty()) {
            // ★ r215 诊断：谁在什么时候把播放推倒重来 —— 配合 PlayFragment 的 [FB] playRound。
            LOG.sw("[FB] jumpToPlay flag=" + vodInfo.playFlag
                    + " index=" + vodInfo.playIndex
                    + " full=" + fullWindows
                    + " preview=" + showPreview
                    + " playing=" + isPlayFragmentAlive());
            preFlag = vodInfo.playFlag;
            //更新播放地址
            VodInfo.VodSeries jumpSeries = jumpList.get(clampIndex(vodInfo.playIndex, jumpList));
            setTextShow(tvPlayUrl, "播放地址：", jumpSeries.url);
            Bundle bundle = new Bundle();
            //保存历史 —— ★ v4.2.6：只挂起，等首帧确认起播成功再落库（见 deferInsertVod）
            deferInsertVod(firstsourceKey, vodInfo);
        //   insertVod(sourceKey, vodInfo);
            bundle.putString("sourceKey", sourceKey);
//            bundle.putSerializable("VodInfo", vodInfo);
            App.getInstance().setVodInfo(vodInfo);
            // 方向5：起播在即 → 开起播保护窗。窗口内聚合搜索只暂停「新派发」，
            // 在途请求不动；首帧到达（PlayFragment.markPlaybackStarted）即恢复。
            SearchSession.getShared().beginStartupGuard("jumpToPlay", startupGuardOwner);
            if (showPreview) {
                ensurePlayFragment();
                updatePreviewVodInfo();
                App.getInstance().setVodInfo(previewVodInfo);
                if (playFragment != null) playFragment.setData(bundle);
            } else {
                ensurePlayFragment();
                if (playFragment != null) playFragment.setData(bundle);
                enterFullPreview();
            }
        } else if (detailFirstLoadPending) {
            // ★ r205：详情尚在加载时点「全屏/立即播放」不再静默无响应。
            Toast.makeText(this, "剧集信息加载中，请稍候", Toast.LENGTH_SHORT).show();
        }
        com.github.tvbox.osc.util.PerfTrace.end("detail.jumpToPlay");
    }

    /** ★ r163：把任务投递到当前窗口首帧渲染之后再执行，避免与详情页首帧布局抢主线程（进详情卡顿治理）。 */
    private void postAfterFirstFrame(final Runnable r) {
        try {
            View decor = getWindow() != null ? getWindow().getDecorView() : null;
            if (decor != null) {
                decor.post(r);
            } else {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
            }
        } catch (Throwable t) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    private void updatePreviewVodInfo() {
        if (previewVodInfo == null) {
            previewVodInfo = new VodInfo();
        }
        previewVodInfo.id = vodInfo.id;
        previewVodInfo.name = vodInfo.name;
        previewVodInfo.pic = vodInfo.pic;
        previewVodInfo.sourceKey = vodInfo.sourceKey;
        previewVodInfo.playNote = vodInfo.playNote;
        previewVodInfo.seriesFlags = vodInfo.seriesFlags;
        previewVodInfo.seriesMap = vodInfo.seriesMap;
        previewVodInfo.playerCfg = vodInfo.playerCfg;
        previewVodInfo.playFlag = vodInfo.playFlag;
        previewVodInfo.playIndex = vodInfo.playIndex;
    }

    @SuppressLint("NotifyDataSetChanged")
    void refreshList() {
        List<VodInfo.VodSeries> list = getPlayingSeriesList();
        int listSize = list.size();

        if (listSize <= vodInfo.playIndex) {
            vodInfo.playIndex = 0;
        }

        if (!list.isEmpty()) {
            boolean canSelect = true;
            for (int j = 0; j < listSize; j++) {
                if (list.get(j).selected) {
                    canSelect = false;
                    break;
                }
            }
            if (canSelect && vodInfo.playIndex >= 0 && vodInfo.playIndex < listSize) {
                list.get(vodInfo.playIndex).selected = true;
            }
        }

        Paint pFont = new Paint();
//        pFont.setTypeface(Typeface.DEFAULT );
        Rect rect = new Rect();

        // ★ r163：原实现对整季每条集名做 getTextBounds（O(n) 次 Paint 测量，779 集时有可观耗时）。
        //   改为采样：前 24 条 + 最长名称，覆盖绝大多数列宽判定场景，视觉结果不变。
        int w = 1;
        int sampleCount = Math.min(listSize, 24);
        for (int i = 0; i < sampleCount; ++i) {
            String name = list.get(i).name;
            pFont.getTextBounds(name, 0, name.length(), rect);
            if (w < rect.width()) {
                w = rect.width();
            }
        }
        int longestIdx = -1, longestLen = -1;
        for (int i = 0; i < listSize; ++i) {
            String nm = list.get(i).name;
            int len = nm == null ? 0 : nm.length();
            if (len > longestLen) {
                longestLen = len;
                longestIdx = i;
            }
        }
        if (longestIdx >= sampleCount && longestIdx >= 0) {
            String name = list.get(longestIdx).name;
            if (name != null) {
                pFont.getTextBounds(name, 0, name.length(), rect);
                if (w < rect.width()) {
                    w = rect.width();
                }
            }
        }
        w += 32;
        int screenWidth = getWindowManager().getDefaultDisplay().getWidth() / 3;
        int offset = screenWidth / w;
        if (offset <= 2) offset = 2;
        if (offset > 6) offset = 6;
        mGridViewLayoutMgr.setSpanCount(offset);
        seriesAdapter.setNewData(list.isEmpty() ? null : list);

        setSeriesGroupOptions();

        mGridView.postDelayed(new Runnable() {
            @Override
            public void run() {
//                mGridView.smoothScrollToPosition(vodInfo.playIndex);
                if (vodInfo.playIndex >= 0) customSeriesScrollPos(vodInfo.playIndex);
            }
        }, 100);
    }

    @SuppressLint("NotifyDataSetChanged")
    private void setSeriesGroupOptions(){
        List<VodInfo.VodSeries> list = getPlayingSeriesList();
        int listSize = list.size();
        int offset = mGridViewLayoutMgr.getSpanCount();
        seriesGroupOptions.clear();
        GroupCount=(offset==3 || offset==6)?30:20;
        if(listSize>100 && listSize<=400)GroupCount=60;
        if(listSize>400)GroupCount=120;
        if(listSize > 1) {
            tvSeriesGroup.setVisibility(View.VISIBLE);
            int remainedOptionSize = listSize % GroupCount;
            int optionSize = listSize / GroupCount;

            for(int i = 0; i < optionSize; i++) {
                if(vodInfo.reverseSort)
//                    seriesGroupOptions.add(String.format("%d - %d", i * GroupCount + GroupCount, i * GroupCount + 1));
                    seriesGroupOptions.add(String.format("%d - %d", listSize - (i * GroupCount + 1)+1, listSize - (i * GroupCount + GroupCount)+1));
                else
                    seriesGroupOptions.add(String.format("%d - %d", i * GroupCount + 1, i * GroupCount + GroupCount));
            }
            if(remainedOptionSize > 0) {
                if(vodInfo.reverseSort)
//                    seriesGroupOptions.add(String.format("%d - %d", optionSize * GroupCount + remainedOptionSize, optionSize * GroupCount + 1));
                    seriesGroupOptions.add(String.format("%d - %d", listSize - (optionSize * GroupCount + 1)+1, listSize - (optionSize * GroupCount + remainedOptionSize)+1));
                else
                    seriesGroupOptions.add(String.format("%d - %d", optionSize * GroupCount + 1, optionSize * GroupCount + remainedOptionSize));
            }
//            if(vodInfo.reverseSort) Collections.reverse(seriesGroupOptions);

            selectedSeriesGroupPosition = Math.max(0, Math.min(vodInfo.playIndex / GroupCount, seriesGroupOptions.size() - 1));
            seriesGroupAdapter.notifyDataSetChanged();
        }else {
            tvSeriesGroup.setVisibility(View.GONE);
        }
        if (!mGridViewFlag.hasFocus()) seriesFlagAdapter.notifyDataSetChanged();
        mGridViewQuality.setNextFocusUpId(tvSeriesGroup.getVisibility() == View.VISIBLE ? R.id.mSeriesSortTv : R.id.mGridViewFlag);
    }

    private void updateQualityOptions(JSONObject result) {
        ArrayList<String> options = new ArrayList<>();
        try {
            Object value = result == null ? null : result.opt("url");
            JSONArray urls = value instanceof JSONArray ? (JSONArray) value : value instanceof String ? new JSONArray((String) value) : null;
            if (urls != null) for (int i = 0; i + 1 < urls.length(); i += 2) options.add(urls.optString(i));
        } catch (Throwable th) {
        }
        if (qualityOptions.equals(options)) {
            if (qualityPosition == 0) return;
            qualityPosition = 0;
            qualityAdapter.notifyDataSetChanged();
            return;
        }
        qualityOptions.clear();
        qualityOptions.addAll(options);
        qualityPosition = 0;
        boolean visible = showPreview && options.size() > 1;
        mGridViewQuality.setVisibility(visible ? View.VISIBLE : View.GONE);
        seriesFlagAdapter.notifyDataSetChanged();
        seriesAdapter.notifyDataSetChanged();
        qualityAdapter.setNewData(new ArrayList<>(qualityOptions));
        int up = tvSeriesGroup.getVisibility() == View.VISIBLE ? R.id.mSeriesSortTv : R.id.mGridViewFlag;
        int down = visible ? R.id.mGridViewQuality : R.id.mGridView;
        mGridViewQuality.setNextFocusUpId(up);
        mGridViewQuality.setNextFocusDownId(R.id.mGridView);
        tvSeriesSort.setNextFocusDownId(down);
        mSeriesGroupView.setNextFocusDownId(down);
    }

    private void setTextShow(TextView view, String tag, String info) {
        if (info == null || info.trim().isEmpty()) {
            view.setVisibility(View.GONE);
            return;
        }
        view.setVisibility(View.VISIBLE);
        view.setText(Html.fromHtml(getHtml(tag, info)));
    }

    private String removeHtmlTag(String info) {
        if (TextUtils.isEmpty(info))
            return "";
        String text = info.replaceAll("\\[a=cr:(?:\\{.*?\\}|\\[.*?\\])\\/](.*?)\\[\\/a]", "$1");
        text = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                ? Html.fromHtml(text, Html.FROM_HTML_MODE_LEGACY).toString()
                : Html.fromHtml(text).toString();
        return text.replaceAll("\\s", "");
    }

    private void applyPreviewRoundCorners() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        final float radius = getResources().getDimension(R.dimen.preview_player_radius);
        ViewOutlineProvider provider = new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        };
        // v84：容器里装的是 SurfaceView，clipToOutline 会把画面裁成黑块（Surface 不参与 outline 裁剪）。
        //       圆角交给上面那层透明的 Block 视图即可，容器保持不裁剪。
        llPlayerFragmentContainer.setClipToOutline(false);
        llPlayerFragmentContainer.setOutlineProvider(null);
        llPlayerFragmentContainerBlock.setClipToOutline(true);
        llPlayerFragmentContainerBlock.setOutlineProvider(provider);
    }

    private void applyThumbPreviewStyle() {
        // ★ 索引源（action=indexOnly）没有可播内容：showPreview 为真时这里会摆一个
        //   空的黑播放器，左上角一片漆黑看着像加载失败。索引源直接借用**非预览模式**
        //   那一套海报位（thumbContainer + ivThumb，图在 setDetail 里已 load 过），
        //   不新增任何控件、不改布局。
        if (indexOnlyDetail && showPreview) {
            thumbContainer.setVisibility(View.VISIBLE);
            thumbContainer.setBackgroundResource(R.drawable.shape_detail_thumb_idle_bg);
            llPlayerPlace.setVisibility(View.GONE);
            ivThumb.setVisibility(View.VISIBLE);
            return;
        }
        thumbContainer.setVisibility(showPreview ? View.GONE : View.VISIBLE);
        llPlayerPlace.setVisibility(showPreview ? View.VISIBLE : View.GONE);
        ivThumb.setVisibility(!showPreview ? View.VISIBLE : View.GONE);
        thumbContainer.setBackgroundResource(showPreview ? R.drawable.shape_detail_thumb_bg : R.drawable.shape_detail_thumb_idle_bg);
    }

    private void setPreviewRoundClip(boolean enable) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        // v98 P1-r2：容器装的是 SurfaceView，clipToOutline 会把画面裁成黑块。
        //       此前 applyPreviewRoundCorners() 在 init 时已关掉，但这里 setFullPreview()
        //       每次切源都会重新启用 ⇒ 切源后黑色遮罩一直都在。容器永远不裁。
        llPlayerFragmentContainer.setClipToOutline(false);
        llPlayerFragmentContainerBlock.setClipToOutline(enable);
        llPlayerFragmentContainer.setBackgroundResource(enable ? R.drawable.preview_player_round : android.R.color.black);
    }


    private void initViewModel() {
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        // r134：攒池补拉的详情走独立出口，绝不与 detailResult 混流。
        sourceViewModel.prefetchDetailResult.observe(this, new Observer<AbsXml>() {
            @Override
            public void onChanged(AbsXml absXml) {
                onPrefetchDetailArrived(absXml);
            }
        });
        sourceViewModel.detailResult.observe(this, new Observer<AbsXml>() {
            @Override
            public void onChanged(AbsXml absXml) {
                // r209：切源详情链路的观测量——每次回调都记录关键状态，便于定位「停摆/静默丢弃」。
                LOG.i("[FB] detailResult<- src=" + sourceKey + " active=" + detailFallbackActive
                        + " candidate=" + detailFallbackLoadingCandidate
                        + " rendered=" + hasRenderedDetail()
                        + " got=" + (absXml == null ? "null"
                        : (absXml.movie == null || absXml.movie.videoList == null ? "noVideo" : "v" + absXml.movie.videoList.size()))
                        + " msg=" + (absXml == null ? "" : absXml.msg));
                if (detailFallbackActive && !detailFallbackLoadingCandidate) {
                    LOG.i("[FB] detailResult skip reason=waiting-candidate");
                    return;
                }
                if (absXml != null && !TextUtils.isEmpty(absXml.sourceKey)
                        && !TextUtils.equals(absXml.sourceKey, sourceKey)
                        && !("push_fallback".equals(absXml.sourceKey) && "push_agent".equals(sourceKey))) {
                    LOG.i("[FB] detailResult skip reason=sourceKey-mismatch got=" + absXml.sourceKey);
                    return;
                }
                // r207：页面已渲染且不在切源会话中时，迟到的重复/失败结果一律忽略，
                //   避免旧请求 5s/20s 后的迟到回调把已显示的详情覆盖或把页面切走。
                if (!detailFallbackActive && hasRenderedDetail()) {
                    LOG.i("[FB] detailResult skip reason=rendered-not-fallback");
                    return;
                }
                // r207：详情网络失败不走“空详情→切源”，先换新连接重试一次。
                if (absXml != null && "__NET__".equals(absXml.msg)) {
                    handleDetailNetworkError(absXml);
                    return;
                }
                // r203：本页详情请求已有结果（含空结果），首屏看门狗不再需要。
                cancelDetailFirstLoadWatchdog();
                // r209：详情已有结果，停摆看门狗由后续分支按需重挂（loadNext 会再挂）。
                cancelDetailFallbackStallWatchdog();
                if (absXml != null && absXml.movie != null && absXml.movie.videoList != null && absXml.movie.videoList.size() > 0) {
                    boolean fallbackResult = detailFallbackLoadingCandidate;
                    if (detailFallbackLoadingCandidate) {
                        detailFallbackLoadingCandidate = false;
                        llLayout.removeCallbacks(detailFallbackDetailTimeout);
                    }
                    if (fallbackResult) {
                        setSwitchPhase(SwitchSession.Phase.MATCHING);
                        SourceBean fallbackSource = ApiConfig.get().getSource(sourceKey);
                        // r189（B2）：切站提示必须等「同片/同集确认」通过后再弹。
                        //   旧实现详情一回来就弹「站点切换至X」，随后候选又被身份守卫拒掉，
                        //   用户看到的就是 3.5 秒连闪 8 个站却什么都没播（黑球 11-08 日志原样）。
                        //   先记下名字，确认通过处（detailFallbackConfirmed）再弹。
                        pendingSwitchSourceName = fallbackSource == null ? sourceKey : fallbackSource.getName();
                    }
                    showSuccess();
                    // ★ r227：不能拿 msg 文案判详情失败 —— 采集站成功文案并不统一
                    //   （"数据列表" / "success" / "ok" …）。1119 日志里 Clun（juliang API）
                    //   返回 msg="success" 且 videoList 有 1 条，旧实现把 "success" 当失败：
                    //   resetDetailFallback() → Toast("success") → showEmpty()（页面显示
                    //   "没找到数据"），整轮切源被作废（11:20:53 星际穿越、11:22:15 伟大的长征）。
                    //   此处已确认 videoList.size() > 0，内容有效就继续；真失败（空列表）
                    //   由下面的空详情分支处理。
                    mVideo = absXml.movie.videoList.get(0);
                    mVideo.id = vodId;
                    if (TextUtils.isEmpty(mVideo.name))mVideo.name = vod_name;
                    if (TextUtils.isEmpty(mVideo.name))mVideo.name = "TVBox";
                    // ★ v66：锚的兜底设定 —— 有些入口（如收藏）进详情时 vod_name 为空，
                    //   首次详情返回后用真实片名补设锚（只设一次，切源后不再改）。
                    //   注意用 fallbackResult 区分：切源内的详情返回不重设锚。
                    if (!fallbackResult && TextUtils.isEmpty(detailFallbackAnchorTitle)) {
                        detailFallbackAnchorTitle = mVideo.name == null ? "" : mVideo.name.trim();
                    }
                    // ★ v66：记录「基准资源」快照（同站多资源择优用，见 detailFallbackRefVideo）。
                    //   同样只在首轮（非切源内的详情返回）记录一次。
                    if (!fallbackResult && detailFallbackRefVideo == null) {
                        detailFallbackRefVideo = snapshotReference(mVideo);
                        // ★ v68：诊断日志 —— 基准是否记上是同站择优是否生效的总闸门，
                        //   红牛案例的 ref=none 正是缺这条链路的证据。
                        LOG.sw("[FB] refRecorded id=" + (mVideo.id == null ? "?" : mVideo.id)
                                + " source=" + mVideo.sourceKey
                                + " pic=" + (TextUtils.isEmpty(mVideo.pic) ? "-" : shortHash(mVideo.pic))
                                + " year=" + mVideo.year);
                    }
                    // ★ v66：约一次静默预热（延迟错开起播高峰；切源内的详情返回不约）。
                    //   预热把候选池提前攒厚，用户点切源时就是厚池。
                    if (!fallbackResult) {
                        scheduleDetailFallbackPoolFill();
                    }
                    vodInfo = new VodInfo();
                    routeSwitchSeries = null;
                    if((mVideo.pic==null || mVideo.pic.isEmpty()) && !vod_picture.isEmpty()){
                        mVideo.pic=vod_picture;
                    }
                    vodInfo.setVideo(mVideo);
                    vodInfo.sourceKey = mVideo.sourceKey;
                    sourceKey = mVideo.sourceKey;

                    tvName.setText(mVideo.name);
                    SourceBean displaySource = ApiConfig.get().getSource(firstsourceKey);
                    if (displaySource == null) {
                        displaySource = ApiConfig.get().getSource(sourceKey);
                    }
                    setTextShow(tvSite, "来源：", displaySource == null ? "" : displaySource.getName());
                    setTextShow(tvYear, "年份：", mVideo.year == 0 ? "" : String.valueOf(mVideo.year));
                    setTextShow(tvArea, "地区：", mVideo.area);
                    setTextShow(tvLang, "语言：", mVideo.lang);
                    if (!firstsourceKey.equals(sourceKey)) {
                    	setTextShow(tvType, "类型：", "[" + ApiConfig.get().getSource(sourceKey).getName() + "] 解析");
                    } else {
                    	setTextShow(tvType, "类型：", mVideo.type);
                    }
                    setTextShow(tvActor, "演员：", removeHtmlTag(mVideo.actor));
                    setTextShow(tvDirector, "导演：", removeHtmlTag(mVideo.director));
                    setTextShow(tvDes, "内容简介：", removeHtmlTag(mVideo.des));
                    if (!TextUtils.isEmpty(mVideo.pic)) {
                        com.github.tvbox.osc.util.ImgUtil.load(DefaultConfig.checkReplaceProxy(mVideo.pic), ivThumb, AutoSizeUtils.mm2px(mContext, 10), AutoSizeUtils.mm2px(mContext, 300), AutoSizeUtils.mm2px(mContext, 400), mVideo.name);
                    } else {
                        ivThumb.setImageDrawable(com.github.tvbox.osc.util.ImgUtil.createFallbackDrawable());
                    }

                    // ★ 索引源识别必须在剧集区分支之前：下面 seriesMap 为空时会走
                    //   handleNoPlayableDetail()，那是给「播放源」设计的坏死判定 ——
                    //   对索引源必须先自报身份，否则资料页会被自动切走。
                    applyIndexOnlyUi("indexOnly".equals(mVideo.action));

                    if (vodInfo.seriesMap != null && vodInfo.seriesMap.size() > 0) {
                        // ★ r112：收割本源的「日期↔真期号」混合锚点（供跨源切源按播出日期定位）。
                        //   只从带『日期+第N期』真混合名的条目建表；按片名隔离；异常绝不影响主流程。
                        try {
                            java.util.List<java.util.List<String>> anchorLists = new java.util.ArrayList<>();
                            for (java.util.List<VodInfo.VodSeries> al : vodInfo.seriesMap.values()) {
                                anchorLists.add(seriesNames(al));
                            }
                            String anchorShow = TextUtils.isEmpty(detailFallbackAnchorTitle)
                                    ? vod_name : detailFallbackAnchorTitle;
                            EpisodeNameMatcher.harvestDateOrdinalAnchors(anchorShow, anchorLists);
                            // ★ r124 建表可靠化：整部剧所有线路两两配对建「期号↔日期」表，摆脱"切源时拿新源列表懒建"的空表缺陷
                            com.github.tvbox.osc.util.PerfTrace.begin("detail.buildDateTableForVod");
                            EpisodeNameMatcher.requestBuildDateTable(anchorShow, anchorLists);
                            com.github.tvbox.osc.util.PerfTrace.end("detail.buildDateTableForVod");
                        } catch (Throwable ignored) {
                        }
                        // ★ v67：首轮记录基准集数（同站多资源择优的兜底信号，见字段注释）
                        if (!fallbackResult && detailFallbackRefEpisodes <= 0) {
                            detailFallbackRefEpisodes = countSeriesEpisodes(vodInfo);
                        }
                        // ★ v67：切源集数一致性校验 —— 元数据贫瘠的同站多条选错兜底。
                        //   两条同名剧封面/演员/年份/类型全同或全空时择优全 0 只能取第一条，
                        //   而第一条可能正是另一部（虎牙《人世间》153010 实测：20 集 vs 58 集）。
                        //   详情已回来、集数悬殊 ⇒ 把该候选记死并自动续切下一站，不渲染错剧集。
                        //   ★ v99-r67：原「三重门」（会话内 + 该站多候选 + 不足基准一半）已改：
                        //   门去掉（单候选站也要判）、阈值收到 1/4、失败只记软不记死。
                        if (fallbackResult && detailFallbackRefEpisodes > 0) {
                            int nowEpisodes = countSeriesEpisodes(vodInfo);
                            int sameStation = countSameStationCandidates(sourceKey);
                            if (shouldRejectByEpisodes(nowEpisodes)) {
                                if (LOG.isDebugEnabled()) {
                                    LOG.sw("[FB] episodeMismatch source=" + sourceKey + " id=" + vodId
                                            + " now=" + nowEpisodes + " ref=" + detailFallbackRefEpisodes
                                            + " candidates=" + sameStation
                                            + " " + describeSeriesShape(vodInfo)
                                            + " => soft + next");
                                }
                                // ★★ v99-r67：只记软失败（本圈跳过），**不记死**。
                                //   集数不符只是「内容可能不完整」（未更新完 / 删减版），
                                //   与「年份矛盾」这种身份级证据不同；记死会让一个
                                //   连载中的正确源在该片里永久消失（会话内 + 落盘 24h 都受影响）。
                                detailFallbackSoftTriedKeys.add(sourceKey);
                                detailFallbackLoadingCandidate = false;
                                llLayout.removeCallbacks(detailFallbackDetailTimeout);
                                // ★ v99-r66：这条连跳此前<b>不占预算</b>（直接 loadNext 就返回），
                                //   真机实测 1.7 秒内连跳 3 个站、一次点击总共触发 7 次切源。
                                //   现在与 detailTimeout 走同一个预算：超限即提示并收尾。
                                if (!consumeFailoverBudget("episodeMismatch")) {
                                    return;
                                }
                                loadNextDetailFallbackSource();
                                return;
                            }
                            // ★ v99-r66：集数不等于基准却放行的（loose=1），此前混在 pass 里看不出来 ——
                            //   而那正是「切到了集数不符的片」的唯一记录。
                            if (LOG.isDebugEnabled()) {
                                LOG.sw("[FB] episodeCheck source=" + sourceKey + " id=" + vodId
                                        + " now=" + nowEpisodes + " ref=" + detailFallbackRefEpisodes
                                        + " candidates=" + sameStation
                                        + (nowEpisodes == detailFallbackRefEpisodes ? "" : " loose=1")
                                        + " " + describeSeriesShape(vodInfo)
                                        + " => pass");
                            }
                        }
                        mGridViewFlag.setVisibility(View.VISIBLE);
                        mGridView.setVisibility(View.VISIBLE);
                        tvPlay.setVisibility(View.VISIBLE);
                        mEmptyPlayList.setVisibility(View.GONE);

                        VodInfo vodInfoRecord = RoomDataManger.getVodInfo(sourceKey, vodId);
                        boolean sameNameRestored = false;
                        if (vodInfoRecord != null) {
                            // 本源有记录时，若其他源的同名记录更新，则以最新者为准（与"以最新播放时长为准"一致）
                            com.github.tvbox.osc.sync.Hlc curUpdate = RoomDataManger.getVodRecordHlc(sourceKey, vodId);
                            VodInfo newerSameName = RoomDataManger.getVodInfoBySameNameNewerThan(sourceKey, vodId, vodInfo.name, curUpdate);
                            if (newerSameName == null && !TextUtils.isEmpty(vod_name)
                                    && !TextUtils.equals(vod_name.trim(), vodInfo.name == null ? "" : vodInfo.name.trim())) {
                                newerSameName = RoomDataManger.getVodInfoBySameNameNewerThan(sourceKey, vodId, vod_name, curUpdate);
                            }
                            if (newerSameName != null) {
                                vodInfoRecord = newerSameName;
                                sameNameRestored = true;   // 触发按内容重映射，防止下标错位
                            }
                        } else {
                            vodInfoRecord = RoomDataManger.getVodInfoBySameName(sourceKey, vodId, vodInfo.name);
                            if (vodInfoRecord == null && !TextUtils.isEmpty(vod_name)
                                    && !TextUtils.equals(vod_name.trim(), vodInfo.name == null ? "" : vodInfo.name.trim())) {
                                vodInfoRecord = RoomDataManger.getVodInfoBySameName(sourceKey, vodId, vod_name);
                            }
                            sameNameRestored = (vodInfoRecord != null);
                        }
                        // ★ v4.1：播放状态以进度表最新一条为准（历史只存作品元数据）。
                        if (vodInfoRecord != null) {
                            com.github.tvbox.osc.cache.PlayProgress latestProgress =
                                    PlayProgressManager.getLatest(vodInfoRecord.sourceKey, vodInfoRecord.id);
                            if (latestProgress != null) {
                                vodInfoRecord.playFlag = latestProgress.flag;
                                vodInfoRecord.playIndex = latestProgress.playIndex;
                                vodInfoRecord.playNote = latestProgress.epName;
                            }
                        }
                        // ★ v99-r78：同名 ≠ 同片 —— 恢复播放状态前必须过同片判据。
                        //   真机案例（2026-10-26「人世间」）：2022 正剧（李路/58集/剧情）与
                        //   2024 版（现代都市/82集·合集行）同名。点开 2024 版时本段按片名
                        //   恢复了 2022 版的播放位置（第3集）⇒ 详情页处处找不到「第3集」，
                        //   连环提示「没有当前这一集」。r74 的拦截挂在迁移侧（migrateSkip），
                        //   但本段只恢复 UI 状态、不写库，迁移可能根本不被调用
                        //   （remap 失败 ⇒ positionTrusted=false）⇒ 必须在此独立判定。
                        //   vodInfo 的 year/director 已由 setVideo(mVideo) 填充（详情解析侧，
                        //   非空可信）；库记录侧由写入时的同一链路保证。
                        // ★ r104 B1：元数据判"不同片"时，若旧记录的集名是**日期式/混合式**
                        //   （高辨识度，dateOf>0），且该集名在新源能精确命中，则说明是同一部剧
                        //   跨源年份元数据不一致（真机：Running Man 2010 在各源被标成 2010/2018），
                        //   按内容找回该集、恢复播放位置，避免"切源后跳回第 0 集"。
                        //   非日期式集名（如"第3集"）不做救援 —— 不同片可能同名同序号，误恢复风险高。
                        int contentRescueIndex = -1;
                        String contentRescueNote = "";
                        if (vodInfoRecord != null
                                && !FilmIdentity.isSameFilm(vodInfo.year, vodInfo.director,
                                        vodInfoRecord.year, vodInfoRecord.director)) {
                            String dropNote = vodInfoRecord.playNote == null ? "" : vodInfoRecord.playNote.trim();
                            int rescued = -1;
                            if (EpisodeNameMatcher.dateOf(dropNote) > 0) {
                                rescued = remapPlayIndexFromNote(dropNote, -1);
                            }
                            if (rescued >= 0) {
                                contentRescueIndex = rescued;
                                contentRescueNote = dropNote;
                                LOG.sw("[FB] sameNameRestoreContentRescue"
                                        + " cur=" + vodInfo.id + "/y" + vodInfo.year
                                        + " rec=" + vodInfoRecord.id + "/y" + vodInfoRecord.year
                                        + " note=" + dropNote + " idx=" + rescued
                                        + " => 元数据判不同片但按日期集名精确命中，恢复该集");
                            } else {
                                LOG.sw("[FB] sameNameRestoreSkip reason=otherFilm"
                                        + " cur=" + vodInfo.id + "/y" + vodInfo.year
                                        + " rec=" + vodInfoRecord.id + "/y" + vodInfoRecord.year
                                        + " => 换片，不恢复播放状态");
                            }
                            vodInfoRecord = null;
                            sameNameRestored = false;
                        }
                        if (vodInfoRecord != null) {
                            vodInfo.playIndex = Math.max(vodInfoRecord.playIndex, 0);
                            vodInfo.playFlag = vodInfoRecord.playFlag;
                            vodInfo.playerCfg = vodInfoRecord.playerCfg;
                            vodInfo.reverseSort = vodInfoRecord.reverseSort;
                            vodInfo.playNote = vodInfoRecord.playNote == null ? "" : vodInfoRecord.playNote;
                        } else {
                            if (contentRescueIndex >= 0) {
                                // 已按日期集名在新源定位到该集（playFlag 由 remapPlayIndexFromNote 设好）
                                vodInfo.playIndex = contentRescueIndex;
                                vodInfo.playerCfg = "";
                                vodInfo.reverseSort = false;
                                vodInfo.playNote = contentRescueNote;
                            } else {
                                vodInfo.playIndex = 0;
                                vodInfo.playFlag = null;
                                vodInfo.playerCfg = "";
                                vodInfo.reverseSort = false;
                                vodInfo.playNote = "";
                            }
                        }

                        if (vodInfo.reverseSort) {
                            vodInfo.reverse();
                        }

                        if (vodInfo.playFlag == null || !vodInfo.seriesMap.containsKey(vodInfo.playFlag))
                            vodInfo.playFlag = (String) vodInfo.seriesMap.keySet().toArray()[0];

                        // ★ r231：切源链（fallbackResult=true）有「切源前实际在播」的 live 锚时，
                        //   以 live 锚作为期望集名/落点基准，不让同名记录的 playNote 顶掉它。
                        //   1411 日志 13:30:32《萌鸡小队》：自动兜底切源时，同名记录
                        //   d09daf…/112435 的 getLatest 返回旧的第34集进度行（72712ms）⇒ 候选
                        //   guangsu/174712 的 expected/落点都变成 34（第34集），于是从正在播的
                        //   第2集（236227ms，13:30:31.862 刚读过）直接跳到第34集。
                        //   这里在 remap/restore 之前就把 playNote 改成 live 锚，落点会重新按它定位。
                        String liveAnchorName =
                                (detailFallbackEpisode != null && !TextUtils.isEmpty(detailFallbackEpisode.name))
                                        ? detailFallbackEpisode.name
                                        : (fallbackFromValid ? fallbackFromName : "");
                        boolean liveAnchorOverride = false;
                        if (fallbackResult && !TextUtils.isEmpty(liveAnchorName)
                                && sameNameRestored
                                && !TextUtils.equals(vodInfo.playNote, liveAnchorName)) {
                            LOG.sw("[FB] fbExpected liveAnchor keep="
                                    + (vodInfo.playNote == null ? "" : vodInfo.playNote)
                                    + " -> anchor=" + liveAnchorName
                                    + " source=" + sourceKey + " id=" + vodId);
                            vodInfo.playNote = liveAnchorName;
                            liveAnchorOverride = true;
                        }
                        // ★ r232/r233：迁移侧的 oldRecord 也要改成 live 锚的坐标，否则 oldTime 仍取
                        //   getLatest 的旧集进度并写到正确的新集上。
                        //   r231 曾想在 vodInfoRecord.seriesMap 里按集名找行 —— 但历史记录的 JSON
                        //   不保存 seriesMap（RoomDataManger.vodInfoStrategy 排除了 seriesMap/seriesFlags）
                        //   ⇒ 循环永远找不到，vodInfoRecord 仍停在旧集。
                        //   1445 日志 14:01:31 实证：集号已对（newEp=第2集/expected=2），
                        //   但 `migrate … ep=34 -> … ep=第2集 oldTime=80491` 把刚读到的
                        //   第2集 266838ms 覆盖成旧第34集的 80491ms。
                        //   ★ r233：不再要求同名记录与在播源同源 —— 不依赖「playNote 与 live 锚不同」
                        //   才触发：只要 fallbackResult 且 live 快照有效、且名字就是 live 锚，
                        //   就把 oldRecord 整个指向「当前在播的旧源」（含 sourceKey/id：迁移里的
                        //   getRecord/trim/搬行/删行都以它为准）。同名记录来自别的源时打
                        //   liveAnchor oldCoord rehome 日志。
                        //   口径（用户 2026-12-31）：「以最近一次实际播放的进度为准」—— 当前在播
                        //   那一集（fallbackFrom*）就是最近一次实际播放；不按行上的 HLC 比较
                        //   （HLC 会被 migrateByVod 搬行时重新赋新，旧行反而可能“更新”）。
                        if (vodInfoRecord != null && fallbackResult && fallbackFromValid
                                && TextUtils.equals(fallbackFromName, liveAnchorName)) {
                            boolean sameOldSrc = TextUtils.equals(fallbackFromSourceKey, vodInfoRecord.sourceKey)
                                    && TextUtils.equals(fallbackFromVodId, vodInfoRecord.id);
                            if (!sameOldSrc) {
                                LOG.sw("[FB] liveAnchor oldCoord rehome rec="
                                        + vodInfoRecord.sourceKey + "/" + vodInfoRecord.id
                                        + " -> live=" + fallbackFromSourceKey + "/" + fallbackFromVodId
                                        + " ep=" + liveAnchorName);
                                vodInfoRecord.sourceKey = fallbackFromSourceKey;
                                vodInfoRecord.id = fallbackFromVodId;
                            }
                            vodInfoRecord.playFlag = fallbackFromFlag;
                            vodInfoRecord.playIndex = fallbackFromIndex;
                            vodInfoRecord.playNote = liveAnchorName;
                            LOG.sw("[FB] liveAnchor oldCoord flag=" + fallbackFromFlag
                                    + " index=" + fallbackFromIndex
                                    + " ep=" + liveAnchorName
                                    + " rec=" + vodInfoRecord.sourceKey + "/" + vodInfoRecord.id);
                        } else if (vodInfoRecord != null && fallbackResult) {
                            LOG.sw("[FB] liveAnchor oldCoordSkip fallbackFrom="
                                    + fallbackFromSourceKey + "/" + fallbackFromVodId
                                    + " fbName=" + fallbackFromName
                                    + " rec=" + vodInfoRecord.sourceKey + "/" + vodInfoRecord.id);
                        }

                        // 跨源换源：不同源的集数列表顺序/集数不一致，用历史记住的集数名重新映射到当前源
                        boolean positionResolvedByContent = (contentRescueIndex >= 0);
                        if (sameNameRestored && !TextUtils.isEmpty(vodInfo.playNote)) {
                            String flagBeforeRemap = vodInfo.playFlag;
                            int remapFallback = vodInfo.playIndex;
                            int mapped = remapPlayIndexFromNote(vodInfo.playNote, vodInfo.playIndex);
                            if (mapped >= 0) {
                                vodInfo.playIndex = mapped;
                                positionResolvedByContent = true;
                            } else {
                                vodInfo.playFlag = flagBeforeRemap;
                            }
                        }

                        if (!positionResolvedByContent) {
                            // remap 未给出内容级结果时，才用兜底集重定位；
                            // 否则会把 remap 算对的精确下标覆盖成"就近/裸下标"结果
                            restoreDetailFallbackEpisode();
                        }
                        // ★ v47 异步补位 —— 准备阶段。
                        //   本次跨域换算若因「主线程禁止同步联网」被放弃（见
                        //   tryResolveCrossDomainNow），落点就只剩"按序兜底"这一猜，
                        //   需要在 jumpToPlay() 之后交给异步通道补正。
                        //   ⚠ 旧源集名必须**在此刻**抓：r210 把本轮复位点挪到了同集守卫之后
                        //   （见下方 detailFallbackConfirmed=true 处），那里会走 resetDetailFallback(true)
                        //   把 detailFallbackEpisode 快照清空，所以这里必须先取走。
                        final String backfillFromName =
                                (detailFallbackEpisode != null && !TextUtils.isEmpty(detailFallbackEpisode.name))
                                        ? detailFallbackEpisode.name
                                        : (fallbackFromValid ? fallbackFromName : "");
                        // 读后即清：避免陈旧标志外溢到下一次落点
                        final boolean backfillNeeded = crossDomainSyncSkipped;
                        crossDomainSyncSkipped = false;
                        // ★ r210：本轮复位不能放在这里。
                        //   下面是「候选详情已带回剧集」的渲染准备段，但候选是否真的可用还没定论——
                        //   同集守卫在后面（detailFallbackConfirmed=true 处）才判定。旧实现在这里就调
                        //   resetDetailFallbackKeepCache()，守卫一旦拒绝（alignNoEpisode），会话标志
                        //   detailFallbackActive 已被清成 false：下一个候选既不挂单候选超时、也不以
                        //   fallback 身份请求（直接命中内存缓存），回包再被观察者静默丢弃 →
                        //   「获取中…」永久停摆（星际穿越 2026-11-11 18:35，MATCHING 卡 41.9s）。
                        //   复位统一挪到守卫通过之后，见 detailFallbackConfirmed=true 处。

                        // 线路回退：remapPlayIndexFromNote 可能改写 playFlag、或该线路列表为 null，
                        // 这里兜底回退到第一条有效线路，避免 seriesMap.get() 返回 null 导致 NPE
                        List<VodInfo.VodSeries> playingSeriesList = vodInfo.seriesMap.get(vodInfo.playFlag);
                        if (playingSeriesList == null || playingSeriesList.isEmpty()) {
                            for (String flagKey : vodInfo.seriesMap.keySet()) {
                                List<VodInfo.VodSeries> candidate = vodInfo.seriesMap.get(flagKey);
                                if (candidate != null && !candidate.isEmpty()) {
                                    vodInfo.playFlag = flagKey;
                                    playingSeriesList = candidate;
                                    break;
                                }
                            }
                        }
                        if (playingSeriesList == null || playingSeriesList.isEmpty()) {
                            // 整部影片没有任何有效线路：走空态，不要继续往下走
                            // r210：这条 early-return 在「复位点后移」之后也要自己收尾，
                            //   否则会话标志会挂着一个已经不可能有结果的候选。
                            resetDetailFallbackKeepCache();
                            showEmpty();
                            return;
                        }
                        vodInfo.playIndex = clampIndex(vodInfo.playIndex, playingSeriesList);

                        // 切源前先把实时播放位置落盘，否则迁移读到的是滞后值/0
                        if (playFragment != null) playFragment.saveCurrentProgressNow();
                        syncActualPlayingIntoVodInfo();
                        captureLivePlaybackSnapshot();

                        // syncActualPlayingIntoVodInfo 可能用预览对象的 playIndex 覆盖，
                        // 与当前线路长度未必匹配，迁移前必须重新钳位
                        vodInfo.playIndex = clampIndex(vodInfo.playIndex, playingSeriesList);
                        VodInfo.VodSeries currentEpisode = playingSeriesList.get(vodInfo.playIndex);

                        // 迁移一致性守卫：定位到的集与期望集（同名记录的 playNote / 快照集名）集数号不一致时，
                        // 说明定位可能错位（如"特别篇"导致整体后移），宁可不迁移，也不能把时间盖到错误的集上
                        //
                        // ★ 跨域安全：旧源是期数式（第2期上）、新源是日期式（20260411上）时，
                        //   两者的 extractEpisodeNumber 量纲不同（2 vs 20260411），直接比数值恒不相等，
                        //   会把本来正确的"跨域定位"误判为错位 → 整条时间迁移被跳过 → 用户看到"切对了集但时间归零"。
                        //   改用 EpisodeNameMatcher.positionTrustedAcrossDomain：跨域一律放行，同域才严格比序号。
                        String expectedName = sameNameRestored && vodInfoRecord != null ? vodInfoRecord.playNote : "";
                        if (liveAnchorOverride) {
                            // ★ r231：上面已把 vodInfo.playNote 改成 live 锚并据此重定位；
                            //   期望集名/守卫也要跟着用 live 锚，否则会拿旧记录的 playNote 放行错集。
                            expectedName = liveAnchorName;
                        }
                        // ★ r152：历史记录存在但 playNote 为空时，若本次 restore 是「无内容匹配」
                        //   落到 0 号位，仍要退回切源前实际播放快照，让 alignNoEpisode 拒绝该源；
                        //   不能因为同名记录的空字段把期望集名清空，否则 0 号位会被直接迁移。
                        //   注意：只有 restore 失败才启用，正常内容级 restore（如 r151 的
                        //   第20260820期下→一公选歌组队下）不能被名字级守卫误拦。
                        //   读后即清：本标记只服务这一次迁移守卫，不能让「上一轮无匹配」
                        //   外溢到后续线路切换/下一轮切源，把正常源误判成错源。
                        if (detailFallbackRestoreNoContentMatch) {
                            if (TextUtils.isEmpty(expectedName) && fallbackFromValid) {
                                expectedName = fallbackFromName;
                            }
                            detailFallbackRestoreNoContentMatch = false;
                        }
                        // ★ r164：切源链候选（fallbackResult=true）若同名记录拿不到 playNote（expectedName 为空），
                        //   必须退回「切源前实际在播的那一集」（backfillFromName，已在 1472 行 reset 前抓取），
                        //   否则下面 1606 的 alignNoEpisode 守卫会因 expectedName 为空被整体跳过，
                        //   restoreDetailFallbackEpisode 的就近/裸下标落点（EpisodeMatchCore L1.5/同域 order）
                        //   会把「集名域对不上」的错源放到错误的集上播放
                        //   （2026-11-04 日志：17-量子 id=4933 E日期式列表被放行播 E05.200202，而非目标 20100711期）。
                        //   只补空值，不覆盖同名记录现成的 playNote；fallbackResult=false（首次进入/手动选源）不受影响。
                        if (fallbackResult && TextUtils.isEmpty(expectedName) && !TextUtils.isEmpty(backfillFromName)) {
                            expectedName = backfillFromName;
                            if (LOG.isDebugEnabled()) {
                                LOG.dbg("[FB] fbExpected snapshotFallback source=" + sourceKey
                                        + " id=" + vodId + " expected=" + expectedName);
                            }
                        }
                        // ★ r165：治「被污染的同名记录自我确认」。若同名记录现成的 playNote 与
                        //   「切源前实际在播」的那一集（backfillFromName：快照/旧源集名）日期冲突，
                        //   说明采信到的记录来自「另一部被错标成同名」的错误合集（如 290 集、E01.200105
                        //   起的 2020 版），其 playNote 与候选自身落点自洽，会让下方守卫「自我确认」放行。
                        //   以切源前快照为权威锚覆盖它，逼出 alignNoEpisode 拒绝。
                        //   仅当两侧日期都可解析且不同才覆盖：跨域/标题式/纯期号（dateOf 无法解析）不受影响；
                        //   也正因如此，本纠偏只在「纯 方案3（不写历史）」不足以清掉设备上既有脏记录时才起作用。
                        if (fallbackResult && !TextUtils.isEmpty(expectedName) && !TextUtils.isEmpty(backfillFromName)) {
                            int expDate = EpisodeNameMatcher.dateOf(expectedName);
                            int anchorDate = EpisodeNameMatcher.dateOf(backfillFromName);
                            if (expDate > 0 && anchorDate > 0 && expDate != anchorDate) {
                                LOG.sw("[FB] fbExpected anchorOverride keep=" + expectedName
                                        + " -> anchor=" + backfillFromName
                                        + " source=" + sourceKey + " id=" + vodId);
                                expectedName = backfillFromName;
                            }
                        }
                        boolean positionTrusted = EpisodeNameMatcher.positionTrustedAcrossDomain(
                                expectedName, currentEpisode.name);
                        // ★ r239：同日「分P标签」等价（情况1）时，位置语义相同 ⇒ 进度可 1:1 搬运。
                        //   例：旧源 20261219下、新源 第20261219期（当天都只有一期）；
                        //   或旧源 上/下 两条、新源 上 + 无标记 两条（无标记视为缺的下）。
                        //   不加这一句，positionTrusted=false 会让 migratePlaybackTimeFromOldSource
                        //   以 untrustedPos 跳过迁移 —— 切过去了但进度从头开始。
                        if (!positionTrusted && sameDayGroupEquivalent(
                                expectedName, currentEpisode.name)) {
                            positionTrusted = true;
                            LOG.sw("[FB] positionTrustedByDayGroup expected=" + expectedName
                                    + " actual=" + currentEpisode.name);
                        }

                        // ★★ v99-r76：该源到底有没有「当前正在看的那一集」？
                        //   口径（用户定稿）：**日期对不上就不是同一集** ⇒ 不该在这个源上就近猜一集播放。
                        //   · expectedName 为空 ⇒ 没有"当前这一集"的概念（首次进入/无快照）⇒ 放行
                        //   · 用户指定的源（搜索页点卡片 / 历史点卡片，fallbackResult=false）
                        //     ⇒ 暂停播放 + 提示「该源没有当前这一集」，不去乱切别的源
                        //   · 切源队列（fallbackResult=true）⇒ 软失败续切下一个源（独立预算 12 次 + 20s 墙钟封顶，r106）
                        //   · 预算耗尽 ⇒ 提示「没有其他源包含这一集」并停止（不播任何内容）
                        boolean sameEpisodeConfirmed;
                        // ★ r119 方案B：电影单片/多版本（集数≤4 且 名字含画质/语言/版本格式词）不走非正片守卫。
                        //   否则对 "HD中字" 类：isNonMainEntryName=true → findIndexForNonMain 恒 -1 → alignNoEpisode 拦死整类电影
                        //   （实测《呼啸山庄》id=11807 expected=HD中字 actual=HD中字 仍被判"该源没有该集"，全程 firstFrame=0）。
                        // ★ r228：单片电影的通用占位集名「播放 / 在线播放」也算电影主片标签
                        //   （1218 日志 Clun 的《楚门的世界》《敦煌英雄》单条集名=播放）。
                        int movieEpisodeCount = countSeriesEpisodes(vodInfo);
                        boolean expectedIsMovie = EpisodeNameMatcher.isMovieMain(
                                expectedName, movieEpisodeCount)
                                || (EpisodeNameMatcher.isGenericPlayLabel(expectedName)
                                    && movieEpisodeCount > 0
                                    && movieEpisodeCount <= EpisodeNameMatcher.MOVIE_LINE_MAX_EPISODES);
                        // ★ r157：先判「电影单片同集」再走分支。
                        //   原因：纯片名（如「九门」）在 isMainFeatureEntry 里是 false，
                        //   isNonMainEntryName(expectedName)=true，而 isMovieMain 又因
                        //   isMovieFormatName("九门")=false 导致 expectedIsMovie=false。
                        //   若先走非正片分支，会被 findIndexForNonMain 恒 -1 拦死，
                        //   r156 的电影单片分支永远到不了 —— 真机 1712 日志：手动切
                        //   2021《九门》各格式名都 movieSingleConfirm，但自动续切时
                        //   expected 变成纯片名「九门」，10 个同片源全 alignNoEpisode。
                        //   movieSingleCase 自带「目标单条/每条电影格式/同片名」约束，
                        //   非电影场景不会误命中，故可安全用它旁路非正片分支。
                        boolean movieSingleCase = isMovieSingleCase(
                                expectedName, currentEpisode.name, playingSeriesList, vodInfo);
                        if (!TextUtils.isEmpty(expectedName)
                                && EpisodeNameMatcher.isEpisodeRangeLabel(expectedName)) {
                            // ★ r135：区间合集条目（第1-20集 / 第61-82集完结）不是"一集"，
                            //   isSameEpisodeStrict 无域可解→false；findIndexForNonMain 按"同规范系列"比→恒 -1。
                            //   于是入口第-1.5层刚按完全同名定位到的 idx 会被这里全盘否掉
                            //   （实测《人世间 2024》11/11 次 rangeExact 命中仍全部 alignNoEpisode ⇒ 0 次 migrate）。
                            //   口径与入口短路一致：完全同名 = 同一条区间；不同名 = 双方分段切法不同，判"没有这一集"，不猜。
                            sameEpisodeConfirmed = TextUtils.equals(expectedName, currentEpisode.name);
                            LOG.sw("[FB] rangeConfirm expected=" + expectedName
                                    + " actual=" + currentEpisode.name + " -> " + sameEpisodeConfirmed);
                        } else if (!movieSingleCase
                                && !TextUtils.isEmpty(expectedName)
                                && EpisodeNameMatcher.isNonMainEntryName(expectedName)
                                && !expectedIsMovie) {
                            // ★ r118：非正片按「规范系列 + 同日期/同期号(锚表互译)」确证同一集。
                            //   跨轴（日期式↔期号式）在有混合锚表时可判；锚表缺失 → 不确证 → 拒绝，
                            //   绝不把"会员版"错就近猜成正片（实测会把 第20260511期会员版 播放成 第3期）。
                            String guardShow = TextUtils.isEmpty(detailFallbackAnchorTitle)
                                    ? vod_name : detailFallbackAnchorTitle;
                            sameEpisodeConfirmed = EpisodeNameMatcher.findIndexForNonMain(
                                    expectedName,
                                    java.util.Collections.singletonList(currentEpisode.name),
                                    guardShow) == 0;
                        } else {
                            // ★ r156：电影单片切源——目标线路每条都是画质/语言/版本标签
                            //   （正片 / TC / TC中字 / HD中字 / HD国语版…），且当前集名是
                            //   电影格式名（HDTC中字v2）或纯片名（九门）时，按「同一部电影」
                            //   确证，不再把单条目标退化成「expectedName == currentName」字面比较。
                            //   身份判据用 FilmIdentity.isSameFilmStrict：年份/导演都未知时
                            //   不自动切（用户 m02771 拍板），同名翻拍用硬冲突拉黑。
                            if (movieSingleCase) {
                                // r209：电影单片的候选集名与目标集名一致（或候选本身就是同格式标签）时，
                                //   直接确证「同一部电影」，不再走年份/导演身份自举——否则首个候选只记种子、
                                //   必然返回 false，整类电影（如《星际穿越》expected=HD中字 actual=HD中字）
                                //   会被 alignNoEpisode 逐个拒光，卡在「获取中」。身份比对只在标签不同时使用。
                                boolean movieLabelMatched = TextUtils.equals(expectedName, currentEpisode.name)
                                        || (expectedIsMovie
                                            && (EpisodeNameMatcher.isMovieFormatName(currentEpisode.name)
                                                || EpisodeNameMatcher.isGenericPlayLabel(currentEpisode.name)));
                                if (movieLabelMatched) {
                                    // 标签一致只免掉「身份不足就不切」这一条；已知的硬冲突（年份不同/导演交叉不上，
                                    //   即同名翻拍片）仍然拒绝——否则《倩女幽魂》1987 与 2011 会被当成同一部。
                                    int refY = detailFallbackRefVideo == null ? 0 : detailFallbackRefVideo.year;
                                    String refD = detailFallbackRefVideo == null
                                            ? "" : (detailFallbackRefVideo.director == null ? "" : detailFallbackRefVideo.director);
                                    if (refY <= 0 && TextUtils.isEmpty(refD) && movieIdentityBootstrapSet) {
                                        refY = movieIdentityBootstrapYear;
                                        refD = movieIdentityBootstrapDirector;
                                    }
                                    int tgtY = vodInfo == null ? 0 : vodInfo.year;
                                    String tgtD = vodInfo == null
                                            ? "" : (vodInfo.director == null ? "" : vodInfo.director);
                                    boolean labelConflict = (refY > 0 || !TextUtils.isEmpty(refD))
                                            && FilmIdentity.isSameFilmConflict(refY, refD, tgtY, tgtD);
                                    if (labelConflict) {
                                        sameEpisodeConfirmed = false;
                                        detailFallbackDeadKeys.add(getDetailFallbackKey(sourceKey, vodId));
                                        LOG.sw("[FB] movieSingleSameLabelConflict expected=" + expectedName
                                                + " actual=" + currentEpisode.name
                                                + " refY=" + refY + " tgtY=" + tgtY
                                                + " refDirector=" + refD + " tgtDirector=" + tgtD
                                                + " -> false");
                                    } else {
                                        sameEpisodeConfirmed = true;
                                        LOG.sw("[FB] movieSingleSameLabel expected=" + expectedName
                                                + " actual=" + currentEpisode.name
                                                + " refY=" + refY + " tgtY=" + tgtY + " -> true");
                                    }
                                } else {
                                    sameEpisodeConfirmed = confirmMovieSingleIdentity(
                                            expectedName, currentEpisode.name,
                                            sourceKey, vodId, vodInfo, fallbackResult);
                                }
                            } else {
                                // ★ r141：同集确认升级为「列表级」。
                                //   原名级 isSameEpisodeStrict 只比日期/期号/显式分段，认不出
                                //   同日多分段写法（20261022-02 ≡ 第20261022期下、20261022第2期 ≡ 20261022中），
                                //   实测一次手动切源 6 个候选源全被误判 alignNoEpisode、一个都没切过去。
                                sameEpisodeConfirmed = confirmSameEpisodeInList(
                                        expectedName, currentEpisode.name, playingSeriesList);
                            }
                        }
                        // ★ r166：上/下 分P守卫——即使名字级判定误判同集，只要与「切源前实际在播集」
                        //   的上/下 冲突（如把『一公挑战赛（下）』按位置落成『…（上）』），就判为不同集，
                        //   拒绝按位置误落（1724 披荆斩棘2026 日志）。空锚/两侧无分P标记时不影响。
                        //   ★ r239：先给「同日分P标签等价」让路 —— 单侧有标记、另一侧无标记，
                        //   但两边是同一集的不同写法时（情况1），这不是冲突。
                        boolean partConflict = fallbackResult
                                && !TextUtils.isEmpty(detailFallbackAnchorEpisode)
                                && episodePartConflicts(detailFallbackAnchorEpisode, currentEpisode.name);
                        if (partConflict && sameDayGroupEquivalent(
                                detailFallbackAnchorEpisode, currentEpisode.name)) {
                            partConflict = false;
                            LOG.sw("[FB] partEquiv source=" + sourceKey + " id=" + vodId
                                    + " anchor=" + detailFallbackAnchorEpisode
                                    + " actual=" + currentEpisode.name);
                        }
                        // ★ r218：补一道已知绕过口 —— expectedName 为空时旧判据整体失效
                        //   （`!TextUtils.isEmpty(expectedName) && ...` 短路为 false）。此时若
                        //   restoreDetailFallbackEpisode() 已经判定「本线路没有内容级匹配」，
                        //   就不要再放行：宁可拒这个源，也不按 index 0 猜一集播出去。
                        boolean anchorMissingButNoMatch = TextUtils.isEmpty(expectedName)
                                && detailFallbackRestoreNoContentMatch;
                        // ★ r239：双编号自相矛盾守卫（用户 0102 口径）。
                        //   条目名同时给了日期和期号（如「20260320(第2期上)」），若日期表里
                        //   该日期**多数源**支持的期号与此处显式期号不一致 ⇒ 无法确定以谁为准
                        //   ⇒ 跳过该源（宁可不切，不错切）。
                        //   只在「已经有较多证据」时才会判出（见 isSelfContradictoryDualNumbering
                        //   内部的多数票门槛），冷启动无票时一律放行，不会误杀。
                        boolean dualContradict = false;
                        String dualProbe = TextUtils.isEmpty(expectedName)
                                ? detailFallbackAnchorEpisode : expectedName;
                        if (!TextUtils.isEmpty(dualProbe) && !TextUtils.isEmpty(vod_name)) {
                            int dualDate = EpisodeNameMatcher.dateOf(dualProbe);
                            // ★ 注意：这里用 extractOrdinal 而不是 leadingOrdinalOf ——
                            //   后者只认"紧跟期/集"的标准写法，对「第 143 集 20260320(第2期上)」
                            //   这种带空格的写法返回 -1，会让整个守卫失效。
                            int dualOrd = EpisodeNameMatcher.extractOrdinal(dualProbe);
                            // 「第 143 集 20260320(第2期上)」的主期号是 143（集号），
                            // 真正参与日期对应的是括号里的「第2期」，故取次期号。
                            int dualSecond = EpisodeNameMatcher.secondaryOrdinal(dualProbe, dualOrd);
                            int ordForCheck = dualSecond > 0 ? dualSecond : dualOrd;
                            if (dualDate > 0 && ordForCheck > 0 && ordForCheck < 1000
                                    && EpisodeNameMatcher.isSelfContradictoryDualNumbering(
                                            vod_name, dualDate, EpisodeNameMatcher.extractPart(dualProbe), ordForCheck)) {
                                dualContradict = true;
                                LOG.sw("[FB] dualContradict source=" + sourceKey + " id=" + vodId
                                        + " ep=" + dualProbe + " date=" + dualDate
                                        + " declOrd=" + ordForCheck
                                        + " tableOrd=" + EpisodeNameMatcher.lookupOrdinalOfDate(
                                                vod_name, dualDate, EpisodeNameMatcher.extractPart(dualProbe)));
                            }
                        }
                        if ((!TextUtils.isEmpty(expectedName) && !sameEpisodeConfirmed) || partConflict
                                || anchorMissingButNoMatch || dualContradict) {
                            LOG.sw("[FB] alignNoEpisode source=" + sourceKey + " id=" + vodId
                                    + " expected=" + (TextUtils.isEmpty(expectedName) ? detailFallbackAnchorEpisode : expectedName)
                                    + " actual=" + currentEpisode.name
                                    + " partConflict=" + partConflict
                                    + " dualContradict=" + dualContradict
                                    + " userPicked=" + (fallbackResult ? 0 : 1)
                                    + " alignFailover=" + switchSession.alignFailover());
                            detailFallbackLoadingCandidate = false;
                            llLayout.removeCallbacks(detailFallbackDetailTimeout);
                            if (!fallbackResult) {
                                // 用户指定的源 ⇒ 暂停并提示，不擅自换到别的源
                                Toast.makeText(DetailActivity.this,
                                        "该源没有当前这一集", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            boolean alignBudgetExhausted = !switchSession.canAlignFailover(
                                    DETAIL_FALLBACK_MAX_ALIGN_FAILOVER,
                                    DETAIL_FALLBACK_ALIGN_MAX_MS);
                            if (alignBudgetExhausted) {
                                Toast.makeText(DetailActivity.this,
                                        detailFallbackHadEpisodePlaybackFail
                                                ? "已找到含该集的源，但播放失败，请稍后重试"
                                                : "没有其他源包含这一集",
                                        Toast.LENGTH_SHORT).show();
                                finishDetailFallbackWithoutResult();
                                return;
                            }
                            switchSession.noteAlignFailover();
                            detailFallbackSoftTriedKeys.add(sourceKey);
                            loadNextDetailFallbackSource();
                            return;
                        }
                        // ★ r210：守卫已通过，这一刻才算「本轮切源真正成功」——此时才复位本轮状态机。
                        //   保留候选池与仍在跑的批处理（用 resetDetailFallback() 会 cancelTag 把批处理掐死，
                        //   导致缓存永远只有第一个源 → 下次点击只能切回它）。
                        //   放在守卫之前会让被拒候选把会话标志清掉，制造「获取中…」永久停摆。
                        resetDetailFallbackKeepCache();
                        // ★ r165：本候选已通过同集确认守卫（或被判定无需守卫），允许其后续
                        //   insertVod 正常写历史/合并同名记录（此时 playNote 才是可信落点）。
                        detailFallbackConfirmed = true;
                        // r189（B2）：确认通过后才弹「站点切换至X」—— 此刻切源真的成立。
                        if (!TextUtils.isEmpty(pendingSwitchSourceName)) {
                            Toast.makeText(DetailActivity.this,
                                    "站点切换至" + pendingSwitchSourceName, Toast.LENGTH_SHORT).show();
                            pendingSwitchSourceName = null;
                        }

                        // ★ r222：迁移块入口无条件打点 —— 保证「有进必有痕」。
                        //   真机 2148 有两个「切源后 rec=0」却连 migrateSkip 都没有的实例
                        //   （21:50:10 起义、21:51:15 现在就出发），无法判断是没进迁移段、
                        //   还是进了但静默返回。这行把「进没进 + 三个判据取值」先钉死。
                        LOG.sw("[FB] migrateEnter src=" + sourceKey + "/" + vodId
                                + " flag=" + vodInfo.playFlag + " index=" + vodInfo.playIndex
                                + " newEp=" + (currentEpisode == null ? "null" : currentEpisode.name)
                                + " expected=" + expectedName
                                + " sameNameRestored=" + sameNameRestored
                                + " fallbackFromValid=" + fallbackFromValid
                                + " positionTrusted=" + positionTrusted
                                + " fallbackResult=" + fallbackResult
                                + " vodInfoRecord=" + (vodInfoRecord == null ? "null"
                                    : vodInfoRecord.sourceKey + "/" + vodInfoRecord.id
                                      + " note=" + vodInfoRecord.playNote));
                        // 跨源换源：把旧源记住的剧集内播放时间迁移到当前源对应集数，避免切源后时间记忆丢失
                        if (sameNameRestored) {
                            if (positionTrusted) {
                                migratePlaybackTimeFromOldSource(sourceKey, vodId, vodInfo.playFlag, vodInfo.playIndex,
                                        currentEpisode.name, vodInfoRecord,
                                        PlayProgressManager.collectAllEpisodeNames(vodInfo),
                                        PlayProgressManager.collectEpisodeCoords(vodInfo, vodInfo.playFlag));
                            } else {
                                // ★ r218d：不再静默跳过。
                                //   真机 1525：切到 Clun📚在线_创享/161859 时**一行 migrate 都没有**，
                                //   紧接着 progressRead rec=0 ⇒ 用户看到「切源后从头播」。
                                //   原实现在 positionTrusted=false 时整段跳过且不打日志，无法排查。
                                LOG.sw("[FB] migrateSkip reason=untrustedPos"
                                        + " expected=" + expectedName
                                        + " actual=" + currentEpisode.name
                                        + " from=" + (vodInfoRecord == null ? "" :
                                            vodInfoRecord.sourceKey + "/" + vodInfoRecord.id)
                                        + " -> " + sourceKey + "/" + vodId);
                                migrateProgressByNameOnly(sourceKey, vodId, vodInfo, vodInfoRecord);
                            }
                        } else if (fallbackFromValid) {
                            if (positionTrusted) {
                                migratePlaybackTimeFromOldSource(sourceKey, vodId, vodInfo.playFlag, vodInfo.playIndex,
                                        currentEpisode.name, null,
                                        PlayProgressManager.collectAllEpisodeNames(vodInfo),
                                        PlayProgressManager.collectEpisodeCoords(vodInfo, vodInfo.playFlag));
                            } else {
                                LOG.sw("[FB] migrateSkip reason=untrustedPos(noRecord)"
                                        + " expected=" + expectedName
                                        + " actual=" + currentEpisode.name
                                        + " -> " + sourceKey + "/" + vodId);
                            }
                        } else {
                            // ★ r218e：第三条路径 —— 两个守卫<b>同时为假</b>时原实现整段静默跳过。
                            //
                            //   真机 1608 铁证：16:11:08 从 api_3/108350（进度 1902803ms ≈ 31分42秒）
                            //   切到 Clun📚在线_创享/161859，日志里**一行 migrate 都没有**
                            //   （连 migrateSkip 都没有），紧接着 progressRead rec=0 ⇒ 从头播。
                            //   同场 11 次 switchStart 里只有 9 行 migrate，缺的两次就是这条路径。
                            //
                            //   这里至少把「为什么没迁」记下来，并尝试零猜测按集名兜底：
                            //   只要 fallbackFrom* 快照可用就有锚（不看 sameNameRestored）。
                            LOG.sw("[FB] migrateSkip reason=noAnchor"
                                    + " sameNameRestored=" + sameNameRestored
                                    + " fallbackFromValid=" + fallbackFromValid
                                    + " vodInfoRecord=" + (vodInfoRecord == null ? "null"
                                        : vodInfoRecord.sourceKey + "/" + vodInfoRecord.id)
                                    + " expected=" + expectedName
                                    + " actual=" + currentEpisode.name
                                    + " -> " + sourceKey + "/" + vodId);
                            migrateProgressByNameOnly(sourceKey, vodId, vodInfo, vodInfoRecord);
                        }
                        // ★ r227：切源已确认（同集守卫通过、进度也已迁完）→ 立刻把当前源写进历史
                        //   并合并上一跳，不再等首帧 / 10s 保护窗超时。
                        //   旧行为：migrate 已把旧源进度行搬到新源并整体删掉旧行，而新源的历史记录
                        //   要等 onPlaybackStarted()（优先）或 guard 超时才落库；若用户在这几秒内
                        //   再次切源，详情页按同名记录只能找到旧源那条（getLatest()=null），
                        //   playNote 为空 → migrateSkip oldEpNameEmpty → 新源从第 1 集 0:00 起播。
                        //   （1119 日志 11:20:18→11:20:23 《我不是大师》：7ced/179117 首帧未到，
                        //    用户 4.4s 后切到 zfe2/51255，vodInfoRecord=api_3/106331 note= 空 → 进度 2508233 丢失。）
                        //   仅对「切源候选 + 有旧记录/旧播放快照」生效；新片首进仍走“起播成功才落库”。
                        if (fallbackResult
                                && (sameNameRestored || fallbackFromValid)
                                && !TextUtils.isEmpty(sourceKey) && !TextUtils.isEmpty(vodId)) {
                            LOG.sw("[FB] histWriteEarly src=" + sourceKey + "/" + vodId
                                    + " from=" + switchFromSourceKey + "/" + switchFromVodId);
                            insertVod(sourceKey, vodInfo);
                        }
                        
                        int flagScrollTo = 0;
                        for (int j = 0; j < vodInfo.seriesFlags.size(); j++) {
                            VodInfo.VodSeriesFlag flag = vodInfo.seriesFlags.get(j);
                            if (flag.name.equals(vodInfo.playFlag)) {
                                flagScrollTo = j;
                                flag.selected = true;
                            } else
                                flag.selected = false;
                        }
                        //设置播放地址
                        setTextShow(tvPlayUrl, "播放地址：", playingSeriesList.get(vodInfo.playIndex).url);
                        seriesFlagAdapter.setNewData(vodInfo.seriesFlags);
                        mGridViewFlag.scrollToPosition(flagScrollTo);

                        com.github.tvbox.osc.util.PerfTrace.begin("detail.refreshList");
                        refreshList();
                        com.github.tvbox.osc.util.PerfTrace.end("detail.refreshList");
                        if (showPreview) {
                            llPlayerFragmentContainer.setVisibility(View.VISIBLE);
                            llPlayerFragmentContainerBlock.setVisibility(View.VISIBLE);
                            toggleSubtitleTextSize();
                            // ★ r163：把起播（建预览 PlayFragment + WebView 解析）推迟到详情页首帧之后再执行，
                            //   让详情先渲染出首帧、再在空闲时加载预览，消除进详情时的一次大卡顿（Davey>1.9s）。
                            postAfterFirstFrame(new Runnable() {
                                @Override
                                public void run() {
                                    jumpToPlay();
                                }
                            });
                        }
                        // ★ v47 异步补位 —— 触发点。
                        //   放在 jumpToPlay() 之后：此刻 playFlag / playIndex 才是最终落点，
                        //   而且"是否已起播"可以被 applyOnlineResolvedIndex 判到。
                        //   其余门控（在线开关 / 必须跨域 / 当前名须含日期 / 目标列表≥2）
                        //   全部由 tryOnlineCrossDomainResolve 自己承担，此处只答"该不该补"。
                        if (backfillNeeded && !TextUtils.isEmpty(backfillFromName)) {
                            LOG.sw("[FB] onlineBackfill schedule from=" + backfillFromName
                                    + " -> " + vodInfo.playFlag + "/" + vodInfo.playIndex);
                            tryOnlineCrossDomainResolve(backfillFromName, vodInfo.playFlag,
                                    playingSeriesList, vodInfo.playIndex);
                        }
                        // startQuickSearch();
                    } else {
                        mGridViewFlag.setVisibility(View.GONE);
                        mGridView.setVisibility(View.GONE);
                        tvSeriesGroup.setVisibility(View.GONE);
                        // ★ 索引源永远没有 seriesMap：「立即播放」不能跟着空剧集分支一起藏，
                        //   它是索引源下的"自动找片"入口（tvPlay 点击的 indexOnlyDetail 分支）。
                        //   applyIndexOnlyUi 在本分支之前已执行，indexOnlyDetail 此处已就位。
                        tvPlay.setVisibility(indexOnlyDetail ? View.VISIBLE : View.GONE);
                        mEmptyPlayList.setVisibility(indexOnlyDetail ? View.GONE : View.VISIBLE);
                        // ★ 详情判空（movie 有值但 seriesMap 为空）也要先把站点指示刷出来。
                        // 切源时这是常见情况：某些源的详情接口返回结构不符合预期，
                        // 但它的播放线路其实是好的。老逻辑直接走 handleNoPlayableDetail()
                        // 自动续切下一个源，页面一个字节都不更新 —— 用户看到画面在变、
                        // 文字却纹丝不动，必然以为"没切成功"而反复点击。
                        //
                        // 此刻剧集区已被 mEmptyPlayList 占位（点不到集数/线路），
                        // 所以只改「来源」不会造成"来源与剧集不一致"的误导。
                        if (detailFallbackActive || detailFallbackLoadingCandidate) {
                            showDetailFallbackIndicators(sourceKey,
                                    detailFallbackCacheVideo(detailFallbackAnchorTitle, sourceKey));
                            // 详情**已成功返回**、但该源没有可播剧集 → 这是「确认不可用」，
                            // 不是网络抖动。记入 DeadKeys，本圈与后续各圈都跳过它，
                            // 免得一圈又一圈地反复试同一个空站（这正是轮转"停不下来"的原因之一）。
                            // 注意判定条件：必须是 detailFallbackActive（切源会话内），
                            // 避免把正常进详情页的空结果也记成拉黑。
                            // ★ 写入粒度必须与轮转侧的读取粒度一致：轮转按「源|影片id」
                            //   精确匹配（见 scanOrderedSources / detailFallbackFirstAliveId），这里若只写
                            //   sourceKey，黑名单永远命中不了 —— 空站会被一圈又一圈地
                            //   反复试，这正是「切源停不下来 / 只在两三个站来回」的根因。
                            LOG.sw("[FB] dead source=" + sourceKey + " id=" + vodId
                                    + " reason=noSeries");
                            detailFallbackDeadKeys.add(getDetailFallbackKey(sourceKey, vodId));
                        }
                        handleNoPlayableDetail();
                    }
                } else {
                    if (detailFallbackLoadingCandidate) {
                        // ★ 先刷站点指示，再复位 ← 顺序不能反：
                        // detailFallbackLoadingCandidate 是「本次响应属于切源请求」的唯一凭据，
                        // 必须先据它把页面画出来，复位后再判断就晚了。
                        showDetailFallbackIndicators(sourceKey,
                                detailFallbackCacheVideo(detailFallbackAnchorTitle, sourceKey));
                        detailFallbackLoadingCandidate = false;
                        detailFallbackDetailTimedOut = true;
                        llLayout.removeCallbacks(detailFallbackDetailTimeout);
                        if (!consumeFailoverBudget("emptyDetail")) {
                            return;
                        }
                        loadNextDetailFallbackSource();
                        return;
                    }
                    handleEmptyDetail(absXml);
                }
            }
        });
        sourceViewModel.detailFallbackSearchResult.observe(this, new Observer<AbsXml>() {
            @Override
            public void onChanged(AbsXml absXml) {
                onDetailFallbackSearchResult(absXml);
            }
        });
    }

    private String getHtml(String label, String content) {
        if (content == null) {
            content = "";
        }
        return label + "<font color=\"#FFFFFF\">" + content + "</font>";
    }

    private String  vod_picture="";
    private String  vod_name="";
    private void initData() {
        Intent intent = getIntent();
        if (intent != null && intent.getExtras() != null) {
            Bundle bundle = intent.getExtras();
            vod_name=bundle.getString("title", "");
            vod_picture=bundle.getString("picture", "");
            fromCollect = bundle.getBoolean("collect", false);
            // ★ P2-4：旧的「候选快照」Intent 通道已移除。
            //   它是「点击搜索结果那一刻的残缺快照」（聚合搜索仍在分批跑），
            //   且限 20 条、用严格 Equals 匹配，是下方标题路径的**真子集**。
            //   保留它只会白白承担 TransactionTooLargeException 风险，
            //   故写入侧（FastSearchActivity.putDetailFallbackCandidates）与
            //   此处读取侧一并删除；兼容性无损失 —— 标题路径拿到的永远是更全的集合。
            // ★ 新路径：从搜索会话的单一候选池读取最新集合（无快照残缺问题）
            String fallbackTitle = bundle.getString(EXTRA_DETAIL_FALLBACK_TITLE, "");
            if (!TextUtils.isEmpty(fallbackTitle)) {
                List<Movie.Video> poolCandidates = SearchSession.getShared().getCandidates(fallbackTitle);
                if (!poolCandidates.isEmpty()) {
                    // 同上：进来那一刻读到的池子是既有结果，不算「新命中」。
                    // 真正的「新命中」由 refreshFallbackCandidatesFromSession（切源前）
                    // 与 onDetailFallbackSearchResult（后台回流）置脏。
                    cacheDetailFallbackCandidates(vod_name, poolCandidates, false);
                }
            }
            // ★ v66：设定候选池的「片名锚」——进详情这一刻的片名原文，之后不随切源
            //   漂移（详见 detailFallbackAnchorTitle 注释）。空片名兜底为空串。
            if (!TextUtils.isEmpty(vod_name)) {
                detailFallbackAnchorTitle = vod_name.trim();
                // ★ v99-r56 取证：写法的不同写法应落到同一个池键（LOG.sw = TVBox-switch）
                LOG.sw("[FB] poolKey " + ShowTitleKey.familyKey(vod_name)
                        + " <- " + detailFallbackAnchorTitle);
            }
            loadDetail(bundle.getString("id", null), bundle.getString("sourceKey", ""));
        }
    }

    private void loadDetail(String vid, String key) {
        loadDetail(vid, key, false);
    }

    /**
     * 页面上是否已有可显示的详情内容（剧集列表非空）。
     *
     * <p>用于区分两种"加载中"：有内容时切源不打扰用户（不盖 Loading），
     * 无内容时必须有指示，否则就是"只有背景"的空页。</p>
     */
    private boolean hasRenderedDetail() {
        return mVideo != null && vodInfo != null
                && vodInfo.seriesMap != null && !vodInfo.seriesMap.isEmpty();
    }

    private void armDetailFirstLoadWatchdog() {
        detailFirstLoadPending = true;
        detailFirstLoadRetried = false;
        // r211：新一轮首屏加载 ⇒ 清掉「已转切源」记账，否则同一页第二次加载不会再兜底。
        detailNetFallbackStarted = false;
        lastNetErrorReplayed = null;
        // r212：预算扩展只在「一次进页」里给一次，重试不再续 —— 否则死源会被越拖越久。
        detailFirstLoadBudgetExtended = false;
        detailFirstLoadConnectCostMs = 0L;
        detailFirstLoadStartedAtMs = SystemClock.elapsedRealtime();
        scheduleDetailFirstLoadWatchdog(DETAIL_FIRST_LOAD_TIMEOUT_MS);
    }

    /**
     * r212：挂/改首屏看门狗，预算按「从现在起还剩多少」计算。
     *
     * <p>与直接 {@code postDelayed} 的区别：这里记下绝对到期时刻
     * ({@link #detailFirstLoadDeadlineMs})，慢建连补预算时要按「剩余」加，
     * 不能简单地把时长再拍一遍（那会变成 5s + 5s + 补的，越补越长）。
     * 同时受 {@link #DETAIL_FIRST_LOAD_TOTAL_MAX_MS} 绝对天花板约束。</p>
     */
    private void scheduleDetailFirstLoadWatchdog(long budgetMs) {
        long now = SystemClock.elapsedRealtime();
        long deadline = now + Math.max(0L, budgetMs);
        if (detailFirstLoadStartedAtMs > 0L) {
            long hardDeadline = detailFirstLoadStartedAtMs + DETAIL_FIRST_LOAD_TOTAL_MAX_MS;
            if (deadline > hardDeadline) {
                deadline = hardDeadline;
            }
        }
        detailFirstLoadDeadlineMs = deadline;
        llLayout.removeCallbacks(detailFirstLoadTimeout);
        llLayout.postDelayed(detailFirstLoadTimeout, Math.max(0L, deadline - now));
    }

    /**
     * r212：把「建连耗时」折算成首屏预算的补足额。
     *
     * <p>首屏 5s 是从进页起算的，而请求要先过 DNS+TCP+TLS。实测 Cloudflare 后的采集站
     * TLS 1.8–2.0s、建连 2.2–3.0s（22:18 日志 {@code api.wujinapi.com} /
     * {@code api.zuidapi.com}），留给源站响应只剩 0.9–2.8s，本来能通的源会被判超时切走。</p>
     *
     * <p><b>为什么要收敛</b>：无条件补足会让真死源等更久。这里只在
     * 「建连 ≥ {@link #DETAIL_SLOW_CONNECT_MS}」时补，补足额 = 建连耗时，
     * 上限 {@link #DETAIL_SLOW_CONNECT_GRANT_MAX_MS}，且<b>一次进页只补一次</b>：
     * 慢但能通的源拿回公平窗口，死源最多多等 4s（实测两者相加仍是
     * {@code 5s+2.2s} 与 {@code 5s+5s} 两档，不会叠加）。</p>
     *
     * <p>回调来自 OkHttp 线程，这里只做主线程投递，判定放到主线程做。</p>
     */
    private void onDetailConnectCost(String tag, long costMs) {
        if (!"detail".equals(tag)) {
            return;                 // 只认首屏/切源候选的详情请求，补拉用的是 prefetch_detail
        }
        // 回调来自 OkHttp 工作线程；llLayout 是判定与改预算的唯一入口，未就绪直接丢弃
        if (llLayout == null) {
            return;
        }
        final long cost = costMs;
        llLayout.post(new Runnable() {
            @Override
            public void run() {
                applyDetailConnectBudget(cost);
            }
        });
    }

    private void applyDetailConnectBudget(long costMs) {
        if (!detailFirstLoadPending || detailFirstLoadBudgetExtended) {
            return;
        }
        if (isFinishing() || isDestroyed() || hasRenderedDetail()) {
            return;
        }
        if (costMs < DETAIL_SLOW_CONNECT_MS) {
            return;
        }
        long remain = detailFirstLoadDeadlineMs - SystemClock.elapsedRealtime();
        if (remain <= 0L) {
            return;                 // 已经到点了，让看门狗按原逻辑收尾
        }
        long grant = Math.min(costMs, DETAIL_SLOW_CONNECT_GRANT_MAX_MS);
        detailFirstLoadBudgetExtended = true;
        detailFirstLoadConnectCostMs = costMs;
        LOG.i("[FB] firstLoadBudget extend connect=" + costMs + "ms +" + grant
                + "ms remain=" + remain + "ms src=" + sourceKey + " id=" + vodId);
        scheduleDetailFirstLoadWatchdog(remain + grant);
    }

    /**
     * r212：真的换一条连接重试首屏详情。
     *
     * <p><b>为什么旧实现等于没换</b>：{@code evictIdleConnections()} 只清<b>空闲</b>连接，
     * 而超时那一刻旧请求<b>仍在飞</b>（连接被占着，不是空闲）；即便拿到空闲连接，
     * HTTP/2 允许同一条连接多路复用，新请求也会挂回同一条。22:18 日志实证：
     * 首发 22:19:15.519 建连 2201ms 后挂住，`retry once (fresh conn)` 发出的第二个请求
     * <b>全程没有新的 tls/connect 日志</b>，最后两条 call 在同一毫秒被同一个
     * {@code cancelTag("detail")} 一起收走 —— 它们本就在同一条连接上。</p>
     *
     * <p>因此顺序必须是：<b>先取消在飞请求</b>（让连接变空闲）→ 清空闲连接池
     * （真正断开）→ 隔一小拍再发（等 cancel 的 socket 关闭落地），发前再清一次。</p>
     */
    private void retryDetailWithFreshConnection(final String reason) {
        // r212：切源会话一旦开始，候选请求也打 "detail" 标签；此时再 cancelTag("detail")
        //   会把正在飞的候选一起掐掉。首屏重试只属于「还没进切源」的阶段，这里加一道闸。
        if (detailFallbackActive) {
            LOG.i("[FB] detailRetry skipped: fallback active reason=" + reason
                    + " src=" + sourceKey + " id=" + vodId);
            // 交还给切源状态机：它有自己的候选超时/停摆看门狗，首屏看门狗不该再挂着
            detailFirstLoadPending = false;
            llLayout.removeCallbacks(detailFirstLoadTimeout);
            return;
        }
        try {
            OkGo.getInstance().cancelTag("detail");
        } catch (Throwable th) {
            th.printStackTrace();
        }
        OkGoHelper.evictIdleConnections();
        LOG.e("echo-detail-retry(" + reason + "), cancel in-flight then fresh conn: "
                + sourceKey + " " + vodId);
        // 预算里额外算上这一拍的等待，避免「等 150ms」被算进源站的响应时间
        scheduleDetailFirstLoadWatchdog(DETAIL_FIRST_LOAD_TIMEOUT_MS + DETAIL_FRESH_CONN_DELAY_MS);
        llLayout.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (!detailFirstLoadPending || hasRenderedDetail()) {
                    return;
                }
                // cancel 的 socket 关闭是异步的：这一拍之后连接大多已回到空闲池，再清一次才算断开
                OkGoHelper.evictIdleConnections();
                sourceViewModel.getDetail(sourceKey, vodId, false);
            }
        }, DETAIL_FRESH_CONN_DELAY_MS);
    }

    private void cancelDetailFirstLoadWatchdog() {
        detailFirstLoadPending = false;
        llLayout.removeCallbacks(detailFirstLoadTimeout);
    }

    /**
     * r207：详情请求网络失败（超时/断连/TLS 失败）时调用。
     *
     * <p>不立刻切源：先清空空闲连接、用新连接重试一次（5s 预算），仍失败才按既定策略切源。
     * 这样「旧长连接被静默掐断 / 边缘节点一时不回」这类瞬时故障可以原地恢复，
     * 不会把本来能播的片子当成“这个源没有”而切走。</p>
     */
    private void handleDetailNetworkError(AbsXml absXml) {
        // r211：同一个 AbsXml 实例被重复投递（LiveData 在页面重建/重新 observe 时会
        //   把最后一个值再发一次）不能算作「第二次网络失败」，否则 r211 的「立刻切源」
        //   会被一次重复投递误触发。postDetailNetError 每次都 new 一个实例，
        //   因此按引用判等即可区分「新的一次失败」与「同一个失败的重放」。
        if (absXml != null && absXml == lastNetErrorReplayed) {
            LOG.i("[FB] detailNetError replay ignored src=" + sourceKey + " id=" + vodId);
            return;
        }
        lastNetErrorReplayed = absXml;
        if (detailFallbackActive) {
            // 切源会话中：候选失败按既有候选失败流程走，避免卡死在这一条候选上。
            if (detailFallbackLoadingCandidate) {
                handleNoPlayableDetail();
            }
            return;
        }
        if (hasRenderedDetail()) {
            return;
        }
        if (!detailFirstLoadRetried) {
            detailFirstLoadRetried = true;
            detailFirstLoadPending = true;
            showLoadingTip(detailRetryTip());
            retryDetailWithFreshConnection("netError");
        } else {
            // ★ r211：第二次仍网络失败 ⇒ 立刻收尾，不再空等 5s 看门狗。
            //
            //   r207 在这里只打日志、等本次 5s 预算到点由看门狗统一切源，理由是
            //   「避免两次快速失败（如 TLS 抖动 / 连接被 reset）就把本来能播的片子切走」。
            //   但那份容错已经由上面的「换新连接重试一次」兑现了：第二次失败时链路上
            //   <b>没有任何请求在飞</b>，这 5 秒不会有新机会，只是纯粹的等待。
            //   真机 20:40:54.297「echo-detail-net-error twice」→ 20:40:59.257 才切源，
            //   白等 4.96s（《敦煌英雄》api_3 两次 ECONNREFUSED，各 28/29ms 就返回了）。
            //
            //   仍然保留「不立刻把片子判死」的语义：这里走的是既有切源流程
            //   （handleNoPlayableDetail → startDetailFallback），不是 showEmpty()，
            //   全网搜到能播的源照样会切过去并起播。
            LOG.e("echo-detail-net-error twice, fallback now: " + sourceKey + " " + vodId);
            detailFirstLoadPending = false;
            llLayout.removeCallbacks(detailFirstLoadTimeout);
            if (!detailNetFallbackStarted) {
                // 幂等：极端情况下（startDetailFallback 因片名缺失/无源早退，detailFallbackActive
                // 仍为 false）可能再来第三个 __NET__，不能重复弹 Toast / 重复开一轮搜索。
                detailNetFallbackStarted = true;
                Toast.makeText(DetailActivity.this, "详情加载失败，正在搜索其它片源…", Toast.LENGTH_SHORT).show();
                handleNoPlayableDetail();
            }
        }
    }

    /** r211：首屏二次网络失败已转切源，防止重复触发（见 handleDetailNetworkError）。 */
    private boolean detailNetFallbackStarted = false;
    /** r211：上一次处理过的 __NET__ 回包实例，用于识别 LiveData 重复投递（见 handleDetailNetworkError）。 */
    private AbsXml lastNetErrorReplayed = null;
    /** r212：首屏看门狗的绝对到期时刻（elapsedRealtime）；慢建连补预算按它算剩余。 */
    private long detailFirstLoadDeadlineMs = 0L;
    /** r212：本次进页首屏起点（elapsedRealtime），用于 {@link #DETAIL_FIRST_LOAD_TOTAL_MAX_MS} 硬顶。 */
    private long detailFirstLoadStartedAtMs = 0L;
    /** r212：本轮首屏是否已因「慢建连」补过预算（一次进页只补一次）。 */
    private boolean detailFirstLoadBudgetExtended = false;
    /** r212：本轮首屏观测到的建连耗时（诊断用）。 */
    private long detailFirstLoadConnectCostMs = 0L;
    /** r212：建连耗时监听（OkHttp 线程回调 → 投递到主线程判定）。 */
    private final NetEventListener.ConnectCostListener detailConnectCostListener =
            new NetEventListener.ConnectCostListener() {
                @Override
                public void onConnectCost(String tag, long costMs) {
                    onDetailConnectCost(tag, costMs);
                }
            };
    private boolean detailFirstLoadPending = false;
    private boolean detailFirstLoadRetried = false;
    private final Runnable detailFirstLoadTimeout = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (!detailFirstLoadPending || hasRenderedDetail()) {
                detailFirstLoadPending = false;
                return;
            }
            if (!detailFirstLoadRetried) {
                // r213：补上 r212-B 漏掉的第二种形态 —— 「建连一直不成功」。
                //   r212 把补预算挂在 connectEnd（建连成功）上，而 ys.cxkjg.cn 那种对端
                //   丢包/被墙的情况永远不会有 connectEnd，5s 预算照样被建连吃光
                //   （23:32 日志：connectFailed ... SocketTimeoutException ... after 8005ms，
                //   页面白等 12.45s）。这里在看门狗到点时再看一眼「还在不在建连、建了多久」。
                //   注意首屏看门狗只管「本页首屏」，进了切源会话就交给切源状态机，不再补。
                if (!detailFirstLoadBudgetExtended && !detailFallbackActive) {
                    long connectingMs = NetEventListener.detailConnectElapsedMs();
                    if (connectingMs >= DETAIL_SLOW_CONNECT_MS) {
                        long grant = Math.min(connectingMs, DETAIL_SLOW_CONNECT_GRANT_MAX_MS);
                        detailFirstLoadBudgetExtended = true;
                        detailFirstLoadConnectCostMs = connectingMs;
                        LOG.i("[FB] firstLoadBudget extend(connecting) +" + grant + "ms src="
                                + sourceKey + " id=" + vodId);
                        scheduleDetailFirstLoadWatchdog(grant);
                        return;
                    }
                }
                detailFirstLoadRetried = true;
                LOG.e("echo-detail-first-load timeout, retry once (fresh conn): " + sourceKey + " " + vodId);
                showLoadingTip(detailRetryTip());
                retryDetailWithFreshConnection("timeout");
            } else {
                detailFirstLoadPending = false;
                LOG.e("echo-detail-first-load timeout twice, fallback: " + sourceKey + " " + vodId);
                Toast.makeText(DetailActivity.this, "详情加载超时，正在搜索其它片源…", Toast.LENGTH_SHORT).show();
                handleNoPlayableDetail();
            }
        }
    };

    /**
     * 首屏 Loading 文案里的片名（带书名号）；片名缺失时返回空串，由各文案自己退化。
     */
    private String detailQuotedName() {
        return TextUtils.isEmpty(vod_name) ? "" : "《" + vod_name.trim() + "》";
    }

    private String detailFirstLoadTip() {
        String name = detailQuotedName();
        return TextUtils.isEmpty(name) ? "正在加载影片详情" : "正在加载" + name;
    }

    private String detailRetryTip() {
        String name = detailQuotedName();
        return TextUtils.isEmpty(name) ? "网络较慢，正在重新加载详情" : "网络较慢，正在重新加载" + name;
    }

    /**
     * r214：页面无内容时的「正在找片源」文案。
     *
     * <p>此处刻意<b>不</b>说「其它片源」。能用到这句话的唯一前提是
     * {@link #hasRenderedDetail()} 为 false，即本页<b>从来没有过可播内容</b>
     * （典型：豆瓣影视库这类索引源，{@code seriesMap} 恒空，点「立即播放」直接找源）。
     * 「其它」暗含「已有一个在播」，而这一刻连第一个都还没有，措辞与事实相反。
     *
     * <p>旧实现另有一个 {@code detailMatchingTip()}（「正在匹配其它片源」），与本方法
     * 只差措辞、语义完全重合；r214 起统一收口到本方法，避免两套说法并存。</p>
     */
    private String detailSearchingTip() {
        String name = detailQuotedName();
        return TextUtils.isEmpty(name) ? "正在搜索可用片源" : "正在为" + name + "搜索可用片源";
    }

    private void loadDetail(String vid, String key, boolean fallback) {
        if (!fallback) {
            resetDetailFallback();
        }
        vodId = vid;
        sourceKey = key;
        firstsourceKey = key;
        if (TextUtils.isEmpty(vid) || vid.startsWith("msearch:") || ApiConfig.get().getSource(sourceKey) == null) {
            // 进入即无可用详情（聚合搜索的 msearch: 结果、源已失效/被删等）：必然要走切源。
            // ★ r206：无内容时用全屏 Loading + 一行说明，内容就绪后由 showSuccess() 收起。
            if (!hasRenderedDetail()) {
                showLoadingTip(detailSearchingTip());
            }
            handleNoPlayableDetail();
            return;
        }
        if (!fallback) {
            if (hasRenderedDetail()) {
                // 已有内容（少数重复进入路径）：保留内容，不盖遮罩，也不再看门狗。
                showSuccess();
                cancelDetailFirstLoadWatchdog();
            } else {
                // ★ r206：首次进入使用全屏 Loading，文案写明正在加载哪部片。
                showLoadingTip(detailFirstLoadTip());
                armDetailFirstLoadWatchdog();
            }
        } else if (!hasRenderedDetail() && !isLoading()) {
            // 切源模式：有内容时不打扰（不遮播放器）；无内容时给全屏说明。
            // r214：文案统一走 detailSearchingTip（不再说「其它片源」——能到这里说明本页
            //   从来没有过可播内容，「其它」没有指代对象）。
            showLoadingTip(detailSearchingTip());
        }
        // r209：切源候选的看门狗不能依赖 detailFallbackActive——实测该标志会被
        //   resetDetailFallback(true) 在候选轮转途中清成 false，导致此处不挂超时、
        //   getDetail 也以 fallback=false 命中内存缓存，响应随后被静默丢弃，状态机永久停在
        //   MATCHING「获取中」。改为只按 fallback 判定（fallback 由轮转方显式传入）。
        if (fallback) {
            // r209：这里是「切源候选请求」的唯一出口，会话标志也在这里兜底自愈。
            //   实测 resetDetailFallback(true)（切源成功收尾）会把 detailFallbackActive 清成 false，
            //   若它恰好发生在候选派发前后，本请求就会以「非切源」身份发出并被内存缓存命中，
            //   回包再被观察者按「页面已渲染且不在切源会话中」静默丢弃 —— 表现就是永久「获取中」。
            if (!detailFallbackActive && !isFinishing() && !isDestroyed()) {
                LOG.sw("[FB] selfHeal active=false -> true at loadDetail id=" + vodId + " src=" + key);
                detailFallbackActive = true;
            }
            // ★ r165：每次拉取新候选都从「未确认」起步——在其 detailResult 通过同集守卫前不写历史。
            detailFallbackConfirmed = false;
            llLayout.removeCallbacks(detailFallbackDetailTimeout);
            llLayout.postDelayed(detailFallbackDetailTimeout, DETAIL_FALLBACK_DETAIL_TIMEOUT_MS);
        }
        sourceViewModel.getDetail(sourceKey, vodId, fallback);
        boolean isVodCollect = RoomDataManger.isVodCollect(sourceKey, vodId);
        if (isVodCollect) {
            tvCollect.setText("取消收藏");
        } else {
            tvCollect.setText("加入收藏");
        }
    }

    private void handleEmptyDetail(AbsXml data) {
        boolean shouldFinish = data != null && !TextUtils.isEmpty(data.msg);
        if (shouldFinish || fromCollect) {
            resetDetailFallback();
            if (shouldFinish) {
                Toast.makeText(this, data.msg, Toast.LENGTH_SHORT).show();
            }
            finish();
            return;
        }
        handleNoPlayableDetail();
    }

    private void handleNoPlayableDetail() {
        // ★ 索引源（豆瓣这类只有影片资料、没有播放线路的源）：这不是「坏死源」。
        //   原逻辑会调 startDetailFallback() 发起全网搜索并切到别的站，
        //   于是海报/评分/简介刚渲染出来就被另一个站的详情整页替换 ——
        //   而用户点开豆瓣想看的就是那份资料。
        //   停在本页，剧集区换成占位提示，找片源交给按钮行的「搜索片源」。
        if (indexOnlyDetail) {
            LOG.sw("[IDX] index-only detail, stay. key=" + sourceKey + " id=" + vodId);
            showIndexOnlyPlaceholder();
            return;
        }
        if (detailFallbackActive) {
            detailFallbackLoadingCandidate = false;
            if (!consumeFailoverBudget("noPlayableDetail")) {
                return;
            }
            loadNextDetailFallbackSource();
            return;
        }
        startDetailFallback();
    }

    /**
     * 弹快速搜索窗（QuickSearchDialog，扫少量常用站）。
     *
     * <p>原本是 {@code tvQuickSearch} 匿名内部类里的点击体，原样抽成成员方法。
     * 索引源下的「搜索片源」已改走 SearchActivity（聚合搜索，全网撒网），
     * 本方法现在只剩普通源「快速搜索」这一个入口。
     */
    private void openQuickSearchDialog() {
        startQuickSearch();
        QuickSearchDialog quickSearchDialog = new QuickSearchDialog(DetailActivity.this);
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_QUICK_SEARCH, quickSearchData));
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_QUICK_SEARCH_WORD, quickSearchWord));
        quickSearchDialog.show();
        if (pauseRunnable != null && pauseRunnable.size() > 0) {
            searchExecutorService = Executors.newFixedThreadPool(5);
            for (Runnable runnable : pauseRunnable) {
                searchExecutorService.execute(runnable);
            }
            pauseRunnable.clear();
            pauseRunnable = null;
        }
        quickSearchDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                try {
                    if (searchExecutorService != null) {
                        pauseRunnable = searchExecutorService.shutdownNow();
                        searchExecutorService = null;
                    }
                } catch (Throwable th) {
                    th.printStackTrace();
                }
            }
        });
    }

    /**
     * 索引源页面适配（只改文案/可见性；三处按钮的点击分支另在各自回调里判 indexOnlyDetail）。
     *
     * <p>索引源下按钮行变成两个找片入口：
     * <ul>
     *   <li>「搜索片源」（原「切源」位）→ 跳聚合搜索页（SearchActivity），各站命中列出来由用户挑；</li>
     *   <li>「立即播放」（原位保留）→ 走切源，后台全网找一个站自动跳过去。</li>
     * </ul>
     * 「快速搜索」在索引源下隐藏：它和「搜索片源」是同一个弹窗，完全重复，
     * 而这一行已经有五个按钮。别的源不受影响（GONE 只针对当前这一页）。
     *
     * <p>★ 向后兼容：不认识 {@code action=indexOnly} 的源（含原先的豆瓣 jar）
     * 传进来的是 false，文案与可见性复位成原样，三处点击逻辑也各自走原分支，
     * 行为与本补丁之前完全一致。每次详情返回都会调用一次，因此从豆瓣切到
     * 别的站时按钮会自动还原。
     */
    private void applyIndexOnlyUi(boolean on) {
        indexOnlyDetail = on;
        if (tvChangeSource != null) {
            tvChangeSource.setText(on ? "搜索片源" : "切源");
        }
        if (tvQuickSearch != null) {
            tvQuickSearch.setVisibility(on ? View.GONE : View.VISIBLE);
        }
        // ★ 索引源下「立即播放」必须可见（自动找片入口）；空剧集分支也会置它，
        //   这里再保一次是防 detail 提前走到别的分支把 tvPlay 藏掉。
        //   文案也要纠回来：initView 里 showPreview=true 时把它写成了「全屏」，
        //   索引源没有播放器预览，这个按钮就是「立即播放」；离开索引源时按
        //   showPreview 还原原状（showPreview=true 的源文案本就是「全屏」）。
        if (tvPlay != null) {
            if (on) {
                tvPlay.setText("立即播放");
            } else if (showPreview) {
                tvPlay.setText("全屏");
            }
        }
        if (on && tvPlay != null) {
            tvPlay.setVisibility(View.VISIBLE);
        }
        // 左上角从「空播放器」切到「海报」/切回。applyThumbPreviewStyle 依赖
        // indexOnlyDetail，所以必须在它赋值之后调用；换到别的源时 on=false 会复位。
        applyThumbPreviewStyle();
        if (llPlayerFragmentContainer != null) {
            llPlayerFragmentContainer.setVisibility(!on && showPreview ? View.VISIBLE : View.GONE);
        }
        if (llPlayerFragmentContainerBlock != null) {
            llPlayerFragmentContainerBlock.setVisibility(!on && showPreview ? View.VISIBLE : View.GONE);
        }
        // 初始化时（见 initView 末尾）showPreview 为真会把焦点交给 llPlayerFragmentContainerBlock，
        // 索引源下这个 Block 刚被 GONE 掉 ⇒ 焦点悬空、遥控器第一次按键无响应。
        // 这里把焦点补到「立即播放」（索引源下它是第一个有效入口）。
        if (on && tvPlay != null) {
            final View target = tvPlay;
            target.post(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && !isDestroyed() && target.isShown()) {
                        target.requestFocus();
                    }
                }
            });
        }
    }

    /**
     * 索引源详情页的剧集区占位。
     *
     * <p>与切源失败时的空态区别在于文案：切源失败是"暂时没有"，这里是"本来就没有"，
     * 并直接告诉用户下一步该点哪里。隐藏线路/剧集是为了让遥控器焦点落在按钮行上
     * （GONE 的 View 会被焦点系统跳过，布局里也没有指向这些控件的 nextFocusRight
     * 引用，不会出现焦点丢失）。
     *
     * <p>「立即播放」刻意**不隐藏**：它在索引源下改走切源（见 tvPlay 的 indexOnlyDetail
     * 分支），是按钮行上的第二个找片入口，删掉就少一条路。
     */
    private void showIndexOnlyPlaceholder() {
        // ★ r206：兜底收起全屏 Loading（正常路径详情到达时已 showSuccess）。
        showSuccess();
        mGridViewFlag.setVisibility(View.GONE);
        mGridView.setVisibility(View.GONE);
        tvSeriesGroup.setVisibility(View.GONE);
        // ★ 按需求：索引源详情页下方不留占位、不出文字说明 —— 剧集区直接空着。
        //   找片入口全在按钮行（搜索片源/立即播放），占位提示没有信息增量。
        //   这里必须显式 GONE：空剧集分支（seriesMap 为空）刚把 mEmptyPlayList 置 VISIBLE，
        //   本方法在其后执行，不盖掉就会闪现占位框。
        mEmptyPlayList.setVisibility(View.GONE);
        if (tvEmptyPlaylistTip != null) {
            tvEmptyPlaylistTip.setText("");
        }
    }

    public boolean startDetailFallbackAfterLinesExhausted() {
        // ★ r103：此入口只由「当前源拉流/播放失败、所有线路已耗尽」触发 —— 说明我们刚离开的
        //   这个源<b>确实含有当前这一集</b>，只是播不出来。记下，供最终收尾提示给出真实结论，
        //   避免误报「没有其他源包含这一集」。
        detailFallbackHadEpisodePlaybackFail = true;
        return startDetailFallback(false);
    }

    private void startDetailFallbackFromMenu() {
        detailFallbackDenyMsg = "";
        // ★ v99-r65：手动标志必须在调用期间为真、调用结束立刻复位。
        //   深层（无参 startDetailFallback）读它决定「要不要自己弹提示」；
        //   若不复位，之后自动续切进入深层方法时会误以为还是手动，从而漏掉 showDetailEmpty()。
        boolean started;
        detailFallbackManualSwap = true;
        try {
            started = startDetailFallback(true);
        } finally {
            detailFallbackManualSwap = false;
        }
        if (!started && !isFinishing() && !isDestroyed()) {
            // ★ v99-r65：文案由失败原因决定（原来三种原因共用一句「暂无可切换的片源」）。
            //   只有这里弹 Toast —— 深层分支把手动路径弹窗交给菜单统一处理，避免叠两个。
            String msg = TextUtils.isEmpty(detailFallbackDenyMsg)
                    ? "没有可切换的片源" : detailFallbackDenyMsg;
            LOG.sw("[FB] swapDeny msg=" + msg);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 切源进行中的提示弹窗（带超时自关）。
     *
     * <p>原实现直接 {@code Toast.LENGTH_SHORT} 显示「正在切换片源，请稍候…」：
     * 若候选源全部不可用（DNS 失败 / 整片站点不可达），切源状态机在 3 次续切预算
     * 耗尽后停止，但该 Toast 早已消失，用户看不到任何结果；反过来若用户在
     * {@code DETAIL_FALLBACK_MAX_FAILOVER} 轮续切期间连续点按，旧 Toast 还没走完
     * 就被不断顶掉，屏幕上会闪过一串同样的文字，看起来像应用卡死重复响应。</p>
     *
     * <p>改为「先关旧的再显示新的」+ 超时强制关闭：同一次切源会话内只保留一个弹窗，
     * 且其生命周期不超过 {@link #SWITCHING_SOURCE_TOAST_TIMEOUT_MS}。</p>
     */
    private void showSwitchingSourceToast() {
        if (switchingSourceToast != null) {
            switchingSourceToast.cancel();
            switchingSourceToast = null;
        }
        if (llLayout != null) {
            llLayout.removeCallbacks(hideSwitchingSourceToast);
        }
        switchingSourceToast = Toast.makeText(this, "正在切换片源，请稍候…", Toast.LENGTH_LONG);
        switchingSourceToast.show();
        if (llLayout != null) {
            llLayout.postDelayed(hideSwitchingSourceToast, SWITCHING_SOURCE_TOAST_TIMEOUT_MS);
        }
    }

    private void dismissSwitchingSourceToast() {
        if (llLayout != null) {
            llLayout.removeCallbacks(hideSwitchingSourceToast);
        }
        if (switchingSourceToast != null) {
            switchingSourceToast.cancel();
            switchingSourceToast = null;
        }
    }

    /**
     * 切源入口（菜单点击 / 播放器线路耗尽）。
     *
     * 设计：
     *   1. 第一次点切源（缓存为空）→ 发起一次全网搜索，结果同时写入 detailFallbackCache；
     *   2. 之后每次点切源 → 不做任何网络搜索，直接从缓存里按「圈」轮转下一个源；
     *   3. 「一圈」= 把缓存里的源（含当前正在播放的源）全部轮一遍，走完开新圈；
     *   4. 只有当缓存为空（首次搜索一个都没命中）时才重新发起全网搜索。
     *
     * @return true 表示本次点击已被受理（正在切 / 已切），false 表示完全没得切
     */
    private boolean startDetailFallback(boolean manual) {
        detailFallbackManualSwap = manual;
        // ★ r129：把「手动点切源 / 自动兜底」写进日志——此前 manual 只存在字段里，
        //   真机日志无法区分二者，容易把人工连续点按误读成"系统自动连切"。
        LOG.sw("[FB] switchStart manual=" + (manual ? 1 : 0)
                + " from=" + sourceKey + " cycleNo=" + detailFallbackCycleCount);
        detailFallbackDenyMsg = "";
        // r133：每次切源前，把「此刻已知的候选源」扫一遍补充建表素材（每个片名只扫一次）。
        try {
            sweepPoolCandidatesForTables();
        } catch (Throwable ignored) {
        }
        if (isFinishing()) {
            return false;
        }
        SourceBean currentSource = ApiConfig.get().getSource(sourceKey);
        if (currentSource == null) {
            // 原来这个分支和「片名缺失」「没有可搜源」共用一句「暂无可切换的片源」，
            // 且一个日志都不打 —— 真机上只能靠反推。
            detailFallbackDenyMsg = "当前源已不在配置里，请刷新源列表";
            LOG.sw("[FB] swapDeny reason=sourceGone key=" + sourceKey
                    + " manual=" + (manual ? 1 : 0));
            return false;
        }
        // ★★ v99-r65（用户选乙）：不再用 changeable=0 禁止「从该源切走」。
        //
        //   背景（真机 22:00 日志）：当前源「奶酪」在配置里是 changeable=0，点换源连点三次
        //   全部被这里拦下、一个日志都没有，而当时池子里明明有 6 个可用候选、32 个源全问过；
        //   换成「剧圈」当当前源后立刻就能切。用户看到的就是「明明有源却说没有」。
        //
        //   这个标志在房内**只有这一处使用**，从不参与「选目标」的过滤，却被拿来当起点闸门
        //   ⇒ 等于把用户困在一个播放不顺的源上。改为只记录、不阻断：
        //   作为「当前源」允许切走；是否要跳过一个 changeable=0 的站作为**目标**，
        //   是另一个话题（现在也没做过滤），不在本次范围。
        if (!currentSource.isChangeable()) {
            LOG.sw("[FB] swapAllow reason=changeable0 key=" + sourceKey
                    + "（v99-r65 起不再阻断，仅记录）");
        }
        if (detailFallbackActive) {
            showSwitchingSourceToast();
            return true;
        }
        // 切源前：立即落盘当前播放进度，并记录实际播放位置快照（供迁移兜底）
        if (playFragment != null) playFragment.saveCurrentProgressNow();
        // ★ r218：切源一开始就把上一轮的起播看门狗作废。
        //   实测 1113：00:20:43.503 用户手动切源 → 00:20:44.293 旧看门狗照常到点，
        //   又跑了一次「全部线路耗尽 → 自动换源」（switchStart manual=0），把手动那轮
        //   在途的 detailResult 抢走；换个时机就是「刚切过去又被切走」。
        //   放弃本轮不 release 播放器、也不记 PQ，play() 会重新布防。
        if (playFragment != null) playFragment.abandonCurrentRound();
        syncActualPlayingIntoVodInfo();
        captureLivePlaybackSnapshot();
        detailFallbackKeepCurrentDetail = mVideo != null && vodInfo != null
                && vodInfo.seriesMap != null && !vodInfo.seriesMap.isEmpty();
        llLayout.removeCallbacks(detailFallbackDetailTimeout);
        captureDetailFallbackEpisode();
        if (mVideo != null && !TextUtils.isEmpty(mVideo.name)) {
            vod_name = mVideo.name;
        }
        if (TextUtils.isEmpty(vod_name)) {
            detailFallbackDenyMsg = "片名缺失，无法匹配其它片源";
            LOG.sw("[FB] swapDeny reason=noVodName manual=" + (manual ? 1 : 0));
            return false;
        }
        detailFallbackTitle = vod_name.trim();
        if (TextUtils.isEmpty(detailFallbackTitle)) {
            detailFallbackDenyMsg = "片名缺失，无法匹配其它片源";
            LOG.sw("[FB] swapDeny reason=blankTitle manual=" + (manual ? 1 : 0));
            return false;
        }

        // 换片名 = 换了一套缓存/圈记录，重新从「第一圈」开始。
        //
        // ★ 必须用「归一化片名」比较，不能用原始串：
        // 各资源站返回的 vod_name 常有细微差异（多余空格、全角/半角、别名后缀），
        // 而切源过程中 vod_name 会被替换成新源的写法。若直接比原始串，
        // 切一次源就会被判定为"换片" → 清空 CycleKeys + DeadKeys + 重置为第一圈
        // → 表现为「再点切源又切回同一个站点」。
        String normalizedTitle = normalizeFallbackTitle(detailFallbackTitle);
        // ★ v68：换片判定必须排除「首次切源」。
        //
        // detailFallbackCycleTitle 初值是空串，用户第一次点切源时它与任何片名都
        // 「不相等」⇒ 旧逻辑无条件走进换片分支，把首轮详情刚记录的基准资源
        // （refVideo/refEpisodes）、死站列表、圈记录全部清掉。后果正是虎牙/红牛
        // 案例的日志三证：所有站的 sameStationPick 全是 ref=none、scores 全 0、
        // episodeCheck 从不出现（refEpisodes=0）——同站多资源择优与集数校验
        // 双重失效，只能取第一条（另一部同名剧）。
        //
        // 修：cycleTitle 为空 = 首次切源 ⇒ 只记录片名，不做任何清理；
        // cycleTitle 非空且归一化片名变了 = 真换片 ⇒ 才走清理分支。
        // ★ v68：判定必须在赋值前算（赋值后 cycleTitle 就「相等」了，恒 false）。
        boolean reallySwitchFilm =
                needResetForFilmSwitch(detailFallbackCycleTitle, normalizedTitle);
        if (!TextUtils.equals(detailFallbackCycleTitle, normalizedTitle)) {
            detailFallbackCycleTitle = normalizedTitle;
            if (reallySwitchFilm) {
            // ★ v99-r66：这条分支会清空圈/死站/软失败/基准 —— 是「切源行为突然从第 0 名重来」的
            //   唯一解释，但此前一个日志都没有（r65 日志里 idx 突然回 0 查不出原因）。
            LOG.sw("[FB] filmSwitch title=" + detailFallbackCycleTitle + "（清空 cycle/dead/soft/ref）");
            detailFallbackCycleKeys.clear();
            detailFallbackAttemptedVideoIds.clear();
            detailFallbackNewCycle = true;
            // ★ 换片必须清 DeadKeys / SoftTriedKeys：
            // 「某站没有 A 片」不代表「没有 B 片」，跨片沿用拉黑列表会让新片的
            // 可切站点凭空变少（表现为「这部片只有两三个源能切」）。
            detailFallbackDeadKeys.clear();
            detailFallbackSoftTriedKeys.clear();
            // ★ v65：换片重新判据 —— 新片的池子厚薄与上一部片无关。
            detailFallbackPoolRefreshed = false;
            // ★ v66：换片 ⇒ 锚跟着换成新片的当前写法（此后该片的池/搜索/持久化
            //   全部以新锚为准，直到下一次换片）。
            detailFallbackAnchorTitle = TextUtils.isEmpty(vod_name) ? "" : vod_name.trim();
            // ★ v66：换片 ⇒ 预热重新判据（新片值得再预热一轮）。
            detailFallbackPoolTried = false;
            // ★ v66：换片 ⇒ 基准资源置空，等新片首轮详情返回后重新记录。
            detailFallbackRefVideo = null;
            // ★ v67：换片 ⇒ 基准集数置零（新片的集数与上一部片无关）。
            detailFallbackRefEpisodes = 0;
            detailFallbackCycleCount = 0;
            // ★ v69：换片 ⇒ 本圈冻结顺序作废。
            //   得分是「站点级」的（换片不清分），新片沿用旧片的站点排序重新定一圈，
            //   「哪几站有这部片」由候选池隔离，不受影响。
            detailFallbackCycleFrozenOrder.clear();
            detailFallbackTimedOutKey = null;
            detailFallbackTimedOutSource = null;
            // ★ r189：换片 ⇒ 旧片的补拉队列/降权记录全部作废，并重新开放补拉。
            //   不清的话：上一部片熔断后新片永远补不了；旧片的排队项还会被当成新片的。
            stopPrefetch();
            resetPrefetchGate();
            // ★ r189（B1）：换片 ⇒ 身份自举的种子/基准/计数一律归零（它们是「这一部片」的账）。
            resetMovieIdentityBootstrap();
            }
        }

        detailFallbackActive = true;
        // 手动发起切源 → 重置失败续切预算。自动续切不清零，那正是要限制的连跳。
        // ★ r146(P2)：预算计数与轮次起点统一由 SwitchSession 管理。
        switchSession.beginRound();
        // ★ 每次切源前，把搜索会话候选池的「最新增量」并入本地缓存。
        //   搜索是边跑边补的（单一真相源在 SearchSession），而本地 detailFallbackCache
        //   是进页面那一刻的副本；不重新拉取的话，切源能在几个站之间轮转，
        //   但「可切站点总数」永远停在进页面时的数量 —— 这正是要修的现象。
        refreshFallbackCandidatesFromSession();
        // ★ v65：池子「明显不完整」时补一轮全网搜索。
        //
        // 背景：loadNextDetailFallbackFromCache 的判据是「缓存非空就只轮转、不联网」，
        // 于是候选池会永远停在进页面时的数量 —— 用户从搜索页带了残缺池进来
        // （聚合搜索边跑边补，点进详情时往往只回来几个源），或从播放历史直接进来
        // （池子只剩 SearchSession 里该片的几个写法），表现就是「切源只有两三个站」。
        // v65 的 sameFamily 放宽让候选更容易进池，但池子「源头」残缺时仍会卡住，
        // 故在此补一道：可用候选不足可搜源一半时，派一轮全网搜索增量并入池。
        //
        // 时序：本轮仍立刻从现有池轮转（用户不等搜索），搜索结果边回流边合并，
        // 后续再点切源时池子已变大；一次进页只补一轮（detailFallbackPoolRefreshed）。
        if (!detailFallbackPoolRefreshed && detailFallbackPoolLooksThin()) {
            detailFallbackPoolRefreshed = true;
            LOG.i("[FB] pool thin, dispatch full-net search to enrich pool");
            startDetailFallback();
        }
        boolean accepted = loadNextDetailFallbackFromCache();
        // 只有「这一圈确实没得切、且也没转成全网搜索」时才复位状态；
        // 一旦进入全网搜索（detailFallbackSearching/Collecting 为真）或已发起 loadDetail
        // （detailFallbackLoadingCandidate 为真），就交给异步回调收尾，绝不能在这里复位，
        // 否则会把刚发起的搜索/加载直接掐掉，表现为「点了没反应」。
        if (!accepted && !detailFallbackLoadingCandidate
                && !detailFallbackSearching && !detailFallbackSearchCollecting) {
            resetDetailFallback();
        }
        return detailFallbackActive;
    }

    /**
     * 缓存轮转型切源：不发全网搜索，只从 detailFallbackCache 里按圈取下一个候选。
     * 缓存为空且从未搜索过 → 退化成一次全网搜索（startDetailFallback()）。
     *
     * @return true 表示已经发起 loadDetail（或已转入全网搜索流程）
     */
    // ================= r146(P2)：切源「显式阶段」+ SwitchSession（行为零变化）=================
    private final SwitchSession switchSession = new SwitchSession();

    private void setSwitchPhase(SwitchSession.Phase p) {
        switchSession.enter(p, detailFallbackManualSwap);
    }

    private boolean loadNextDetailFallbackFromCache() {
        setSwitchPhase(SwitchSession.Phase.PICKING);
        if (!detailFallbackCacheEntryUsable()) {
            // 缓存为空 → 只有这种情况才真正发起一次全网搜索
            if (!detailFallbackSearchCollecting) {
                startDetailFallback();
            }
            return detailFallbackActive;
        }

        // 「开新圈」只在两处发生：换片名（startDetailFallback(boolean) 里置 NewCycle），
        // 或 pollNextCycledSource 发现本圈已转完（它自己会清）。
        // 【绝不能】在这里无条件 clear —— 那会让每次点击都从池子第一个重新开始，
        // 表现为「点多少次都切回同一个站点」。这正是一直切回同一站点的根因。
        if (detailFallbackNewCycle) {
            detailFallbackCycleKeys.clear();
            // ★ v69：换片后的第一圈 ⇒ 冻结顺序作废，按新片自己的得分重新定序
            detailFallbackCycleFrozenOrder.clear();
            detailFallbackNewCycle = false;
            // ★ v70：入口源（此刻正在播的源）直接计入本圈「已轮过」。
            // 之前它只有被选中才会进 cycleKeys，而第一跳按规则跳过当前源（防原地重载）
            // ⇒ 它留在「未轮过」区间；切走之后就成了普通候选，而它的得分往往靠前
            //（用户正在用它看片）⇒ 第二跳常切回入口源，表现为「切源前几个出现重复」。
            // 与 isCurrentPlayingSource 同一 key 口径，见 currentPlayingSourceKey()。
            String entryKey = currentPlayingSourceKey();
            if (!TextUtils.isEmpty(entryKey)) {
                detailFallbackCycleKeys.add(entryKey);
            }
        }

        // 缓存轮转：直接从缓存里按圈取下一个，零网络开销
        String nextSource = pollNextCycledSource();
        LOG.sw("[FB] pick picked=" + nextSource + " poolSize=" + detailFallbackUsableCandidateCount()
                + " cycleKeys=" + detailFallbackCycleKeys.size() + " newCycle=" + detailFallbackNewCycle
                + " dead=" + detailFallbackDeadKeys.size() + " soft=" + detailFallbackSoftTriedKeys.size()
                + " manual=" + (detailFallbackManualSwap ? 1 : 0) + " cycleNo=" + detailFallbackCycleCount);
        if (TextUtils.isEmpty(nextSource)) {
            // 一圈内确实没有可切的源了（所有源都试过且都失败），提示并结束
            if (detailFallbackKeepCurrentDetail && mVideo != null && vodInfo != null) {
                Toast.makeText(this, "没有更多可切换的片源", Toast.LENGTH_SHORT).show();
            }
            return false;
        }

        detailFallbackLoadingCandidate = true;
        detailFallbackDetailTimedOut = false;
        // ★ 沿用选源时挑中的具体候选 id（同一站可能有多条，第一条未必是正片）
        String nextId = detailFallbackPickedVideoId;
        Movie.Video video = detailFallbackCacheVideo(detailFallbackAnchorTitle, nextSource, nextId);
        if (video != null) {
            vod_name = video.name == null ? "" : video.name;
            vod_picture = video.pic == null ? "" : video.pic;
        }
        // ★ 先刷页面，再发请求。站点的信息在点下切源这一刻就已从本地缓存选定，
        // 没有任何理由等详情报文回来才显示。不先刷的话，用户点完只能对着旧源发呆
        // 7~8 秒（详情 RTT + 解析 + 起播），以为没生效而反复点击。
        showDetailFallbackIndicators(nextSource, video);
        markDetailFallbackInflight(nextSource, nextId);
        markSwitchFrom();
        setSwitchPhase(SwitchSession.Phase.LOADING_DETAIL);
        loadDetail(nextId, nextSource, true);
        // r209：同 loadNextDetailFallbackSource，派发后即挂停摆看门狗。
        armDetailFallbackStallWatchdog();
        return true;
    }

    /**
     * 切源过程中刷新「站点指示」：来源名 / 海报 / 解析标记 / 播放地址占位。
     *
     * <p>只碰「仅凭候选信息即可确定」的四项，<b>刻意不动</b>线路列表
     * （{@code seriesFlagAdapter}）、剧集列表（{@code refreshList()}）、起播
     * （{@code jumpToPlay()}）—— 那三样强依赖详情报文里的 {@code seriesMap}，
     * 详情没回来时是空数据，提前刷只会把页面清空。
     *
     * <p><b>不会造成「来源与线路/剧集不一致」的误导</b>：切源期间剧集区会被
     * {@code mEmptyPlayList} 占位或保持隐藏，用户点不到集数与线路；等详情真正
     * 成功返回时，{@code refreshList()} / {@code seriesFlagAdapter.setNewData()}
     * 会把线路与剧集一并刷成新源的，三者重新一致。
     *
     * @param sourceKey 命中的站点 key
     * @param video     候选（可为 null，此时只更新站点名与地址占位）
     */
    private void showDetailFallbackIndicators(String sourceKey, Movie.Video video) {
        if (TextUtils.isEmpty(sourceKey) || isFinishing() || isDestroyed()) {
            return;
        }
        try {
            SourceBean indicatorSource = ApiConfig.get().getSource(sourceKey);
            String indicatorName = indicatorSource == null ? sourceKey : indicatorSource.getName();
            setTextShow(tvSite, "来源：", indicatorName);
            setTextShow(tvType, "类型：", "[" + indicatorName + "] 解析");
            // 地址先置「获取中」：旧源地址留在那里会让人误以为没切
            // r208：带上轮转进度，避免用户只看到一句不动的「获取中…」。
            int triedFailover = switchSession == null ? 0 : switchSession.failoverCount();
            setTextShow(tvPlayUrl, "播放地址：", "获取中…（已尝试 " + triedFailover + "/" + DETAIL_FALLBACK_MAX_FAILOVER + " 个源）");
            if (video != null && !TextUtils.isEmpty(video.pic)) {
                com.github.tvbox.osc.util.ImgUtil.load(
                        DefaultConfig.checkReplaceProxy(video.pic), ivThumb,
                        AutoSizeUtils.mm2px(mContext, 10), AutoSizeUtils.mm2px(mContext, 300),
                        AutoSizeUtils.mm2px(mContext, 400), video.name);
            }
            LOG.i("[FB] indicators source=" + indicatorName
                    + " hasPic=" + (video != null && !TextUtils.isEmpty(video.pic)));
        } catch (Throwable th) {
            LOG.e("showDetailFallbackIndicators fail: " + th);
        }
    }

    /** 缓存里是否还有该片名的可用候选（不含是否已轮转的判断）。 */
    private boolean detailFallbackCacheEntryUsable() {
        List<Movie.Video> cachedCandidates = poolOf(detailFallbackAnchorTitle);
        return cachedCandidates != null && !cachedCandidates.isEmpty();
    }

    /**
     * 从缓存里取出「本圈还没轮转到、且全局没试过」的下一个源。
     * 取不到时先尝试开新圈（清空 CycleKeys），仍然取不到才返回 ""。
     */
    private String pollNextCycledSource() {
        List<Movie.Video> cachedCandidates = poolOf(detailFallbackAnchorTitle);
        if (cachedCandidates == null || cachedCandidates.isEmpty()) {
            return "";
        }
        // ★ 把缓存整理成「每个站点一条」的有序候选表：按站点质量分降序。
        //
        // 之前直接遍历缓存原序（= 各源返回先后），于是「下一个切谁」取决于网络快慢，
        // 与站点质量无关；质量排序只在整表层面做了一次，进到轮转里就失效了。
        // 质量分相同（都是冷启动的 NEUTRAL）时按显示名排，保证同一部片每次进入
        // 切源顺序稳定可复现，不会「这次先切 A、下次先切 B」。
        //
        // ★ v69：取的是「本圈顺序」而不是每次现排的一份，详见 currentCycleOrder 注释。
        List<String> orderedSources = currentCycleOrder(cachedCandidates);
        if (orderedSources.isEmpty()) {
            detailFallbackPickedVideoId = "";
            return "";
        }
        // ★ 第一轮只挑「别的站」：本圈内还有没轮过的其它站点时，跳过当前正在播放的源。
        //   点切源却切回自己 = 页面原地重载一遍，用户只会以为没生效。
        String picked = scanOrderedSources(orderedSources, false, false);
        if (TextUtils.isEmpty(picked)) {
            // ★ r105：本圈的新上游都轮完，再放开「重复上游」兜底复扫一次（不永久跳过）。
            picked = scanOrderedSources(orderedSources, false, true);
        }
        if (!TextUtils.isEmpty(picked)) {
            return picked;
        }
        // 本圈内都被试过了。整池只有一个站点时开新圈没有意义（只会原地锁死），
        // 直接返回空，让上层提示「没有更多片源」。
        if (orderedSources.size() <= 1) {
            detailFallbackPickedVideoId = "";
            return "";
        }
        // 否则开新圈（允许重复轮转到同一批源，但按顺序，不随机）。
        //
        // ★ 开新圈必须同时清 SoftTriedKeys —— 它的语义就是「本圈已试过的站点」，
        // 不清的话新圈里每一个站点都还被判为「试过」，等于开新圈立刻死空。
        detailFallbackCycleKeys.clear();
        detailFallbackSoftTriedKeys.clear();
        // ★ r105：开新圈 ⇒ 上游去重集合同步清空（与 cycle/soft 同生命周期）。
        detailFallbackAttemptedVideoIds.clear();
        // ★ v69：开新圈 ⇒ 冻结顺序作废，按此刻最新的得分重新定一整圈。
        //   这就是「循环一圈之后，下一圈应该从得分最高的站开始」的落点。
        detailFallbackCycleFrozenOrder.clear();
        detailFallbackCycleCount++;
        // ★ v99-r66：这条原本是 LOG.i（tag 不是 TVBox-switch）⇒ 被真机 logcat 过滤掉，
        //   于是「有没有开新圈」永远查不到（r65 日志里 newCycle 计数为 0，无从判断）。
        LOG.sw("[FB] newCycle #" + detailFallbackCycleCount
                + " pool=" + orderedSources.size());
        List<String> newOrder = currentCycleOrder(cachedCandidates);
        picked = scanOrderedSources(newOrder, false, false);
        if (TextUtils.isEmpty(picked)) {
            // ★ r105：新圈里先试没试过的上游，再放开重复上游。
            picked = scanOrderedSources(newOrder, false, true);
        }
        if (TextUtils.isEmpty(picked)) {
            // ★ v70：圈尾兜底顺序调整（用户拍板「跳过当前最高分切第二名」）。
            // v69 这里先「切回当前源」再开新圈，圈尾会多出一次原地重载，
            // 用户看到的又是一次「重复」。改为先开新圈取「非当前源里分数最高的」；
            // 只有新圈里连非当前源都选不出来（实际只剩当前源可用）才允许回到当前源，
            // 避免用户彻底切不动。
            picked = scanOrderedSources(newOrder, true, true);
        }
        if (TextUtils.isEmpty(picked)) {
            detailFallbackPickedVideoId = "";
        }
        return picked;
    }

    /**
     * 本圈轮转的实际扫描：从起点绕一圈找下一个可切站点。
     *
     * @param allowCurrent 是否允许选中「当前正在播放的源」。
     *                     传 false 时跳过它，保证用户点切源一定能看到别的站。
     */
    private String scanOrderedSources(List<String> orderedSources, boolean allowCurrent) {
        return scanOrderedSources(orderedSources, allowCurrent, true);
    }

    /**
     * ★ r105：带「上游去重」开关的重载。
     *
     * <p>{@code allowDuplicateUpstream=false} 时，本圈已试过同一上游 {@code videoId} 的站点
     * 在本轮扫描里被跳过（先不试镜像站）；整表扫完一个都没选出来时，由调用方再以
     * {@code true} 复扫一次兜底 —— <b>只降优先级、不永久跳过</b>（万一同 id 不同线路还能试）。
     * 目的：让开局先把每个不同上游各试一次（广度优先），而不是在
     * 量子/暴风/15-量子/20-量子 几个镜像上把「该源没有该集」的预算烧光。</p>
     */
    private String scanOrderedSources(List<String> orderedSources, boolean allowCurrent, boolean allowDuplicateUpstream) {
        int total = orderedSources.size();
        // ★ v69：起点恒为 0 —— 从头扫 == 取「本圈还没轮过、且不是当前源」里分数最高的。
        //
        // 改前这里取的是「上一跳的下一个」（环上接续）：列表排得再准，
        // 下一跳也只会落在「上一圈末尾的后面」—— 排序决定的是排列，
        // 接续决定的是落点，两者一叠加，走完一圈后看到的顺序就与得分毫无关系。
        // 这正是「循环一圈后再切源，感觉没按得分顺序切」的根因。
        int startIdx = 0;
        // ★ v99-r15（P2-2）：记录每个源为什么被跳过。
        //
        //   此前这里只有 4 个静默的 continue，用户报「为什么切到第 5 名」时，
        //   日志里只有最终 picked 那一条，前 4 个各因为什么被跳过无从回答。
        //   现在把原因收集起来，随 pollPick 一起打出来（全部跳过时也打）。
        //
        //   四类原因（与下面四个 continue 一一对应）：
        //     cycled = 本圈已轮转过（cycleKeys）
        //     soft   = 本圈已试过但被判软失败（softTriedKeys）
        //     cur    = 当前正在播放的源（allowCurrent=false 时跳过）
        //     novid  = 该站取不到可用的候选 videoId（全是 MV/预告/被拉黑）
        //
        // ★ v99-r66：补上 cycled —— r15 漏了这条，而它恰恰是「跳过源」最常见的原因
        //   （入口源在开圈时就进了 cycleKeys），导致 pollPick 行里看不到任何 skip 字段。
        final int SKIP_LOG_MAX = 6;
        List<String> skipCycled = new ArrayList<>();
        List<String> skipSoft = new ArrayList<>();
        List<String> skipCur = new ArrayList<>();
        List<String> skipNovid = new ArrayList<>();
        List<String> skipDup = new ArrayList<>();
        for (int step = 0; step < total; step++) {
            int index = (startIdx + step) % total;
            String cycleKey = orderedSources.get(index);
            // 圈内已轮转过 → 跳过（本圈不重复站点）
            if (detailFallbackCycleKeys.contains(cycleKey)) {
                if (skipCycled.size() < SKIP_LOG_MAX) {
                    skipCycled.add(cycleKey);
                }
                continue;
            }
            // 软失败：本圈已试过的站点（开新圈时该集合会被清空）。
            // ★ 粒度必须与写入侧一致（都是站点 key，见 finishDetailFallbackDetailOnTimeout）。
            if (detailFallbackSoftTriedKeys.contains(cycleKey)) {
                if (skipSoft.size() < SKIP_LOG_MAX) {
                    skipSoft.add(cycleKey);
                }
                continue;
            }
            if (!allowCurrent && isCurrentPlayingSource(cycleKey)) {
                if (skipCur.size() < SKIP_LOG_MAX) {
                    skipCur.add(cycleKey);
                }
                continue;
            }
            // ★ v99-r15（P2-1）：删掉此处原先的「整站被拉黑」判断。
            //
            //   那是一句<b>恒为 false 的死判断</b>：detailFallbackDeadKeys 里存的是
            //   getDetailFallbackKey(sourceKey, videoId) 形式的 "源key|视频id"（见
            //   写入侧 finishDetailFallbackDetailOnTimeout），而这里比较的 cycleKey
            //   是纯 sourceKey —— contains(纯key) 永远不命中。
            //
            //   功能上不影响行为（真正生效的粗粒度过滤在 detailFallbackFirstAliveId
            //   内部，它按正确粒度逐个候选过滤；整站全死时返回空串、外层 continue），
            //   但留着它有两个害处：① 注释声称「整站被拉黑」会误导后来人以为这道关卡
            //   在起作用；② 一旦有人调整判断顺序（先判 dead 再取 id），缺陷立刻暴露。
            //   故连同注释一并删除。
            //
            // ★ 取该站「最优」的未拉黑候选：某站第 1 条是 MV/预告、后面才是正片时，
            //   只认第一条会让该站的正片永远轮不到（表现为「明明有片却切不过去」）。
            //   ★ v66：同站多资源时按与「基准资源」的相似度择优（含年份硬矛盾排除），
            //   全部无信号时退回第一条 —— 详见 detailFallbackFirstAliveId 内注释。
            String videoId = detailFallbackFirstAliveId(cycleKey);
            if (TextUtils.isEmpty(videoId)) {
                if (skipNovid.size() < SKIP_LOG_MAX) {
                    skipNovid.add(cycleKey);
                }
                continue;
            }
            // ★ r105：上游去重（广度优先）。本圈已试过同一上游 videoId 的镜像站先跳过，
            //   避免 量子/暴风/15-量子/20-量子 等换皮站反复烧「该源没有该集」的预算。
            if (!allowDuplicateUpstream && detailFallbackAttemptedVideoIds.contains(videoId)) {
                if (skipDup.size() < SKIP_LOG_MAX) {
                    skipDup.add(cycleKey);
                }
                continue;
            }
            detailFallbackCycleKeys.add(cycleKey);
            detailFallbackSoftTriedKeys.add(cycleKey);
            detailFallbackAttemptedVideoIds.add(videoId);
            detailFallbackPickedVideoId = videoId;
            LOG.sw("[FB] pollPick source=" + cycleKey
                    + " name=" + detailFallbackDisplayName(cycleKey)
                    + " id=" + videoId
                    + " idx=" + index + "/" + total
                    + " allowCurrent=" + allowCurrent
                    + " cycleKeys=" + detailFallbackCycleKeys.size()
                    // ★ v99-r15（P2-2）：本轮跳过了谁、为什么
                    + buildSkipReasonLog(skipSoft, "soft", skipSoft.size())
                    + buildSkipReasonLog(skipCur, "cur", skipCur.size())
                    + buildSkipReasonLog(skipNovid, "novid", skipNovid.size())
                    + buildSkipReasonLog(skipDup, "dup", skipDup.size())
                    + buildSkipReasonLog(skipCycled, "cycled", skipCycled.size()));
            return cycleKey;
        }
        // ★ v99-r15（P2-2）：一个都没选上时也必须打日志 —— 这正是最需要排查的场景
        //   （用户点切源却没反应），此前它是完全静默的。
        LOG.sw("[FB] pollPick none idx=0/" + total
                + " allowCurrent=" + allowCurrent
                + " cycleKeys=" + detailFallbackCycleKeys.size()
                + buildSkipReasonLog(skipSoft, "soft", skipSoft.size())
                + buildSkipReasonLog(skipCur, "cur", skipCur.size())
                + buildSkipReasonLog(skipNovid, "novid", skipNovid.size())
                + buildSkipReasonLog(skipDup, "dup", skipDup.size())
                + buildSkipReasonLog(skipCycled, "cycled", skipCycled.size()));
        return "";
    }

    /**
     * ★ v99-r15（P2-2）：把一类跳过原因拼成日志片段。
     *
     * <p>格式：{@code soft=a,b,c(+3)}；没有跳过该类时返回空串（不占日志宽度）。</p>
     *
     * @param names  已收集的来源 key（最多 {@code SKIP_LOG_MAX} 条）
     * @param label  原因标签
     * @param actual 实际跳过总数（用于显示被截断的 "+N"）
     */
    private String buildSkipReasonLog(List<String> names, String label, int actual) {
        if (names == null || names.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" skip").append(label).append('=');
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(names.get(i));
        }
        if (actual > names.size()) {
            sb.append("(+").append(actual - names.size()).append(')');
        }
        return sb.toString();
    }

    /**
     * ★ v69：本圈实际使用的切源顺序。
     *
     * <p><b>背景</b>：改前每一跳都按最新得分整表重排，而扫描起点又是「上一跳的下一个」，
     * 于是「排好序」只影响环上的相邻关系，不影响下一跳落在哪 —— 表现为
     * 「循环一圈后再切源，顺序跟得分完全无关」。</p>
     *
     * <p><b>本方法定下两件事</b>：
     * <ol>
     *   <li><b>起点归零</b>：返回的列表本身就是「该切的先后」，
     *       {@link #scanOrderedSources} 从头扫即可等价于「取未轮过里最好的」；</li>
     *   <li><b>圈内冻结</b>（用户拍板：一圈内顺序要稳定，不要每切一次就整体重排）：
     *       本圈<b>已经轮过的部分</b>保持原相对顺序不再变动；
     *       <b>还没轮到的部分</b>仍按最新得分重排，池子新回流的站也按得分插进来。</li>
     * </ol>
     *
     * <p><b>为什么不整圈完全冻结</b>：完全冻结会把本圈内新回流的站点挡在圈外，
     * 要等下一圈才轮得到，等于让「边搜边补」白补。只冻已轮过部分，
     * 既保住顺序稳定，又不漏新站。</p>
     */
    private List<String> currentCycleOrder(List<Movie.Video> cachedCandidates) {
        List<String> fresh = buildFallbackCycleOrder(cachedCandidates);
        if (fresh.isEmpty()) {
            detailFallbackCycleFrozenOrder.clear();
            return fresh;
        }
        if (detailFallbackCycleFrozenOrder.isEmpty()) {
            // 首圈 / 换片 / 开新圈后的第一次：整份按得分降序定下来
            detailFallbackCycleFrozenOrder.addAll(fresh);
        } else {
            // 本圈内：已轮过的保持原相对顺序；未轮过的按最新得分重排（新站自动归位）
            List<String> cycled = new ArrayList<>();
            for (String k : detailFallbackCycleFrozenOrder) {
                if (detailFallbackCycleKeys.contains(k)
                        || detailFallbackSoftTriedKeys.contains(k)) {
                    cycled.add(k);
                }
            }
            List<String> pending = new ArrayList<>();
            for (String k : fresh) {
                if (!cycled.contains(k)) {
                    pending.add(k);
                }
            }
            detailFallbackCycleFrozenOrder.clear();
            detailFallbackCycleFrozenOrder.addAll(cycled);
            detailFallbackCycleFrozenOrder.addAll(pending);
        }
        logCycleOrder(detailFallbackCycleFrozenOrder);
        return detailFallbackCycleFrozenOrder;
    }

    /**
     * ★ v69：把本圈的切源顺序（含各站得分）打进日志，
     * 让「排序到底生效没有」可以直接从 logcat 判定，不用再靠感觉。
     *
     * <p>与 {@code pollPick} 同一条日志通道（TVBox-switch）；带 {@code *}
     * 的项表示本圈已经轮过。分数复用 {@link #buildFallbackCycleOrder} 建的
     * 快照（{@link #detailFallbackCycleOrderSnapshot}），不额外读 Hawk。</p>
     */
    private void logCycleOrder(List<String> orderedSources) {
        if (!LOG.isDebugEnabled()) {
            return; // r163.2：调试关闭时不构造 cycleOrder 大字符串（原实现每次都拼 25 项）
        }
        try {
            if (orderedSources == null || orderedSources.isEmpty()) {
                return;
            }
            SourceQualityStore.Snapshot snap = detailFallbackCycleOrderSnapshot;
            StringBuilder sb = new StringBuilder();
            sb.append("[FB] cycleOrder cycle=").append(detailFallbackCycleCount)
                    .append(" n=").append(orderedSources.size());
            for (int i = 0; i < orderedSources.size(); i++) {
                String k = orderedSources.get(i);
                sb.append(" | ").append(i).append(':')
                        .append(detailFallbackDisplayName(k));
                if (snap != null) {
                    sb.append('=').append(
                            String.format(java.util.Locale.US, "%.3f", snap.get(k)));
                }
                if (detailFallbackCycleKeys.contains(k)) {
                    sb.append('*');
                }
            }
            LOG.sw(sb.toString());
        } catch (Throwable th) {
            LOG.e("logCycleOrder fail: " + th);
        }
    }

    /**
     * 取某站点缓存里第一条「未被拉黑」的候选影片 id。
     *
     * <p>黑名单粒度是「源|影片id」（写于详情成功但无剧集处）。若这里只取该站第一条，
     * 那么第一条被拉黑后，同站的其它正片候选就再也轮不到。故按 id 粒度在站内跳过。</p>
     */
    private String detailFallbackFirstAliveId(String sourceKey) {
        List<Movie.Video> cachedCandidates = poolOf(detailFallbackAnchorTitle);
        if (cachedCandidates == null || TextUtils.isEmpty(sourceKey)) {
            return "";
        }
        // ★ v66：同站多资源择优。同一片名在同一站可能有多个资源（如《人世间》
        //   两部剧，详情/封面都不同），「取第一条」会切到另一部去。改为按与
        //   「基准资源」（detailFallbackRefVideo，进详情时看的那条）的相似度
        //   选最优：封面相同是最强信号，演员/年份/类型/导演/备注一致加分；
        //   全部零分（基准为空或字段都缺）时退回第一条，不会比旧行为差。
        String firstAlive = "";
        int bestScore = 0;
        final boolean dbg = LOG.isDebugEnabled();
        StringBuilder pickLog = dbg ? new StringBuilder() : null;
        for (Movie.Video video : cachedCandidates) {
            if (video == null || !TextUtils.equals(video.sourceKey, sourceKey)
                    || TextUtils.isEmpty(video.id)) {
                continue;
            }
            if (detailFallbackDeadKeys.contains(getDetailFallbackKey(sourceKey, video.id))) {
                continue;
            }
            int score = referenceMatchScore(detailFallbackRefVideo, video);
            if (dbg) {
                if (pickLog.length() > 0) {
                    pickLog.append(' ');
                }
                pickLog.append(video.id).append(':').append(score);
            }
            if (score < 0) {
                continue;   // 硬矛盾（年份冲突）：排除
            }
            // ★★ v99-r73：兜底赋值移到硬矛盾排除之后 —— 旧实现先赋兜底、后排除，
            //   导致「全站候选都被判 -1」时仍会把一条**已判为另一部片**的候选兜底选中
            //   （真机：scores=[29946:-1] picked=29946 ⇒ 切到韩国版 2013）。
            if (TextUtils.isEmpty(firstAlive)) {
                firstAlive = video.id;   // 第一条非矛盾候选 = 兜底
            }
            if (score > bestScore) {
                bestScore = score;
                firstAlive = video.id;
                if (bestScore >= 100) {
                    break;   // 封面命中，不必再扫
                }
            }
        }
        // ★ v67：同站多资源择优的诊断日志（sw 通道，release 也输出）。
        //   「切到同站另一部同名剧」排障必备：该站有几条同名候选、每条与基准的
        //   得分、最终选了谁、基准是什么。日志里一眼看出是「择优没生效」
        //   （scores 全 0 或 ref=none）还是「元数据贫瘠无从区分」。
        if (dbg && !TextUtils.isEmpty(firstAlive)) {
            LOG.sw("[FB] sameStationPick source=" + sourceKey
                    + " ref=" + describeReference(detailFallbackRefVideo)
                    + " scores=[" + pickLog + "]"
                    + " picked=" + firstAlive + " best=" + bestScore);
        }
        return firstAlive;
    }

    /** 基准资源的日志摘要（不打全串，避免日志爆炸）。 */
    private static String describeReference(Movie.Video ref) {
        if (ref == null) {
            return "none";
        }
        return "id=" + ref.id + " year=" + ref.year
                + " pic=" + (TextUtils.isEmpty(ref.pic) ? "-" : shortHash(ref.pic))
                + " actor=" + (TextUtils.isEmpty(ref.actor) ? "-" : ref.actor.length() + "字")
                + " type=" + (ref.type == null ? "-" : ref.type);
    }

    private static String shortHash(String s) {
        return Integer.toHexString(s.hashCode() & 0xffff);
    }

    /**
     * ★ v67：集数校验判据（抽成方法以便端到端验证）。
     *
     * <p>三重门全部满足才判「悬殊」：该站有多个候选（有得选，单候选的站没得换）、
     * 新源集数已知、新源集数不足基准的一半。阈值取「一半」是保守值 ——
     * 删减版通常只少几集（58→50 不会触发），而另一部同名剧往往量级不同
     * （58→20 必触发）。</p>
     */
    private boolean shouldRejectByEpisodes(int nowEpisodes) {
        // ★★ v99-r67：两处改动（用户定稿「所有源都必须过校验」）。
        //   ① 去掉 `sameStation > 1` 门 —— 单候选站的错片此前完全漏网
        //      （真机 iqiyi：只有 1 集「正片」vs 基准 51 集，`candidates=1` ⇒ 直接放行）。
        //   ② 阈值从 1/2 收紧到 1/4 —— 1/2 会把「连载中的正确源」误杀：
        //      ref 58 集、某站只更新到 20 集 ⇒ 20*2=40 < 58 判错片。真机比值：
        //      错片 1/51=0.02 命中；连载 20/58=0.34、删减 30/58=0.52 都不命中。
        // ★ v99-r69：补「多集」方向。真机：ref=1 集（韩国版）而候选 51 集（国产版）时被放行，
        //   用户切过去看到的是另一部片。上界取 6 倍以免误杀"单集被拆成几段"的正常情况。
        if (nowEpisodes <= 0 || detailFallbackRefEpisodes <= 0) {
            return false;
        }
        return nowEpisodes * 4 < detailFallbackRefEpisodes
                || nowEpisodes > detailFallbackRefEpisodes * 6;
    }

    /** ★ v67：统计一部片的总集数（seriesMap 各线路的剧集数之和）。 */
    /**
     * ★★ v99-r66：该「源 × 片」的集数。
     *
     * <p><b>旧实现是错的</b>：把所有线路的 {@code list.size()} <b>相加</b>，而
     * {@code seriesMap} 的 key 就是播放线路 ⇒ 多线路源的集数被乘了线路数。真机实测
     * （《人世间》58 集）：2 线路算出 116、10 线路算出 580。后果是集数校验里的
     * 「新源集数不足基准一半」永远不成立，校验形同虚设。</p>
     *
     * <p>现改为<b>取各线路条目数的最大值</b>（一集一条时它就等于集数）。
     * 按用户拍板：<b>不解析条目名里的集号</b> —— 电视剧的集数与条目数一致，
     * 需要解析的长剧合集包很少见，不为此引入不靠谱的启发式。</p>
     */
    private static int countSeriesEpisodes(VodInfo vodInfo) {
        if (vodInfo == null || vodInfo.seriesMap == null) {
            return 0;
        }
        int best = 0;
        for (List<VodInfo.VodSeries> list : vodInfo.seriesMap.values()) {
            if (list != null && list.size() > best) {
                best = list.size();
            }
        }
        return best;
    }

    /**
     * ★ r141：同集确认的「列表级」判据。
     *
     * <p>原名级 {@link EpisodeNameMatcher#isSameEpisodeStrict} 只比日期/期号/显式分段，
     * 认不出「同日多分段」写法：{@code 20261022-02} ≡ {@code 第20261022期下}、
     * {@code 20261022第2期} ≡ {@code 20261022中}。真机日志实测一次手动切源，
     * 6 个候选源全被判 alignNoEpisode、一个都没切过去（Toast「没有其他源包含这一集」）。</p>
     *
     * <p>补充判据：用切源选集的同一套定位器 {@link EpisodeNameMatcher#findIndex}
     * 在同一份目标列表上求最佳下标，若它指向的条目就是当前条目（名字一致），
     * 即视为同一集。定位器能给出结果时以它为准（它比纯名字面量更贴近实际选集语义）；
     * 定位器给不出结果（如纯期号 × 纯日期、无日期表）才退回名字级严格判定。</p>
     */
    private static boolean confirmSameEpisodeInList(String expectedName, String currentName,
                                                    List<VodInfo.VodSeries> list) {
        if (TextUtils.isEmpty(expectedName)) {
            return false;
        }
        // ★ r239：先构建目标源集名列表（跨轴守卫与后面的判据都要用）。
        List<String> names = null;
        if (list != null && !list.isEmpty()) {
            names = new java.util.ArrayList<>(list.size());
            for (VodInfo.VodSeries s : list) {
                names.add(s == null || s.name == null ? "" : s.name);
            }
        }
        // ★ r218：跨轴（日期式 expected → 纯期号式 current）且 expected 带内容词 ⇒ 判不可信。
        //
        //   必须放在 findIndex **之前**：下面那句 `equals(names.get(idx), currentName)` 是「自证」——
        //   idx 正是刚才用来定 playIndex 的同一套定位器算出来的，currentName 就是 names.get(idx)，
        //   于是定位器整体偏移（期号↔日期互译差一期）时它<b>必然成立</b>，守卫形同虚设。
        //   实测 1113：expected=第20260427期十亿吨跑男的料 被落成 第2期（应为 20260501 那一期）。
        if (!EpisodeNameMatcher.isCrossAxisMappingTrusted(expectedName, currentName)) {
            // ★ r239（0102-1702 日志）：跨轴守卫会误杀「日期式带内容标题」的正片。
            //   实测：
            //     expected=第 7 集 20260815第1期：初舞台（上）  current=第1期：初舞台（上）
            //     score=80、sameEpisode=true —— 逻辑上就是同一集
            //   但 nonOrdinalCjkLength(expected)=3（「初舞台」三字不算结构字），
            //   门槛 CROSS_AXIS_CONTENT_MIN=3 且用 `<` ⇒ 3<3 为假 ⇒ 判不可信 ⇒ 拒源。
            //
            //   用户选定方案 C：**独立判据优先于跨轴守卫**。
            //   r218 设这道守卫，是怕「定位器给出的 index 自证」——即 findIndex 指向谁就认谁。
            //   下面的判据都不依赖定位器：
            //     · sameEpisode：按双维轴（日期/期号）独立比对，含次期号对齐（secondaryOrdinal）；
            //     · sameEpisodeByDayGroupOneSide：按「同日 + 分段/整期」独立判。
            //   任一成立即放行；否则维持原拒绝行为。
            boolean trustedByIndependentJudge = !TextUtils.isEmpty(currentName)
                    && (EpisodeNameMatcher.sameEpisode(expectedName, currentName)
                        || EpisodeNameMatcher.sameEpisodeByDayGroupOneSide(
                                expectedName, currentName, names));
            if (trustedByIndependentJudge) {
                LOG.sw("[FB] crossAxisBypass expected=" + expectedName
                        + " actual=" + currentName);
                // 独立判据已确认同集 ⇒ 直接放行，不再让后续定位器结论推翻它。
                return true;
            } else {
                LOG.sw("[FB] crossAxisReject expected=" + expectedName + " actual=" + currentName);
                return false;
            }
        }
        if (names == null || names.isEmpty()) {
            return EpisodeNameMatcher.isSameEpisodeStrict(expectedName, currentName);
        }
        int idx = EpisodeNameMatcher.findIndex(expectedName, names);
        if (idx >= 0 && idx < names.size() && TextUtils.equals(names.get(idx), currentName)) {
            return true;
        }
        // ★ r239 修正：上面原来是「findIndex 有结果就直接 return equals(...)」，于是
        //   findIndex 落到 idx 但名字不全等时**立即 false**，后面新增的同日组补判根本走不到。
        //   实测（0102-1349 日志 id=52758）：
        //     nameDateAnchor date=20261219 ord=2 part=3 -> idx=24 tgt=20261219第2期下
        //     expected=第20261219期 actual=20261219第2期下  → alignNoEpisode（误拒）
        //   该源当日 20261219 有「上/下」两段，旧源是无标记整期 ⇒ 正是情况1，应当放行。
        //
        //   补判（仅当定位器给出的条目属于「同日正片」时才有意义）：
        //   · 同日分P标签等价（情况1）：expected 无标记、目标当日正片唯一 / 分段一致；
        //   · 名字级严格判定（保留 r218 的跨轴守卫，已在方法开头拦过）。
        boolean sameDateCandidate = idx >= 0 && idx < names.size()
                && EpisodeNameMatcher.dateOf(expectedName) > 0
                && EpisodeNameMatcher.dateOf(expectedName) == EpisodeNameMatcher.dateOf(names.get(idx));
        if (sameDateCandidate
                && EpisodeNameMatcher.sameEpisodeByDayGroupOneSide(expectedName, currentName, names)) {
            LOG.sw("[FB] confirmByDayGroup expected=" + expectedName + " actual=" + currentName
                    + " idx=" + idx + " tgt=" + (idx < names.size() ? names.get(idx) : "-"));
            return true;
        }
        if (idx >= 0 && idx < names.size()) {
            // ★ r239（方案C）：跨轴守卫那边已经用**独立判据**（sameEpisode / 同日组）
            //   确认过是同一集，这里不能再让"定位器给出的 idx 名字不等"把结论推翻。
            if (EpisodeNameMatcher.sameEpisode(expectedName, currentName)) {
                return true;
            }
            return false;      // 定位器有结论且与 currentName 不同名、也不构成同日等价 ⇒ 不同集
        }
        // 定位器无解：再试同日组等价（覆盖 currentName 不带日期的写法），最后退回严格判定
        if (EpisodeNameMatcher.sameEpisodeByDayGroupOneSide(expectedName, currentName, names)) {
            LOG.sw("[FB] confirmByDayGroup expected=" + expectedName + " actual=" + currentName);
            return true;
        }
        return EpisodeNameMatcher.isSameEpisodeStrict(expectedName, currentName);
    }

    /**
     * ★ r156：是不是「电影单片切源」场景。
     *
     * <p>条件：目标线路每条都是电影格式标签（正片/TC/TC中字/HD中字/HD国语版…），
     * 目标集数 ≤ {@link EpisodeNameMatcher#MOVIE_LINE_MAX_EPISODES}，目标片名与锚点同一部片，
     * 当前集名是电影格式名（HDTC中字v2）或纯片名（九门）。</p>
     *
     * <p>注意：`上部/下部`、`第01集` 不是电影格式标签，不会命中本分支；
     * 目标多集（>4）也不会命中，避免把电影错配到剧集。</p>
     */
    private boolean isMovieSingleCase(String expectedName, String currentName,
                                      List<VodInfo.VodSeries> list, VodInfo vodInfo) {
        if (TextUtils.isEmpty(expectedName) || vodInfo == null) {
            return false;
        }
        if (!EpisodeNameMatcher.isMovieFormatName(currentName)
                && !EpisodeNameMatcher.isTitleOnlyName(currentName)
                && !EpisodeNameMatcher.isGenericPlayLabel(currentName)) {
            return false;
        }
        int count = countSeriesEpisodes(vodInfo);
        if (count <= 0 || count > EpisodeNameMatcher.MOVIE_LINE_MAX_EPISODES) {
            return false;
        }
        if (!isMovieLikeSeries(list)) {
            return false;
        }
        if (!isSameMovieTitle(detailFallbackAnchorTitle, vodInfo.name)) {
            return false;
        }
        return EpisodeNameMatcher.isMovieFormatName(expectedName)
                || EpisodeNameMatcher.isTitleOnlyName(expectedName)
                || EpisodeNameMatcher.isGenericPlayLabel(expectedName);
    }

    /** 目标线路每条是否都是「电影单片形态」：画质/语言/版本标签，或纯片名（九门）。 */
    private boolean isMovieLikeSeries(List<VodInfo.VodSeries> list) {
        if (list == null || list.isEmpty()) {
            return false;
        }
        for (VodInfo.VodSeries s : list) {
            if (s == null || (!EpisodeNameMatcher.isMovieFormatName(s.name)
                    && !EpisodeNameMatcher.isTitleOnlyName(s.name)
                    && !EpisodeNameMatcher.isGenericPlayLabel(s.name))) {
                return false;
            }
        }
        return true;
    }

    /** 电影片名比较：允许片名尾部带年份（九门 vs 九门(2023)），真正是否同片交给 FilmIdentity。 */
    private boolean isSameMovieTitle(String a, String b) {
        if (isSameFallbackTitle(a, b)) {
            return true;
        }
        return isSameFallbackTitle(stripYearSuffix(a), stripYearSuffix(b));
    }

    private String stripYearSuffix(String s) {
        if (TextUtils.isEmpty(s)) {
            return "";
        }
        return YEAR_SUFFIX.matcher(s.trim()).replaceFirst("").trim();
    }

    /**
     * ★ r156：电影单片同片确认。
     * <p>用 {@link FilmIdentity#isSameFilmStrict}：年份/导演都未知 → 不自动切（用户拍板）；
     * 明确不是同一部片（年份不同/导演交叉不上）→ 记 mismatch 并拉黑该候选源。</p>
     *
     * <p><b>r189（B1）</b>：基准（{@code detailFallbackRefVideo}）缺失时不再一律拒绝。
     * 基准只在「首轮详情成功」时记录（见 1297 行），而黑球这次首轮源
     * {@code iqiyizyapi.com} 的 TLS 被重置 ⇒ 基准永远为空 ⇒ 8 个候选全部
     * {@code movieIdentityUnknown → alignNoEpisode}，用户 5.3 秒里看它连闪 8 站却没有画面。
     * 现在改为「候选互为佐证」自举：先记种子候选，第二个候选与之同年份/同导演（严格判据）
     * 才建立基准；共识不足（例如只有一个候选、或两个候选元数据互相矛盾）则仍不自动切，
     * 交给 r189（B2）的「请手动选源」提示。</p>
     *
     * <p><b>r189（B2）</b>：{@code autoSwitch == false} 表示用户手动选源（快速搜索/手动切源），
     * 此时按用户意图放行 —— 否则「请手动选源」提示之后用户点进去还会被同一守卫拦死，等于无路可走。</p>
     */
    private boolean confirmMovieSingleIdentity(String expectedName, String currentName,
                                               String sourceKey, String vodId, VodInfo vodInfo,
                                               boolean autoSwitch) {
        int tgtYear = vodInfo == null ? 0 : vodInfo.year;
        String tgtDirector = vodInfo == null ? "" : (vodInfo.director == null ? "" : vodInfo.director);

        if (!autoSwitch) {
            // r189（B2）：手动选源 = 用户明确意图，自动同片判据不再拦。
            movieIdentityManualPicked = true;
            LOG.sw("[FB] movieIdentityManualPick source=" + sourceKey + " id=" + vodId
                    + " expected=" + expectedName + " actual=" + currentName
                    + " tgtY=" + tgtYear + " tgtDirector=" + tgtDirector);
            return true;
        }

        int refYear = detailFallbackRefVideo == null ? 0 : detailFallbackRefVideo.year;
        String refDirector = detailFallbackRefVideo == null
                ? "" : (detailFallbackRefVideo.director == null ? "" : detailFallbackRefVideo.director);
        boolean refFromBootstrap = false;
        if (refYear <= 0 && TextUtils.isEmpty(refDirector) && movieIdentityBootstrapSet) {
            refYear = movieIdentityBootstrapYear;
            refDirector = movieIdentityBootstrapDirector;
            refFromBootstrap = true;
        }

        if (refYear <= 0 && TextUtils.isEmpty(refDirector)) {
            // r189（B1）：基准缺失 —— 走「候选互为佐证」自举。
            return bootstrapMovieIdentity(expectedName, currentName, sourceKey, vodId, tgtYear, tgtDirector);
        }

        if (!FilmIdentity.isSameFilmStrict(refYear, refDirector, tgtYear, tgtDirector)) {
            boolean conflict = FilmIdentity.isSameFilmConflict(
                    refYear, refDirector, tgtYear, tgtDirector);
            String refId = refFromBootstrap
                    ? ("bootstrap-" + movieIdentityBootstrapYear)
                    : (detailFallbackRefVideo == null ? "" : detailFallbackRefVideo.id);
            String tag = conflict ? "movieIdentityMismatch" : "movieIdentityUnknown";
            LOG.sw("[FB] " + tag
                    + " source=" + sourceKey + " id=" + vodId
                    + " expected=" + expectedName + " actual=" + currentName
                    + " ref=" + refId + "/y" + refYear
                    + " tgt=" + vodInfo.id + "/y" + tgtYear
                    + " refDirector=" + refDirector + " tgtDirector=" + tgtDirector
                    + (refFromBootstrap ? " refSrc=bootstrap" : ""));
            if (conflict) {
                detailFallbackDeadKeys.add(getDetailFallbackKey(sourceKey, vodId));
            } else {
                movieIdentityUnknownRejects++;
            }
            return false;
        }

        LOG.sw("[FB] movieSingleConfirm"
                + " source=" + sourceKey + " id=" + vodId
                + " expected=" + expectedName + " actual=" + currentName
                + " refY=" + refYear + " tgtY=" + tgtYear
                + " refDirector=" + refDirector + " tgtDirector=" + tgtDirector
                + (refFromBootstrap ? " refSrc=bootstrap" : ""));
        return true;
    }

    /**
     * r189（B1）：基准缺失时用「候选互为佐证」自举身份基准。
     *
     * <p>规则刻意保守：</p>
     * <ol>
     *   <li>第一个候选只当「种子」，<b>不</b>放行（不猜）；</li>
     *   <li>后续候选与种子满足 {@link FilmIdentity#isSameFilmStrict}（同年份或同导演，且无冲突）
     *       → 建立基准，<b>只放行当前候选</b>；</li>
     *   <li>与种子冲突 → 不拉黑、只把种子换成信息更全的那个候选，继续找共识；</li>
     *   <li>整轮凑不出共识 → 返回 false，最终由 B2 提示「无法自动确认，请手动选源」。</li>
     * </ol>
     */
    private boolean bootstrapMovieIdentity(String expectedName, String currentName,
                                           String sourceKey, String vodId, int tgtYear, String tgtDirector) {
        String key = getDetailFallbackKey(sourceKey, vodId);
        if (TextUtils.isEmpty(movieIdentitySeedKey)) {
            movieIdentitySeedKey = key;
            movieIdentitySeedYear = tgtYear;
            movieIdentitySeedDirector = tgtDirector;
            // 记一次「身份未知未放行」：这样若整轮只有这一个候选、凑不出共识，
            // B2 的「请手动选源」提示仍会触发（否则 silent 空页）。
            movieIdentityUnknownRejects++;
            LOG.sw("[FB] movieIdentitySeed source=" + sourceKey + " id=" + vodId
                    + " expected=" + expectedName + " actual=" + currentName
                    + " y=" + tgtYear + " director=" + tgtDirector);
            return false;
        }
        if (FilmIdentity.isSameFilmStrict(movieIdentitySeedYear, movieIdentitySeedDirector, tgtYear, tgtDirector)) {
            movieIdentityBootstrapSet = true;
            movieIdentityBootstrapYear = movieIdentitySeedYear;
            movieIdentityBootstrapDirector = movieIdentitySeedDirector;
            LOG.sw("[FB] movieIdentityBootstrap year=" + movieIdentityBootstrapYear
                    + " director=" + movieIdentityBootstrapDirector
                    + " seed=" + movieIdentitySeedKey + " + " + key
                    + " source=" + sourceKey + " id=" + vodId);
            movieIdentitySeedKey = "";
            return true;
        }
        LOG.sw("[FB] movieIdentitySeedConflict seed=" + movieIdentitySeedKey
                + " seedY=" + movieIdentitySeedYear + " seedDirector=" + movieIdentitySeedDirector
                + " next=" + key + " nextY=" + tgtYear + " nextDirector=" + tgtDirector);
        // 种子与当前候选互相矛盾：两个都不放行；把种子换成信息更全的一个继续找共识。
        if (tgtYear > 0 || !TextUtils.isEmpty(tgtDirector)) {
            movieIdentitySeedKey = key;
            movieIdentitySeedYear = tgtYear;
            movieIdentitySeedDirector = tgtDirector;
        }
        movieIdentityUnknownRejects++;
        return false;
    }

    /** r189（B1）：换片/彻底复位时清掉身份自举状态（都是「这一部片」的账）。 */
    private void resetMovieIdentityBootstrap() {
        movieIdentitySeedKey = "";
        movieIdentitySeedYear = 0;
        movieIdentitySeedDirector = "";
        movieIdentityBootstrapSet = false;
        movieIdentityBootstrapYear = 0;
        movieIdentityBootstrapDirector = "";
        movieIdentityUnknownRejects = 0;
        movieIdentityManualPicked = false;
        pendingSwitchSourceName = null;
    }

    /**
     * ★ v99-r66：集数校验日志用的「源形态」，形如 {@code L2[58,58] maxEp=58}。
     *
     * <p>必须把线路数与各线路条目数一起打出来 —— 否则再出现「now 与 ref 不符」时，
     * 还是分不清是「多线路被乘错」「合集条目被压扁」还是「真的是错片」。</p>
     */
    private static String describeSeriesShape(VodInfo vodInfo) {
        if (vodInfo == null || vodInfo.seriesMap == null || vodInfo.seriesMap.isEmpty()) {
            return "L0[]";
        }
        StringBuilder sb = new StringBuilder("L").append(vodInfo.seriesMap.size()).append('[');
        boolean first = true;
        for (List<VodInfo.VodSeries> list : vodInfo.seriesMap.values()) {
            if (!first) {
                sb.append(',');
            }
            sb.append(list == null ? 0 : list.size());
            first = false;
        }
        return sb.append("] maxEp=").append(countSeriesEpisodes(vodInfo)).toString();
    }

    /**
     * ★ v67：候选池里某站「未被拉黑」的候选条数（同站多资源判定的依据）。
     *
     * <p>用锚 key 读池（与轮转/择优同一口径）。只有 1 条时说明没得选，
     * 集数校验不启动（避免把唯一候选记死后无源可切）。</p>
     */
    /**
     * r133：把候选源自带的集列表（若有）并入该剧日期表的建表素材。
     *
     * <p>攒池阶段本来就在全网搜索（ac=detail），部分源回包会把播放列表解析进 {@code video.urlBean}，
     * 这类源无需再发一次详情请求，就地收集即可。同一站点组只取第一份：
     * {@link #stationGroupOf(String)} 去掉「1-」「2-」这类序号前缀后比较，
     * 使 1-非凡 / 2-非凡 / 3-非凡 这种本质同站的候选只贡献一次。
     */
    private boolean harvestCandidateSeries(Movie.Video video) {
        if (video == null) return false;
        String show = TextUtils.isEmpty(detailFallbackAnchorTitle) ? video.name : detailFallbackAnchorTitle;
        if (TextUtils.isEmpty(show)) return false;
        String station = stationGroupOf(video.sourceKey);
        if (TextUtils.isEmpty(station)) return false;
        java.util.List<String> names = seriesNamesOf(video);
        if (names == null || names.size() < 2) return false; // 回包没带集列表：交给补拉队列
        return commitHarvest(show.trim(), station, names, video.sourceKey);
    }

    /** r133：把一份集列表并入该剧日期表素材（同站只取第一份）。返回 true 表示本次真的入了表。 */
    private boolean commitHarvest(String show, String station, java.util.List<String> names, String sourceKey) {
        if (names == null || names.size() < 2 || TextUtils.isEmpty(show)) return false;
        if (!detailTableStationSeen.add(show + "|" + station)) return false;
        java.util.List<java.util.List<String>> batch = new java.util.ArrayList<>(1);
        batch.add(names);
        EpisodeNameMatcher.requestBuildDateTable(show, batch);
        if (LOG.isDebugEnabled()) {
            LOG.sw("[FB] harvestSeries show=" + show + " station=" + station
                    + " src=" + sourceKey + " n=" + names.size());
        }
        return true;
    }

    /** r133：切源前扫一遍当前候选池，把还没进过表的源补上（每个片名只扫一次）。 */
    private void sweepPoolCandidatesForTables() {
        String show = TextUtils.isEmpty(detailFallbackAnchorTitle) ? "" : detailFallbackAnchorTitle.trim();
        if (TextUtils.isEmpty(show)) return;
        if (!prefetchSweptShows.add(show)) return;
        List<Movie.Video> pool = poolOf(show);
        if (pool == null || pool.isEmpty()) return;
        for (Movie.Video v : pool) {
            try {
                if (!harvestCandidateSeries(v)) enqueuePrefetch(v);
            } catch (Throwable ignored) {
            }
        }
    }

    /** r133：从候选的 urlBean 里取第一条有内容的线路的集名；没有则返回 null。 */
    private static java.util.List<String> seriesNamesOf(Movie.Video video) {
        if (video == null || video.urlBean == null || video.urlBean.infoList == null) return null;
        for (Movie.Video.UrlBean.UrlInfo info : video.urlBean.infoList) {
            if (info == null || info.beanList == null || info.beanList.isEmpty()) continue;
            java.util.List<String> one = new java.util.ArrayList<>(info.beanList.size());
            for (Movie.Video.UrlBean.UrlInfo.InfoBean bean : info.beanList) {
                if (bean != null && !TextUtils.isEmpty(bean.name)) one.add(bean.name);
            }
            if (!one.isEmpty()) return one;
        }
        return null;
    }

    /** r133：站点分组键 —— 去掉「1-」「2_」这类序号前缀，便于识别本质同站的多个源。 */
    private static String stationGroupOf(String sourceKey) {
        if (TextUtils.isEmpty(sourceKey)) return "";
        String s = sourceKey.trim();
        int i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        if (i > 0 && i < s.length()) {
            char c = s.charAt(i);
            if (c == '-' || c == '_' || c == '.' || c == ' ') s = s.substring(i + 1);
        }
        return s.trim().toLowerCase();
    }

    /**
     * r134：把「urlBean 里没有集列表」的候选排进补拉队列。
     *
     * <p>同站点组已经贡献过集列表的（{@code detailTableStationSeen}）直接跳过，
     * 使 1-非凡 / 2-非凡 / 3-非凡 这类本质同站的马甲只补拉第一份。</p>
     */
    private void enqueuePrefetch(Movie.Video video) {
        // r189（A1）：页面已销毁 / 本轮补拉已熔断 ⇒ 不再入队。
        if (prefetchStopped) return;
        if (video == null || TextUtils.isEmpty(video.sourceKey)) return;
        String show = TextUtils.isEmpty(detailFallbackAnchorTitle) ? video.name : detailFallbackAnchorTitle;
        if (TextUtils.isEmpty(show)) return;
        String station = stationGroupOf(video.sourceKey);
        if (TextUtils.isEmpty(station)) return;
        // r189（A3）：本轮超时过的站点组不再补拉（只降权 harvest，不影响它作为可播放候选）。
        if (prefetchDemotedStations.contains(station)) return;
        if (detailTableStationSeen.contains(show.trim() + "|" + station)) return;
        String key = video.sourceKey + "|" + video.id;
        if (!prefetchQueuedKeys.add(key)) return;
        prefetchQueue.add(video);
        pumpPrefetch();
    }

    /**
     * r134：补拉队列单飞推进 —— 一次只放一个请求，超时丢弃。
     *
     * <p>r189：超时由 {@link #PREFETCH_TIMEOUT_MS}（6s）判定且会真正取消请求；
     * 已熔断（{@link #prefetchStopped}）时队列不再推进。</p>
     */
    private void pumpPrefetch() {
        if (prefetchStopped || prefetchBusy) return;
        Movie.Video video = null;
        while (!prefetchQueue.isEmpty()) {
            Movie.Video queued = prefetchQueue.poll();
            if (queued == null || TextUtils.isEmpty(queued.sourceKey)) continue;
            // r189（A3）：降权站点的排队项直接丢弃（它仍在候选池里，只是不再补拉集名）。
            if (prefetchDemotedStations.contains(stationGroupOf(queued.sourceKey))) continue;
            video = queued;
            break;
        }
        if (video == null) return;
        String show = TextUtils.isEmpty(detailFallbackAnchorTitle) ? video.name : detailFallbackAnchorTitle;
        prefetchInFlightShow = show == null ? "" : show.trim();
        prefetchInFlightKey = video.sourceKey + "|" + video.id;
        prefetchInFlightStation = stationGroupOf(video.sourceKey);
        prefetchBusy = true;
        if (LOG.isDebugEnabled()) {
            LOG.sw("[FB] prefetchStart key=" + prefetchInFlightKey + " show=" + prefetchInFlightShow);
        }
        prefetchWatchdog.removeCallbacks(prefetchWatchdogTask);
        prefetchWatchdog.postDelayed(prefetchWatchdogTask, PREFETCH_TIMEOUT_MS);
        try {
            sourceViewModel.prefetchDetail(video.sourceKey, String.valueOf(video.id));
        } catch (Throwable th) {
            LOG.sw("[FB] prefetchStart fail " + th);
            finishPrefetch();
        }
    }

    /** r134：补拉回来的详情 —— 只取集名并入建表素材，不碰当前播放源任何状态。 */
    private void onPrefetchDetailArrived(AbsXml absXml) {
        if (!prefetchBusy) return;
        String show = prefetchInFlightShow;
        try {
            java.util.List<String> names = null;
            String srcKey = "";
            if (absXml != null && absXml.movie != null
                    && absXml.movie.videoList != null && !absXml.movie.videoList.isEmpty()) {
                Movie.Video v = absXml.movie.videoList.get(0);
                names = seriesNamesOf(v);
                srcKey = absXml.sourceKey == null ? "" : absXml.sourceKey;
            }
            if (names != null && names.size() >= 2 && !TextUtils.isEmpty(show)) {
                commitHarvest(show, stationGroupOf(srcKey), names, srcKey);
                // r189（A3）：一次成功即清零连续超时计数 —— 熔断只针对「连续」坏站点。
                prefetchConsecutiveTimeouts = 0;
                if (LOG.isDebugEnabled()) {
                    LOG.sw("[FB] prefetchSeries key=" + prefetchInFlightKey + " n=" + names.size());
                }
            } else {
                // 回包成功但没有集列表：也算一次「有响应」，不应累加到熔断计数。
                prefetchConsecutiveTimeouts = 0;
                if (LOG.isDebugEnabled()) {
                    LOG.sw("[FB] prefetchEmpty key=" + prefetchInFlightKey);
                }
            }
        } catch (Throwable ignored) {
        }
        finishPrefetch();
    }

    /** r134：收尾当前补拉（清看门狗 / 释放单飞位 / 续跑队列）。 */
    private void finishPrefetch() {
        prefetchWatchdog.removeCallbacks(prefetchWatchdogTask);
        prefetchBusy = false;
        prefetchInFlightKey = null;
        prefetchInFlightShow = null;
        prefetchInFlightStation = null;
        pumpPrefetch();
    }

    /**
     * r189（A1）：补拉硬停 —— 清队列、释单飞位、摘看门狗，并掐掉在飞补拉请求。
     *
     * <p>为什么必须单独有它：{@code onDestroy()} 原先只 {@code cancelTag("detail")}，
     * 看门狗每 9s 仍会从队列拉起下一个死源，于是日志里出现「详情页已销毁 72 秒后
     * 还在一条接一条 prefetchTimeout」的 8×9s 空转（11:31:48–11:32:51）。</p>
     *
     * <p>用独立 tag {@link #PREFETCH_TAG}：只掐补拉，绝不误杀当前播放源的详情请求。</p>
     */
    private void stopPrefetch() {
        prefetchStopped = true;
        prefetchQueue.clear();
        prefetchQueuedKeys.clear();
        prefetchBusy = false;
        prefetchInFlightKey = null;
        prefetchInFlightShow = null;
        prefetchInFlightStation = null;
        prefetchWatchdog.removeCallbacksAndMessages(null);
        try {
            OkGo.getInstance().cancelTag(PREFETCH_TAG);
        } catch (Throwable ignored) {
        }
    }

    /**
     * r189（A3）：换片/新片进来时重新开放补拉。
     *
     * <p>只清「本会话降权」与连续超时计数；{@code detailTableStationSeen} 是跨片按
     * 「片名|站点」记账的，不能清，否则同一部片会重复补拉同一站。</p>
     */
    private void resetPrefetchGate() {
        prefetchStopped = false;
        prefetchConsecutiveTimeouts = 0;
        prefetchDemotedStations.clear();
    }

    private int countSameStationCandidates(String sourceKey) {
        if (TextUtils.isEmpty(sourceKey)) {
            return 0;
        }
        List<Movie.Video> cachedCandidates = poolOf(detailFallbackAnchorTitle);
        if (cachedCandidates == null) {
            return 0;
        }
        int n = 0;
        for (Movie.Video video : cachedCandidates) {
            if (video == null || !TextUtils.equals(video.sourceKey, sourceKey)
                    || TextUtils.isEmpty(video.id)) {
                continue;
            }
            if (detailFallbackDeadKeys.contains(getDetailFallbackKey(sourceKey, video.id))) {
                continue;
            }
            n++;
        }
        return n;
    }

    /**
     * ★ v66：候选与「基准资源」的相似度打分（用于同站多资源择优）。
     *
     * <p><b>返回 -1 = 硬矛盾</b>（两边都有年份且不同）——同一部片跨站的年份一致是
     * 常态，年份冲突几乎必然是另一部（如两部《人世间》一新一旧），调用方应排除。</p>
     *
     * <p><b>为什么不能要求字段全等</b>：同一部剧在不同站的元数据完整度与叫法
     * 都不同 —— A 站演员列全（雷佳音,辛柏青,宋佳…）、B 站只列前两个；
     * 类型叫 {@code 剧情/家庭} 与 {@code 剧情,家庭} 甚至 {@code 国产剧}。
     * 全等判定会让「更全的站」与「不全的站」互相丢分，同一部被误判。
     * 故演员/类型/导演一律走 {@link #metaRelated} 的<b>相容匹配</b>
     * （按分隔符拆集合，一方是另一方的子集即算匹配），「不全」不再丢分。</p>
     *
     * <p>权重设计：封面（{@code pic} URL 完全相同）是<b>最强</b>信号 —— 同站两部
     * 不同剧海报必然不同，而同一部片跨站常用同一张海报；片名/演员次之；
     * 年份/类型/导演辅助。</p>
     */
    private static int referenceMatchScore(Movie.Video ref, Movie.Video v) {
        if (ref == null || v == null) {
            return 0;
        }
        // 硬矛盾：两边都有年份且不同 ⇒ 排除（见方法注释）
        if (ref.year > 0 && v.year > 0 && ref.year != v.year) {
            return -1;
        }
        int score = 0;
        if (!TextUtils.isEmpty(ref.pic) && ref.pic.equals(v.pic)) {
            score += 100;
        }
        if (!TextUtils.isEmpty(ref.name)
                && ref.name.trim().equals(v.name == null ? "" : v.name.trim())) {
            score += 20;
        }
        if (metaRelated(ref.actor, v.actor)) {
            score += 20;
        }
        if (ref.year > 0 && ref.year == v.year) {
            score += 15;
        }
        if (metaRelated(ref.type, v.type)) {
            score += 10;
        }
        if (metaRelated(ref.director, v.director)) {
            score += 10;
        }
        // ★ v99-r73：地区交叉 +5（用户定稿：演员/导演/类型/地区的交叉口径用于信息匹配打分）。
        //   弱信号（不同地区的同片几乎不会出现，但同地区不同片很常见），只作末位辅助。
        if (metaRelated(ref.area, v.area)) {
            score += 5;
        }
        return score;
    }

    /**
     * 两个元数据字段是否「相容」：按常见分隔符拆成标签集合后，
     * 一方是另一方的<b>子集</b>（含相等）即算匹配。
     *
     * <p>容忍三种现实差异：①完整度（演员列全 vs 列不全）；②分隔符与顺序
     * （{@code 雷佳音,辛柏青} vs {@code 辛柏青/雷佳音}）；③叫法一致但组合不同
     * （{@code 剧情} vs {@code 剧情/家庭}）。任一侧为空返回 false（不猜）。</p>
     */
    /**
     * ★ v99-r74：演员/导演/类型/地区的交叉匹配 —— 实现已收敛到 {@link FilmIdentity}，
     * 避免 DetailActivity 与 RoomDataManger 各留一份口径（那是最容易分叉的地方）。
     */
    private static boolean metaRelated(String a, String b) {
        return FilmIdentity.metaRelated(a, b);
    }

    /** 按常见分隔符拆元数据字段为标签集合（统一 trim，滤空）。 */
    private static Set<String> splitMetaTags(String s) {
        Set<String> out = new HashSet<>();
        for (String p : s.split("[/,，、|;；\\s]+")) {
            String t = p.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    /**
     * ★ v66：把一条视频浅拷贝成「基准资源」快照。
     *
     * <p>只带择优用得上的字段。必须拷贝而不是持有引用：{@code mVideo} 会在切源后
     * 被整体替换，基准要始终指向「进详情时看的那条」。</p>
     */
    private static Movie.Video snapshotReference(Movie.Video v) {
        if (v == null) {
            return null;
        }
        Movie.Video r = new Movie.Video();
        r.id = v.id;
        r.sourceKey = v.sourceKey;
        r.name = v.name;
        r.pic = v.pic;
        r.type = v.type;
        r.lang = v.lang;
        r.area = v.area;
        r.year = v.year;
        r.state = v.state;
        r.note = v.note;
        r.actor = v.actor;
        r.director = v.director;
        return r;
    }

    /**
     * 把缓存整理成「每站一条、按质量降序」的轮转顺序。
     *
     * <p>做三件事，缺一不可：
     * <ol>
     *   <li><b>按站点折叠</b>：同站多条同名结果只留一条（取源时本来就只认第一条）；</li>
     *   <li><b>按显示名精确去重</b>：显示名一字不差的源只保留一个。这里是
     *       {@code String.equals} 的<b>完全相等</b>判定，绝不做包含/前缀/相似度匹配——
     *       {@code 非凡资源} / {@code 非凡采集} / {@code 🍯HG·🐝非凡资源} 这类
     *       「局部名字重叠」的站点必须全部保留；</li>
     *   <li><b>按质量分降序</b>：质量分取自 {@link SourceQualityStore}，让切源与
     *       搜索页共用同一套站点优劣判断。</li>
     * </ol>
     */
    private List<String> buildFallbackCycleOrder(List<Movie.Video> cachedCandidates) {
        // ★ v69：快照是「单次调用内有效」的日志副产品（见字段注释）。
        //   每次进入本方法先作废，避免池子为空时残留上一份、把日志打到错误的分数上。
        detailFallbackCycleOrderSnapshot = null;
        Map<String, Movie.Video> byKey = new LinkedHashMap<>();
        for (Movie.Video video : cachedCandidates) {
            if (video == null || TextUtils.isEmpty(video.id) || TextUtils.isEmpty(video.sourceKey)) {
                continue;
            }
            SourceBean source = ApiConfig.get().getSource(video.sourceKey);
            if (source == null || !source.isSearchable()) {
                continue;
            }
            if (byKey.containsKey(video.sourceKey)) {
                continue;
            }
            // ★ v99-r15（P1-4）：显示名去重已移到排序之后。
            //
            //   原先在这里就去重（保留先出现的那个），但此刻还没有质量分 ——
            //   「保留先出现的」实际取决于聚合搜索哪个站先返回，纯粹是网络快慢、
            //   随机。两个 key 不同、显示名相同的站（多个「量子资源」很常见）
            //   于是可能丢掉真正能用的那个，表现为「明明有片却切不过去」。
            //
            //   顺带修掉一处注释与实现的矛盾：原注释写「通常是质量更好的，
            //   见下方排序」，但排序在去重之后才发生，这个前提根本不成立。
            byKey.put(video.sourceKey, video);
        }
        if (byKey.isEmpty()) {
            return new ArrayList<>();
        }
        final List<String> keys = new ArrayList<>(byKey.keySet());
        // 质量分降序；同分按显示名升序，保证顺序稳定可复现
        try {
            final SourceQualityStore.Snapshot snapshot = SourceQualityStore.snapshot(keys);
            // ★ v69：留给 logCycleOrder 复用，避免排序之外再读一遍 Hawk
            detailFallbackCycleOrderSnapshot = snapshot;
            if (!snapshot.hasAnyHistory()) {
                // 冷启动：所有源都是中性分，排序不会改变任何顺序，省下这轮 O(n log n)
                // （探索加成在无历史时恒为 0，见 Snapshot.exploreBonus）
                return keys;
            }
            // ★ P2-2：把显示名一次性预取成 Map，避免比较器内 O(n log n) 次
            //   ApiConfig.get().getSource() 查表（每次比较都要查两遍）。
            // ★ v99-r15：这张表现在还兼作「排序后按名去重」的查找表。
            final Map<String, String> nameByKey = new LinkedHashMap<>(keys.size() * 2);
            for (String k : keys) {
                nameByKey.put(k, detailFallbackDisplayName(k));
            }
            java.util.Collections.sort(keys, new Comparator<String>() {
                @Override
                public int compare(String a, String b) {
                    // ★ v99-r15（P1-2）：用「质量分 + 探索加成」排序，
                    //   让样本少的新源也有机会进前列（否则永远 0.5 排尾）。
                    //   加成只依赖构造时定死的 samples/lnTotal ⇒ 纯函数，传递性有保证。
                    int byQuality = Double.compare(snapshot.sortScore(b), snapshot.sortScore(a));
                    if (byQuality != 0) {
                        return byQuality;
                    }
                    String na = nameByKey.get(a);
                    String nb = nameByKey.get(b);
                    if (na == null) {
                        na = "";
                    }
                    if (nb == null) {
                        nb = "";
                    }
                    return na.compareTo(nb);
                }
            });
            // ★ v99-r15（P1-4）：同名站去重放在排序之后 —— 保留分数更高的那个。
            //   走到这里 keys 已按 sortScore 降序，所以「第一次出现」就是最高分。
            //   同分时上面已按显示名升序稳定排序，故同分同名仍按 key 字典序稳定。
            List<String> deduped = new ArrayList<>(keys.size());
            Set<String> seenNames = new java.util.HashSet<>();
            for (String k : keys) {
                String name = nameByKey.get(k);
                if (name == null || name.isEmpty()) {
                    // 取不到显示名的不参与去重（宁可留着一个，也不要误删）
                    deduped.add(k);
                    continue;
                }
                if (seenNames.add(name)) {
                    deduped.add(k);
                }
            }
            return deduped;
        } catch (Throwable th) {
            LOG.e("buildFallbackCycleOrder sort fail: " + th);
        }
        return keys;
    }

    /**
     * ★ v68：是否应当按「换片」重置切源状态（基准资源/死站/圈/锚全部清空）。
     *
     * <p><b>首次切源不算换片</b>：{@code cycleTitle} 初值为空串，与任何片名都
     * 「不相等」。旧逻辑把这种「不相等」一律当换片处理，于是用户第一次点切源时
     * 就把首轮详情刚记录的基准资源（{@link #detailFallbackRefVideo}）清掉了 ——
     * 红牛/虎牙案例的同站择优失效（所有站 {@code ref=none}）正是由此而来。</p>
     *
     * <p><b>片名漂移也不算换片</b>：切源过程中 {@code vod_name} 会被替换成新站
     * 写法（{@code 人世间} → {@code 人世间TV版}），normalize 剥不掉版号类修饰，
     * 严格相等会误判换片、二次清掉基准。故用 {@link ShowTitleKey#sameFilmTitle}
     * 做同片判定（形态词算同片修饰；序号/数字/季数不同仍算换片）。</p>
     */
    private static boolean needResetForFilmSwitch(String cycleTitle, String normalizedTitle) {
        if (TextUtils.isEmpty(cycleTitle)) {
            return false;   // 首次切源：只记录片名，不清理
        }
        return !ShowTitleKey.sameFilmTitle(cycleTitle, normalizedTitle);
    }

    /** 取站点显示名，取不到就退回 key，保证排序键永不为 null。 */
    private String detailFallbackDisplayName(String sourceKey) {
        try {
            SourceBean source = ApiConfig.get().getSource(sourceKey);
            if (source != null && !TextUtils.isEmpty(source.getName())) {
                return source.getName();
            }
        } catch (Throwable ignored) {
            // 取不到不是错误，退回 key 即可
        }
        return sourceKey == null ? "" : sourceKey;
    }

    private Movie.Video detailFallbackCacheVideo(String title, String sourceKey) {
        List<Movie.Video> cachedCandidates = poolOf(title);
        if (cachedCandidates == null) {
            return null;
        }
        for (Movie.Video video : cachedCandidates) {
            if (video != null && TextUtils.equals(video.sourceKey, sourceKey) && !TextUtils.isEmpty(video.id)) {
                return video;
            }
        }
        return null;
    }

    /**
     * 按「站点 + 具体候选 id」精确取缓存条目。
     *
     * <p>选源时挑中的是具体一条候选（可能是该站的第 2、3 条），显示海报/站点指示
     * 必须沿用同一条，不能各自再取「该站第一条」，否则海报与实际播放的条目对不上。</p>
     */
    private Movie.Video detailFallbackCacheVideo(String title, String sourceKey, String videoId) {
        if (!TextUtils.isEmpty(videoId)) {
            List<Movie.Video> cachedCandidates = poolOf(title);
            if (cachedCandidates != null) {
                for (Movie.Video video : cachedCandidates) {
                    if (video != null && TextUtils.equals(video.sourceKey, sourceKey)
                            && TextUtils.equals(video.id, videoId)) {
                        return video;
                    }
                }
            }
        }
        return detailFallbackCacheVideo(title, sourceKey);
    }

    /**
     * 全网搜索型切源：这次搜索覆盖「全部可搜可换的源」（含当前正在播放的源），
     * 结果会通过 onDetailFallbackSearchResult 累积进 detailFallbackCache，
     * 供后续点击切源时零网络地轮转。
     */
    private void startDetailFallback() {
        // 片名必须先解析出来——探路/恢复缓存都依赖它
        detailFallbackTitle = vod_name == null ? "" : vod_name.trim();
        if (TextUtils.isEmpty(detailFallbackTitle)) {
            // ★ v99-r65：这条也是「静默 return」，手动路径要把原因交给菜单去弹。
            detailFallbackDenyMsg = "片名缺失，无法匹配其它片源";
            LOG.sw("[FB] swapDeny reason=blankTitleInner manual="
                    + (detailFallbackManualSwap ? 1 : 0));
            if (!detailFallbackManualSwap) {
                showDetailEmpty();
            }
            return;
        }
        // 方案D：二次进同一部片，先从 Hawk 恢复上次的候选池（可能一次网络都不发）

        // ★ v99-r58：队列已在跑（后台档攒池中）时<b>绝不重建</b>。
        //   重建会清空并重排 sourceOrder，而 nextIndex 是老队列的下标 —— 两者一旦错位，
        //   要么漏掉一批源、要么把同一批源再问一遍。
        String probeKey = "";
        if (!detailFallbackPoolFilling) {
            SourceQualityStore.Snapshot fbSnapshot = prepareDetailFallbackSourceOrder();
            if (detailFallbackSourceOrder.isEmpty()) {
                // ★ v99-r65：同样把原因交出去。手动路径由菜单统一弹一次，这里不弹，
                //   否则「没有可切换的片源」会叠成两个 Toast。
                detailFallbackDenyMsg = "没有可切换的片源";
                LOG.sw("[FB] swapDeny reason=noSearchableSource manual="
                        + (detailFallbackManualSwap ? 1 : 0));
                if (!detailFallbackManualSwap) {
                    if (!detailFallbackKeepCurrentDetail) {
                        showDetailEmpty();
                    } else {
                        Toast.makeText(this, "没有更多可切换的片源", Toast.LENGTH_SHORT).show();
                    }
                }
                return;
            }
            // ★ 探路要单独朝「最稳的站」打一枪，就必须把它从队列里摘掉：
            //   否则同一个站点会被搜两次（探路一次 + 队列一次），白扔一个请求不说，
            //   还让最稳的那个站重复占用一个并发名额。探路没命中时再补回队尾（见
            //   requeueProbeSource），不会因此漏掉该站。
            probeKey = pickBestProbeSource(fbSnapshot);
            if (!TextUtils.isEmpty(probeKey)) {
                detailFallbackSourceOrder.remove(probeKey);
            }
        }

        // ★ v99-r58：攒池队列可能正从后台档延续下来。此时<b>不能</b>重建队列/重置令牌，
        //   否则在途请求回来时令牌已变，会被守卫当成陌生请求丢掉 ——
        //   这正是 r57 真机「池子锁死 30」的直接成因。
        final boolean reuseFilling = detailFallbackPoolFilling;
        detailFallbackActive = true;
        detailFallbackSearching = true;
        detailFallbackSearchCollecting = true;
        detailFallbackSearchTimedOut = false;
        detailFallbackDetailTimedOut = false;
        detailFallbackSearchTimeoutScheduled = false;
        detailFallbackLoadingCandidate = false;
        detailFallbackConfirmed = false;
        // 清掉上一轮可能残留的「提前消费」预约，避免旧预约抢在本轮前面放片
        detailFallbackEarlyConsumeScheduled = false;
        if (llLayout != null) {
            llLayout.removeCallbacks(detailFallbackEarlyConsume);
        }
        if (!reuseFilling) {
            detailFallbackBatchIndex = 1;
            detailFallbackToken = "detail_fallback_" + (++detailFallbackRequestIndex);
            // 批令牌是「这条结果属于本任务还是上个任务」的唯一凭据
            // （见 onDetailFallbackSearchResult 的守卫），必须在首次派发前定好。
            detailFallbackBatchToken = detailFallbackToken + "_batch_" + detailFallbackBatchIndex;
            detailFallbackNextSourceIndex = 0;
        }
        detailFallbackBatchStartMs = System.currentTimeMillis();
        // 重开 8s 前台窗口（记账 / 提前消费 / 并发档位都看它）
        detailFallbackPoolFrontWindowClosed = false;
        if (llLayout != null) {
            llLayout.removeCallbacks(detailFallbackTimeout);
            llLayout.postDelayed(detailFallbackTimeout, DETAIL_FALLBACK_SEARCH_TIMEOUT_MS);
            detailFallbackSearchTimeoutScheduled = true;
        }
        LOG.sw("[FB] startSearch title=" + detailFallbackTitle
                + " sources=" + detailFallbackSourceOrder.size()
                + " reuse=" + (reuseFilling ? 1 : 0));
        // 提速到前台档（已在跑则只提档不重建队列）；ensurePoolFilling 内部会处理派发与硬闸
        ensurePoolFilling(DETAIL_FALLBACK_MAX_SEARCH, "switch");
        // ★ r218b：原「5s 后回落」已删（从未生效的死代码，详见 detailFallbackPoolConcurrency 的注释）。
        //   档位回落本来就有两个执行者：resetDetailFallbackKeepCache()（切源成功后）
        //   与 finishDetailFallbackSearchOnTimeout()（8s 前台窗口结束）。
        // 方案A：探路。队列已复用时不探 —— 队列本身正在覆盖全部源，
        // 再朝同一个站单独打一枪等于把它搜两次。
        if (!reuseFilling) {
            startDetailFallbackProbe(probeKey);
        }
        // ★ 切源不盖全屏 Loading。
        // showLoading() 会用 LoadSir 的全屏遮罩盖住整个页面（含正在播放的播放器），
        // 在候选频繁失败时表现为「一直卡在 Loading」——这正是「点了像卡死」的根源。
        // 改为页面内轻量提示：内容与播放器保持可见，用户能立刻看到反馈。
        showDetailFallbackTip();
    }

    /**
     * 切源期间的状态提示：写在页面内的「播放地址」行上，不弹 Toast、不盖 Loading。
     *
     * <p>为什么不用 Toast：切源是连续动作（用户可能连点），Toast 会排队堆叠，
     * 后一条盖住前一条，体感像是"卡住了"。写进页面则始终只有一条，且位置固定。
     */
    private void showDetailFallbackTip() {
        try {
            if (!isFinishing() && !isDestroyed()) {
                setTextShow(tvPlayUrl, "播放地址：", "正在切换片源…");
                // ★ r206：页面上还没有内容时，全屏 Loading 的文案同步成「正在为《片名》搜索可用片源」。
                //   r214：原文案是「匹配其它片源」，但这条分支只在 hasRenderedDetail()==false 时进入
                //   —— 本页从来没有过可播内容，「其它」没有指代对象（豆瓣影视库点「立即播放」就是
                //   第一次找源）。统一收口到 detailSearchingTip()，与 loadDetail 的 fallback 分支一致。
                if (!hasRenderedDetail()) {
                    showLoadingTip(detailSearchingTip());
                }
            }
        } catch (Throwable th) {
            LOG.e("showDetailFallbackTip fail: " + th);
        }
    }

    /**
     * 切源前调用：记录切源前实际正在播放的 源/线路/集。
     * 预览模式下实际播放对象是 previewVodInfo（PlayFragment.mVodInfo 指向它），
     * 播放器里的切集/自动连播只更新它，详情页 vodInfo.playIndex 是过期的，
     * 所以必须读实际对象，并且必须在 loadDetail 覆盖 sourceKey/vodId 之前捕获。
     */
    private void captureLivePlaybackSnapshot() {
        fallbackFromValid = false;
        VodInfo playing = showPreview && previewVodInfo != null ? previewVodInfo : vodInfo;
        if (playing == null || playing.seriesMap == null || TextUtils.isEmpty(playing.playFlag)) {
            return;
        }
        List<VodInfo.VodSeries> list = playing.seriesMap.get(playing.playFlag);
        if (list == null || list.isEmpty()) {
            return;
        }
        int idx = Math.max(0, Math.min(playing.playIndex, list.size() - 1));
        // ★ r218f：源/片必须取自 **playing 对象自己**，不能取 DetailActivity 的 sourceKey/vodId 字段。
        //
        //   真机 1642 铁证：16:42:51 从 api_3/108350（进度 1288323ms）切到 Clun📚在线_创享/161859，
        //   日志打出 `migrateSkip reason=noRecord arg -> Clun.../161859 ep=第1集`
        //   随后 `migrateByName no-op reason=oldZero ep=第01集 from=Clun📚在线_创享/161859`。
        //   注意那行的矛盾：源是 **Clun（新）**、集名 `第01集` 却是 **api_3（旧）** 的写法。
        //
        //   成因：本方法在 detailResult 里被调用时（DetailActivity:1713），
        //   `sourceKey`/`vodId` 字段**已被 loadDetail 改成新源**，而 `playing`（previewVodInfo）
        //   仍是旧源对象。旧实现取字段 ⇒ 快照 = 新源 + 旧 flag/index/集名，
        //   拿这个错误 key 去查旧进度必然读到 0，于是「没有可迁移的值」→ 从头播。
        //
        //   改为优先用 playing 自己的 sourceKey/id（VodInfo 自带，切源前的对象上就是旧源），
        //   字段只作兜底。三处调用点（1713 / 2805 / 6644）语义因此统一为「谁在播就记谁」。
        String playSrc = playing.sourceKey;
        String playVodId = playing.id;
        fallbackFromSourceKey = !TextUtils.isEmpty(playSrc)
                ? playSrc : (sourceKey == null ? "" : sourceKey);
        fallbackFromVodId = !TextUtils.isEmpty(playVodId)
                ? playVodId : (vodId == null ? "" : vodId);
        fallbackFromFlag = playing.playFlag;
        fallbackFromIndex = idx;
        fallbackFromName = list.get(idx).name == null ? "" : list.get(idx).name;
        fallbackFromUrl = list.get(idx).url == null ? "" : list.get(idx).url;
        fallbackFromValid = !TextUtils.isEmpty(fallbackFromName);

    }

    /**
     * 预览模式下把实际播放位置回写详情页 vodInfo，
     * 保证后续 insertVod 存的集数记忆与用户实际看到的一致。
     *
     * 注意：切源时 previewVodInfo 仍是【旧源】对象，其 playFlag/playIndex 是旧源的语义。
     * 只有当旧源的线路在新源里确实存在、且该线路下"下标对应同一集"时才能采纳，
     * 否则会把新源刚按内容重定位好的下标覆盖错（如新源前部多了特别篇）。
     */
    private void syncActualPlayingIntoVodInfo() {
        VodInfo actual = showPreview ? previewVodInfo : null;
        if (actual == null || vodInfo == null || actual == vodInfo) {
            return;
        }
        if (vodInfo.seriesMap == null || vodInfo.seriesMap.isEmpty()) {
            return;
        }
        // 判断是否为跨源同步：actual 的影片标识与当前 vodInfo 不一致 → 下标语义不同，不可直接搬
        boolean crossSource = !TextUtils.isEmpty(actual.sourceKey)
                && !TextUtils.isEmpty(vodInfo.sourceKey)
                && !TextUtils.equals(actual.sourceKey, vodInfo.sourceKey);

        // 只同步「确实有效」的线路：actual.playFlag 必须在 vodInfo.seriesMap 里能取到非空列表
        boolean flagSynced = false;
        if (!TextUtils.isEmpty(actual.playFlag) && vodInfo.seriesMap.containsKey(actual.playFlag)) {
            List<VodInfo.VodSeries> target = vodInfo.seriesMap.get(actual.playFlag);
            if (target != null && !target.isEmpty()) {
                vodInfo.playFlag = actual.playFlag;
                flagSynced = true;
            }
        }

        if (actual.playIndex < 0) {
            return;
        }

        if (!crossSource) {
            // 同源：直接同步即可（播放器切集/自动连播只更新 previewVodInfo）
            vodInfo.playIndex = actual.playIndex;
            return;
        }

        // 跨源：必须做「内容一致性」校验后才能采纳下标
        if (!flagSynced) {
            // 旧源线路在新源不存在，下标毫无参考价值，采纳必然错位
            return;
        }
        String actualName = getSeriesNameSafely(actual, actual.playFlag, actual.playIndex);
        String targetName = getSeriesNameSafely(vodInfo, vodInfo.playFlag, actual.playIndex);
        // ★ 跨源采纳裸下标的前提是「两侧该下标确实指向同一集」—— 本方法开头的注释
        //   就是这么写的（"否则会把新源刚按内容重定位好的下标覆盖错"）。
        //   但原实现用的守卫 positionTrustedAcrossDomain 是为**播放时间迁移**设计的，
        //   它对跨域**一律放行**（跨域数值不可比，放行是为了"切对集却丢时间"）。
        //   拿它当"下标可否采纳"的守卫属于错配：
        //
        //   实测《我家那闺女2026》旧源=最大资源 / 新源=豪华：
        //     旧源 idx16 = 20260906第2期上   新源 idx16 = 加更版第2期
        //   两侧在**同一期内「上/下」的排列顺序相反**（旧源 下→上，新源 上→下），
        //   裸下标必然错位；而跨域放行让这个错位畅通无阻
        //   ⇒ 用户可见的现象就是「第2期上 切到了 加更版第2期」。
        //
        //   改为要求**内容级同集证据**（sameEpisode：同名、或同域 score≥80、或同日期同分段）。
        //   无证据就不搬 —— 保留 restoreDetailFallbackEpisode 按内容定位的结果。
        if (!EpisodeNameMatcher.sameEpisode(actualName, targetName)) {
            return;
        }
        vodInfo.playIndex = actual.playIndex;
    }

    private String getSeriesNameSafely(VodInfo info, String flag, int index) {
        if (info == null || info.seriesMap == null || TextUtils.isEmpty(flag) || index < 0) {
            return "";
        }
        List<VodInfo.VodSeries> list = info.seriesMap.get(flag);
        if (list == null || index >= list.size()) {
            return "";
        }
        VodInfo.VodSeries s = list.get(index);
        return s == null || s.name == null ? "" : s.name;
    }
    
    /**
     * 实际在播对象：预览模式下是 previewVodInfo（播放器切集/自动连播只更新它），否则详情页 vodInfo
     */
    private VodInfo getActualPlayingVodInfo() {
        return (showPreview && previewVodInfo != null) ? previewVodInfo : vodInfo;
    }

    private VodInfo.VodSeries getCurrentSeriesOf(VodInfo info) {
        if (info == null || info.seriesMap == null || TextUtils.isEmpty(info.playFlag)) {
            return null;
        }
        List<VodInfo.VodSeries> list = info.seriesMap.get(info.playFlag);
        if (list == null || list.isEmpty()) {
            return null;
        }
        int idx = Math.max(0, Math.min(info.playIndex, list.size() - 1));
        return list.get(idx);
    }

    /**
     * 判断两个条目是否"同一内容的两个版本"：
     * - 两边都提取到集数号：号相同且名字不同 → 同内容（第01集中字 ↔ 第01集国语）
     * - 两边都提取不到集数号：仅当该线路条目 ≤3（电影多版本场景）且名字不同 → 同内容（HD中字 ↔ HD国语）
     * - 一边有号一边没有：视为不同集，不迁移
     * 电视剧正常切集（第01集 → 第02集）因集数号不同，不会命中。
     */
    private boolean isSameContentVariant(VodInfo.VodSeries a, VodInfo.VodSeries b) {
        if (a == null || b == null || TextUtils.isEmpty(a.name) || TextUtils.isEmpty(b.name)) {
            return false;
        }
        if (TextUtils.equals(a.name.trim(), b.name.trim())) {
            return false;
        }
        int aNum = extractEpisodeNumber(a.name);
        int bNum = extractEpisodeNumber(b.name);
        if (aNum >= 0 && bNum >= 0) {
            return aNum == bNum;
        }
        if (aNum < 0 && bNum < 0) {
            List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(vodInfo.playFlag);
            return list != null && list.size() <= 3;
        }
        return false;
    }

    /**
     * 同内容版本之间迁移播放时间。key 拼法必须与 PlayFragment 第 1988 行 progressKey 完全一致。
     * 默认幂等：新版本已有进度则不覆盖（与修改点⑩跨线路迁移规则一致）。
     */
    private void migrateSameContentPlaybackTime(VodInfo playingInfo, VodInfo.VodSeries oldSeries,
                                                String newFlag, int newIndex, VodInfo.VodSeries newSeries) {
        try {
            if (playingInfo == null || oldSeries == null || newSeries == null
                    || TextUtils.isEmpty(playingInfo.playFlag)) {
                return;
            }
            String oldSourceKey = TextUtils.isEmpty(playingInfo.sourceKey) ? sourceKey : playingInfo.sourceKey;
            String oldVodId = TextUtils.isEmpty(playingInfo.id) ? vodId : playingInfo.id;
            long t = PlayProgressManager.get(oldSourceKey, oldVodId, playingInfo.playFlag, playingInfo.playIndex, oldSeries.name);
            if (t > 0) {
                PlayProgressManager.save(sourceKey, vodId, newFlag, newIndex, newSeries.name, t);
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
    }
    
    private void captureDetailFallbackEpisode() {
        detailFallbackEpisode = null;
        detailFallbackEpisodeIndex = -1;
        detailFallbackAnchorEpisode = null;
        // ★ r152：每次切源开始都重新采集旧源列表；不能沿用上一轮的列表，
        //   否则本轮在「旧源名不在新列表」时会拿到陈旧的秩源，导致跨源定位串源。
        detailFallbackSourceNames = null;
        detailFallbackRestoreNoContentMatch = false;
        // 预览模式下实际播放对象是 previewVodInfo，详情页 vodInfo.playIndex 可能已过期
        VodInfo playing = showPreview && previewVodInfo != null ? previewVodInfo : vodInfo;
        if (playing == null || playing.seriesMap == null || TextUtils.isEmpty(playing.playFlag)) {
            return;
        }
        List<VodInfo.VodSeries> seriesList = playing.seriesMap.get(playing.playFlag);
        if (seriesList == null || seriesList.isEmpty()) {
            return;
        }
        detailFallbackEpisodeIndex = Math.max(0, Math.min(playing.playIndex, seriesList.size() - 1));
        detailFallbackEpisode = seriesList.get(detailFallbackEpisodeIndex);
        // ★ r166：记录切源前实际在播集名，作为本轮 上/下 分P守卫的不可变锚。
        detailFallbackAnchorEpisode = detailFallbackEpisode == null ? null : detailFallbackEpisode.name;
        // ★ 同时捕获旧源剧集名列表：切源流程加载新源详情后 vodInfo 会被替换，
        //   届时 getPlayingSeriesList() 返回的是新源列表，离线秩对齐必须用旧源口径。
        detailFallbackSourceNames = seriesNames(seriesList);
    }

    /**
     * ★ r167：从集名里识别「方向分P」标记。返回 0=无, 1=上, 2=中, 3=下, 4=前, 5=后。
     *
     * <p>只认明确写法，避免「上海/马上/集中」这类误判：括号式『（上）/（中）/（下）/（前）/（后）』，
     * 『上集/上篇/上部/上卷/上幕』等两字组合，以及紧跟在『期/集/话/赛/篇/部/卷/幕/版』或数字后面的
     * 上/中/下（如『…第02期一公挑战赛下』『20261022中』）。『前/后』仅在紧跟『期/集/话/赛』时认。</p>
     *
     * <p>预埋（语料实测几乎为 0 次的未来写法，用独立编码，仅在同写法内部互相比较）：
     * 罗马数字 Ⅰ~Ⅵ 编码 21~26；中文序号（一）~（五） 编码 31~35；Part数字 编码 41+。</p>
     */
    private static int episodePartMarker(String name) {
        if (TextUtils.isEmpty(name)) {
            return 0;
        }
        String s = name;
        if (s.contains("（上）") || s.contains("(上)") || s.contains("【上】")) return 1;
        if (s.contains("（中）") || s.contains("(中)") || s.contains("【中】")) return 2;
        if (s.contains("（下）") || s.contains("(下)") || s.contains("【下】")) return 3;
        if (s.contains("（前）") || s.contains("(前)") || s.contains("【前】")) return 4;
        if (s.contains("（后）") || s.contains("(后)") || s.contains("【后】")) return 5;
        if (s.contains("上集") || s.contains("上篇") || s.contains("上部") || s.contains("上卷") || s.contains("上幕")) return 1;
        if (s.contains("中集") || s.contains("中篇") || s.contains("中部") || s.contains("中卷") || s.contains("中幕")) return 2;
        if (s.contains("下集") || s.contains("下篇") || s.contains("下部") || s.contains("下卷") || s.contains("下幕")) return 3;
        if (s.contains("前篇") || s.contains("前部") || s.contains("前卷") || s.contains("前幕")) return 4;
        if (s.contains("后篇") || s.contains("后部") || s.contains("后卷") || s.contains("后幕")) return 5;
        int n = s.length();
        if (n >= 2) {
            char last = s.charAt(n - 1);
            char prev = s.charAt(n - 2);
            String ctx = "期集话赛篇部卷幕版";
            boolean prevOk = ctx.indexOf(prev) >= 0 || (prev >= '0' && prev <= '9');
            if (prevOk) {
                if (last == '上') return 1;
                if (last == '中') return 2;
                if (last == '下') return 3;
            }
            if ((last == '前' || last == '后') && "期集话赛".indexOf(prev) >= 0) {
                return last == '前' ? 4 : 5;
            }
        }
        // ★ r230：括号包住分P 的写法（如「20260320(第2期上)」）—— 上面只看原始串结尾字符
        //   （结尾是 ')'），认不出括号里的「上」→ 返回 0 → 与 expected=第2期上 判成
        //   partConflict 误拒（1411 日志 13:27:42 《魔力歌先生》：同集候选被拒、白跳到下一站）。
        //   这里把括号字符去掉后再做一次同样的尾部方向判定；不改上面任何已命中的形态。
        if (s.indexOf('(') >= 0 || s.indexOf(')') >= 0 || s.indexOf('（') >= 0 || s.indexOf('）') >= 0
                || s.indexOf('【') >= 0 || s.indexOf('】') >= 0 || s.indexOf('[') >= 0 || s.indexOf(']') >= 0) {
            String t = s.replace("(", "").replace(")", "")
                    .replace("（", "").replace("）", "")
                    .replace("【", "").replace("】", "")
                    .replace("[", "").replace("]", "").trim();
            int tn = t.length();
            if (tn >= 2) {
                char last = t.charAt(tn - 1);
                char prev = t.charAt(tn - 2);
                String ctx = "期集话赛篇部卷幕版";
                boolean prevOk = ctx.indexOf(prev) >= 0 || (prev >= '0' && prev <= '9');
                if (prevOk) {
                    if (last == '上') return 1;
                    if (last == '中') return 2;
                    if (last == '下') return 3;
                }
                if ((last == '前' || last == '后') && "期集话赛".indexOf(prev) >= 0) {
                    return last == '前' ? 4 : 5;
                }
            }
        }
        int roman = romanPartMarker(s);
        if (roman > 0) return roman;
        int cn = chinesePartMarker(s);
        if (cn > 0) return cn;
        int part = latinPartMarker(s);
        if (part > 0) return part;
        return 0;
    }

    /** 预埋：罗马数字分P Ⅰ~Ⅵ → 21~26（恰出现一个罗马数字才采纳）。 */
    private static int romanPartMarker(String s) {
        char[] romans = {'Ⅰ', 'Ⅱ', 'Ⅲ', 'Ⅳ', 'Ⅴ', 'Ⅵ'};
        int found = 0;
        int code = 0;
        for (int i = 0; i < romans.length; i++) {
            if (s.indexOf(romans[i]) >= 0) {
                found++;
                code = 20 + (i + 1);
            }
        }
        return found == 1 ? code : 0;
    }

    /** 预埋：中文序号（一）~（五） → 31~35。 */
    private static int chinesePartMarker(String s) {
        String[] forms = {"（一）", "（二）", "（三）", "（四）", "（五）",
                "(一)", "(二)", "(三)", "(四)", "(五)"};
        for (int i = 0; i < 5; i++) {
            if (s.contains(forms[i]) || s.contains(forms[i + 5])) {
                return 31 + i;
            }
        }
        return 0;
    }

    /** 预埋：Part / PART + 数字 → 41+n（无数字记 41）。 */
    private static int latinPartMarker(String s) {
        String lower = s.toLowerCase();
        int idx = lower.indexOf("part");
        if (idx < 0) {
            return 0;
        }
        int j = idx + 4;
        while (j < lower.length()) {
            char c = lower.charAt(j);
            if (c == ' ' || c == '.' || c == ':' || c == ' ') {
                j++;
            } else {
                break;
            }
        }
        int start = j;
        while (j < lower.length() && lower.charAt(j) >= '0' && lower.charAt(j) <= '9') {
            j++;
        }
        if (j > start) {
            int v = parseIntSafe(lower.substring(start, j));
            return v >= 0 ? 41 + v : 41;
        }
        return 41;
    }

    /** ★ r167：识别「二级序号」分P（同一期内的第02期 / -02）。无则返回 -1。 */
    private static int episodeSubPart(String name) {
        if (TextUtils.isEmpty(name)) {
            return -1;
        }
        String s = name;
        int n = s.length();
        // 形式一：8 位日期 + '-NN'（如 20261022-02）
        int i = s.lastIndexOf('-');
        if (i > 0 && i < n - 1) {
            String tail = s.substring(i + 1).trim();
            if (isDigitsRange(tail, 1, 2)) {
                int j = i - 1;
                int cnt = 0;
                while (j >= 0 && s.charAt(j) >= '0' && s.charAt(j) <= '9') {
                    cnt++;
                    j--;
                }
                if (cnt == 8) {
                    return parseIntSafe(tail);
                }
            }
        }
        // 形式二：第YYYYMMDD期 后紧跟 第NN期（双期号）
        int p1 = s.indexOf('第');
        while (p1 >= 0) {
            int q1 = s.indexOf('期', p1 + 1);
            if (q1 < 0) {
                break;
            }
            String num1 = s.substring(p1 + 1, q1).trim();
            if (isDigitsRange(num1, 8, 8)) {
                int p2 = s.indexOf('第', q1 + 1);
                if (p2 >= 0) {
                    int q2 = s.indexOf('期', p2 + 1);
                    if (q2 > p2) {
                        String num2 = s.substring(p2 + 1, q2).trim();
                        if (isDigitsRange(num2, 1, 2)) {
                            return parseIntSafe(num2);
                        }
                    }
                }
                return -1;
            }
            p1 = s.indexOf('第', p1 + 1);
        }
        return -1;
    }

    /** ★ r167：版本变体 0=正片, 1=沉浸版, 2=加更版, 3=抢鲜/抢先版, 4=加更N(加1/加2)。 */
    private static int episodeVariant(String name) {
        if (TextUtils.isEmpty(name)) {
            return 0;
        }
        String s = name;
        if (s.contains("沉浸")) return 1;
        if (s.contains("加更")) return 2;
        if (s.contains("抢鲜") || s.contains("抢先")) return 3;
        int n = s.length();
        for (int i = 0; i + 1 < n; i++) {
            if (s.charAt(i) == '加' && s.charAt(i + 1) >= '0' && s.charAt(i + 1) <= '9') {
                return 4;
            }
        }
        return 0;
    }

    private static boolean isDigitsRange(String s, int min, int max) {
        if (s == null) {
            return false;
        }
        int len = s.length();
        if (len < min || len > max) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * ★ r167：两个集名是否在「分P」上冲突——方向(上/中/下/前后)、二级序号(第02期/-02)、版本变体(沉浸/加更/抢鲜/加N)。
     *
     * <p>方向与版本：任一侧有标记且两侧不同即冲突（含单侧标记的严格拒绝，符合用户"严格拒绝"要求）。
     * 二级序号：仅当「两侧都带二级序号且不同」才冲突——因为不同源常把同一集写成
     * 「第02期」或省略为「下」，单侧比较会把正确的源误拒（1724 现场：锚=一公挑战赛（下），
     * 正确源=第20260822期第02期一公挑战赛下，二者仅差"第02期"前缀）。普通纯日期/纯期号名两侧全等，不冲突。</p>
     */
    private static boolean episodePartConflicts(String a, String b) {
        if (TextUtils.isEmpty(a) || TextUtils.isEmpty(b)) {
            return false;
        }
        int da = episodePartMarker(a);
        int db = episodePartMarker(b);
        if ((da != 0 || db != 0) && da != db) {
            return true;
        }
        int sa = episodeSubPart(a);
        int sb = episodeSubPart(b);
        if (sa >= 0 && sb >= 0 && sa != sb) {
            return true;
        }
        int va = episodeVariant(a);
        int vb = episodeVariant(b);
        if (va != vb) {
            return true;
        }
        return false;
    }

    /**
     * ★ r239：两侧是否因「同日分P标签」而等价（情况1）——单侧有上/下标记、另一侧无标记，
     * 或「上 + 无标记」组里的无标记那条对上旧源的「下」。
     *
     * <p>需要两侧各自的同日正片组才能判：新源列表取当前播放线路，
     * 旧源列表优先用切源前的快照 {@link #detailFallbackSourceNames}；拿不到快照时
     * 退回 {@link EpisodeNameMatcher#sameEpisodeByDayGroupOneSide}（只看已知一侧的条数）。</p>
     */
    private boolean sameDayGroupEquivalent(String a, String b) {
        if (TextUtils.isEmpty(a) || TextUtils.isEmpty(b)) {
            return false;
        }
        List<VodInfo.VodSeries> playing = getPlayingSeriesList();
        List<String> newNames = playing == null ? null : seriesNames(playing);
        List<String> oldNames = detailFallbackSourceNames;
        if (oldNames != null && !oldNames.isEmpty()) {
            return EpisodeNameMatcher.sameEpisodeByDayGroup(a, b, oldNames, newNames);
        }
        return EpisodeNameMatcher.sameEpisodeByDayGroupOneSide(a, b, newNames);
    }

    /**
     * 取"旧源"口径的剧集名列表，供离线秩对齐（{@link #findMatchingEpisodeIndex} 第2-c层）使用。
     *
     * <p>切源（detail fallback）流程里 vodInfo 已被替换成新源，此时用
     * {@link #captureDetailFallbackEpisode()} 捕获的旧源列表；非切源场景
     * （线路切换等）vodInfo 仍是旧源，直接用当前播放列表。</p>
     */
    private List<String> getRankSourceList(String currentName) {
        if (!TextUtils.isEmpty(currentName) && detailFallbackSourceNames != null
                && detailFallbackSourceNames.contains(currentName)) {
            return detailFallbackSourceNames;
        }
        return seriesNames(getPlayingSeriesList());
    }

    private void restoreDetailFallbackEpisode() {
        detailFallbackRestoreNoContentMatch = false;
        VodInfo.VodSeries fallback = detailFallbackEpisode;
        int fallbackIndex = detailFallbackEpisodeIndex;
        if (fallback == null && fallbackFromValid) {
            // 各切换入口都会留 live 快照；用它合成兜底集，保证任何入口都按内容重定位
            fallback = new VodInfo.VodSeries();
            fallback.name = fallbackFromName;
            fallback.url = fallbackFromUrl;
            fallbackIndex = fallbackFromIndex;
        }
        if (fallback == null || fallbackIndex < 0 || vodInfo == null || vodInfo.seriesMap == null) {
            return;
        }
        String preferredFlag = vodInfo.playFlag;
        List<VodInfo.VodSeries> preferredList = vodInfo.seriesMap.get(preferredFlag);
        int matchedIndex = findMatchingEpisodeIndex(fallback, preferredList);
        if (matchedIndex >= 0) {
            vodInfo.playIndex = matchedIndex;
            return;
        }
        if (vodInfo.seriesFlags != null) {
            for (VodInfo.VodSeriesFlag seriesFlag : vodInfo.seriesFlags) {
                if (seriesFlag == null || TextUtils.isEmpty(seriesFlag.name) || TextUtils.equals(preferredFlag, seriesFlag.name)) {
                    continue;
                }
                List<VodInfo.VodSeries> seriesList = vodInfo.seriesMap.get(seriesFlag.name);
                matchedIndex = findMatchingEpisodeIndex(fallback, seriesList);
                if (matchedIndex >= 0) {
                    vodInfo.playFlag = seriesFlag.name;
                    vodInfo.playIndex = matchedIndex;
                    return;
                }
            }
        }
        for (String flag : vodInfo.seriesMap.keySet()) {
            if (TextUtils.equals(preferredFlag, flag) || containsSeriesFlag(flag)) {
                continue;
            }
            List<VodInfo.VodSeries> seriesList = vodInfo.seriesMap.get(flag);
            matchedIndex = findMatchingEpisodeIndex(fallback, seriesList);
            if (matchedIndex >= 0) {
                vodInfo.playFlag = flag;
                vodInfo.playIndex = matchedIndex;
                return;
            }
        }
        if (preferredList != null && !preferredList.isEmpty()) {
            // ★ r149（D）：所有线路都没有内容级匹配时，不再按旧源下标兜底。
            //   旧实现 nearestEpisodeIndex 最后会退回 clamped(fallbackIndex)，跨源列表构成
            //   不同时这个源下标本身没有意义（实测 21:24 Clun：第20260820期上 被写成
            //   「第1期：初舞台（下）」）。现在 nearestEpisodeIndex 无锚即返 -1：保持 index 0，
            //   让紧随其后的 alignNoEpisode 按“没有这一集”拒绝该源，宁可不切也不猜。
            int nearest = nearestEpisodeIndex(fallback, fallbackIndex, preferredList);
            if (nearest >= 0) {
                vodInfo.playIndex = EpisodeNameMatcher.sanitizeMainFeatureFallback(
                        fallback == null ? null : fallback.name,
                        nearest,
                        seriesNames(preferredList));
            } else {
                vodInfo.playIndex = 0;
                detailFallbackRestoreNoContentMatch = true;
                LOG.sw("[FB] restoreNoContentMatch target=" + (fallback == null ? "" : fallback.name)
                        + " oldIndex=" + fallbackIndex + " list=" + preferredList.size()
                        + " => 不按原下标兜底");
            }
        }
    }

    private boolean containsSeriesFlag(String name) {
        if (vodInfo == null || vodInfo.seriesFlags == null) {
            return false;
        }
        for (VodInfo.VodSeriesFlag flag : vodInfo.seriesFlags) {
            if (flag != null && TextUtils.equals(flag.name, name)) {
                return true;
            }
        }
        return false;
    }

    private void onDetailFallbackSearchResult(AbsXml data) {
        if (data == null) {
            return;
        }
        // ===== 方案A：探路结果单独处理（与批次互不干扰）=====
        if (detailFallbackProbePending && !TextUtils.isEmpty(detailFallbackProbeToken)
                && detailFallbackProbeToken.equals(data.searchToken)) {
            handleDetailFallbackProbeResult(data);
            return;
        }
        // ★ v99-r58：守卫从「本轮切源状态」（active/collecting）换成「攒池任务状态」。
        //   旧守卫在切源成功后必然失效 —— active 被 reset 置 false、batchToken 被清空，
        //   于是批1 之后所有回包都被当成陌生请求丢掉（真机：101 源只 dispatch 一次，池子锁死 30）。
        if (!detailFallbackPoolFilling || !detailFallbackBatchToken.equals(data.searchToken)) {
            return;
        }
        // 方案E：每个源返回，记录命中/失败统计（耗时按该源自己的发出时刻算，
        // 滑动窗口下"批次开始时刻"已无意义）
        Long dispatchedAt = detailFallbackSourceStartMs.remove(data.sourceKey);
        long searchCostMs = dispatchedAt == null
                ? (detailFallbackBatchStartMs > 0 ? System.currentTimeMillis() - detailFallbackBatchStartMs : 0L)
                : System.currentTimeMillis() - dispatchedAt;
        // ★ v99-r58：<b>只有前台窗口内的回包才记账</b>。
        //   后台档是与播放并存的低优先级请求，它的耗时/成败混进 SourceQualityStore 会
        //   拉低那些「只是当时后台在跑」的站点分数，进而打乱
        //   sortDetailFallbackSourceOrderByQuality 的顺序 —— 这是合并两条腿时最容易漏的回归。
        if (!detailFallbackPoolFrontWindowClosed) {
            recordFallbackStat(data.sourceKey,
                    data.movie != null && data.movie.videoList != null && !data.movie.videoList.isEmpty(),
                    searchCostMs);
        }
        detailFallbackPendingSources.remove(data.sourceKey);
        boolean cachedAny = false;
        if (data.movie != null && data.movie.videoList != null) {
            for (Movie.Video video : data.movie.videoList) {
                if (video == null || TextUtils.isEmpty(video.id)
                        || !isSameFallbackTitle(detailFallbackAnchorTitle, video.name)) {
                    continue;
                }
                // 全网搜索的职责是「建立这一圈完整的缓存」，所以这里不再按「已用源」过滤，
                // 只要片名精确命中就全部纳入（含当前正在播放的源，使一圈能真正闭合）。
                cacheDetailFallbackCandidate(video);
                cachedAny = true;
                // r133：攒池回包若自带集列表，就地并入该剧日期表素材（同站只取第一份）；
                // r134：没带的排进补拉队列，等复用的详情通道取回集名。
                try {
                    if (!harvestCandidateSeries(video)) enqueuePrefetch(video);
                } catch (Throwable ignored) {
                }
            }
        }
        // ★ 提前消费：一旦本批结果里出现了可用候选，就安排一次「不再死等搜索收尾」的放片。
        // 见 DETAIL_FALLBACK_FIRST_CONSUME_DELAY_MS 的说明 —— 这是空白期的主因。
        // ★ v99-r58：只在<b>前台窗口内</b>安排 —— 后台档是纯攒池，没人在等画面，
        //   抢先放片只会把用户正在看的画面顶掉。
        if (cachedAny && detailFallbackSearchCollecting && detailFallbackSearching
                && !detailFallbackPoolFrontWindowClosed && !detailFallbackEarlyConsumeScheduled) {
            detailFallbackEarlyConsumeScheduled = true;
            llLayout.postDelayed(detailFallbackEarlyConsume, DETAIL_FALLBACK_FIRST_CONSUME_DELAY_MS);
        }
        // ★ v99-r58：只要攒池任务活着就继续补位，不再区分「是否还在本轮切源会话内」。
        if (detailFallbackSearching || detailFallbackPoolFilling) {
            scheduleDetailFallbackSearch();
        } else if (detailFallbackPendingSources.isEmpty()) {
            finishDetailFallbackSearchCollection();
        }
    }

    /**
     * 滑动窗口补发全网搜索。
     *
     * <p>原实现是"整批 20 个一起发，等这批全部回来或超时（3.5s）才发下一批"，
     * 批次要等<b>最慢</b>的那个源，快源白等（详见 {@link #DETAIL_FALLBACK_MAX_SEARCH}）。
     * 现在改为：在途数 &lt; 并发上限就立刻补发下一个源；一个源返回（成功/失败/超时）后
     * 由 {@link #onDetailFallbackSearchResult} / {@link #scheduleDetailFallbackSourceTimeout}
     * 再次调进来补位。</p>
     *
     * <p>收尾条件：<b>所有源都已发出</b>且<b>没有在途请求</b>。二者缺一不可，
     * 否则会把还没试的源跳过。</p>
     */
    private void scheduleDetailFallbackSearch() {
        // ★ v99-r58：守卫换成任务级标志。旧写法要求 active && searching，
        //   而这两个正是「一次切源轮次」的状态，切源一成功就为 false ⇒ 补位永久停摆。
        if (!detailFallbackPoolFilling) {
            return;
        }
        // ★ v99-r60：起播保护窗内不派发新搜索。
        //
        //   <p>v42 起 FastSearchActivity.startNextSearchBatch() 开头就查
        //   isStartupGuardActive() 并 return —— 起播前 5s（或首帧到达前）让路，
        //   免得搜索把起播挤到队尾。但 r57/r58 新加的攒池这条腿<b>从来没查过</b>：
        //   起播前那几秒搜索页在让路、我们的填充在全速派发，v42 的保护被绕过去了。</p>
        //
        //   <p>窗口结束时由 PlayFragment 的 onFirstFrame 回调补一次派发（见
        //   ensurePlayFragment），所以这里直接返回是安全的 —— 不会把任务挂住。</p>
        //
        //   <p>但 onFirstFrame 只在「首帧真的到达」时来；若首帧迟迟不来，
        //   保护窗也会在 {@code STARTUP_GUARD_MAX_MS}（5s）后自动过期。
        //   后台档没有切源轮次，8s / 120s 那两个定时器都太慢，所以这里额外挂一个
        //   300ms 的短重试（复用忙时补位的那套，自带「同时只挂一个」节流，
        //   且 run() 里会把标志复位 ⇒ 窗口没关就自动续挂，不会挂死）。</p>
        if (SearchSession.getShared().isStartupGuardActive()) {
            // ★ v99-r61：被挡下也要留痕（v42 起这条路径全程静默，r60-A 因此无法验证）。
            //   300ms 重查天然把频率压在 ~3 条/秒，不会刷屏。
            // ★ v99-r62：源已全部派完（next 已到 size、pending 还在飞）时，挡不挡毫无区别，
            //   这种打点纯噪音（真机 16 条里 7 条是 next=101/101）⇒ 只在确实还有源可派时才记。
            if (LOG.isDebugEnabled() && detailFallbackNextSourceIndex < detailFallbackSourceOrder.size()) {
                // ★ r218：起播保护窗内每 300ms 重查一次，原实现每次都打一条（10s 窗口 ≈ 30 条）。
                //   改为「最多 1 条/秒 + 附带被压掉的条数」，既保留可观测性又不再刷屏。
                detailFallbackGuardBlockedSkipped++;
                long nowGb = SystemClock.elapsedRealtime();
                if (nowGb - detailFallbackGuardBlockedLastMs >= 1000L) {
                    LOG.sw("[FB] guardBlocked task=t" + detailFallbackPoolTaskId
                            + " next=" + detailFallbackNextSourceIndex + "/" + detailFallbackSourceOrder.size()
                            + " cap=" + detailFallbackPoolConcurrency
                            + " suppressed=" + (detailFallbackGuardBlockedSkipped - 1));
                    detailFallbackGuardBlockedLastMs = nowGb;
                    detailFallbackGuardBlockedSkipped = 0;
                }
            }
            scheduleBusyRefill();
            return;
        }
        // ★ v99-r60（丙-单腿）：后台档下，若搜索页有一轮覆盖本部片的搜索正在跑 ⇒ 不派发，
        //   让搜索页当唯一填充腿。
        //
        //   <p><b>为什么只压后台档、不压切源轮次</b>：切源时用户在等，
        //   {@code DETAIL_FALLBACK_MAX_SEARCH}=20 的那一发 burst 就是切源 0.5~0.9s
        //   回来的原因（真机实测）；压掉它切源会变慢。而后台档本来就是 5 并发、
        //   比搜索页的 6 并发还低，压掉不掉速。</p>
        //
        //   <p><b>为什么必须把已搜源折进 askedKeys</b>：压制期间我们自己不发请求，
        //   askedKeys 就不会长。而 r59 的跨实例跳过判据正是 askedKeys 的覆盖度 ——
        //   不折的话重进同一部片会判定「没问过」而从头问 101 个，r59 白做。</p>
        // ★ v99-r61（丙-单腿，第二层）：切源轮次也压制，但带一道安全阀 ——
        //   只有「池子里已经有可用的候选」时才压。
        //
        //   <p><b>为什么不再区分切源档</b>：r60 真机显示切源档那一发 20 并发的 burst
        //   有 15/20 跟会话腿重复（asked=80 = 会话75 ∪ 我们20），而且<b>任何一次切源</b>
        //   都会触发它（切源轮次 searching=true 不压制）。幸福伽菜子那一发恰好没东西可派
        //   只是因为用户切得晚，属于侥幸、不是保证。</p>
        //
        //   <p><b>为什么必须留安全阀</b>：{@link #loadNextDetailFallbackSource} 在
        //   {@code searching=true} 且池空时，只会调一次 {@code scheduleDetailFallbackSearch()}
        //   然后 return —— 压制住它就<b>没有任何回调会再把它拉起来</b>（300ms 重查只调
        //   派发、不调取源），切源要干等 8s 前台窗口超时。池非空时取源能直接走 pick，
        //   不存在这个死等，所以那种情况下压掉是纯赚。</p>
        final boolean suppressible = sessionCoversThisTitle()
                && (!detailFallbackSearching || detailFallbackCacheEntryUsable());
        if (suppressible) {
            Set<String> sessionSearched =
                    SearchSession.getShared().searchedKeysFor(detailFallbackAnchorTitle);
            if (!sessionSearched.isEmpty()) {
                int before = detailFallbackPoolAskedKeys.size();
                detailFallbackPoolAskedKeys.addAll(sessionSearched);
                if (detailFallbackPoolAskedKeys.size() != before) {
                }
            }
            if (LOG.isDebugEnabled()) {
                LOG.sw("[FB] poolSuppress reason=liveSearch"
                        + " task=t" + detailFallbackPoolTaskId
                        + " asked=" + detailFallbackPoolAskedKeys.size()
                        + "/" + detailFallbackSourceOrder.size()
                        + " sessionSearched=" + sessionSearched.size()
                        + " poolSize=" + detailFallbackUsableCandidateCount());
            }
            // 轮次随时可能结束（全部搜完 / 用户离开搜索页），挂个短重查。
            // 不挂的话没人会再调进来，这条腿就永远不动了。
            scheduleBusyRefill();
            return;
        }
        // 并发 = 当前档位；加载详情期间再降到忙时档（8），保护详情页请求。
        int cap = detailFallbackPoolConcurrency;
        if (detailFallbackLoadingCandidate && cap > DETAIL_FALLBACK_MAX_SEARCH_BUSY) {
            cap = DETAIL_FALLBACK_MAX_SEARCH_BUSY;
        }
        // 全部源都已发出 + 无在途 → 攒池任务结束
        if (detailFallbackNextSourceIndex >= detailFallbackSourceOrder.size()
                && detailFallbackPendingSources.isEmpty()) {
            finishPoolFillingAllAsked();
            return;
        }
        ensureDetailFallbackSearchExecutor();

        // ★ v99-r60：搜索页已经搜过的源（快照，一次调用取一次）。
        //   切源轮次不压制整条腿，但不能再把搜索页搜过的源重发一遍。
        final Set<String> sessionSearched =
                SearchSession.getShared().searchedKeysFor(detailFallbackAnchorTitle);
        final boolean useSessionSkip = !sessionSearched.isEmpty();

        List<String> dispatched = new ArrayList<>();
        boolean skippedAny = false;
        boolean skippedSession = false;
        while (detailFallbackPendingSources.size() < cap
                && detailFallbackNextSourceIndex < detailFallbackSourceOrder.size()) {
            final String searchKey = detailFallbackSourceOrder.get(detailFallbackNextSourceIndex++);
            // ★ v99-r59：上次（或上一进程）已经问过的源直接跳过 —— 不发请求、不占并发名额。
            //   这正是「续跑」而不是「重跑」：上次问到 next=60 时退出，
            //   这次只发剩下的 41 个，前 60 个一个请求都不重发。
            if (detailFallbackPoolAskedKeys.contains(searchKey)) {
                skippedAny = true;
                continue;
            }
            // ★ v99-r60：搜索页已经搜完的这个源也跳过 —— 两条腿搜同一批源
            //   是本轮要消灭的东西（真机 210 次请求 vs 101 次就够）。
            //   只认「已跑完」不认「在途」：在途那几个源随时可能被搜索页丢弃
            //   （轮次取消 / Activity 销毁），我们自己问就不会漏。
            if (useSessionSkip && sessionSearched.contains(searchKey)) {
                skippedAny = true;
                skippedSession = true;
                continue;
            }
            detailFallbackPoolAskedKeys.add(searchKey);
            final String searchTitle = detailFallbackAnchorTitle;
            final String searchToken = detailFallbackBatchToken;
            detailFallbackPendingSources.add(searchKey);
            // 逐源记录发出时刻，统计耗时不再用"批次开始时刻"（滑动窗口下批次无意义）
            detailFallbackSourceStartMs.put(searchKey, System.currentTimeMillis());
            // 方案B：每个源各挂一个超时，卡死的站点不再拖累其它源
            scheduleDetailFallbackSourceTimeout(searchKey, searchToken);
            detailFallbackSearchExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    sourceViewModel.getDetailFallbackSearch(searchKey, searchTitle, searchToken);
                }
            });
            dispatched.add(searchKey);
        }
        // ★ v99-r61：切源档因会话跳过的键也要折进已问集合。
        //   压制分支本来就折，但派发循环这条路径以前不折 ⇒ 用户切源后立刻退出
        //   （来不及再触发一次压制）时，这批键不会落盘，下次进片又会重问一遍。
        //   必须折在 while <b>之后</b>：提前折会让 askedKeys 先命中、skipS 日志
        //   再也区分不出「因会话跳过」，两种跳过原因就混在一起了。
        if (skippedSession) {
            int before = detailFallbackPoolAskedKeys.size();
            detailFallbackPoolAskedKeys.addAll(sessionSearched);
            if (detailFallbackPoolAskedKeys.size() != before) {
                }
        }
        if (!dispatched.isEmpty()) {
            // ★ v99-r58：日志改走 LOG.sw（LOG.i 的 tag 会被真机 logcat 过滤掉），
            //   并把 r57 的 busy=0/1 换成更有信息量的 cap / front —— 合并成单队列后，
            //   「并发档位 + 是否在前台窗口」才是判断行为的关键。
            if (LOG.isDebugEnabled()) {
                LOG.sw("[FB] dispatch task=t" + detailFallbackPoolTaskId
                        + " n=" + dispatched.size()
                        + " inflight=" + detailFallbackPendingSources.size()
                        + " cap=" + cap
                        + " front=" + (detailFallbackPoolFrontWindowClosed ? 0 : 1)
                        + " next=" + detailFallbackNextSourceIndex + "/" + detailFallbackSourceOrder.size()
                        // ★ v99-r60：skip 保留 r59 的总口径（有没有跳过），另加 skipS
                        //   专指「因搜索页已搜过而跳过」—— 两种跳过原因必须能分开，
                        //   否则算不出丙到底省了多少请求。
                        + " skip=" + (skippedAny ? 1 : 0)
                        + " skipS=" + (skippedSession ? 1 : 0));
            }
        } else if (skippedAny) {
            // ★ v99-r59：剩下的源<b>全都问过了</b>，一个请求都没发就扫完了队列表。
            //   必须当场收尾：此时既没有在途请求、也没有结果回调会再调进来，
            //   任务会一直挂在 detailFallbackPoolFilling=true 上，下次进片还会走到这里。
            //   （不能改走 scheduleBusyRefill —— 那要多等 300ms，且同样没人触发它。）
            if (detailFallbackNextSourceIndex >= detailFallbackSourceOrder.size()
                    && detailFallbackPendingSources.isEmpty()) {
                finishPoolFillingAllAsked();
                // 任务已结束，直接返回：否则会继续走到下面的 8s 定时器补挂，
                // 留下一个只会空转的定时器（stopPoolFilling 已经摘过它了）。
                return;
            }
        } else if (detailFallbackLoadingCandidate) {
            // 名额被占满、一个都没发出 ⇒ 稍后重试补位，避免"这一轮就这么算了"
            scheduleBusyRefill();
        }
        if (!detailFallbackSearchTimeoutScheduled) {
            detailFallbackSearchTimeoutScheduled = true;
            llLayout.postDelayed(detailFallbackTimeout, DETAIL_FALLBACK_SEARCH_TIMEOUT_MS);
        }
    }

    /**
     * 全部源都已扫过且无在途 ⇒ 攒池任务收尾。
     *
     * <p>★ v99-r59 从 {@link #scheduleDetailFallbackSearch} 里抽出来，因为现在有<b>两个</b>入口：</p>
     * <ol>
     *   <li>方法顶部的常规收尾（有在途请求回来触发）；</li>
     *   <li>dispatch 循环「跳过已问源」后一次请求都没发就扫完了表 ——
     *       这种时候没有在途请求、也没有回调会再进来，只能当场收尾，
     *       否则任务永远挂在 {@code detailFallbackPoolFilling=true} 上。</li>
     * </ol>
     */
    private void finishPoolFillingAllAsked() {
        // stopPoolFilling 会把 searching 置 false，故先记下本轮是否需要驱动取源
        final boolean driveSwitch = detailFallbackSearching;
        stopPoolFilling("allAsked");
        if (driveSwitch) {
            loadNextDetailFallbackSource();
        }
    }

    /**
     * ★ v99-r60：搜索页是否有一轮覆盖<b>本部片</b>的搜索正在跑。
     *
     * <p>title 必须严格相等：注册表是跨轮次、跨影片累积的，若不比对片名，
     * 上一部片的存活标志会让这一部片的填充腿被白压一整轮。</p>
     */
    private boolean sessionCoversThisTitle() {
        if (TextUtils.isEmpty(detailFallbackAnchorTitle)) {
            return false;
        }
        return SearchSession.getShared().hasLiveSearch(detailFallbackAnchorTitle);
    }

    /**
     * 已问源集合是否已覆盖当前全部可搜源。
     *
     * <p>★ v99-r59：这是「跑完不重跑」的唯一判据。三个设计要点：</p>
     * <ul>
     *   <li><b>不需要额外的源集合指纹</b>：源扩容时新源的 key 不在集合里 ⇒ 覆盖度判假 ⇒
     *       允许重跑；源缩小时判真直接跳过也正确（没有新源可问）。</li>
     *   <li><b>不能用候选数代替</b>：池子小恰恰说明源站确实没资源，那种片每次都重跑
     *       101 个源是纯浪费；池子满 40 是上限截断、不等于问完了。</li>
     *   <li><b>集合在彻底复位（换片/退出）时清空</b>，所以不会串片。</li>
     * </ul>
     */
    private boolean isAllSearchableAsked() {
        if (detailFallbackPoolAskedKeys.isEmpty() || detailFallbackSourceOrder.isEmpty()) {
            return false;
        }
        for (String key : detailFallbackSourceOrder) {
            if (!detailFallbackPoolAskedKeys.contains(key)) {
                return false;
            }
        }
        return true;
    }

    /**
     * ★ v99-r57：忙时被挡下的补位，延迟 {@link #DETAIL_FALLBACK_BUSY_REFILL_DELAY_MS} 重试。
     *
     * <p>保证「没问过的源最终一定会被问到」，补位不再依赖"结果回调恰好落在空闲时刻"
     * 这种运气。一次进页只会挂一个重试（{@code detailFallbackBusyRefillScheduled} 节流）。</p>
     */
    private void scheduleBusyRefill() {
        if (detailFallbackBusyRefillScheduled || llLayout == null) {
            return;
        }
        if (detailFallbackNextSourceIndex >= detailFallbackSourceOrder.size()) {
            return;
        }
        detailFallbackBusyRefillScheduled = true;
        llLayout.postDelayed(detailFallbackBusyRefill, DETAIL_FALLBACK_BUSY_REFILL_DELAY_MS);
    }


    /**
     * 懒建搜索线程池：整轮搜索只建一次，滑动窗口全程复用。
     *
     * <p>原实现每批都 {@code shutdownNow()} 再新建，池子反复重建；现在只在需要时建一次。
     * 注意<b>不在这里轮转</b> {@link #detailFallbackBatchToken} —— 该池在
     * {@link #resetDetailFallbackKeepCache()} 之后会存活到下一轮切源，
     * 若令牌跟着池走就永远不更新，上一轮的迟到结果会被误认成本轮结果。
     * 令牌由 {@link #startDetailFallback()} 在派发前统一轮转。</p>
     */
    private void ensureDetailFallbackSearchExecutor() {
        if (detailFallbackSearchExecutor == null || detailFallbackSearchExecutor.isShutdown()) {
            detailFallbackSearchExecutor = Executors.newFixedThreadPool(DETAIL_FALLBACK_MAX_SEARCH);
        }
    }


    /**
     * 8s {@link #DETAIL_FALLBACK_SEARCH_TIMEOUT_MS} 到点：<b>只是前台窗口结束</b>。
     *
     * <p>★ v99-r58：这里<b>不再结束攒池</b>。历史的两种写法都有问题：</p>
     * <ol>
     *   <li>把游标推到底 → 等于宣布"剩下的源都问过了"，那几十个源再也不会被问；</li>
     *   <li>r57 移交给后台队列 → 已出发的在途请求会因 token 失效被丢掉，要重新问一遍。</li>
     * </ol>
     * 现在攒池本身就是跨轮常驻的一条队列：到点只解除与「本轮切源」的耦合，
     * 降为后台并发继续把剩下的源问完，直到 {@link #DETAIL_FALLBACK_POOL_FILL_TIMEOUT_MS}。</p>
     */
    private void finishDetailFallbackSearchOnTimeout() {
        if (!detailFallbackPoolFilling || !detailFallbackSearching) {
            return;
        }
        detailFallbackSearchTimeoutScheduled = false;
        detailFallbackSearchTimedOut = true;
        // 前台窗口关闭：不再驱动切源、不再记账、并发降为后台档。
        detailFallbackSearching = false;
        detailFallbackSearchCollecting = false;
        detailFallbackPoolFrontWindowClosed = true;
        detailFallbackPoolConcurrency = DETAIL_FALLBACK_POOL_CONC_BACKGROUND;
        LOG.sw("[FB] poolFrontWindowEnd task=t" + detailFallbackPoolTaskId
                + " conc=" + detailFallbackPoolConcurrency
                + " next=" + detailFallbackNextSourceIndex + "/" + detailFallbackSourceOrder.size()
                + " pending=" + detailFallbackPendingSources.size()
                + " poolSize=" + detailFallbackUsableCandidateCount());
        if (!detailFallbackLoadingCandidate) {
            loadNextDetailFallbackSource();
        }
        // 继续把剩下的源问完（cap 已降为后台档）
        scheduleDetailFallbackSearch();
    }

    /**
     * ★ v99-r58：攒池任务的<b>唯一收尾口</b>（全部问完 / 120s 硬闸 / 彻底复位）。
     *
     * <p>负责「停派发 + 掐在途 + 落盘 + 打点」，<b>不碰 UI</b> —— 是否要驱动取源由调用方
     * 按「是否还在本轮切源会话内」决定。</p>
     */
    private void stopPoolFilling(String reason) {
        if (!detailFallbackPoolFilling) {
            return;
        }
        detailFallbackPoolFilling = false;
        detailFallbackSearching = false;
        detailFallbackSearchCollecting = false;
        detailFallbackPoolFrontWindowClosed = true;
        if (llLayout != null) {
            llLayout.removeCallbacks(detailFallbackTimeout);
            llLayout.removeCallbacks(detailFallbackPoolFillTimeout);
            llLayout.removeCallbacks(detailFallbackBusyRefill);
        }
        detailFallbackBusyRefillScheduled = false;
        stopDetailFallbackSearchExecutor();
        try {
            OkGo.getInstance().cancelTag(DETAIL_FALLBACK_SEARCH_TAG);
        } catch (Throwable ignored) {
        }
        LOG.sw("[FB] poolFillStop reason=" + reason
                + " task=t" + detailFallbackPoolTaskId
                // ★ v99-r59：asked 报「已问源集合的大小」而不是游标下标。
                //   游标只数本实例扫过的位置，而集合是跨实例恢复 + 本实例累积的真实口径；
                //   续跑（上次问到 60 退出、这次只发剩下 41 个）时游标会是 101/101，
                //   但集合也是 101/101 —— 两者在「全部问完」时一致，在别处集合更有意义。
                + " asked=" + detailFallbackPoolAskedKeys.size()
                + "/" + detailFallbackSourceOrder.size()
                + " next=" + detailFallbackNextSourceIndex
                + "/" + detailFallbackSourceOrder.size()
                + " pending=" + detailFallbackPendingSources.size()
                + " poolSize=" + detailFallbackUsableCandidateCount());
        detailFallbackPendingSources.clear();
        detailFallbackSourceStartMs.clear();
        // ★ v99-r59：已问集合的账要落到它<b>自己那部片</b>的 key 上。
        //   不能用 detailFallbackAnchorTitle —— 换片时锚标题已经翻到新片了（见字段注释）。
        String askedTitle = TextUtils.isEmpty(detailFallbackAskedTitle)
                ? detailFallbackAnchorTitle : detailFallbackAskedTitle;
    }

    // ==================== ★ v99-r58：攒池引擎（单队列常驻） ====================

    /**
     * 攒池引擎的<b>唯一入口</b>：保证这条队列正以「至少 {@code concurrency} 档」在跑。
     *
     * <p><b>原来的两条腿去哪了</b>：原先「切源主搜索」和「静默预热」各跑一份全量
     * （100 / 101 个源，集合几乎完全重叠），既多发一倍请求，出问题也分不清是哪条腿。
     * 现在只有一份 {@code order / nextIndex / pending / token}，唯一变量是并发档位。</p>
     *
     * <p><b>已在跑时只调档、绝不重建队列</b>：重建会把在途请求变成"没身份证明的陌生人"
     * —— 它们回来时令牌已变，被 {@link #onDetailFallbackSearchResult} 的守卫丢弃，
     * 这正是 r57 真机「池子锁死 30」的直接成因。</p>
     *
     * @param concurrency 目标并发档（20 前台 / 8 忙时 / 5 后台）
     * @param reason      仅用于日志：preheat = 详情进页后台攒池；switch = 用户点切源提速
     */
    private void ensurePoolFilling(int concurrency, String reason) {
        if (llLayout == null) {
            return;
        }
        if (TextUtils.isEmpty(detailFallbackAnchorTitle)) {
            LOG.sw("[FB] poolFillSkip reason=" + reason + " emptyAnchor=1");
            return;
        }
        if (detailFallbackPoolFilling) {
            if (concurrency > detailFallbackPoolConcurrency) {
                LOG.sw("[FB] poolFillSpeed reason=" + reason
                        + " conc=" + detailFallbackPoolConcurrency + "->" + concurrency
                        + " task=t" + detailFallbackPoolTaskId
                        + " next=" + detailFallbackNextSourceIndex + "/" + detailFallbackSourceOrder.size());
                detailFallbackPoolConcurrency = concurrency;
            }
            llLayout.removeCallbacks(detailFallbackPoolFillTimeout);
            llLayout.postDelayed(detailFallbackPoolFillTimeout, DETAIL_FALLBACK_POOL_FILL_TIMEOUT_MS);
            scheduleDetailFallbackSearch();
            return;
        }
        if (detailFallbackSourceOrder.isEmpty()) {
            LOG.sw("[FB] poolFillSkip reason=" + reason + " emptyOrder=1");
            return;
        }
        // ★ v99-r59：判据从「实例标志 detailFallbackPoolCompleted」换成
        //   「持久化的已问源集合是否覆盖全部可搜源」。
        //   旧判据挂在实例字段上，而每次进详情页都是新的 Activity 实例
        //   （真机日志 4 部片 4 次 create/destroy）⇒ 该标志恒为 false ⇒
        //   「跑完不重跑」从上线起一次都没生效过（poolFillSkip reason=done 零次）。
        //   ★ 也不能用「候选数是否达到上限 40」代替：池子小恰恰说明源站确实没资源，
        //     那种片每次都重跑 101 个源是纯浪费；而池子满 40 是上限截断、不等于问完了。
        //   ★ 不需要额外的「源集合指纹」：源扩容时新源的 key 不在已问集合里，
        //     覆盖度自然判假允许重跑；源缩小时判真直接跳过也正确（没有新源可问）。
        if (isAllSearchableAsked()) {
            LOG.sw("[FB] poolFillSkip reason=" + reason
                    + " allAskedPersist=1"
                    + " asked=" + detailFallbackPoolAskedKeys.size()
                    + "/" + detailFallbackSourceOrder.size()
                    + " poolSize=" + detailFallbackUsableCandidateCount());
            return;
        }
        detailFallbackPoolFilling = true;
        detailFallbackPoolConcurrency = concurrency;
        detailFallbackPoolFrontWindowClosed = false;
        // ★ v99-r59：这本账从这一刻起归当前这部片（换片落盘时靠它找 key）
        detailFallbackAskedTitle = detailFallbackAnchorTitle == null
                ? "" : detailFallbackAnchorTitle.trim();
        detailFallbackPoolTaskId = ++detailFallbackRequestIndex;
        detailFallbackNextSourceIndex = 0;
        detailFallbackPendingSources.clear();
        detailFallbackSourceStartMs.clear();
        detailFallbackToken = "detail_fallback_" + detailFallbackPoolTaskId;
        detailFallbackBatchToken = detailFallbackToken + "_batch_1";
        detailFallbackBatchStartMs = System.currentTimeMillis();
        llLayout.removeCallbacks(detailFallbackPoolFillTimeout);
        llLayout.postDelayed(detailFallbackPoolFillTimeout, DETAIL_FALLBACK_POOL_FILL_TIMEOUT_MS);
        LOG.sw("[FB] poolFillStart reason=" + reason
                + " conc=" + concurrency
                + " task=t" + detailFallbackPoolTaskId
                + " order=" + detailFallbackSourceOrder.size()
                + " poolSize=" + detailFallbackUsableCandidateCount());
        scheduleDetailFallbackSearch();
    }

    /**
     * 详情加载成功后预约一次后台攒池（延迟 {@link #DETAIL_FALLBACK_PREHEAT_DELAY_MS}）。
     * 一次进页只约一次，由 {@link #detailFallbackPoolTried} 节流。
     */
    private void scheduleDetailFallbackPoolFill() {
        if (detailFallbackPoolTried || detailFallbackPoolFilling) {
            return;
        }
        if (TextUtils.isEmpty(detailFallbackAnchorTitle)) {
            LOG.sw("[FB] poolFillSkip reason=emptyAnchor");
            return;
        }
        detailFallbackPoolTried = true;
        if (llLayout != null) {
            llLayout.removeCallbacks(detailFallbackPoolStart);
            llLayout.postDelayed(detailFallbackPoolStart, DETAIL_FALLBACK_PREHEAT_DELAY_MS);
            LOG.sw("[FB] poolFillScheduled delay=" + DETAIL_FALLBACK_PREHEAT_DELAY_MS
                    + " title=" + detailFallbackAnchorTitle);
        }
    }

    /** 后台档启动：建队列 → 以 {@link #DETAIL_FALLBACK_POOL_CONC_BACKGROUND} 起跑。 */
    private void startPoolFillingBackground() {
        if (isFinishing() || isDestroyed()) {
            LOG.sw("[FB] poolFillSkip reason=activityGone");
            return;
        }
        if (detailFallbackPoolFilling) {
            LOG.sw("[FB] poolFillSkip reason=alreadyFilling");
            return;
        }
        // ★ v99-r59：后台攒池这条路径原先<b>不恢复 Hawk</b> —— 只有切源入口
        //   （startDetailFallback）会调 restoreDetailFallbackCache。结果是：
        //   用户进片后没切源、1.5s 后后台攒池直接起跑时，磁盘上的候选池和
        //   「已问源集合」都读不回来 ⇒ r59 的跳过判据失去依据，照样从头问 101 个源。
        //   放在 alreadyFilling 之后，避免与切源入口的恢复重复做一遍。
        if (prepareDetailFallbackSourceOrder() == null || detailFallbackSourceOrder.isEmpty()) {
            LOG.sw("[FB] poolFillSkip reason=noSearchableSource");
            return;
        }
        ensurePoolFilling(DETAIL_FALLBACK_POOL_CONC_BACKGROUND, "preheat");
    }

    /**
     * 构建攒池队列：取全部可搜源，按站点质量从高到低排序。
     *
     * <p><b>为什么要抽出来</b>：这段原先写在 {@link #startDetailFallback()} 里（只有切源才建队列），
     * 而 r57 的预热用的是 <b>ApiConfig 原序</b>。两条腿两套顺序 ⇒ 同一部片的站位不一致，
     * 且 {@code nextIndex} 无法跨路复用。合并后统一走<b>质量序</b>：先问好站，
     * 正是切源最需要的。</p>
     *
     * @return 本次排序用的快照（供探路复用，省 n 次重复读分）；源数不足 / 异常时为 {@code null}
     */
    private SourceQualityStore.Snapshot prepareDetailFallbackSourceOrder() {
        detailFallbackSourceOrder.clear();
        try {
            List<SourceBean> sourceBeanList = ApiConfig.get().getSourceBeanList();
            if (sourceBeanList != null) {
                for (SourceBean bean : sourceBeanList) {
                    // 与搜索页（FastSearchActivity/SearchActivity）保持一致的筛选条件：
                    // 只要求 isSearchable。此前多加了 isChangeable，导致「可搜但不可换」的源
                    // 被排除，切源池比搜索结果的源少。
                    // 一圈 = 包括当前源在内全部轮转：不排除当前源，也不按「已用」过滤。
                    if (bean != null && bean.isSearchable()) {
                        detailFallbackSourceOrder.add(bean.getKey());
                    }
                }
            }
        } catch (Throwable th) {
            LOG.e("[FB] buildPoolOrder fail: " + th);
        }
        if (detailFallbackSourceOrder.isEmpty()) {
            return null;
        }
        return sortDetailFallbackSourceOrderByQuality();
    }

    /**
     * 统一取源入口：无论从「首次全网搜索结束」还是「后续缓存轮转」进来，
     * 都只从 detailFallbackCache 里按圈取下一个候选，保证两条路径行为一致。
     */
    /**
     * 「失败续切」预算：候选不可用（详情为空 / 无剧集 / 超时）而继续跳下一个站之前调用。
     *
     * <p>不加限制时，网络差的场景下这三个条件会连续成立，一次手动切源就能连跳十几个站，
     * 页面不停变化又无法中断，用户只会认为应用失控。达到上限即收尾并保留当前画面。</p>
     *
     * @param reason 触发续切的原因，仅用于诊断日志
     * @return true 表示允许继续续切；false 表示已达上限、调用方应直接返回
     */
    private boolean consumeFailoverBudget(String reason) {
        if (!switchSession.canFailover(DETAIL_FALLBACK_MAX_FAILOVER)) {
            LOG.sw("[FB] failover LIMIT reached reason=" + reason
                    + " count=" + switchSession.failoverCount()
                    + " dead=" + detailFallbackDeadKeys.size()
                    + " soft=" + detailFallbackSoftTriedKeys.size());
            Toast.makeText(this,
                    detailFallbackHadEpisodePlaybackFail
                            ? "已找到含该集的源，但播放失败，请稍后重试"
                            : "多个片源暂时不可用，请稍后重试",
                    Toast.LENGTH_SHORT).show();
            finishDetailFallbackWithoutResult();
            return false;
        }
        switchSession.noteFailover();
        LOG.sw("[FB] failover #" + switchSession.failoverCount() + " reason=" + reason
                + " from=" + sourceKey
                + " dead=" + detailFallbackDeadKeys.size()
                + " soft=" + detailFallbackSoftTriedKeys.size());
        return true;
    }

    private void loadNextDetailFallbackSource() {
        // ★ r227：候选详情还在飞 → 什么都不做，等它的回调 / 单候选超时来推进。
        //   旧实现：攒池收尾 finishPoolFillingAllAsked() 先 stopPoolFilling() 把
        //   detailFallbackSearching 清成 false，再调本方法；此时 loadingCandidate=true
        //   跳过候选分支、searching 也是 false ⇒ 落到 finishDetailFallbackWithoutResult()
        //   把整轮会话复位；在飞回包 20ms 后到达又被 `rendered-not-fallback` 静默丢弃，
        //   表现是切源点了没反应 / 直接空态（1119 日志 11:19:38 阿甘正传切 Clun 在 175ms 被作废）。
        if (detailFallbackLoadingCandidate) {
            return;
        }
        if (!detailFallbackLoadingCandidate && detailFallbackCacheEntryUsable()) {
            String nextSource = pollNextCycledSource();
            if (!TextUtils.isEmpty(nextSource)) {
                String videoId = detailFallbackPickedVideoId;
                if (TextUtils.isEmpty(videoId)) {
                    finishDetailFallbackWithoutResult();
                    return;
                }
                Movie.Video video = detailFallbackCacheVideo(detailFallbackAnchorTitle, nextSource, videoId);
                detailFallbackLoadingCandidate = true;
                detailFallbackDetailTimedOut = false;
                // r209：active 的自愈统一放在 loadDetail(fallback=true) 入口（单一漏斗），此处不再重复。
                if (video != null) {
                    vod_name = video.name == null ? "" : video.name;
                    vod_picture = video.pic == null ? "" : video.pic;
                }
                // 同 loadNextDetailFallbackFromCache：站点信息已定，先行刷新页面
                showDetailFallbackIndicators(nextSource, video);
                markDetailFallbackInflight(nextSource, videoId);
                LOG.sw("[FB] loadDetail -> " + nextSource + " id=" + videoId
                        + " failover=" + switchSession.failoverCount());
                markSwitchFrom();
                loadDetail(videoId, nextSource, true);
                // r209：派发候选后即挂停摆看门狗——若详情既不回来也没有超时接管，12s 后自愈续切。
                armDetailFallbackStallWatchdog();
                return;
            }
        }
        if (detailFallbackSearching || detailFallbackSearchCollecting) {
            if (detailFallbackPendingSources.isEmpty()) {
                if (detailFallbackSearching) {
                    scheduleDetailFallbackSearch();
                } else {
                    finishDetailFallbackSearchCollection();
                }
            }
            return;
        }
        finishDetailFallbackWithoutResult();
    }

    private void finishDetailFallbackSearchCollection() {
        if (!detailFallbackSearchCollecting) {
            return;
        }
        detailFallbackSearchCollecting = false;
        stopDetailFallbackSearchExecutor();
        OkGo.getInstance().cancelTag(DETAIL_FALLBACK_SEARCH_TAG);
        LOG.i("[FB] searchCollectionDone poolSize=" + detailFallbackUsableCandidateCount() + " loading=" + detailFallbackLoadingCandidate);
        if (detailFallbackLoadingCandidate) {
            return;
        }
        // 收集阶段结束：SourceOrder 里可能还留着「缓存轮转」剩下的候选，
        // 先把它消费掉；确实一个都没有才收尾。
        loadNextDetailFallbackSource();
    }

    private void showDetailFallbackEmptyIfNeeded() {
        boolean keepCurrentDetail = detailFallbackKeepCurrentDetail;
        resetDetailFallback();
        if (!keepCurrentDetail) {
            // r208：「获取中…」必须有终态，不能停在切源占位文案上。
            setTvPlayUrl("暂无可用播放地址");
            showDetailEmpty();
        } else {
            // 保留当前详情：把播放地址还原成当前集的真实 URL（切源前被置成了「获取中…」）。
            String restoreUrl = "";
            try {
                if (vodInfo != null && vodInfo.seriesMap != null && vodInfo.playFlag != null) {
                    List<VodInfo.VodSeries> series = vodInfo.seriesMap.get(vodInfo.playFlag);
                    int idx = vodInfo.playIndex;
                    if (series != null && idx >= 0 && idx < series.size() && series.get(idx) != null) {
                        restoreUrl = series.get(idx).url;
                    }
                }
            } catch (Throwable th) {
                th.printStackTrace();
            }
            setTvPlayUrl(TextUtils.isEmpty(restoreUrl) ? "暂无可用播放地址" : restoreUrl);
            showSuccess();
        }
    }

    /**
     * 本轮转没有任何可切的源：保留当前详情页画面（而不是把页面清空），并复位状态。
     *
     * <p><b>r189（B2）</b>：若本轮是「候选都被同片身份守卫拒掉」（
     * {@code movieIdentityUnknownRejects >= 2}），说明不是网络问题而是<b>认不出来</b>——
     * 旧实现此时静默复位、连「站点切换至X」都弹过好几遍，用户只看到连闪却不播（黑球 11-08）。
     * 现在明确告知「无法自动确认是同一部影片，请手动选源」，并直接拉起快速搜索让用户挑。
     * 注意 {@link #showDetailFallbackEmptyIfNeeded()} 内部会 reset 掉计数，必须先读后调。</p>
     */
    private void finishDetailFallbackWithoutResult() {
        int rejects = movieIdentityUnknownRejects;
        boolean identityExhausted = !detailFallbackConfirmed && rejects >= 2 && !movieIdentityManualPicked;
        if (identityExhausted) {
            LOG.sw("[FB] identityExhausted rejects=" + rejects
                    + " poolSize=" + detailFallbackUsableCandidateCount()
                    + " expected=" + (mVideo == null ? "" : mVideo.name));
        }
        showDetailFallbackEmptyIfNeeded();
        if (identityExhausted) {
            Toast.makeText(DetailActivity.this,
                    "无法自动确认是同一部影片，请手动选源", Toast.LENGTH_LONG).show();
            openQuickSearchDialog();
        }
    }

    private void finishDetailFallbackDetailOnTimeout() {
        if (!detailFallbackActive || !detailFallbackLoadingCandidate) {
            return;
        }
        detailFallbackLoadingCandidate = false;
        detailFallbackDetailTimedOut = true;
        // 方案C：详情超时只是网络抖动，记为「软失败」——本圈跳过，下圈可重试，
        // 绝不写进 deadKeys 永久拉黑（这是「越切越少」的根因之一）。
        // ★ 记「源|影片id」精确键，与轮转裁剪后的粒度一致；
        // 记 sourceKey 会把整站连坐，害得同站其它正片再也轮不到。
        // ★ 软失败的读取侧按「站点 key」判断（见 scanOrderedSources），
        //   这里必须写同一个粒度。写「源|影片id」会让记录永远命中不了，
        //   超时站点在本圈仍可能被反复选中（表现为同一个站来回切）。
        String timedOutSource = detailFallbackTimedOutSource;
        if (TextUtils.isEmpty(timedOutSource)) {
            timedOutSource = sourceKey;
        }
        detailFallbackSoftTriedKeys.add(timedOutSource);
        detailFallbackTimedOutKey = null;
        detailFallbackTimedOutSource = null;
        OkGo.getInstance().cancelTag("detail");
        if (!consumeFailoverBudget("detailTimeout")) {
            return;
        }
        loadNextDetailFallbackSource();
    }

    /**
     * 发详情请求前记下本次候选键，供超时回调精确记软失败。
     *
     * @param inflightSourceKey 本次要请求的站点
     * @param videoId           本次要请求的具体候选 id（必须是选源时挑中的那一条，
     *                           不能在这里重新取「该站第一条」，否则与拉黑判断脱节）
     */
    private void markDetailFallbackInflight(String inflightSourceKey, String videoId) {
        if (TextUtils.isEmpty(inflightSourceKey)) {
            detailFallbackTimedOutKey = null;
            detailFallbackTimedOutSource = null;
            return;
        }
        detailFallbackTimedOutSource = inflightSourceKey;
        detailFallbackTimedOutKey = getDetailFallbackKey(inflightSourceKey, videoId);
    }

    private String getDetailFallbackKey(String key, String id) {
        return (key == null ? "" : key) + "|" + (id == null ? "" : id);
    }

    // ================= r209：切源相位停摆看门狗 =================
    /**
     * 每次派发候选时重置停摆计时。与单候选 6s 详情超时互补：
     * 单候选超时负责「正常慢」，停摆看门狗负责「状态被中途清掉、谁都没在等」。
     */
    private void armDetailFallbackStallWatchdog() {
        if (llLayout == null) {
            return;
        }
        llLayout.removeCallbacks(detailFallbackStallTimeout);
        llLayout.postDelayed(detailFallbackStallTimeout, DETAIL_FALLBACK_STALL_MS);
    }

    private void cancelDetailFallbackStallWatchdog() {
        if (llLayout != null) {
            llLayout.removeCallbacks(detailFallbackStallTimeout);
        }
    }

    /**
     * 停摆兜底：候选已置 in-flight，但既没有详情回调、也没有单候选超时接管。
     *
     * <p>先自愈（把被 {@code resetDetailFallback(true)} 清掉的 active 补回），
     * 再按「详情超时」处理——记软失败、占一次续切预算、换下一个候选；
     * 若当前并没有 in-flight 候选，则直接收尾，避免「获取中」无限悬挂。</p>
     */
    private void finishDetailFallbackOnStall() {
        if (!detailFallbackActive && !detailFallbackLoadingCandidate) {
            return;
        }
        LOG.sw("[FB] stall watchdog fire phase=" + switchSession.phase()
                + " phaseAge=" + switchSession.phaseAgeMs()
                + " active=" + detailFallbackActive
                + " candidate=" + detailFallbackLoadingCandidate
                + " src=" + sourceKey + " id=" + vodId
                + " soft=" + detailFallbackSoftTriedKeys.size());
        if (!detailFallbackActive) {
            detailFallbackActive = true;
        }
        if (!detailFallbackLoadingCandidate) {
            // 搜索/收集仍在跑：后面还会有新候选进来，重新计时，不提前收尾。
            if (detailFallbackSearching || detailFallbackSearchCollecting) {
                armDetailFallbackStallWatchdog();
                return;
            }
            // 没有在等的候选、也没有在跑的搜索：本轮确实推不动了，
            //   收尾成终态（不再无限「获取中」）。
            finishDetailFallbackWithoutResult();
            return;
        }
        detailFallbackLoadingCandidate = false;
        detailFallbackDetailTimedOut = true;
        String timedOutSource = detailFallbackTimedOutSource;
        if (TextUtils.isEmpty(timedOutSource)) {
            timedOutSource = sourceKey;
        }
        detailFallbackSoftTriedKeys.add(timedOutSource);
        detailFallbackTimedOutKey = null;
        detailFallbackTimedOutSource = null;
        OkGo.getInstance().cancelTag("detail");
        if (!consumeFailoverBudget("stall")) {
            return;
        }
        loadNextDetailFallbackSource();
    }

    /**
     * 归一化片名，用于判断「是否换了一部片子」。
     *
     * <p>各资源站返回的 {@code vod_name} 常有细微差异：多余空格、全角/半角、
     * 分隔符（{@code / · -}）、别名后缀等，而切源过程中 {@code vod_name} 会被
     * 替换成新源的写法。若直接比原始串，切一次源就会被误判为"换片"，
     * 进而清空轮转记录、重置回第一圈 —— 表现为「再点切源又切回同一个站点」。
     *
     * <p>做法：只保留汉字/字母/数字，统一转小写，抹平上述差异。
     *
     * @return 归一化结果；若全是符号/emoji 导致结果为空，退回原始 trim 串，
     *         避免所有此类片子都归一到 "" 而互相串味
     */
    private String normalizeFallbackTitle(String title) {
        // ★ v43：逻辑已提到公共工具 ShowTitleKey，供 SearchSession 候选池、
        //   EpisodeOnlineResolver 缓存、EpisodeDict 字典三处共用同一口径。
        //   本方法保留为薄转发，避免改动大量既有调用点。
        return ShowTitleKey.normalize(title);
    }

    /**
     * 判断某个搜索结果是不是「同一部片」（切源候选口径）。
     *
     * <p>先做严格相等，再退回归一化相等 —— 各资源站对同一部片的写法常有差异
     * （多余空格、全角/半角、{@code ·}/ {@code /} / {@code -} 等分隔符、
     * 以及 {@code 【} {@code 全集} 之类不影响判定的符号）。只认严格相等时，
     * 这些站明明搜到了也进不了候选池，结果就是「能切的站只剩两三个」。</p>
     *
     * <p><b>★ v65：口径从 {@code same} 升级为 {@code sameFamily}</b> ——
     * 在归一化相等之上，额外容忍「画质/状态/再制作版本」类命名变体
     * （HD/4K/完结/全集/重制版/修复版…），因此同一部片能切到更多站。
     * 但三条硬红线一个没放：<b>序号</b>（第一季≠第二季）、<b>语言</b>（国语版
     * 候选里不出现粤语版）、<b>数字</b>（神雕侠侣1995≠2005、庆余年≠庆余年2），
     * 详见 {@link ShowTitleKey#sameFamily} 的注释。</p>
     */
    private boolean isSameFallbackTitle(String title, String name) {
        return ShowTitleKey.sameFamily(title, name);
    }


    // ==================== 方案A：探路请求 ====================

    /**
     * 探路：朝「历史命中率最高」的站点单独打一枪搜索。
     * 与 20 个一组的批处理**并行**执行、互不干扰，谁先回来谁先切。
     * 命中 → 立刻抢跳（门槛 1）；未命中 → 什么都不做，交给批处理兜底。
     */
    private void startDetailFallbackProbe(String probeKey) {
        if (!detailFallbackActive) {
            return;
        }
        if (TextUtils.isEmpty(probeKey)) {
            return;
        }
        detailFallbackProbeSourceKey = probeKey;
        detailFallbackProbeToken = detailFallbackToken + "_probe_" + System.currentTimeMillis();
        detailFallbackProbeStartMs = System.currentTimeMillis();
        detailFallbackProbePending = true;
        LOG.sw("[FB] probeStart source=" + probeKey + " title=" + detailFallbackTitle + " token=" + detailFallbackProbeToken);
        llLayout.removeCallbacks(detailFallbackProbeTimeout);
        llLayout.postDelayed(detailFallbackProbeTimeout, DETAIL_FALLBACK_PROBE_TIMEOUT_MS);
        final String title = detailFallbackAnchorTitle;
        final String token = detailFallbackProbeToken;
        OkGo.getInstance().cancelTag(DETAIL_FALLBACK_PROBE_TAG);
        sourceViewModel.getDetailFallbackSearch(probeKey, title, token);
    }

    /** 探路结果：命中就抢跳，没命中就静默放弃（批处理会继续）。 */
    private void handleDetailFallbackProbeResult(AbsXml data) {
        detailFallbackProbePending = false;
        llLayout.removeCallbacks(detailFallbackProbeTimeout);
        boolean hit = false;
        if (data.movie != null && data.movie.videoList != null) {
            for (Movie.Video video : data.movie.videoList) {
                if (video == null || TextUtils.isEmpty(video.id)
                        || !isSameFallbackTitle(detailFallbackAnchorTitle, video.name)) {
                    continue;
                }
                cacheDetailFallbackCandidate(video);
                hit = true;
            }
        }
        recordFallbackStat(data.sourceKey, hit, System.currentTimeMillis() - detailFallbackProbeStartMs);
        LOG.sw("[FB] probeResult source=" + data.sourceKey + " hit=" + hit + " cost=" + (System.currentTimeMillis() - detailFallbackProbeStartMs) + "ms poolSize=" + detailFallbackUsableCandidateCount());
        if (!hit) {
            // 探路没命中：把被摘出的那个源补回队列，否则它这一轮就被整个漏掉了
            requeueProbeSource();
            return;
        }
        // 探路命中就抢跳——但有个前提：缓存里得有**至少 2 个**可用候选。
        // 否则池子里只有探路这一颗苗，切过去之后用户再点切源还是它（「一直切回同一站点」）。
        if (!detailFallbackLoadingCandidate && detailFallbackUsableCandidateCount() >= 2) {
            loadNextDetailFallbackSource();
        }
        // 池子还不够厚 → 不抢跳，安静地等批处理把候选补齐，由收集结束统一决定跳转。
    }

    /**
     * ★ v65：当前候选池是否「明显不完整」。
     *
     * <p>判据 = 可用候选站点数 &lt; 可搜源站点数的一半。可用数用
     * {@link #detailFallbackUsableCandidateCount()}（与轮转同一口径），
     * 可搜源数按 {@code isSearchable()} 统计（与切源全网搜索的派发范围一致）。</p>
     *
     * <p>两个保护：</p>
     * <ul>
     *   <li>可搜源 &lt; 4 时不触发 —— 单源/极小配置下「一半」没有意义，
     *       且这种配置下全网搜索也捞不到更多站；</li>
     *   <li>ApiConfig 异常时保守返回 false —— 补搜是优化，不能拖垮主流程。</li>
     * </ul>
     */
    private boolean detailFallbackPoolLooksThin() {
        if (TextUtils.isEmpty(detailFallbackAnchorTitle)) {
            return false;
        }
        int searchable = 0;
        try {
            List<SourceBean> sourceBeanList = ApiConfig.get().getSourceBeanList();
            if (sourceBeanList != null) {
                for (SourceBean bean : sourceBeanList) {
                    if (bean != null && bean.isSearchable()) {
                        searchable++;
                    }
                }
            }
        } catch (Throwable th) {
            return false;
        }
        if (searchable < 4) {
            return false;
        }
        return detailFallbackUsableCandidateCount() < searchable / 2;
    }

    /**
     * 缓存里当前可用的候选数（去掉不可换源、去重后的真实可选数量）。
     * 用于「抢跳门槛」判断：池子太薄时抢跳会导致原地打转。
     */
    private int detailFallbackUsableCandidateCount() {
        List<Movie.Video> cachedCandidates = poolOf(detailFallbackAnchorTitle);
        if (cachedCandidates == null || cachedCandidates.isEmpty()) {
            return 0;
        }
        // ★ 与 scanOrderedSources 保持同一口径：按「还有可用候选的站点」计数。
        // 两者必须一致，否则这里会算出比实际可轮转站点更多的数字，
        // 导致「本圈已转完」被误判为「还有候选」，反之亦然。
        Set<String> seen = new HashSet<>();
        for (Movie.Video video : cachedCandidates) {
            if (video == null || TextUtils.isEmpty(video.id) || TextUtils.isEmpty(video.sourceKey)) {
                continue;
            }
            SourceBean source = ApiConfig.get().getSource(video.sourceKey);
            if (source == null || !source.isSearchable()) {
                continue;
            }
            // ★ 与 scanOrderedSources 同口径：只看「还有未被拉黑候选」的站点。
            //   否则会把「所有候选都被拉黑」的站也算进可用数，抢跳门槛被虚高，
            //   结果是抢跳到一个切不过去的站。
            if (detailFallbackDeadKeys.contains(getDetailFallbackKey(video.sourceKey, video.id))) {
                continue;
            }
            seen.add(video.sourceKey);
        }
        return seen.size();
    }

    /** 探路超时：放弃探路，批处理继续走，不打扰用户。 */
    private void finishDetailFallbackProbeOnTimeout() {
        if (!detailFallbackProbePending) {
            return;
        }
        detailFallbackProbePending = false;
        recordFallbackStat(detailFallbackProbeSourceKey, false,
                System.currentTimeMillis() - detailFallbackProbeStartMs);
        // 超时 = 该站没搜到，把它补回队列交给批处理兜底
        requeueProbeSource();
    }

    /**
     * 探路未命中 / 超时后，把当初摘出去的那个源补回搜索队列尾部。
     *
     * <p>当初摘出它是为了「同一站点不搜两次」（见 startDetailFallback 的注释）。
     * 但探路失败时若不补回，就等于这一轮把最稳的站整个跳过了 —— 省一次重复请求
     * 反而变成漏一个源。补到队尾即可：批处理本来就是滑动窗口，队尾还有机会发出。</p>
     */
    private void requeueProbeSource() {
        final String key = detailFallbackProbeSourceKey;
        detailFallbackProbeSourceKey = "";
        if (TextUtils.isEmpty(key) || !detailFallbackActive) {
            return;
        }
        if (detailFallbackLoadingCandidate) {
            return;
        }
        // 搜索阶段已彻底收尾 → 不再为它单开一轮（候选池已经定下来了）
        if (!detailFallbackSearching && !detailFallbackSearchCollecting) {
            return;
        }
        detailFallbackSourceOrder.add(key);
        if (!detailFallbackSearching) {
            detailFallbackSearching = true;
        }
        ensureDetailFallbackSearchExecutor();
        scheduleDetailFallbackSearch();
    }

    // ==================== 方案B：按源超时 ====================

    /**
     * 给单个源挂超时。到点若还没回来，就把它从 pending 里摘掉；
     * 腾出的名额<b>立刻补发</b>下一个源（滑动窗口，不再等整批）。
     */
    private void scheduleDetailFallbackSourceTimeout(final String searchKey, final String searchToken) {
        llLayout.postDelayed(new Runnable() {
            @Override
            public void run() {
                // ★ v99-r58：守卫换成任务级标志 —— 切源轮次结束不再掐断慢源看护，
                //   否则慢源会永远占着 pending 名额（没有别的路径再把它摘掉）。
                if (!detailFallbackPoolFilling) {
                    return;
                }
                if (!searchToken.equals(detailFallbackBatchToken)) {
                    return;
                }
                // 该源仍未返回 → 认为是慢源，摘掉它
                if (detailFallbackPendingSources.remove(searchKey)) {
                    detailFallbackSourceStartMs.remove(searchKey);
                    recordFallbackStat(searchKey, false, DETAIL_FALLBACK_SOURCE_TIMEOUT_MS);
                    // 腾出名额 → 立刻补发下一个（若已无剩余源，则由本次调用收尾）
                    // ★ v99-r57：不再因 loadingCandidate 而跳过补位；scheduleDetailFallbackSearch
                    //   内部已按忙时上限降级，名额占满时会自己安排延迟重试。
                    scheduleDetailFallbackSearch();
                }
            }
        }, DETAIL_FALLBACK_SOURCE_TIMEOUT_MS);
    }

    // ==================== 方案D：缓存持久化 ====================

    /**
     * 当前可搜源的 key 集合；取不到（null / 空 / 抛异常）时返回 {@code null}，
     * 调用方必须按「不剪」处理 —— 见 {@link #pruneDeadAskedKeys}。
     */
    private Set<String> currentSearchableSourceKeys() {
        try {
            List<SourceBean> sourceBeanList = ApiConfig.get().getSourceBeanList();
            if (sourceBeanList == null || sourceBeanList.isEmpty()) {
                return null;
            }
            Set<String> keys = new HashSet<String>();
            for (SourceBean bean : sourceBeanList) {
                if (bean != null && bean.isSearchable() && bean.getKey() != null) {
                    keys.add(bean.getKey());
                }
            }
            return keys.isEmpty() ? null : keys;
        } catch (Throwable th) {
            return null;
        }
    }

    /** 把候选池落盘到 Hawk，供下次进同一部片直接复用。 */
    /** 候选 → 落盘三元组（slim）。 */
    private static String[] slimOf(Movie.Video v) {
        return new String[]{v.sourceKey, v.id, v.name == null ? "" : v.name};
    }

    /** ★ v99-r67：落盘时保留的基准演员表长度（够做交叉匹配，又不至于把 SP 撑大）。 */
    private static final int REF_ACTOR_DIGEST_MAX = 60;


    // ==================== 方案E：站点命中率统计 ====================
    //
    // ★ 已统一到 SourceQualityStore（与搜索页 FastSearchActivity/SearchActivity、
    //   播放页 PlayFragment 共用同一份数据，key 前缀都是 fb_stat_，6 字段格式）。
    //
    // 此前这里有一套自有的 recordFallbackStat/detailFallbackSourceScore，用**同一个
    // fb_stat_ 前缀**却只写 3 个字段（hitCnt,failCnt,totalMs），而 SourceQualityStore
    // 写 6 个字段（...,playOkCnt,playFailCnt,firstFrameMsSum）。两边互相覆盖：
    //   - 搜索页写 6 字段 → 切源只读前 3 个，歪打正着读到部分数据；
    //   - 切源写 3 字段 → 搜索页读后 3 个全为 0，播放质量历史被抹掉。
    // 结果就是「质量排序」形同虚设。现统一走 SourceQualityStore，一套读写、一处格式。

    /** 记录某站点的一次搜索命中/失败与耗时（写入 SourceQualityStore）。 */
    private void recordFallbackStat(String sourceKey, boolean hit, long elapsedMs) {
        if (TextUtils.isEmpty(sourceKey)) {
            return;
        }
        try {
            SourceQualityStore.recordSearch(sourceKey, hit, Math.max(0L, elapsedMs));
        } catch (Throwable th) {
            LOG.e("recordFallbackStat fail: " + th);
        }
    }

    /**
     * 站点质量分（切源选站用），委托给 {@link SourceQualityStore}。
     *
     * <p>与搜索页用的是同一套数据与同一套打分，保证「切源时优先挑的站点」
     * 就是「搜索结果里排在前面、且实测起播快的站点」。
     */
    private double detailFallbackSourceScore(String sourceKey) {
        try {
            return SourceQualityStore.score(sourceKey);
        } catch (Throwable th) {
            return 0.5;
        }
    }

    /**
     * 挑探路站点。
     *
     * 唯一硬性规则：**必须排除当前正在播放的源**。
     * 探路的目的是「找一个不一样的源」，打自己等于白费一次请求，
     * 而且命中后会把用户「切」回原来那个站。
     *
     * 其余情况按历史命中率取最优；全部无历史时自然落到列表里第一个非当前源
     * （不做人为轮换 —— 保持选择可预测，切源顺序才稳定）。
     *
     * @param snapshot {@link #sortDetailFallbackSourceOrderByQuality()} 返回的快照。
     *                 非 null 时直接复用（<b>0 次 Hawk 读</b>）；null（源数不足或
     *                 排序异常）时回退逐条 {@link #detailFallbackSourceScore}。
     *
     * <p><b>★ v63 P1</b>：排序后「最高分」就是 {@code detailFallbackSourceOrder}
     * 的第一个合格项，探路本不需要再算一遍分数。此前这里对每个源单独
     * {@code score()}，与建快照的那 n 次读取完全重复（实测 100 源多读 100 次）。</p>
     */
    private String pickBestProbeSource(SourceQualityStore.Snapshot snapshot) {
        String best = "";
        double bestScore = -1;
        for (String key : detailFallbackSourceOrder) {
            if (isCurrentPlayingSource(key)) {
                continue;                       // 硬性规则：排除当前源
            }
            SourceBean bean = ApiConfig.get().getSource(key);
            if (bean == null || !bean.isSearchable()) {
                continue;
            }
            double score = snapshot != null ? snapshot.get(key) : detailFallbackSourceScore(key);
            if (score > bestScore) {
                bestScore = score;
                best = key;
            }
        }
        return TextUtils.isEmpty(best) ? "" : best;
    }

    /**
     * 把 {@link #detailFallbackSourceOrder} 按站点质量分从高到低重排。
     *
     * <p><b>为什么需要</b>：这个列表决定了「一圈」的轮转顺序，也就是用户按切源时
     * 依次试到哪些站。原先是 ApiConfig 的配置顺序，与站点实际快慢完全无关；
     * 排在后面的好站点要等前面一堆慢站超时才会被轮到。
     *
     * <p><b>与搜索的一致性</b>：分数取自 {@link SourceQualityStore#snapshot}，
     * 与搜索页（FastActivity/SearchActivity）和播放页（PlayFragment 的起播打点）
     * 用的是同一份数据、同一套权重，因此「切源优先试的站」就是「搜索排前面的站」。
     *
     * <p><b>★ P1-2 修正说明</b>：上面这句此前是<b>不成立</b>的 —— 搜索页走
     * {@code snapshotForSearch}（命中 0.35 / 速度 0.45 / 播放 0.20），
     * 本页走 {@code snapshot}（播放 0.30 / 速度 0.55 / 命中 0.15），
     * 两套权重口径不同，导致「搜索第 1 名」进详情页可能排到第 5。
     * 现已统一为<b>播放优先</b>单一口径（见 {@code SourceQualityStore} 类注释），
     * 本段描述从「声称」变为「事实」。
     *
     * <p><b>稳定性</b>：用 {@code List.sort}（TimSort，稳定排序）。所有站点在
     * 冷启动时都是中性分 0.5，此时排序结果 == 原始顺序，不会打乱既有行为。
     *
     * <p><b>性能</b>：一次性批量取分（{@code snapshot}），比较器内不再逐次读 Hawk。
     * 源数量在百级，排序开销可忽略。
     *
     * <p><b>★ v63 P1：返回本次快照</b>，供 {@link #pickBestProbeSource} 复用。
     * 此前探路要再对每个源调一次 {@code score()}，与这里完全重复的 n 次读取
     * （实测 100 源：切源一次共 200 次读，其中 100 次是白读的）。
     *
     * @return 本次排序用的快照；源数不足 / 异常时为 {@code null}（调用方回退原逻辑）
     */
    private SourceQualityStore.Snapshot sortDetailFallbackSourceOrderByQuality() {
        if (detailFallbackSourceOrder.size() <= 1) {
            return null;
        }
        try {
            final SourceQualityStore.Snapshot snapshot =
                    SourceQualityStore.snapshot(detailFallbackSourceOrder);
            if (!snapshot.hasAnyHistory()) {
                // 冷启动：全是中性分，排序结果 == 原顺序，直接省掉这一轮。
                // ★ v63：仍然返回快照 —— 分数虽全为中性，但探路复用它即可零读取完成。
                return snapshot;
            }
            java.util.Collections.sort(detailFallbackSourceOrder,
                    new Comparator<String>() {
                        @Override
                        public int compare(String a, String b) {
                            // 降序：分数高的排前面。
                            // 用 Double.compare 保证同分返回 0 → TimSort 保持原相对顺序。
                            return Double.compare(snapshot.get(b), snapshot.get(a));
                        }
                    });
            LOG.i("[FB] sourceOrder sorted by quality, n=" + detailFallbackSourceOrder.size()
                    + " head=" + detailFallbackSourceOrder.subList(0, Math.min(3, detailFallbackSourceOrder.size())));
            return snapshot;
        } catch (Throwable th) {
            // 排序失败不影响主流程：保持原序（等价于「无质量数据」的冷启动行为）
            LOG.e("sortDetailFallbackSourceOrderByQuality fail: " + th);
            return null;
        }
    }

    /**
     * 判定某个源是不是「当前正在播放的源」。
     * sourceKey 是当前详情源；播放记录里的源也一并比对（从搜索页进入时两者可能不同步）。
     */
    private boolean isCurrentPlayingSource(String key) {
        if (TextUtils.isEmpty(key)) {
            return false;
        }
        if (TextUtils.equals(key, sourceKey)) {
            return true;
        }
        // 兜底：与「实际在播」的对象比对。预览模式下真正在播的是 previewVodInfo，
        // 而 sourceKey / vodInfo 可能已经指向别的源（从搜索页进入时尤其明显）。
        if (previewVodInfo != null && !TextUtils.isEmpty(previewVodInfo.sourceKey)
                && TextUtils.equals(key, previewVodInfo.sourceKey)) {
            return true;
        }
        if (vodInfo != null && !TextUtils.isEmpty(vodInfo.sourceKey)
                && TextUtils.equals(key, vodInfo.sourceKey)) {
            return true;
        }
        return false;
    }

    /**
     * ★ v70：当前正在播放的源 key，与 {@link #isCurrentPlayingSource} 完全同一口径
     * （sourceKey → previewVodInfo → vodInfo 依次兜底）。
     * 供开新圈时把入口源计入「本圈已轮过」，防止第二跳切回入口源。
     */
    private String currentPlayingSourceKey() {
        if (!TextUtils.isEmpty(sourceKey)) {
            return sourceKey;
        }
        if (previewVodInfo != null && !TextUtils.isEmpty(previewVodInfo.sourceKey)) {
            return previewVodInfo.sourceKey;
        }
        if (vodInfo != null && !TextUtils.isEmpty(vodInfo.sourceKey)) {
            return vodInfo.sourceKey;
        }
        return "";
    }

    // 原 sortSourcesByHitRate(List<String>) 已删除：
    // 它的作用只是"把当前这批 20 个按键分降序重排"，而整张列表在搜索开始时
    // 已经由 sortDetailFallbackSourceOrderByQuality() 用同一份分数
    // （SourceQualityStore）全量降序排过，逐批再排一次是冗余的。
    // 改为滑动窗口后"批"的概念消失，这个方法的语义也就不存在了。

    /**
     * 把搜索会话候选池的「当前最新」集合并入本地缓存。
     *
     * <p><b>为什么每次切源都要调</b>：聚合搜索是边跑边补的，
     * 单一真相源在 {@code SearchSession}（进程级单例，与搜索页共享）。
     * 而本地 {@code detailFallbackCache} 只是进页面那一刻的副本。
     * 若只在 {@code initData()} 读一次，切源就只能在「进页面时已搜到的那些站」
     * 之间轮转 —— 后台后续搜到的源永远进不来，表现为
     * 「切源数量不随时间增加」。</p>
     *
     * <p>{@code cacheDetailFallbackCandidates} 内部按 sourceKey+id 去重，
     * 重复调用只做增量合并，安全。</p>
     */
    private void refreshFallbackCandidatesFromSession() {
        if (TextUtils.isEmpty(detailFallbackAnchorTitle) || sourceViewModel == null) {
            return;
        }
        try {
            List<Movie.Video> latest =
                    SearchSession.getShared().getCandidates(detailFallbackAnchorTitle);
            if (latest != null && !latest.isEmpty()) {
                cacheDetailFallbackCandidates(detailFallbackAnchorTitle, latest);
            }
        } catch (Throwable th) {
            // 会话不可用时不影响切源主流程
            th.printStackTrace();
        }
    }

    /**
     * 把一批候选并入本地缓存（按 sourceKey+id 增量去重）。
     *
     * <p><b>★ v43：新增 {@code markDirty} 参数</b>。此前本方法总是把
     * {@code detailFallbackCacheDirty} 置真，导致<b>从 Hawk 恢复缓存时也会置脏</b>
     * —— 恢复→置脏→下次 {@code persistDetailFallbackCache} 回写并刷新时间戳，
     * 于是 TTL 被无限续期，早已下架该片的站点候选被长期保留，
     * 切源时反复切到「详情能出但列表为空」的站。</p>
     *
     * <p>现在「恢复到内存」（{@code markDirty=false}）与「搜索新命中」
     * （{@code markDirty=true}）语义分开。</p>
     *
     * <p><b>★ v43：去重改为 Set 索引</b>。原实现对每条候选线性扫描已缓存列表，
     * 是 O(n²)；候选池可达「40 部片 × 每片数十条」，且跑在主线程。改为维护
     * {@code Set<sourceKey|id>} 后降到 O(n)。</p>
     */
    private void cacheDetailFallbackCandidates(String title, List<Movie.Video> candidates) {
        cacheDetailFallbackCandidates(title, candidates, true);
    }

    private void cacheDetailFallbackCandidates(String title, List<Movie.Video> candidates, boolean markDirty) {
        title = title == null ? "" : title.trim();
        if (TextUtils.isEmpty(title) || candidates == null || candidates.isEmpty()) {
            return;
        }
        List<Movie.Video> cachedCandidates = poolOf(title);
        if (cachedCandidates == null) {
            cachedCandidates = new ArrayList<>();
            poolPut(title, cachedCandidates);
        }
        // 一次性建立已有候选的 key 索引，避免逐条线性扫描（O(n²) → O(n)）。
        Set<String> existingKeys = new HashSet<>(Math.max(16, cachedCandidates.size() * 2));
        for (Movie.Video cachedVideo : cachedCandidates) {
            existingKeys.add(getDetailFallbackKey(cachedVideo.sourceKey, cachedVideo.id));
        }
        for (Movie.Video video : candidates) {
            if (video == null
                    || TextUtils.isEmpty(video.id) || !isSameFallbackTitle(title, video.name)) {
                continue;
            }
            // ★ r113：复数入口同样为同名片候选收割锚点（无 urlBean 时空转）。
            harvestAnchorsFromCandidate(video);
            String candidateKey = getDetailFallbackKey(video.sourceKey, video.id);
            if (existingKeys.add(candidateKey)) {
                cachedCandidates.add(video);
                if (markDirty) {
                            }
            }
        }
        // ★ v99-r62：<b>这个复数入口也必须裁</b>。
        //   r58~r61 只在单数入口 {@link #cacheDetailFallbackCandidate} 里调 trim，
        //   而「会话候选合并」（refreshFallbackCandidatesFromSession）与「进页恢复候选」
        //   走的都是这个复数入口 ⇒ 上限形同虚设，真机实测池子顶到 41（>40）。
        //   上限只挂在部分写入口上，它就只是「大多数时候成立」，不是上限。
        trimDetailFallbackPool(title);
    }

    /**
     * ★ r113「锚点加强」：把候选视频自带的剧集列表也喂给跨域锚表。
     *
     * <p><b>为什么</b>：r112 只在详情真正加载进页面（{@code 1219} 块）时建锚，而预热/攒池
     * 链路（{@code scheduleDetailFallbackPoolFill → onDetailFallbackSearchResult}）不经过那里，
     * 于是「池里有、但从没被切到过」的源贡献不了锚点；若坏切源前落地过的源里恰无真混合名
     * （{@code 20260410(第5期上)} 这类），锚表为空 → L0 不介入 → 旧错切复现。
     * 此处在候选入池路径顺手收割，让整个预热池贡献「播出日期↔真期号」锚点。</p>
     *
     * <p>只做精确收割（逻辑全在 {@link EpisodeNameMatcher#harvestDateOrdinalAnchors}），
     * 无 urlBean 的搜索结果卡自然空转；异常绝不影响主流程。</p>
     */
    private void harvestAnchorsFromCandidate(Movie.Video video) {
        if (video == null || video.urlBean == null || video.urlBean.infoList == null) {
            return;
        }
        try {
            java.util.List<java.util.List<String>> anchorLists = new java.util.ArrayList<>();
            for (Movie.Video.UrlBean.UrlInfo urlInfo : video.urlBean.infoList) {
                if (urlInfo == null || urlInfo.beanList == null || urlInfo.beanList.isEmpty()) {
                    continue;
                }
                java.util.List<String> names = new java.util.ArrayList<>(urlInfo.beanList.size());
                for (Movie.Video.UrlBean.UrlInfo.InfoBean bean : urlInfo.beanList) {
                    if (bean != null && !TextUtils.isEmpty(bean.name)) {
                        names.add(bean.name);
                    }
                }
                if (!names.isEmpty()) {
                    anchorLists.add(names);
                }
            }
            if (anchorLists.isEmpty()) {
                return;
            }
            String anchorShow = TextUtils.isEmpty(detailFallbackAnchorTitle) ? vod_name : detailFallbackAnchorTitle;
            if (TextUtils.isEmpty(anchorShow)) {
                return;
            }
            EpisodeNameMatcher.harvestDateOrdinalAnchors(anchorShow, anchorLists);
        } catch (Throwable ignored) {
        }
    }

    private void cacheDetailFallbackCandidate(Movie.Video video) {
        if (video == null) {
            return;
        }
        // ★ r113：候选入池即收割锚点；即使它已在池中，后到的「详情版」可能才带 urlBean，
        //   所以收割放在去重返回之前，保证带剧集列表的版本一定被喂进锚表。
        harvestAnchorsFromCandidate(video);
        List<Movie.Video> cachedCandidates = poolOf(detailFallbackAnchorTitle);
        if (cachedCandidates == null) {
            cachedCandidates = new ArrayList<>();
            poolPut(detailFallbackAnchorTitle, cachedCandidates);
        }
        String candidateKey = getDetailFallbackKey(video.sourceKey, video.id);
        for (Movie.Video cachedVideo : cachedCandidates) {
            if (candidateKey.equals(getDetailFallbackKey(cachedVideo.sourceKey, cachedVideo.id))) {
                return;
            }
        }
        cachedCandidates.add(video);
        trimDetailFallbackPool(detailFallbackAnchorTitle);
    }

    /**
     * ★ v99-r58：候选池条数软上限（{@link #DETAIL_FALLBACK_POOL_MAX_CANDIDATES}）。
     *
     * <p><b>为什么必须有</b>：r58 会把池子问满，热门片可能攒到五六十条。
     * 落盘侧已经是精简三元组尚可接受，但内存里存的是完整 {@code Movie.Video}，
     * 而 {@link #FALLBACK_CACHE_MAX_ENTRIES} 管的是<b>部数</b> ——
     * 真实占用 = 部数 × 每部条数，必须两个维度都设闸。</p>
     *
     * <p>按 {@link #detailFallbackSourceScore} 降序保留：被挤掉的一定是历史表现最差的站点，
     * 而一圈切源根本轮不到第 40 个之后。</p>
     */
    private void trimDetailFallbackPool(String title) {
        List<Movie.Video> candidates = poolOf(title);
        if (candidates == null || candidates.size() <= DETAIL_FALLBACK_POOL_MAX_CANDIDATES) {
            return;
        }
        try {
            java.util.Collections.sort(candidates, new Comparator<Movie.Video>() {
                @Override
                public int compare(Movie.Video a, Movie.Video b) {
                    // 降序：质量高的排前面（保留段在头部）
                    return Double.compare(detailFallbackSourceScore(b.sourceKey), detailFallbackSourceScore(a.sourceKey));
                }
            });
            int overflow = candidates.size() - DETAIL_FALLBACK_POOL_MAX_CANDIDATES;
            for (int i = 0; i < overflow; i++) {
                candidates.remove(candidates.size() - 1);
            }
            } catch (Throwable th) {
            LOG.e("[FB] trimPool fail: " + th);
        }
    }

    private void showDetailEmpty() {
        showEmpty();
        llPlayerFragmentContainer.setVisibility(View.GONE);
        llPlayerFragmentContainerBlock.setVisibility(View.GONE);
    }

    private void resetDetailFallback() {
        setSwitchPhase(SwitchSession.Phase.IDLE);
        resetDetailFallback(false);
    }

    /**
     * 切源成功后的收尾：保留 detailFallbackCache 与仍在跑的批处理，
     * 只把「当前这一轮」的状态机复位。下次点切源可直接续用候选池。
     * 用 resetDetailFallback() 会 cancelTag 掐死批处理，导致候选池永远补不满。
     */
    private void resetDetailFallbackKeepCache() {
        resetDetailFallback(true);
    }

    /**
     * @param keepCache true = 保留缓存与批处理（切源成功路径）
     *                  false = 彻底复位（退出页面 / 换片 / 出错）
     */
    private void resetDetailFallback(boolean keepCache) {
        // ★ r146(P2)：两类续切预算与轮次起点统一由 SwitchSession 收尾。
        switchSession.endRound();
        // ★ r103：只有「换片/全新一轮」的彻底复位才清「有集但播放失败」标记；
        //   keepCache=true 是同一轮内的成功重新定位，标记要保留到本轮真正收尾，
        //   否则会漏掉此前「有集却超时」的事实（详见字段注释）。
        if (!keepCache) {
            detailFallbackHadEpisodePlaybackFail = false;
            // r189（B1）：彻底复位（换片/退出）⇒ 身份自举的种子、基准、拒统计一并归零。
            resetMovieIdentityBootstrap();
        }
        detailFallbackActive = false;
        // r210：会话结束点必须可观测。排查「获取中…」停摆时，这一行是判定「谁把 active 清掉」的唯一依据：
        //   keepCache=true 只应出现在守卫通过之后；若日志里它在 MATCHING/候选在飞时出现，就是复位点又提前了。
        LOG.i("[FB] resetSession keepCache=" + keepCache + " candidate=" + detailFallbackLoadingCandidate
                + " searching=" + detailFallbackSearching + " collecting=" + detailFallbackSearchCollecting
                + " confirmed=" + detailFallbackConfirmed);
        // 切源这一轮结束（成功 / 放弃 / 出错），提示弹窗必须同步收起
        dismissSwitchingSourceToast();
        // 本轮切源结束：不再由本轮驱动取源。
        detailFallbackSearching = false;
        detailFallbackSearchCollecting = false;
        // ★ v99-r58：攒池是<b>跨轮任务</b>。旧实现无条件清 batchToken / sourceOrder /
        //   pendingSources / nextIndex 并摘定时器 —— 注释写着"保留仍在跑的批处理"，
        //   实际全清。后果：首批之后结果回调被令牌守卫拦、单源超时被 !searching 拦、
        //   8s 定时器被摘 ⇒ 补位永久停摆（真机：101 源只 dispatch 一次，池子锁死 30）。
        //   现在切源收尾只把攒池降回后台档，队列本身毫发无损。
        // ★ v99-r59（P3）：彻底复位时<b>先把攒池收尾、再清游标</b>。
        //   旧顺序是「先 nextIndex=0 / sourceOrder.clear() / pendingSources.clear()，
        //   再 stopPoolFilling("reset")」，于是 poolFillStop 打出来的 asked / pending
        //   全是清零之后的假值 —— 真机日志里连续三条 asked=0/0 pending=0，
        //   而那一刻实际是 next=60/101 pending=5。「退出时攒到哪了」彻底不可观测，
        //   而这正是判断「已问集合要不要持久化」的唯一依据。
        //   stopPoolFilling 自身不依赖这些待清字段（它只读 anchorTitle 和已问集合），
        //   提前调用是安全的；它内部的落盘也会在下面这次 persist 之前先把数据写下去。
        if (!keepCache) {
            stopPoolFilling("reset");
        }
        final boolean keepFilling = keepCache && detailFallbackPoolFilling;
        if (keepFilling) {
            detailFallbackPoolFrontWindowClosed = true;
            detailFallbackPoolConcurrency = DETAIL_FALLBACK_POOL_CONC_BACKGROUND;
            LOG.sw("[FB] resetKeepCache task=t" + detailFallbackPoolTaskId
                    + " conc=" + detailFallbackPoolConcurrency
                    + " next=" + detailFallbackNextSourceIndex + "/" + detailFallbackSourceOrder.size()
                    + " pending=" + detailFallbackPendingSources.size()
                    + " poolSize=" + detailFallbackUsableCandidateCount());
        } else {
            detailFallbackBatchIndex = 0;
            detailFallbackNextSourceIndex = 0;
            detailFallbackToken = "";
            detailFallbackBatchToken = "";
            detailFallbackSourceOrder.clear();
            detailFallbackPendingSources.clear();
            detailFallbackSourceStartMs.clear();
        }
        detailFallbackSearchTimedOut = false;
        detailFallbackDetailTimedOut = false;
        detailFallbackSearchTimeoutScheduled = false;
        detailFallbackKeepCurrentDetail = false;
        detailFallbackLoadingCandidate = false;
        detailFallbackConfirmed = false;
        // 方案D：复位前把候选池落盘，供下次进同一部片直接复用
        // 方案A：清理探路状态
        detailFallbackProbePending = false;
        detailFallbackProbeSourceKey = "";
        detailFallbackProbeToken = "";
        llLayout.removeCallbacks(detailFallbackProbeTimeout);
        // 注意：这里不清 detailFallbackCycleKeys / detailFallbackSoftTriedKeys / detailFallbackTitle，
        // 因为「一圈」跨越多轮点击；清掉会让候选池每轮重置回起点，导致只有两三个源来回循环。
        // 新圈由 pollNextCycledSource() 在本圈转尽时统一开启（它会自己清这两个集合）。
        detailFallbackEpisode = null;
        detailFallbackEpisodeIndex = -1;
        // ★ r152：只有彻底复位（换片/退出页面）才清「本次 restore 无内容匹配」标记。
        //   keepCache=true 是同一轮切源成功收尾，紧随其后的迁移守卫（expectedName）
        //   还要靠这个标记拦住落到 0 号位的错源，清掉会让 r152 的守卫失效。
        if (!keepCache) {
            detailFallbackRestoreNoContentMatch = false;
            // ★ r166：彻底复位才清「上/下 分P锚」；keepCache（同轮续切）要保留到本轮结束。
            detailFallbackAnchorEpisode = null;
        }
        // ★ r152：keepCache=true 表示同一轮切源还在继续（候选源失败后换下一个），
        //   旧源列表是下一次 restoreDetailFallbackEpisode 的唯一秩源，必须保留到本轮结束；
        //   否则第二次候选的 findMatchingEpisodeIndex 会把「新源」当成源列表（srcHas=false），
        //   再把无内容匹配的第 0 条当成落点。只有彻底复位/下次切源重新 capture 时才清。
        if (!keepCache) {
            detailFallbackSourceNames = null;
        }
        if (llLayout != null) {
            llLayout.removeCallbacks(detailFallbackTimeout);
            llLayout.removeCallbacks(detailFallbackDetailTimeout);
            // r209：停摆看门狗也属于「本轮」的定时器，随轮次收尾一并摘掉。
            llLayout.removeCallbacks(detailFallbackStallTimeout);
            llLayout.removeCallbacks(detailFallbackEarlyConsume);
            llLayout.removeCallbacks(detailFallbackBusyRefill);
            // 后台攒池的启动定时器<b>只在「彻底复位」时摘</b>（防退出页面后还在起跑 / 落盘）。
            // 切源收尾走的是 keepCache=true，攒池必须让它继续。
            if (!keepCache) {
                llLayout.removeCallbacks(detailFallbackPoolStart);
            }
        }
        detailFallbackEarlyConsumeScheduled = false;
        detailFallbackBusyRefillScheduled = false;
        if (!keepCache) {
            detailFallbackPoolTried = false;
            // ★ v99-r59（P3）：stopPoolFilling("reset") 已提前到清游标之前调用（见上），
            //   这里不再重复 —— 重复调用会因为 detailFallbackPoolFilling 已被置 false 而空转。
            // ★ 已问集合必须跟着换片一起清：它是「本部片」的账。不清的话下一部片
            //   restore 回来时会叠在旧片的已问集合上，isAllSearchableAsked() 直接判真，
            //   新片的攒池会被整个跳过 —— 一部片都搜不到。
            detailFallbackPoolAskedKeys.clear();
            detailFallbackAskedTitle = "";
                cancelDetailFallbackProbe();
        }
    }

    /** 取消探路请求（tag 与批处理不同，需单独取消）。 */
    private void cancelDetailFallbackProbe() {
        detailFallbackProbePending = false;
        llLayout.removeCallbacks(detailFallbackProbeTimeout);
        OkGo.getInstance().cancelTag(DETAIL_FALLBACK_PROBE_TAG);
    }

    private void stopDetailFallbackSearchExecutor() {
        if (detailFallbackSearchExecutor != null) {
            detailFallbackSearchExecutor.shutdownNow();
            detailFallbackSearchExecutor = null;
        }
    }

    private boolean isFirstLoad = true;
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void refresh(RefreshEvent event) {
        if (event.type == RefreshEvent.TYPE_REFRESH) {
            if (event.obj != null) {
                if (event.obj instanceof VodInfo) {
                    syncPlayingVodInfo((VodInfo) event.obj);
                } else if (event.obj instanceof Integer) {
                    int index = (int) event.obj;
                    List<VodInfo.VodSeries> eventList = getPlayingSeriesList();
                    for (int j = 0; j < eventList.size(); j++) {
                        seriesAdapter.getData().get(j).selected = false;
                        seriesAdapter.notifyItemChanged(j);
                    }
                    seriesAdapter.getData().get(index).selected = true;
                    seriesAdapter.notifyItemChanged(index);
                    if(!isFirstLoad)mGridView.setSelection(index);
                    vodInfo.playIndex = index;
                    routeSwitchSeries = seriesAdapter.getData().get(index);
                    //保存历史 —— ★ v4.2.8：选集事件同样要等首帧，否则首次进入详情页自动选中第一集时
                    //   就在起播前写了历史（用户实测 2026-11-07 01:58 日志：19:45:18.948 histWrite
                    //   Clun/157559 → 19:45:19.290 [vod] start → 19:45:19.383 onPause，全程无 [PQ] ok，
                    //   却仍写出并上传了一条历史）。
                    deferInsertVod(firstsourceKey, vodInfo);
                    isFirstLoad = false;
                } else if (event.obj instanceof JSONObject) {
                    vodInfo.playerCfg = event.obj.toString();
                    //保存历史 —— ★ v4.2.8：同上，等首帧再落库
                    deferInsertVod(firstsourceKey, vodInfo);
                } else if (event.obj instanceof String) {
                    String url = event.obj.toString();
                    //设置更新播放地址
                    setTvPlayUrl(url);
                }

            }
        } else if (event.type == RefreshEvent.TYPE_PLAY_QUALITY) {
            updateQualityOptions(event.obj instanceof JSONObject ? (JSONObject) event.obj : null);
        } else if (event.type == RefreshEvent.TYPE_QUICK_SEARCH_SELECT) {
            if (event.obj != null) {
                Movie.Video video = (Movie.Video) event.obj;
                // 与手动切源一致：先落盘实时进度、同步实际播放位置、留快照
                if (playFragment != null) playFragment.saveCurrentProgressNow();
                syncActualPlayingIntoVodInfo();
                captureLivePlaybackSnapshot();
                vod_name = video.name;
                vod_picture = video.pic;
                loadDetail(video.id, video.sourceKey);
            }
        } else if (event.type == RefreshEvent.TYPE_QUICK_SEARCH_WORD_CHANGE) {
            if (event.obj != null) {
                String word = (String) event.obj;
                switchSearchWord(word);
            }
        } else if (event.type == RefreshEvent.TYPE_QUICK_SEARCH_RESULT) {
            try {
                searchData(event.obj == null ? null : (AbsXml) event.obj);
            } catch (Exception e) {
                searchData(null);
            }
        }
    }

    private String searchTitle = "";
    private boolean hadQuickStart = false;
    private final List<Movie.Video> quickSearchData = new ArrayList<>();
    private final List<String> quickSearchWord = new ArrayList<>();
    private ExecutorService searchExecutorService = null;
    private ExecutorService detailFallbackSearchExecutor;
    /**
     * r133：攒池阶段「顺带拉详情」的去重标记 —— key = 剧名 + '|' + 站点组。
     * 同一站点组（如 1-非凡 / 2-非凡 / 3-非凡）只取第一份集列表，避免同一份列表被反复并入日期表。
     */
    private final Set<String> detailTableStationSeen = new HashSet<>();
    /** r133：已经扫过候选池的片名（每个片名只扫一次）。 */
    private final Set<String> prefetchSweptShows = new HashSet<>();

    /** r134：urlBean 里没有集列表、等补拉详情的候选（单飞队列，key = sourceKey|id）。 */
    private final java.util.ArrayDeque<Movie.Video> prefetchQueue = new java.util.ArrayDeque<>();
    private final Set<String> prefetchQueuedKeys = new HashSet<>();
    private boolean prefetchBusy = false;
    private String prefetchInFlightKey = null;
    private String prefetchInFlightShow = null;
    /**
     * r189：补拉请求的独立 OkGo tag。
     *
     * <p>必须与「详情」tag 分开：详情 tag 是当前播放源的命脉（超时/换源时会
     * {@code cancelTag("detail")}），补拉只是建表素材，掐它绝不能连带当前源。</p>
     */
    private static final String PREFETCH_TAG = "prefetch_detail";

    /**
     * r189：补拉看门狗超时（9000 → 6000）。
     *
     * <p>依据 11-08 日志：健康源 200–800ms 就回包（prefetchEmpty），6s 足够；
     * 而挂站每个都占满 9s 且串行，8 个就是 63s 空转。降到 6s 并真正取消请求后，
     * 坏网下最多 3×6s≈18s 就熔断。</p>
     */
    private static final long PREFETCH_TIMEOUT_MS = 6000L;

    /** r189：连续多少次补拉超时即熔断本轮补拉（一次成功即清零）。 */
    private static final int PREFETCH_CIRCUIT_THRESHOLD = 3;

    /** r189：补拉是否已被硬停（页面销毁 / 熔断）。置真后队列不再推进。 */
    private boolean prefetchStopped = false;

    /** r189：本轮连续超时计数（成功一次清零），用于会话内熔断。 */
    private int prefetchConsecutiveTimeouts = 0;

    /**
     * r189：本轮「降权」的站点组（stationGroupOf）。
     *
     * <p>只影响补拉取集名的取舍，<b>绝不</b>影响该站点作为可播放候选参与切源；
     * 且只活在本 Activity 生命周期内 —— 不落盘、不跨会话，避免误杀
     * 「这次连接抖动、稍后还能用」的站点（用户 m00207 的质疑）。</p>
     */
    private final Set<String> prefetchDemotedStations = new HashSet<>();

    /** r189：在飞补拉所属站点组（超时时据此降权；换片/转投时置空）。 */
    private String prefetchInFlightStation = null;

    private final android.os.Handler prefetchWatchdog = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable prefetchWatchdogTask = new Runnable() {
        @Override
        public void run() {
            if (!prefetchBusy) return;
            LOG.sw("[FB] prefetchTimeout key=" + prefetchInFlightKey
                    + " station=" + prefetchInFlightStation);
            // r189（A1）：看门狗到点必须真的掐掉在飞请求 —— 旧实现只 finishPrefetch() 放弃等待，
            //   请求还在后台跑，回调回来仍会占单飞位，队列于是持续空转。
            try {
                OkGo.getInstance().cancelTag(PREFETCH_TAG);
            } catch (Throwable ignored) {
            }
            // r189（A3）：只在本会话内降权该站点组（不拉黑、不落盘）。
            if (!TextUtils.isEmpty(prefetchInFlightStation)) {
                prefetchDemotedStations.add(prefetchInFlightStation);
            }
            prefetchConsecutiveTimeouts++;
            if (prefetchConsecutiveTimeouts >= PREFETCH_CIRCUIT_THRESHOLD) {
                LOG.sw("[FB] prefetchCircuitOpen consecutive=" + prefetchConsecutiveTimeouts
                        + " demoted=" + prefetchDemotedStations.size());
                stopPrefetch();
                return;
            }
            finishPrefetch();
        }
    };

    /**
     * r189（B1）：电影单片「身份基准自举」的种子候选 —— 首轮详情失败导致
     * {@code detailFallbackRefVideo == null} 时，先记下第一个候选的年/导演，
     * 等第二个候选与之互为佐证（同年份/同导演）才建立基准。
     */
    private String movieIdentitySeedKey = "";
    private int movieIdentitySeedYear = 0;
    private String movieIdentitySeedDirector = "";
    /** 自举出的基准（仅在 {@code detailFallbackRefVideo} 仍为空时兜底使用）。 */
    private boolean movieIdentityBootstrapSet = false;
    private int movieIdentityBootstrapYear = 0;
    private String movieIdentityBootstrapDirector = "";
    /** 本轮「身份未知」被拒次数 —— 用于 B2：全轮都被身份判据拒掉时提示手动选源。 */
    private int movieIdentityUnknownRejects = 0;
    /** 本轮是否发生过「用户手动选源」（手动选源时身份判据按用户意图放行）。 */
    private boolean movieIdentityManualPicked = false;
    /** r189（B2）：等候选通过同片/同集确认后再弹的切站提示名。 */
    private String pendingSwitchSourceName = null;

    private final List<String> detailFallbackSourceOrder = new ArrayList<>();
    /**
     * 候选池（内存层），按归一化片名索引。
     *
     * <p><b>★ 本轮补上内存层 LRU</b>：此前这里是普通 {@code HashMap}，只增不删，
     * 全靠 {@code onDestroy()} 整体清空兜底。搜索执行体解耦后，
     * 「Activity 销毁 = 清空」这道闸门对长会话不再可靠 —— 连续浏览多部片会让
     * 内存里堆积成百上千条完整 {@code Movie.Video}（含简介全文），
     * 对 2GB 设备是不必要的风险。</p>
     *
     * <p><b>★ v43：accessOrder 改为 true</b>。此前第三个参数误写 {@code false}
     * （插入序 = FIFO），与本注释声称的 LRU 语义相反 —— 连续浏览超过 40 部片后，
     * 被淘汰的是「最早插入的」而不是「最久未用的」，用户最近常看的片反而先被清掉，
     * 表现为「之前切过源的片，过一会儿回来切源池又变空」。
     * 改为 {@code true} 后 {@code get} 会触发访问序重排。</p>
     *
     * <p><b>访问线程</b>：本结构目前<b>仅被主线程访问</b>（切源状态机跑在主线程，
     * 详见 {@code detailFallbackSearchResult.observe(this, ...)} 的主线程投递保证）。
     * 若将来把持久化 I/O 移出主线程（见 P2-3），<b>必须同时</b>做不可变快照或加锁，
     * 否则会出现 {@code ConcurrentModificationException}。</p>
     */
    private final LinkedHashMap<String, List<Movie.Video>> detailFallbackCache =
            new LinkedHashMap<String, List<Movie.Video>>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, List<Movie.Video>> eldest) {
                    return size() > FALLBACK_CACHE_MAX_ENTRIES;
                }
            };

    /**
     * ★ v99-r56：候选池的「读键」——一律走 {@link ShowTitleKey#familyKey}，不用片名原文。
     *
     * <p><b>为什么要换键</b>（真机实例，2026-10-25）：同一部片《药屋少女的呢喃第三季》
     * 在历史里有两条写法（无空格 / 有空格）。切源时 {@code vod_name} 会被新站的写法覆盖，
     * 于是第二次点进去时锚变成了另一种写法 ⇒ 缓存与磁盘各是一个桶，实测
     * <b>第一次池子 5 个站、第二次 13 个站，交集只有 2 个</b>。用户看到的就是
     * 「同一部片，两次进来能切的站点完全不一样」。</p>
     *
     * <p>{@code familyKey} 把「语言 / 序号 / 主干」三段分别编码，空格与中文数字差异
     * 都被吃掉 ⇒ 两种写法落到同一个键，候选池合并。</p>
     *
     * <p><b>搜索词不受影响</b>：{@link #detailFallbackAnchorTitle} 仍是片名原文
     * （要发给站点搜索，不能带 {@code |季4} 这类结构），只有「存取池子」用本键。</p>
     */
    private List<Movie.Video> poolOf(String title) {
        String key = ShowTitleKey.familyKey(title);
        if (TextUtils.isEmpty(key)) {
            return null;
        }
        return detailFallbackCache.get(key);
    }

    /** {@link #poolOf} 的写入侧，键口径必须一致（详见方法注释）。 */
    private void poolPut(String title, List<Movie.Video> candidates) {
        String key = ShowTitleKey.familyKey(title);
        if (TextUtils.isEmpty(key)) {
            return;
        }
        detailFallbackCache.put(key, candidates);
    }

    private final Set<String> detailFallbackPendingSources = new HashSet<>();
    /**
     * 滑动窗口下每个在途源的发出时刻（key = sourceKey）。
     *
     * <p>原来记录耗实用的是"批次发出时刻"，但滑动窗口里批次边界已不存在：
     * 一个源可能是第 1 批发的，3s 后才收到结果，而批次时刻是它刚发出时的时刻。
     * 逐源记录才能得到真实的单源响应耗时，喂给 SourceQualityStore 的分数才准。</p>
     */
    private final HashMap<String, Long> detailFallbackSourceStartMs = new HashMap<>();
    /**
     * 是否已经为「提前消费」排过一次延时放片（一轮只排一次）。
     * @see #DETAIL_FALLBACK_FIRST_CONSUME_DELAY_MS
     */
    private boolean detailFallbackEarlyConsumeScheduled;

    /**
     * 提前消费：候选池里已经有可用候选时，不再等搜索阶段收尾就直接放起来。
     *
     * <p>只做一次判断，真正的选源/加载交给 {@link #loadNextDetailFallbackSource()}，
     * 与「搜索结束」「详情超时」两条既有路径共用同一段逻辑，避免多出一条选源分支。</p>
     */
    private final Runnable detailFallbackEarlyConsume = new Runnable() {
        @Override
        public void run() {
            detailFallbackEarlyConsumeScheduled = false;
            // 已复位 / 已在放另一个候选 → 什么都不做
            if (!detailFallbackActive || detailFallbackLoadingCandidate) {
                return;
            }
            if (!detailFallbackCacheEntryUsable()) {
                return;
            }
            loadNextDetailFallbackSource();
        }
    };
    /**
     * 本「一圈」内已经轮转到过的**站点 key**。
     *
     * <p>一圈的定义：把缓存里的站点全部轮转一遍后重新开始。
     * 跨圈会清空，所以下一圈可以重新轮到同一个站点（允许全站循环，但不允许同圈重复）。
     *
     * <p>注意粒度是 **sourceKey**，不是「sourceKey|影片id」：同一个站点在缓存里
     * 可能有多条匹配，用后者当标记会让它们被当成不同候选，一圈内重复切到同一个站。
     */
    private final Set<String> detailFallbackCycleKeys = new HashSet<>();
    /** 是否为「一圈」的第一次切源（决定要不要发起全网搜索）。 */
    private boolean detailFallbackNewCycle = true;
    private VodInfo.VodSeries detailFallbackEpisode;
    private int detailFallbackEpisodeIndex = -1;
    /** r152：restoreDetailFallbackEpisode 是否因所有线路都无内容匹配而落到 0 号位。 */
    private boolean detailFallbackRestoreNoContentMatch = false;
    /** 切源前捕获的旧源剧集名列表（供离线秩对齐用，见 captureDetailFallbackEpisode）。 */
    private List<String> detailFallbackSourceNames = null;
    
    // 切源前快照：记录"实际正在播"的源/线路/集，供进度迁移兜底（详见 readOldTimeFromSnapshot）
    private String fallbackFromSourceKey = "";
    private String fallbackFromVodId = "";
    /** ★ v99-r51：切源会话的"上一跳身份"。只在"开始切源"时写，切源成功路径不会覆写它。 */
    private String switchFromSourceKey = "";
    private String switchFromVodId = "";

    /**
     * ★ v99-r52：记录"这一跳是从哪来的"。
     *
     * <p>必须放在「加载新源详情之前」这一行，而不是 captureLivePlaybackSnapshot 里：
     * 那个方法在 {@code startDetailFallback} 里被调用时 {@code detailFallbackActive} 还是 false
     * （它在后面第 1662 行才置 true），而切源成功后又会再调一次（那时 sourceKey 已是新源）。
     * 放在 loadDetail(fallback=true) 之前，是唯一"一定执行且一定拿到旧身份"的位置。</p>
     */
    private void markSwitchFrom() {
        switchFromSourceKey = sourceKey == null ? "" : sourceKey;
        switchFromVodId = vodId == null ? "" : vodId;
        LOG.sw("[FB] markFrom " + switchFromSourceKey + "/" + switchFromVodId);
    }
    private String fallbackFromFlag = "";
    private int fallbackFromIndex = -1;
    private String fallbackFromName = "";
    private String fallbackFromUrl = ""; // r111：切源前实际在播集的播放地址（用于从 URL 取真实播出日期锚）
    private boolean fallbackFromValid = false;

    /**
     * ★ v47：本次跨域换算是否因「主线程禁止同步联网」而被主动放弃。
     *
     * <p>{@link #tryResolveCrossDomainNow} 里的联网是可阻塞调用（EpisodeOnlineResolver
     * 的三个 {@code *Within} 内部是 {@code future.get}，其 Javadoc 明写「禁止在主线程调用」），
     * 因此主线程一律直接放弃。放弃之后落点只剩「按序兜底」这一猜，
     * 需要由异步通道（{@link #tryOnlineCrossDomainResolve}）在落点之后补正。</p>
     *
     * <p>本标志就是「需不需要补位」的判据 —— 比 {@code isMatchTrusted} 更贴合：
     * 后者只对「当前集名带<b>期号</b>」有意义，而这条路径的当前集名带的是<b>日期</b>
     * （{@code leadingOrdinalOf} 遇日期恒返回 -1），会被判成"可信"而把补位全部掐掉。</p>
     */
    private boolean crossDomainSyncSkipped = false;

    /**
     * ★ 补位结果的最长可应用延迟 —— 取值集中在
     * {@link EpisodeOnlineResolver#ASYNC_APPLY_DEADLINE_MS}（与 PlayFragment 共用一份），
     * 调参只改那一处。
     */
    private static final long BACKFILL_MAX_APPLY_DELAY_MS = EpisodeOnlineResolver.ASYNC_APPLY_DEADLINE_MS;

    private boolean detailFallbackActive;
    private boolean detailFallbackSearching;
    private boolean detailFallbackSearchCollecting;
    private boolean detailFallbackSearchTimedOut;
    private boolean detailFallbackDetailTimedOut;
    private boolean detailFallbackSearchTimeoutScheduled;
    /** ★ v99-r57：忙时补位重试是否已挂起（一次只挂一个）。 */
    private boolean detailFallbackBusyRefillScheduled;
    private boolean detailFallbackKeepCurrentDetail;
    /**
     * ★ v99-r65：本次切源是否由用户手动点「换源」触发。
     *
     * <p>决定两件事：① 失败时要不要弹提示（自动续切不能弹）；
     * ② 深层方法（无参 {@code startDetailFallback()}）里的「没有可搜源」分支
     * 要不要自己弹 —— 手动路径由菜单统一弹一次，避免双 Toast 叠在一起。</p>
     */
    private boolean detailFallbackManualSwap = false;
    /**
     * ★ v99-r65：本次切源失败的具体原因（给菜单用）。空串 = 用兜底文案。
     *
     * <p>此前三种完全不同的失败原因（当前源查不到 / 片名缺失 / 没有可搜源）共用一句
     * 「暂无可切换的片源」，用户无法判断是"真的没有"还是"被拦住了"；
     * 而这条路径<b>一行日志都没有</b>，出问题只能靠反推（真机奶酪源那次就是）。</p>
     */
    private String detailFallbackDenyMsg = "";
    /**
     * ★ v99-r76：因「该源没有当前这一集」而续切的最大次数（r105：6→12，配合上游去重与时间封顶）。
     */
    private static final int DETAIL_FALLBACK_MAX_ALIGN_FAILOVER = SwitchBudget.MAX_ALIGN_FAILOVER;
    /**
     * ★ r105：本轮切源「该源没有该集」续切的总墙钟上限（毫秒）。
     *
     * <p>{@code alignNoEpisode} 是详情<b>已成功返回</b>后的快速判定（约 1s），不是慢超时；
     * 用时间封顶既能穿过一大串「没该集」的源走到池子后段真正含该集的源（如非凡系），
     * 又能兜住网络差时「连跳十几个站、页面不停变化无法中断」的老问题。</p>
     */
    private static final long DETAIL_FALLBACK_ALIGN_MAX_MS = SwitchBudget.ALIGN_MAX_MS;
    /**
     * ★ r105：本圈已尝试过的「上游影片 id」集合。
     *
     * <p>日志实证不同聚合站会镜像同一上游（lezi/量子 同为 {@code id=4933}、
     * baofeng/暴风 同为 {@code id=89597}），换皮后各占一次预算、把「该源没有该集」的预算
     * 耗在同一内容上。{@link #scanOrderedSources} 用它做「广度优先」：先试没试过的上游，
     * 新上游轮完才回落重复上游。生命周期与 {@code detailFallbackCycleKeys} 一致：
     * 开新圈 / 换片时清空。</p>
     */
    private final Set<String> detailFallbackAttemptedVideoIds = new HashSet<>();
    /**
     * ★ r103：本轮兜底是否遇到过「源<b>确实有</b>当前这一集、但拉流/播放失败（起播超时、解析失败）」。
     *
     * <p>问题背景（真机 10-30）：一批 778 集的同片源（feifan/43-HG/7~9-非凡 等）集名对得上、
     * 也定位到了「20100711期」，但 {@code guardEnd reason=timeout} 拉不出流；随后逐源空切，
     * 最终却提示「没有其他源包含这一集」——这是<b>错误结论</b>：明明有源包含、只是播不出来。</p>
     *
     * <p>收尾提示据此区分：为 true ⇒「已找到含该集的源，但播放失败，请稍后重试」；
     * 为 false ⇒ 才沿用「没有其他源包含这一集 / 多个片源暂时不可用」。</p>
     */
    private boolean detailFallbackHadEpisodePlaybackFail = false;
    private boolean detailFallbackLoadingCandidate;
    /**
     * ★ r165：本轮切源「当前候选」是否已通过同集确认守卫（{@code alignNoEpisode} 处）。
     *
     * <p><b>为什么需要它（1643 日志切错源根因）</b>：被拒候选在 detailResult observer 里已经把
     * 共享字段 {@code vodInfo} 替换成“错误合集”的分集数据（playIndex 落到 E01.200105）。若在它被拒
     * <b>之前/之后</b>有任何一次 {@link #insertVod}（典型是旧源拉流超时触发 PlayFragment autoRetry →
     * {@code RefreshEvent(TYPE_REFRESH, JSONObject)} → refresh 处理器调 insertVod），就会把这个错位落点
     * 当成 {@code playNote} 写进历史，并经 {@code mergeSameNameVodRecords} 删掉正确源的记录。于是下一个
     * 候选的 {@code getVodInfoBySameName} 采信到这条被污染的“同名记录”，其 playNote=E01.200105 与
     * 自身落点自洽 → 自我确认放行 → 切入 290 集错误合集。本标志为 false 时 insertVod 一律不落库，
     * 待候选真正过守卫（{@code detailFallbackConfirmed = true}）后才允许写历史/合并。</p>
     */
    private boolean detailFallbackConfirmed = false;
    /**
     * ★ r166：切源轮「不可变集名锚」——本轮切源开始那一刻实际在播的集名。
     *
     * <p>为什么需要它（1724 披荆斩棘2026 日志：目标『一公挑战赛（下）』被切成『…（上）』）：
     * 切源链某候选若拿不到非空 expectedName，alignNoEpisode 守卫会整段跳过，分集定位退化到
     * 「按位置/裸下标」落集；当分集列表里同一期存在『（上）/（下）』两条相邻条目时，偏一位就把
     * 「下」落成「上」。这里固定记住切源前的真实集名，供 上/下 分P冲突守卫兜底，不随每个候选
     * 的落点漂移（在 {@link #captureDetailFallbackEpisode()} 每次切源轮开始时刷新一次）。</p>
     */
    private String detailFallbackAnchorEpisode = null;
    private int detailFallbackRequestIndex;
    private int detailFallbackBatchIndex;
    private int detailFallbackNextSourceIndex;
    private String detailFallbackToken = "";
    private String detailFallbackBatchToken = "";
    private String detailFallbackTitle = "";
    /**
     * ★ v66：候选池的「片名锚」—— 首轮进入时的片名原文，之后<b>不随切源漂移</b>。
     *
     * <p><b>为什么需要它</b>：{@link #detailFallbackTitle} 会跟着 {@code vod_name}
     * 被替换成新源的写法（切到 {@code 庆余年HD} 站后它就变成「庆余年HD」）。而候选池
     * 的 key、{@code refreshFallbackCandidatesFromSession} 的读取 title、
     * persist/restore 的 Hawk key 全都用它 ⇒ 切源后池子「裂键」：新 title 下池为空
     * ⇒ usable=false ⇒ 触发（补）全网搜索 ⇒ 回流再按新 title 做 sameFamily 过滤
     * ⇒ 与旧 title 互不为前缀的同族站（重制版/4K…）被滤掉 ⇒ <b>池子级联收缩，
     * 每切一刀少一圈</b>。用户看到的就是「切源候选远比搜索结果少」。</p>
     *
     * <p>锚在 initData（首次进详情）时设定，只在换片（cycleTitle 变化）时重置。
     * 显示用的 {@link #detailFallbackTitle} 照旧随切源漂移（页面上要显示新源写法），
     * 但一切「池/搜索/持久化」语义都改锚不动。</p>
     */
    private String detailFallbackAnchorTitle = "";
    /** ★ r144：日期表缓存守卫——同一部剧/同一套线路只建一次，避免每次定位重建全部列表。 */
    private VodInfo dateTableBuiltVod;
    private String dateTableBuiltShow = "";
    private int dateTableBuiltSignature = 0;
    /** 当前 CycleKeys / TriedKeys 归属的片名；片名一变说明换剧了，圈记录必须重置。 */
    private String detailFallbackCycleTitle = "";
    // ===== 方案A：探路状态 =====
    private String detailFallbackProbeSourceKey = "";
    private String detailFallbackProbeToken = "";
    private long detailFallbackProbeStartMs;
    private boolean detailFallbackProbePending;
    /** 本批搜索的发出时刻，用于统计每个源的响应耗时。 */
    private long detailFallbackBatchStartMs;
    private final Runnable detailFallbackProbeTimeout = new Runnable() {
        @Override
        public void run() {
            finishDetailFallbackProbeOnTimeout();
        }
    };
    // ===== 方案C：TriedKeys 分级 =====
    /** 确认不可用（详情成功但无地址 / 明确空）：永久排除。 */
    private final Set<String> detailFallbackDeadKeys = new HashSet<>();
    /** 软失败（超时 / 网络错误）：只本圈跳过，下圈可重试。 */
    private final Set<String> detailFallbackSoftTriedKeys = new HashSet<>();
    /**
     * ★ v65：本轮进页会话是否已为「池子太薄」补过一轮全网搜索。
     *
     * <p>节流字段：一次进页只补一轮，避免用户连点切源反复触发全网搜索；
     * 换片名时重置（新片重新判据）。</p>
     */
    private boolean detailFallbackPoolRefreshed = false;
    /** 当前在途详情请求的「源|影片id」键；超时回调据此精确记软失败，避免整站连坐。 */
    private String detailFallbackTimedOutKey;
    /** 当前在途详情请求的站点 key（与 {@link #detailFallbackTimedOutKey} 配套，供软失败按站粒度记录）。 */
    private String detailFallbackTimedOutSource;
    // ===== ★ v99-r58：攒池引擎（单队列常驻） =====
    /**
     * 攒池引擎是否正在跑 —— <b>任务级</b>标志，不随切源轮次复位。
     *
     * <p><b>为什么必须独立</b>：每条攒池相关的守卫原先都挂在
     * {@link #detailFallbackActive} / {@link #detailFallbackSearching} 上，而这两个是
     * 「一次切源轮次」的状态。切源成功后必走 {@code resetDetailFallbackKeepCache()}，
     * 它无条件把 {@code active=false / searching=false / batchToken=""} 并
     * {@code pendingSources.clear()} ⇒ 首批 20 个源之后：结果回调被 token 守卫拦、
     * 单源超时被 {@code !searching} 拦、8s 定时器被摘。真机实测 101 个源
     * <b>只派发一次</b>，池子锁死在 30，32 次切源全在这 30 个源里转。</p>
     */
    private boolean detailFallbackPoolFilling = false;
    /** ★ r218：{@code guardBlocked} 日志的时间节流（最多 1 条/秒）。 */
    private long detailFallbackGuardBlockedLastMs = 0L;
    private int detailFallbackGuardBlockedSkipped = 0;
    /** 当前并发档位：20（前台）/ 8（加载详情中）/ {@link #DETAIL_FALLBACK_POOL_CONC_BACKGROUND}（后台）。 */
    private int detailFallbackPoolConcurrency = DETAIL_FALLBACK_POOL_CONC_BACKGROUND;
    /**
     * ★ r218b：r218 的「切源提档 5s 后回落」已删除 —— 它从未生效过，是死代码。
     *
     * <p>真机 1442 日志（r218a 构建）：{@code poolFillSpeed reason=switch conc=5->20} 出现 2 次，
     * 而 {@code reason=boost-timeout} <b>0 次</b>。原因在日志里一眼可见：</p>
     * <pre>
     *   14:42:38.441  poolFillSpeed reason=switch conc=5->20
     *   14:42:40.468  resetKeepCache task=t1 conc=5      ← 2 秒后就被别人降回 5
     * </pre>
     * <p>{@link #resetDetailFallbackKeepCache()} 会直接把 {@code detailFallbackPoolConcurrency}
     * 赋成后台档，比我挂的 5s 定时器更早、也更彻底；于是回落 Runnable 里
     * {@code if (concurrency <= BACKGROUND) return;} 永远命中，连日志都不打。</p>
     *
     * <p>也就是说「提档有时效」这件事本来就已经由 {@code resetKeepCache} 与
     * {@code finishDetailFallbackSearchOnTimeout()} 两处覆盖，不需要第三个执行者。
     * 删掉它不会让 20 并发无限延续 —— 那两条路径都会把档位降回后台档。</p>
     */
    /**
     * 8s {@link #DETAIL_FALLBACK_SEARCH_TIMEOUT_MS} 前台窗口是否已关闭。
     *
     * <p>关闭后：<b>不再记账</b>（后台慢速回包混进 SourceQualityStore 会污染站点排序）、
     * <b>不安排提前消费</b>（没人等着看画面）、并发降到后台档，但攒池继续。</p>
     */
    private boolean detailFallbackPoolFrontWindowClosed = true;
    /**
     * ★ v99-r59：本部片已经问过哪些源（{@code sourceKey} 集合，含问失败的）。
     *
     * <p><b>它是跨实例的</b>：进页时从 Hawk 恢复（{@link #restoreDetailFallbackCache}），
     * 派发时逐个加入，任务收尾 / 彻底复位时落盘（{@link #persistDetailFallbackCache}）。
     * r58 用实例字段 {@code detailFallbackPoolCompleted} 记「问完了」，
     * 而每次进详情页都是新的 Activity 实例 ⇒ 那个标志恒为 false，判据从未生效。</p>
     *
     * <p>换片（{@code resetDetailFallback(false)}）时清空 —— 它是「本部片」的账，
     * 不清就会串片：下一部片 restore 回来叠在旧片集合上，{@link #isAllSearchableAsked}
     * 直接判真，新片的攒池会被整个跳过。</p>
     */
    private final Set<String> detailFallbackPoolAskedKeys = new HashSet<>();
    /**
     * ★ v99-r59：当前已问集合<b>属于哪部片</b>（与 {@link #detailFallbackAnchorTitle} 同口径）。
     *
     * <p><b>为什么必须单独记</b>：换片时 {@code initData()} 是<b>先把</b>
     * {@code detailFallbackAnchorTitle} 翻到新片、<b>再</b>走
     * {@code loadDetail → resetDetailFallback(false)}。也就是说进到复位方法里时，
     * 锚标题已经是新片，而内存里的已问集合还是<b>上部片</b>的账。
     * 不清的话新片进来 {@link #isAllSearchableAsked()} 直接判真，
     * <b>整部片一个源都不搜</b>（所以彻底复位时必须连带清空）。</p>
     *
     * <p>★ v99-r73：已问集合不再落盘（r58/r59 的候选池持久化整体回退）——
     * 落盘会丢候选元数据，进而引发同站择优打平、选错片（r67~r72 整串连锁）。
     * 进程内判据（poolSuppress 的 liveSearch 并入 / 攒池跳过门）保留不变。</p>
     */
    private String detailFallbackAskedTitle = "";
    /** 攒池任务编号，日志用它串起同一任务的一生（启动/提速/降速/停止）。 */
    private int detailFallbackPoolTaskId = 0;
    /** 是否已预约过后台攒池（一次进页只约一次，换片重置）。 */
    private boolean detailFallbackPoolTried = false;
    /**
     * ★ v66：切源择优的「基准资源」—— 首轮进详情时用户看的那条视频快照。
     *
     * <p>同站多资源时（如《人世间》在同一站有两部，详情/封面都不同），
     * {@link #detailFallbackFirstAliveId} 用它挑与基准最像的一条。基准在首轮
     * 详情成功返回时记录（{@code !fallbackResult} 的路径），之后<b>不随切源更新</b>；
     * 换片时置空重新记录。</p>
     */
    private Movie.Video detailFallbackRefVideo = null;
    /**
     * ★ v67：基准资源的总集数（首轮详情 seriesMap 就绪时记录，换片重置）。
     *
     * <p>「同站多资源择优」的兜底信号：当两条同名剧的元数据贫瘠到无从区分
     * （封面/演员/年份/类型全同或全空，打分全是 0）时，<b>集数是详情级最强信号</b> ——
     * 另一部同名剧的集数通常与正片悬殊（如《人世间》58 集 vs 某条目 20 集）。
     * 详情返回时校验：悬殊 ⇒ 把该候选记死 + 自动续切下一站。</p>
     */
    private int detailFallbackRefEpisodes = 0;

    /** 已开过的圈数，仅用于日志观察轮转是否正常推进。 */
    private int detailFallbackCycleCount;
    /**
     * ★ v69：本圈实际使用的切源顺序（「圈内冻结」的载体）。
     *
     * <p><b>为什么需要它</b>：本圈的轮转顺序在<b>开圈那一刻</b>按站点质量分定下来，
     * 之后本圈内「已经轮过的部分」不再变动 —— 否则每切一次源都整表重排，
     * 用户看到的顺序会一路漂移，与「按得分从高到低切一遍」的预期对不上。</p>
     *
     * <p><b>冻结的粒度</b>：只冻「已经轮过的部分」的相对顺序；
     * 还没轮到的部分仍按最新得分重排，池子里新回流的站点也会按得分插进
     * 未轮过区间 —— 不会因为冻结而错过好站（详见 {@link #currentCycleOrder}）。</p>
     *
     * <p>开新圈 / 换片 / 首次进入时清空，由 {@link #currentCycleOrder} 重建。</p>
     */
    private final List<String> detailFallbackCycleFrozenOrder = new ArrayList<>();
    /**
     * ★ v69：{@link #buildFallbackCycleOrder} 本次建的质量分快照。
     *
     * <p><b>仅供日志</b>：{@link #logCycleOrder} 要用分数，而排序时快照已经建好了，
     * 再建一次就是重复的 n 次 Hawk 读（v63 才优化掉的老毛病）。
     * 单次调用内有效，<b>不参与任何决策</b>。</p>
     */
    private SourceQualityStore.Snapshot detailFallbackCycleOrderSnapshot = null;
    /**
     * 最近一次选源命中的<b>具体候选影片 id</b>。
     *
     * <p>同一个站点在缓存里可能有多条同名候选（MV/预告在前、正片在后）。
     * 选源时已按「未被拉黑」挑出具体一条，后续 loadDetail / 站点指示必须沿用
     * 这一条，不能各自再去取「该站第一条」——否则拉黑了 MV 之后仍会反复切到 MV。
     */
    private String detailFallbackPickedVideoId = "";
    private final Runnable detailFallbackTimeout = new Runnable() {
        @Override
        public void run() {
            finishDetailFallbackSearchOnTimeout();
        }
    };
    private final Runnable detailFallbackDetailTimeout = new Runnable() {
        @Override
        public void run() {
            finishDetailFallbackDetailOnTimeout();
        }
    };
    /**
     * r209：切源相位停摆看门狗。与 {@link #detailFallbackDetailTimeout} 的区别：
     * 后者按「单个候选的详情请求」计时，前者按「整轮切源是否还在推进」计时，
     * 用于兜住「候选已置 in-flight 但既无响应也无超时」的静默停摆。
     */
    private final Runnable detailFallbackStallTimeout = new Runnable() {
        @Override
        public void run() {
            finishDetailFallbackOnStall();
        }
    };

    /**
     * ★ v99-r57：忙时补位重试。
     *
     * <p>补位被 {@code detailFallbackLoadingCandidate} 挡下时挂一次，
     * {@link #DETAIL_FALLBACK_BUSY_REFILL_DELAY_MS} 后重试，保证"没问过的源不会被漏掉"。</p>
     */
    private final Runnable detailFallbackBusyRefill = new Runnable() {
        @Override
        public void run() {
            detailFallbackBusyRefillScheduled = false;
            if (detailFallbackPoolFilling) {
                scheduleDetailFallbackSearch();
            }
        }
    };

    // ===== ★ v99-r58：攒池引擎的两个定时器 =====
    /** 后台档启动（详情成功回调里 postDelayed，错开起播高峰）。 */
    private final Runnable detailFallbackPoolStart = new Runnable() {
        @Override
        public void run() {
            startPoolFillingBackground();
        }
    };
    /** 120s 硬闸：停止派发 + 掐断在途 + 落盘。已在 {@link #stopPoolFilling} 内统一收尾。 */
    private final Runnable detailFallbackPoolFillTimeout = new Runnable() {
        @Override
        public void run() {
            stopPoolFilling("hardTimeout");
        }
    };

    private void switchSearchWord(String word) {
        OkGo.getInstance().cancelTag("quick_search");
        quickSearchData.clear();
        searchTitle = word;
        searchResult();
    }

    private void startQuickSearch() {
        initCheckedSourcesForSearch();
        if (hadQuickStart)
            return;
        hadQuickStart = true;
        OkGo.getInstance().cancelTag("quick_search");
        quickSearchWord.clear();
        searchTitle = mVideo.name;
        quickSearchData.clear();
        quickSearchWord.addAll(SearchHelper.splitWords(searchTitle));

        searchResult();
    }

    private void searchResult() {
        try {
            if (searchExecutorService != null) {
                searchExecutorService.shutdownNow();
                searchExecutorService = null;
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        searchExecutorService = Executors.newFixedThreadPool(5);
        List<SourceBean> searchRequestList = new ArrayList<>();
        searchRequestList.addAll(ApiConfig.get().getSourceBeanList());
        SourceBean home = ApiConfig.get().getHomeSourceBean();
        searchRequestList.remove(home);
        searchRequestList.add(0, home);

        ArrayList<String> siteKey = new ArrayList<>();
        for (SourceBean bean : searchRequestList) {
            if (!bean.isSearchable() || !bean.isQuickSearch()) {
                continue;
            }
            if (mCheckSources != null && !mCheckSources.containsKey(bean.getKey())) {
                continue;
            }
            siteKey.add(bean.getKey());
        }
        for (String key : siteKey) {
            searchExecutorService.execute(new Runnable() {
                @Override
                public void run() {
                    sourceViewModel.getQuickSearch(key, searchTitle);
                }
            });
        }
    }

    private void searchData(AbsXml absXml) {
        if (absXml != null && absXml.movie != null && absXml.movie.videoList != null && absXml.movie.videoList.size() > 0) {
            List<Movie.Video> data = new ArrayList<>();
            for (Movie.Video video : absXml.movie.videoList) {
                // 去除当前相同的影片
                if (video.sourceKey.equals(sourceKey) && video.id.equals(vodId))
                    continue;
                data.add(video);
            }
            quickSearchData.addAll(data);
            EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_QUICK_SEARCH, data));
        }
    }

    private void syncPlayingVodInfo(VodInfo playingVodInfo) {
        if (playingVodInfo == null || vodInfo == null || vodInfo.seriesMap == null) {
            return;
        }
        String newFlag = playingVodInfo.playFlag;
        if (TextUtils.isEmpty(newFlag) || !vodInfo.seriesMap.containsKey(newFlag)) {
            return;
        }
        List<VodInfo.VodSeries> newSeriesList = vodInfo.seriesMap.get(newFlag);
        if (newSeriesList == null || newSeriesList.isEmpty()) {
            return;
        }

        String oldFlag = vodInfo.playFlag;
        int oldIndex = vodInfo.playIndex;
        boolean sameFlag = TextUtils.equals(oldFlag, newFlag);
        VodInfo.VodSeries playingSeries = getPlayingSeries(playingVodInfo, newFlag);
        int newIndex = findMatchingEpisodeIndex(playingSeries, newSeriesList);
        // 第3层：跨域（日期↔期数）且本地未命中时，异步联网精确重定位
        tryOnlineCrossDomainResolve(playingSeries == null ? "" : playingSeries.name, newFlag,
                newSeriesList, newIndex >= 0 ? newIndex : Math.max(0, Math.min(oldIndex, newSeriesList.size() - 1)));
        vodInfo.playFlag = newFlag;
        // 保守落地：匹配到才写 playIndex；匹配不到（-1）保持原下标不动，
        // 绝不交给 clampIndex 把 -1 伪造成第 0 集（那会静默覆盖播放记录）。
        //
        // ★ 注意：oldIndex 是【旧列表】的下标，直接塞进【新列表】是错的——
        //   两源排序不同，编号一致也未必同集（旧源 36 条、新源 23 条时偏差更大）。
        //   仅在"两列表构成一致"（同域、同序）时才可以按下标平移；
        //   跨域/异构成列表时保持 -1 语义，交给上层保守处理（不写 playIndex）。
        if (newIndex < 0) {
            boolean sameShape = sameFlag
                    && playingSeries != null
                    && newSeriesList.size() == getPlayingSeriesList().size();
            if (sameShape) {
                newIndex = Math.max(0, Math.min(oldIndex, newSeriesList.size() - 1));
            }
        }
        if (newIndex < 0) {
            // 保底：仍找不到就维持旧下标（同一 flag 下至少不跳到无关联的集）
            newIndex = Math.max(0, Math.min(oldIndex, newSeriesList.size() - 1));
        }
        vodInfo.playIndex = newIndex;
        if (playingVodInfo.playerCfg != null) {
            vodInfo.playerCfg = playingVodInfo.playerCfg;
        }

        for (VodInfo.VodSeriesFlag flag : vodInfo.seriesFlags) {
            flag.selected = flag.name.equals(newFlag);
        }
        for (List<VodInfo.VodSeries> seriesList : vodInfo.seriesMap.values()) {
            if (seriesList == null) {
                continue;
            }
            for (VodInfo.VodSeries series : seriesList) {
                series.selected = false;
            }
        }
        if (newIndex >= 0) {
            newSeriesList.get(newIndex).selected = true;
            routeSwitchSeries = newSeriesList.get(newIndex);
        }

        seriesFlagAdapter.notifyDataSetChanged();
        if (sameFlag && newIndex >= 0 && oldIndex >= 0 && oldIndex < newSeriesList.size()) {
            if (oldIndex != newIndex) {
                seriesAdapter.notifyItemChanged(oldIndex);
                seriesAdapter.notifyItemChanged(newIndex);
            }
        } else {
            refreshList();
        }
        if (newIndex >= 0) {
            setTvPlayUrl(newSeriesList.get(newIndex).url);
        }

        int flagIndex = -1;
        for (int i = 0; i < vodInfo.seriesFlags.size(); i++) {
            if (vodInfo.seriesFlags.get(i).name.equals(newFlag)) {
                flagIndex = i;
                break;
            }
        }
        if (flagIndex >= 0) {
            mGridViewFlag.scrollToPosition(flagIndex);
            if (mGridViewFlag.hasFocus()) {
                mGridViewFlag.setSelection(flagIndex);
            }
        }
        if (!isFirstLoad && newIndex >= 0) {
            mGridView.setSelection(newIndex);
        }

        // ★ v4.2.8：剧集列表初始化也会写一次历史（首次进入详情页、选集列表刚建好时），
        //   同样改为等首帧，避免「未起播就留下历史」。已起播后（playbackStartedOnce）仍立即写。
        deferInsertVod(firstsourceKey, vodInfo);
        isFirstLoad = false;
    }

    private VodInfo.VodSeries getPlayingSeries(VodInfo playingVodInfo, String flag) {
        if (playingVodInfo == null || playingVodInfo.seriesMap == null || TextUtils.isEmpty(flag)) {
            return null;
        }
        List<VodInfo.VodSeries> playingList = playingVodInfo.seriesMap.get(flag);
        if (playingList == null || playingList.isEmpty()) {
            return null;
        }
        int safeIndex = Math.max(0, Math.min(playingVodInfo.playIndex, playingList.size() - 1));
        return playingList.get(safeIndex);
    }

    /**
     * 取当前播放线路的剧集列表：任何一环为空都返回空列表，绝不返回 null。
     */
    private List<VodInfo.VodSeries> getPlayingSeriesList() {
        if (vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag)) {
            return Collections.emptyList();
        }
        List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(vodInfo.playFlag);
        return list == null ? Collections.emptyList() : list;
    }

    /**
     * 把索引钳位到列表合法范围内，越界返回 0（列表为空时返回 0，调用方需自行判空）。
     *
     * <p><b>注意：本方法只做范围收敛，不做任何"语义转换"</b>。
     * 传入 7 就返回 7（只要在范围内），传入 -1 会返回 0。
     * 因此<b>绝不能用它来消化"匹配失败"</b>——那会把 -1 静默变成第 0 集，
     * 覆盖用户的播放记录。匹配失败请用 {@link #safeLandPlayIndex} 走保守落地。</p>
     */
    private int clampIndex(int index, List<?> list) {
        if (list == null || list.isEmpty()) return 0;
        return Math.max(0, Math.min(index, list.size() - 1));
    }

    /**
     * <b>保守落地</b>：切源/切线路时把"内容匹配得到的新下标"安全地写回 {@code playIndex}。
     *
     * <p><b>为什么需要它</b>：{@link #findMatchingEpisodeIndex} 在链路全灭时返回 -1。
     * 早期调用方直接把它交给 {@link #clampIndex}，结果是：
     * <ul>
     *   <li>传 -1 → 被夹成 0 → <b>切到第 0 集</b>；</li>
     *   <li>或先写 -1 再被别处 clamp → 同样是第 0 集；</li>
     * </ul>
     * 两种情况都会<b>静默覆盖播放记录</b>，用户以为"切源成功"，其实跑到了毫不相干的一集。</p>
     *
     * <p><b>保守语义</b>（用户明确选择的方案）：
     * <ul>
     *   <li>{@code newIndex >= 0}：正常写入，返回 true；</li>
     *   <li>{@code newIndex < 0}：<b>不改动</b> {@code playIndex}（保持原有下标不动），
     *       并按需 Toast 告知"未找到对应剧集"，返回 false，由调用方决定是否放弃整次切换。</li>
     * </ul>
     * 即"宁可不动，也不乱动"——匹配不到时保持现状，比切到错集安全得多。</p>
     *
     * @param newIndex 内容匹配得到的下标，-1 表示匹配失败
     * @param list     目标列表（用于边界校验）
     * @param notify   匹配失败时是否 Toast 提示用户
     * @return true 表示已写入合法下标；false 表示匹配失败、未做任何改动
     */
    private boolean safeLandPlayIndex(int newIndex, List<?> list, boolean notify) {
        if (vodInfo == null) return false;
        if (newIndex >= 0 && list != null && !list.isEmpty() && newIndex < list.size()) {
            vodInfo.playIndex = newIndex;
            return true;
        }
        // 匹配失败：保持原样，绝不用 clampIndex 把 -1 伪造成第 0 集
        if (notify) {
            android.widget.Toast.makeText(DetailActivity.this,
                    "该剧集在所切换的源中未找到，已保持当前播放",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
        return false;
    }

    private boolean isCurrentPreviewPlaying(int position) {
        if (!showPreview || previewVodInfo == null || vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag)) {
            return false;
        }
        if (!TextUtils.equals(vodInfo.playFlag, previewVodInfo.playFlag) || previewVodInfo.playIndex != position) {
            return false;
        }
        List<VodInfo.VodSeries> currentList = vodInfo.seriesMap.get(vodInfo.playFlag);
        if (currentList == null || position < 0 || position >= currentList.size()) {
            return false;
        }
        VodInfo.VodSeries currentSeries = currentList.get(position);
        VodInfo.VodSeries previewSeries = getPlayingSeries(previewVodInfo, previewVodInfo.playFlag);
        return currentSeries != null && previewSeries != null && TextUtils.equals(currentSeries.url, previewSeries.url);
    }

    private int findSameEpisodeIndex(VodInfo.VodSeries currentSeries, List<VodInfo.VodSeries> targetList, int fallbackIndex) {
        if (targetList == null || targetList.isEmpty()) {
            return 0;
        }
        int matchedIndex = findMatchingEpisodeIndex(currentSeries, targetList);
        if (matchedIndex >= 0) {
            return matchedIndex;
        }
        // 裸下标兜底前做正片保护：当前集是正片时，绝不落在特辑/花絮等非正片条目上
        // （实测曾把「第5期上」兜底到下标恰为「20260508泳池特辑」的位置）
        return EpisodeNameMatcher.sanitizeMainFeatureFallback(
                currentSeries == null ? null : currentSeries.name,
                fallbackIndex, seriesNames(targetList));
    }

    /** 一次"选线路 + 定位集"的搜索结果。 */
    private static final class FlagMatch {
        final String flag;
        final int index;

        FlagMatch(String flag, int index) {
            this.flag = flag;
            this.index = index;
        }
    }

    /**
     * 在某条线路上定位与 {@code currentSeries} 对应的集。
     *
     * <p>返回值语义：
     * <ul>
     *   <li>{@code >= 0} —— 找到了，索引可用；</li>
     *   <li>{@code -1}   —— 该线路确实<b>没有</b>这一集（不是"不知道"，
     *       而是所有本地/在线手段都查过了，且明确判定不存在）。</li>
     * </ul>
     * 关键区别：单集列表直接返回 0（只有一集时只能是它），
     * 而<b>多集列表匹配不上时返回 -1，绝不 clamp 成 0</b>——
     * 这正是之前"匹配失败被静默伪装成第0集"的根源。</p>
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
     * 从用户点击的线路开始，沿线路列表轮询，找到第一条<b>确实含有当前集</b>的线路。
     *
     * <p>需求来源：当目标源没有这一集时，不应静默切到"第 0 集"并覆盖播放记录，
     * 而应当<b>跳过该站点、继续尝试下一个站点</b>，直到找到真正含有该集的源；
     * 全都找不到才放弃切源（保持原线路与进度不变）。</p>
     *
     * <p>轮询顺序：先 {@code startPos}（用户点的那个），再 {@code startPos+1 …} 绕回开头，
     * 保证"用户点的线路"优先级最高，符合直觉。</p>
     *
     * @param currentSeries 当前在播的集（旧源写法）
     * @param startPos      用户点击的线路下标
     * @return 命中的线路与集索引；全部线路都没有该集时返回 null
     */
    private FlagMatch findFirstFlagWithEpisode(VodInfo.VodSeries currentSeries, int startPos) {
        if (vodInfo == null || vodInfo.seriesFlags == null
                || vodInfo.seriesFlags.isEmpty() || currentSeries == null
                || TextUtils.isEmpty(currentSeries.name)) {
            return null;
        }
        int n = vodInfo.seriesFlags.size();
        if (n <= 0) {
            return null;
        }
        int start = Math.max(0, Math.min(startPos, n - 1));
        for (int k = 0; k < n; k++) {
            int pos = (start + k) % n;               // 从点击位置开始绕圈
            VodInfo.VodSeriesFlag f = vodInfo.seriesFlags.get(pos);
            if (f == null || TextUtils.isEmpty(f.name)) {
                continue;
            }
            List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(f.name);
            int idx = locateEpisodeOnFlag(currentSeries, list);
            if (idx >= 0) {
                return new FlagMatch(f.name, idx);
            }
        }
        return null;
    }

    /**
     * 更新线路按钮的选中态（切换线路时视觉同步）。
     *
     * @param selectFlag 新的选中线路名
     */
    private void updateFlagSelectionUi(String selectFlag) {
        if (vodInfo == null || vodInfo.seriesFlags == null || seriesFlagAdapter == null) {
            return;
        }
        for (int i = 0; i < vodInfo.seriesFlags.size(); i++) {
            VodInfo.VodSeriesFlag f = vodInfo.seriesFlags.get(i);
            if (f == null) continue;
            boolean sel = TextUtils.equals(f.name, selectFlag);
            f.selected = sel;
            View v = mGridViewFlag == null || mGridViewFlag.getLayoutManager() == null
                    ? null : mGridViewFlag.getLayoutManager().findViewByPosition(i);
            if (v != null) {
                int vis = sel ? View.VISIBLE : View.GONE;
                v.findViewById(R.id.tvSeriesFlagSelect).setVisibility(vis);
            }
        }
    }

    /**
     * 跨源定位"同一集"的索引。
     *
     * <p><b>分层策略（有网优先）</b>：
     * <ol>
     *   <li><b>第1层 本地同域匹配</b>：两侧命名方式相同（都是日期或都是"第N期"）时，
     *       毫秒级精确命中，含前导零（第8集 ↔ 第08集、001集）与多字少字容错；</li>
     *   <li><b>第2层 跨域直连</b>：一侧日期、一侧期数时，本地原理上无法换算，
     *       交给 {@link EpisodeOnlineResolver} 用站点权威数据回答（缓存命中 0ms，
     *       未命中约 800ms，超预算立即放弃）；</li>
     *   <li><b>第3层 本地按序兜底</b>：以上都没结果时，按旧源下标对齐——
     *       该猜测仅在"两源列表构成一致"时成立，故作为最后手段。</li>
     * </ol>
     * 全程任何失败都返回 -1，交由调用方 {@code clampIndex} 兜底，<b>绝不阻塞切源</b>。</p>
     *
     * @return 目标源下标；无法可靠匹配返回 -1
     */
    /** ★ r125 诊断开关：定位 L1.6 日期表为何未生效（定稿后可关）。 */
    // ★ r144：日期表诊断统一受「调试模式」开关（LOG.isDebugEnabled）控制，不再常开。
    private static final String DBG_TAG = "TVBox-DBG";
    private static final java.util.HashSet<String> DBG_DUMPED_SHOWS = new java.util.HashSet<>();
    private static final java.util.HashSet<String> DBG_DUMPED_SRC = new java.util.HashSet<>();

    /** ★ r125/r126 诊断：把 L1.6 实际使用的「源」列表完整集名按 <1800 字符分块打点，每剧一次。 */
    private void dbgDumpSourceOnce(String showKey, java.util.List<String> src) {
        if (!LOG.isDebugEnabled() || src == null) return;
        if (!DBG_DUMPED_SRC.add(showKey)) return;
        try {
            StringBuilder sb = new StringBuilder();
            int ci = 0;
            for (int i = 0; i < src.size(); i++) {
                String e = src.get(i) == null ? "" : src.get(i);
                String tok = i + ":" + e + "|";
                if (sb.length() + tok.length() > 1800) {
                    LOG.dbg("[DBG-SRC] show=" + showKey + " n=" + src.size() + " chunk=" + (ci++) + " " + sb);
                    sb.setLength(0);
                }
                sb.append(tok);
            }
            if (sb.length() > 0) {
                LOG.dbg("[DBG-SRC] show=" + showKey + " n=" + src.size() + " chunk=" + (ci) + " " + sb);
            }
        } catch (Throwable ignored) {
        }
    }

    /** ★ r144：当前剧集所有线路的轻量指纹（线路列表身份 + 条数），用于判断日期表是否需要重建。 */
    private int dateTableSignature() {
        if (vodInfo == null || vodInfo.seriesMap == null) return 0;
        int sig = 17;
        for (java.util.Map.Entry<String, java.util.List<VodInfo.VodSeries>> en : vodInfo.seriesMap.entrySet()) {
            java.util.List<VodInfo.VodSeries> l = en.getValue();
            sig = sig * 31 + System.identityHashCode(l);
            sig = sig * 31 + (l == null ? 0 : l.size());
        }
        return sig;
    }

    private void markDateTablesBuilt(String showKey) {
        dateTableBuiltVod = vodInfo;
        dateTableBuiltShow = showKey == null ? "" : showKey;
        dateTableBuiltSignature = dateTableSignature();
    }

    /** ★ r124 建表可靠化：切源前用整部剧所有线路列表建「期号↔日期」表（幂等）。 */
    private void ensureDateTablesBuilt() {
        try {
            if (vodInfo == null || vodInfo.seriesMap == null || vodInfo.seriesMap.size() < 2) return;
            String showKey = TextUtils.isEmpty(detailFallbackAnchorTitle) ? vod_name : detailFallbackAnchorTitle;
            int sig = dateTableSignature();
            // ★ r144：同一部剧、同一套线路已建过表就直接复用，避免每次 findMatchingEpisodeIndex 都复制全量集名。
            if (vodInfo == dateTableBuiltVod && sig == dateTableBuiltSignature
                    && TextUtils.equals(showKey, dateTableBuiltShow)) {
                return;
            }
            com.github.tvbox.osc.util.PerfTrace.begin("detail.ensureDateTablesBuilt.build");
            java.util.List<java.util.List<String>> all = new java.util.ArrayList<>();
            java.util.List<String> srcKeys = new java.util.ArrayList<>();
            for (java.util.Map.Entry<String, java.util.List<VodInfo.VodSeries>> en : vodInfo.seriesMap.entrySet()) {
                java.util.List<VodInfo.VodSeries> l = en.getValue();
                if (l == null) continue;
                all.add(seriesNames(l));
                srcKeys.add(en.getKey());
            }
            // ★ r163.1：已有表时走异步刷新（主线程零 O(L²) 重建，匹配用现有表即可）；仅「首次无表」才同步首建（此时列表少、成本低）。
            if (EpisodeNameMatcher.hasDateTable(showKey)) {
                EpisodeNameMatcher.requestBuildDateTable(showKey, all);
            } else {
                EpisodeNameMatcher.buildDateTableForVod(showKey, all);
            }
            // ★ r239（方案B）：注册本剧每条线路的集名，供「剧内频率」判定
            //   「某个栏目词是否在多个不同编号下反复出现」——反复出现 ⇒ 栏目 ⇒ 衍生；
            //   只出现 1~2 次 ⇒ 内容标题 ⇒ 正片。这样不再依赖枚举具体栏目名。
            //   必须在这里（列表已就绪、切源匹配之前）注册，否则判定会回落到旧行为。
            try {
                for (int i = 0; i < all.size(); i++) {
                    java.util.List<String> one = all.get(i);
                    if (one == null || one.isEmpty()) continue;
                    // 用「剧名#线路」作 key 不影响频率统计（统计按剧聚合，见 registerShowList）
                    EpisodeNameMatcher.registerShowList(showKey, one);
                }
            } catch (Throwable ignored) {
            }
            markDateTablesBuilt(showKey);
            com.github.tvbox.osc.util.PerfTrace.end("detail.ensureDateTablesBuilt.build");
            // ★ r125 诊断：每部剧仅首帧 dump 一次，输出各线路完整集名 + 建表后 o0..o8 映射，
            //   用于定位「表空/配对错位」与补齐日志被 logcat 截断的完整列表。
            if (LOG.isDebugEnabled() && DBG_DUMPED_SHOWS.add(showKey)) {
                LOG.dbg("[DBG-BUILD] r125-diag show=" + showKey + " lists=" + all.size());
                dbgDumpDateState(showKey, all, srcKeys);
            }
        } catch (Throwable ignored) {
        }
    }

    /** ★ r125 诊断：把每条线路的完整集名按 <1800 字符分块打点，并按 o0..o8 打印日期表映射。 */
    private void dbgDumpDateState(String showKey, java.util.List<java.util.List<String>> all, java.util.List<String> srcKeys) {
        if (!LOG.isDebugEnabled()) return;
        try {
            if (all != null) {
                for (int li = 0; li < all.size(); li++) {
                    java.util.List<String> l = all.get(li);
                    if (l == null) continue;
                    String srcKey = (srcKeys != null && li < srcKeys.size()) ? srcKeys.get(li) : ("#" + li);
                    StringBuilder sb = new StringBuilder();
                    int ci = 0;
                    for (int i = 0; i < l.size(); i++) {
                        String e = l.get(i);
                        if (e == null) e = "";
                        String tok = i + ":" + e + "|";
                        if (sb.length() + tok.length() > 1800) {
                            LOG.dbg("[DBG-LIST] show=" + showKey + " src=" + srcKey + " n=" + l.size() + " chunk=" + (ci++) + " " + sb);
                            sb.setLength(0);
                        }
                        sb.append(tok);
                    }
                    if (sb.length() > 0) {
                        LOG.dbg("[DBG-LIST] show=" + showKey + " src=" + srcKey + " n=" + l.size() + " chunk=" + (ci++) + " " + sb);
                    }
                }
            }
            StringBuilder tb = new StringBuilder();
            for (int ord = 0; ord <= 8; ord++) {
                tb.append("o").append(ord)
                        .append("|U=").append(EpisodeNameMatcher.lookupDateOfOrdinal(showKey, ord, EpisodeNameMatcher.PART_UP))
                        .append("|D=").append(EpisodeNameMatcher.lookupDateOfOrdinal(showKey, ord, EpisodeNameMatcher.PART_DOWN))
                        .append("; ");
            }
            LOG.dbg("[DBG-TBLMAP] show=" + showKey + " " + tb);
        } catch (Throwable ignored) {
        }
    }

    private int findMatchingEpisodeIndex(VodInfo.VodSeries currentSeries, List<VodInfo.VodSeries> targetList) {
        // ★ r124：切源前保险——确保「期号↔日期」表已按整部剧所有线路建好（幂等，含历史跳播场景）
        ensureDateTablesBuilt();
        // ---------- 第-1.5层 r131（方案B）：区间合集条目「第1-20集」——只认完全同名 ----------
        // 实测《人世间 2024》jinyingyun / xlyun / subyun 等源：整部剧只有 4 条
        //   「第1-20集 / 第21-40集 / 第41-60集 / 第61-82集完结」，每条指向一个"整段播放页"。
        //   这类名字没有 8 位日期、也不是规范「第N集」，parse 不到任何域 ⇒ 被判「非正片（衍生）」
        //   ⇒ 下面的 nonMainSafe 按"同规范系列"比，恒 -1 ⇒ 上层误判成「目标源没有这一集」。
        //   真机后果：一次手动切源触发 36 次 loadDetail、36 次 alignNoEpisode、5 轮 newCycle 的自动连跳。
        //   ★ 方案B：不改 isMainFeatureEntry 的分类语义，只在切源入口按「完全同名」定位；
        //     找不到就 -1（宁不切、不错切），绝不进入任何位置/簇秩猜测层。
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
        // ---------- 第-1层 r117：非正片（衍生集）安全入口 ----------
        // 当前在播的是非正片时，切源锚（URL日期锚/混合锚/正片簇秩）全对它关门，只能落到
        //   按位置/簇秩/裸下标猜的层 —— 实测「第20260511期彩蛋」被猜成「20260511特别加更」错切。
        //   用户口径（原则A）：宁可不切，也绝不按位置猜非正片。故此处只做"确定同一集"匹配：
        //   命中才切，否则返回 -1（交给上层跳过该源/提示手动），绝不进入后续猜测层。
        // ★ r119 方案B：电影单片/多版本线路（集数≤4 且名字含格式词）跳过非正片安全入口，
        //   交回下面的正常定位链路；否则 "HD中字"/"HD国语" 多版本电影会被 findIndexForNonMain 恒 -1 拦死。
        boolean currentIsMovie = EpisodeNameMatcher.isMovieMain(
                currentSeries == null ? null : currentSeries.name, countSeriesEpisodes(vodInfo));
        if (currentSeries != null && !TextUtils.isEmpty(currentSeries.name)
                && targetList != null && targetList.size() > 1
                && EpisodeNameMatcher.isNonMainFeature(currentSeries.name)
                && !currentIsMovie) {
            String anchorShowName = TextUtils.isEmpty(detailFallbackAnchorTitle)
                    ? vod_name : detailFallbackAnchorTitle;
            int byNonMain = EpisodeNameMatcher.findIndexForNonMain(
                    currentSeries.name, seriesNames(targetList), anchorShowName);
            LOG.sw("[FB] nonMainSafe ep=" + currentSeries.name + (byNonMain >= 0
                    ? " -> idx=" + byNonMain + " tgt=" + targetList.get(byNonMain).name
                    : " miss -> -1"));
            return byNonMain;
        }
        // ---------- 第0.95层 r115：当前=纯期号正片(无日期)、目标含「日期(第N期)」同期正片 → 精确落位 ----------
        // 防：同序号的衍生条（直拍REACTION第N期）虽然也叫「第N期」，但名字没有 8 位日期，会被 L1 findIndex
        //   先到先得抢走。实测（歌手2026）：Clun/117150「第4期」切 baofeng/143726 被错落到 idx13=直拍REACTION第4期，
        //   应落 idx22=「20260612(第4期)」正片。
        // 门控零回归：只在「当前是纯期号正片(无日期) 且 目标确有该期『日期(第N期)』正片」时介入，其余原样放行。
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
            // 该层失败绝不影响主流程，继续走旧链路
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
            // ★ 冷启动探路：目标源是"全无名日期式"（第YYYYMMDD期，每条都不带内容词）时，
            //   本地无法区分正片与期内衍生条目，首播基准会认错、整体偏移一期。
            //   先从其它可用源把「第N期 = 某日期」建起来，再回目标源精确落位。
            //   实测（歌手2026 冷启动，每轮清空事实表）：正确 11/错 22 → 正确 30/错 3。
            //
            //   ★ 触发条件是「落点不可信」而不是「没落上」——冷启动的典型症状恰恰是
            //   **错切到了一个存在的条目**（第8期被算成第20260703期），locate 返回 >=0，
            //   所以只在 resolved < 0 时探路会完全错过这类最需要纠正的场景。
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
            //
            //   实测（披荆斩棘2026，logcat 第 3 跳）：
            //     旧源「20260815第1期上」→ 金鹰点播「预热直播第1期」 ✗
            //   该列表里「预热直播第1期」排在「第1期：初舞台（上）」之前，两者期号同为 1，
            //   模糊打分相同 ⇒ 取了先出现的衍生条目。预热直播是预热栏目，不是正片。
            //
            //   取不到正片就返回 -1（保持原集不动）：切错集用户毫无察觉，保持不动他立刻能发现。
            // ★ v99-r39：当前集【本身也是衍生栏目】时不做这个纠正。
            //   实测（披荆斩棘2026 hhzy↔jisu）：当前在播「聚乐部第2期」「宿舍日记第2期」
            //   —— 两者本身就是衍生栏目，上面却把落点「第2期一公挑战赛（上）」判成衍生
            //   再纠正过去，等于把「衍生 → 正片」当成修复，实际是切错了内容。
            //   用户本来就在看衍生内容时，保持落到目标的衍生产物才是正确的。
            // ★ v99-r42：落点是「同日期确定性命中」时不做这条纠正。
            //   真实源里「只给日期不写内容」的列表（{@code 第20260831期}）对上写了内容的
            //   列表（{@code 第20260831期加更版}）时，落点会被判成衍生、而同期号正片根本
            //   不存在 ⇒ 按原逻辑直接 -1，上层再退回按原下标就近落地 = 切错集。
            //   同日期且目标源那天只有这一条，是"那天就只发了这一集"的确定性证据。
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
            // 跨源事实记忆：本次成功落位就是一条"期号↔日期"被两侧证实的强证据。
            // 记下来，后续切到任何源都能直接查表命中，不必再依赖脆弱的周更快照推算。
            if (resolved >= 0 && resolved < targetList.size()) {
                // ★ 传入两侧列表，让事实层做"序关系守卫"——
                //   冷启动时的错切若被记成事实，会永久污染后续每一次切源。
                String learnShow = TextUtils.isEmpty(detailFallbackAnchorTitle)
                        ? vod_name : detailFallbackAnchorTitle;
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
     * 冷启动探路：把 {@code vodInfo.seriesMap} 里其它线路的集名列表收集起来交给匹配器。
     *
     * <p>注意必须传<b>完整列表</b>而不是只传探中的那一条 ——
     * {@code rankConsistent} 依赖列表的正片序列规模做序关系校验，
     * 单元素列表会让它把正确结果也判成不可信（已实测，见
     * {@link EpisodeNameMatcher#probeFactFromOtherSources} 的说明）。</p>
     */
    private int probeFromOtherSources(VodInfo.VodSeries currentSeries,
                                      List<VodInfo.VodSeries> targetList,
                                      List<String> srcNames) {
        try {
            if (srcNames == null || srcNames.isEmpty() || vodInfo == null
                    || vodInfo.seriesMap == null || vodInfo.seriesMap.isEmpty()) {
                return -1;
            }
            // 只探「期号式 → 日期式」这一方向：源侧不带期号时建不出事实，跳过
            if (EpisodeNameMatcher.leadingOrdinalOf(currentSeries.name) <= 0) {
                return -1;
            }
            List<List<String>> others = new ArrayList<>();
            for (Map.Entry<String, List<VodInfo.VodSeries>> e : vodInfo.seriesMap.entrySet()) {
                if (e.getKey() == null || e.getKey().equals(vodInfo.playFlag)) {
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
            String probeShow = TextUtils.isEmpty(detailFallbackAnchorTitle)
                    ? vod_name : detailFallbackAnchorTitle;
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
        if (playIndex < 0 && vodInfo != null && vodInfo.playIndex >= 0 && vodInfo.playIndex < playList.size()) {
            playIndex = vodInfo.playIndex;
        }
        // ★ r145：原始层栈唯一实现，DA/PF 共用；本方法只负责提供环境参数。
        return EpisodeMatchCore.resolveRaw(
                vod_name,
                detailFallbackAnchorTitle,
                currentSeries.name,
                currentSeries.url,
                playIndex,
                seriesNames(playList),
                getRankSourceList(currentSeries.name),
                targetNames,
                this::resolveByOfflineDict,
                this::tryResolveCrossDomainNow);
    }

    /**
     * 跨域同步换算：给直连一个有限的等待预算，能拿到就说，拿不到立刻放行。
     *
     * <p>之所以允许短暂阻塞：切源本身是同步决策，必须当场决定播哪一集。
     * 预算内返回的是站点权威映射，远优于"同下标"猜测；缓存命中时开销为 0。
     * 超时（无网/慢网）立即返回 -1，退回第3层兜底，用户几乎无感。</p>
     *
     * <p><b>两个方向都要处理</b>：</p>
     * <ul>
     *   <li><b>正向</b>（当前名有日期，目标源是期数式）：
     *       先按日期直接落位（覆盖日期式与 {@code 第YYYYMMDD期} 式）；
     *       不行再用日期查期数找 {@code 第N期}；最后再用日期兜一次。</li>
     *   <li><b>反向</b>（当前名是期数式、无日期，目标源是日期式）：
     *       用期数查日期，再在目标源里按日期定位。</li>
     * </ul>
     * <p>早期实现只覆盖了正向的"查期数"一步，反向（{@code 第1期上} → {@code 20260404上}）
     * 会因 {@link #extractDateFromName} 取不到日期而整条链路失效，
     * 只能退到"按位置猜"导致错配。</p>
     *
     * @return 目标源下标；未命中/超时返回 -1
     */
    private int tryResolveCrossDomainNow(String currentName, List<String> targetNames) {
        try {
            if (!EpisodeOnlineResolver.OnlineResolveConfig.isEnabled()) return -1;
            // ★ v47：主线程不做同步联网换算 —— 它是 future.get 阻塞调用（见
            //   EpisodeOnlineResolver 的 isMainThread 守卫与其类注释「查询必须在后台线程调用」）。
            //   本方法的实际调用链含 detailResult 的 LiveData 观察者（主线程），
            //   基线曾因此实测独占主线程 2528ms→7355ms（MIUI Scout WARNING→HANG）。
            //   这里**主动放弃并记下标志**，落点之后由 tryOnlineCrossDomainResolve 异步补正；
            //   顺带省掉一次「必然被底层守卫拒绝」的无效调用。
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                crossDomainSyncSkipped = true;
                return -1;
            }
            String showName = vod_name == null ? "" : vod_name.trim();
            if (TextUtils.isEmpty(showName)) return -1;

            long budget = EpisodeResolveInitializer.getCrossDomainTimeoutMs();
            // 预算为 0：不做阻塞等待，改由异步回调后置修正（见 applyOnlineResolvedIndex）
            if (budget <= 0) return -1;

            // 正向：当前名含日期 → 查期数
            final String date = extractDateFromName(currentName);
            if (!TextUtils.isEmpty(date)) {
                // ① 优先按日期直接落位：目标源若是日期式（20260404上 / 第20260404期），
                //    这一步就够了，且能保持正片/非正片口径一致。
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
                // ④ 兜底：目标源写「第YYYYMMDD期」时 parse() 判为日期域，
                //    findIndexByEpisode 会整条跳过；此处用源名自带日期再落一次。
                return EpisodeNameMatcher.findIndexByDate(date, targetNames, currentName);
            }

            // 反向：当前名是期数式（无日期）→ 查日期
            return resolveBackwardCrossDomain(showName, currentName, targetNames, budget);
        } catch (Throwable ignored) {
            // 任何异常都静默降级，绝不因匹配逻辑影响切源
            return -1;
        }
    }

    /**
     * 反向跨域换算：当前名是<b>期数式</b>（如 {@code 第1期上}，不含日期），
     * 而目标源是<b>日期式</b>（如 {@code 20260404上}）时，
     * 用"期数 → 播出日期"反查，再在目标源里按日期定位。
     *
     * <p><b>为什么必须有这条路</b>：正向换算需要 {@code currentName} 里含日期，
     * 但期数式名字没有日期，{@link #extractDateFromName} 返回空，
     * 整条联网链路直接失效，只能退到按位置猜。
     * 而两源集数往往差异很大（如旧源 36 条、新源 23 条），按比例一算就偏，
     * 用户看到"切源后跑到毫不相干的一集"。</p>
     *
     * <p><b>anchorDate 怎么取</b>：反向扫描需要一个起点日期来限定窗口。
     * 优先取<b>目标列表里第一条可识别的日期</b>——它必然是这季节目的
     * 某一期播出日，从它出发前后扫描最容易命中。</p>
     *
     * <p><b>命中后如何落位</b>：拿到日期 {@code D} 后，
     * 在目标列表里找首个日期等于 {@code D} 的条目（{@link EpisodeNameMatcher#findIndexByDate}），
     * 而不是回头再用期数匹配——因为目标源本身就没有期数。</p>
     *
     * @param showName    节目名
     * @param currentName 当前集名（期数式）
     * @param targetNames 目标源集名列表（日期式）
     * @param budget      联网等待预算（毫秒）
     * @return 目标源下标；未命中/超时返回 -1
     */
    private int resolveBackwardCrossDomain(String showName, String currentName,
                                           List<String> targetNames, long budget) {
        if (targetNames == null || targetNames.isEmpty()) return -1;
        // 当前名必须能解析出期数，否则反向无从谈起。
        // ★ 不能只看 domain == DOMAIN_ORDINAL：`第20260612期` 这类"期数式里嵌了日期"
        //   的写法会被 parse 按「日期优先」判成 DOMAIN_DATE，于是这条路径整体失效 ——
        //   而它恰恰是跨源对齐最常见的形态（实测 feifan / 360zy 侧全是这种写法）。
        //   因此这里改为用 extractOrdinal：只要名字里能解出真实期号即可，与 domain 无关。
        int curOrdinal = EpisodeNameMatcher.extractOrdinal(currentName);
        if (curOrdinal <= 0) return -1;
        // 目标列表必须是日期域主导，才是我们要处理的反向场景
        if (!EpisodeNameMatcher.isDateDominated(targetNames)) return -1;

        String anchor = EpisodeNameMatcher.firstDate(targetNames);
        if (TextUtils.isEmpty(anchor)) return -1;

        // 反向查询比正向慢（需逐天探测），给预算留出更宽裕的余量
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
            // 分段无法区分时，退回单日期（保持旧行为：优先正片口径）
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
        // 带入 currentName 保持正片/非正片口径一致：
        // 当前是正片时，不会落到同日期但实为特辑/加更的条目上（那属于错配）。
        return EpisodeNameMatcher.findIndexByDate(date, targetNames, currentName);
    }

    /**
     * 离线字典换算（<b>默认不参与链路</b>）：把"当前集的播出日期"换算成"期数"，
     * 再去目标源里找对应的"第N期"。仅跨域（日期→期数）时有意义。
     *
     * <p>保留此实现是为了兼容"确实长期无网"的部署：通过
     * {@link EpisodeResolveInitializer#setOfflineDictEnabled(boolean)} 打开后，
     * 可用本地 {@code variety_dict.json} 顶替直连。默认关闭时本方法恒返回 -1，
     * 链路顺序不受影响。</p>
     *
     * @return 目标源下标；未命中返回 -1
     */
    private int resolveByOfflineDict(String currentName, List<String> targetNames) {
        if (!EpisodeResolveInitializer.isOfflineDictEnabled()) return -1;
        if (!EpisodeDict.isReady() || TextUtils.isEmpty(currentName) || targetNames == null) return -1;
        String showName = vod_name == null ? "" : vod_name.trim();
        if (TextUtils.isEmpty(showName)) return -1;
        if (!EpisodeNameMatcher.needsCrossDomainResolve(currentName, targetNames)) return -1;
        String date = extractDateFromName(currentName);
        if (TextUtils.isEmpty(date)) return -1;
        int episode = EpisodeDict.lookup(showName, date);
        if (episode <= 0) {
            // 节目名在字典里可能有别名后缀，退一步按"日期精确命中"扫全部键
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

    /** 从任意集名中提取 8 位播出日期（YYYYMMDD），供跨域换算复用。 */
    private static String extractDateFromName(String name) {
        return EpisodeDict.extractDate(name);
    }

    /**
     * 跨域直连的<b>异步后置修正</b>入口。
     *
     * <p>适用场景：{@link #tryResolveCrossDomainNow} 的同步预算用尽（或预算被设为 0）后，
     * 仍然想让正确答案最终生效。此时先按旧源下标落地播出（保证"切源不断流"），
     * 直连结果回来后再静默改写到正确集。</p>
     *
     * <p>仅在真正跨域（日期 ↔ 第N期）时发起；同域（含前导零、多字少字）一律本地解决，不联网。</p>
     *
     * @param currentName  发起查询时"正在播的那一集"的集名（旧源写法）
     * @param targetFlag   目标线路名
     * @param landedIndex  本次切源后本地匹配落地的下标；用于回调时确认用户未再操作
     */
    /**
     * 最近一次「在线校正」实际改写的落点，格式 {@code playFlag|playIndex}。
     *
     * <p>★ v99-r40：自激循环熔断。链路是
     * {@code applyOnlineResolvedIndex → setTvPlayUrl → syncPlayingVodInfo → tryOnlineCrossDomainResolve → applyOnlineResolvedIndex}。
     * 校正落地后播放对象就是目标集，{@code syncPlayingVodInfo} 回传的 {@code landedIndex}
     * 会等于刚写进去的 {@code playIndex}，于是守卫（flag 相同 && playIndex==landedIndex）
     * 恒成立，解析结果也恒等于该下标 ⇒ 每轮都"再校正到同一集"并再次重驱播放，
     * 实测 58 秒内重放了 2608 次（约 45 次/秒），播放永远起不来。</p>
     *
     * <p>只有<b>成功改写过</b>才记账，因此不会挡掉正常解析：</p>
     * <ul>
     *   <li>解析未命中 → 不 apply → 不记账，下次照常解析；</li>
     *   <li>用户手动换集/换线路 → {@code landedIndex} 变化 → key 不同 → 照常解析。</li>
     * </ul>
     */
    private String lastOnlineAppliedKey = null;

    private void tryOnlineCrossDomainResolve(final String currentName, final String targetFlag,
                                             final List<VodInfo.VodSeries> targetList, final int landedIndex) {
        if (TextUtils.isEmpty(currentName)) return;
        if (targetList == null || targetList.size() < 2) return;
        // ★ v99-r40：这个落点已经是在线校正的结果了，再查一次只会得到同一个答案。
        if (lastOnlineAppliedKey != null && lastOnlineAppliedKey.equals(targetFlag + "|" + landedIndex)) {
            return;
        }
        if (!EpisodeOnlineResolver.OnlineResolveConfig.isEnabled()) return;
        final List<String> targetNames = seriesNames(targetList);
        // 严格门控：只有真正跨域（日期↔期数）才联网；同域（含前导零、多字少字）一律本地解决。
        if (!EpisodeNameMatcher.needsCrossDomainResolve(currentName, targetNames)) return;
        final String showName = vod_name == null ? "" : vod_name.trim();
        if (TextUtils.isEmpty(showName)) return;
        final String date = extractDateFromName(currentName);
        if (TextUtils.isEmpty(date)) return;
        final Executor executor = detailFallbackSearchExecutor != null
                ? detailFallbackSearchExecutor : searchExecutorService;
        final long scheduledAtMs = System.currentTimeMillis();
        EpisodeOnlineResolver.resolveAsync(showName, date, executor, new EpisodeOnlineResolver.Callback() {
            @Override
            public void onResult(final int episode) {
                if (episode <= 0) return; // 静默降级
                // 先按期数找（目标源为 第N期 式）；找不到再用日期兜
                // （目标源可能是 第YYYYMMDD期 式，findIndexByEpisode 会跳过）
                int idx = EpisodeNameMatcher.findIndexByEpisode(currentName, episode, targetNames);
                if (idx < 0) {
                    idx = EpisodeNameMatcher.findIndexByDate(date, targetNames, currentName);
                }
                if (idx < 0) return;
                final int resolved = idx;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        applyOnlineResolvedIndex(targetFlag, targetList, landedIndex, resolved, scheduledAtMs);
                    }
                });
            }
        });
    }

    /**
     * 在线查询命中后回主线程应用。
     *
     * <p>防串台校验：只有当播放状态仍停留在本次切源落地的位置
     * （线路 == {@code targetFlag} 且下标 == {@code landedIndex}）时才允许改写。
     * 用户若已手动切线路或选集，说明他已有新意图，本次异步结果一律丢弃。</p>
     */
    private void applyOnlineResolvedIndex(String targetFlag, List<VodInfo.VodSeries> targetList,
                                          int landedIndex, int index, long scheduledAtMs) {
        if (isFinishing()) return;
        if (vodInfo == null || targetList == null || index < 0 || index >= targetList.size()) return;
        if (!TextUtils.equals(vodInfo.playFlag, targetFlag)) return;
        if (vodInfo.playIndex != landedIndex) return;
        // ★ v99-r40：解析结果就是当前所在集 ⇒ 无需改写、更无需重驱播放。
        //   这一条直接切断自激循环（详见 lastOnlineAppliedKey 的注释）：
        //   循环态的正是 index == landedIndex == playIndex。
        if (index == vodInfo.playIndex) return;

        // ★ 迟到的结果**不再丢弃** —— 只要用户还停在本次落点上（上面两条校验），
        //   就应用并重驱。
        //
        //   为什么不再"已起播就丢弃"：切源的锚点取自**实际播放对象**
        //   （captureLivePlaybackSnapshot 用的是 previewVodInfo，不是 vodInfo），
        //   丢弃等于让"错的那一集"继续既当播放内容、又当下一次切源的锚点，
        //   错误会一路带下去。用户明确表态：只要最终落到正确的集，
        //   中间跳一下可以接受。
        //
        //   只留一条安全网：迟到过久（网络重试等异常）才放弃，
        //   避免用户已经看了很久才被突然拽走。
        if (scheduledAtMs > 0 && System.currentTimeMillis() - scheduledAtMs > BACKFILL_MAX_APPLY_DELAY_MS) {
            LOG.sw("[FB] onlineBackfill drop(stale) -> " + targetFlag + "/" + index);
            return;
        }
        final boolean wasPlaying = isPreviewPlaying();

        vodInfo.playIndex = index;
        // ★ v99-r40：记账，供 tryOnlineCrossDomainResolve 熔断同一落点的重复解析。
        lastOnlineAppliedKey = targetFlag + "|" + index;
        for (int i = 0; i < targetList.size(); i++) {
            VodInfo.VodSeries s = targetList.get(i);
            if (s != null) s.selected = (i == index);
        }
        routeSwitchSeries = targetList.get(index);
        seriesAdapter.notifyDataSetChanged();
        setTvPlayUrl(targetList.get(index).url);
        LOG.sw("[FB] onlineBackfill applied -> " + targetFlag + "/" + index
                + " name=" + targetList.get(index).name + " wasPlaying=" + wasPlaying);
        // 重驱播放，让画面真正落到修正后的那一集。
        // 已在播时会看到一次跳动 —— 这是刻意接受的代价：落到正确的集之后，
        // 播放内容与后续切源的锚点才同时变对。
        if (wasPlaying) {
            Toast.makeText(DetailActivity.this,
                    "已校正到 " + targetList.get(index).name, Toast.LENGTH_SHORT).show();
        }
        jumpToPlay();
    }

    /**
     * 预览播放器是否已经在播。
     *
     * <p>现在只用来决定「校正时要不要给用户一个 Toast 说明」——
     * 起播后再校正会有一次可见的跳动，配一句话说明就不会显得莫名其妙。
     * <b>不再用它决定要不要应用补位</b>（见 {@link #applyOnlineResolvedIndex}）。</p>
     *
     * <p>判不出时返回 true —— 宁可多弹一句说明，也不要让用户面对无解释的跳动。</p>
     */
    private boolean isPreviewPlaying() {
        try {
            if (playFragment == null) return false;
            return playFragment.getPlayer() != null && playFragment.getPlayer().isPlaying();
        } catch (Throwable th) {
            return true;
        }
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

    /**
     * 重定位最终兜底：能提取集数号时，取"集数号最接近"的条目（差值相同取靠前的），
     * 避免列表前部有"特别篇"等额外条目导致整体后移时，裸下标指向错误的集；
     * 无法提取集数号时返回 -1（r149 起），不再按原下标兜底。
     */
    /**
     * ★ v99-r43：就近落点 —— 重写为「日期锚优先，无锚不猜」。
     *
     * <p><b>旧实现的三个 bug</b>（真机日志 2026-10-24 实证）：</p>
     * <ol>
     *   <li>{@code extractOrdinal} 对日期式名字返回的就是日期本身（{@code 20260830上} → 20260830），
     *       拿它和期号（{@code 第2期} → 2）比数值距离纯属噪声 —— 实测把
     *       {@code 20260906第2期上} 配到 {@code 20260821闺女面对面上}（日期最小的那条）；</li>
     *   <li>跨域时 {@code score} 恒 0，于是走 {@code sc > bestScore} 的"取第一个同分者"，
     *       实测 {@code 第2期} 落到列表里第一个日期域条目 {@code 第20260522期}（恰好是第1期）；</li>
     *   <li>两者都不命中时退化为 {@code clamped(fallbackIndex)}，而 fallbackIndex 是<b>源侧下标</b>，
     *       跨源列表构成不同时本身就是错的。</li>
     * </ol>
     *
     * <p><b>新口径</b>（用户口径：{@code 20260808} ≡ {@code 第20260808期} ≡ {@code 20260808期}，
     * 日期即真值）：目标名带日期时，只在<b>候选也带日期</b>的集合里按日期差取唯一最近；
     * 一天多条（平手）或候选都没有日期（纯期号列表）时<b>不做任何猜测</b>，返回 -1，
     * 由上层 {@code sanitizeMainFeatureFallback} 矫正正片属性。宁可不切，不可切错。</p>
     *
     * <p><b>★ v99-r45：纯期号目标列表的兜底</b>。目标名不带日期（{@code 第2期}）而候选也全是
     * 期号式时，按「同期号 + 同分段 + 正片」找一条 —— 这正是真机日志里
     * 「{@code 第2期} 落到 {@code 第2期下}」的缺口：日期锚用不上，旧实现直接退回
     * {@code clamped(源下标)}，而源下标跨源没有意义。仍找不到就返回 -1（r149 起），
     * 由调用方拒绝该源，不再按原下标猜。</p>
     */
    private int nearestEpisodeIndex(VodInfo.VodSeries target, int fallbackIndex, List<VodInfo.VodSeries> list) {
        if (list == null || list.isEmpty()) return -1;
        if (target == null || TextUtils.isEmpty(target.name)) return -1;
        int targetDate = EpisodeNameMatcher.dateOf(target.name);
        if (targetDate > 0) {
            // ★ v99-r45：先按「同日期 + 同分段 + 正片」精确命中。
            //   实测（真机 2026-10-24）：目标源当天拆成上/下且【下排在前面】时，
            //   旧实现按日期差挑唯一最近，上/下两天都是差 0 ⇒ 平手不采纳 ⇒
            //   退回 clamped(源下标)，而源下标恰好指向「下」—— 用户看到的就是切错段。
            int targetPartN = EpisodeNameMatcher.normalizePart(EpisodeNameMatcher.extractPart(target.name));
            for (int i = 0; i < list.size(); i++) {
                VodInfo.VodSeries s = list.get(i);
                if (s == null || TextUtils.isEmpty(s.name)) continue;
                if (EpisodeNameMatcher.dateOf(s.name) != targetDate) continue;
                if (EpisodeNameMatcher.normalizePart(EpisodeNameMatcher.extractPart(s.name)) != targetPartN) continue;
                if (EpisodeNameMatcher.isNonMainEntryName(s.name)) continue;
                return i;                                  // 同日期同分段的正片 ⇒ 就是它
            }
            int bestIndex = -1, bestDiff = Integer.MAX_VALUE, tie = 0;
            for (int i = 0; i < list.size(); i++) {
                VodInfo.VodSeries s = list.get(i);
                if (s == null || TextUtils.isEmpty(s.name)) continue;
                int d = EpisodeNameMatcher.dateOf(s.name);
                if (d <= 0) continue;                       // 候选没有日期 ⇒ 无法按锚比较
                int diff = Math.abs(d - targetDate);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    bestIndex = i;
                    tie = 1;
                } else if (diff == bestDiff) {
                    tie++;
                }
            }
            // 只有"唯一最近"才采纳；同一天多条并列 ⇒ 锚不足以定案，返回 -1
            return (bestIndex >= 0 && tie == 1) ? bestIndex : -1;
        }
        // 目标名没有日期（纯期号式）：按「同期号 + 同分段 + 正片」找一条
        int targetOrd = EpisodeNameMatcher.extractOrdinal(target.name);
        int targetPart = EpisodeNameMatcher.extractPart(target.name);
        if (targetOrd > 0) {
            int samePart = -1, anyPart = -1;
            for (int i = 0; i < list.size(); i++) {
                VodInfo.VodSeries s = list.get(i);
                if (s == null || TextUtils.isEmpty(s.name)) continue;
                if (EpisodeNameMatcher.extractOrdinal(s.name) != targetOrd) continue;
                if (EpisodeNameMatcher.isNonMainEntryName(s.name)) continue;   // 衍生不参与
                if (anyPart < 0) anyPart = i;
                if (EpisodeNameMatcher.normalizePart(EpisodeNameMatcher.extractPart(s.name))
                        == EpisodeNameMatcher.normalizePart(targetPart)) {
                    samePart = i;
                    break;                                  // 同期号同分段的正片 ⇒ 就是它
                }
            }
            if (samePart >= 0) return samePart;
            // 同期号只有一条正片（目标源没拆分段）也认
            if (anyPart >= 0 && countMainOfOrdinal(list, targetOrd) == 1) return anyPart;
        }
        // 没有任何可用锚：返回 -1，交给调用方拒绝该源
        return -1;
    }

    /** 统计列表里指定期号的【正片】条目数（nearestEpisodeIndex 的唯一性判据）。 */
    private int countMainOfOrdinal(List<VodInfo.VodSeries> list, int ordinal) {
        int n = 0;
        for (VodInfo.VodSeries s : list) {
            if (s == null || TextUtils.isEmpty(s.name)) continue;
            if (EpisodeNameMatcher.extractOrdinal(s.name) != ordinal) continue;
            if (EpisodeNameMatcher.isNonMainEntryName(s.name)) continue;
            n++;
        }
        return n;
    }

    private int getEpisodeMatchScore(String currentName, int currentEpisode, String targetName) {
        // 统一委托 EpisodeNameMatcher：日期/第N期分域比较，避免 20260809期 与 第8期 无法互认
        return EpisodeNameMatcher.score(currentName, targetName);
    }

    private int extractEpisodeNumber(String name) {
        // 统一委托 EpisodeNameMatcher：日期优先识别，避免 8 位日期被当成集数号
        return EpisodeNameMatcher.extractOrdinal(name);
    }
    
    private void migratePlaybackTimeFromOldSource(String newSourceKey, String newVodId, String newFlag, int newIndex,
                                              String newSeriesName, VodInfo oldRecord,
                                              java.util.List<String> newEpNames,
                                              java.util.Map<String, PlayProgressManager.EpCoord> newEpCoords) {
    try {
        if (TextUtils.isEmpty(newSourceKey) || TextUtils.isEmpty(newVodId) || TextUtils.isEmpty(newSeriesName)) {
            LOG.sw("[FB] migrateSkip reason=emptyArg -> " + newSourceKey + "/" + newVodId
                    + " ep=" + newSeriesName + " flag=" + newFlag + " index=" + newIndex);
            return;
        }
        long newVal = PlayProgressManager.get(newSourceKey, newVodId, newFlag, newIndex, newSeriesName);
        if (oldRecord == null) {
            // ★ r218e：这里原来是**裸 return**（零日志），是「切源后从头播」的最后一处静默出口。
            //
            //   真机 1608 铁证：16:11:08 从 api_3/108350（进度 1902803ms ≈ 31分42秒）切到
            //   Clun📚在线_创享/161859，日志里既没有 `migrate` 也没有 `migrateSkip`，
            //   紧接 progressRead rec=0 ⇒ 从头播。
            //   根因：`fallbackFromValid` 分支传的就是 `oldRecord = null`
            //   （详情页没有该片历史记录时只能靠快照），于是撞上这句裸 return。
            //
            //   能走到这里说明**落点已被 positionTrusted 判为可信**，因此直接按快照坐标搬时间，
            //   不再退回按集名匹配 —— 后者会因「第01集 ↔ 第1集」这类写法差异而 miss。
            LOG.sw("[FB] migrateSkip reason=noRecord arg -> " + newSourceKey + "/" + newVodId
                    + " ep=" + newSeriesName + " fallbackFromValid=" + fallbackFromValid
                    + " fromEp=" + fallbackFromName);
            migrateProgressFromSnapshot(newSourceKey, newVodId, newFlag, newIndex, newSeriesName);
            return;
        }
        String oldFlag = oldRecord.playFlag;
        String oldSeriesName = oldRecord.playNote;
        if (TextUtils.isEmpty(oldSeriesName)) {
            try {
                List<VodInfo.VodSeries> oldList = oldRecord.seriesMap == null ? null : oldRecord.seriesMap.get(oldFlag);
                if (oldList != null && oldRecord.playIndex >= 0 && oldRecord.playIndex < oldList.size()) {
                    oldSeriesName = oldList.get(oldRecord.playIndex).name;
                }
            } catch (Throwable ignored) {
            }
        }
        if (TextUtils.isEmpty(oldSeriesName)) {
            LOG.sw("[FB] migrateSkip reason=oldEpNameEmpty old=" + oldRecord.sourceKey + "/" + oldRecord.id
                    + " flag=" + oldFlag + " index=" + oldRecord.playIndex
                    + " -> " + newSourceKey + "/" + newVodId);
            return;
        }
        // ★★ v99-r74：换片（点了另一部同名片）时**不迁移进度**。
        //   本方法假设「新旧是同一部片」（同片换源要延续进度），但换片时该前提不成立。
        //   真机实证：看《隐秘而伟大》国产版（ref=28134, 2020）→ 搜索页点韩国版
        //   （ref=29946, 2013）⇒ 国产版的 431676ms（7 分 11 秒）被搬到了韩国版上。
        //   判据用跨站稳定的字段（年份 + 导演），见 {@link FilmIdentity#isSameFilm}。
        if (detailFallbackRefVideo != null
                && !FilmIdentity.isSameFilm(detailFallbackRefVideo.year, detailFallbackRefVideo.director,
                        oldRecord.year, oldRecord.director)) {
            LOG.sw("[FB] migrateSkip reason=otherFilm"
                    + " ref=" + detailFallbackRefVideo.id + "/refYear=" + detailFallbackRefVideo.year
                    + " old=" + oldRecord.id + "/oldYear=" + oldRecord.year
                    + " => 换片，不迁移进度");
            return;
        }
        com.github.tvbox.osc.cache.PlayProgress oldRow = PlayProgressManager.getRecord(
                oldRecord.sourceKey, oldRecord.id, oldFlag, oldRecord.playIndex, oldSeriesName);
        long oldTime = oldRow == null ? 0 : oldRow.position;
        LOG.sw("[FB] migrate " + oldRecord.sourceKey + "/" + oldRecord.id + " ep=" + oldSeriesName
                + " -> " + newSourceKey + "/" + newVodId + " ep=" + newSeriesName
                + " oldTime=" + oldTime + " newVal=" + newVal);
        // ★★ v99-r75：同片 ⇒ **整片搬移**（统一到切源时的既有口径：
        //   「每部片只保留最新 10 集记录，并且都随着迁移到新源里去」）。
        //   · 旧源先裁到最新 10 集（KEEP_PROGRESS_EPISODES）—— 只搬有价值的那些
        //   · migrateByVod 逐集搬到新源（新源 save 时会自动裁到 10 集）
        //   · 已搬走的行从旧源删除 ⇒ 同一部片不再在多个源各留一份「当前集」进度
        //     （真机：同一部片 28134 的进度散在 feifancj / 730acd68 / 73b5c89a 三个源）
        PlayProgressManager.trimByVod(oldRecord.sourceKey, oldRecord.id,
                com.github.tvbox.osc.sync.HistorySyncManager.KEEP_PROGRESS_EPISODES);
        // ★★ r218d：**先把「当前在播这一集」的权威进度写进新源，再做整片搬移**。顺序是关键。
        //
        //   <p><b>真机事故（1442 日志）：45 分 42 秒的进度被 33 秒的陈旧行顶掉。</b></p>
        //   <pre>
        //     14:42:40.484  migrate ... oldTime=2742095 newVal=0        ← 新源此刻确实为空
        //     14:42:40.584  migrateVod ... moved=1 eps=1                ← 搬了 1 行，但搬的是 33540 那条
        //     14:42:40.592  migrateResult oldTime=2742095 existed=33540 wrote=0 keep=existing
        //     14:42:43.515  progressRead ... rec=33540                   ← 起播从 33 秒开始
        //   </pre>
        //
        //   <p><b>机理</b>：{@link PlayProgressManager#migrateByVod} 遍历的是旧源<b>整部片的所有行</b>
        //   （不分线路）。目标源只有一集（电影，{@code eps=1}）时，{@code toEpNames} 只有一个集名，
        //   旧源里任何一条**集名精确命中**的行都能把那个唯一坐标占满 —— 哪怕它是很旧的小值。
        //   而真正在播的那条（{@code HD中字}）因为集名认不出（{@code findIndex} 失败、
        //   且 {@code rows.size()!=1} 兜底不生效）反而 {@code toCoords.get(...)==null} 被跳过。
        //   最后 {@code migrateByVod} 末尾的 {@code deleteByVod} 把旧源<b>全部</b>行删掉
        //   ⇒ 权威值 2742095 既没搬过去、原件也没了，只剩那条陈旧 33540。</p>
        //
        //   <p><b>为什么「先写」就能解决，而且不用改任何写入语义</b>：权威行先落库后会带上
        //   最新 HLC，随后 {@code migrateByVod} 内既有的判据
        //   {@code exist != null && compareHlc(exist, row) >= 0 → continue}
        //   就会自然跳过陈旧行。不需要新增 save 变体、不碰 HLC 分配、不碰同步水位。</p>
        boolean wrotePrimary = false;
        if (oldTime > 0) {
            // ★ v99-r71：取证日志 —— 与 PlayFragment.getSavedProgress 的 progressRead 成对。
            //   两边 key 必须完全一致（源/片id/线路/集下标/集名），任何一处不一致都会导致
            //   "迁移写入了、起播读不到"⇒ 从 0 播几秒就把迁移值覆盖掉。
            LOG.sw("[FB] progressWrite key=" + newSourceKey + "/" + newVodId + "/" + newFlag
                    + "/" + newIndex + "/" + newSeriesName + " => " + oldTime);
            // ★ r187：按 HLC 新旧择优。当前播放所在旧源的记录（oldRow）刚刚保存过、
            //   时间戳最新，理应覆盖新源里任何更旧的陈旧小值（如 5733ms）。
            com.github.tvbox.osc.cache.PlayProgress nowRow = PlayProgressManager.getRecord(
                    newSourceKey, newVodId, newFlag, newIndex, newSeriesName);
            long nowVal = nowRow == null ? 0 : nowRow.position;
            if (oldRow != null && oldRow.position > 0
                    && (nowRow == null || nowRow.position <= 0
                        || PlayProgressManager.compareHlc(oldRow, nowRow) > 0)) {
                PlayProgressManager.save(newSourceKey, newVodId, newFlag, newIndex, newSeriesName, oldTime);
                wrotePrimary = true;
            }
        }
        // ★ v99-r77：坐标换算到新源（线路 + 该线路内的集下标）。
        //   旧实现沿用旧源的 flag/下标 ⇒ 搬过去的行在新源**永远读不到**
        //   （真机 2026-10-26：同片连切 4 站，migrateVod 的 moved 逐跳
        //   1→2→2→9→10，库里堆出 9 条坐标错乱的行，有效进度被 trimByVod
        //   的 10 条配额挤掉 ⇒ 表现为「切源后进度归零」）。
        int movedRows = PlayProgressManager.migrateByVod(oldRecord.sourceKey, oldRecord.id,
                newSourceKey, newVodId, newEpNames, newEpCoords);
        LOG.sw("[FB] migrateVod " + oldRecord.sourceKey + "/" + oldRecord.id
                + " -> " + newSourceKey + "/" + newVodId + " moved=" + movedRows
                + " eps=" + (newEpNames == null ? 0 : newEpNames.size()));
        if (oldTime > 0) {
            // ★ r130：迁移结果可观测——此前只有 oldTime/newVal(=迁移前新源的旧值，通常 0)，
            //   无法判断"这条进度到底写没写进新源"。配合 PlayFragment 的 [FB] progressRead
            //   即可验证"写进去了 / 起播读到了"，把"切源后进度丢失"变成可量化的指标。
            // ★ r218d：existed 改成「搬移之后」再读，反映的是最终落库值；
            //   wrote 反映的是权威行有没有写成功（不再受 migrateByVod 抢先写入的影响）。
            com.github.tvbox.osc.cache.PlayProgress afterRow = PlayProgressManager.getRecord(
                    newSourceKey, newVodId, newFlag, newIndex, newSeriesName);
            long existedAfter = afterRow == null ? 0 : afterRow.position;
            LOG.sw("[FB] migrateResult oldTime=" + oldTime
                    + " existed=" + existedAfter
                    + " wrote=" + (wrotePrimary ? oldTime : 0)
                    + " keep=" + (wrotePrimary ? "new" : "existing")
                    + " ep=" + newSeriesName);
            // ★ v99-r75：旧源这一条已复制到新源 ⇒ 删掉，避免同一部片在多个源各留一份。
            //   （打墓碑 + markDirty ⇒ 同步侧能正确知道"这条被迁走了"）
            PlayProgressManager.delete(oldRecord.sourceKey, oldRecord.id,
                    oldFlag, oldRecord.playIndex, oldSeriesName);
            // ★ 防丢：仅当新集名确实是旧集名的"同一集"时才写（同集名，或由匹配器判定同集）。
            //   名称不同且无法互认时，额外保底写一份"按旧集名"的记录——
            //   这样即便本次落点有偏差，用户回到该集仍能拿回时间，不会凭空丢记忆。
            if (!TextUtils.equals(oldSeriesName, newSeriesName)
                    && EpisodeNameMatcher.findIndex(oldSeriesName,
                        java.util.Collections.singletonList(newSeriesName)) < 0) {
                long existing = PlayProgressManager.get(newSourceKey, newVodId, newFlag, newIndex, oldSeriesName);
                if (existing <= 0) {
                    PlayProgressManager.save(newSourceKey, newVodId, newFlag, newIndex, oldSeriesName, oldTime);
                }
            }
        }
    } catch (Throwable th) {
        th.printStackTrace();
    }
}

    
    /**
     * ★ r218d：{@code positionTrusted == false} 时的<b>零猜测</b>降级迁移。
     *
     * <p><b>为什么需要它</b>：真机 1525 日志里，切到 {@code Clun📚在线_创享/161859} 时
     * {@code positionTrustedAcrossDomain} 判假，原实现整段静默跳过（一行日志都没有），
     * 紧接着 {@code progressRead rec=0} ⇒ 用户看到「切源后从头播」。
     * 这是确定的损失，比「落点可能不准」更糟。</p>
     *
     * <p><b>为什么只按集名、不做任何位置推断</b>：{@code positionTrusted=false} 恰恰说明
     * 「这两个集名跨域不可比」。此时若按下标、按序号、按最近邻去猜，就会重演历史上
     * 那些「第2期上被写成第1期下」的错配。本方法只做一件事：</p>
     * <ul>
     *   <li>拿旧源记录里<b>实际在播那一集的集名</b>（{@code oldRecord.playNote}）；</li>
     *   <li>在新源<b>当前线路</b>的集名列表里找<b>完全同名</b>的那一条；</li>
     *   <li>找到 → 把旧源该集的时间写过去；找不到 → 什么都不做（不猜）。</li>
     * </ul>
     *
     * <p>「完全同名」用 {@code TextUtils.equals}，不走 {@code EpisodeNameMatcher}：
     * 匹配器的跨域换算正是被判不可信的那个东西，这里再用它等于绕回原点。</p>
     *
     * <p>写入用 {@link PlayProgressManager#save}，因此同样受「位置没变不生成新 HLC」
     * 与 HLC 择优保护；不会覆盖新源里更新的记录。</p>
     */
    private void migrateProgressByNameOnly(String newSourceKey, String newVodId,
                                           VodInfo newVodInfo, VodInfo oldRecord) {
        try {
            if (newVodInfo == null
                    || TextUtils.isEmpty(newSourceKey) || TextUtils.isEmpty(newVodId)) {
                LOG.sw("[FB] migrateByName no-op reason=emptyArg -> " + newSourceKey + "/" + newVodId
                        + " newVodInfo=" + (newVodInfo == null ? "null" : "ok"));
                return;
            }
            // ★ r218e：锚点可以来自两处 —— 库记录，或切源前抓的实时快照。
            //   后者在 noAnchor 路径（两个守卫同时为假）是唯一的确定性锚，必须用上。
            String oldSourceKey = null;
            String oldVodId = null;
            int oldIndex = -1;
            String oldFlag = null;
            String oldSeriesName = null;
            if (oldRecord != null) {
                oldSourceKey = oldRecord.sourceKey;
                oldVodId = oldRecord.id;
                oldFlag = oldRecord.playFlag;
                oldIndex = oldRecord.playIndex;
                oldSeriesName = oldRecord.playNote;
                if (TextUtils.isEmpty(oldSeriesName)) {
                    List<VodInfo.VodSeries> oldList = oldRecord.seriesMap == null
                            ? null : oldRecord.seriesMap.get(oldFlag);
                    if (oldList != null && oldIndex >= 0 && oldIndex < oldList.size()) {
                        oldSeriesName = oldList.get(oldIndex).name;
                    }
                }
            } else if (fallbackFromValid) {
                oldSourceKey = fallbackFromSourceKey;
                oldVodId = fallbackFromVodId;
                oldFlag = fallbackFromFlag;
                oldIndex = fallbackFromIndex;
                oldSeriesName = fallbackFromName;
            }
            if (TextUtils.isEmpty(oldSourceKey) || TextUtils.isEmpty(oldVodId)
                    || TextUtils.isEmpty(oldSeriesName)) {
                LOG.sw("[FB] migrateByName no-op reason=noAnchor"
                        + " old=" + oldSourceKey + "/" + oldVodId + " ep=" + oldSeriesName
                        + " -> " + newSourceKey + "/" + newVodId);
                return;
            }
            // 只在新源「当前线路」里找完全同名的集（不跨线路、不跨域换算）
            List<VodInfo.VodSeries> newList = newVodInfo.seriesMap == null
                    ? null : newVodInfo.seriesMap.get(newVodInfo.playFlag);
            if (newList == null || newList.isEmpty()) {
                LOG.sw("[FB] migrateByName no-op reason=newListEmpty flag=" + newVodInfo.playFlag
                        + " ep=" + oldSeriesName + " -> " + newSourceKey + "/" + newVodId);
                return;
            }
            int hit = -1;
            for (int i = 0; i < newList.size(); i++) {
                VodInfo.VodSeries s = newList.get(i);
                if (s != null && TextUtils.equals(s.name, oldSeriesName)) {
                    hit = i;
                    break;
                }
            }
            if (hit < 0) {
                LOG.sw("[FB] migrateByName miss ep=" + oldSeriesName
                        + " flag=" + newVodInfo.playFlag
                        + " list=" + newList.size() + " => 不猜，保持原样");
                return;
            }
            long oldTime = PlayProgressManager.get(oldSourceKey, oldVodId,
                    oldFlag, oldIndex, oldSeriesName);
            if (oldTime <= 0) {
                LOG.sw("[FB] migrateByName no-op reason=oldZero ep=" + oldSeriesName
                        + " from=" + oldSourceKey + "/" + oldVodId + "/" + oldFlag + "/" + oldIndex);
                return;
            }
            long newVal = PlayProgressManager.get(newSourceKey, newVodId,
                    newVodInfo.playFlag, hit, oldSeriesName);
            if (newVal > 0) {
                // 新源这一集已有记录 ⇒ 交给既有 HLC 语义，不在这里做强覆盖
                LOG.sw("[FB] migrateByName skip ep=" + oldSeriesName
                        + " existed=" + newVal + " => 已有记录");
                return;
            }
            PlayProgressManager.save(newSourceKey, newVodId,
                    newVodInfo.playFlag, hit, oldSeriesName, oldTime);
            LOG.sw("[FB] migrateByName hit ep=" + oldSeriesName + " index=" + hit
                    + " -> " + newSourceKey + "/" + newVodId + " => " + oldTime);
        } catch (Throwable th) {
            th.printStackTrace();
        }
    }

    /**
     * ★ r218e：没有库记录、只有「切源前实时快照」时，按快照坐标把进度搬过去。
     *
     * <p><b>适用前提</b>：调用方已确认 {@code positionTrusted == true}（落点可信）。
     * 因此这里可以放心用快照里的 源/片/线路/下标/集名 五元组去读旧值，
     * 不必再做集名匹配 —— 那正是「第01集 ↔ 第1集」这类写法差异会 miss 的地方。</p>
     *
     * <p><b>安全边界</b>（对齐既有语义，不新增强覆盖）：</p>
     * <ul>
     *   <li>快照无效 / 旧值为 0 ⇒ 什么都不做，只打日志；</li>
     *   <li>新源该集已有记录 ⇒ 交给既有 HLC 语义，不覆盖；</li>
     *   <li>写入走 {@link PlayProgressManager#save}，同样受「位置不变不生成新 HLC」保护。</li>
     * </ul>
     */
    private void migrateProgressFromSnapshot(String newSourceKey, String newVodId,
                                             String newFlag, int newIndex, String newSeriesName) {
        try {
            if (!fallbackFromValid) {
                LOG.sw("[FB] migrateByName no-op reason=noSnapshot -> " + newSourceKey + "/" + newVodId);
                return;
            }
            if (TextUtils.isEmpty(newSourceKey) || TextUtils.isEmpty(newVodId)
                    || TextUtils.isEmpty(newSeriesName)) {
                LOG.sw("[FB] migrateByName no-op reason=emptyArg -> " + newSourceKey + "/" + newVodId
                        + " ep=" + newSeriesName);
                return;
            }
            // 同源同片同集：没有"迁移"可言
            if (TextUtils.equals(fallbackFromSourceKey, newSourceKey)
                    && TextUtils.equals(fallbackFromVodId, newVodId)
                    && TextUtils.equals(fallbackFromFlag, newFlag)
                    && fallbackFromIndex == newIndex) {
                // ★ r222：这条原是静默 return，真机 2148（21:51:15 现在就出发 / 21:51:44 暗黑新娘）
                //   只看到 migrateSkip noRecord arg 却没有任何后续 ⇒ 无法判断是不是这里命中。
                //   注意判据**只比源/片/线路/下标，不比集名**：集名相同但属于不同源时必须照常迁移。
                LOG.sw("[FB] migrateByName no-op reason=sameCoord from="
                        + fallbackFromSourceKey + "/" + fallbackFromVodId + "/" + fallbackFromFlag + "/" + fallbackFromIndex
                        + " -> " + newSourceKey + "/" + newVodId + "/" + newFlag + "/" + newIndex);
                return;
            }
            long oldTime = PlayProgressManager.get(fallbackFromSourceKey, fallbackFromVodId,
                    fallbackFromFlag, fallbackFromIndex, fallbackFromName);
            if (oldTime <= 0) {
                LOG.sw("[FB] migrateByName no-op reason=oldZero ep=" + fallbackFromName
                        + " from=" + fallbackFromSourceKey + "/" + fallbackFromVodId);
                return;
            }
            long newVal = PlayProgressManager.get(newSourceKey, newVodId, newFlag, newIndex, newSeriesName);
            if (newVal > 0) {
                LOG.sw("[FB] migrateByName skip ep=" + newSeriesName
                        + " existed=" + newVal + " => 已有记录，交给 HLC 语义");
                return;
            }
            PlayProgressManager.save(newSourceKey, newVodId, newFlag, newIndex, newSeriesName, oldTime);
            LOG.sw("[FB] migrateByName hit(snapshot) from=" + fallbackFromSourceKey + "/" + fallbackFromVodId
                    + " ep=" + fallbackFromName + "(" + fallbackFromIndex + ")"
                    + " -> " + newSourceKey + "/" + newVodId + "/" + newFlag + "/" + newIndex
                    + "/" + newSeriesName + " => " + oldTime);
        } catch (Throwable th) {
            th.printStackTrace();
        }
    }

    /**
     * 同一源内跨线路迁移播放时间（如 hhyun -> hhm3u8）。
     * sourceKey/vodId 不变，仅 playFlag 变化，把旧线路对应集的时间复制到新线路对应集。
     * key 拼法必须与 PlayFragment 第 1988 行 progressKey 完全一致。
     */
    private void migratePlaybackTimeAcrossFlags(String oldFlag, int oldIndex, String oldName,
                                                String newFlag, int newIndex, String newName) {
        try {
            if (TextUtils.isEmpty(oldFlag) || TextUtils.isEmpty(newFlag)
                    || TextUtils.isEmpty(oldName) || TextUtils.isEmpty(newName)
                    || oldIndex < 0 || newIndex < 0) {
                return;
            }
            if (TextUtils.equals(oldFlag, newFlag) && oldIndex == newIndex && TextUtils.equals(oldName, newName)) {
                return;
            }
            long newVal = PlayProgressManager.get(sourceKey, vodId, newFlag, newIndex, newName);
            long t = PlayProgressManager.get(sourceKey, vodId, oldFlag, oldIndex, oldName);
            if (t > 0) {
                PlayProgressManager.save(sourceKey, vodId, newFlag, newIndex, newName, t);
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
    }
    
    private long readCachedLong(String key) {
        if (TextUtils.isEmpty(key)) {
            return 0;
        }
        Object cache = CacheManager.getCache(MD5.string2MD5(key));
        if (cache instanceof Long) {
            return (Long) cache;
        }
        if (cache instanceof String) {
            try {
                return Long.parseLong((String) cache);
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }
    
    private int remapPlayIndexFromNote(String episodeNote, int fallbackIndex) {
        if (vodInfo == null || vodInfo.seriesMap == null || vodInfo.seriesMap.isEmpty() || TextUtils.isEmpty(episodeNote)) {
            return -1;
        }
        VodInfo.VodSeries probe = new VodInfo.VodSeries();
        probe.name = episodeNote;
        String preferredFlag = vodInfo.playFlag;

        // 线路访问顺序：当前已选线路在前，其余线路在后
        List<String> flagOrder = new ArrayList<>();
        if (!TextUtils.isEmpty(preferredFlag) && vodInfo.seriesMap.containsKey(preferredFlag)) {
            flagOrder.add(preferredFlag);
        }
        for (String flag : vodInfo.seriesMap.keySet()) {
            if (!flagOrder.contains(flag)) {
                flagOrder.add(flag);
            }
        }

        String base = normalizeSeriesLabel(episodeNote);
        for (String flag : flagOrder) {
            List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(flag);
            if (list == null || list.isEmpty()) {
                continue;
            }
            // 单条目线路（电影/唯一版本）：无论叫 "正片"、"HD" 还是 "HD国语"，都定位到 0
            if (list.size() == 1) {
                vodInfo.playFlag = flag;
                return 0;
            }
            int idx = findMatchingEpisodeIndex(probe, list);
            if (idx >= 0) {
                vodInfo.playFlag = flag;
                return idx;
            }
            // 集数名/集数号都匹配不到时，用归一化标签就近匹配
            if (!TextUtils.isEmpty(base)) {
                for (int i = 0; i < list.size(); i++) {
                    VodInfo.VodSeries s = list.get(i);
                    if (s != null && base.equals(normalizeSeriesLabel(s.name))) {
                        vodInfo.playFlag = flag;
                        return i;
                    }
                }
            }
        }
        // 各线路精确匹配都失败时，按集数号就近兜底，避免调用方退回裸下标错位
        // ★ 跨域安全：episodeNote 与目标线路分属不同命名域（期数 ↔ 日期）时，
        //   比 ordinal 数值距离毫无意义（|20260411 - 2| 恒为巨值），改用 score 判等。
        {
            boolean noteIsDate = EpisodeNameMatcher.dateOf(episodeNote) > 0;
            int targetNum = extractEpisodeNumber(episodeNote);
            boolean targetHasNum = targetNum >= 0;
            int bestFlagPos = -1, bestIndex = -1, bestDiff = Integer.MAX_VALUE, bestScore = 0;
            for (int pos = 0; pos < flagOrder.size(); pos++) {
                List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(flagOrder.get(pos));
                if (list == null || list.isEmpty() || list.size() == 1) continue;
                for (int i = 0; i < list.size(); i++) {
                    VodInfo.VodSeries s = list.get(i);
                    if (s == null || TextUtils.isEmpty(s.name)) continue;
                    boolean sameDomain = (EpisodeNameMatcher.dateOf(s.name) > 0) == noteIsDate;
                    if (sameDomain && targetHasNum) {
                        int n = extractEpisodeNumber(s.name);
                        if (n < 0) continue;
                        int diff = Math.abs(n - targetNum);
                        if (diff < bestDiff) { bestDiff = diff; bestIndex = i; bestFlagPos = pos; }
                    } else {
                        int sc = EpisodeNameMatcher.score(episodeNote, s.name);
                        if (sc > bestScore) { bestScore = sc; bestIndex = i; bestFlagPos = pos; }
                    }
                }
            }
            if (bestIndex >= 0) {
                vodInfo.playFlag = flagOrder.get(bestFlagPos);
                return bestIndex;
            }
        }
        return -1;
    }

    private String normalizeSeriesLabel(String name) {
        if (TextUtils.isEmpty(name)) {
            return "";
        }
        String t = name.replaceAll("\\[.*?\\]|\\(.*?\\)|（.*?）", "").toLowerCase(Locale.ROOT);
        t = t.replaceAll("\\b(hd|hdr|uhd|4k|2160p|1080p|720p|480p|2k|bluray|remux)\\b", "")
             .replaceAll("国语|粤语|普语|原声|配音|无声|无字幕|中字|字幕|台词|高清|蓝光", "");
        t = t.replaceAll("[\\s._\\-]+", "").trim();
        // 特殊集统一归一化：跨源"特別篇/特别篇/SP/OVA/剧场版"可互认
        if (t.matches(".*(特别篇|特別篇|特别编|剧场版|劇場版|番外|ova|oad|special|sp\\d*).*")) {
            return "sp";
        }
        return t;
    }
    
    private void insertVod(String sourceKey, VodInfo vodInfo) {
        // ★ r165：切源候选在通过同集确认守卫之前，一律不写历史、不合并同名记录。
        //   被拒候选（错误合集的错位落点，如 E01.200105）若此刻落库，会把错集名写成 playNote、
        //   并经 mergeSameNameVodRecords 删掉正确源记录，使后续候选采信被污染的「同名记录」
        //   自我确认放行（1643 日志 `histWrite 5d7bbc/4933` 即为该污染写）。确认通过后才允许写。
        if (detailFallbackActive && !detailFallbackConfirmed) {
            if (LOG.isDebugEnabled()) {
                LOG.dbg("[FB] histSkip unconfirmed source=" + sourceKey
                        + " id=" + (vodInfo != null ? vodInfo.id : "null"));
            }
            return;
        }
        List<VodInfo.VodSeries> list = getPlayingSeriesList();
        if (list.isEmpty()) {
            vodInfo.playNote = "";
        } else {
            vodInfo.playNote = list.get(clampIndex(vodInfo.playIndex, list)).name;
        }
        // 切源连跳：一站一条地写历史，会挤占历史上限（把其它影片的记录顶掉），
        // 也让"最近观看"里塞满同一部片。切源本来就是同一部片换站，只保留当前这一条。
        // 旧源的播放进度会在此之前被整体迁到本源，不会因合并而丢失。
        // ★ v99-r54：切源会话内必须「先删上一跳，再写本跳」——顺序错了就全白做。
        //
        //   旧顺序（r50~r53）是 insertVodRecord() 在前、mergeSwitchHop() 在后。而
        //   insertVodRecord() 内部第一件事就是 removeSameNameVodRecords()——按片名把其它源的
        //   同名行全删掉，上一跳那一行**在这里就已经没了**。等 mergeSwitchHop() 拿着
        //   (fromSourceKey, fromVodId) 去查库，永远查不到 ⇒ 真机日志 3/3 全是 ret=0。
        //   也就是说 hopMerge 从来没真正生效过，切源收敛一直只靠"片名归一化"这一条腿，
        //   名字一旦对不上（变体写法）就漏，库里留下多源各一行 ⇒ 历史上限被同一部片占掉多格。
        //
        //   把删除提前之后：删除者是明确的「上一跳身份」（不依赖名字，不受写法变体影响），
        //   随后的 insertVodRecord() 只会再删"除上一跳之外的历史遗留同名行"。
        //   一删一插严格配对 ⇒ 切源不再让历史总数净减少。
        //
        // ★ v99-r53：身份判定必须用 (sourceKey, vodId) 这一对，不能只比 vodId。
        //   实测（真机 02:11）：暴风资源 与 api_23 其实是同一个后端，换源后 vodId 完全相同
        //   （都是 165275）。旧写法把这种跳当成"同一跳"而跳过合并，于是库里留下
        //   (暴风,165275) 与 (api_23,165275) 两条同名记录。
        if (!TextUtils.isEmpty(switchFromVodId) && !TextUtils.isEmpty(switchFromSourceKey)) {
            boolean sameSwitchHop = TextUtils.equals(switchFromSourceKey, sourceKey)
                    && TextUtils.equals(switchFromVodId, vodInfo.id);
            if (!sameSwitchHop) {
                int dbBeforeHop = RoomDataManger.countVodRecord();
                int hopMerged = RoomDataManger.mergeSwitchHop(switchFromSourceKey, switchFromVodId,
                        sourceKey, vodInfo);
                LOG.sw("[FB] hopMerge ret=" + hopMerged + " " + switchFromSourceKey + "/" + switchFromVodId
                        + " -> " + sourceKey + "/" + vodInfo.id + " db=" + dbBeforeHop
                        + "->" + RoomDataManger.countVodRecord());
            }
            switchFromSourceKey = "";       // 本跳已消费，防重复
            switchFromVodId = "";
        }
        if (detailFallbackActive) {
            int merged = RoomDataManger.mergeSameNameVodRecords(sourceKey, vodInfo);
            if (merged > 0) {
                LOG.sw("[FB] mergeSameName removed=" + merged + " keep=" + sourceKey + "/" + vodInfo.id);
            }
        }
        // ★ v99-r54 取证：每次写历史都打印库内条数演变。用户报"档位 15 却只有 14 条"，
        //   靠这一行就能区分是「本次写入净减少」还是「库里本来就这么少」，不必再靠猜。
        int dbBeforeWrite = RoomDataManger.countVodRecord();
        RoomDataManger.insertVodRecord(sourceKey, vodInfo);
        LOG.sw("[FB] histWrite " + sourceKey + "/" + vodInfo.id
                + " db=" + dbBeforeWrite + "->" + RoomDataManger.countVodRecord()
                + " tier=" + HistoryHelper.getHisNum(Hawk.get(HawkConfig.HISTORY_NUM, 0)));
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_HISTORY_REFRESH));
    }

    @Override
    protected void onDestroy() {
        cancelDetailFirstLoadWatchdog();
        resetDetailFallback();
        // r212：注销建连耗时监听（static 持有，不注销会泄漏 Activity）
        NetEventListener.clearConnectCostListener(detailConnectCostListener);
        // r211：起播保护窗是进程级单例，本页开了就必须本页关。
        //   不关的话它会继续压着「下一个详情页」的候选派发（20:40 日志白等 2.66s），
        //   且新页面因 beginStartupGuard 旧实现直接 return 而拿不到自己的窗口。
        //   放在 resetDetailFallback() 之后：那一步可能补派发，窗口先关更符合语义。
        try {
            SearchSession.getShared().cancelStartupGuard(startupGuardOwner);
        } catch (Throwable th) {
            th.printStackTrace();
        }
        // ★ v4.2.6：详情页销毁 = 这一轮播放彻底结束；没等到首帧的挂起写入直接丢弃，
        //   绝不能等到下一次起播才补写一条早已过期的历史。
        cancelPendingHistWrite();
        super.onDestroy();
        // ★ 兜底静音：详情页销毁意味着这一轮播放彻底结束（返回首页 / 退出播放页），
        //   绝不能把声音留在后台。
        //
        //   为什么需要它：正常的暂停链是 DetailActivity.onPause → PlayFragment.onPause
        //   → VideoView.pause()。但历史上有过一个残留布尔标记（exitingPreview）会在
        //   某些返回路径上让这一链断掉，表现就是「退回 TVBox 首页后仍有声音」。
        //   主链路已在 PlayFragment.onPause() 修好，这里再加一道与任何标记都无关的
        //   兜底：只要 Activity 要销毁了，就先把播放器停掉，再去 release。
        //   顺序很重要 —— 必须在 releasePlayFragment() 之前，否则 Fragment 已经
        //   被移除、mVideoView 已置空，就没有对象可停了。
        try {
            if (playFragment != null) {
                playFragment.stopPlaybackForDetach();
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        try {
            if (searchExecutorService != null) {
                searchExecutorService.shutdownNow();
                searchExecutorService = null;
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        // r189（A1）：先硬停补拉 —— 页面都要销毁了，补拉队列一条都不许再跑。
        //   必须在 cancelTag("detail") 之前：stopPrefetch 只掐自己的独立 tag。
        stopPrefetch();
        OkGo.getInstance().cancelTag("fenci");
        OkGo.getInstance().cancelTag("detail");
        OkGo.getInstance().cancelTag("quick_search");
        releasePlayFragment();
        dismissSwitchingSourceToast();
        EventBus.getDefault().unregister(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putBoolean(STATE_FULL_WINDOWS, fullWindows);
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onBackPressed() {
        if (fullWindows) {
            // r208：playFragment 可能为 null（详情未就绪就进全屏的历史态/恢复态），
            // 直接解引用会 NPE 崩溃（16:27:24 现场）。判空后安全退出全屏。
            if (playFragment != null && playFragment.onBackPressed())
                return;
            exitFullPreview();
            return;
        }
        if (mGridView != null && mGridView.hasFocus()
                && mGridViewFlag != null && mGridViewFlag.getVisibility() == View.VISIBLE) {
            try {
                if (seriesFlagFocus != null && seriesFlagFocus.isShown()
                        && seriesFlagFocus.requestFocus()) {
                    return;
                }
                if (mGridViewFlag.requestFocus()) {
                    return;
                }
            } catch (Throwable th) {
                th.printStackTrace();
            }
        }
        if(showPreview && playFragment!=null){
            try {
                playFragment.setPlayTitle(false);
                playFragment.setExitingPreview(true);
            } catch (Throwable th) {
                th.printStackTrace();
            }
        }
        super.onBackPressed();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && !fullWindows && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            startDetailFallbackFromMenu();
            return true;
        }
        if (event != null && playFragment != null && fullWindows) {
            if (playFragment.dispatchKeyEvent(event)) {
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event != null && playFragment != null && fullWindows) {
            if (playFragment.onKeyDown(keyCode,event)) {
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (event != null && playFragment != null && fullWindows) {
            if (playFragment.onKeyUp(keyCode,event)) {
                return true;
            }
        }
        return super.onKeyUp(keyCode, event);
    }

    // preview
    VodInfo previewVodInfo = null;
    boolean fullWindows = false;
    private int previewOrientation;
    private boolean previewOrientationChanged;
    ViewGroup.LayoutParams windowsPreview = null;
    ViewGroup.LayoutParams windowsFull = null;

    void toggleFullPreview() {
        setFullPreview(!fullWindows);
    }

    void enterFullPreview() {
        setFullPreview(true);
    }

    void exitFullPreview() {
        boolean needRefreshSeries = previewOrientationChanged;
        setFullPreview(false);
        previewOrientationChanged = false;
        if (needRefreshSeries) {
            refreshSeriesAfterFullPreview();
        } else {
            syncSeriesSelectionAfterFullPreview();
        }
    }

    private void refreshSeriesAfterFullPreview() {
        if (seriesAdapter == null || vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag)) return;
        if (vodInfo.seriesMap.get(vodInfo.playFlag) == null) return;
        mGridView.post(new Runnable() {
            @Override
            public void run() {
                mGridView.getRecycledViewPool().clear();
                mGridView.setAdapter(seriesAdapter);
                refreshList();
            }
        });
    }

    private void syncSeriesSelectionAfterFullPreview() {
        if (seriesAdapter == null || vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag)) return;
        List<VodInfo.VodSeries> list = vodInfo.seriesMap.get(vodInfo.playFlag);
        if (list == null || list.isEmpty()) return;
        if (vodInfo.playIndex >= list.size()) {
            vodInfo.playIndex = list.size() - 1;
        }
        setSeriesGroupOptions();
        mGridView.post(new Runnable() {
            @Override
            public void run() {
                int firstVisible = mGridView.getFirstVisiblePosition();
                int lastVisible = mGridView.getLastVisiblePosition();
                if (vodInfo.playIndex >= 0 && (vodInfo.playIndex < firstVisible || vodInfo.playIndex > lastVisible)) {
                    customSeriesScrollPos(vodInfo.playIndex);
                }
            }
        });
        mSeriesGroupView.post(new Runnable() {
            @Override
            public void run() {
                if (mSeriesGroupView.getVisibility() == View.VISIBLE) {
                    mSeriesGroupView.scrollToPosition(selectedSeriesGroupPosition);
                }
            }
        });
    }

    void setFullPreview(boolean full) {
        if (windowsPreview == null) {
            windowsPreview = llPlayerFragmentContainer.getLayoutParams();
        }
        if (windowsFull == null) {
            windowsFull = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        if (full) {
            previewOrientation = getResources().getConfiguration().orientation;
            previewOrientationChanged = false;
        }
        fullWindows = full;
        // r208：保证「全屏态 ⇒ 播放器 Fragment 已挂载」不变量。
        // 旧逻辑只在 jumpToPlay() 里懒创建 Fragment，而三个「全屏」入口
        // （llPlayerFragmentContainerBlock / tvPlay / onCreate 恢复）都只调本方法；
        // 详情未就绪时 jumpToPlay() 直接 return ⇒ fullWindows=true 但 playFragment=null，
        // 既黑屏又在返回键时 NPE（r208 崩溃主因）。
        if (fullWindows && playFragment == null && !indexOnlyDetail && !isFinishing() && !isDestroyed()) {
            ensurePlayFragment();
        }
        if (fullWindows && playFragment == null) {
            // 索引源（无播放器）或创建失败：退回预览态，绝不进入「没有播放器的假全屏」。
            fullWindows = false;
        }
        if (playFragment != null) {
            // ★ r199：全屏不再关闭自动换源（改动前是 `!fullWindows`，全屏 ⇒ 关闭）。
            //
            //   为什么必须放开：那一行是整条换源链路的总闸。allowAutoSwitchLine=false 时
            //     ① tryNextLineIfEnabled() 直接 return（自动换线失效）；
            //     ② triggerStallSwitch() 打印 "[PS] stall-switch disabled"（r153 卡顿切源失效）；
            //     ③ handleResolvePlayUrlTimeout/Failed、handleSwitchLinePlayTimeout、
            //        handleParseStallCheck 全部汇入 ① ⇒ 起播失败不再自动换线；
            //     ④ tryNextLine() 里「所有线路耗尽 → 站点兜底换源」也走不到；
            //     ⑤ startSwitchLinePlayTimeout() 因 !allowAutoSwitchLine 直接 cancelPlayTimeout()
            //        ⇒ 全屏下起播失败既不换线也没有超时兜底，用户只能黑屏卡死、手动退出全屏。
            //
            //   现在恒传 true：是否自动换线只由设置项「自动换线」(HawkConfig.AUTO_SWITCH_LINE)
            //   决定，判定在 PlayFragment.tryNextLineIfEnabled / triggerStallSwitch 内各一次
            //   （不在这里重复判，避免出现两份真相）；窗口态不再参与。
            playFragment.setAutoSwitchLineEnabled(true);
            playFragment.setPreviewMode(!fullWindows);
        }
        // 索引源恒不带播放器（见 applyThumbPreviewStyle 的海报分支），
        // 否则 setFullPreview 会把它重新摆成 VISIBLE，把海报盖住。
        llPlayerFragmentContainer.setVisibility((fullWindows || showPreview) && !indexOnlyDetail ? View.VISIBLE : View.GONE);
        llPlayerFragmentContainer.setLayoutParams(fullWindows ? windowsFull : windowsPreview);
        setPreviewRoundClip(!fullWindows && !indexOnlyDetail);
        llPlayerFragmentContainerBlock.setVisibility(!fullWindows && showPreview && !indexOnlyDetail ? View.VISIBLE : View.GONE);
        mGridView.setVisibility(fullWindows ? View.GONE : View.VISIBLE);
        mGridViewFlag.setVisibility(fullWindows ? View.GONE : View.VISIBLE);
        if (fullWindows) {
            tvSeriesGroup.setVisibility(View.GONE);
        } else {
            List<VodInfo.VodSeries> list = vodInfo == null || vodInfo.seriesMap == null || TextUtils.isEmpty(vodInfo.playFlag) ? null : vodInfo.seriesMap.get(vodInfo.playFlag);
            tvSeriesGroup.setVisibility(list != null && list.size() > 1 ? View.VISIBLE : View.GONE);
            seriesFlagAdapter.notifyDataSetChanged();
            if (showPreview) mGridView.requestFocus();
            else {
                if (playFragment != null) playFragment.pauseForHidden();
                mGridView.requestFocus();
            }
        }
        toggleSubtitleTextSize();
        // v99-r3：预览/全屏切换后量一次真实层级（仅调试模式）。
        // 「预览框里一块位置固定的黑长方形」到底是谁，看这份日志就能定性：
        //  · container 尺寸不等于 fragmentRoot / video 尺寸 ⇒ 容器没跟着变大（黑底露出）
        //  · video 尺寸不等于 container ⇒ SurfaceView 没跟着重新布局（洞/画面错位）
        dumpPreviewLayout("setFullPreview(" + full + ")");
        dumpViewTree("setFullPreview(" + full + ")");
    }

    /**
     * v99-r3 取证：把预览链路的实测尺寸 / 屏幕位置 / 可见性打进日志（仅调试模式）。
     *
     * <p>布局在 setFullPreview 返回时往往还没走完 measure/layout，所以延后 600ms 再量一次。</p>
     */
    private void dumpPreviewLayout(final String tag) {
        if (!LOG.isDebugEnabled()) {
            return;
        }
        llPlayerFragmentContainer.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    StringBuilder sb = new StringBuilder("[preview] ").append(tag);
                    sb.append(rect("container", llPlayerFragmentContainer));
                    sb.append(rect("block", llPlayerFragmentContainerBlock));
                    View fragRoot = playFragment == null ? null : playFragment.getView();
                    sb.append(rect("fragRoot", fragRoot));
                    View vv = fragRoot == null ? null : fragRoot.findViewById(R.id.mVideoView);
                    sb.append(rect("video", vv));
                    sb.append(" full=").append(fullWindows).append(" showPreview=").append(showPreview);
                    LOG.i(sb.toString());
                } catch (Throwable t) {
                    LOG.e("[preview] dump failed", t);
                }
            }
        }, 600L);
    }

    /**
     * v99-r3 取证（二）：**扫描整棵视图树**，把「可见且够大」的视图全打出来。
     *
     * <p>为什么必须扫整棵树：那块黑长方形会**盖住控制条的时间标**（用户实测），
     * 说明它的 z 序在控制条之上，是浮在上层的视图，而不是"容器背景露出来"。
     * 只 dump 已知的几个视图抓不到它 —— 只能整棵树扫。</p>
     *
     * <p>拿到日志后直接找 `宽x高` 接近 547x273、`@(0,0~20)` 的那一行，它的 id 就是答案。</p>
     */
    /** r208：viewtree dump 节流（毫秒），避免切源/布局回调高频触发时刷爆日志被 logd 丢弃。 */
    private long lastViewTreeDumpMs = 0L;

    private void dumpViewTree(final String tag) {
        if (!LOG.isDebugEnabled()) {
            return;
        }
        long nowDump = android.os.SystemClock.elapsedRealtime();
        if (nowDump - lastViewTreeDumpMs < 1000L) {
            return;
        }
        lastViewTreeDumpMs = nowDump;
        final View root = getWindow().getDecorView();
        root.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    StringBuilder sb = new StringBuilder();
                    // 第 4 个参数是"已打印条数"计数器（int[]，跨递归共享）
                    walkTree(root, sb, 0, new int[1]);
                    LOG.longI("[viewtree] " + tag, sb.toString());
                } catch (Throwable t) {
                    LOG.e("[viewtree] walk failed", t);
                }
            }
        }, 600L);
    }

    private void walkTree(View v, StringBuilder sb, int depth, int[] shown) {
        if (v == null || depth > 10 || shown[0] > 120) {
            return;
        }
        if (v.getVisibility() == View.VISIBLE && v.getWidth() >= 80 && v.getHeight() >= 80) {
            shown[0]++;
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            String id;
            try {
                id = v.getId() == View.NO_ID ? "-" : getResources().getResourceEntryName(v.getId());
            } catch (Throwable t) {
                id = "#" + v.getId();
            }
            sb.append('\n').append(v.getClass().getSimpleName()).append('#').append(id)
                    .append(' ').append(v.getWidth()).append('x').append(v.getHeight())
                    .append("@(").append(loc[0]).append(',').append(loc[1]).append(')')
                    .append(" bg=").append(bgOf(v));
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                walkTree(g.getChildAt(i), sb, depth + 1, shown);
            }
        }
    }

    /** 背景简述：ColorDrawable 给 #AARRGGBB，其余给类名（够判断是不是黑色）。 */
    private static String bgOf(View v) {
        try {
            Drawable d = v.getBackground();
            if (d == null) {
                return "null";
            }
            if (d instanceof ColorDrawable) {
                return "#" + Integer.toHexString(((ColorDrawable) d).getColor()).toUpperCase();
            }
            return d.getClass().getSimpleName();
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 视图的实测尺寸 + 屏幕坐标 + 可见性（不可见返回 ——）。 */
    private static String rect(String name, View v) {
        if (v == null) {
            return " " + name + "=null";
        }
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        String vis;
        switch (v.getVisibility()) {
            case View.VISIBLE:
                vis = "VISIBLE";
                break;
            case View.INVISIBLE:
                vis = "INVISIBLE";
                break;
            default:
                vis = "GONE";
                break;
        }
        return " " + name + "=" + v.getWidth() + "x" + v.getHeight()
                + "@(" + loc[0] + "," + loc[1] + ")" + vis;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (fullWindows && newConfig.orientation != previewOrientation) {
            previewOrientation = newConfig.orientation;
            previewOrientationChanged = true;
        }
    }

    /**
     * ★ r215：本页播放器是否「已经连上源」（在播或在缓冲）。
     *
     * <p>用于全屏点击入口的 firstReverse 分支：已有会话时只切全屏布局，
     * 不再 {@code jumpToPlay()}（那会 setData → play(false) 整轮重来 → 黑屏 loading）。</p>
     *
     * <p>没有任何播放器时返回 false，行为与 r215 之前完全一致。</p>
     */
    private boolean isPlayFragmentAlive() {
        try {
            return playFragment != null && playFragment.isPlayingNow();
        } catch (Throwable ignored) {
            return false;
        }
    }

    void ensurePlayFragment() {
        if (playFragment != null) return;
        com.github.tvbox.osc.util.PerfTrace.begin("detail.ensurePlayFragment");
        playFragment = new PlayFragment();
        getSupportFragmentManager().beginTransaction().add(R.id.previewPlayer, playFragment).commitNowAllowingStateLoss();
        playFragment.setPreviewMode(!fullWindows);
        // 方向5：把「首帧到达」事件接到搜索会话的起播保护窗上 ——
        // 首帧一出就让聚合搜索恢复派发（不等 5s 兜底）。
        playFragment.setStartupGuardListener(new PlayFragment.StartupGuardListener() {
            @Override
            public void onFirstFrame() {
                // r211：只关「本页开的」窗口（带持有者）。旧实现无条件关，
                //   于是页面 A 的首帧迟到时会把页面 B 刚开的保护窗一起关掉。
                SearchSession.getShared().endStartupGuardOnFirstFrame(startupGuardOwner);
                // ★ v99-r60：起播保护窗一关就把攒池的派发补上。
                //   scheduleDetailFallbackSearch() 在窗口期内是直接返回的，
                //   若没有人在这里补一次，任务会一直停在「该派发却没派发」的状态，
                //   直到下一次切源或结果回调才动。
                scheduleDetailFallbackSearch();
            }
        });
        com.github.tvbox.osc.util.PerfTrace.end("detail.ensurePlayFragment");
    }

    void releasePlayFragment() {
        if (playFragment == null) return;
        getSupportFragmentManager().beginTransaction().remove(playFragment).commitNowAllowingStateLoss();
        playFragment = null;
    }

    void toggleSubtitleTextSize() {
        int subtitleTextSize  = SubtitleHelper.getTextSize(this);
        if (!fullWindows) {
            subtitleTextSize *= 0.6;
        }
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_SUBTITLE_SIZE_CHANGE, subtitleTextSize));
    }

    public PlayFragment getPlayFragment() {
        return playFragment;
    }

    private void setTvPlayUrl(String url)
    {
        setTextShow(tvPlayUrl, "播放地址：", url);
    }
}
