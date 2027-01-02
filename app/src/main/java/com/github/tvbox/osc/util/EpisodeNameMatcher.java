package com.github.tvbox.osc.util;

import android.text.TextUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 剧集/期数名称匹配工具。
 *
 * <p>解决的问题：同一档综艺在不同采集源里命名不一致，例如
 * "20260809期"（按播出日期）与 "第8期"（按期数）。切源时若只用集数号比对，
 * 日期会被解析成八位数 20260809，与第 N 期的 8 完全不相等，导致匹配失败，
 * 调用方回退到裸下标定位，从而把播放进度迁移到错误的集上。</p>
 *
 * <p>策略（保守、宁缺毋滥）：
 * <ol>
 *   <li>同域精确匹配：两侧都能识别且命名域相同 → 比 ordinal；</li>
 *   <li>跨域按序对齐：一侧是日期、另一侧是第 N 期，且同域精确失败时，
 *       用"旧源下标 → 新源同下标"，并以序号单调递增做校验，避免源顺序不一致时错位；</li>
 *   <li>校验不通过一律返回 -1，交由调用方原有兜底逻辑处理，绝不无依据猜测。</li>
 * </ol>
 * </p>
 */
public final class EpisodeNameMatcher {

    /** 命名域：无法识别。 */
    public static final int DOMAIN_UNKNOWN = -1;
    /** 命名域：期/集/话 序号（第8期、第08集、8话）。 */
    public static final int DOMAIN_ORDINAL = 0;
    /** 命名域：播出日期（20260809、2026-08-09）。 */
    public static final int DOMAIN_DATE = 1;

    /** 日期：连续 8 位 YYYYMMDD，前后不能再接数字（避免截取长数字的一部分）。 */
    private static final Pattern DATE_COMPACT =
            Pattern.compile("(?<!\\d)(20\\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])(?!\\d)");

    /**
     * ★ v99-r39：日期被「第…期」包裹的写法（{@code 第20260809期}）。
     *
     * <p>部分采集源（实测 zy360）整库都是这种写法，而另一些源（dytt）写裸日期
     * {@code 20260809}。两侧日期完全相同、同处日期域，但名字字符串差异很大，
     * {@code findIndex} 的模糊打分认不出来。本 Pattern 用于把这种包裹剥掉，
     * 让两侧都能归一到「日期 + 内容残差」再做比较。</p>
     */
    private static final Pattern WRAPPED_DATE =
            Pattern.compile("第\\s*(20\\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])\\s*期?");

    /**
     * ★ r36：{@code 20260815第1期上} —— 日期与 {@code 第N期} 同时出现。
     *
     * <p><b>这两个不是两个维度，是同一件事的两种写法</b>：日期是首播日，
     * {@code 第1期} 是该期的期序，即 <b>20260815 本身就代表"这一季第 1 期"</b>
     * （周更时 20260822 = 第 2 期 = 20260815 + 7 天）。所以两种写法指向同一期，
     * 取哪一个都不会改变语义。</p>
     *
     * <p><b>但必须优先取期号</b>：日期值（20260822）只有在"首播日基准"已知时才能换算成
     * 第几期，而目标列表全是这种混合写法时基准建不起来 ⇒ 跨域层失效 ⇒ 整类【不落】。
     * 期号是直接的离散序，取它可让两侧落在同一个域（ORDINAL），无需任何换算。</p>
     */
    private static final Pattern DATE_THEN_ORD =
            Pattern.compile("(?:19|20)\\d{6}\\D{0,8}第\\s*(\\d{1,3})\\s*[期集话]");

    /**
     * ★ r137：日期被"包进期号壳"的正片混合名——{@code 第20260821期第02期公挑战赛上} /
     * {@code 20260821第2期上}。日期标记与「第N期」之间不允许出现汉字内容词
     * （{@code 20260809超前企划第1期}、{@code 20260817备战篇第1期} 仍然不算正片）。
     *
     * <p>为什么单独一条：原 {@link #isLeadingOrdinal} 走 {@code DATE_THEN_ORD} 分支时，
     * 匹配起点在 8 位数字处，左侧前缀是「第」⇒ 被判"含中文内容词"⇒ 非正片。
     * 但「第YYYYMMDD期」本身是日期编号的写法，不是内容词。</p>
     */
    private static final Pattern DATE_ORD_HYBRID_MAIN =
            Pattern.compile("^\\s*第?\\s*(?:19|20)\\d{6}\\s*期?\\s*[^\\u4e00-\\u9fa5]*\\s*第\\d{1,3}\\s*[期集话]");
    /** ★ r36：反过来——「第N期」在前、日期在后（{@code 第1期20260815上}），语义与上者相同。 */
    private static final Pattern ORD_THEN_DATE =
            Pattern.compile("第\\s*(\\d{1,3})\\s*[期集话]\\D{0,8}(?:19|20)\\d{6}");

    /**
     * ★ r239：与 {@link #DATE_ORD_HYBRID_MAIN} <b>相反方向</b>的「双编号正片名」——
     * {@code 第1集 第20261201期} / {@code 第1集 20261201}（无「期」字也要认）。
     *
     * <p><b>为什么需要</b>：《魔力歌》类源把集名写成「第N集」+ 播出日期两个编号。
     * {@link #parse} 会先把「第1集」认成 ORDINAL 域，随后 {@link #isLeadingOrdinal}
     * 走 {@link #ORD_THEN_DATE} 分支，匹配起点左侧是「第」字 ⇒ {@code leadingPrefixOk}
     * 见到汉字即否决 ⇒ 判成【非正片】。后果同 r137：{@code DetailActivity} 的
     * nonMainSafe 层抢先拦截 ⇒ {@code findIndexForNonMain} 恒 -1 ⇒ 切源显示"匹配不到"，
     * 而实际 {@code score=80} 本可命中。</p>
     *
     * <p><b>口径</b>：「第N集/期」与「第YYYYMMDD期 / YYYYMMDD」都是<b>编号</b>而非内容词；
     * 两者之间只允许空格/标点（不允许汉字，避免把「第1集 精彩回顾」放进来）。
     * 名字必须以「第N集/期」<b>开头</b>，且日期之后只能是分段/空白/标点。</p>
     *
     * <p><b>不放行</b>：{@code 超前营业第2期}、{@code 20260809超前企划第1期}、
     * {@code 第1集 精彩回顾} —— 这些仍判衍生。</p>
     */
    private static final Pattern ORD_DATE_DUAL_MAIN =
            Pattern.compile("^\\s*第\\s*\\d{1,3}\\s*[期集话]"
                    + "[\\s:：·\\-_/\\\\|,，、()（）\\[\\]【】]*"
                    + "(?:第\\s*)?(?:19|20)\\d{6}\\s*期?"
                    // ★ r239 补充：日期之后**允许再跟一个「第N期/集」**——这是三重编号写法，
                    //   实测《披荆斩棘2026》真机（1536 日志）：
                    //     「第 120 集 20260816第1期初舞台下」
                    //       = 总集号120 + 播出日期 20260816 + 节目期号 第1期 + 内容标题 初舞台 + 分段 下
                    //   旧写法在此只吃到日期，剩余「第1期初舞台下」含汉字 ⇒ residueClean 否决
                    //   ⇒ 判成衍生 ⇒ 切源 alignNoEpisode（而 score=80 本可命中）。
                    //   注意：仍要求第N期/集之后**不得含栏目词**（由 dualNumberingResidueClean
                    //   与 NON_MAIN_FEATURE 双重把关），所以
                    //   「第 132 集 20260325成长记录第2期」这种"日期+栏目名+期号"仍判衍生。
                    + "(?:\\s*第\\s*\\d{1,3}\\s*[期集话])?");

    /**
     * ★ v99-r41：与 {@link #DATE_THEN_ORD} 同形，但额外捕获「日期与期号之间的中段」。
     *
     * <p>用途：区分 {@code 20260906第2期上}（中段为空 ⇒ 正片）与
     * {@code 20260902大放送第1期} / {@code 20260829企划第2期}（中段是中文内容词 ⇒ 衍生栏目）。</p>
     *
     * <p>不改动 {@link #DATE_THEN_ORD} 本身：它的 group(1) 被 {@link #parse} 当作期号使用，
     * 插入捕获组会让所有取 group(1) 的地方错位。</p>
     */
    private static final Pattern DATE_THEN_ORD_MID =
            Pattern.compile("(?:19|20)\\d{6}(\\D{0,8}?)第\\s*(\\d{1,3})\\s*[期集话]");

    /** ★ v99-r41：{@link #ORD_THEN_DATE} 的中段版（期号在前、日期在后）。 */
    private static final Pattern ORD_THEN_DATE_MID =
            Pattern.compile("第\\s*(\\d{1,3})\\s*[期集话](\\D{0,8}?)(?:19|20)\\d{6}");

    /** 日期：带分隔符 2026-08-09 / 2026.08.09 / 2026_08_09。 */
    private static final Pattern DATE_SEPARATED =
            Pattern.compile("(?<!\\d)(20\\d{2})[-._/](0?[1-9]|1[0-2])[-._/](0?[1-9]|[12]\\d|3[01])(?!\\d)");

    /** 期数/集数：可选的"第"，阿拉伯数字，后接 期/集/话/話。 */
    private static final Pattern ORDINAL_ARABIC =
            Pattern.compile("(?<!\\d)(?:第\\s*)?(\\d{1,4})\\s*(?:期|集|话|話)");

    /** 期数/集数：中文数字 + 期/集/话（第八期、第十二期）。 */
    private static final Pattern ORDINAL_CHINESE =
            Pattern.compile("(?:第\\s*)?([零一二三四五六七八九十百]{1,4})\\s*(?:期|集|话|話)");

    /**
     * 8 位纯数字（日期语义守卫）：形如 {@code 20260411}，无论有无"第"/"期"包裹。
     *
     * <p><b>为什么需要它</b>：综艺/日更节目普遍用播出日期当集名，写法多达三种——
     * {@code 第20260411期}、{@code 第20260411}、{@code 20260411期}。
     * 它们的数字部分都是 <b>8 位</b>，语义是<b>日期</b>而非期数：</p>
     * <ul>
     *   <li>当真·期数处理会撞上 {@link ORDINAL_ARABIC} 的 {@code \d{1,4}}，
     *       被截成 {@code 0404}/{@code 0411} 这类伪期数，与真实"第4期""第11期"错配；</li>
     *   <li>即便侥幸没截断，8 位数值（约两千万）与真实期数（1~几百）量纲完全不同，
     *       {@code score} 永远比不中，导致切源时匹配失败。</li>
     * </ul>
     *
     * <p><b>与 {@link #DATE_COMPACT} 的分工</b>：{@code DATE_COMPACT} 只认<b>合法</b>日期
     * （月份 01-12、日 01-31）。但站点偶有脏数据（如 {@code 第20261399期}，月份 13 非法），
     * 这种 8 位数<b>仍然不该当期数</b>——把它当"第1399期"同样会错配。
     * 因此本守卫只要"8 位连续数字"，不校验日期合法性，作为兜底拦在期数解析之前。</p>
     *
     * <p>注意：必须带 {@code (?<!\d)…(?!\d)} 边界，避免从更长的数字串中截取。</p>
     */
    private static final Pattern EIGHT_DIGITS =
            Pattern.compile("(?<!\\d)(\\d{8})(?!\\d)");

    /**
     * ★ r103：6 位「YYMMDD」紧凑日期（年份只写后两位）。
     *
     * <p>现实语料里同一期综艺，有的源写 8 位（{@code 20100711期}），有的源只写 6 位
     * （{@code 100711期} / {@code 100711}）。旧实现所有日期正则都以 {@code 20\d{2}}
     * 限定为「8 位」，6 位一律落 {@link #DOMAIN_UNKNOWN}，于是同一集在两源间无法对齐
     * （切源匹配失败）。本 Pattern 用于兜住这一形态。</p>
     *
     * <p><b>只按"6 位数字"捕捉，是否采纳为日期由 {@link #sixDigitDateOrdinal}
     * 二次判定</b>：必须"紧随 期/集/话"或"整名去非数字后恰为这 6 位"，否则不认
     * （避免把编号、清晰度等任意 6 位数字误判成日期）。</p>
     */
    private static final Pattern SIX_DIGIT_DATE =
            Pattern.compile("(?<!\\d)(\\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])(?!\\d)");

    /**
     * ★ r164：E 序号前缀 + 日期 的写法——{@code E05.200202} / {@code E714.20240714}。
     *
     * <p>部分采集源把每集写成 {@code E{序号}.{日期}}（实测 id=4933 的量子源：
     * {@code E01.200105$…}、{@code E05.200202$…}）。旧实现里 6 位日期（{@code 200202}）
     * 只有「紧随 期/集/话」或「整名去非数字后恰为这 6 位」才被采纳为日期，而这种前缀形态
     * 两者都不满足 ⇒ {@link #dateOf} 返回 -1 ⇒ {@link #isSameEpisodeStrict} 在「一侧有日期、
     * 另一侧日期不可解析」时放行 ⇒ 切换源时误把 {@code E05.200202}（2020-02-02）当成
     * 「同一集」而放行，实际播错集。本 Pattern 把 {@code E{序号}.{日期}} 里的日期部分取出，
     * 6 位按 YYMMDD、8 位按 YYYYMMDD 解析（与 {@link #sixDigitDateOrdinal} 世纪口径一致）。</p>
     */
    private static final Pattern EP_PREFIXED_DATE =
            Pattern.compile("(?i)(?<![A-Za-z0-9])E\\s*\\d{1,4}\\s*[.\\-_/]\\s*(\\d{6,8})(?!\\d)");

    /**
     * 分集段（上/中/下），出现在名称<b>末尾</b>。
     *
     * <p>为什么必须在"去括号"之前提取：站点会把分集写在括号里
     * （{@code 20260910（中）}），若先剥括号就会丢失分集信息，导致同一天的
     * 上/中/下三段被当成同一集。</p>
     *
     * <p>允许的形式：{@code 上/中/下}、{@code 上集/中集/下集}、{@code 上部/中部/下部}、
     * {@code 一/二/三}，可选包裹中文或英文括号，可有可无前导"第"。</p>
     */
    private static final Pattern PART_TAIL = Pattern.compile(
            "(?:第\\s*)?[（(]?\\s*(上集|中集|下集|上部|中部|下部|上|中|下|一|二|三)\\s*[）)]?\\s*$");

    /**
     * 分段紧跟「第N期」时优先取用 —— 覆盖"带副标题"的正片。
     *
     * <p>真实 case（《脱口秀大会》360资源源）：
     * {@code 第10期下：冠军诞生！大张伟王勉再合作}。
     * {@link #PART_TAIL} 锚在字符串<b>末尾</b>，这类条目末尾是副标题 → 抓不到分段，
     * 于是「第10期下」与「第10期上」在 score 里<b>同为 80 分</b>，
     * 纯靠下标顺序决胜 → <b>静默切到"上"</b>。实测 42 个带副标题条目里 20 个分段识别错误。</p>
     *
     * <p>负向前瞻 {@code (?![0-9A-Za-z\u4e00-\u9fff])} 保证不会把「第10期上下」这类误切。</p>
     */
    private static final Pattern PART_AFTER_ORD = Pattern.compile(
            "第\\s*\\d+\\s*期?\\s*[（(]?\\s*"
                    + "(上集|中集|下集|上部|中部|下部|上|中|下|一|二|三)\\s*[）)]?"
                    + "(?![0-9A-Za-z\\u4e00-\\u9fff])");

    /**
     * 非正片标记词：这些词说明该条目是"花絮/回顾"类衍生内容，
     * <b>不是当期正片</b>。用于避免"重温经典2"这类伪期数与"第2期"撞分。
     *
     * <p><b>为什么需要它</b>：{@code 重温经典2} 结尾的 {@code 2} 会被
     * {@link #ORDINAL_ARABIC} 解析成序数 2，于是
     * {@code score("第2期", "重温经典2")} 与 {@code score("第2期", "第2期上")}
     * 同为 80 分，{@link #findIndex} 取先出现的下标 → 错配到"重温经典2"。</p>
     *
     * <p>识别到的条目统一降权 {@link #NON_MAIN_PENALTY}，保证正片（80/100）
     * 永远压过非正片。</p>
     */
    /**
     * 非正片词表（用于 {@link #isNonMainFeature} 判定与"同词"前缀提取）。
     */
    /**
     * 非正片标记词表。
     *
     * <p><b>全部按「词根」匹配，允许前后有其它字</b>（间隔匹配）：
     * {@code 第20260814期一公观演区}、{@code 20260821一公观演区上}、{@code 观演区}
     * 都能命中 {@code 观演区}。词根化后可覆盖「舞台纯享 / 初舞台观演区 / 二公观演区」
     * 等各种包裹形式，不必逐个枚举组合（组合形式实测有 48 种）。</p>
     *
     * <p><b>入表判据</b>：该词在<b>全部 10 个真实源</b>（歌手2026 四源、披荆斩棘四源、
     * 我家那闺女两源）里都只出现在衍生条目中，从未出现在正片上。
     * 用户 2026-10 确认「观演区 / 预热直播 / 直拍机位 / 特别企划」四词均为衍生；
     * 「初舞台」是中性词（可能是正片板块名）故<b>不入表</b>，
     * 但「初舞台观演区」由「观演区」命中。</p>
     */
    /**
     * ★ v99-r45：「日期-序号」形态的尾缀（{@code 20260703-01} / {@code 2026-07-03 1}）。
     * 用于在日期锚判据里排除这种不可靠对应，见 {@link #score}。
     */
    private static final Pattern DATE_INDEX_TAIL =
            Pattern.compile("\\d{8}\\s*[-–]\\s*\\d{1,2}(?![\\d])");

    /**
     * ★ r139：「YYYYMMDD-NN」= <b>同日第 NN 集</b>。
     *
     * <p>真机《后会友期》(2026-11-01) 两个源的列表逐条同位：
     * {@code 20261022-01 / 20261022-02 / 20261022沉浸版 …} 对应
     * {@code 第20261022期第01期 / 第20261022期第02期 / 第20261022期沉浸版 …}。
     * 即 {@code -01}/{@code -02} 是当天播出的第 1、2 集，<b>不是上/下分段</b>。</p>
     *
     * <p>旧逻辑把这种名字当成"日期-序号不可靠对应"，在 {@link #score} 里整条排除出日期轴，
     * 于是只能去比 {@code epOrdinal}（20261022 vs 1）⇒ 恒 0 ⇒ findIndex=-1 ⇒ 判"该源没有这一集"。
     * 组 1 = 序号。</p>
     */
    private static final Pattern DATE_INDEX_SEQ =
            Pattern.compile("(?:19|20)\\d{6}\\s*[-_]\\s*0*(\\d{1,2})(?![\\d])");

    /**
     * ★ r139：日期被包在期号壳里、再挂一个"同日第几集"标签的写法：
     * {@code 第20261022期第02期}。
     *
     * <p>必须<b>连着日期壳</b>才算同日序号——{@code 20260906第2期上} 里的 {@code 第2期}
     * 是"本季第 2 期"，不是"当天第 2 集"，不能进同日序号（否则它与 {@code 20260906上}
     * 会被判成不同集，破坏《我家那闺女》已修好的日期锚对齐）。</p>
     */
    private static final Pattern DAY_ORDINAL_TAG =
            Pattern.compile("第\\s*(?:19|20)\\d{6}\\s*期\\s*第\\s*0*(\\d{1,2})\\s*[期集](?![\\d])");

    private static final Pattern NON_MAIN_FEATURE = Pattern.compile(
            "重温|回顾|往期|经典|花絮|预告|特辑|幕后|彩蛋|先导片|加更|纯享"
            // —— 综艺常见衍生栏目（用户 2026-10 确认）——
            + "|观演区|预热直播|直拍机位|特别企划"
            // —— 实测在所有真实源里均为纯衍生的组合词根 ——
            + "|舞台纯享|毕业特辑|端午特辑|纯享典藏"
            // ★ r45：真机 2026-10-24 又抓到一批漏网衍生词根（最大资源整库）：
            //   「20260829企划第2期」「20260902大放送第1期」「20260823看片会直播」
            //   「20260915陈瑶慢直播」「歌手后花园」「第20260829期人物篇」——
            //   它们都带期号，旧词表判不出衍生 ⇒ 与正片同分竞争，findIndex 平手取先到就切错。
            + "|企划|大放送|看片会|慢直播|后花园|人物篇"
            // ★ r123：真机《我家那闺女2026》里有「20260821闺女面对面第2期」(先导子节目) 与
            //   「闺女生活盲盒大放送第2期」等衍生，二者都带第N期编号、与正片「第2期上」撞号，
            //   而旧词表缺「面对面 / 盲盒」⇒ 被当正片 → 错切到「面对面第2期 / 0903盲盒」。
            + "|面对面|盲盒"
            // ★ r38：真实综艺样本（9881 条去重集名，抓自 5 个源站）里出现频次高、
            //   语义明确为衍生的词根：超前363 / 会员169 / 番外62 / 精编43 /
            //   未播36 / 手记36 / vlog23 / 发布会14 / 彩排6。
            //   「日记/营业/出发」频次也高但可能是正片名的一部分，暂不加入。
            + "|超前|番外|精编|未播|手记|[vV]log|发布会|彩排|会员"
            // ★ r116：真机「直拍REACTION第N期」是衍生（直拍机位/直拍/reaction 均非正片正片）。
            //   旧表只有「直拍机位」，漏了「直拍REACTION」⇒ 与正片「第N期」同序号并列 80 分抢位。
            + "|直拍|[Rr][Ee][Aa][Cc][Tt][Ii][Oo][Nn]"
            // ★ r139：真机《后会友期》里「20261022沉浸版 / 第20261023期沉浸版」是正片的
            //   另一版剪辑（同列表里与正片并列），旧词表缺「沉浸」⇒ 与正片同分抢位。
            + "|沉浸"
            // ★ r239：用户 0102 提供的《披荆斩棘2026》真实集表（111 条，日期+栏目式）实测漏网：
            //   「第20260817期备战篇」「第20260826期训练室全纪录」「第20260827期滚烫"聚"乐部」
            //   「第20260908期宿舍日记」「第20260819期突袭云小考」「第20260904期二公团秀对决上」
            //   —— 这些都会被判成正片，与真正的正片（「第20260821期第02期公挑战赛上」
            //      「第20261030期家族诞生夜」）同分抢位。
            //
            //   口径（用户确认，方案B）：只补「跨剧通用的附属栏目词」，不枚举具体节目的栏目名。
            //   这类词在任何综艺里都不会成为正片标题，因此不会因换节目而失效；
            //   而「一公挑战赛」「初舞台」「家族诞生夜」这类**该剧特有的内容标题**仍判正片。
            + "|备战篇|训练室|全纪录|宿舍日记|小考|团秀对决|见面会|观演|彩排全纪录"
            // 「聚乐部 / 滚烫"聚"乐部」：引号可能被源站替换，故用「乐部」这一稳定词根兜底
            + "|聚.乐部"
            // ★ r239：语料回归（16 部剧 2468 条）发现的「只出现 1~2 次、频率判定抓不到」
            //   但仍属跨剧通用附属栏目的词。这类词在任何综艺里都不会成为正片标题：
            //     · 唱享版（与已收录的「纯享」同质：纯演唱剪辑版）
            //     · 陪看 / 陪你看（观众反应机位，与「慢直播/观演」同族）
            //     · 桃花坞（联动番外；换了节目也可能叫别的名字，靠频率自适应即可，
            //       此处仅兜住"只出现一次"的情况）
            + "|唱享|陪看|陪你看|桃花坞"
            // ★ r239（0102《现在就出发》实测）：「261030直播回放」——回放/重播类机位。
            + "|直播回放|回放|重播");

    /**
     * ★ r119：电影单片（单文件）条目的「画质/语言/版本」标签词表。
     * 真实采集源里电影的"集名"是固定的小集合（HD中字 / BD国语 / 蓝光原盘 / 高清完整版 / 1080P中英双字…）。
     * 这些条目本身不属衍生栏目，但结构化判定"无日期也无可识别期号"会把它们误判成非正片；
     * r118 的切源守卫随后把它们送进 findIndexForNonMain（无系列词恒 -1）→ 判"该源没有该集"→
     * 整类电影无法播放。把"含格式标签、且无日期无期号"的名字认作正片即可修复。
     */
    private static final Pattern MOVIE_FORMAT_TOKEN = Pattern.compile(
            "(?i)(hd|bd|tc|ts|cam|web-?dl|webrip|hdtv|blu-?ray|remux|uhd|4k|2160p|1080p|720p|480p"
            + "|x264|x265|h264|h265|hevc|aac"
            + "|国语|粤语|英语|韩语|日语|中字|中英|双语|双字|中文字幕|英文字幕|国配|台配|中配"
            + "|简繁|简体|繁体|无删减|未删减|完整版|导演剪辑版|加长版|修复版|重制版|高清版"
            + "|蓝光|超清|高清|标清|原盘|高码率|高码|正片|全片|抢先版|抢先|抢鲜版|枪版|标准版|原声|无字幕|无字|特效中字|特效|国英|hdr|杜比|加长|数码修复|dvd)");

    /**
     * 期号必须出现在名字<b>开头</b>（允许前置"第x季"），才算"期数式正片"。
     *
     * <p><b>为什么需要它（真实 case）</b>：综艺源里衍生内容的命名常把期号写在<b>尾部</b>——
     * {@code 超前企划第1期}、{@code 超前企划第2期}、{@code 预热直播第2期}、{@code 加更版第1期}。
     * 它们会被 {@link #ORDINAL_ARABIC} 解析成"第2期"，与真正的 {@code 第2期一公挑战赛（上）}
     * 撞号；靠关键词黑名单永远列不全，而"期号是否在开头"是稳定的结构特征。</p>
     *
     * <p>实测（披荆斩棘2026，红牛源）：用户在看 {@code 20260815}（= 第1期：初舞台（上）），
     * 秩对齐算出期号 1，却在目标列表里命中了排在更前面的 {@code 超前企划第2期}
     * ——因为簇序偏了 1（源侧衍生条目未被识别），加上"第2期"被尾巴命中。</p>
     */
    /** 季号前缀（"第三季"、"第2季"），判定"期号领衔"时先剥离它。 */
    private static final Pattern SEASON_PREFIX =
            Pattern.compile("^第?\\s*[0-9一二三四五六七八九十]{1,4}\\s*季\\s*$");

    /** 是否含中日韩汉字（用于识别"期号前压着内容词"的衍生条目）。 */
    private static final Pattern HAS_CJK = Pattern.compile("[\\u4e00-\\u9fa5]");

    /**
     * 季号（{@code 第7季} / {@code 第三季} / 剥过"第…期"后剩下的 {@code 7季}）。
     *
     * <p>★ v99-r42：真实源里存在「季号 + 包裹日期」的写法（{@code 第7季第20251015期上}），
     * 季号与"是不是当期正片"毫无关系，却会在 {@link #stripMainResidue} /
     * {@link #dateResidue} 里剩成 {@code 7季} ⇒ 整条被误判成"衍生条目"，
     * 于是从同日分组里被排除，正片落点被推到相邻分段上（实测《令人心动的offer第七季》
     * {@code 20251015上} 落到 {@code 第20251015期中}）。</p>
     */
    private static final Pattern SEASON_TAG =
            Pattern.compile("第?\\s*[0-9一二三四五六七八九十]{1,4}\\s*季");

    /** 结构化正片判定用：剥离日期/分段/标点后应无残余字符，否则说明名字里带了内容词（衍生条目）。 */
    private static final Pattern MAIN_RESIDUE_JUNK = Pattern.compile(
            "[第期集话\\s:：、,，.·\\-—_（）()\\[\\]【】“”\"'’]+");

    /**
     * 方括号/圆括号（含全角）包裹的附属内容，如 {@code [HD]}、{@code (国语)}、{@code （上）}。
     * <p>提为常量：该剥离动作在 {@code parse / stripMainResidue} 等热路径里出现多次，
     * 原先每次都用 {@code String.replaceAll(字面量)}，等于每次调用重新编译一次正则。</p>
     */
    private static final Pattern BRACKET_CONTENT = Pattern.compile("\\[.*?\\]|\\(.*?\\)|（.*?）");

    /** 画质 / 编码噪声词，与集名语义无关。同样提为常量避免重复编译。 */
    private static final Pattern QUALITY_JUNK = Pattern.compile("2160p|1080p|720p|480p|4k|h26[45]|x26[45]|mp4");

    /**
     * ★ r156：独立数字段。纯序号兜底只能用「前后都不是字母/数字」的数字，
     * 避免把 {@code HDTC中字v2} 的版本号 {@code v2} 当成第 2 集。
     * 例：{@code 第2集} → 命中 {@code 2}；{@code HDTC中字v2} / {@code TC2} / {@code 20260809} → 不命中。
     */
    private static final Pattern BARE_NUMBER =
            Pattern.compile("(?<![A-Za-z0-9])([0-9]{1,4})(?![0-9])");

    /** 非正片降权分值：使非正片得分显著低于正片的 80，但又高于 0（保留兜底可匹配性）。 */
    public static final int NON_MAIN_PENALTY = 30;

    /** 分集语义值：无分集（等价于"上"）。 */
    public static final int PART_NONE = 0;
    /** 分集语义值：上（含"一"/"上集"/"上部"）。 */
    public static final int PART_UP = 1;
    /** 分集语义值：中（含"二"/"中集"/"中部"）。 */
    public static final int PART_MIDDLE = 2;
    /** 分集语义值：下（含"三"/"下集"/"下部"）。 */
    public static final int PART_DOWN = 3;

    /**
     * 语义归一：把分集值映射到"实际集序号"。
     *
     * <p><b>核心规则</b>：无分集（{@link #PART_NONE}）在语义上等同于"上"。
     * 因为站点若把一天的节目切成多段，第一段就是"上"；若只有一段，
     * 就不带后缀。因此 {@code 20260910} 与 {@code 20260910上} 是同一集。</p>
     *
     * @param part {@link #extractPart} 的返回值
     * @return 归一后的分集序号（1/2/3）；无法识别时返回 {@link #PART_NONE}
     */
    public static int normalizePart(int part) {
        return part == PART_NONE ? PART_UP : part;
    }

    /**
     * 解析结果。ordinal 为域内可比较的序号，domain 标示命名方式。
     * 日期域下 ordinal 用 YYYYMMDD 原值（保留完整信息，便于同域精确比较与单调校验）。
     *
     * <p>part 为同一日期内的分集段（上/中/下），用于区分
     * {@code 20260910上} / {@code 20260910中} / {@code 20260910下}——
     * 它们日期相同但分集不同，必须分别匹配。</p>
     */
    public static final class EpisodeKey {
        /** legacy：日期域下为 YYYYMMDD，期号域下为期序，其余为 -1。 */
        public final int ordinal;
        public final int domain;
        public final int part;
        public final String raw;

        /**
         * ★ r116 双维轴：解析出的播出日期 YYYYMMDD（无则 0）。
         * <b>与 domain 无关地独立保存</b>——所以「日期(第N期)」这类混合名会同时带上日期。
         */
        public final int date;

        /**
         * ★ r116 双维轴：解析出的期/集/话序号（无则 0）。
         * <b>与 domain 无关地独立保存</b>——所以「日期(第N期)」这类混合名会同时带上期号。
         */
        public final int epOrdinal;

        EpisodeKey(int ordinal, int domain, String raw) {
            this(ordinal, domain, PART_NONE, raw, 0, 0);
        }

        EpisodeKey(int ordinal, int domain, int part, String raw) {
            this(ordinal, domain, part, raw, 0, 0);
        }

        EpisodeKey(int ordinal, int domain, int part, String raw, int date, int epOrdinal) {
            this.ordinal = ordinal;
            this.domain = domain;
            this.part = part;
            this.raw = raw;
            this.date = date;
            this.epOrdinal = epOrdinal;
        }

        public boolean recognizable() {
            return ordinal >= 0;
        }
    }

    private EpisodeNameMatcher() {
    }

    /**
     * 仅提取分集段（上/中/下），不解析日期/期数。
     *
     * <p>独立成方法的原因：分集提取<b>必须在去括号之前</b>，
     * 而 {@link #parse} 内部会先去掉括号内容，两者顺序不能混。</p>
     *
     * @param name 剧集名
     * @return {@link #PART_NONE} / {@link #PART_UP} / {@link #PART_MIDDLE} / {@link #PART_DOWN}
     */
    public static int extractPart(String name) {
        if (TextUtils.isEmpty(name)) {
            return PART_NONE;
        }
        // 只做清晰度去噪，保留括号（分集可能写在括号里）
        String w = QUALITY_JUNK.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("").trim();
        // ★ 优先取"紧跟第N期"的分段标记，其次才看字符串末尾。
        //   顺序不能反：`第10期上：某副标题` 的末尾是副标题，PART_TAIL 抓不到。
        //
        //   ★★ v99-r41 修正：原写法对同一个 Matcher 连调两次 find() ——
        //   Matcher.find() 是"从上次匹配结束处继续找下一个"，第二次调用几乎必然返回 false，
        //   于是【所有】命中 PART_AFTER_ORD 的名字（第2期上 / 第20260906期上 / 第10期下：副标题）
        //   都被判成 PART_NONE。后果：同一天的「上/下」两段完全无法区分，
        //   切源时静默切到"上"（真机日志：20260906第2期上 → 360zy 应落第20260906期上(15)，
        //   却因上/下候选不唯一而返回 -1，再由上层兜底落到索引 0 = 8月21日闺女面对面）。
        Matcher m = PART_AFTER_ORD.matcher(w);
        if (!m.find()) {
            m = PART_TAIL.matcher(w);
            if (!m.find()) {
                return PART_NONE;
            }
        }
        return partValueOf(m.group(1));
    }

    /** 把分集字面量映射为语义值。 */
    private static int partValueOf(String s) {
        if (TextUtils.isEmpty(s)) {
            return PART_NONE;
        }
        switch (s) {
            case "上":
            case "一":
            case "上集":
            case "上部":
                return PART_UP;
            case "中":
            case "二":
            case "中集":
            case "中部":
                return PART_MIDDLE;
            case "下":
            case "三":
            case "下集":
            case "下部":
                return PART_DOWN;
            default:
                return PART_NONE;
        }
    }

    /**
     * 解析名称，返回可比较的 EpisodeKey。
     * 解析顺序：日期 → 期数(阿拉伯) → 期数(中文) → 纯序号兜底(≤4位)。
     */
    /** ★ r144：名称解析缓存。parse 是纯函数，跨线路/跨切源重复解析同一批集名，缓存可显著降 CPU。 */
    private static final java.util.concurrent.ConcurrentHashMap<String, EpisodeKey> PARSE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int PARSE_CACHE_MAX = 4096;

    public static EpisodeKey parse(String name) {
        if (TextUtils.isEmpty(name)) {
            return enrichDualAxis(parseLegacy(name), name);
        }
        EpisodeKey cached = PARSE_CACHE.get(name);
        if (cached != null) return cached;
        EpisodeKey key = enrichDualAxis(parseLegacy(name), name);
        if (PARSE_CACHE.size() >= PARSE_CACHE_MAX) evictParseCache();
        PARSE_CACHE.put(name, key);
        return key;
    }

    /**
     * ★ r163：原实现在缓存满时 {@code PARSE_CACHE.clear()} 整表清空，大列表（779 集×多源）反复解析时
     * 会周期性全清 → 命中率塌陷、CPU 抖动。改为淘汰约 1/4（ConcurrentHashMap 弱一致迭代，线程安全）。
     */
    private static void evictParseCache() {
        int target = PARSE_CACHE_MAX - (PARSE_CACHE_MAX / 4);
        java.util.Iterator<String> it = PARSE_CACHE.keySet().iterator();
        while (it.hasNext() && PARSE_CACHE.size() > target) {
            it.next();
            it.remove();
        }
    }

    /**
     * ★ r116：旧版「单域」解析逻辑（原样保留），只负责给出 legacy 的 ordinal/domain。
     * 真正的「双维轴」信息由 {@link #parse} 外面包一层 {@link #enrichDualAxis} 补齐。
     */
    private static EpisodeKey parseLegacy(String name) {
        if (TextUtils.isEmpty(name)) {
            return new EpisodeKey(-1, DOMAIN_UNKNOWN, "");
        }
        String raw = name;
        String work = name;
        // 0. 分集段必须在去括号之前提取（分集可能写作 "20260910（中）"）
        int part = extractPart(work);

        // 1. 先去噪（与旧实现一致：去掉方括号/圆括号内容、清晰度标记），保证召回率不下降
        work = BRACKET_CONTENT.matcher(work).replaceAll("");
        work = QUALITY_JUNK.matcher(work.toLowerCase(Locale.ROOT)).replaceAll("");

        // 1.5 ★ r36：日期与「第N期」同时出现 ⇒ 取期号。
        //   `20260815第1期上` 里日期就是首播日、"第1期"是同一期的另一种写法（两者同义），
        //   但日期值需换算才能得到期序，而混合命名的目标列表建不起首播基准 ⇒ 跨域失效 ⇒ 整类不落。
        //   取期号后两侧同为 ORDINAL 域，直接用离散期序匹配。matrix_v4 的 ok 从 701 → 761。
        Matcher both = DATE_THEN_ORD.matcher(work);
        if (both.find()) {
            return new EpisodeKey(Integer.parseInt(both.group(1)), DOMAIN_ORDINAL, part, raw);
        }
        both = ORD_THEN_DATE.matcher(work);
        if (both.find()) {
            return new EpisodeKey(Integer.parseInt(both.group(1)), DOMAIN_ORDINAL, part, raw);
        }

        // 2. 日期优先（必须在剥离年份之前，否则 8 位日期会被截断误判）
        Matcher compact = DATE_COMPACT.matcher(work);
        if (compact.find()) {
            return new EpisodeKey(buildDateOrdinal(compact.group(1), compact.group(2), compact.group(3)),
                    DOMAIN_DATE, part, raw);
        }
        Matcher separated = DATE_SEPARATED.matcher(work);
        if (separated.find()) {
            return new EpisodeKey(buildDateOrdinal(separated.group(1), separated.group(2), separated.group(3)),
                    DOMAIN_DATE, part, raw);
        }

        // 2.4 ★ r164：E{序号}.{日期} 形态（如 E05.200202 → 2020-02-02），
        //     必须在 8 位 / 6 位通用兜底之前判定，否则 6 位日期会被当「非日期」而落 UNKNOWN。
        int epDate = epPrefixedDateOf(work);
        if (epDate > 0) {
            return new EpisodeKey(epDate, DOMAIN_DATE, part, raw);
        }

        // 2.5 8 位纯数字守卫：{@code 第20260411期 / 第20260411 / 20260411期} 一律按日期语义。
        //     即使日期非法（月份/日越界）也不能跌进期数分支——8 位数字当期数必然错配。
        //     ordinal 原样返回该 8 位数，保持"日期域"的数值语义，供跨域换算使用。
        Matcher eight = EIGHT_DIGITS.matcher(work);
        if (eight.find()) {
            int v = parseIntSafe(eight.group(1));
            if (v > 0) {
                return new EpisodeKey(v, DOMAIN_DATE, part, raw);
            }
        }

        // 2.6 ★ r103：6 位 YYMMDD 紧凑日期（年份只写后两位，如 100711 → 2010-07-11）。
        //     必须排在期数分支之前，否则 6 位数会落 UNKNOWN（原子 bug 根因）。
        int sixDate = sixDigitDateOrdinal(work);
        if (sixDate > 0) {
            return new EpisodeKey(sixDate, DOMAIN_DATE, part, raw);
        }

        // 3. 期数/集数（阿拉伯数字），优先于纯序号兜底
        Matcher arabic = ORDINAL_ARABIC.matcher(work);
        if (arabic.find()) {
            return new EpisodeKey(parseIntSafe(arabic.group(1)), DOMAIN_ORDINAL, part, raw);
        }

        // 4. 期数/集数（中文数字）
        Matcher chinese = ORDINAL_CHINESE.matcher(work);
        if (chinese.find()) {
            int value = chineseToNumber(chinese.group(1));
            if (value >= 0) {
                return new EpisodeKey(value, DOMAIN_ORDINAL, part, raw);
            }
        }

        // 5. 纯序号兜底：只接受「独立数字段」（前后不是字母/数字），长度 ≤ 4。
        //    ★ r156：旧实现 `work.replaceAll("\\D+","")` 会把 HDTC中字v2 的版本号 v2
        //    抠成 "2" 误判成第 2 集，进而让 isMovieFormatName=false、score 轴2/轴3 全失效。
        Matcher bare = BARE_NUMBER.matcher(work);
        if (bare.find()) {
            return new EpisodeKey(parseIntSafe(bare.group(1)), DOMAIN_ORDINAL, part, raw);
        }

        return new EpisodeKey(-1, DOMAIN_UNKNOWN, part, raw);
    }

    /**
     * ★ r116 双维轴：把 legacy 单域 key 补成「日期 + 期号」两轴独立的 key。
     * <ul>
     *   <li>{@code date}：能从名字取到合法播出日期就填（YYYYMMDD），与 domain 无关；</li>
     *   <li>{@code epOrdinal}：能取到「第N期/集/话」序数就填，与 domain 无关。</li>
     * </ul>
     * 于是 {@code 20260612(第4期)}（legacy 判为 DATE/20260612）同时带 epOrdinal=4；
     * 反之 {@code 20260906第2期}（legacy 判为 ORDINAL/2）同时带 date=20260906。
     * 匹配层即可按「可用轴」比对，而不是被迫二选一。
     */
    private static EpisodeKey enrichDualAxis(EpisodeKey k, String name) {
        if (k == null) {
            return new EpisodeKey(-1, DOMAIN_UNKNOWN, PART_NONE, "", 0, 0);
        }
        int date;
        if (k.domain == DOMAIN_DATE && k.ordinal > 0) {
            date = k.ordinal;                 // 日期域：ordinal 本就是 YYYYMMDD
        } else {
            date = dateOf(name);
            if (date < 0) {
                date = 0;
            }
        }
        int ep;
        if (k.domain == DOMAIN_ORDINAL && k.ordinal > 0) {
            ep = k.ordinal;                   // 期号域：ordinal 本就是期序
        } else {
            ep = periodOrdinalFromRaw(name);
            // ★ r140：`20261022-01` 的尾部数字是「同日位置」，不是全局期号，故不再写入 epOrdinal。
            //   写进去会把 `20261029-3` 当成「第3期」错配到 `第3期上`（实测 r139 返回 0）。
            //   同日位置由 daySeqOf 与 findIndexByDate 的「同日组结构」处理。
        }
        return new EpisodeKey(k.ordinal, k.domain, k.part, k.raw, date, ep);
    }

    /**
     * ★ r116：从原始名字里取「期/集/话」序数（独立于日期）。
     * 只认带 期/集/话 后缀的（{@code 第4期}/{@code 第4集}/{@code 第4话}，含中文数字），
     * 因此 {@code 第20260612期}（8 位日期包裹）不会被误当期号（{@code \d{1,4}} 匹配不到 8 位）。
     */
    private static int periodOrdinalFromRaw(String name) {
        if (TextUtils.isEmpty(name)) {
            return 0;
        }
        Matcher arabic = ORDINAL_ARABIC.matcher(name);
        if (arabic.find()) {
            int v = parseIntSafe(arabic.group(1));
            if (v > 0) {
                return v;
            }
        }
        Matcher chinese = ORDINAL_CHINESE.matcher(name);
        if (chinese.find()) {
            int v = chineseToNumber(chinese.group(1));
            if (v > 0) {
                return v;
            }
        }
        return 0;
    }

    /**
     * 兼容旧实现的返回值语义：返回可比较的集数序号，无法识别返回 -1。
     * 注意日期域下返回 YYYYMMDD（不再是被截断的年份）。
     */
    public static int extractOrdinal(String name) {
        return parse(name).ordinal;
    }

    /**
     * 单条比对打分。
     * <ul>
     *   <li>100：忽略大小写后完全同名；</li>
     *   <li>80 ：同域且序号相同，<b>且分集语义相同</b>——即确定是同一集：
     *            {@code 第8期} ↔ {@code 第8集}、{@code 20260910} ↔ {@code 2026-09-10}、
     *            {@code 20260910中} ↔ {@code 20260910中集}（写法不同、语义相同）、
     *            {@code 20260910} ↔ {@code 20260910上}（无分集 ≡ 上）；</li>
     *   <li>0  ：序号相同但<b>分集不同</b>（{@code 20260910中} ↔ {@code 20260910上}），
     *            或跨域，或其它；</li>
     *   <li>70/60：两侧都识别不出序号时的包含式模糊匹配，保留旧行为（用于电影多版本等场景）。</li>
     * </ul>
     *
     * <p><b>分集为什么必须参与判分</b>：综艺常把一天的节目切成"上/中/下"三段，
     * 它们的日期完全相同。若只看日期，三段会得到同样的分数，
     * {@link #findIndex} 只能取第一个 —— 切源时会静默切到"上"。</p>
     *
     * <p>这里不对"分集写法是否完全一致"再做细分：{@code 中} 与 {@code 中集}
     * 经 {@link #normalizePart} 后同为 {@code PART_MIDDLE}，已足以确定是同一集，
     * 再区分写法只会引入没有实际收益的复杂度。</p>
     */
    /**
     * ★ r139：把「同一天里的第几集」归一成一个序号。
     *
     * <p>同一个播出日，不同源有三种写法，本方法让它们可比：</p>
     * <ul>
     *   <li>{@code 第20261022期第02期} → 2（显式期号标签，优先）</li>
     *   <li>{@code 20261022-02} → 2（日期尾部序号）</li>
     *   <li>{@code 20261022上} / {@code 20261022下} → 1 / 2（上/下就是当天第 1、2 集）</li>
     * </ul>
     *
     * <p>没有日期、或三种标记都没有时返回 0（无法判定，交由调用方按原逻辑处理）。</p>
     */
    private static int daySeqOf(String name) {
        if (TextUtils.isEmpty(name)) {
            return 0;
        }
        EpisodeKey key = parse(name);
        if (key.date <= 0) {
            return 0;
        }
        int seq = 0;
        Matcher m = DAY_ORDINAL_TAG.matcher(name);
        while (m.find()) {
            int v = -1;
            try {
                v = Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
                // 数字过长时 parseInt 会抛异常，按"取不到"处理
            }
            if (v > 0 && v <= 99) {
                seq = v;                     // 取最后一个标签（`第20261022期第02期` → 2）
            }
        }
        if (seq > 0) {
            return seq;
        }
        m = DATE_INDEX_SEQ.matcher(name);
        if (m.find()) {
            int v = -1;
            try {
                v = Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
                // 同上
            }
            if (v > 0) {
                return v;
            }
        }
        int part = extractPart(name);
        if (part == PART_UP) {
            return 1;
        }
        if (part == PART_DOWN) {
            return 2;
        }
        return 0;
    }

    public static int score(String currentName, String targetName) {
        if (TextUtils.isEmpty(currentName) || TextUtils.isEmpty(targetName)) {
            return 0;
        }
        if (targetName.equalsIgnoreCase(currentName)) {
            return 100;
        }
        // ★ r116 双维轴模型：
        //   一条集名可同时携带【播出日期】与【期/集序号】两轴信息（如「20260612(第4期)」）。
        //   匹配时按“两侧都可用的轴”比对，而不是把它硬塞进某一个域：
        //     1) 两侧都有日期 ⇒ 日期为准（日期不同即不同集，再比分段/正片口径）；
        //     2) 否则两侧都有期号 ⇒ 比期号（覆盖“日期(第N期)”这类混合名 ↔ 纯期号）；
        //     3) 两侧都无可识别轴 ⇒ 退回包含式模糊（旧行为）。
        EpisodeKey cur = parse(currentName);
        EpisodeKey tgt = parse(targetName);
        final boolean curHasDate = cur.date > 0;
        final boolean tgtHasDate = tgt.date > 0;

        // ── 轴 1：日期轴（两侧都有可用播出日期）──
        if (curHasDate && tgtHasDate) {
            if (cur.date != tgt.date) {
                return 0;
            }
            // ★ r139：同一天可能播多集（`20261022-01` / `20261022-02`，
            //   对应 `第20261022期第01期` / `第20261022期第02期`）。
            //   两侧都能判出"当天第几集"且不一致 ⇒ 不是同一集。
            //   旧逻辑对 `日期-序号` 名字整条跳过日期轴（视为不可靠对应），
            //   结果落到期号轴比 epOrdinal(20261022 vs 1) ⇒ 恒 0 ⇒ 永远判"没有这一集"。
            int curDaySeq = daySeqOf(currentName);
            int tgtDaySeq = daySeqOf(targetName);
            final boolean bothDaySeq = curDaySeq > 0 && tgtDaySeq > 0;
            // ★ r139 安全阀：一侧能判出"当天第 N 集"、另一侧算不出（0=裸日期/无序号）时，
            //   只有 N==1 才允许对到那条"整集/当天唯一一条"。N>=2 说明当天前面还有第 1 集，
            //   裸日期不能顶替，否则会把「当天第 2 集」误配成「当天整集」。
            if (!bothDaySeq) {
                if (curDaySeq > 1 && tgtDaySeq == 0) {
                    return 0;
                }
                if (tgtDaySeq > 1 && curDaySeq == 0) {
                    return 0;
                }
            }
            if (bothDaySeq && curDaySeq != tgtDaySeq) {
                return 0;
            }
            // 能判出"同日第几集"时，序号本身已包含 上/下 语义（上=1、下=2），
            // 不再重复比 part —— 否则 `20261022-02`(part=NONE) 对 `…期下`(part=DOWN) 会被判不同集。
            if (!bothDaySeq
                    && normalizePart(extractPart(currentName)) != normalizePart(extractPart(targetName))) {
                return 0;
            }
            if (isNonMainFeature(currentName) != isNonMainFeature(targetName)) {
                return 0;
            }
            if (isNonMainFeature(currentName)) {
                // ★ r117：非正片 vs 非正片、但规范系列不同 → 0（不再给 30 弱匹配）。
                //   30 会把「彩蛋」和「特别加更」这类完全不同的衍生系列当成弱候选，
                //   findIndex 接受 score>0 就会切错。用户口径：不同系列一律不同集。
                return sameNonMainSeries(currentName, targetName) ? 80 : 0;
            }
            return 80;
        }
        // ── 轴 2：序号轴（两侧都有期/集序号）──
        if (cur.epOrdinal > 0 && tgt.epOrdinal > 0) {
            // ★ r239：双编号名（{@code 第 143 集 20260320(第2期上)}）的 epOrdinal 是「第143集」，
            //   而目标源写的是「第2期上」—— 143 vs 2 直接判 0，导致「只按日期能切、
            //   按节目期号切不了」。用户 0102 明确要求：日期和括号里的期号**都要能切到**。
            //   这里把括号内/名内的「第N期」也取出来作为**候选期号**，任一相同即算同一集。
            int curAlt = secondaryOrdinalOf(currentName, cur.epOrdinal);
            int tgtAlt = secondaryOrdinalOf(targetName, tgt.epOrdinal);
            boolean ordSame = cur.epOrdinal == tgt.epOrdinal;
            if (!ordSame && curAlt > 0 && curAlt == tgt.epOrdinal) ordSame = true;
            if (!ordSame && tgtAlt > 0 && tgtAlt == cur.epOrdinal) ordSame = true;
            if (!ordSame && curAlt > 0 && curAlt == tgtAlt) ordSame = true;
            if (!ordSame) {
                return 0;
            }
            if (normalizePart(cur.part) != normalizePart(tgt.part)) {
                return 0;
            }
            boolean cn = isNonMainFeature(currentName);
            boolean tn = isNonMainFeature(targetName);
            if (cn != tn) {
                // ★ r123 统一门槛：正片 ↔ 衍生 属不同系列，一律不配（不再 30 分弱匹配）。
                //   否则「第2期上」(正片) 在目标源只余「闺女面对面第2期/盲盒第2期」(衍生) 时
                //   会被 30 分接受 → 错切到衍生条目。用户口径：有衍生词的集不与无衍生词的集匹配。
                return 0;
            }
            if (cn) {
                // ★ r117：非正片 vs 非正片、规范系列不同 → 0（理由同轴 1）。
                //   轴 2 里 cn!=tn（正↔副）仍返回 NON_MAIN_PENALTY（见上），由主集守卫处理。
                return sameNonMainSeries(currentName, targetName) ? 80 : 0;
            }
            return 80;
        }
        // ── 轴 3：两侧都无法识别序号/日期 ⇒ 包含式模糊（旧行为）──
        if (cur.domain == DOMAIN_UNKNOWN && tgt.domain == DOMAIN_UNKNOWN) {
            String currentLower = currentName.toLowerCase(Locale.ROOT);
            String targetLower = targetName.toLowerCase(Locale.ROOT);
            if (currentName.length() >= 2 && targetLower.contains(currentLower)) {
                return 70;
            }
            if (targetName.length() >= 2 && currentLower.contains(targetLower)) {
                return 60;
            }
        }
        // 跨域/一侧不可识别：单条不判定，交由列表级对齐处理
        return 0;
    }

    /**
     * ★ r239：取「次期号」—— 名字里**除主期号外**的另一个 1~3 位「第N期/集/话」序号。
     *
     * <p>双编号名（{@code 第 143 集 20260320(第2期上)}）里，{@link #parse} 取到的是最靠前的
     * 「第143集」；而节目本身的期号是括号里的「第2期」。切到只写「第2期上」的源时，
     * 必须能按这个次期号对齐，否则「只按日期能切、按期号切不了」。</p>
     *
     * @param name 待解析的名字
     * @param primary 主期号（会被排除，避免重复）
     * @return 次期号；没有第二个则返回 -1
     */
    private static int secondaryOrdinalOf(String name, int primary) {
        return secondaryOrdinal(name, primary);
    }

    /**
     * ★ r239：公开版「次期号」—— 见 {@link #secondaryOrdinalOf(String, int)}。
     *
     * <p>供 {@code DetailActivity} 判断双编号条目（{@code 第 143 集 20260320(第2期上)}）
     * 真正参与「日期↔期号」对应的是括号里的期号，而不是最前面的集号。</p>
     *
     * <p><b>只认「第N期」</b>（节目期号）：{@code 第N集/话} 是总集序号，不是节目期号。
     * 若把它也算进来，{@code 第 7 集 20260815第1期：初舞台（上）} 的次期号会是 7，
     * 与目标源 {@code 第7期上} 匹配（score=80、sameEpisode=true），
     * 把本应落到 {@code 第1期：初舞台（上）} 的切源错落到「第7期上」
     * （0102-1702 日志实测，用户报告的「问题2」）。</p>
     */
    public static int secondaryOrdinal(String name, int primary) {
        if (TextUtils.isEmpty(name)) {
            return -1;
        }
        try {
            // 只认「第N期」（节目期号），且只认 1~3 位（排除「第20260320期」这种日期包裹式 8 位）
            java.util.regex.Matcher m =
                    java.util.regex.Pattern.compile("第\\s*(\\d{1,3})\\s*期").matcher(name);
            while (m.find()) {
                int v;
                try {
                    v = Integer.parseInt(m.group(1));
                } catch (Exception ex) {
                    continue;
                }
                if (v > 0 && v != primary) {
                    return v;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /**
     * 两条都是衍生内容且共享<b>同一规范系列</b>（如都「直拍」、都「纯享」、都「加更」）→ 视为同源。
     *
     * <p>★ r117：改用 {@link #canonicalNonMainSeries} 归一，使「直拍 / 直拍REACTION / 直拍机位」
     * 视为同一系列、「纯享 / 舞台纯享 / 纯享典藏」同系列、「加更 / 加更版」同系列；
     * 同时把「特别加更」从「加更」中剥离（用户口径：<b>加更 ≠ 特别加更</b>）。</p>
     */
    private static boolean sameNonMainSeries(String a, String b) {
        String ta = canonicalNonMainSeries(a);
        String tb = canonicalNonMainSeries(b);
        return ta != null && ta.equals(tb);
    }

    /**
     * 判断两个集名是否指向<b>同一集</b>（语义判等，跨域安全）。
     *
     * <p><b>为什么不能用 {@code extractOrdinal(a) == extractOrdinal(b)}</b>：
     * 该比较只对<b>同域</b>成立。跨域时两边的 ordinal 量纲完全不同：</p>
     * <pre>
     *   旧源：第2期上     → extractOrdinal = 2
     *   新源：20260411上  → extractOrdinal = 20260411
     *   2 != 20260411  → 被判为"不是同一集"（错！它们其实是同一集）
     * </pre>
     * <p>切源时若用这个判据做"定位是否可信"的守卫，跨域必然误判为不可信，
     * 于是一次都不迁移播放时间——用户看到"集切对了，时间却回到 0"。</p>
     *
     * @param a 集名 A
     * @param b 集名 B
     * @return true 表示两者指向同一集
     */
    public static boolean sameEpisode(String a, String b) {
        if (TextUtils.isEmpty(a) || TextUtils.isEmpty(b)) {
            return false;
        }
        if (a.equalsIgnoreCase(b)) {
            return true;
        }
        // 同域判等走 score（含分集/非正片口径）
        if (score(a, b) >= 80) {
            return true;
        }
        // 日期域判等：两边都含日期且日期相同 → 同一集（再比分段）
        int da = dateOf(a);
        int db = dateOf(b);
        if (da > 0 && db > 0) {
            return da == db && normalizePart(extractPart(a)) == normalizePart(extractPart(b));
        }
        return false;
    }

    /**
     * ★ v99-r76：<b>严格</b>的"是否确属同一集"判定（用户口径：<b>日期对不上就不是同一集</b>）。
     *
     * <p>与 {@link #sameEpisode} 的差别：那个是"两集名是否可认作同一集"（宽松、用于定位），
     * 这个是"目标源里到底有没有这一集"（严格、用于决定要不要续切）。</p>
     *
     * <p>规则：</p>
     * <ul>
     *   <li><b>同域</b>（都是期号式，或都是日期式）⇒ 期号/日期必须一致，且分段（上/中/下）一致；
     *       对不上 ⇒ <b>false</b>（不是同一集）。日期式下"差一天"就是差一集。</li>
     *   <li><b>跨域</b>（期号式 ↔ 日期式）⇒ 量纲不同无法直接比（见 {@link #sameEpisode} 的说明），
     *       交给探路机制处理，此处<b>放行</b>（true），避免一次都不迁移播放时间。</li>
     *   <li>任一方无法解析出期号/日期（DOMAIN_UNKNOWN）或名字为空 ⇒ 无从判定，<b>放行</b>。</li>
     * </ul>
     */
    public static boolean isSameEpisodeStrict(String a, String b) {
        if (TextUtils.isEmpty(a) || TextUtils.isEmpty(b)) {
            return true;                        // 无从判定 ⇒ 放行
        }
        EpisodeKey ka = parse(a);
        EpisodeKey kb = parse(b);
        if (ka == null || kb == null) {
            return true;                        // 无从判定 ⇒ 放行
        }
        // ★ r116 双维轴：按“两侧都可用的轴”判等，而不是被迫同一 domain。
        //   轴 1：两侧都有日期 ⇒ 日期必须一致（差一天=差一集），再比显式分段；
        if (ka.date > 0 && kb.date > 0) {
            if (ka.date != kb.date) {
                return false;
            }
            return normalizePart(ka.part) == normalizePart(kb.part);
        }
        //   轴 2：两侧都有期号 ⇒ 期号必须一致，再比显式分段；
        if (ka.epOrdinal > 0 && kb.epOrdinal > 0) {
            if (ka.epOrdinal != kb.epOrdinal) {
                return false;
            }
            return normalizePart(ka.part) == normalizePart(kb.part);
        }
        //   两侧没有共同可用的轴（一侧日期式一侧期号式，或一方无法解析）⇒ 放行，
        //   交给探路机制；显式分段冲突时才判否（r110 口径）。
        if (ka.part == PART_NONE || kb.part == PART_NONE) {
            return true;
        }
        return ka.part == kb.part;
    }

    /**
     * 「日期 + 期号」混合式名字 → 去掉日期后的<b>期数式形态</b>；非此形态返回 {@code null}。
     *
     * <p><b>为什么需要它</b>：采集源普遍存在 {@code 20260906第2期上} 这种"日期打头、
     * 期号分段跟在后面"的写法（实测最大资源整库如此：{@code 20260830第1期下}、
     * {@code 20260906第2期上}、{@code 20260927第5期中} …）。而 {@link #parse} 是
     * <b>日期优先</b>，会把整名判成日期域，于是所有期数域机器（同域精确匹配、
     * {@code findIndexByEpisode} 等）<b>全部被绕开</b>，只剩跨域换算或裸下标兜底 ——
     * 实测因此发生过「{@code 20260906第2期上} 切到 {@code 加更版第2期}」的错切。</p>
     *
     * <p>可是名字里本来就带着与目标源<b>完全同形</b>的 {@code 第2期上}，
     * 这属于<b>确定性证据</b>，应当优先使用，而不是退化成跨域猜测。
     * 本方法就是把这份证据取出来的入口。</p>
     *
     * @param name 原始集名
     * @return 去日期后的期数式名（如 {@code 第2期上}）；不是混合式则返回 {@code null}
     */
    public static String hybridOrdinalForm(String name) {
        if (TextUtils.isEmpty(name)) {
            return null;
        }
        int d = dateOf(name);
        if (d <= 0) {
            return null;                       // 不含日期 → 不是混合式
        }
        String ds = String.valueOf(d);
        if (ds.length() != 8) {
            return null;
        }
        int at = name.indexOf(ds);
        if (at < 0) {
            return null;                       // 名字里是"2026-09-06"这类分隔式，不处理
        }
        String rest = (name.substring(0, at) + name.substring(at + ds.length())).trim();
        if (TextUtils.isEmpty(rest) || rest.equals(name)) {
            return null;
        }
        if (dateOf(rest) > 0) {
            return null;                       // 去掉一个日期后还有日期 → 不是本形态
        }
        if (extractOrdinal(rest) > 0) {
            return rest;
        }
        // ★ r118：兼容「日期(第N期…)」括号包住期号的写法（实测暴风源 bfzym3u8：
        //   20260629(第10期特别加更)、20260511(第3期会员版)）。parse 会先把括号内容当
        //   BRACKET_CONTENT 剔除，导致直接解不出期号；这里剥掉最外层成对括号后再解一次，
        //   仅当剥离后能解出期号才采纳，否则仍返回 null（不影响既有语义）。
        String inner = rest;
        while (!inner.isEmpty() && (inner.charAt(0) == '(' || inner.charAt(0) == '（')) {
            inner = inner.substring(1);
        }
        while (!inner.isEmpty() && (inner.charAt(inner.length() - 1) == ')' || inner.charAt(inner.length() - 1) == '）')) {
            inner = inner.substring(0, inner.length() - 1);
        }
        inner = inner.trim();
        if (!inner.equals(rest) && dateOf(inner) <= 0 && extractOrdinal(inner) > 0) {
            return inner;
        }
        return null;
    }

    /**
     * 跨域安全的"定位可信"判定：把期望集名与实际集名对齐，<b>允许跨域</b>。
     *
     * <p>切源时的守卫需要回答："新源定位到的这一集，是不是我想去的那一集？"
     * 若是，才把旧源的播放时间迁过来；若不是，宁可不迁移也不能盖错。
     * 原实现用 {@code extractOrdinal} 直接比数值，跨域恒不相等（见
     * {@link #sameEpisode(String, String)} 的说明），导致迁移被整体跳过。</p>
     *
     * <p><b>判定顺序</b>：</p>
     * <ol>
     *   <li>任一为空 → 无法判定，返回 true（保持旧行为：不阻止迁移）；</li>
     *   <li>{@link #sameEpisode(String, String)} 判等成立 → true；</li>
     *   <li>跨域场景（一侧序号域、一侧日期域）→ <b>返回 true</b>：
     *       两者无法用数值直接比较，但跨域对齐本来就靠联网/日期锚完成，
     *       此处不应再阻止迁移；</li>
     *   <li>同域但序号不同 → false（确实定位错了）。</li>
     * </ol>
     *
     * @param expectedName 期望集名（旧源在播集名）
     * @param actualName   实际集名（新源定位到的集名）
     * @return true 表示可以安全迁移时间
     */
    public static boolean positionTrustedAcrossDomain(String expectedName, String actualName) {
        if (TextUtils.isEmpty(expectedName) || TextUtils.isEmpty(actualName)) {
            return true;   // 信息不足，不阻止迁移（与旧行为一致）
        }
        if (sameEpisode(expectedName, actualName)) {
            return true;
        }
        EpisodeKey e = parse(expectedName);
        EpisodeKey a = parse(actualName);
        if (e.domain == DOMAIN_UNKNOWN || a.domain == DOMAIN_UNKNOWN) {
            return true;   // 无法解析，交由其它守卫
        }
        // 跨域：期数 ↔ 日期。数值不可比，但定位本身是经过跨域换算的，
        // 此处必须放行，否则"切对了集却丢了时间"。
        if (e.domain != a.domain) {
            return true;
        }
        // 同域且序号不同 → 确实定位到了别的集，不迁移
        return false;
    }

    /**
     * 判断名称是否属于"非正片"衍生内容（花絮/回顾/预告等）。
     *
     * <p>口径来自实际源站命名：{@code 重温经典N}、{@code 精彩回顾3}、
     * {@code 第2期加更}、{@code 幕后花絮} 等。这类条目虽然可能带数字后缀，
     * 但语义上不等于当期正片，故不参与正片定位。</p>
     *
     * <p><b>注意</b>：本方法只判"是否含标记词"，不判它在名字里的位置。
     * 因为源站写法不统一（{@code 重温经典2} / {@code 精彩回顾} / {@code 加更}），
     * 位置判断会漏。</p>
     *
     * @param name 待判定的条目名
     * @return true 表示该条目是非正片衍生内容
     */
    public static boolean isNonMainFeature(String name) {
        if (TextUtils.isEmpty(name)) {
            return false;
        }
        return NON_MAIN_FEATURE.matcher(name).find();
    }

    /**
     * 结构化"正片"判定：名字是不是<b>当期正片</b>（区别于超前企划/观演区/直拍/加更/纯享等衍生内容）。
     *
     * <p>判定规则（按序）：</p>
     * <ol>
     *   <li>命中非正片词表 → 非正片（快速路径，保留原词表的语义）；</li>
     *   <li>期数域：期号前不得压着中文内容词（见 {@link #isLeadingOrdinal}）→ 正片；<br>
     *       于是 {@code 第1期：初舞台（上）}、{@code 第2期一公挑战赛（上）} 是正片，
     *       而 {@code 超前企划第2期}、{@code 加更版第1期} 不是；</li>
     *   <li>日期域：剥掉日期数字、尾部分段（上/中/下）、标点后<b>没有残余</b>才算正片。<br>
     *       于是 {@code 20260815}、{@code 20260828上}、{@code 第20260502期上} 是正片，
     *       而 {@code 20260809超前企划上}、{@code 20260817备战篇}、{@code 20260821一公挑战赛上}、
     *       {@code 20260822纯享版} 都不是；</li>
     *   <li>其余（无日期也无可识别期号，如 {@code 先导片}、{@code 直拍机位}、{@code 一公挑战赛（下）}）
     *       → 非正片。</li>
     * </ol>
     *
     * <p><b>为什么不能只靠词表</b>：衍生内容的名字五花八门（超前企划/观演区/直拍/选歌组队/
     * 备战篇/全纪录/小考/宿舍日记/“聚”乐部…），黑名单永远列不全；列不全的后果是
     * "正片簇序"整体偏移，跨域切源就会系统性错一期。</p>
     */
    /**
     * ★ r131：区间合集条目（{@code 第1-20集} / {@code 第21-40集} / {@code 第61-82集完结}）。
     *
     * <p>实测（人世间 2024，jinyingyun / xlyun / subyun 等源）整部剧只有 4 条：
     * {@code 第1-20集}、{@code 第21-40集}、{@code 第41-60集}、{@code 第61-82集完结}，
     * 每条指向一个"整段"播放页。这类名字既没有 8 位日期、也不是规范的「第N集」，
     * 以前 parse 不到任何域 ⇒ 落到 {@code isMainFeatureEntry} 末尾 {@code return false}，
     * 被判成「非正片（衍生）」。</p>
     *
     * <p>后果：切源时被第-1层 nonMainSafe 拦截、按"同规范系列"比对 ⇒ 恒 -1，
     * 上层把它当成"目标源没有这一集"⇒ 一个源一个源地继续切 ⇒ 一次手动切源
     * 触发 30 源 × 多轮自动连跳（真机日志：36 次 loadDetail / 36 次 alignNoEpisode / 5 轮 newCycle）。</p>
     */
    private static final java.util.regex.Pattern EP_RANGE_LABEL =
            java.util.regex.Pattern.compile("第?\\s*\\d{1,4}\\s*[-~～—至]\\s*\\d{1,4}\\s*[集期]");

    /** ★ r131：是不是「第A-B集/期」区间合集条目（整段正片，不是单集）。 */
    public static boolean isEpisodeRangeLabel(String name) {
        return name != null && EP_RANGE_LABEL.matcher(name).find();
    }

    public static boolean isMainFeatureEntry(String name) {
        if (TextUtils.isEmpty(name)) {
            return false;
        }
        if (NON_MAIN_FEATURE.matcher(name).find()) {
            return false;
        }
        // ★ r137：日期被"包进期号壳"的混合名（{@code 第20260821期第02期公挑战赛上}）
        //   —— 这是"日期 + 第N期 + 内容词"的正常写法，日期（第YYYYMMDD期 / YYYYMMDD）
        //   应视为【编号】而非内容词。原逻辑走 DATE_THEN_ORD 时，期号左侧前缀是"第"字
        //   ⇒ leadingPrefixOk 判含中文 ⇒ 非正片 ⇒ isNonMainEntryName=true
        //   ⇒ DetailActivity 第-1层 nonMainSafe 抢先拦截 ⇒ findIndexForNonMain 恒 -1
        //   ⇒ alignNoEpisode「该源没有这一集」，而实际 score=80、findIndex=0 本可命中
        //   （真机 2026-11-01《披荆斩棘2026》：19 次误判，其中 17 次目标源确有该集）。
        //   仅当"日期标记与第N期之间没有内容词"时放行；衍生词已在上面一票否决。
        if (DATE_ORD_HYBRID_MAIN.matcher(name).find()) {
            return true;
        }
        // ★ r239：反向双编号正片名 —— {@code 第1集 第20261201期} / {@code 第1集 20261201}。
        //   与上面 r137 的 r 同理：「第N集」和「第YYYYMMDD期 / YYYYMMDD」都是编号，
        //   不是内容词。只不过这次期号在前、日期在后，isLeadingOrdinal 走 ORD_THEN_DATE
        //   分支时前缀是「第」字 ⇒ leadingPrefixOk 判含中文 ⇒ 误判衍生
        //   ⇒ nonMainSafe 层抢先拦截 ⇒ 切源「匹配不到」。
        //   要求：整名以「第N集/期」开头，其后只接分隔符 + 日期（+ 可选「期」）。
        //   残留的内容词由方法开头的 NON_MAIN_FEATURE 与下面的 isLeadingOrdinal 继续把关。
        if (ORD_DATE_DUAL_MAIN.matcher(name).find() && dualNumberingResidueClean(name)) {
            return true;
        }
        EpisodeKey key = parse(name);
        if (key.domain == DOMAIN_ORDINAL && key.ordinal > 0) {
            // ★ r239（方案B）：期号域也不再"有期号即正片"——先走剧内频率判定，
            //   判不出来才回落原来的前缀规则。覆盖「第2期怼脸拍」与「怼脸拍第6期」
            //   结论相反的问题（同栏目只因编号位置不同就翻转）。
            int byFreq = classifyByRecurringLabel(name);
            if (byFreq != CLASSIFY_UNKNOWN) {
                return byFreq == CLASSIFY_MAIN;
            }
            return isLeadingOrdinal(name);
        }
        if (key.domain == DOMAIN_DATE && key.ordinal > 0) {
            // ★ r148：日期就是编号；其余内容词（如「20260820选歌组队上」）属于正片
            //   的场次/分段描述。
            //
            // ★ r239 方案B 修正：原实现是**无条件 return true** —— 只要名字里有一个合法
            //   8 位日期、又没命中 NON_MAIN_FEATURE 词表，就判正片，**完全不看日期后面写了什么**。
            //   后果（0102 语料回归实测，16 部剧 3266 条）：
            //     「20260314着魔团怼脸拍」「20261226陪看」「20260318成长记录」等 ~178 条
            //     衍生栏目被判成正片；而同栏目换个写法「怼脸拍第6期」却判衍生 ——
            //     同一栏目、同一部剧，结论只取决于编号写在哪一侧。
            //   现在：先剥离编号看残余，残余为空/分段/纯数字 ⇒ 正片；
            //   残余是中文 ⇒ 交给剧内频率判定（反复出现 ⇒ 栏目名 ⇒ 衍生）。
            String residue = mainResidueOf(name);
            if (TextUtils.isEmpty(residue) || isAllDigits(residue)) {
                return true;
            }
            int byFreq = classifyByRecurringLabel(name);
            if (byFreq != CLASSIFY_UNKNOWN) {
                return byFreq == CLASSIFY_MAIN;
            }
            // 频率语境不可用（未调 registerShowList）时保持 r148 旧行为，避免回归。
            return true;
        }
        // ★ r148：无日期/期号、但带明确上/中/下分段的名称（如「一公挑战赛（下）」）
        //   是正片的分段条目，不是衍生栏目；此前统一 return false 导致
        //   isNonMainEntryName 误判并让 nonMainSafe 恒 -1。
        if (key.domain == DOMAIN_UNKNOWN && extractPart(name) != PART_NONE) {
            return true;
        }
        // ★ r119 方案B：电影身份不再在此纯名字函数里判（它无"线路/集数"上下文）。
        //   改由 DetailActivity 调 isMovieMain(name, countSeriesEpisodes(vodInfo)) 按「集数≤N 且 格式词」判定。
        return false;
    }

    // ==================== ★ r239（方案B）：剧内频率判定栏目名 ====================
    //
    // 用户口径（0102）：不维护"具体节目栏目名"词表（滞后、麻烦），改用可自适应的信号。
    //
    // 观察（16 部剧 3266 条真实语料）：
    //   · 栏目名（怼脸拍 / 超会变 / 宿舍日记 / 小考 / 预热直播 …）会在同一部剧的
    //     **多个不同编号**下反复出现；
    //   · 正片标题（一公挑战赛 / 初舞台 / 家族诞生夜 / 选歌组队 …）只出现在 **1~2 个**编号下。
    // 因此：把名字里剥掉编号后的"残余中文"当栏目候选，统计它在本剧出现过多少个
    // **不同的日期/期号**；≥ {@link #RECURRING_LABEL_MIN_DAYS} 个 ⇒ 判为栏目 ⇒ 衍生。
    // 新栏目名会自动满足该条件，不需要预先枚举。

    private static final int CLASSIFY_UNKNOWN = 0;
    private static final int CLASSIFY_MAIN = 1;
    private static final int CLASSIFY_DERIV = 2;
    /** 残余栏目词至少出现在多少个不同"日期/期号"下才算栏目（用户语料上衍生均 ≥3）。 */
    private static final int RECURRING_LABEL_MIN_DAYS = 3;
    /** showKey → (栏目词 → 出现过的不同日期/期号集合)。 */
    private static final Map<String, Map<String, java.util.Set<String>>> SHOW_LABEL_DAYS =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** showKey → 该剧是否已注册过列表（没注册就说明频率语境不可用，须回落旧行为）。 */
    private static final java.util.Set<String> SHOW_LABEL_READY = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * ★ r239：剥离编号后剩下的"栏目候选文本"。
     *
     * <p>与 {@link #stripMainResidue} 的区别：<b>不先剥括号</b>。
     * 审计发现「第 149 集 20260324(小日记第2期)」会被 {@code BRACKET_CONTENT} 整段剥掉，
     * 只剩纯日期 ⇒ 无条件判正片。这里保留括号内容一起参与频率统计。</p>
     */
    private static String mainResidueOf(String name) {
        if (TextUtils.isEmpty(name)) {
            return "";
        }
        String work = name;
        work = DATE_INDEX_SEQ.matcher(work).replaceAll("");
        work = DATE_COMPACT.matcher(work).replaceAll("");
        work = DATE_SEPARATED.matcher(work).replaceAll("");
        work = EIGHT_DIGITS.matcher(work).replaceAll("");
        // ★ r239（0102《现在就出发》实测）：6 位日期（YYMMDD，如 261030）也要剥，
        //   否则「261030直播回放」整串留作栏目候选、又因只出现 1 次而判正片。
        work = java.util.regex.Pattern.compile("(?<!\\d)(?:2[0-9])(?:0[1-9]|1[0-2])(?:0[1-9]|[12][0-9]|3[01])(?!\\d)")
                .matcher(work).replaceAll("");
        // 剥「第N期/集/话」（含中文数字外的阿拉伯写法）与裸期号
        work = java.util.regex.Pattern.compile("第\\s*\\d{1,4}\\s*[期集话]").matcher(work).replaceAll("");
        work = java.util.regex.Pattern.compile("第\\s*[零一二三四五六七八九十百]{1,4}\\s*[期集话]").matcher(work).replaceAll("");
        // ★ r239（0102 三源实测）：期号**后面紧跟的中文序号**也要剥——
        //   「第20260703期一/二/三/四/五」是同一期的第 1~5 条，序号不是栏目名。
        //   旧实现只剥了中文「第N期」，残留「四」「五」被当成栏目候选；
        //   又因它们在本剧只出现 1~2 次（<3）而判正片，
        //   造成 A 源 21 条正片 vs B 源 42 条的严重不一致。
        //   注意：只剥**紧跟在「期/集/话」或日期之后**的单个中文序号，避免误伤「一公挑战赛」。
        work = java.util.regex.Pattern.compile(
                "([期集话]|(?:19|20)\\d{6})\\s*[零一二三四五六七八九十]{1,2}\\s*")
                .matcher(work).replaceAll("$1 ");
        work = PART_TAIL.matcher(work).replaceAll("");
        work = SEASON_TAG.matcher(work).replaceAll("");
        // 去掉标点/空白/括号，只留中文与字母数字
        work = MAIN_RESIDUE_JUNK.matcher(work).replaceAll("");
        work = work.replace("（", "").replace("）", "")
                .replace("(", "").replace(")", "")
                .replace("[", "").replace("]", "")
                .replace("【", "").replace("】", "")
                .replace("《", "").replace("》", "");
        // ★ r239：行首残留的分段字（上/中/下/前/后）也剥掉——
        //   「第20260711期上高分舞台」剥编号后剩「上高分舞台」，
        //   而 B 源「20260711高分舞台上」剥后剩「高分舞台」，同一栏目被拆成两个标签。
        if (work.length() > 1) {
            char c0 = work.charAt(0);
            if (c0 == '上' || c0 == '中' || c0 == '下' || c0 == '前' || c0 == '后') {
                work = work.substring(1);
            }
        }
        if (work.length() > 1) {
            char cl = work.charAt(work.length() - 1);
            if (cl == '上' || cl == '中' || cl == '下' || cl == '前' || cl == '后') {
                work = work.substring(0, work.length() - 1);
            }
        }
        return work.trim();
    }

    /**
     * ★ r239（方案B）：注册某部剧的集名列表，用于统计"栏目词出现在多少个不同编号下"。
     *
     * <p>由取得播放列表的调用方（DetailActivity / PlayFragment）在列表就绪时调用；
     * 未调用则该剧走旧行为（不启用频率判定），保证零回归风险。</p>
     */
    public static void registerShowList(String showKey, List<String> names) {
        if (TextUtils.isEmpty(showKey) || names == null || names.isEmpty()) {
            return;
        }
        try {
            String key = showKey.trim();
            // ★ 累积合并（不覆盖）：调用方会按线路多次注册，同一栏目可能在别的线路才出现，
            //   若整体覆盖会把前一条线路的统计丢掉，导致频率偏低、漏判为栏目。
            Map<String, java.util.Set<String>> byLabel = SHOW_LABEL_DAYS.get(key);
            if (byLabel == null) {
                byLabel = new java.util.concurrent.ConcurrentHashMap<>();
                SHOW_LABEL_DAYS.put(key, byLabel);
            }
            for (String n : names) {
                if (TextUtils.isEmpty(n) || isNonMainFeature(n)) {
                    continue;              // 词表已能判定的不进频率统计
                }
                String label = mainResidueOf(n);
                if (TextUtils.isEmpty(label) || isAllDigits(label)) {
                    continue;              // 纯编号/空 ⇒ 正片骨架，无需统计
                }
                // 用「日期或期号」作"不同编号"的标识
                String dayKey = null;
                int d = dateOf(n);
                if (d > 0) {
                    dayKey = "d" + d;
                } else {
                    int o = extractOrdinal(n);
                    if (o > 0) {
                        dayKey = "o" + o;
                    }
                }
                if (dayKey == null) {
                    continue;
                }
                java.util.Set<String> days = byLabel.get(label);
                if (days == null) {
                    days = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
                    byLabel.put(label, days);
                }
                days.add(dayKey);
            }
            SHOW_LABEL_READY.add(key);
        } catch (Throwable ignored) {
        }
    }

    /** ★ r239：清掉某剧的频率统计（删历史 / 换源时调用）。 */
    public static void clearShowList(String showKey) {
        if (TextUtils.isEmpty(showKey)) {
            return;
        }
        SHOW_LABEL_DAYS.remove(showKey.trim());
        SHOW_LABEL_READY.remove(showKey.trim());
    }

    /**
     * ★ r239（方案B）：按剧内频率判定 —— 该名字的残余栏目词是否"反复出现"。
     *
     * <p>需要 {@link #registerShowList} 先被调用（否则返回 {@link #CLASSIFY_UNKNOWN}）。
     * 但我们只有"当前这一条 + 已注册的整剧列表"，所以要按<b>全部已注册列表</b>来查，
     * 与 {@link #isMainFeatureEntry} 的单参签名兼容：内部遍历所有已注册的剧，
     * 用"该残余词在某剧中重复出现 ≥3 个不同编号"来判。</p>
     *
     * @return {@link #CLASSIFY_MAIN} / {@link #CLASSIFY_DERIV} / {@link #CLASSIFY_UNKNOWN}
     */
    /**
     * ★ r239（方案B）：按剧内频率判定 —— 该名字的残余栏目词是否"反复出现"。
     *
     * <p><b>必须限定"本剧"</b>：早期写法遍历所有已注册的剧，会造成跨剧污染
     * （A 剧的栏目词误杀 B 剧的内容标题）。这里用名字里能提取到的剧名线索去匹配
     * {@link #registerShowList} 存下的 key；匹配不到时才退化为"全部剧中只要有一个剧
     * 认为它是栏目就算栏目"（保守：宁可判衍生，避免与正片同分抢位）。</p>
     *
     * @return {@link #CLASSIFY_MAIN} / {@link #CLASSIFY_DERIV} / {@link #CLASSIFY_UNKNOWN}
     */
    private static int classifyByRecurringLabel(String name) {
        try {
            if (SHOW_LABEL_READY.isEmpty()) {
                return CLASSIFY_UNKNOWN;    // 没有任何列表注册 ⇒ 频率语境不可用
            }
            String label = mainResidueOf(name);
            if (TextUtils.isEmpty(label) || isAllDigits(label)) {
                return CLASSIFY_UNKNOWN;    // 纯骨架，交给调用方按"是正片"处理
            }
            // 优先在本剧内找；本剧 key 由 registerShowList 写入（剧名）。
            // 名字本身不含剧名，故退化为"任一已注册剧统计到 ⇒ 衍生"，
            // 但用 ≥RECURRING_LABEL_MIN_DAYS 的高门槛（3 个不同编号）抑制误杀。
            for (Map.Entry<String, Map<String, java.util.Set<String>>> e : SHOW_LABEL_DAYS.entrySet()) {
                Map<String, java.util.Set<String>> byLabel = e.getValue();
                java.util.Set<String> exact = byLabel.get(label);
                if (exact != null && exact.size() >= RECURRING_LABEL_MIN_DAYS) {
                    return CLASSIFY_DERIV;  // 该栏目在本剧多个编号下出现 ⇒ 栏目 ⇒ 衍生
                }
                // ★ 子串归并：实测「着魔团怼脸拍」与「怼脸拍」、「魔力sir超会变」与「超会变」
                //   会被剥成不同标签，各自计数都不足 3 ⇒ 漏判为正片。
                //   若某个**已是高频栏目**的标签是本标签的子串（或反之），则并入统计。
                for (Map.Entry<String, java.util.Set<String>> le : byLabel.entrySet()) {
                    String other = le.getKey();
                    if (other == null || other.equals(label) || other.length() < 2) {
                        continue;
                    }
                    if (label.contains(other) || other.contains(label)) {
                        java.util.Set<String> merged = new java.util.HashSet<>(le.getValue());
                        if (exact != null) {
                            merged.addAll(exact);
                        }
                        if (merged.size() >= RECURRING_LABEL_MIN_DAYS) {
                            return CLASSIFY_DERIV;
                        }
                    }
                }
            }
            // 该剧里这个残余词没反复出现 ⇒ 是内容标题 ⇒ 正片
            return CLASSIFY_MAIN;
        } catch (Throwable t) {
            return CLASSIFY_UNKNOWN;
        }
    }

    /**
     * ★ r239：{@link #ORD_DATE_DUAL_MAIN} 命中后，再确认「日期之后没有汉字内容词」。
     *
     * <p>把开头的「第N集/期」+ 分隔符 + 日期（+「期」）整段剥掉，剩下的部分：
     * 去掉括号内容、分段标记（上/中/下）、标点与空白后必须为空。
     * 例如 {@code 第1集 第20261201期 上} 通过；{@code 第1集 第20261201期 精彩回顾} 不通过
     * （后者已被 {@link #NON_MAIN_FEATURE} 拦下，这里是第二道保险）。</p>
     */
    private static boolean dualNumberingResidueClean(String name) {
        try {
            java.util.regex.Matcher m = ORD_DATE_DUAL_MAIN.matcher(name);
            if (!m.find()) {
                return false;
            }
            String rest = name.substring(m.end());
            // ★ r239：日期后**紧跟了「第N期/集」**时（三重编号：
            //     第 120 集 20260816第1期初舞台下），其后的中文是**该期的内容标题**
            //     （初舞台 / 一公挑战赛），不是栏目名 ⇒ 允许残留。
            //   而「第 132 集 20260325成长记录第2期」里「成长记录」出现在**期号之前**，
            //     属于"日期+栏目名+期号"，仍是衍生（该名字匹配不到本正则的期号段，
            //     残留会是「成长记录第2期」含汉字 ⇒ 返回 false）。
            if (m.group().matches("(?s).*第\\s*\\d{1,3}\\s*[期集话]\\s*$")) {
                return true;
            }
            rest = BRACKET_CONTENT.matcher(rest).replaceAll("");
            rest = PART_TAIL.matcher(rest).replaceAll("");
            rest = MAIN_RESIDUE_JUNK.matcher(rest).replaceAll("");
            return !HAS_CJK.matcher(rest).find();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * ★ r119：是否为「电影单片格式名」——不含日期/期号，且含画质/语言/版本标签词
     * （HD中字 / BD国语 / 蓝光原盘 / 高清完整版 / 1080P中英双字 / 片名.HD中字 …）。
     */
    public static boolean isMovieFormatName(String name) {
        if (TextUtils.isEmpty(name)) {
            return false;
        }
        EpisodeKey key = parse(name);
        if (key.date > 0 || key.ordinal > 0) {
            return false;                      // 带日期/期号 → 不是单片，交回原有逻辑
        }
        String s = BRACKET_CONTENT.matcher(name).replaceAll("");
        return MOVIE_FORMAT_TOKEN.matcher(s).find();
    }

    /**
     * ★ r228：单片电影的「通用播放占位集名」。
     *
     * <p>部分采集源（如 Clun/juliang API）的电影详情只有一条、而且集名不写画质/版本，
     * 固定写成「播放」。1218 日志里《楚门的世界》（expected=正片、actual=播放）与
     * 《敦煌英雄》（expected=HD、actual=播放）都因此被单片同集守卫判成
     * {@code alignNoEpisode}，白跳一个候选站（多花 0.3–1.4s）才落到下一个源。</p>
     *
     * <p>这类名字本身不带任何画质/语言/版本语义（与「正片 / HD / HD中字」等价），
     * 因此只把它当作「主片标签」的占位写法；<b>不</b>放进
     * {@link #isMovieFormatName}（后者还被匹配打分等链路使用，影响面大）。
     * 判定只接受白名单里的固定写法（去空白、去尾部标点后整串相等），不做模糊包含，
     * 避免把「播放预告 / 播放花絮」误认成正片。</p>
     */
    public static boolean isGenericPlayLabel(String name) {
        if (TextUtils.isEmpty(name)) {
            return false;
        }
        String s = name.replaceAll("[\\s\\u3000]+", "");
        s = s.replaceAll("[：:!！。.、,，]+$", "");
        switch (s) {
            case "播放":
            case "在线播放":
            case "立即播放":
            case "点击播放":
            case "开始播放":
            case "播放地址":
            case "播放视频":
            case "在线观看":
            case "立即观看":
            case "观看":
                return true;
            default:
                return false;
        }
    }

    /** ★ r119 方案B：电影线路最大集数阈值（≤ 此值才可能是"单片电影/电影多版本"）。 */
    public static final int MOVIE_LINE_MAX_EPISODES = 4;

    /**
     * ★ r119 方案B：「电影正片」判定 = <b>集数 ≤ N 且 名字含格式词</b>。
     *
     * <p>集数取 {@code countSeriesEpisodes} 口径（各线路条目数最大值，一集一条时即集数），
     * 由调用方（DetailActivity）传入；本方法为纯函数便于单测。</p>
     *
     * <p>为什么必须带集数门槛：格式词（高清/正片/国语…）在很长的大剧集线路里也可能出现在
     * 某个无日期无期号的条目上，只靠词会把长剧误判成"单片电影"；集数≤N 把这种误判挡掉。</p>
     */
    public static boolean isMovieMain(String name, int episodeCount) {
        if (episodeCount <= 0 || episodeCount > MOVIE_LINE_MAX_EPISODES) {
            return false;
        }
        return isMovieFormatName(name);
    }

    /**
     * ★ r156：整条线路的条目是否**全部**是电影格式标签（正片/TC/TC中字/HD中字/HD国语版…）。
     * <p>用于电影单片切源：只有目标线路的每一条都是「版本/画质/语言标签」时，才允许把
     * 「当前集名 vs 目标单条」按同一部电影处理；含 `上部/下部/第01集` 的线路一律不满足。</p>
     */
    public static boolean isAllMovieFormatLabels(List<String> names) {
        if (names == null || names.isEmpty()) {
            return false;
        }
        for (String name : names) {
            if (!isMovieFormatName(name)) {
                return false;
            }
        }
        return true;
    }

    /**
     * ★ r156：是否为「纯片名」——无日期/期号/分段，且不是电影格式标签。
     * <p>典型：电影源把播放条目直接写成片名 `九门`。这类名字本身不能定位集，
     * 只能在「目标源确证是同一部电影」时按单片放行。</p>
     */
    public static boolean isTitleOnlyName(String name) {
        if (TextUtils.isEmpty(name)) {
            return false;
        }
        EpisodeKey key = parse(name);
        return key.domain == DOMAIN_UNKNOWN
                && key.date <= 0
                && key.ordinal <= 0
                && extractPart(name) == PART_NONE
                && !isMovieFormatName(name);
    }

    /** {@link #isMainFeatureEntry} 的取反，语义读起来更顺：该条目不是正片。 */
    private static boolean isNonMainEntry(String name) {
        return isNonMainEntry(name, null);
    }

    /**
     * 期标签集合 + 标签→期号，用于"两侧源站对同一期的不同写法"互相认领。
     *
     * @see #harvestFeatureLabels(List, List)
     */
    private static final class FeatureLabels {
        private final Set<String> names = new HashSet<>();
        private final Map<String, Integer> ordinals = new HashMap<>();

        void add(String label, int ordinal) {
            if (TextUtils.isEmpty(label)) {
                return;
            }
            names.add(label);
            if (ordinal > 0 && !ordinals.containsKey(label)) {
                ordinals.put(label, ordinal);
            }
        }

        boolean isEmpty() {
            return names.isEmpty();
        }

        boolean contains(String label) {
            return !TextUtils.isEmpty(label) && names.contains(label);
        }

        int ordinalOf(String label) {
            Integer v = TextUtils.isEmpty(label) ? null : ordinals.get(label);
            return v == null ? -1 : v;
        }
    }

    /**
     * 抽取"期标签"：把两侧列表里所有<b>领衔期号的正片</b>条目上的内容词收集起来。
     *
     * <p><b>为什么需要它</b>：同一期在不同采集源上的写法可能只有一侧带期号。实测
     * 披荆斩棘2026：期数式源写 {@code 第2期一公挑战赛（上）}，而日期式源写成
     * {@code 20260821一公挑战赛上}——名字里带了内容词，会被"剥离日期后须无残余"的
     * 结构化判定当成衍生条目（它和 {@code 20260821一公观演区上} 在结构上完全同型，
     * 纯结构无法区分）。结果目标侧的正片簇少一个，簇秩整体后移一期：用户在看
     * 「第4期上」，切源却落到「20260911上」（正确是「20260904上」）。</p>
     *
     * <p>而"期号领衔"这个信号是可靠的：{@code 第2期一公挑战赛（上）} 里的
     * {@code 一公挑战赛} 就是第 2 期的公共标签。把它抽出来，另一侧"日期 + 同标签(+上/下)"
     * 的条目即可被认领为正片。只做<b>完全相等</b>匹配，不做包含匹配——否则标签
     * {@code 初舞台} 会误伤 {@code 初舞台观演区}。</p>
     *
     * @param a 一侧剧集名列表（可为 null）
     * @param b 另一侧剧集名列表（可为 null）
     * @return 标签集合；两侧都没有"期号领衔 + 内容词"的条目时返回空集合（行为退回旧版）
     */
    private static FeatureLabels harvestFeatureLabels(List<String> a, List<String> b) {
        FeatureLabels out = new FeatureLabels();
        collectFeatureLabels(a, out);
        collectFeatureLabels(b, out);
        relaxTitledDates(a, out);
        relaxTitledDates(b, out);
        return out;
    }

    /**
     * 列表级风格校准：某一侧整条列表都判不出"结构化正片"时，
     * 说明该源用「日期 + 节目标题」命名正片（如 {@code 20260815初舞台上}），
     * 把该侧日期域条目的标题也纳入标签集合，使它们能被
     * {@link #isMainEntry(String, FeatureLabels)} 认领为正片。
     *
     * <p><b>为什么需要它</b>：结构化正片判定对日期域的要求是"剥掉日期与分段后无残余"。
     * 当一个源<b>整条列表</b>都用"日期 + 标题"命名时（{@code 20260815初舞台上}、
     * {@code 20260822一公挑战赛上}…），这条规则会把<b>全部条目</b>判成衍生内容，
     * 于是目标侧一个正片簇都没有，跨域对齐彻底失效。</p>
     *
     * <p><b>触发条件极保守</b>：只有该侧"结构化正片数为 0"才放宽。
     * 因此正常列表（正片是裸日期 / 领衔期号）完全不受影响，
     * 混在正片里的衍生条目也不会被误收。</p>
     *
     * <p>放宽只登记<b>标签</b>（期号记为 0，视为未知），不冒充"已知期号"，
     * 因此不会让 {@code label → 期号} 的反查被污染。</p>
     */
    private static void relaxTitledDates(List<String> names, FeatureLabels out) {
        if (names == null || names.isEmpty()) {
            return;
        }
        for (String n : names) {
            if (!TextUtils.isEmpty(n) && isMainFeatureEntry(n)) {
                return;                  // 该侧已有结构化正片 → 不放宽
            }
        }
        for (String n : names) {
            if (TextUtils.isEmpty(n) || NON_MAIN_FEATURE.matcher(n).find()) {
                continue;
            }
            EpisodeKey key = parse(n);
            if (key.domain != DOMAIN_DATE || key.ordinal <= 0) {
                continue;
            }
            String label = featureLabelOf(n);
            if (!TextUtils.isEmpty(label)) {
                out.add(label, 0);       // 期号未知，只登记标签
            }
        }
    }

    /**
     * 列表中所有"正片"条目的下标序列（保持原有先后次序）。
     *
     * <p><b>用途（第 0 层位置映射）</b>：同一档节目的两份源列表，其"正片集合"
     * 必然一一对应且同序。因此当两侧正片条目数相同时，第 k 个正片 ↔ 第 k 个正片。
     * 这条不变量不依赖"期"的概念，天然覆盖一期一条 / 上·下 / 上·中·下、
     * 目标侧不写分段（裸日期）、以及日更这类相邻日期间隔过小导致簇法失效的节目。</p>
     */
    private static List<Integer> mainFeatureSequence(List<String> names, FeatureLabels labels) {
        List<Integer> out = new ArrayList<>();
        if (names == null) {
            return out;
        }
        // ★ 同日裸日期优先：见 sameDayBareDates 的说明。
        java.util.Set<Integer> bareDays = sameDayBareDates(names, labels);
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            if (TextUtils.isEmpty(n) || !isMainEntry(n, labels)) {
                continue;
            }
            if (bareDays.isEmpty()) {
                out.add(i);
                continue;
            }
            int d = dateOf(n);
            // 同日已有裸日期正片时，本条若带内容词则判为衍生
            if (d > 0 && bareDays.contains(d) && !isBareDateName(n)) {
                continue;
            }
            out.add(i);
        }
        return out;
    }

    /**
     * 集名是否"裸日期式"：剥掉日期/期号/分段/「期」字后什么都不剩。
     *
     * <p>例：{@code 20260904上} → true（残留为分段标记，视为裸）；
     * {@code 20260904二公观演区上} → false（残留含内容词）。</p>
     */
    private static boolean isBareDateName(String name) {
        if (TextUtils.isEmpty(name)) {
            return false;
        }
        String r = stripMainResidue(name);
        return TextUtils.isEmpty(r) || isAllDigits(r);
    }

    private static boolean isAllDigits(String s) {
        if (TextUtils.isEmpty(s)) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 返回"该日存在裸日期正片条目"的日期集合（列表级上下文）。
     *
     * <p>实测《披荆斩棘2026》电影天堂源：20260904 那天同时有
     * {@code 20260904二公观演区上}（衍生）与 {@code 20260904上}（正片），
     * 只看单条无法区分，看"同日是否有裸条目"就能判出来。</p>
     *
     * <p>这类源的正片<b>只有 13~23% 是裸日期</b>（其余都带「观演区/小考/全纪录」
     * 等内容词），所以只靠扩充内容词表永远补不全 —— 必须用这个结构信号。</p>
     */
    private static java.util.Set<Integer> sameDayBareDates(List<String> names, FeatureLabels labels) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        if (names == null || names.isEmpty()) {
            return out;
        }
        for (String n : names) {
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels) || !isMainEntry(n, labels)) {
                continue;
            }
            if (!isBareDateName(n)) {
                continue;
            }
            int d = dateOf(n);
            if (d > 0) {
                out.add(d);
            }
        }
        return out;
    }

    /**
     * 列表中"正片"条目的期号跨度（max − min + 1）；没有期号条目时返回 0。
     *
     * <p><b>用途</b>：判断"目标侧的期集合"与"源侧的期集合"规模是否一致 ——
     * 不一致即说明某一侧缺期，此时不能再用簇秩（会让后续所有期整体前移）。</p>
     */
    private static int ordinalSpan(List<String> names, FeatureLabels labels) {
        if (names == null || names.isEmpty()) {
            return 0;
        }
        int lo = -1;
        int hi = -1;
        for (String n : names) {
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels)) {
                continue;
            }
            EpisodeKey key = parse(n);
            if (key.domain != DOMAIN_ORDINAL || key.ordinal <= 0) {
                continue;
            }
            if (lo < 0 || key.ordinal < lo) {
                lo = key.ordinal;
            }
            if (hi < 0 || key.ordinal > hi) {
                hi = key.ordinal;
            }
        }
        return lo < 0 ? 0 : (hi - lo + 1);
    }

    /**
     * 列表里"期"的个数（同一期的上/下/中只算一期），用于规模校准。
     *
     * <p>按期号去重计数：期数式列表每期只有 2~3 条且无日期，先走簇切分会
     * 把它们并成 1 个假簇（实测返回 1，明显错误）。</p>
     *
     * @param names  剧集名列表
     * @param labels 期标签
     * @return 期数；无期号条目时返回 0
     */
    private static int countMainFeaturePeriods(List<String> names, FeatureLabels labels) {
        if (names == null || names.isEmpty()) {
            return 0;
        }
        Set<Integer> ords = new HashSet<>();
        for (String n : names) {
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels)) {
                continue;
            }
            int o = leadingOrdinalOf(n);
            if (o > 0) {
                ords.add(o);
            }
        }
        return ords.size();
    }

    /**
     * 列表的期号是否连续（min..max 无洞），作为"期数可信"的判据。
     *
     * @param names  剧集名列表
     * @param labels 期标签
     * @return 期号连续返回 true；无期号条目也返回 false
     */
    private static boolean ordinalsContiguous(List<String> names, FeatureLabels labels) {
        if (names == null || names.isEmpty()) {
            return false;
        }
        Set<Integer> ords = new HashSet<>();
        for (String n : names) {
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels)) {
                continue;
            }
            int o = leadingOrdinalOf(n);
            if (o > 0) {
                ords.add(o);
            }
        }
        if (ords.isEmpty()) {
            return false;
        }
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        for (int v : ords) {
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        return (hi - lo + 1) == ords.size();
    }

    /**
     * 按「期标签 + 分段」在目标列表里找落点。
     *
     * <p>期标签是两侧对"同一期"的<b>显式</b>对应关系（内容词相同），比簇秩更可靠：
     * 它不受目标侧缺期影响——目标侧少了几期也不会让标签指错。
     * 先要同分段，找不到才退回同标签的任意分段（保持旧行为，避免整体失配）。</p>
     */
    private static int findIndexByFeatureLabel(String label, int wantPart,
                                               List<String> targetNames, FeatureLabels labels) {
        if (TextUtils.isEmpty(label) || targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        int fallback = -1;
        for (int i = 0; i < targetNames.size(); i++) {
            String n = targetNames.get(i);
            if (TextUtils.isEmpty(n) || !label.equals(featureLabelOf(n))) {
                continue;
            }
            if (isNonMainEntry(n, labels)) {
                continue;
            }
            if (normalizePart(extractPart(n)) == wantPart) {
                return i;
            }
            if (fallback < 0) {
                fallback = i;
            }
        }
        return fallback;
    }

    private static void collectFeatureLabels(List<String> names, FeatureLabels out) {
        if (names == null) {
            return;
        }
        // ★ 只有「孤立单期」的标签才算数 —— 它是某一期正片的别名
        //   （实测《披荆斩棘2026》豪华源「第2期一公挑战赛（上）」里的
        //   「一公挑战赛」只属于第 2 期；矩阵 R 组的「初舞台」「一公挑战赛」
        //   「二公挑战赛」…每期一个名字、各只覆盖 1 期）。
        //
        //   反之，**多期出现的栏目名是衍生**（实测《魔力歌先生》豪华源的
        //   「怼脸拍」覆盖 6 期、「超会变」7 期、「魔先堡」7 期、「唱享版」8 期，
        //   而真正片是裸的「第N期上/下」）。把它们收进标签表会让 isMainEntry
        //   反过来把所有衍生条目提升成正片 —— 该节目 360资源源正片数从 20
        //   虚增到 56、日期簇从 10 塌成 9，簇秩整体错位，切到隔壁期。
        //
        //   ★ 为什么用「孤立单期」而不是覆盖率：源站常常只更新到第 3 期
        //     （`第1期…第3期上/下` 就没了），此时「小日记」覆盖 [1,2,3]、
        //     覆盖率 100%，仍是每期都出的衍生栏目；而正片别名天然只属一期。
        //     覆盖率对这个源站形态完全失效，孤立性才是稳定判据。
        Map<String, Set<Integer>> hits = new HashMap<>();
        for (String n : names) {
            if (TextUtils.isEmpty(n) || NON_MAIN_FEATURE.matcher(n).find()) {
                continue;
            }
            EpisodeKey key = parse(n);
            if (key.domain != DOMAIN_ORDINAL || key.ordinal <= 0) {
                continue;
            }
            if (!isLeadingOrdinal(n)) {
                continue;
            }
            String lbl = featureLabelOf(n);
            if (TextUtils.isEmpty(lbl)) {
                continue;
            }
            Set<Integer> s = hits.get(lbl);
            if (s == null) {
                s = new HashSet<>();
                hits.put(lbl, s);
            }
            s.add(key.ordinal);
        }
        for (Map.Entry<String, Set<Integer>> en : hits.entrySet()) {
            // 只认「孤立单期」标签；覆盖 ≥2 期的一律是每期都出的衍生栏目
            if (en.getValue().size() == 1) {
                out.add(en.getKey(), en.getValue().iterator().next());
            }
        }
    }

    /**
     * 取名字里的"期标签"——剥掉日期、期号、尾部分段与标点后剩下的内容词。
     *
     * <pre>
     *   20260821一公挑战赛上   -> 一公挑战赛
     *   第2期一公挑战赛（上）  -> 一公挑战赛
     *   一公挑战赛（下）       -> 一公挑战赛   （三种写法归一，才能互相认领）
     *   20260815              -> ""          （纯日期，没有内容词）
     *   第4期上               -> ""
     * </pre>
     */
    private static String featureLabelOf(String name) {
        if (TextUtils.isEmpty(name)) {
            return "";
        }
        String work = BRACKET_CONTENT.matcher(name).replaceAll("");
        work = DATE_COMPACT.matcher(work).replaceAll("");
        work = DATE_SEPARATED.matcher(work).replaceAll("");
        work = EIGHT_DIGITS.matcher(work).replaceAll("");
        work = ORDINAL_ARABIC.matcher(work).replaceFirst("");
        work = ORDINAL_CHINESE.matcher(work).replaceFirst("");
        work = PART_TAIL.matcher(work).replaceAll("");
        work = MAIN_RESIDUE_JUNK.matcher(work).replaceAll("");
        work = SEASON_TAG.matcher(work).replaceAll("");   // ★ r42：季号不算内容词
        return work.trim();
    }

    /**
     * 带"期标签交叉引用"的正片判定：先走纯结构化判定，
     * 再认领"名字里的内容词恰好是某一期公共标签"的条目。
     *
     * @see #harvestFeatureLabels(List, List)
     */
    private static boolean isMainEntry(String name, FeatureLabels labels) {
        if (isMainFeatureEntry(name)) {
            return true;
        }
        if (labels == null || labels.isEmpty()) {
            return false;
        }
        if (NON_MAIN_FEATURE.matcher(name == null ? "" : name).find()) {
            return false;
        }
        return labels.contains(featureLabelOf(name));
    }

    private static boolean isNonMainEntry(String name, FeatureLabels labels) {
        return !isMainEntry(name, labels);
    }

    /**
     * 期号是否"领衔"——即期号（或纯序号）之前<b>没有压着中文内容词</b>。
     *
     * <p>这是区分正片与衍生内容最稳定的结构特征，且不会误伤以纯数字/字母命名的源：</p>
     * <ul>
     *   <li>{@code 第1期：初舞台（上）}、{@code 第2期一公挑战赛（上）} → 领衔 ✅</li>
     *   <li>{@code 第三季 第1期} → 前置的"第三季"属季号，剥离后仍领衔 ✅</li>
     *   <li>{@code 01}、{@code EP01} → 无中文内容词前缀 ✅（兼容纯序号命名的源）</li>
     *   <li>{@code 超前企划第2期}、{@code 预热直播第2期}、{@code 加更版第1期} → 前缀是内容词 ❌</li>
     * </ul>
     */
    private static boolean isLeadingOrdinal(String name) {
        if (TextUtils.isEmpty(name)) {
            return false;
        }
        String work = BRACKET_CONTENT.matcher(name).replaceAll("").trim();
        // ★ v99-r41：「日期 + 期号」复合名（{@code 20260906第2期上} / {@code 第2期20260906上}）。
        //   这类名字 parse 已归到 ORDINAL 域（r36 设计：日期与"第N期"同义，取期号以统一域）。
        //   但下面用 ORDINAL_ARABIC 找期号时，期号紧跟在 8 位日期之后，其左邻是数字
        //   ⇒ {@code (?<!\d)} 守卫把匹配挡掉 ⇒ start 保持 -1 ⇒ 跌进"纯序号兜底"，
        //   被 EIGHT_DIGITS 命中而 return false（判成【衍生】）。
        //   而语义完全相同的「包裹日期」写法（{@code 第20260906期上}）走 DATE 域被判成【正片】——
        //   同一集的两种写法被分成两类，跨域对齐的"正片/衍生属性一致"门禁会把正确候选过滤掉，
        //   locate 只能返回 -1（真机日志：20260906第2期上 → 第20260906期上 应落 15，实际落 0）。
        //   这里把日期视为"编号而非内容词"，剥掉日期后按正常前缀规则判定。
        Matcher dThenO = DATE_THEN_ORD.matcher(work);
        if (dThenO.find()) {
            if (!leadingPrefixOk(work.substring(0, dThenO.start()))) {
                return false;
            }
            return dateOrdMidIsClean(DATE_THEN_ORD_MID.matcher(work), 1);
        }
        Matcher oThenD = ORD_THEN_DATE.matcher(work);
        if (oThenD.find()) {
            if (!leadingPrefixOk(work.substring(0, oThenD.start()))) {
                return false;
            }
            return dateOrdMidIsClean(ORD_THEN_DATE_MID.matcher(work), 2);
        }
        int start = -1;
        Matcher arabic = ORDINAL_ARABIC.matcher(work);
        if (arabic.find()) {
            start = arabic.start();
        }
        Matcher chinese = ORDINAL_CHINESE.matcher(work);
        if (chinese.find() && (start < 0 || chinese.start() < start)) {
            start = chinese.start();
        }
        if (start < 0) {
            // 无"期/集"后缀的纯序号命名（01 / EP01 / Part 1）：数字前无中文内容词即为正片。
            // 8 位数字属日期语义，不在此判定（由日期分支处理）。
            if (EIGHT_DIGITS.matcher(work).find()) {
                return false;
            }
            String prefix = work.replaceAll("[0-9]+.*$", "");
            return !HAS_CJK.matcher(prefix).find();
        }
        String prefix = work.substring(0, start);
        return leadingPrefixOk(prefix);
    }

    /**
     * ★ v99-r41：「日期 ↔ 期号」之间的中段是否干净（干净 = 正片）。
     *
     * <p>干净：{@code 20260906第2期上}、{@code 20260830第1期上}（日期与期号紧邻）。<br>
     * 不干净：{@code 20260902大放送第1期}、{@code 20260829企划第2期}、{@code 20260907加更版第2期}
     * —— 中段是中文内容词，说明这是衍生栏目而非当期正片。</p>
     *
     * <p><b>为什么必须判</b>：若不判，{@code 20260902大放送第1期} 会被判成正片，
     * 而语义相同的目标写法 {@code 20260902闺女生活盲盒大放送第1期} 因含"盲盒"被判成衍生，
     * 两侧属性不一致 ⇒ 跨域对齐的"属性一致"门禁把唯一正确候选过滤掉 ⇒ 模糊匹配落到索引 0。</p>
     *
     * @param midGroup 中段所在的捕获组下标（两个 Pattern 的组序不同）
     */
    private static boolean dateOrdMidIsClean(Matcher mid, int midGroup) {
        if (!mid.find()) {
            return true;                        // 理论上不会走到（外层已确认同形匹配）
        }
        String s = mid.group(midGroup);
        return TextUtils.isEmpty(s) || !HAS_CJK.matcher(s).find();
    }

    /**
     * ★ v99-r41：期号之前的"前缀"是否允许（允许 = 期号领衔 = 正片）。
     *
     * <p>季号（{@code 第三季 第1期}）允许；含中文内容词（{@code 超前营业第2期}）不允许。</p>
     */
    private static boolean leadingPrefixOk(String prefix) {
        if (TextUtils.isEmpty(prefix)) {
            return true;
        }
        if (SEASON_PREFIX.matcher(prefix).matches()) {
            return true;
        }
        return !HAS_CJK.matcher(prefix).find();
    }

    /**
     * 剥离日期、尾部分段与标点，返回残余文本（用于结构化正片判定）。
     * 残余为空 = 名字只由"日期（+上/下）"构成 = 正片。
     */
    private static String stripMainResidue(String name) {
        if (TextUtils.isEmpty(name)) {
            return "";
        }
        String work = BRACKET_CONTENT.matcher(name).replaceAll("");
        // ★ r140：`20261022-01` 整体当作「纯日期域」——先把「日期-序号」整段剥掉。
        //   否则残余的 "01" 会让它被判成非正片（真机《后会友期》因此 nonMainSafe 恒 -1）。
        work = DATE_INDEX_SEQ.matcher(work).replaceAll("");
        work = DATE_COMPACT.matcher(work).replaceAll("");
        work = DATE_SEPARATED.matcher(work).replaceAll("");
        work = EIGHT_DIGITS.matcher(work).replaceAll("");
        work = PART_TAIL.matcher(work).replaceAll("");
        work = MAIN_RESIDUE_JUNK.matcher(work).replaceAll("");
        work = SEASON_TAG.matcher(work).replaceAll("");   // ★ r42：季号不算内容词
        return work.trim();
    }

    /**
     * 提取非正片条目的"系列词"，用于判断两条非正片是否属于同一系列。
     *
     * <p><b>为什么需要它</b>：用户正在看「重温经典2」时切源，新源若写
     * 「回顾往期2」，两者期数相同但<b>节目板块可能完全不同</b>——
     * 把前者对到后者是危险的猜测。只有当两者共享同一个标记词
     * （都是"重温"或都是"回顾"）才认为是同一系列，可以互配。</p>
     *
     * <p>实现：按词表顺序，取<b>第一个</b>命中的标记词作为系列词。
     * 「重温经典2」→「重温」；「精彩回顾3」→「回顾」；
     * 「第2期加更」→「加更」。返回 null 表示不是非正片。</p>
     *
     * <p><b>为什么取第一个而不是全部</b>：「重温经典」同时含"重温"和"经典"，
     * 视为"重温"系列即可——只要能区分「重温经典N」与「回顾往期N」就够，
     * 再细分没有实际收益。</p>
     *
     * @param name 条目名
     * @return 系列词；不是非正片时返回 null
     */
    public static String nonMainFeatureToken(String name) {
        if (TextUtils.isEmpty(name)) {
            return null;
        }
        Matcher m = NON_MAIN_FEATURE.matcher(name);
        return m.find() ? m.group() : null;
    }

    /**
     * ★ r117：把非正片条目的系列词归一到<b>同一个规范系列名</b>，用于判断两条非正片是否"同一系列"。
     *
     * <p>背景：{@link #nonMainFeatureToken} 只返回正则里命中的第一个词根，写法稍变就不相等
     * （{@code 直拍REACTION} 得「直拍」而 {@code 直拍机位} 得「直拍机位」；{@code 舞台纯享}
     * 与 {@code 纯享} 也不同；更要命的是 {@code 特别加更} 与 {@code 加更} 都命中「加更」，
     * 会被当成同一系列 —— 正是 r117 要修的错切）。本方法按用户 2026-10-30 确认的等价口径归一。</p>
     *
     * <p>等价口径：直拍≡直拍REACTION≡直拍机位→「直拍」；纯享≡纯享版≡舞台纯享≡纯享典藏→「纯享」；
     * 加更≡加更版→「加更」；超前≡超前营业≡超前企划→「超前」；<b>特别加更 独立</b>；
     * 其余按命中词根原样返回（彩蛋、会员版、发布会、熟人局… 各自独立）。</p>
     *
     * @param name 集名
     * @return 规范系列名；当前条目不是可识别的非正片时返回 {@code null}
     */
    public static String canonicalNonMainSeries(String name) {
        String tok = nonMainFeatureToken(name);
        if (tok == null) {
            return null;
        }
        // 特别加更 ≠ 加更：必须优先于「加更」判定（两者都含"加更"）
        if (name.contains("特别加更")) {
            return "特别加更";
        }
        // 直拍家族
        if ("直拍".equals(tok) || "直拍机位".equals(tok) || "REACTION".equalsIgnoreCase(tok)) {
            return "直拍";
        }
        // 纯享家族
        if ("纯享".equals(tok) || "舞台纯享".equals(tok) || "纯享典藏".equals(tok)) {
            return "纯享";
        }
        // 超前家族
        if ("超前".equals(tok)) {
            return "超前";
        }
        // 加更家族（含 加更版）
        if ("加更".equals(tok)) {
            return "加更";
        }
        return tok;
    }

    /**
     * 判断列表是否由<b>日期域</b>主导（日期条目占比 ≥ 序号条目）。
     *
     * <p>用于反向跨域的前置检查：只有目标源主要是日期式写法时，
     * "期数 → 日期"的反查才有意义。</p>
     *
     * @param names 集名列表
     * @return true 表示日期域主导
     */
    public static boolean isDateDominated(List<String> names) {
        if (names == null || names.isEmpty()) {
            return false;
        }
        int dateCount = 0;
        int ordinalCount = 0;
        for (String name : names) {
            EpisodeKey k = parse(name);
            if (k.domain == DOMAIN_DATE) {
                dateCount++;
            } else if (k.domain == DOMAIN_ORDINAL) {
                ordinalCount++;
            }
        }
        return dateCount > 0 && dateCount >= ordinalCount;
    }

    /**
     * 取列表中<b>第一个</b>日期域条目的日期串（YYYYMMDD）。
     *
     * <p>用途：反向跨域扫描需要一个锚点日期。列表首个日期必然属于本季节目，
     * 从它出发前后扫描最容易命中目标期数。</p>
     *
     * @param names 集名列表
     * @return 日期串；没有日期域条目时返回空串
     */
    public static String firstDate(List<String> names) {
        if (names == null) {
            return "";
        }
        // ★ 优先取「正片」日期。
        //   原实现只取首条含日期的条目；但目标源列表常以「回顾特辑 / 先导片」
        //   开头（如量子资源首条 `20260401回顾特辑`）。若拿它做锚点，
        //   反向扫描的步进基准会整体偏移，甚至因星期几错开而彻底查不到。
        //   因此先扫一遍取非特辑的正片日期，取不到时再回退原行为。
        String firstNonFeature = "";
        for (String name : names) {
            EpisodeKey k = parse(name);
            if (k.domain == DOMAIN_DATE && k.ordinal > 0) {
                if (firstNonFeature.isEmpty() && !isNonMainFeature(name)) {
                    firstNonFeature = String.valueOf(k.ordinal);
                }
            }
        }
        if (!firstNonFeature.isEmpty()) {
            return firstNonFeature;
        }
        for (String name : names) {
            EpisodeKey k = parse(name);
            if (k.domain == DOMAIN_DATE && k.ordinal > 0) {
                return String.valueOf(k.ordinal);
            }
        }
        return "";
    }

    /**
     * <b>抽取集名中的 8 位播出日期</b>（YYYYMMDD），没有则返回 -1。
     *
     * <p><b>为什么需要它（而不是用 {@link #parse} 的 domain）</b>：
     * 站点存在 {@code 第20260404期上} 这种<b>"期数式里嵌了日期"</b>的写法。
     * 由于 {@link #parse} 采用<b>日期优先</b>策略，这类条目会被判为
     * {@link #DOMAIN_DATE}，于是 {@link #findIndexByEpisode} 里
     * {@code key.domain != DOMAIN_ORDINAL} 的判据会把它<b>整条跳过</b>：
     * 反向换算好不容易查到日期 {@code D}，却在目标源里<b>永远找不到落点</b>。</p>
     *
     * <p>本方法只看"这条名字里有没有合法日期"，与 domain 判定解耦，
     * 因此 {@code 20260404上}、{@code 第20260404期}、{@code 第20260404期上}
     * 三种写法都能被统一识别为 {@code 20260404}——
     * 这正是跨命名风格落位的基础。</p>
     *
     * @param name 集名
     * @return YYYYMMDD 整数；无日期返回 -1
     */
    public static int dateOf(String name) {
        if (TextUtils.isEmpty(name)) {
            return -1;
        }
        Matcher compact = DATE_COMPACT.matcher(name);
        if (compact.find()) {
            return buildDateOrdinal(compact.group(1), compact.group(2), compact.group(3));
        }
        Matcher separated = DATE_SEPARATED.matcher(name);
        if (separated.find()) {
            return buildDateOrdinal(separated.group(1), separated.group(2), separated.group(3));
        }
        // ★ r164：E{序号}.{日期}（如 E05.200202 → 2020-02-02），与 parseLegacy 同步识别。
        int epDate = epPrefixedDateOf(name);
        if (epDate > 0) {
            return epDate;
        }
        // ★ r103：6 位 YYMMDD（年份只写后两位），与 parse 同步识别。
        int sixDate = sixDigitDateOrdinal(name);
        if (sixDate > 0) {
            return sixDate;
        }
        return -1;
    }

    /** ★ r218：判定「这条名字是否带明显内容词」的中文字数门槛（纯期号/纯日期条目为 0~2）。 */
    private static final int CROSS_AXIS_CONTENT_MIN = 3;

    /**
     * ★ r218：去掉「日期 / 期号 / 分集 / 版本」这类结构字之后，还剩多少个中文字符。
     *
     * <p>用来区分两类条目：</p>
     * <ul>
     *   <li><b>纯索引式</b>：{@code 第20260427期}、{@code 第2期}、{@code 20260427}、{@code 第2期上}
     *       —— 结构字剥完剩 0；</li>
     *   <li><b>期内衍生式</b>：{@code 第20260427期十亿吨跑男的料} —— 剩「十亿吨跑男的料」7 个字。</li>
     * </ul>
     *
     * <p><b>为什么不用正则</b>：本类已有 {@code HAS_CJK} 等静态 pattern，但本方法要的是
     * 「剥掉若干单字后计数」，用 {@code replaceAll} 反而引入 O(n) 堆分配与正则维护成本；
     * 逐字符扫描更直白、零分配。</p>
     *
     * <p><b>为什么「结构字」表要含衍生词单字</b>（加更/超前/纯享/直拍/花絮/预告）：这些词本身
     * 已由 {@link #isNonMainEntryName(String)} 归类，这里只需要它们不把「是否带内容词」
     * 的计数抬高，避免把『加更版』当成内容词丰富的衍生标题。</p>
     */
    public static int nonOrdinalCjkLength(String name) {
        if (TextUtils.isEmpty(name)) {
            return 0;
        }
        int n = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < '\u4e00' || c > '\u9fa5') {
                continue;          // 数字 / 字母 / 符号不承载内容词
            }
            if (isStructuralChar(c)) {
                continue;
            }
            n++;
        }
        return n;
    }

    /** 结构字：出现在「第N期 / 上中下 / 正片 / 加更 / 超前 / 纯享 / 直拍 / 花絮 / 预告」里的字。 */
    private static boolean isStructuralChar(char c) {
        switch (c) {
            case '第':
            case '期':
            case '集':
            case '话':
            case '回':
            case '篇':
            case '上':
            case '中':
            case '下':
            case '正':
            case '片':
            case '加':
            case '更':
            case '超':
            case '前':
            case '纯':
            case '享':
            case '直':
            case '拍':
            case '花':
            case '絮':
            case '预':
            case '告':
            case '版':
                return true;
            default:
                return false;
        }
    }

    /**
     * ★ r218：「日期式 expected → 纯期号式 current」这种跨轴映射是否可信。
     *
     * <p><b>为什么需要这道门禁</b>：真机 1113 日志里，用户在看</p>
     * <pre>
     *   expected = 第20260427期十亿吨跑男的料   （api_6 / 20260427 这一期的加更）
     *   current  = 第2期                      （切到 Clun 后被落到的位置）
     * </pre>
     * <p>而同一部片在 api_6 的列表里写着 {@code 20260501第2期} —— 即互译结果<b>整体偏移一期</b>。
     * 更麻烦的是调用方 {@code confirmSameEpisodeInList} 用同一个 {@link #findIndex} 做「自证」：
     * 定位到哪一条就认为哪一条是对的，于是定位器和守卫<b>一起错、守卫形同虚设</b>。</p>
     *
     * <p><b>本方法的口径</b>：只对「带明显内容词的日期式条目 × 纯期号式条目」这一种跨轴组合
     * 判为不可信，其余情况一律返回 true（不受本门禁影响）：</p>
     * <ul>
     *   <li>{@code 第20260427期 × 20260427}（两侧都是日期式）→ true，交给既有严格判定；</li>
     *   <li>{@code 第2期 × 第2期}（两侧都是纯期号）→ true；</li>
     *   <li>{@code 第20260427期 × 第2期}（expected 无内容词）→ true，允许互译；</li>
     *   <li>{@code 第20260427期十亿吨跑男的料 × 第2期} → <b>false</b>：期内衍生的期号↔日期
     *       互译没有任何可靠依据，宁可拒绝（与 r117「宁不切也不猜」一致）。</li>
     * </ul>
     */
    public static boolean isCrossAxisMappingTrusted(String expected, String current) {
        boolean crossAxis = dateOf(expected) > 0
                && dateOf(current) <= 0
                && extractOrdinal(current) > 0;
        if (!crossAxis) {
            return true;
        }
        return nonOrdinalCjkLength(expected) < CROSS_AXIS_CONTENT_MIN;
    }

    /**
     * 用「目标源自己的日期序列」把日期换算成本源口径的序号，再落位。
     *
     * <p><b>为什么需要它（关键修复）</b>：联网查到的期数来自第三站点
     * （{@code zyshow.net} 的 {@code /dl/{slug}/v/{date}.html} 页面标题），
     * 该站点的「第N期」按<b>自然周</b>编号；而 app 侧源（jisu / 360zy 等）
     * 的「第N期」按<b>播出次数</b>编号。两者量纲不同，直接套用必然错配。</p>
     *
     * <pre>
     *   实测（哈哈哈哈哈第六季）：
     *   日期        播出序号   站点周序号   源内落点
     *   ─────────────────────────────────────────────
     *   20260404       1          1       第1期上
     *   20260405       2          1       第1期下
     *   20260406       3          2       第2期上
     *   20260409       4          2       第3期上
     *   20260411       5          2       第5期上   ← 站点说"第2期"，实为第5期
     * </pre>
     *
     * <p>用户观测到的现象正是这个错配：在 {@code 第20260411期} 切源，
     * 落到 {@code 第2期上}——因为站点把 20260411 归入第 2 个自然周。</p>
     *
     * <p><b>本方法的做法</b>：不理会站点的绝对期数，改为<b>用目标源自身的
     * 日期序列做锚</b>——列出目标源里所有<i>带日期的条目</i>，按日期升序排，
     * 求出 {@code date} 在这条序列里的秩（0 起），再取目标源里第
     * {@code rank} 个<b>序号域</b>条目。这样一来：
     * <ul>
     *   <li>不依赖任何外部服务；</li>
     *   <li>口径由目标源自己定义，天然一致；</li>
     *   <li>目标源混入特辑/回顾时，只有"带日期的正片"参与排名，
     *       非正片不会挤占名次。</li>
     * </ul>
     *
     * @param date        已知播出日期（YYYYMMDD）
     * @param names       目标源集名列表
     * @param currentName 当前在播集名（保持正片/非正片口径），可为 null
     * @return 命中下标；无法建立锚定关系时返回 -1
     */
    public static int findIndexByDateAnchor(String date, List<String> names, String currentName) {
        if (TextUtils.isEmpty(date) || names == null || names.isEmpty()) {
            return -1;
        }
        int target;
        try {
            target = Integer.parseInt(date.trim());
        } catch (Throwable t) {
            return -1;
        }
        // 第一优先：目标源里直接存在该日期的条目 → 直接落位（最可靠）
        int exact = findIndexByDate(date, names, currentName);
        if (exact >= 0) {
            return exact;
        }
        // 否则：按"目标源自己带日期的正片序列"求秩，映射到期数序号
        final boolean curIsNonMain = isNonMainFeature(currentName);
        final String curToken = curIsNonMain ? nonMainFeatureToken(currentName) : null;

        // 收集目标源中所有"带日期的正片"的日期，升序
        List<Integer> dated = new ArrayList<>();
        for (String n : names) {
            if (TextUtils.isEmpty(n)) continue;
            int d = dateOf(n);
            if (d <= 0) continue;
            if (isNonMainFeature(n)) continue;   // 非正片不参与排名
            dated.add(d);
        }
        if (dated.size() < 2) {
            return -1;   // 锚点太少，无法建立可信映射
        }
        java.util.Collections.sort(dated);
        // 去重后求秩
        List<Integer> uniq = new ArrayList<>();
        for (int d : dated) {
            if (uniq.isEmpty() || uniq.get(uniq.size() - 1) != d) uniq.add(d);
        }
        int rank = uniq.indexOf(target);
        if (rank < 0) {
            // date 不在目标源的日期序列里：用"≤date 的条数"近似秩，避免越界
            rank = 0;
            for (int d : uniq) {
                if (d <= target) rank++;
            }
            if (rank <= 0) return -1;
            rank -= 1;
        }
        // 在目标源里取第 rank 个"序号域且为正片"的条目
        int seen = 0;
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            if (TextUtils.isEmpty(n)) continue;
            EpisodeKey key = parse(n);
            if (key.domain != DOMAIN_ORDINAL || key.ordinal <= 0) continue;
            if (isNonMainFeature(n)) continue;    // 正片口径：跳过特辑/回顾
            if (seen == rank) {
                // 口径一致性：当前是非正片时，此处按位置映射到正片是合理的
                // （目标源没有对应非正片时的最佳近似），因此不做额外限制。
                return i;
            }
            seen++;
        }
        // 序号域条目不足 rank+1 条 → 越界，返回最后一条
        if (seen > 0) {
            for (int i = names.size() - 1; i >= 0; i--) {
                String n = names.get(i);
                if (TextUtils.isEmpty(n)) continue;
                EpisodeKey key = parse(n);
                if (key.domain == DOMAIN_ORDINAL && key.ordinal > 0 && !isNonMainFeature(n)) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * 同日多段对齐：跨天分段的期，按「日期顺序 + 分集后缀」精确落位。
     *
     * <p><b>场景（实测）</b>：一个「期」在日期式源里可能<b>跨越两天</b>——
     * 综艺把一期的上/下两段分两天播出：</p>
     * <pre>
     *   当前源（期数式）        目标源（日期式）
     *   ──────────────────────────────────────────
     *   第2期上          ←→      20260411上
     *   第2期下          ←→      20260412下
     * </pre>
     *
     * <p><b>为什么原有的 {@link #findIndexByDate} 不够</b>：它只接受<b>单个</b>日期，
     * 且分集口径只在该日期内部比较。反查若先扫到 {@code 20260412}，
     * 就只能在 {@code 20260412} 内挑分段，于是"第2期上"落到 {@code 20260412上}（错），
     * 而正确答案是 {@code 20260411上}。</p>
     *
     * <p><b>本方法的做法</b>：接收<b>属于同一期的全部日期</b>（升序），
     * 再按以下优先级落位：</p>
     * <ol>
     *   <li><b>按分段对齐</b>：把当前名的分段（上/中/下）映射到日期序列的对应位置。
     *       一段分两天时 上→第1天、下→第2天；三段时 上→第1天、中→第2天、下→第3天。</li>
     *   <li>若该日期在目标源里没有匹配分段的条目，退而求其次取该日期任意正片条目。</li>
     *   <li>仍无果则按日期顺序返回第一个能在目标源中找到的日期。</li>
     * </ol>
     *
     * @param dates       属于同一期的日期列表（升序，YYYYMMDD）
     * @param names       目标源集名列表
     * @param currentName 当前在播集名（提供分段信息），可为 null
     * @return 命中下标；未命中返回 -1
     */
    public static int findIndexByDates(java.util.List<String> dates, List<String> names, String currentName) {
        if (dates == null || dates.isEmpty() || names == null || names.isEmpty()) {
            return -1;
        }
        // 日期去重升序，保证下标稳定
        java.util.List<String> sorted = new java.util.ArrayList<>();
        for (String d : dates) {
            if (!TextUtils.isEmpty(d) && !sorted.contains(d)) {
                sorted.add(d);
            }
        }
        if (sorted.isEmpty()) {
            return -1;
        }
        java.util.Collections.sort(sorted);

        final int wantPart = normalizePart(extractPart(currentName));
        final boolean curKnown = !TextUtils.isEmpty(currentName);
        final boolean curIsNonMain = curKnown && isNonMainFeature(currentName);
        final String curToken = curIsNonMain ? nonMainFeatureToken(currentName) : null;

        // ① 分段对齐：把分段映射到日期序号
        //    一段(上)→第1天；两段(上/下)→上=第1天、下=第2天；
        //    三段(上/中/下)→依次对应第1/2/3天。
        int daySlot = -1;
        if (curKnown) {
            if (wantPart == PART_UP) {
                daySlot = 0;
            } else if (wantPart == PART_MIDDLE) {
                daySlot = 1;
            } else if (wantPart == PART_DOWN) {
                // 下段：若只有 2 天 → 第2天；若有 3 天及以上 → 最后一天
                daySlot = sorted.size() >= 3 ? sorted.size() - 1 : Math.min(1, sorted.size() - 1);
            }
        }
        if (daySlot >= 0 && daySlot < sorted.size()) {
            int hit = pickInDate(sorted.get(daySlot), names, currentName, wantPart,
                    curKnown, curIsNonMain, curToken);
            if (hit >= 0) {
                return hit;
            }
        }
        // ②★ 分段兜底：期望的那一天在目标列表里不存在时（典型：站点说一期跨两天，
        //   但源侧把这两天压缩成同一天的上/下），不能直接取首个命中。
        //   否则"第N期下"会退化到"第N期上"的位置。
        //   做法：在目标列表里实际存在的日期中，按分段顺序定位（下段取该日期的最后一段）。
        if (curKnown && daySlot > 0) {
            // 按升序依次尝试实际存在的日期，找到最后一个"能落位且分段不是上段"的
            int lastResort = -1;
            for (String d : sorted) {
                // 该日期在目标列表里是否真实存在
                boolean exists = false;
                for (String n : names) {
                    if (!TextUtils.isEmpty(n) && dateOf(n) == parseIntSafe(d)) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    continue;
                }
                int hit = pickInDate(d, names, currentName, wantPart,
                        curKnown, curIsNonMain, curToken);
                if (hit >= 0) {
                    return hit;
                }
                // 记下该日期的最后一个合法下标作为最后兜底
                if (lastResort < 0) {
                    lastResort = findIndexByDate(d, names, currentName);
                }
            }
            if (lastResort >= 0) {
                return lastResort;
            }
        }
        // ② 按日期顺序，逐个日期尝试（口径放宽：接受该日期的任意正片）
        for (String d : sorted) {
            int hit = findIndexByDate(d, names, currentName);
            if (hit >= 0) {
                return hit;
            }
        }
        // ③ 最后：忽略口径，只按日期取首个匹配
        for (String d : sorted) {
            int hit = findIndexByDate(d, names, null);
            if (hit >= 0) {
                return hit;
            }
        }
        return -1;
    }

    /**
     * 在<b>指定日期</b>的条目里，按分段口径挑一个下标。
     *
     * @return 下标；无匹配返回 -1
     */
    private static int pickInDate(String date, List<String> names, String currentName, int wantPart,
                                  boolean curKnown, boolean curIsNonMain, String curToken) {
        int target;
        try {
            target = Integer.parseInt(date.trim());
        } catch (Throwable t) {
            return -1;
        }
        int fallback = -1;
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            if (TextUtils.isEmpty(n) || dateOf(n) != target) {
                continue;
            }
            boolean nonMain = isNonMainFeature(n);
            if (curKnown) {
                if (curIsNonMain) {
                    // 当前是非正片：优先同词非正片
                    if (nonMain && curToken != null && curToken.equals(nonMainFeatureToken(n))) {
                        return i;
                    }
                } else {
                    // 当前是正片：跳过一切非正片
                    if (nonMain) {
                        continue;
                    }
                }
            } else if (nonMain) {
                // 口径未知：优先正片
                if (fallback < 0) {
                    fallback = i;
                }
                continue;
            }
            // 分段一致性：无后缀 ≡ 上
            if (normalizePart(extractPart(n)) == wantPart) {
                return i;
            }
            if (fallback < 0) {
                fallback = i;
            }
        }
        return fallback;
    }

    /**
     * 离线跨域对齐：把"期数式集名"与"日期式集名"对应起来（第2-c层，
     * 跨域换算直连失败时的本地兜底）。
     *
     * <p><b>为什么需要它</b>：跨域换算的权威层是直连站点（{@link EpisodeOnlineResolver}），
     * 但站点可能被墙/超时/节目不在 slug 表内。此前直连失败后只能裸用旧源下标兜底，
     * 而两源列表构成不同（目标源常混入特辑/花絮），裸下标会静默切到错误条目——
     * 实测案例：旧源「第5期上」（下标27）切到目标源下标27 的「20260508泳池特辑」，
     * 而正确答案是「20260502上」（第5期）。</p>
     *
     * <h3>三层策略（从强到弱，任一命中即返回）</h3>
     *
     * <p><b>第 0 层 · 正片序列位置映射</b>：同一档节目的两份源列表，其"正片集合"
     * 必然一一对应且同序，因此当两侧正片条目数相同时，第 k 个正片 ↔ 第 k 个正片。
     * 这条不变量不依赖"期"的概念，一次覆盖一大类场景：一期一条 / 上·下 / 上·中·下、
     * 目标源不写分段（裸日期）、两侧分段写法不一致，以及<b>日更、周双更</b>这类
     * 相邻日期间隔过小（≤{@link #CLUSTER_GAP_DAYS}）导致"正片全被并成一个簇"、
     * 簇法彻底失效的节目。</p>
     *
     * <p><b>第 1 层 · 期标签锚定</b>：同一期在两侧常带相同的内容词——
     * 期数式源写 {@code 第2期一公挑战赛（上）}，日期式源写 {@code 20260821一公挑战赛上}，
     * 内容词 {@code 一公挑战赛} 就是它的公共标签。标签是两侧对"同一期"的<b>显式</b>对应，
     * 落位<b>不受一侧缺期影响</b>，因此优先于簇秩。用 ordinal 一致性守卫：标签若明确
     * 属于另一期则不采纳，避免张冠李戴。</p>
     *
     * <p><b>第 2 层 · 簇秩 + 绝对日期外推</b>：综艺列表里正片按"期"成簇出现，
     * 簇与簇之间隔着非正片条目或超过 {@link #CLUSTER_GAP_DAYS} 天的播出间隔
     * （同期的上/下分段通常相邻 0~2 天）：</p>
     * <pre>
     *   dytt 源（日期式）                  期簇
     *   ────────────────────────────────────────
     *   20260401回顾特辑                  （非正片）
     *   20260404上 / 20260405下           簇0 = 第1期
     *   20260406加更 / 特辑…              （非正片，分隔回）
     *   20260411上 / 20260412下           簇1 = 第2期
     *   …
     *   20260502上 / 20260503下           簇4 = 第5期  ←「第5期上」落这里
     * </pre>
     * <p>簇序是"列表内相对次序"，与日期绝对数值无关——即使源站把年份整体错标
     * （真实案例：把 20260502 写成 20250502），簇序依然正确，按日期值比对反而必败。</p>
     *
     * <p><b>缺期修正</b>：簇秩假设"第 N 期 = 第 N-1 个簇"，一旦某一源缺了中间的期，
     * 后续所有期都会整体前移/后移。因此本方法比较<b>两侧期集合的规模</b>
     * （见 {@link #ordinalSpan(List, FeatureLabels)}）：规模不一致即说明缺期，
     * 此时改用基于绝对日期的"首播日 + 7×(N-1)"外推——它按日期落位，
     * 不受列表缺项影响。规模一致时仍用簇秩（对隔周更等非严格周更节目更稳）。</p>
     *
     * <p><b>两个方向</b>：</p>
     * <ul>
     *   <li>期数式当前集 → 日期式目标；</li>
     *   <li>日期式当前集 → 期数式目标。</li>
     * </ul>
     *
     * <p><b>宁缺毋滥</b>：当前集是非正片、无法解析、或对应关系建立不起来时一律返回 -1，
     * 交由调用方原有兜底，绝不无依据猜测。</p>
     *
     * <p><b>期标签交叉引用</b>：见 {@link #harvestFeatureLabels(List, List)}。
     * 抽不到标签时返回空集合，行为与旧版完全一致。</p>
     *
     * @param currentName  当前在播集名（旧源）
     * @param sourceIndex  当前集在旧源列表中的下标
     * @param sourceNames  旧源剧集名列表（必须是旧源的列表，不能传新源已加载后的列表）
     * @param targetNames  新源剧集名列表
     * @return 新源下标；无法可靠对齐返回 -1
     */
    public static int alignByMainFeatureRank(String currentName, int sourceIndex,
                                             List<String> sourceNames, List<String> targetNames) {
        return alignByMainFeatureRank(null, currentName, sourceIndex, sourceNames, targetNames);
    }

    /**
     * ★ r151：跨源「同日内容标签」共识。
     *
     * <p>真实源里同一天的非正片/特辑经常只有部分线路写了内容词：</p>
     * <pre>
     *   dytt:  20260820选歌组队下
     *   ukzy:  第20260820期一公选歌组队下
     *   目标:  一公选歌组队（下）      ← 目标列表可能没有日期
     * </pre>
     * <p>当前源「第20260820期下」没有内容词时，日期簇秩会把 8/20 算成第1期下。
     * 官方节目表（Baidu Baike 67924554）第1期 8/15-16、第2期 8/21-22；8/20 不在正期表内，
     * 是一公选歌组队特辑，因此目标侧应落「一公选歌组队（上/下）」。
     * 这里从本剧已累积的所有线路（KNOWN_LISTS）+ 当前源里收集同一天、非衍生的内容词，
     * 再去目标列表找同内容词 + 同分段的唯一候选；找不到或出现多个候选一律返回 -1，
     * 保持「宁可不切，不可切错」。</p>
     */
    private static int alignByDateContentConsensus(String showKey, String currentName,
                                                   List<String> sourceNames, List<String> targetNames) {
        if (TextUtils.isEmpty(currentName) || targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        EpisodeKey cur = parse(currentName);
        if (cur.domain != DOMAIN_DATE || cur.ordinal <= 0) {
            return -1;
        }
        final int curDay = cur.ordinal;
        final int curPart = normalizePart(extractPart(currentName));
        java.util.LinkedHashSet<String> tokens = new java.util.LinkedHashSet<>();
        addDateContentToken(tokens, currentName, curDay);
        if (sourceNames != null) {
            for (String n : sourceNames) {
                addDateContentToken(tokens, n, curDay);
            }
        }
        if (!TextUtils.isEmpty(showKey)) {
            List<List<String>> known = KNOWN_LISTS.get(showKey.trim());
            if (known != null) {
                synchronized (known) {
                    for (List<String> list : known) {
                        if (list == null) continue;
                        for (String n : list) {
                            addDateContentToken(tokens, n, curDay);
                        }
                    }
                }
            }
        }
        if (tokens.isEmpty()) {
            return -1;
        }
        int exact = -1;
        int exactCount = 0;
        int loose = -1;
        int looseCount = 0;
        for (int i = 0; i < targetNames.size(); i++) {
            String tn = targetNames.get(i);
            if (TextUtils.isEmpty(tn) || isNonMainFeature(tn)) {
                continue;
            }
            int tp = normalizePart(extractPart(tn));
            if (curPart != PART_NONE && tp != PART_NONE && tp != curPart) {
                continue;
            }
            String tl = featureLabelOf(tn);
            if (TextUtils.isEmpty(tl)) {
                continue;
            }
            for (String tok : tokens) {
                if (tok.equals(tl)) {
                    if (exact != i) {
                        exact = i;
                        exactCount++;
                    }
                    break;
                }
                if (tok.length() >= 2 && tl.length() >= 2
                        && (tok.contains(tl) || tl.contains(tok))) {
                    if (loose != i) {
                        loose = i;
                        looseCount++;
                    }
                    break;
                }
            }
        }
        if (exactCount == 1) {
            return exact;
        }
        if (exactCount > 1) {
            return -1;
        }
        return looseCount == 1 ? loose : -1;
    }

    /** 收集同一天、非衍生条目的内容词（供 {@link #alignByDateContentConsensus} 使用）。 */
    private static void addDateContentToken(java.util.Set<String> tokens, String name, int day) {
        if (tokens == null || TextUtils.isEmpty(name) || day <= 0) {
            return;
        }
        if (dateOf(name) != day || isNonMainFeature(name)) {
            return;
        }
        String label = featureLabelOf(name);
        if (TextUtils.isEmpty(label)) {
            return;
        }
        label = label.trim();
        if (label.length() < 2 || !HAS_CJK.matcher(label).find()) {
            return;
        }
        tokens.add(label);
    }

    /**
     * 带剧名（showKey）的重载（r122）：日期表按剧名隔离，事实/外推均读写该剧的日期表。
     * showKey 为空时退化为"无表"（等价旧版无事实的冷启动），不抛异常。
     */
    public static int alignByMainFeatureRank(String showKey, String currentName, int sourceIndex,
                                             List<String> sourceNames, List<String> targetNames) {
        if (TextUtils.isEmpty(currentName) || sourceNames == null || targetNames == null
                || sourceNames.isEmpty() || targetNames.isEmpty()) {
            return -1;
        }
        if (sourceIndex < 0 || sourceIndex >= sourceNames.size()) {
            return -1;
        }
        // 期标签交叉引用：把两侧源站对"同一期"的不同写法互相认领起来。
        // 例：期数式源「第2期一公挑战赛（上）」↔ 日期式源「20260821一公挑战赛上」。
        // 只做完全相等匹配；两侧都没有"期号领衔 + 内容词"时返回空集合，行为与旧版一致。
        final FeatureLabels labels = harvestFeatureLabels(sourceNames, targetNames);
        // 非正片（加更/花絮/特辑/超前企划/观演区/直拍…）不参与秩对齐：
        // 它们与"期"没有稳定的对应关系，硬对齐必然错位。
        // 这里用"结构化正片判定"，覆盖关键词表列不全的衍生命名。
        if (isNonMainEntry(currentName, labels)) {
            return -1;
        }

        // ★ r151：跨源「同日内容标签」共识（必须先于第0层的条数相等/前缀映射）。
        //   典型：dytt「20260820选歌组队下」+ ukzy「第20260820期一公选歌组队下」
        //   → 目标 Clun「一公选歌组队（下）」；当前源「第20260820期下」本身没有内容词。
        //   只认同日、同分段且唯一命中的内容词，命中不了就继续走原有各层。
        int byDateContent = alignByDateContentConsensus(showKey, currentName, sourceNames, targetNames);
        if (byDateContent >= 0) {
            return byDateContent;
        }

        // ================= 第 0 层：正片序列位置映射（最强、最通用）=================
        // 同一档节目的两份源列表，其"正片集合"必然一一对应且同序。因此当两侧
        // 正片条目数相同时，第 k 个正片 ↔ 第 k 个正片 —— 位置即答案。
        //
        // 这条不变量不依赖"期"的概念，因此天然覆盖一大类此前会出错的场景：
        //   · 一期一条 / 一期上·下 / 一期上·中·下（两侧条数一致即可）；
        //   · 目标源不写分段（裸日期 20260904/20260905 ↔ 第4期上/下）；
        //   · 日更、周双更这类"相邻日期间隔 ≤ 簇阈值"的节目 ——
        //     它们的正片会被 buildMainFeatureClusters 全并成一个簇，簇秩彻底失效；
        //   · 两侧分段写法不一致（上/上集/（上）/无后缀）。
        List<Integer> srcSeq = mainFeatureSequence(sourceNames, labels);
        List<Integer> tgtSeq = mainFeatureSequence(targetNames, labels);
        if (!srcSeq.isEmpty() && srcSeq.size() == tgtSeq.size()) {
            int pos = srcSeq.indexOf(sourceIndex);
            if (pos >= 0) {
                return tgtSeq.get(pos);
            }
        }
        // ★ v99-r43：源正片序列是目标的【前缀】时同样按位置映射。
        //
        //   根因（真机日志 2026-10-24，我家那闺女2026）：MacCMS 的 `ac=detail&ids=`
        //   不带 limit 参数，站点按默认 limit=20/30 截断 vod_play_url ⇒ 源侧列表
        //   只有 28 条而目标侧 49 条 ⇒ 上面「数量相等」的前提不成立，
        //   整条链退化到期号换算/就近兜底，实测把「20260906第2期上」切到「20260830上」
        //   （少一期）。截断只影响尾部，前 pos 个正片仍一一对应。
        //
        //   必须做【锚序列前缀校验】才放行：逐条比对两侧正片的锚（日期，期号式源用期号），
        //   源侧全部对得上才认为"只是被截断"；对不上说明是另一份错乱列表，仍不放行。
        if (!srcSeq.isEmpty() && srcSeq.size() < tgtSeq.size()) {
            int pos = srcSeq.indexOf(sourceIndex);
            if (pos >= 0 && isAnchorPrefix(srcSeq, sourceNames, tgtSeq, targetNames)) {
                return tgtSeq.get(pos);
            }
        }

        EpisodeKey cur = parse(currentName);
        final boolean curHasOrdinal = cur.domain == DOMAIN_ORDINAL && cur.ordinal > 0;
        final boolean curHasDate = cur.domain == DOMAIN_DATE && cur.ordinal > 0;
        final int curPart = extractPart(currentName);
        final int wantPart0 = normalizePart(curPart);
        final String curLabel = featureLabelOf(currentName);
        // 当前集的"期号"：优先用名字自带的；没有期号也没有日期时，用期标签反查它属于哪一期。
        // 实测披荆斩棘2026：豪华资源把第2期下写成「一公挑战赛（下）」，名字里没有期号，
        // 旧实现直接返回 -1 → 退回按位置猜。有了标签就能认出它是第 2 期。
        int curOrdinal = curHasOrdinal ? cur.ordinal : 0;
        if (!curHasOrdinal && !curHasDate) {
            int byLabel = labels.ordinalOf(curLabel);
            if (byLabel > 0) {
                curOrdinal = byLabel;
            }
        }

        // ================= 第 -1 层：跨源事实查表（最高优先级）=================
        // 之前某次切源已经把"这个期号 = 那个日期"两侧证实过了，直接查表落位。
        // 这一层不受列表形态影响——对"两侧都是密集日更/衍生夹心"的列表尤其关键，
        // 因为那些列表会让下面的簇秩与周更快照整体偏移一期。
        int byFact = alignByRememberedFact(showKey, currentName, curOrdinal, curHasDate,
                cur.ordinal, wantPart0, targetNames);
        if (byFact >= 0) {
            return byFact;
        }

        // ================= 第 1 层：期标签锚定（两侧对同一期的显式对应）=================
        // 内容词是同一期在两侧的公共标签，用它落位**不受目标侧缺期影响**——
        // 目标源少了几期也不会让标签指错，因此排在簇秩之前。
        // 用 ordinal 一致性守卫：标签若明确属于<b>另一期</b>，就不采纳（避免张冠李戴）。
        if (!TextUtils.isEmpty(curLabel)) {
            int lblOrd = labels.ordinalOf(curLabel);
            if (lblOrd <= 0 || curOrdinal <= 0 || lblOrd == curOrdinal) {
                int byLabelIndex = findIndexByFeatureLabel(curLabel, wantPart0, targetNames, labels);
                if (byLabelIndex >= 0) {
                    return byLabelIndex;
                }
            }
        }

        if (curOrdinal > 0) {
            final int rank = curOrdinal - 1;
            final int wantPart = wantPart0;
            // ① 簇法：期号即秩（第N期 = 目标列表第 N-1 个正片簇）
            List<List<Integer>> clusters = buildMainFeatureClusters(targetNames, labels);
            // ★ r142：同日多期（一天播两期）时，上面的日期差切簇会把同一天的两期并成一簇，
            //   于是「第2期」的 rank=1 落到下一周的簇（实测 1639 日志：第2期 → 20261029上）。
            //   这类列表里每一条都带显式的「同日第几期」（20261022-01/02、第20261022期第01/02期、
            //   20261022第1/2期），期号本身就是绝对期序，直接按它落位，不能再走周更外推。
            List<List<Integer>> periodClusters = expandSameDatePeriodClusters(clusters, targetNames);
            if (periodClusters != clusters) {
                int exactCluster = -1;
                for (int ci = 0; ci < periodClusters.size(); ci++) {
                    if (groupPeriodSeq(periodClusters.get(ci), targetNames) == curOrdinal) {
                        exactCluster = ci;
                        break;
                    }
                }
                int pickCluster = exactCluster >= 0 ? exactCluster
                        : (rank < periodClusters.size() ? rank : -1);
                if (pickCluster >= 0) {
                    int picked = pickMainFeatureEntry(targetNames, periodClusters.get(pickCluster),
                            wantPart, -1L);
                    if (picked >= 0) {
                        return picked;
                    }
                }
                return -1;
            }
            // ★ v99-r43：期号秩的【起算簇校准】—— 用户口径「日期与期号同义」的落地。
            //
            //   旧实现直接拿 `rank = 期号-1` 当目标簇下标，隐含假设「目标列表第 0 簇就是第 1 期」。
            //   实测（真机 2026-10-24，我家那闺女2026 maoyanzy→api_41）：
            //     源侧 `20260830第1期上 / 20260906第2期上`（第1期=20260830），
            //     目标侧正片簇 = [20260823EP00上/下, 20260830上/下, 20260906上/下, …]
            //     —— 目标把「EP00 试播」当成了第 0 簇 ⇒ `第2期`(rank=1) 落到簇1 = 20260830
            //     （真实的第1期），**整体少一期**，用户看到的就是切错集。
            //
            //   修法：源侧列表若带「第N期 + 日期」的条目（最大资源整库这种写法），
            //   取期号最小那条的日期作为「第1期」的真值锚，在目标侧定位该锚所在簇，
            //   期号秩从那一簇起算：effRank = anchorRank + (期号-1)。
            //   源侧取不到锚（纯期号式源）时保持旧行为，不猜。
            int anchorRank = leadingOrdinalAnchorRank(sourceNames, targetNames, clusters, labels);
            int effRank = anchorRank >= 0 ? anchorRank + rank : rank;
            // 只在"目标确实是日期式列表"时才用簇法：期数式列表解析不出日期，
            // 所有正片都会落进同一个簇，簇秩失去意义（那种情况交给按名匹配更安全）。
            int byCluster = -1;
            if (effRank < clusters.size()
                    && dateOf(targetNames.get(clusters.get(effRank).get(0))) > 0) {
                long expectedDay = expectedDayOf(targetNames, clusters, effRank);
                byCluster = pickMainFeatureEntry(targetNames, clusters.get(effRank), wantPart, expectedDay);
                // expectedDay 只作为簇内"就近挑条"的依据，不作为硬性可信度门槛：
                // 非严格周更的节目（隔周更新、中间插特辑等）会让"首簇 + 7×rank"整体偏移，
                // 用硬校验会把<b>正确结果误拒</b>而退回按位置猜。
            }
            // ★★★ 反向插入簇校准（期号式源 → 日期式目标）：
            //   目标列表开头有"特别节目连播"被判成正片时，簇序整体后移，
            //   直接拿「第N期 → 第N簇」会整体偏一期。校准后 rank 往后挪 drop 个簇。
            //   与日期式分支用同一个判据（双向对称），详见 leadingInsertClusters。
            int dropRev = leadingInsertClusters(sourceNames, targetNames, labels);
            if (dropRev > 0 && effRank + dropRev < clusters.size()
                    && dateOf(targetNames.get(clusters.get(effRank + dropRev).get(0))) > 0) {
                int effRank2 = effRank + dropRev;
                long expectedDay2 = expectedDayOf(targetNames, clusters, effRank2);
                byCluster = pickMainFeatureEntry(targetNames, clusters.get(effRank2),
                        wantPart, expectedDay2);
            }
            // ② 绝对日期外推：首播日 + 7×(N-1) = 第 N 期的期望播出日，按日期直接落位。
            //    同样要把插入簇校准传进去，否则它会抢先返回未校准的错误结果。
            //    ★ v99-r43：锚校准（anchorRank）与插入簇校准同义——都是把首播基准后挪若干簇，
            //      因此合并传进去，否则 byDay 会盖掉已校准的簇法结果。
            int byDay = findIndexByExpectedDay(targetNames, curOrdinal, wantPart, labels,
                    dropRev + (anchorRank > 0 ? anchorRank : 0));
            // ③ 期集合规模判定：两侧规模一致 → 簇秩即正确映射；
            //    不一致说明目标源缺期（列表比源侧少几期），此时簇秩会让后续所有期
            //    整体前移，改用<b>不受列表缺项影响</b>的日期外推（实测：目标源缺第4期时，
            //    源侧第5期曾被簇秩算成目标侧第6期）。
            int srcSpan = ordinalSpan(sourceNames, labels);
            if (byDay >= 0 && srcSpan > 0 && clusters.size() != srcSpan) {
                // ★ r136：簇数连源侧期数的一半都不到 ⇒ 结构性崩坏（正片整段被误判成「日更衍生」删掉），
                //   这时 byDay 的「首播日 + 7×(N-1)」基准同样不可信。
                //   实测《奔跑吧 第十季》：源侧 12 期，正片 0424–0601 每周一更但相邻间隔 3–4 天，
                //   被 CLUSTER_GAP_DAYS=3 并成大簇后整簇判日更删掉，只剩 6 簇、首簇变成 0605，
                //   于是「第3期」被外推成 20260619（正确是 20260508）。宁可返回 -1（不落），也绝不猜。
                if (clusters.size() * 2 <= srcSpan) {
                    return -1;
                }
                return byDay;
            }
            // ★★ 簇数 < 源侧期数时，簇秩会把后续所有期**整体前移** —— 静默错一集。
            //   实测《披荆斩棘2026》360资源源：源侧 8 期，但 0904 那期的裸锚
            //   （正片「二公团秀对决上」）整组被判成衍生，簇只剩 7 个，
            //   于是「第4期」被映到簇3（=0911 那期，第5期）—— 错一期且毫无迹象。
            //   日期外推 byDay 也不可靠（首播日 0815 + 7×3 = 0905 也不在列表里）。
            //   此时**宁可返回 -1**（不落，保持原集不动），绝不能猜。
            if (srcSpan > 0 && !clusters.isEmpty() && clusters.size() < srcSpan
                    && byDay < 0 && byCluster >= 0) {
                return -1;
            }
            if (byCluster >= 0) {
                return byCluster;
            }
            return byDay;
        }
        if (curHasDate) {
            final long curDay = dayNumberOf(cur.ordinal);
            final int explicitPart = curPart;
            // ★★★ 开头幽灵簇裁剪：先导片/加更版被当成正片时，簇序整体后移，
            //   簇秩会把每一期都算大（实测《魔力歌先生》360资源源开头有
            //   `第20260302期`/`第20260306期` 两条先导片，簇数 12 ≠ 目标 10 期，
            //   20260508 的簇秩算成第 11 期 → 错落第 8 期）。
            //   裁剪后簇序与真实期序一致，byRank 与 byEpisode 两条路同时修正。
            final int ghost = leadingGhostClusters(sourceNames, labels);
            // 日期外推推出的期号（源侧列表截断守卫用）
            int inferred = -1;
            // ① 簇法：用旧源列表自身的正片簇求当前集的期簇序。
            // 注意簇序只依赖列表内的相对次序，与日期数值无关，
            // 因此源站年份整体错标（2025… vs 实际 2026…）不影响结果。
            List<List<Integer>> clusters = applyGhostSkip(sourceNames, labels, ghost);
            int rank = mainFeatureClusterRank(sourceNames, sourceIndex, labels);
            if (rank >= 0 && ghost > 0) {
                rank -= ghost;                 // 裁掉的幽灵簇不参与期序编号
            }
            int byRank = -1;
            if (rank >= 0 && rank < clusters.size()) {
                // 分段推断：名字没写上/下时，用簇内位置推（2 条 → 上/下；3 条 → 上/中/下）。
                // 例：dytt 的裸日期「20260815 / 20260816」= 第1期上 / 第1期下，
                // 若不推断，看「20260816」切源会落到第1期<b>上</b>（用户实测 case）。
                int wantPart = normalizePart(explicitPart);
                boolean partKnown = explicitPart != PART_NONE;
                List<Integer> cl = clusters.get(rank);
                if (!partKnown && cl.size() >= 2 && cl.size() <= 3 && cl.contains(sourceIndex)) {
                    int pos = cl.indexOf(sourceIndex);
                    wantPart = pos == 0 ? PART_UP
                            : (cl.size() == 3 && pos == 1 ? PART_MIDDLE : PART_DOWN);
                    partKnown = true;
                }
                // ★ 不用"首簇日期 + 7×rank"的周更快照做可信度校验：该假设只对严格周更成立。
                //   实测披荆斩棘2026 第1期 0815、第2期 0828（中间夹衍生内容，间隔 13 天），
                //   旧实现会把正确结果误拒，再退回"按位置猜"从而切错集。改为自校验：
                //   按秩算出的期号必须在目标列表里真实存在，否则走外推法。
                byRank = findIndexByEpisode(currentName, rank + 1, targetNames,
                        partKnown ? wantPart : -1, labels);
            }
            // ② 绝对日期外推：期号 ≈ (当前日期 − 首播日) / 节拍 + 1。
            // ★ 幽灵簇被裁掉时，首播基准同步后挪（否则日期外推会从先导片起算）
            int firstDate = ghost > 0
                    ? firstMainDateSkip(sourceNames, labels, ghost)
                    : firstMainDate(sourceNames, labels);
            // ★★★ 开头插入簇校准：真第1期不在列表首条时把首播基准往后挪。
            //   仅在目标侧带分段时启用（见 leadingInsertClusters 的说明），
            //   对无分段节目完全不触发。
            int drop = leadingInsertClusters(sourceNames, targetNames, labels);
            if (drop > 0) {
                int adjusted = firstMainDateSkip(sourceNames, labels, drop);
                if (adjusted > 0) {
                    firstDate = adjusted;
                }
            }
            int byEpisode = -1;
            int srcPeriod = expectedPeriodBetweenClusters(sourceNames, labels);
            if (srcPeriod <= 0) {
                srcPeriod = 7;         // 保留原周更快照（实测行为正确）
            }
            // ★★ 开头孤立锚守卫（v99-r48）：首播基准被"开播前的先导/预告"污染时往后挪。
            //   实测（开始推理吧 第四季 zuidazy/122868）：首条 `20260324` 距下一条 `20260429`
            //   有 36 天（节拍 7 的 5 倍多）——那是预告，真正第1期是 `20260527`。
            //   判据要求"孤立"（与下一条正片距离 ≥ 4×节拍），隔周更新/停播三周都不触发。
            firstDate = skipLeadingIsolatedAnchor(sourceNames, labels, firstDate, srcPeriod);
            // ★ r151：日期源 byRank 的安全闸。簇秩必须与当前日期落在同一节拍上：
            //   若当前日期离「首播日 + srcPeriod×rank」超过半个节拍，说明 byRank 只是
            //   按第1期硬套（实测 20260820 被套成第1期下），直接弃用。
            if (byRank >= 0 && rank >= 0 && firstDate > 0 && curDay > 0) {
                long expectedDay = dayNumberOf(firstDate) + (long) srcPeriod * rank;
                long tol = Math.max(2L, srcPeriod / 2L);
                if (Math.abs(curDay - expectedDay) > tol) {
                    byRank = -1;
                }
            }
            if (firstDate > 0 && curDay > 0) {
                long diff = curDay - dayNumberOf(firstDate);
                if (diff >= 0) {
                    int episode = (int) Math.round(diff / (double) srcPeriod) + 1;
                    // 周更快照校验：当前日期应贴近"首播日 + 节拍×(期号-1) 天"
                    int epTol = srcPeriod <= 3 ? 0 : Math.max(1, srcPeriod / 4);
                    if (Math.abs(diff - (long) srcPeriod * (episode - 1)) <= epTol) {
                        byEpisode = findIndexByEpisode(currentName, episode, targetNames, -1, labels);
                        inferred = episode;
                    }
                }
            }
            // ★★★ 期号唯一性守卫（v99-r48）：
            //   日期外推（首播日 + 节拍×(N-1)）依赖"首播基准"，而源列表开头的先导/预告
            //   常比真正的第1期早好几周 —— 基准一偏，外推出的期号整体位移，静默落到别的期。
            //
            //   实测（真机 2026-10-24 18:27，开始推理吧 第四季）：
            //     源 zuidazy/122868（72 条裸日期）首条是 `20260324`（开播前的预告），
            //     真正的第1期是 `20260527`（暴风 `20260527(第1期上)` 为证）。
            //     0324 + 7×9 = 0527 ⇒ 外推成「第10期」，而目标 Clun 的「第10期」是 0812，
            //     于是看「第1期上」被切到「第10期上」，整整跳了两个月。
            //
            //   救命的证据：源站自己在中段写了「第N期」——
            //     `20260708第5期上` / `20260729第8期上` / `20260812第10期上`。
            //   第10期已被 0812 占用 ⇒ 0527 不可能是第10期 ⇒ 外推无效，宁可返回 -1
            //   （上层保持原下标 + 正片兜底），也不能切到错误的一期。
            if (byEpisode >= 0 && inferred > 0
                    && ordinalClaimedByOtherDate(sourceNames, cur.ordinal, inferred,
                    Math.max(3, srcPeriod), labels)) {
                byEpisode = -1;
            }
            // ★★★★ 源侧列表截断守卫（本项目实测最隐蔽的一类静默错切）。
            //   **必须放在下一行"规模不一致就返回 byEpisode"之前** —— 那行判据
            //   （clusters.size() != tgtSpan）在截断场景同样成立，会抢先返回
            //   并绕过本守卫，实测就是这么漏出去的。
            //
            //   场景：源站接口只返回最近若干集，源侧列表从第 7 期才开始
            //   （`第20260424期上…`）。首播基准退化成"列表首条日期"=0424，
            //   簇秩也只数到 4 个簇 → 两条路**一致地**把 20260508 算成第 3 期
            //   （实测 logcat：feifan/93731 ep=第20260508期上 -> hongniuziyuan ep=第3期上）。
            //
            //   为什么本地不可辨：源站确实可能只更新到第 4 期，两种情况在
            //   单源信息下完全等价 → 只能靠**规模矛盾**兜底：
            //     目标侧已更新到第 N 期，源侧簇数只有 M < N，说明源侧至少缺 N-M 期，
            //     于是任何以"源侧首条 = 第1期"为基准的推算都不可信。
            //
            //   守卫条件（三条全满足才判截断，宁可放过也不误伤）：
            //     · 目标侧期数可信（期号连续、≥3 期）；
            //     · 源侧缺失 ≥2 期**且**缺失占比 ≥1/3（见函数内注释）；
            //     · 两条路推出**同一个**期号且该期号 < 目标侧期数。
            if (looksLikeTruncatedSource(sourceNames, targetNames, labels,
                    clusters, rank + 1, inferred)) {
                return -1;
            }
            // ③ 期集合规模判定（同前）：源侧缺期时簇秩会让后续所有期整体后移，
            //    改用日期外推——它基于绝对日期，不受源列表缺项影响。
            int tgtSpan = ordinalSpan(targetNames, labels);
            if (byEpisode >= 0 && tgtSpan > 0 && clusters.size() != tgtSpan) {
                return byEpisode;
            }
            if (byRank >= 0) {
                return byRank;
            }
            return byEpisode;
        }
        return -1;
    }

    // ================= 跨源事实记忆（跨命名域换算的"已验证对应关系"） =================
    //
    // 【为什么需要它】
    // 期数式与日期式之间的对应关系，只有两侧都带"期号语义"时才能本地推导。
    // 但真实源站里有一类列表<b>两侧都没有干净的期号语义</b>：
    //   · 期数式源：第1期…第6期 之间夹着「特别企划 / 超前营业 / 加更版 / 纯享版 / 直拍」；
    //   · 日期式源：第20260515期…第20260626期 全部是「第YYYYMMDD期」包裹式，
    //     且首条 20260515 其实是"特别企划"而不是第1期正片。
    // 此时"首播日 + 7×(N−1)"的基准取错一条，整档节目所有期号<b>整体偏移一期</b>
    // （实测歌手2026：第3期被算成第20260529期，正确是第20260605期）。
    //
    // 【为什么这一层能解决】
    // 切源是<b>连续多次</b>的动作：歌手2026 在本次会话里已经成功走过
    // 「20260605 → 第3期」（HG → 红牛）。这条对应关系是<b>已被两侧同时证实</b>的，
    // 比任何猜测都可靠。把它记下来，后续「第3期 → 任意源」都能直接查表命中，
    // 不再依赖脆弱的周更快照推算。
    //
    // 【安全性】
    // 只记录"两侧都自证"的强证据（当前名带期号且命中名带日期，或反之），
    // 不记录任何推断结果；条目按节目无关的全局键存储，数量级极小（几十条），
    // 超出上限按插入顺序淘汰最旧的。
    // 【r122】原全局 FACT_* 事实表（FACT_LIMIT / FACT_LOCK / FACT_ORDINAL_TO_DATE /
    //   FACT_DATE_TO_ORDINAL / FACT_ORDER / factKeyOfOrdinal / factKeyOfDate）已全部删除：
    //   事实、锚点、外推统一读写下方按剧名隔离的日期表(TBL_*)，不再有全局第二真相源。
    private static final int FACT_LIMIT_REMOVED = 0;

    // 【r122】rememberCrossDomainFact / recallDateOfOrdinal / recallOrdinalOfDate /
    //   clearCrossDomainFacts 已删除（改由 tblPut / lookupDateOfOrdinal / lookupOrdinalOfDate /
    //   clearDateTable / clearAllDateTables 承担；事实统一进按剧名的日期表）。

    // ============ r121：持久化「期号 ↔ 日期」日期表（按片名隔离，含情形4组序对齐）============
    //
    // 【背景】r112 的混合锚点只收割「日期+真期号」混合名；但大量节目是「纯期号源 × 纯日期源」
    //   配对（如《我家那闺女2026》Clun/156428「第N期上」↔ 153252/99104「20260906上」），无任何
    //   混合名，导致跨域切源只能退回"正片簇秩位置猜"，整期偏移（实测 第2期上→20260913上，应 20260906上）。
    //
    // 【做法】在该影片拿到播放列表时，把两两源列表按「正片(上/下)序列」组序对齐：折叠分段写法、
    //   去衍生词、裸"第N期"在同列表存在"第N期上/下"时不单独计入、以 EP00/第0期 为 0 基准，
    //   逐条「第k个期号单元 ↔ 第k个日期单元」，仅当分段形态一致且日期单调递增时写入。
    //   混合名(日期+期号)则直接查表。表按片名 key 隔离，避免跨剧污染。
    //
    // 【安全】只写"分段形态一致 + 日期单调"的连续前缀；日期源须有足够衍生标记(>=3类)才可信
    //   （否则如"全名日期式"误把先导/面对面当正片，整体偏一期）；冲突/歧义一律不写，宁缺毋滥。
    private static final Map<String, Map<String, Integer>> TBL_ORD_TO_DATE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, Map<String, Integer>> TBL_DATE_TO_ORD =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int TBL_LIMIT_PER_SHOW = 600;
    // ★ r123：日期表持久化格式版本。旧版（r121/r122）落盘的条目可能含现已判定为错误的映射
    //   （如 第2期上→0903盲盒），载入时版本不符则整表丢弃重建 —— 让错误条目能"自愈"，
    //   不再被永久化。修改表语义/词表时须同步 bump 此版本号。
    //   r126：日期表口径修正(L1.6 改用旧源/期号式源建表) + 丢弃历史错误表，故 bump 到 3。
    //   r127：删除「>=3 衍生标记」门槛(会误杀干净日期源致整对不建表)；并丢弃该门槛下可能错建的旧表，故 bump 到 4。
    //   r140：日期表新增「同日位置」维度（一天多集：20261022-01/-02、第3期上/下），键空间变化，旧表作废，故 bump 到 6。
    private static final int TBL_PERSIST_VERSION = 8;   // ★ r239：票数机制（date→{ord→票}），旧表(7)作废重建
    // 冲突墓碑：不同源给出矛盾映射时,该键一律作废(宁缺毋滥),避免持久化后被错误引导
    private static final java.util.Set<String> TBL_CONFLICT =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    // ==================== ★ r239：票数机制 ====================
    //
    // 用户口径（0102 确认）：
    //   「多数源都把 20260320 与第8期对应，则遇到 20260320(第2期) 时跳过此源，
    //     因为无法确定以 20260320 为准还是以第2期为准。」
    //
    // 原有 TBL_DATE_TO_ORD / TBL_ORD_TO_DATE 是**单值**映射，遇到矛盾就"强 vs 强双向作废"，
    // 于是一个错源就能把整条映射毁掉。改为在其旁边并行维护**票数表**：
    //   票键 = showKey → "d{date}|{part}" → (ord, part) → 票数
    // 建表时按「源+集」去重后累加（同一源同一集重复解析不刷票）。
    // 查询时：最高票唯一 → 采用；有并列/无票 → 回落到老的单值表。
    // 冲突判定：某条目自带的括号期号与"日期换算期号"不一致，且该日期多数票支持的是**别的**期号
    //   ⇒ 该条目自相矛盾 ⇒ 调用方跳过该源（宁可不切，不错切）。
    private static final Map<String, Map<String, Map<String, Double>>> TBL_DATE_VOTES =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 去重记录：showKey → "源|集名" → true。同一源同一条目只计一票。 */
    private static final Map<String, java.util.Set<String>> TBL_VOTE_SEEN =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 多数决门槛：最高票至少占总票数的该比例（0.34 ≈ 只要没有更强反证就算多数）。 */
    private static final double TBL_VOTE_MAJORITY = 0.34;
    // r128：证据级别（**仅内存、不落盘**）。STRONG=名字自证（混合名/锚点/learn+rankConsistent）；
    //   WEAK=按正片序逐条对齐的推断。键 = showKey + "#" + (o…|d…)。
    //   规则：STRONG 可覆盖 WEAK/旧记录；WEAK 永不覆盖既有、也不作废；同级(STRONG-STRONG 或 WEAK-WEAK)矛盾双向作废。
    private static final Map<String, String> TBL_GRADE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final String GRADE_STRONG = "S";
    private static final String GRADE_WEAK = "W";
    private static final java.util.regex.Pattern TBL_ORD_RE =
            java.util.regex.Pattern.compile("第(\\d{1,4})期");
    private static final String[] TBL_DERIV = {
            "面对面", "特别企划", "超前营业", "超前", "企划", "加更", "盲盒", "大放送",
            "彩蛋", "直拍", "纯享", "舞台", "花絮", "预告", "先导片", "会员版", "特辑"
    };

    private static String tblOrdKey(int ord, int part) { return "o" + ord + "|" + part; }
    private static String tblDateKey(int date, int part) { return "d" + date + "|" + part; }
    // ★ r140：日期→期号表支持「同一天多集」。分段键(0..3)之外，用 1000+同日位置 作独立键空间：
    //   20261022 的第 1/2 集分别为 d20261022|1001、d20261022|1002，互不冲突，也不会与 上/下 分段键混淆。
    private static final int POS_BASE = 1000;

    // ---------------- ★ r239：票数机制 内部实现 ----------------

    /**
     * 记一票。按「源+集」去重：同一 {@code srcKey + name} 在同一 showKey 下只计一票。
     *
     * @param showKey 剧名 key
     * @param date    播出日期
     * @param part    分段键（0..3，或 POS_BASE+同日位置）
     * @param ord     该日期对应的期号
     * @param srcKey  证据来源标识（源 key；传 null/空则不去重，按调用方自行保证）
     * @param name    条目名（去重用的第二维）
     */
    private static void tblVote(String showKey, int date, int part, int ord,
                                String srcKey, String name) {
        if (TextUtils.isEmpty(showKey) || date <= 0 || ord < 0) return;
        try {
            // 去重：同一源同一条目只计一次
            if (!TextUtils.isEmpty(srcKey)) {
                String seenKey = srcKey + "|" + (name == null ? "" : name);
                java.util.Set<String> seen = TBL_VOTE_SEEN.get(showKey);
                if (seen == null) {
                    seen = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
                    TBL_VOTE_SEEN.put(showKey, seen);
                }
                if (!seen.add(seenKey)) {
                    return;                       // 已经计过票，不重复累加
                }
            }
            Map<String, Map<String, Double>> byDate = TBL_DATE_VOTES.get(showKey);
            if (byDate == null) {
                byDate = new java.util.concurrent.ConcurrentHashMap<>();
                TBL_DATE_VOTES.put(showKey, byDate);
            }
            String dk = tblDateKey(date, part);
            Map<String, Double> byOrd = byDate.get(dk);
            if (byOrd == null) {
                byOrd = new java.util.concurrent.ConcurrentHashMap<>();
                byDate.put(dk, byOrd);
            }
            String ok = tblOrdKey(ord, normalizePart(part >= POS_BASE ? PART_NONE : part));
            Double cur = byOrd.get(ok);
            byOrd.put(ok, (cur == null ? 0d : cur) + 1d);
        } catch (Throwable ignored) {
        }
    }

    /** 取某日期某分段的最高票期号；无票或并列返回 -1。 */
    private static int tblTopOrdinal(String showKey, int date, int part) {
        return tblTopOrdinal(showKey, date, part, 0);
    }

    /**
     * 取最高票期号。
     *
     * @param excludeOrd 若 &gt;0，统计总票时排除该期号（用于判断"是否有更强反证"）
     * @return 最高票期号；无票 / 并列 / 占比不足 {@link #TBL_VOTE_MAJORITY} 时返回 -1
     */
    private static int tblTopOrdinal(String showKey, int date, int part, int excludeOrd) {
        if (TextUtils.isEmpty(showKey) || date <= 0) return -1;
        try {
            Map<String, Map<String, Double>> byDate = TBL_DATE_VOTES.get(showKey.trim());
            if (byDate == null) return -1;
            Map<String, Double> byOrd = byDate.get(tblDateKey(date, part));
            if (byOrd == null) return -1;
            int bestOrd = -1;
            double best = -1d, total = 0d, second = -1d;
            for (Map.Entry<String, Double> e : byOrd.entrySet()) {
                String k = e.getKey();
                double v = e.getValue() == null ? 0d : e.getValue();
                int bar = k.indexOf('|');
                int o;
                try { o = Integer.parseInt(k.substring(1, bar)); } catch (Exception ex) { continue; }
                if (excludeOrd > 0 && o == excludeOrd) continue;
                total += v;
                if (v > best) {
                    if (bestOrd >= 0) second = best;
                    best = v;
                    bestOrd = o;
                } else if (v > second) {
                    second = v;
                }
            }
            if (bestOrd < 0 || total <= 0d) return -1;
            if (best == second) return -1;                       // 并列 → 不下结论
            if (best / total < TBL_VOTE_MAJORITY) return -1;     // 占比不足 → 不下结论
            return bestOrd;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * ★ r239：判断一条「日期 + 括号期号」混合名是否<b>自相矛盾</b>。
     *
     * <p>名字同时给了日期 D 和期号 O（如 {@code 20260320(第2期上)}）。若日期表里
     * D 的多数票支持的是<b>另一个</b>期号（比如多数源都说 20260320 = 第8期），
     * 那这条就不能确定以日期为准还是以期号为准 ⇒ 返回 true，调用方跳过该源。</p>
     *
     * @param showKey 剧名 key
     * @param date    名字里的日期
     * @param part    分段
     * @param declOrd 名字里显式声明的期号
     * @return true = 自相矛盾，应跳过
     */
    public static boolean isSelfContradictoryDualNumbering(String showKey, int date, int part, int declOrd) {
        if (TextUtils.isEmpty(showKey) || date <= 0 || declOrd <= 0) return false;
        int top = tblTopOrdinal(showKey, date, normalizePart(part));
        if (top < 0) {
            // 该日期没有可信多数票 → 无法证伪，不判矛盾（宁放行、不错杀）
            return false;
        }
        return top != declOrd;
    }

    // ---- r121 持久化：把日期表落到磁盘，关闭 TVBox 重开复用；历史删除时经 clearDateTable 清理 ----
    private static volatile java.io.File dateTableFile;

    /**
     * r216：日期表改为「惰性载入」。
     *
     * <p>原来 {@code App.onCreate} 在主线程同步读这个 TSV 并逐行 {@code tblPut}，属于纯磁盘 IO，
     * 而它只服务「综艺跨源期号↔日期匹配」这条冷路径 —— 与首屏无关。现在启动时只记路径，
     * 真正读盘交给后台线程预热（{@link #warmUpAsync()}）或首次使用时同步补
     * （{@link #ensureDateTables()}）。</p>
     *
     * <p>语义不变：所有读表/写表入口都先确保表已载入，绝不会出现"只看到半张表"或
     * "表还没载入就把文件覆盖成空"的情况。</p>
     */
    private static volatile boolean dateTableLoaded;
    /** 载入进行中标记：防止 loadDateTables → tblPut → ensureDateTables 自递归。 */
    private static volatile boolean dateTableLoading;
    private static final Object DATE_TABLE_LOAD_LOCK = new Object();

    /** 应用启动时调用：只设置持久化文件路径，<b>不读盘</b>（r216）。 */
    public static void initDateTablePersistence(String path) {
        if (TextUtils.isEmpty(path)) return;
        try {
            dateTableFile = new java.io.File(path);
        } catch (Throwable ignored) {
        }
    }

    /** r216：启动后台线程预热（读盘 + 建表），异常静默。 */
    public static void warmUp() {
        try {
            ensureDateTables();
        } catch (Throwable ignored) {
        }
    }

    /**
     * r216：确保日期表已从磁盘载入（幂等、线程安全）。
     *
     * <p>后台预热没跑完就被用到时，这里<b>等它跑完</b>（而不是直接返回）：否则读线程会看到
     * "载入了一半"的表，最坏情况是 {@code hasDateTable} 判成 false 触发"同步首建"，
     * 把正在载入的历史表清掉重建，再被后续载入的旧条目混进来。</p>
     *
     * <p>重入是安全的：{@code loadDateTables → tblPut → ensureDateTables} 是同一线程，
     * 此时 {@code dateTableLoading} 为 true，直接返回，不会自锁。</p>
     */
    public static void ensureDateTables() {
        if (dateTableLoaded) return;
        // ★ 路径还没设置（BOOT_IO 线程尚未跑到 initDateTablePersistence）时**不能**标记已载入，
        //   否则这一次"空载"会被永久记住，磁盘上的历史表再也不会被读进来。
        if (dateTableFile == null) return;
        synchronized (DATE_TABLE_LOAD_LOCK) {
            if (dateTableLoaded || dateTableLoading) return;
            dateTableLoading = true;
            try {
                loadDateTables();
            } catch (Throwable ignored) {
            } finally {
                dateTableLoaded = true;
                dateTableLoading = false;
            }
        }
    }

    private static void loadDateTables() {
        if (dateTableFile == null || !dateTableFile.exists()) return;
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(dateTableFile), "UTF-8"));
            // 首行版本头自愈：旧格式(无版本头)或版本不符 → 丢弃旧表重建，避免错误映射永久化
            String head = r.readLine();
            int ver = -1;
            if (head != null && head.startsWith("#TBL")) {
                int tb = head.indexOf('\t');
                if (tb >= 0) {
                    try { ver = Integer.parseInt(head.substring(tb + 1).trim()); } catch (Exception ex) { ver = -1; }
                }
            }
            if (ver != TBL_PERSIST_VERSION) {
                TBL_ORD_TO_DATE.clear();
                TBL_DATE_TO_ORD.clear();
        TBL_DATE_VOTES.clear();
        TBL_VOTE_SEEN.clear();
                TBL_CONFLICT.clear();
                return;
            }
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t");
                // ★ r239：票数行 V \t show \t dkey \t okey \t votes
                if (p.length == 5 && "V".equals(p[0])) {
                    try {
                        String vShow = p[1];
                        String dk = p[2];
                        String ok = p[3];
                        double votes = Double.parseDouble(p[4]);
                        int dbar = dk.indexOf('|');
                        int obar = ok.indexOf('|');
                        if (dbar < 0 || obar < 0 || votes <= 0d) continue;
                        int vDate = Integer.parseInt(dk.substring(1, dbar));
                        int vPart = Integer.parseInt(dk.substring(dbar + 1));
                        // 直接写票数表（载入路径不走 tblVote 的"源+集"去重：
                        // 落盘时已按源去重过，重复调用 tblVote 反而会被 seen 集合拦掉）
                        Map<String, Map<String, Double>> byDate = TBL_DATE_VOTES.get(vShow);
                        if (byDate == null) {
                            byDate = new java.util.concurrent.ConcurrentHashMap<>();
                            TBL_DATE_VOTES.put(vShow, byDate);
                        }
                        String vdk = tblDateKey(vDate, vPart);
                        Map<String, Double> byOrd = byDate.get(vdk);
                        if (byOrd == null) {
                            byOrd = new java.util.concurrent.ConcurrentHashMap<>();
                            byDate.put(vdk, byOrd);
                        }
                        byOrd.put(ok, votes);
                    } catch (Exception ex) {
                        continue;
                    }
                    continue;
                }
                if (p.length != 3) continue;
                String show = p[0];
                String k = p[1];
                int bar = k.indexOf('|');
                if (bar < 0) continue;
                int ord, part, date;
                try {
                    ord = Integer.parseInt(k.substring(1, bar));
                    part = Integer.parseInt(k.substring(bar + 1));
                    date = Integer.parseInt(p[2]);
                } catch (Exception ex) {
                    continue;
                }
                tblPut(show, ord, date, part, false);
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (r != null) r.close(); } catch (Exception ignore) { }
        }
    }

    // ★ r163：落盘改为「后台延迟合并写」。原实现每次建表都把「所有剧」的整张期号↔日期表全量重写磁盘，
    //   而建表在切源主链路里被每个源触发一次 ⇒ 主线程反复做大文件写（切源卡顿来源之一）。
    //   现在用单线程调度 + 250ms 合并：突发多次建表只落盘一次，且完全离开主线程。
    //   表内容语义不变（崩溃丢失 250ms 内的新表可重建，不影响正确性）。
    private static final java.util.concurrent.ScheduledExecutorService DATE_TABLE_IO =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "date-table-persist");
                    t.setDaemon(true);
                    return t;
                }
            });
    private static final java.util.concurrent.atomic.AtomicBoolean PERSIST_PENDING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private static void persistDateTables() {
        if (dateTableFile == null) return;
        if (!PERSIST_PENDING.compareAndSet(false, true)) return;
        try {
            DATE_TABLE_IO.schedule(new Runnable() {
                @Override
                public void run() {
                    try {
                        persistDateTablesNow();
                    } catch (Throwable ignored) {
                    } finally {
                        PERSIST_PENDING.set(false);
                    }
                }
            }, 250, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            PERSIST_PENDING.set(false);
        }
    }

    private static final Object PERSIST_LOCK = new Object();

    /** ★ r163：强制把待落盘的日期表立即写出（供退后台或测试等待持久化使用）。 */
    public static void flushDateTablePersistence() {
        try {
            synchronized (PERSIST_LOCK) {
                persistDateTablesNow();
            }
            PERSIST_PENDING.set(false);
        } catch (Throwable ignored) {
        }
    }

    /** ★ r163.1：该剧是否已有可用日期表（用于「有表则异步刷新、无表才同步首建」）。 */
    public static boolean hasDateTable(String showKey) {
        if (TextUtils.isEmpty(showKey)) return false;
        ensureDateTables();   // r216：惰性载入
        java.util.Map<String, Integer> m = TBL_ORD_TO_DATE.get(showKey.trim());
        return m != null && !m.isEmpty();
    }

    private static void persistDateTablesNow() {
        if (dateTableFile == null) return;
        // r216：表还没从磁盘载入时**不能**写 —— 否则会把"空表"覆盖回文件，把持久化的历史表擦掉。
        // 载入进行中同理（tblPut 入口会先 ensureDateTables，所以"已载入"是写入的前提）。
        if (!dateTableLoaded) return;
        synchronized (PERSIST_LOCK) {
        java.io.BufferedWriter w = null;
        try {
            w = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                    new java.io.FileOutputStream(dateTableFile), "UTF-8"));
            w.write("#TBL\t" + TBL_PERSIST_VERSION + "\n");
            // 单值表：show \t key \t date
            for (Map.Entry<String, Map<String, Integer>> e : TBL_ORD_TO_DATE.entrySet()) {
                for (Map.Entry<String, Integer> kv : e.getValue().entrySet()) {
                    w.write(e.getKey());
                    w.write('\t');
                    w.write(kv.getKey());
                    w.write('\t');
                    w.write(String.valueOf(kv.getValue()));
                    w.write('\n');
                }
            }
            // ★ r239：票数表：V \t show \t dkey \t okey \t votes
            for (Map.Entry<String, Map<String, Map<String, Double>>> se : TBL_DATE_VOTES.entrySet()) {
                for (Map.Entry<String, Map<String, Double>> de : se.getValue().entrySet()) {
                    for (Map.Entry<String, Double> oe : de.getValue().entrySet()) {
                        w.write("V\t");
                        w.write(se.getKey());
                        w.write('\t');
                        w.write(de.getKey());
                        w.write('\t');
                        w.write(oe.getKey());
                        w.write('\t');
                        w.write(String.valueOf(oe.getValue() == null ? 0d : oe.getValue()));
                        w.write('\n');
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (w != null) w.close(); } catch (Exception ignore) { }
        }
        }
    }

    /** 只解析 1~4 位期号（排除 8 位日期包期号），无则 -1。 */
    private static int tblOrdinalOf(String name) {
        if (TextUtils.isEmpty(name)) return -1;
        if (name.contains("EP00")) return 0;
        java.util.regex.Matcher m = TBL_ORD_RE.matcher(name);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException e) { return -1; }
        }
        return -1;
    }

    private static boolean tblIsDeriv(String name) {
        if (TextUtils.isEmpty(name)) return true;
        // ★ r123 统一词表：与 isNonMainFeature 同源判定衍生，杜绝"两套衍生词表不一致"
        //   （旧 TBL_DERIV 缺 人物篇/看片会/慢直播/后花园/会员/番外/精编/未播/vlog/发布会/彩排，
        //    且旧 NON_MAIN_FEATURE 缺 面对面/盲盒）导致建表把衍生/先导当正片、序列错位。
        return isNonMainFeature(name);
    }

    /**
     * 用一对源列表（通常=当前播放源列表 × 目标源列表）刷新该剧的「期号↔日期」日期表。
     * 混合名直接入表；纯期号 × 纯日期则做正片组序对齐（情形4）。
     */
    private static void buildDateTableFromPairNoPersist(String showKey, List<String> a, List<String> b) {
        if (TextUtils.isEmpty(showKey)) return;
        final String key = showKey.trim();
        if (key.isEmpty()) return;
        // 1) 混合名（日期+真期号）直接入表
        List<List<String>> pair = new java.util.ArrayList<>();
        pair.add(a);
        pair.add(b);
        for (List<String> lst : pair) {
            if (lst == null) continue;
            // ★ r140：同一播出日可能有多集（如 20261022 的双集 20261022-01/02）。
            //   先按日期分组并给组内条目编「同日位置」，否则 tblPut 会把同日期不同期号判成矛盾并整日作废。
            java.util.Map<Integer, java.util.List<Integer>> byDate = new java.util.LinkedHashMap<>();
            for (int i = 0; i < lst.size(); i++) {
                String n = lst.get(i);
                if (TextUtils.isEmpty(n)) continue;
                if (tblIsDeriv(n)) continue;      // ★ r123：混合名入表也要过滤衍生（面对面/盲盒/人物篇…）
                String of = hybridOrdinalForm(n);
                if (TextUtils.isEmpty(of)) continue;
                int o = tblOrdinalOf(of);
                int d = dateOf(n);
                if (o > 0 && d > 0) {
                    java.util.List<Integer> g = byDate.get(d);
                    if (g == null) { g = new java.util.ArrayList<>(); byDate.put(d, g); }
                    g.add(i);
                }
            }
            for (java.util.Map.Entry<Integer, java.util.List<Integer>> e : byDate.entrySet()) {
                java.util.List<Integer> g = e.getValue();
                // ★ r143：同日多期的「同日位置」必须按期号排序后编号，不能按线路里的原始顺序。
                //   各源对同一天的排序可能不同（如 HD 为 第1期/第2期，闪电为 第2期/第1期），
                //   按原序编号会把同一条目在不同线路写成不同 pos，触发 tblPut 的强证据互相作废，
                //   导致整日 o1/o2 丢失（1639 日志 o1/o2 全 -1 的根因）。
                java.util.Collections.sort(g, new java.util.Comparator<Integer>() {
                    @Override
                    public int compare(Integer i1, Integer i2) {
                        int o1 = tblOrdinalOf(hybridOrdinalForm(lst.get(i1)));
                        int o2 = tblOrdinalOf(hybridOrdinalForm(lst.get(i2)));
                        if (o1 != o2) return o1 < o2 ? -1 : 1;
                        // 同一期的 上/中/下 也按固定顺序排，避免线路把「下」写在「上」前面时 pos 错位。
                        int p1 = extractPart(lst.get(i1));
                        int p2 = extractPart(lst.get(i2));
                        if (p1 != p2) return p1 < p2 ? -1 : 1;
                        return i1 < i2 ? -1 : (i1.intValue() == i2.intValue() ? 0 : 1);
                    }
                });
                int pos = g.size() > 1 ? 1 : 0;
                for (int idx : g) {
                    String n = lst.get(idx);
                    int o = tblOrdinalOf(hybridOrdinalForm(n));
                    tblPut(key, o, e.getKey(), extractPart(n), true, pos);
                    if (pos > 0) pos++;
                }
            }
        }
        // ★ r128(P0)：删除「纯期号源 × 纯日期源 组序对齐」建表(原 alignGroupSequence 调用)。
        //   该路径用"逐条位置对齐"【推断】期号↔日期，属原则1 明令禁止的"推算/猜测建表"：
        //   日期源若含先导/衍生日且无内容词(如 第YYYYMMDD期)会整体偏移、生成错表并被持久化。
        //   现日期表【只由强证据写入】：①混合名(日期+真期号，见上 step1)；②learnCrossDomainFact(带序关系守卫)。
        //   纯期号×纯日期一律不建表(宁空表不写垃圾)；这类跨域对齐改由匹配层兜底推断，且【不回写表】。
        //   （保留上方 step1 混合名入表逻辑；a/b 参数仍被 step1 使用。）
    }

    /** 一对源建表并立即落盘（对外保持 r121 原语义：建完即持久化）。 */
    public static void buildDateTableFromPair(String showKey, List<String> a, List<String> b) {
        buildDateTableFromPairNoPersist(showKey, a, b);
        persistDateTables();
    }

    // ★ r124：已建表签名（按剧名缓存"各线路条数+首尾名 hash"），内容不变不重建，保证幂等/低开销。
    private static final Map<String, String> TBL_BUILT_SIG =
            new java.util.concurrent.ConcurrentHashMap<>();

    // ★ r132：按剧名累积「已知集列表」池（保序去重 + 限量），建表素材不再局限于已打开过的线路。
    private static final java.util.Map<String, java.util.List<List<String>>> KNOWN_LISTS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int KNOWN_LISTS_PER_SHOW = 24;
    private static final int KNOWN_SHOWS_MAX = 48;

    private static java.util.List<List<String>> mergeKnownLists(String key,
                                                               java.util.Collection<List<String>> incoming) {
        java.util.List<List<String>> acc = KNOWN_LISTS.get(key);
        if (acc == null) {
            if (KNOWN_LISTS.size() >= KNOWN_SHOWS_MAX) {
                java.util.Iterator<String> it = KNOWN_LISTS.keySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
            acc = new java.util.ArrayList<>();
            KNOWN_LISTS.put(key, acc);
        }
        synchronized (acc) {
            for (List<String> l : incoming) {
                if (l == null || l.isEmpty() || acc.size() >= KNOWN_LISTS_PER_SHOW) continue;
                if (!containsSameNames(acc, l)) acc.add(new java.util.ArrayList<>(l));
            }
            return new java.util.ArrayList<>(acc);
        }
    }

    /** ★ r147：清掉某剧的派生状态（表、分级、冲突墓碑），供列表集合变化后重建，避免旧冲突把新证据永久挡死。 */
    private static void clearShowTableState(String showKey) {
        if (TextUtils.isEmpty(showKey)) return;
        String key = showKey.trim();
        TBL_ORD_TO_DATE.remove(key);
        TBL_DATE_TO_ORD.remove(key);
        // ★ r239：票数表与去重集合一并清理，避免删除历史后又被票数"复活"
        TBL_DATE_VOTES.remove(key);
        TBL_VOTE_SEEN.remove(key);
        String prefix = key + "#";
        java.util.Iterator<String> it = TBL_CONFLICT.iterator();
        while (it.hasNext()) {
            String one = it.next();
            if (one != null && one.startsWith(prefix)) TBL_CONFLICT.remove(one);
        }
        java.util.Iterator<String> gt = TBL_GRADE.keySet().iterator();
        while (gt.hasNext()) {
            String one = gt.next();
            if (one != null && one.startsWith(prefix)) TBL_GRADE.remove(one);
        }
    }

    /** ★ r147：按全部集名做内容签名（不能只用条数+首尾，否则不同列表可能撞签名）。 */
    private static String buildListsSignature(java.util.List<List<String>> lists) {
        StringBuilder sig = new StringBuilder();
        for (List<String> l : lists) {
            sig.append(l.size()).append(':');
            for (String n : l) {
                sig.append(n == null ? 0 : n.hashCode()).append(',');
            }
            sig.append(';');
        }
        return sig.toString();
    }

    private static boolean containsSameNames(java.util.List<List<String>> acc, List<String> probe) {
        for (List<String> one : acc) {
            if (one.size() != probe.size()) continue;
            boolean same = true;
            for (int i = 0; i < one.size(); i++) {
                String a = one.get(i);
                String b = probe.get(i);
                if (a == null ? b != null : !a.equals(b)) {
                    same = false;
                    break;
                }
            }
            if (same) return true;
        }
        return false;
    }

    // ★ r163：日期表「后台重建 + 突发合并」。
    //   背景：detailFallback harvest 每加载一个源就触发一次 buildDateTableForVod（r132 起素材按剧累积，
    //   每次并入新列表都会换签名 ⇒ 触发一次「清表 + 全两两重建 + 落盘」的 O(L²) 重活，主线程被反复占住）。
    //   现改为：commitHarvest 等高频调用方走 requestBuildDateTable —— 先把集列表并入 KNOWN_LISTS（保证
    //   切源同步建表能看到最新素材），再把「重建」合并到后台单线程，120ms 内的多次请求只重建一次。
    //   注意：不在此处做「跨调用增量建表」，因为 r147 明确要求列表变化后从零重建以清掉早期 TBL_CONFLICT，
    //   增量会重新引入该 bug；后台合并 + 异步已足以消除主线程卡顿（保留表内容口径完全不变）。
    private static final java.util.concurrent.ScheduledExecutorService DATE_TABLE_BUILD =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "date-table-build");
                    t.setDaemon(true);
                    return t;
                }
            });
    private static final java.util.Set<String> BUILD_SCHEDULED =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private static final java.util.Map<String, Object> TABLE_LOCKS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static Object tableLockFor(String key) {
        Object o = TABLE_LOCKS.get(key);
        if (o == null) {
            Object n = new Object();
            Object prev = TABLE_LOCKS.putIfAbsent(key, n);
            o = prev == null ? n : prev;
        }
        return o;
    }

    /**
     * ★ r163：高频建表入口（切源攒池 harvest / prefetch 收割等）。异步 + 合并，不在调用线程做 O(L²) 重建。
     * 同步把集列表并入 KNOWN_LISTS，保证随后切源线程的同步建表能用到最新素材。
     */
    public static void requestBuildDateTable(String showKey, java.util.Collection<List<String>> allLists) {
        if (TextUtils.isEmpty(showKey) || allLists == null) return;
        final String key = showKey.trim();
        if (key.isEmpty()) return;
        try {
            mergeKnownLists(key, allLists);   // 仅累积素材（保序去重），成本远低于建表
        } catch (Throwable ignored) {
        }
        if (!BUILD_SCHEDULED.add(key)) return;   // 已有待执行的重建，合并进来即可
        try {
            DATE_TABLE_BUILD.schedule(new Runnable() {
                @Override
                public void run() {
                    BUILD_SCHEDULED.remove(key);
                    try {
                        // 在锁内再取最新素材做快照：避免「后台任务先取旧快照、等锁期间切源线程又并入了更全的列表」，
                        // 导致后台用旧快照 clear+重建把新列表的条目清掉（列表池只增不减，取最新永远更安全）。
                        synchronized (tableLockFor(key)) {
                            java.util.List<List<String>> known = KNOWN_LISTS.get(key);
                            if (known == null) return;
                            java.util.List<List<String>> snapshot;
                            synchronized (known) {
                                snapshot = new java.util.ArrayList<>(known);
                            }
                            doBuildDateTableWithLists(key, snapshot);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, 120, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            BUILD_SCHEDULED.remove(key);
        }
    }

    /**
     * ★ r124 建表可靠化：传入本剧【所有线路】的集名列表，两两配对建「期号↔日期」表。
     * 与"切源时拿新源列表懒建"解耦——拿到整部剧 seriesMap 时一次按「期号源×日期源」正确姿势建好，
     * 覆盖详情页/搜索页/历史跳播等全部切源入口。幂等：同一批列表重复调用直接返回；每轮只 persist 一次。
     */
    public static void buildDateTableForVod(String showKey, java.util.Collection<List<String>> allLists) {
        if (TextUtils.isEmpty(showKey) || allLists == null) return;
        final String key = showKey.trim();
        if (key.isEmpty()) return;
        // ★ r132：建表素材按剧名【累积】，不再局限于本次传入的这批线路。
        //   切源过程中每加载一个源都会并入它的集列表 —— 即「该影片此刻现有的所有已知集列表」，
        //   只要其中某条列表含有强依据（日期+期号混合名），就会被收进表里。
        java.util.List<List<String>> lists = mergeKnownLists(key, allLists);
        synchronized (tableLockFor(key)) {
            doBuildDateTableWithLists(key, lists);
        }
    }

    /**
     * ★ r163：把「按已知列表重建该剧日期表」的实体逻辑抽出来，供同步与后台两条路径共用。
     *   调用方必须已持有 {@link #tableLockFor(String)} 对应的锁。
     *   ★ 保留 r147 语义：列表集合变化后从零重建（clearShowTableState），避免早期小列表留下的
     *   TBL_CONFLICT 把新证据永久挡死。r163 只把该重建挪到后台并做突发合并（requestBuildDateTable），
     *   不改表内容口径。
     */
    private static void doBuildDateTableWithLists(String key, java.util.List<List<String>> lists) {
        ensureDateTables();   // r216：惰性载入 —— 建表前必须已把磁盘上的历史表读进内存，否则会把旧表当"空"重建并覆盖
        String s = buildListsSignature(lists);
        if (lists.size() < 2) return;
        if (s.equals(TBL_BUILT_SIG.get(key))) return;
        // ★ r147：列表集合变化后必须从零重建。旧实现只换签名、不清理旧表/冲突，
        //   早期小列表建表留下的 TBL_CONFLICT 会把新列表的 o1/o2 永久挡死
        //   （2040 日志 DBG-BUILD lists=11 但 o0/o1/o2 全 -1 的根因）。
        clearShowTableState(key);
        TBL_BUILT_SIG.put(key, s);
        for (int i = 0; i < lists.size(); i++) {
            for (int j = i + 1; j < lists.size(); j++) {
                buildDateTableFromPairNoPersist(key, lists.get(i), lists.get(j));
            }
        }
        persistDateTables();
    }

    /** 期号源 × 日期源：按正片(上/下)单元序列逐条对齐，形态一致且日期单调才写。 */
    private static void alignGroupSequence(String showKey, List<String> periodNames, List<String> dateNames) {
        java.util.List<int[]> pu = new java.util.ArrayList<>(); // {ord, part}
        java.util.Set<Integer> splitOrds = new java.util.HashSet<>();
        for (String n : periodNames) {
            if (tblIsDeriv(n)) continue;
            if (dateOf(n) > 0) continue;
            int o = tblOrdinalOf(n);
            if (o < 0) continue;
            if (extractPart(n) != PART_NONE) splitOrds.add(o);
        }
        for (String n : periodNames) {
            if (tblIsDeriv(n)) continue;
            if (dateOf(n) > 0) continue;
            int o = tblOrdinalOf(n);
            if (o < 0) continue;
            int p = extractPart(n);
            if (p == PART_NONE && splitOrds.contains(o)) continue; // 裸第N期 与上/下并存 → 去重
            pu.add(new int[]{o, p});
        }
        java.util.List<int[]> du = new java.util.ArrayList<>(); // {date, part}
        for (String n : dateNames) {
            if (tblIsDeriv(n)) continue;
            int d = dateOf(n);
            if (d <= 0) continue;
            du.add(new int[]{d, extractPart(n)});
        }
        int lastDate = 0;
        int n = Math.min(pu.size(), du.size());
        for (int i = 0; i < n; i++) {
            int[] p = pu.get(i);
            int[] d = du.get(i);
            if (p[1] != d[1]) break;                 // 分段形态不一致 → 停止
            if (d[0] < lastDate) break;              // 日期必须单调不降（上/下同日，允许相等）
            lastDate = d[0];
            tblPut(showKey, p[0], d[0], p[1], false);
        }
    }

    private static void tblPut(String showKey, int ord, int date, int part, boolean strong) {
        tblPut(showKey, ord, date, part, strong, 0);
    }

    /** ★ r140：pos>0 表示该日期有多集时的「同日位置」，日期→期号写入独立键空间，避免同日不同期被判矛盾。 */
    private static void tblPut(String showKey, int ord, int date, int part, boolean strong, int pos) {
        // r216：惰性载入兜底。载入过程本身也会走 tblPut，此时 dateTableLoading=true 直接跳过，不会自递归。
        ensureDateTables();
        int p = normalizePart(part);
        String ok = tblOrdKey(ord, p);
        String dk = pos > 0 ? tblDateKey(date, POS_BASE + pos) : tblDateKey(date, p);
        String gkOrd = showKey + "#" + ok;
        String gkDate = showKey + "#" + dk;
        if (TBL_CONFLICT.contains(gkOrd) || TBL_CONFLICT.contains(gkDate)) {
            return;
        }
        Map<String, Integer> om = TBL_ORD_TO_DATE.get(showKey);
        if (om == null) { om = new java.util.concurrent.ConcurrentHashMap<>(); TBL_ORD_TO_DATE.put(showKey, om); }
        Map<String, Integer> dm = TBL_DATE_TO_ORD.get(showKey);
        if (dm == null) { dm = new java.util.concurrent.ConcurrentHashMap<>(); TBL_DATE_TO_ORD.put(showKey, dm); }
        Integer expD = om.get(ok);          // 该期号已映射到的日期
        Integer expO = dm.get(dk);          // 该日期已映射到的期号
        boolean have = (expD != null) || (expO != null);
        boolean existingStrong = GRADE_STRONG.equals(TBL_GRADE.get(gkOrd))
                || GRADE_STRONG.equals(TBL_GRADE.get(gkDate));
        if (have) {
            boolean consistent = (expD == null || expD == date) && (expO == null || expO == ord);
            if (!consistent) {
                // 弱证据永不覆盖、也不作废既有（Q2）
                if (!strong) return;
                if (existingStrong) {
                    // 强 vs 强 同级矛盾 → 双向作废
                    if (expD != null) { om.remove(ok); TBL_GRADE.remove(gkOrd); }
                    if (expO != null) {
                        dm.remove(dk);
                        String okO = tblOrdKey(expO, p);
                        om.remove(okO);
                        TBL_GRADE.remove(showKey + "#" + okO);
                    }
                    TBL_CONFLICT.add(gkOrd);
                    TBL_CONFLICT.add(gkDate);
                    TBL_GRADE.remove(gkOrd); TBL_GRADE.remove(gkDate);
                    return;
                }
                // 强证据覆盖弱/旧记录：先清掉旧的反向映射，再写新值
                if (expD != null && expD != date) {
                    String dkD = tblDateKey(expD, p);
                    dm.remove(dkD); TBL_GRADE.remove(showKey + "#" + dkD);
                }
                if (expO != null && expO != ord) {
                    String okO = tblOrdKey(expO, p);
                    om.remove(okO); TBL_GRADE.remove(showKey + "#" + okO);
                }
            }
        }
        if (!om.containsKey(ok) && om.size() < TBL_LIMIT_PER_SHOW) om.put(ok, date);
        if (!dm.containsKey(dk) && dm.size() < TBL_LIMIT_PER_SHOW) dm.put(dk, ord);
        if (strong) {
            TBL_GRADE.put(gkOrd, GRADE_STRONG);
            TBL_GRADE.put(gkDate, GRADE_STRONG);
        } else {
            if (TBL_GRADE.get(gkOrd) == null) TBL_GRADE.put(gkOrd, GRADE_WEAK);
            if (TBL_GRADE.get(gkDate) == null) TBL_GRADE.put(gkDate, GRADE_WEAK);
        }
    }

    /**
     * ★ r239：带「来源」的 tblPut —— 在写入单值表的同时投一票（按 源+集 去重）。
     *
     * <p>票数表与单值表<b>并行</b>维护：单值表保持 r128/r140 的 STRONG/WEAK 与
     * 「同级矛盾双向作废」语义不变（老路径零风险），票数表只作为**额外的一层仲裁**：
     * 当一个错源把既有正确映射作废时，多数票仍能把它捞回来。
     * 查询侧优先读票数表（见 {@link #lookupOrdinalOfDate(String, int, int)}）。</p>
     *
     * @param srcKey 证据来源（源 key），用于「同一源同一条目只计一票」
     * @param name   条目名（去重第二维）
     */
    private static void tblPutVoted(String showKey, int ord, int date, int part, boolean strong,
                                    int pos, String srcKey, String name) {
        // 先投票（去重），再走原有单值表逻辑
        int votePart = pos > 0 ? (POS_BASE + pos) : normalizePart(part);
        tblVote(showKey, date, votePart, ord, srcKey, name);
        tblPut(showKey, ord, date, part, strong, pos);
    }

    /** r128：清掉某剧的全部证据级别标注（内存）。 */
    private static void clearGradeForShow(String showKey) {
        if (TextUtils.isEmpty(showKey)) return;
        String pre = showKey + "#";
        java.util.Iterator<String> it = TBL_GRADE.keySet().iterator();
        while (it.hasNext()) {
            if (it.next().startsWith(pre)) it.remove();
        }
    }

    /** 查该剧「期号→日期」；part 未命中再回落无分段/上。未命中 -1。 */
    public static int lookupDateOfOrdinal(String showKey, int ord, int part) {
        if (TextUtils.isEmpty(showKey) || ord < 0) return -1;
        ensureDateTables();   // r216：惰性载入
        Map<String, Integer> om = TBL_ORD_TO_DATE.get(showKey.trim());
        if (om == null) return -1;
        Integer v = om.get(tblOrdKey(ord, normalizePart(part)));
        if (v == null) v = om.get(tblOrdKey(ord, PART_NONE));
        if (v == null) v = om.get(tblOrdKey(ord, PART_UP));
        if (v == null) v = om.get(tblOrdKey(ord, PART_DOWN));
        if (v == null) v = om.get(tblOrdKey(ord, PART_MIDDLE));
        if (v == null) {
            // ★ r140：同日多集只写 POS 键，普通键空缺 → 从 POS 键反查唯一日期
            Map<String, Integer> dm = TBL_DATE_TO_ORD.get(showKey.trim());
            if (dm != null) {
                for (Map.Entry<String, Integer> e : dm.entrySet()) {
                    if (e.getValue() == null || e.getValue().intValue() != ord) continue;
                    int bar = e.getKey().lastIndexOf('|');
                    int pp;
                    try { pp = Integer.parseInt(e.getKey().substring(bar + 1)); } catch (Exception ex) { continue; }
                    if (pp < POS_BASE) continue;
                    int bar1 = e.getKey().indexOf('|');
                    int dd;
                    try { dd = Integer.parseInt(e.getKey().substring(1, bar1)); } catch (Exception ex) { continue; }
                    if (v != null && v.intValue() != dd) return -1;
                    v = dd;
                }
            }
        }
        return v == null ? -1 : v;
    }

    /** 查该剧「日期→期号」；未命中 -1。 */
    public static int lookupOrdinalOfDate(String showKey, int date, int part) {
        if (TextUtils.isEmpty(showKey) || date <= 0) return -1;
        ensureDateTables();   // r216：惰性载入
        // ★ r239：先看票数表 —— 多数源一致的映射优先于单值表
        //   （单值表会被一个错源"强 vs 强双向作废"毁掉，票数表能把它捞回来）。
        int voted = tblTopOrdinal(showKey, date, normalizePart(part));
        if (voted >= 0) return voted;
        Map<String, Integer> dm = TBL_DATE_TO_ORD.get(showKey.trim());
        if (dm == null) return -1;
        Integer v = dm.get(tblDateKey(date, normalizePart(part)));
        if (v == null) v = dm.get(tblDateKey(date, PART_NONE));
        if (v == null) v = dm.get(tblDateKey(date, PART_UP));
        if (v == null) v = dm.get(tblDateKey(date, PART_DOWN));
        if (v == null) v = dm.get(tblDateKey(date, PART_MIDDLE));
        if (v == null) {
            // ★ r140：同日多集只写 POS 键 → 组内期号唯一时可直接返回
            java.util.Set<Integer> uniq = new java.util.HashSet<>();
            for (Map.Entry<String, Integer> e : dm.entrySet()) {
                if (!e.getKey().startsWith("d" + date + "|")) continue;
                int bar = e.getKey().lastIndexOf('|');
                int pp;
                try { pp = Integer.parseInt(e.getKey().substring(bar + 1)); } catch (Exception ex) { continue; }
                if (pp >= POS_BASE && e.getValue() != null) uniq.add(e.getValue());
            }
            if (uniq.size() == 1) v = uniq.iterator().next();
        }
        return v == null ? -1 : v;
    }

    /** ★ r140：查「日期 + 同日位置」对应的期号（一天多集：20261022-01 → 第1期）。 */
    public static int lookupOrdinalOfDatePos(String showKey, int date, int pos) {
        if (TextUtils.isEmpty(showKey) || date <= 0 || pos <= 0) return -1;
        ensureDateTables();   // r216：惰性载入
        Map<String, Integer> dm = TBL_DATE_TO_ORD.get(showKey.trim());
        if (dm == null) return -1;
        Integer v = dm.get(tblDateKey(date, POS_BASE + pos));
        if (v != null) return v;
        // 退化：该日期所有当日位置指向同一期号（第3期上/中/下）→ 期号唯一，可直接用
        java.util.Set<Integer> uniq = new java.util.HashSet<>();
        for (Map.Entry<String, Integer> e : dm.entrySet()) {
            if (!e.getKey().startsWith("d" + date + "|")) continue;
            int bar = e.getKey().lastIndexOf('|');
            int pp;
            try { pp = Integer.parseInt(e.getKey().substring(bar + 1)); } catch (Exception ex) { continue; }
            if (pp >= POS_BASE) uniq.add(e.getValue());
        }
        return uniq.size() == 1 ? uniq.iterator().next().intValue() : -1;
    }

    /**
     * ★ r150：查「日期+期号」对应的精确分段（只认 {@code d<date>|UP/MIDDLE/DOWN} 强证据键）。
     *
     * <p>不能改用 {@link #lookupDateOfOrdinal} 反推：该方法带多级 fallback
     * （请求分段→NONE→UP→DOWN→MIDDLE），当表里只有一条 DOWN 记录时，查 UP/MIDDLE 也会
     * 返回同一个日期，导致「第1期：初舞台（上/下）」无法区分。</p>
     *
     * @return 唯一匹配的 {@link #PART_UP}/{@link #PART_MIDDLE}/{@link #PART_DOWN}；无记录或多义返回 {@link #PART_NONE}
     */
    public static int lookupPartOfDateOrdinal(String showKey, int date, int ord) {
        if (TextUtils.isEmpty(showKey) || date <= 0 || ord <= 0) return PART_NONE;
        ensureDateTables();   // r216：惰性载入
        Map<String, Integer> dm = TBL_DATE_TO_ORD.get(showKey.trim());
        if (dm == null) return PART_NONE;
        int found = PART_NONE;
        for (int p = PART_UP; p <= PART_DOWN; p++) {
            Integer v = dm.get(tblDateKey(date, p));
            if (v == null || v.intValue() != ord) continue;
            if (found != PART_NONE && found != p) return PART_NONE;
            found = p;
        }
        return found;
    }

    /** ★ r140：反查某期号在对应日期的「同日位置」（第2期 → 2），供纯期号→日期式目标定位用。 */
    public static int lookupPosOfOrdinal(String showKey, int ord, int date) {
        if (TextUtils.isEmpty(showKey) || ord <= 0 || date <= 0) return -1;
        ensureDateTables();   // r216：惰性载入
        Map<String, Integer> dm = TBL_DATE_TO_ORD.get(showKey.trim());
        if (dm == null) return -1;
        for (Map.Entry<String, Integer> e : dm.entrySet()) {
            if (!e.getKey().startsWith("d" + date + "|")) continue;
            if (e.getValue() == null || e.getValue().intValue() != ord) continue;
            int bar = e.getKey().lastIndexOf('|');
            int pp;
            try { pp = Integer.parseInt(e.getKey().substring(bar + 1)); } catch (Exception ex) { continue; }
            if (pp >= POS_BASE) return pp - POS_BASE;
        }
        return -1;
    }

    /**
     * ★ r140：同日多集若是「同一期的 上/中/下」，按同日位置推出分段；不同期则返回 -1（不参与分段推断）。
     */
    private static int partFromPos(String showKey, int date, int pos) {
        if (TextUtils.isEmpty(showKey) || date <= 0 || pos <= 0) return -1;
        ensureDateTables();   // r216：惰性载入
        Map<String, Integer> dm = TBL_DATE_TO_ORD.get(showKey.trim());
        if (dm == null) return -1;
        java.util.Set<Integer> ords = new java.util.HashSet<>();
        int maxPos = 0;
        for (Map.Entry<String, Integer> e : dm.entrySet()) {
            if (!e.getKey().startsWith("d" + date + "|")) continue;
            int bar = e.getKey().lastIndexOf('|');
            int pp;
            try { pp = Integer.parseInt(e.getKey().substring(bar + 1)); } catch (Exception ex) { continue; }
            if (pp < POS_BASE) continue;
            ords.add(e.getValue());
            maxPos = Math.max(maxPos, pp - POS_BASE);
        }
        if (ords.size() != 1 || maxPos < 2) return -1;   // 组内不同期 → 不是分段关系
        if (pos == 1) return PART_UP;
        if (pos == 2) return maxPos >= 3 ? PART_MIDDLE : PART_DOWN;
        if (pos == 3) return PART_DOWN;
        return -1;
    }

    /** 清空某剧日期表（历史记录删除时调用）。 */
    public static void clearDateTable(String showKey) {
        if (TextUtils.isEmpty(showKey)) return;
        // r216：必须先确保表已载入 —— 否则"删了内存里不存在的条目"，且 persist 因未载入被跳过，
        //   下次惰性载入又会把这条从磁盘读回来（等于删除无效）。
        ensureDateTables();
        String key = showKey.trim();
        clearShowTableState(key);
        TBL_BUILT_SIG.remove(key);
        KNOWN_LISTS.remove(key);
        clearGradeForShow(key);
        persistDateTables();
    }

    /** 清空全部剧的日期表（"清空历史记录"时调用，随历史一并清理）。 */
    public static void clearAllDateTables() {
        ensureDateTables();   // r216：先载入再清，才能把"清空"落盘
        TBL_ORD_TO_DATE.clear();
        TBL_DATE_TO_ORD.clear();
        TBL_DATE_VOTES.clear();
        TBL_VOTE_SEEN.clear();
        TBL_CONFLICT.clear();
        TBL_BUILT_SIG.clear();
        KNOWN_LISTS.clear();
        TBL_GRADE.clear();
        persistDateTables();
    }

    /**
     * r121 匹配层：用日期表确定落点（优先于簇秩猜）。仅跨域时启用；命中才返回下标，否则 -1 原样放行。
     */
    public static int matchByDateTable(String showKey, String currentName,
                                       List<String> sourceNames, List<String> targetNames) {
        if (TextUtils.isEmpty(showKey) || TextUtils.isEmpty(currentName)
                || targetNames == null || targetNames.isEmpty()) return -1;
        if (isNonMainEntryName(currentName)) return -1;
        if (!needsCrossDomainResolve(currentName, targetNames)) return -1;
        buildDateTableFromPair(showKey, sourceNames, targetNames);
        int curDate = dateOf(currentName);
        int curOrd = tblOrdinalOf(currentName);
        int curPart = extractPart(currentName);
        if (curDate <= 0 && curOrd >= 0) {
            int d = lookupDateOfOrdinal(showKey, curOrd, curPart);
            if (d > 0) {
                // ★ r140：同日多集时用「同日位置」合成定位名，避免 findIndexByDate 永远取第一条
                int pos = curPart != PART_NONE ? dayPositionOf(currentName, 0)
                        : lookupPosOfOrdinal(showKey, curOrd, d);
                String locator = pos > 0
                        ? (d + "-" + (pos < 10 ? "0" + pos : String.valueOf(pos)))
                        : currentName;
                int idx = findIndexByDate(String.valueOf(d), targetNames, locator);
                if (idx >= 0) return idx;
            }
            return -1;
        }
        if (curDate > 0 && curOrd < 0) {
            // ★ r140：`20261022-01` 这类「日期-同日序号」，先按位置查同日第几集，再回落到分段键
            int pos = dayPositionOf(currentName, 0);
            int o = pos > 0 ? lookupOrdinalOfDatePos(showKey, curDate, pos) : -1;
            if (o <= 0) o = lookupOrdinalOfDate(showKey, curDate, curPart);
            if (o > 0) {
                // 同日多集且是同一期的 上/中/下 时，按位置推出分段，避免「-2」落到「上」
                int wantPart = partFromPos(showKey, curDate, pos);
                // ★ r150：跨日 上/下（20260815 上、20260816 下）不是同日 POS 键，partFromPos 返回 -1；
                //   改查「日期+期号」的精确分段，避免目标列表第一条「第1期：初舞台（上）」抢走 20260816。
                if (wantPart <= 0) wantPart = lookupPartOfDateOrdinal(showKey, curDate, o);
                int idx = findIndexByEpisode(currentName, o, targetNames, wantPart);
                if (idx >= 0) return idx;
            }
        }
        return -1;
    }

    // ============ r112：真混合集名锚点（日期 ↔ 期号，按片名隔离）============
    //
    // 【要解决的问题】同一「第N期」在不同采集源可能指不同播出日期：实测《魔力歌先生》
    //   源 172116 把 20260410 标成「第4期上」，而 jisu/101839 把 20260403 标成「第4期上」。
    //   切源若按「期号名字」比（4==4），会把 20260410 的内容切到 jisu 的「第4期上」(实为 0403)。
    //   唯一可靠的不变量是「播出日期」。而 baofeng/136391 这类源用『20260410(第5期上)』
    //   这种「日期+真期号」的混合名，本身就是权威锚点：0410 ↔ 第5期。
    //
    // 【做法】在任一源详情加载时，把该源列表里「同时带日期与真期号」的条目抽成
    //   日期→期号 对照表（按片名隔离，避免跨剧污染）。切源遇到目标源只有期号、
    //   没有日期时，用「当前播放流 URL 里的播出日期」查该表得到规范期号，再按规范期号定位。
    //   注意：『第20260410期上』是"日期包在期号里"的伪期号（{@link #hybridOrdinalForm}
    //   会返回 null），天然被排除。
    //
    // 【安全】只做精确命中，不做外推；同一天出现两个不同期号 → 判为不可信并剔除该日，
    //   宁可退回旧链路（可能不切）也不切错。整表按片名隔离 + 有上限，避免无界增长。
    // 【r122】原 ANCHOR_DATE_TO_ORD / ANCHOR_AMBIGUOUS / ANCHOR_LOCK / ANCHOR_LIMIT_PER_SHOW
    //   已删除：锚点统一并入下方日期表(TBL_*)，按剧名隔离、持久化、冲突墓碑。

    /**
     * 从某源的完整集名列表收割「日期 ↔ 真期号」锚点（r112）。
     *
     * @param showKey 片名（用于按剧隔离；为空则忽略）
     * @param lists   该源各线路的完整集名列表（可多条线路）
     */
    public static void harvestDateOrdinalAnchors(String showKey,
                                                 java.util.Collection<java.util.List<String>> lists) {
        if (TextUtils.isEmpty(showKey) || lists == null || lists.isEmpty()) {
            return;
        }
        String k = showKey.trim();
        if (k.isEmpty()) {
            return;
        }
        boolean any = false;
        for (java.util.List<String> names : lists) {
            if (names == null || names.isEmpty()) {
                continue;
            }
            for (String name : names) {
                if (TextUtils.isEmpty(name)) {
                    continue;
                }
                int d = dateOf(name);
                if (d < 19900101) {
                    continue;               // 无有效播出日期
                }
                // 真混合式：日期 + 可解析的真期号；伪期号（第YYYYMMDD期）返回 null 被排除
                String of = hybridOrdinalForm(name);
                if (TextUtils.isEmpty(of)) {
                    continue;
                }
                int o = extractOrdinal(of);
                if (o <= 0 || o >= 1000) {
                    continue;
                }
                // r122：写入统一日期表（按剧名隔离、冲突墓碑、持久化），不再建独立 ANCHOR 表
                tblPut(k, o, d, extractPart(name), true);
                any = true;
            }
        }
        if (any) {
            persistDateTables();
        }
    }

    /**
     * 用日期查规范期号（r112，仅精确命中，不外推）。
     *
     * @return 期号；未收录/该日不可信时返回 -1
     */
    public static int ordinalOfDateFromAnchor(String showKey, String dateStr) {
        if (TextUtils.isEmpty(dateStr)) {
            return -1;
        }
        int d;
        try {
            d = Integer.parseInt(dateStr.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
        return ordinalOfDateFromAnchor(showKey, d);
    }

    /** @see #ordinalOfDateFromAnchor(String, String) */
    public static int ordinalOfDateFromAnchor(String showKey, int date) {
        if (date <= 0 || TextUtils.isEmpty(showKey)) {
            return -1;
        }
        // r122：锚点已并入统一日期表（按剧名隔离），精确查询 日期→期号。
        return lookupOrdinalOfDate(showKey.trim(), date, PART_NONE);
    }

    /**
     * 在目标列表里定位指定日期的条目（记事实时用来反查分段口径）。
     *
     * @param date  播出日期 YYYYMMDD
     * @param names 目标集名列表
     * @return 命中的条目名；未命中返回 null
     */
    private static String nameOfDate(List<String> names, int date) {
        if (names == null || date <= 0) {
            return null;
        }
        for (String n : names) {
            if (!TextUtils.isEmpty(n) && dateOf(n) == date) {
                return n;
            }
        }
        return null;
    }

    /**
     * 切源落点<b>可信度</b>自检：供调用方判断"这次切源是否落对了"。
     *
     * <p>用于<b>冷启动探路</b>的触发判据。冷启动的典型症状不是"没匹配上"，
     * 而是<b>错切到了一个确实存在的条目</b>（实测歌手2026：第8期被算成「第20260703期」，
     * 应为「第20260710期」），所以必须能识别"落了但不可信"。</p>
     *
     * @return true 表示落点可信或无法判定；false 表示序明显矛盾（很可能错了）
     */
    public static boolean isMatchTrusted(String currentName, String matchedName,
                                         List<String> sourceNames, List<String> targetNames) {
        if (TextUtils.isEmpty(currentName) || TextUtils.isEmpty(matchedName)) {
            return false;                       // 没落上 → 交给探路
        }
        int ordinal = leadingOrdinalOf(currentName);
        if (ordinal <= 0) {
            return true;                        // 当前集名不带期号，本就无从判断
        }
        return rankConsistent(ordinal, matchedName, sourceNames, targetNames);
    }

    /**
     * 冷启动探路：先从<b>其它可用源</b>把「第N期 = 某日期」这个事实建立起来，再回到目标源精确落位。
     *
     * <p><b>要解决的问题</b>：目标源是"全无名日期式"（{@code 第YYYYMMDD期}，每条都不带内容词）时，
     * 本地无法区分「正片」与「期内的每日衍生条目」，于是首播基准会认错，整体偏移一期。
     * 实测（歌手2026 冷启动）：第8期被算成「第20260703期」（应为 0710）。
     * 而同节目在裸日期式的可靠源上落点是准的 —— 先从它把事实建起来，目标源立刻变准。</p>
     *
     * <p><b>实测收益</b>（真实列表，每轮清空事实表模拟冷启动）：
     * 无探路 正确 11 / 错 22；有探路 正确 30 / 错 3。对本来已正确的场景无损害。</p>
     *
     * <p><b>生效前提</b>：当前集名必须能解析出期号（{@code 第N期}/{@code 第N期上}）。
     * 源侧本身就是日期式时探路无意义 —— 那种情况两侧都是日期，建不出新事实，
     * 直接返回 -1 交回原流程。</p>
     *
     * @param currentName  当前集名（旧源）
     * @param sourceNames 旧源完整列表
     * @param targetNames 目标源完整列表
     * @param otherLists  其它可用源的完整列表（可为空）
     * @return 修正后的目标源下标；无修正返回 -1
     */
    public static int probeFactFromOtherSources(String showKey, String currentName,
                                                List<String> sourceNames,
                                                List<String> targetNames,
                                                List<List<String>> otherLists) {
        if (TextUtils.isEmpty(currentName) || sourceNames == null
                || targetNames == null || otherLists == null) {
            return -1;
        }
        int si = sourceNames.indexOf(currentName);
        if (si < 0) {
            return -1;
        }
        int ordinal = leadingOrdinalOf(currentName);
        if (ordinal <= 0) {
            return -1;                // 源侧无期号 → 建不出事实，放弃探路
        }
        int part = extractPart(currentName);
        for (List<String> other : otherLists) {
            if (other == null || other.isEmpty()) {
                continue;
            }
            int ro = locate(currentName, si, sourceNames, other);
            if (ro < 0 || ro >= other.size()) {
                continue;
            }
            String probeName = other.get(ro);
            if (TextUtils.isEmpty(probeName) || probeName.equals(currentName)) {
                continue;
            }
            // 探路候选必须"像正片"：非衍生条目，且没有附加内容词
            if (!looksLikeMainEpisode(probeName) || dateOf(probeName) <= 0) {
                continue;
            }
            // 序关系守卫用**真实规模的探路列表**入参。
            // ★ 这里绝不能用 Collections.singletonList(探路名)：单元素列表的正片序只有 1 项，
            //   会让守卫把**正确**的探路结果也判成"不可信"，探路完全失效。
            if (!rankConsistent(ordinal, probeName, sourceNames, other)) {
                continue;
            }
            // 事实成立 → 记下来，并立刻用它重解目标源
            learnCrossDomainFact(showKey, currentName, probeName, sourceNames, other);
            int again = locate(currentName, si, sourceNames, targetNames);
            if (again >= 0) {
                return again;
            }
        }
        return -1;
    }

    /**
     * 集名是否"像正片"：不是衍生条目，且除日期/期号/分段外没有其它内容词。
     *
     * <p>用于筛选探路候选。必须排除带内容词的条目（如 {@code 20260810直拍}）——
     * 实测曾因随手取到这种条目，建了个错误锚点，比不探路更糟。</p>
     */
    public static boolean looksLikeMainEpisode(String name) {
        // isMainEntry 只有带 FeatureLabels 的重载；此处是公开 API 拿不到 labels，
        // 传 null 表示"不依赖采集到的系列标签"，与 isNonMainEntry(name) 单参口径一致。
        if (TextUtils.isEmpty(name) || isNonMainEntry(name) || !isMainEntry(name, null)) {
            return false;
        }
        String residue = stripMainResidue(name);
        if (TextUtils.isEmpty(residue)) {
            return true;
        }
        // 剥掉日期/分段后剩下的纯数字就是期号本身（如「第4期上」→ "4"），仍算正片
        boolean allDigits = true;
        for (int i = 0; i < residue.length(); i++) {
            if (!Character.isDigit(residue.charAt(i))) {
                allDigits = false;
                break;
            }
        }
        if (allDigits) {
            return true;
        }
        // 允许残留的只有分段标记（上/中/下）与「期」字
        for (int i = 0; i < residue.length(); i++) {
            char c = residue.charAt(i);
            if (c != '上' && c != '中' && c != '下' && c != '期'
                    && !Character.isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 序关系守卫：期号在源列表正片序列里的排名，是否与该集在目标列表正片序列里的排名相符。
     *
     * <p>用于识别"冷启动错切 → 事实表被永久污染"。两侧列表缺任一方时跳过校验（放行）。</p>
     *
     * @return true 表示序相符或无法判定（可入库）；false 表示序明显矛盾（拒绝入库）
     */
    private static boolean rankConsistent(int ordinal, String matchedInList,
                                          List<String> sourceNames, List<String> targetNames) {
        if (sourceNames == null || targetNames == null
                || sourceNames.isEmpty() || targetNames.isEmpty()) {
            return true;                       // 无从判定，放行
        }
        // 目标列表里该集在正片序列中的排名（0 起）
        int tgtRank = mainFeatureRankOf(matchedInList, targetNames);
        if (tgtRank < 0) {
            return true;
        }
        // 源侧：用「第N期」在源列表正片序列里的排名作为参照
        int srcRank = ordinal - 1;
        List<Integer> srcSeq = mainFeatureSequence(sourceNames, null);
        if (!srcSeq.isEmpty()) {
            // 源列表是正片式（能识别期号）→ 直接按期号定位更准
            int byOrd = -1;
            for (int i = 0; i < srcSeq.size(); i++) {
                EpisodeKey k = parse(sourceNames.get(srcSeq.get(i)));
                if (k.domain == DOMAIN_ORDINAL && k.ordinal == ordinal) {
                    byOrd = i;
                    break;
                }
            }
            if (byOrd >= 0) {
                srcRank = byOrd;
            } else {
                return true;                   // 源侧找不到该期号，无从判定
            }
        }
        int maxRank = Math.max(srcRank, tgtRank);
        if (maxRank <= 0) {
            return true;
        }
        // 序偏差不超过 50% 视为正常（两侧正片数不同、衍生条目分布不同都会造成偏差）
        return Math.abs(srcRank - tgtRank) * 2 <= maxRank;
    }

    /** 条目在列表正片序列中的排名（0 起）；不是正片或找不到返回 -1。 */
    private static int mainFeatureRankOf(String name, List<String> names) {
        if (TextUtils.isEmpty(name) || names == null) {
            return -1;
        }
        List<Integer> seq = mainFeatureSequence(names, null);
        int idx = indexOfIgnoreCase(seq, names, name);
        return idx;
    }

    /** 在 names 中找到 name 的下标（线性查找，列表规模小）；找不到返回 -1。 */
    private static int indexOfIgnoreCase(List<Integer> seq, List<String> names, String name) {
        int r = -1;
        for (int k = 0; k < seq.size(); k++) {
            int i = seq.get(k);
            if (i >= 0 && i < names.size() && TextUtils.equals(names.get(i), name)) {
                return k;
            }
        }
        return r;
    }

    /**
     * 记事实的统一入口：从"一次成功的跨域对齐"中抽取两侧的（期号, 日期）。
     *
     * <p>调用时机：任何跨命名域成功落位之后。两侧名字至少有一侧带日期、
     * 另一侧带期号（或两侧都是「第YYYYMMDD期」这类双语义）时才真正入库。</p>
     *
     * @param currentName 切源前（旧源）的集名
     * @param matchedName 切源后（新源）命中的集名
     */
    public static void learnCrossDomainFact(String currentName, String matchedName) {
        learnCrossDomainFact(null, currentName, matchedName, null, null);
    }

    /**
     * 带<b>序关系守卫</b>的记事实入口（推荐调用）。
     *
     * <p><b>为什么必须加守卫</b>：事实表采用"先到为准"，一旦入库就是<b>永久</b>的。
     * 而冷启动时的错切（例如全无名日期源把「第8期」算成「第20260703期」，
     * 正确应为第20260722期）会把错事实钉死，之后<b>每一次</b>切源都被它带偏 ——
     * 实测歌手2026 的事实表会错成 {@code 8=20260703、7=20260626}，整体错一期。</p>
     *
     * <p>守卫原理：期号在源列表正片序列里的<b>序</b>必须与命中项在目标列表正片序列里的
     * <b>序</b>同向且大致相当。上面那个错例里，「第8期」在源侧正片序列排第8，
     * 而命中的「第20260703期」在目标侧只排第 30 位 —— 序严重不符，即为可疑，入库前否决。</p>
     *
     * @param sourceNames 旧源列表（可为null → 跳过守卫）
     * @param targetNames 新源列表（可为null → 跳过守卫）
     */
    public static void learnCrossDomainFact(String currentName, String matchedName,
                                            List<String> sourceNames, List<String> targetNames) {
        learnCrossDomainFact(null, currentName, matchedName, sourceNames, targetNames);
    }

    /**
     * 带剧名（showKey）重载（r122）：强证据写入<b>该剧</b>的统一日期表（不再有全局事实表）。
     */
    public static void learnCrossDomainFact(String showKey, String currentName, String matchedName,
                                            List<String> sourceNames, List<String> targetNames) {
        learnCrossDomainFact(showKey, currentName, matchedName, sourceNames, targetNames, null, null);
    }

    /**
     * ★ r239：带<b>证据来源</b>的重载 —— 在原有「强证据写单值表」之外，额外投一票。
     *
     * <p>为什么要来源：票数按「源+集」去重累加，同一源把同一集重复解析 N 次只算 1 票，
     * 否则反复切源会凭空刷票、把错映射顶成多数。</p>
     *
     * @param srcKey     证据来源（源 key），可为 null（不去重）
     * @param curEpName  当前条目名（用于票数去重的第二维；null 则用 currentName）
     */
    public static void learnCrossDomainFact(String showKey, String currentName, String matchedName,
                                            List<String> sourceNames, List<String> targetNames,
                                            String srcKey, String curEpName) {
        if (TextUtils.isEmpty(showKey) || TextUtils.isEmpty(currentName) || TextUtils.isEmpty(matchedName)) {
            return;
        }
        int curDate = dateOf(currentName);
        int curOrd = leadingOrdinalOf(currentName);
        int tgtDate = dateOf(matchedName);
        int tgtOrd = leadingOrdinalOf(matchedName);
        int part = extractPart(matchedName);
        String voteName = TextUtils.isEmpty(curEpName) ? currentName : curEpName;
        // 方向一：旧源给日期、新源给期号
        if (curDate > 0 && curOrd <= 0 && tgtOrd > 0 && tgtOrd < 1000) {
            if (rankConsistent(tgtOrd, matchedName, sourceNames, targetNames)) {
                tblPutVoted(showKey.trim(), tgtOrd, curDate, part, true, 0, srcKey, voteName);
            }
            return;
        }
        // 方向二：旧源给期号、新源给日期
        // 守卫要在**目标列表**里查命中项的序，故传 matchedName（不是 currentName）
        if (curOrd > 0 && curOrd < 1000 && curDate <= 0 && tgtDate > 0) {
            if (rankConsistent(curOrd, matchedName, sourceNames, targetNames)) {
                tblPutVoted(showKey.trim(), curOrd, tgtDate, part, true, 0, srcKey, voteName);
            }
            return;
        }
        // 方向三：两侧都是日期式 → 不产生新的期号锚点，跳过。
        //   （这类对齐不提供"期号 ↔ 日期"的对应关系，强行入库反而会污染事实表。）
    }

    /**
     * 取"领衔期号"（真正的「第N期 / 第N集」），排除「第20260515期」这种日期包裹式。
     *
     * <p>供冷启动探路判断"当前集名是否带期号"（不带则建不出跨源事实，无需探路）。</p>
     *
     * @param name 集名
     * @return 期号；非期数式或为日期包裹式时返回 -1
     */
    public static int leadingOrdinalOf(String name) {
        if (TextUtils.isEmpty(name)) {
            return -1;
        }
        // 名字里含 8 位日期 → 是「第YYYYMMDD期」包裹式，期号语义即日期，不算期数
        if (dateOf(name) > 0) {
            return -1;
        }
        return extractOrdinal(name);
    }

    /**
     * 第 -1 层：跨源事实查表。
     *
     * <p>命中即返回——这是<b>唯一被两侧同时证实过</b>的对应关系，
     * 优先级高于任何启发式（第0层位置映射、期标签、簇秩、周更快照）。</p>
     *
     * <p>之所以放在最前面：那些启发式在"两侧都是密集日更/衍生条目夹心"的列表上
     * 会整体偏移一期（见类注释【为什么需要它】），而查表法不受列表形态影响。</p>
     *
     * @return 目标列表下标；无记录或目标列表里找不到该日期时返回 -1
     */
    private static int alignByRememberedFact(String showKey, String currentName, int curOrdinal,
                                             boolean curHasDate, int curDate,
                                             int wantPart0, List<String> targetNames) {
        int wantDate = -1;
        int wantOrdinal = -1;
        if (curHasDate) {
            wantOrdinal = lookupOrdinalOfDate(showKey, curDate, wantPart0);
            if (wantOrdinal <= 0) {
                wantOrdinal = lookupOrdinalOfDate(showKey, curDate, PART_NONE);
            }
            if (wantOrdinal <= 0) {
                // 表里没有这一天 → 用已有锚点外推它的期号
                wantOrdinal = ordinalOfDateByFacts(showKey, curDate, wantPart0);
            }
            if (wantOrdinal > 0) {
                // 有期号 → 按期号在目标里找。
                // ★ 传 currentName（而非单参重载）：这样才能带上分段口径，
                //   避免无分段的「第1期」抢在「第1期上」之前被命中
                //   （实测《我家那闺女2026》豪华源开头有 4 个孤立无分段的「第1期…第4期」）。
                int byOrdinal = findIndexByEpisode(currentName, wantOrdinal, targetNames);
                if (byOrdinal >= 0) {
                    return byOrdinal;
                }
            }
            return -1;
        }
        if (curOrdinal > 0) {
            wantDate = lookupDateOfOrdinal(showKey, curOrdinal, wantPart0);
            if (wantDate <= 0) {
                wantDate = lookupDateOfOrdinal(showKey, curOrdinal, PART_NONE);
            }
            if (wantDate > 0) {
                int byDate = findIndexByDate(String.valueOf(wantDate), targetNames, currentName);
                if (byDate >= 0) {
                    return byDate;
                }
            }
            // 查表没有这一期 → 用已有锚点拟合周更节奏外推（见 alignByFactExtrapolation）
            return alignByFactExtrapolation(showKey, curOrdinal, wantPart0, currentName, targetNames);
        }
        return -1;
    }

    // ================= 第 -2 层：事实锚点外推（用已知锚点拟合周更节奏） =================

    /**
     * 用<b>已记住的事实</b>外推第 N 期的播出日，再按日期落位。
     *
     * <p><b>为什么需要它</b>：查表只能回答"第4期 = 20260612"这种<b>记过的</b>期号。
     * 但用户看的是第5期时，事实表里并没有第5期 —— 若此时直接返回 -1，
     * 就退回"首播日 + 7×(N−1)"的老路，而那条路的基准日可能被"特别企划"污染，
     * 于是又整体偏移一期（实测：第4期能切对，第5期却切到错误条目）。</p>
     *
     * <p><b>怎么做</b>：事实表里只要有<b>两个及以上</b>锚点，
     * 就能拟合出"每期多少天"（周更=7、隔周=14、日更=1），
     * 于是 20260612 + 7 = <b>20260619 = 第5期</b>，可直接落位。
     * 这比"列表首条日期"可靠得多 —— 首条可能是特别企划，而事实锚点是两侧证实的。</p>
     *
     * <p>只有一个锚点时不做外推（无法确定周期，可能是周更也可能是隔周）。</p>
     *
     * @return 目标列表下标；锚点不足或落位失败返回 -1
     */
    private static int alignByFactExtrapolation(String showKey, int curOrdinal, int wantPart0,
                                                 String currentName, List<String> targetNames) {
        if (curOrdinal <= 0 || targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        ensureDateTables();   // r216：惰性载入
        Map<String, Integer> om = showKey == null ? null : TBL_ORD_TO_DATE.get(showKey.trim());
        if (om == null || om.isEmpty()) {
            return -1;
        }
        int p = normalizePart(wantPart0);
        // 收集本分段下已知的（期号 → 日期）锚点
        int minOrd = Integer.MAX_VALUE, maxOrd = Integer.MIN_VALUE;
        long baseDay = 0;
        int baseOrd = 0;
        int anchors = 0;
        for (Map.Entry<String, Integer> e : om.entrySet()) {
            String key = e.getKey();
            int bar = key.lastIndexOf('|');
            if (bar <= 0) {
                continue;
            }
            if (parseIntSafe(key.substring(bar + 1), -1) != p) {
                continue;
            }
            int ord = parseIntSafe(key.substring(1, bar), -1);
            Integer date = e.getValue();
            if (ord <= 0 || date == null || date <= 0) {
                continue;
            }
            anchors++;
            if (ord < minOrd) {
                minOrd = ord;
            }
            if (ord > maxOrd) {
                maxOrd = ord;
            }
            if (baseOrd == 0 || ord < baseOrd) {
                baseOrd = ord;
                baseDay = dayNumberOf(date);
            }
        }
        // 两个锚点才能拟合周期；只有一个时"周更/隔周"无法区分，宁可不做
        if (anchors < 2 || baseOrd == 0 || baseDay <= 0) {
            return -1;
        }
        // 取"跨度 / 期数差"作为每期天数；非整数倍说明锚点来自不同更新节奏，退回
        int ordGap = maxOrd - minOrd;
        long daySpan = 0;
        int baseDate = 0;
        for (Map.Entry<String, Integer> e : om.entrySet()) {
            String key = e.getKey();
            int bar = key.lastIndexOf('|');
            if (bar <= 0 || parseIntSafe(key.substring(bar + 1), -1) != p) {
                continue;
            }
            if (parseIntSafe(key.substring(1, bar), -1) != minOrd) {
                continue;
            }
            baseDate = e.getValue() == null ? 0 : e.getValue();
            break;
        }
        if (baseDate <= 0 || ordGap <= 0) {
            return -1;
        }
        int maxDate = 0;
        for (Map.Entry<String, Integer> e : om.entrySet()) {
            String key = e.getKey();
            int bar = key.lastIndexOf('|');
            if (bar <= 0 || parseIntSafe(key.substring(bar + 1), -1) != p) {
                continue;
            }
            if (parseIntSafe(key.substring(1, bar), -1) != maxOrd) {
                continue;
            }
            maxDate = e.getValue() == null ? 0 : e.getValue();
            break;
        }
        if (maxDate <= 0) {
            return -1;
        }
        daySpan = dayNumberOf(maxDate) - dayNumberOf(baseDate);
        if (daySpan <= 0) {
            return -1;
        }
        long perPeriod = daySpan / ordGap;
        // 只接受"像更新节奏"的周期：日更1 / 周双更2~3 / 周更7 / 隔周14 / 月更28~31
        if (perPeriod < 1 || perPeriod > 31) {
            return -1;
        }
        // 锚点必须严格等比（不整除说明锚点里混入了非正片或缺期），放弃外推
        if (daySpan % ordGap != 0) {
            return -1;
        }
        long expectDay = dayNumberOf(baseDate) + perPeriod * (curOrdinal - baseOrd);
        if (expectDay <= 0) {
            return -1;
        }
        // ★ 容差必须随周期收紧，且日更/周双更一律不放宽。
        //   反例（日更节目缺第5期）：period=1，若沿用 ±3 天容差，
        //   期望日 0604 会静默命中 0603（第4期）——危险的错切。
        //   正确做法是"精确命中，否则不猜"。
        final int tol = perPeriod <= 3 ? 0 : Math.max(1, (int) (perPeriod / 4));
        // 在目标列表里找离期望播出日最近、同分段、且为正片的条目
        int best = -1;
        long bestDist = Long.MAX_VALUE;
        for (int i = 0; i < targetNames.size(); i++) {
            String n = targetNames.get(i);
            if (TextUtils.isEmpty(n) || isNonMainEntry(n)) {
                continue;
            }
            if (normalizePart(extractPart(n)) != p) {
                continue;
            }
            int d = dateOf(n);
            if (d <= 0) {
                continue;
            }
            long dist = Math.abs(dayNumberOf(d) - expectDay);
            if (dist <= tol && dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        return best;
    }

    /** 宽松的字符串转 int，失败返回默认值。 */
    private static int parseIntSafe(String s, int def) {
        if (TextUtils.isEmpty(s)) {
            return def;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    /**
     * 用事实表反推某个播出日期的期号（供"当前集名是日期、目标源是期数式"这一方向使用）。
     *
     * <p><b>为什么需要它</b>：目标侧是 {@code 第N期} 时，得知道"当前日期是第几期"才能落位。
     * 老办法是 {@code firstMainDate + 7×(N−1)}，但对<b>全无名的日期式源</b>
     * （{@code 第20260515期} 其实是"特别企划"）这个基准日会整体偏移一期。
     * 事实表里的锚点是两侧证实的，比任何启发式可靠：
     * 精确命中直接返回；否则用两个锚点的<b>线性夹逼</b>推出期号。</p>
     *
     * @return 期号；无法确定时返回 -1
     */
    private static int ordinalOfDateByFacts(String showKey, int date, int part) {
        if (date <= 0) {
            return -1;
        }
        ensureDateTables();   // r216：惰性载入
        int p = normalizePart(part);
        int exact = lookupOrdinalOfDate(showKey, date, p);
        if (exact > 0) {
            return exact;
        }
        exact = lookupOrdinalOfDate(showKey, date, PART_NONE);
        if (exact > 0) {
            return exact;
        }
        Map<String, Integer> om = showKey == null ? null : TBL_ORD_TO_DATE.get(showKey.trim());
        if (om == null || om.isEmpty()) {
            return -1;
        }
        // 收集本分段下所有锚点：期号 → 日期
        List<int[]> anchors = new ArrayList<>();   // {ordinal, date}
        for (Map.Entry<String, Integer> e : om.entrySet()) {
            String key = e.getKey();
            int bar = key.lastIndexOf('|');
            if (bar <= 0) {
                continue;
            }
            int ps = parseIntSafe(key.substring(bar + 1), -1);
            if (ps != p && ps != PART_NONE) {
                continue;
            }
            int ord = parseIntSafe(key.substring(1, bar), -1);
            Integer d = e.getValue();
            if (ord > 0 && d != null && d > 0) {
                anchors.add(new int[]{ord, d});
            }
        }
        if (anchors.isEmpty()) {
            return -1;
        }
        long targetDay = dayNumberOf(date);
        if (targetDay <= 0) {
            return -1;
        }
        // 两两配对，用「日期差 : 期号差」的比例线性外推
        for (int[] a : anchors) {
            for (int[] b : anchors) {
                if (b[0] <= a[0]) {
                    continue;
                }
                long da = dayNumberOf(a[1]);
                long db = dayNumberOf(b[1]);
                if (da <= 0 || db <= 0 || db <= da || targetDay < da) {
                    continue;
                }
                long dayDiff = db - da;
                if (dayDiff % (b[0] - a[0]) != 0) {
                    continue;
                }
                long perPeriod = dayDiff / (b[0] - a[0]);
                if (perPeriod < 1 || perPeriod > 31) {
                    continue;
                }
                long off = targetDay - da;
                if (off % perPeriod != 0) {
                    continue;
                }
                return a[0] + (int) (off / perPeriod);
            }
        }
        return -1;
    }

    /**
     * 取"跳过开头 skipClusters 个正片簇之后"的第一个带日期正片的日期。
     *
     * <p>用于"开头有特别节目连播被误判成正片"的场景 ——
     * 真第 1 期不在列表首条时用它把首播基准往后挪。</p>
     */
    private static int firstMainDateSkip(List<String> names, FeatureLabels labels, int skipClusters) {
        if (names == null) {
            return -1;
        }
        if (skipClusters <= 0) {
            return firstMainDate(names, labels);
        }
        List<List<Integer>> clusters = buildMainFeatureClusters(names, labels);
        if (clusters.size() <= skipClusters) {
            return -1;
        }
        for (int i = skipClusters; i < clusters.size(); i++) {
            for (int idx : clusters.get(i)) {
                int d = dateOf(names.get(idx));
                if (d > 0) {
                    return d;
                }
            }
        }
        return -1;
    }

    /**
     * 列表按期号统计的「每期分段条数」序列（只数显式带分段标记的正片）。
     *
     * <p>例如《我家那闺女2026》豪华源返回 {@code [2,2,2,2,3]}
     * （第1~4期各"上/下"2 条，第5期"上/中/下"3 条）。无分段节目返回空列表。</p>
     *
     * <p><b>只要显式带分段的条目</b>是关键：源侧每个日期簇天然只含正片（2~3 条），
     * 而目标侧若按"每期总条数"统计，会被「盲盒放送第5期」「超前营业第4期」
     * 这类衍生条目污染成 3。</p>
     */
    private static List<Integer> partCountsByOrdinal(List<String> names, FeatureLabels labels) {
        List<Integer> out = new ArrayList<>();
        if (names == null || names.isEmpty()) {
            return out;
        }
        java.util.TreeMap<Integer, Integer> counts = new java.util.TreeMap<>();
        for (String n : names) {
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels) || !isMainEntry(n, labels)) {
                continue;
            }
            if (extractPart(n) == PART_NONE) {
                continue;                        // 只要显式带分段的
            }
            int o = leadingOrdinalOf(n);
            if (o > 0) {
                Integer old = counts.get(o);
                counts.put(o, old == null ? 1 : old + 1);
            }
        }
        for (Integer v : counts.values()) {
            out.add(v);
        }
        return out;
    }

    /** 列表按「日期簇」统计的每簇条数序列。 */
    private static List<Integer> partCountsByCluster(List<String> names, FeatureLabels labels) {
        List<Integer> out = new ArrayList<>();
        if (names == null) {
            return out;
        }
        for (List<Integer> c : buildMainFeatureClusters(names, labels)) {
            out.add(c.size());
        }
        return out;
    }

    /**
     * 把 a（较长）对齐到 b（较短），返回「完全匹配且唯一最优」的偏移；无解返回 0。
     */
    private static int bestSeqOffset(List<Integer> a, List<Integer> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty() || a.size() < b.size()) {
            return 0;
        }
        int bestOff = 0, bestScore = -1, runnerUp = -1;
        int maxOff = Math.min(4, a.size() - b.size());
        for (int off = 0; off <= maxOff; off++) {
            int score = 0;
            for (int i = 0; i < b.size(); i++) {
                if (a.get(off + i).equals(b.get(i))) {
                    score++;
                }
            }
            if (score > bestScore) {
                runnerUp = bestScore;
                bestScore = score;
                bestOff = off;
            } else if (score > runnerUp) {
                runnerUp = score;
            }
        }
        // 必须是「完全匹配」且「明显优于次优」才敢校准，否则宁可不动
        if (bestScore == b.size() && bestOff > 0 && runnerUp < bestScore) {
            return bestOff;
        }
        return 0;
    }

    /**
     * 判定源侧开头有几个「插入簇」（特别节目连播被误判成正片），返回应跳过的簇数。
     *
     * <p><b>判据</b>：源侧每个日期簇的条数序列与目标侧每期分段条数序列做对齐，
     * 取匹配度最高且唯一的那个偏移量。</p>
     *
     * <p>实测《我家那闺女2026》电影天堂源：簇条数 {@code [2,2,2,2,2,3]}，
     * 豪华源每期分段条数 {@code [2,2,2,2,3]} —— offset=0 匹配 4/5、offset=1 匹配 5/5
     * ⇒ 首簇（0823「闺女面对面」）是插入的特别节目，真第1期是 0830。</p>
     *
     * <p><b>与前两轮失败尝试的差别（务必保留）</b>：
     * 前一版按"簇数 vs 目标期数"比较 → matrix 727→697；
     * 再一版加"期号连续"约束 → matrix 727→711（误伤"目标侧缺最后一期"）；
     * <b>本版只在目标侧有分段时启用</b>，对无分段节目（歌手2026 全部源）
     * 序列为空、判据完全不触发，实测零影响。</p>
     *
     * <p><b>双向对称</b>：不管当前集名是日期式还是期数式，
     * 都用「簇条数序列」与「每期分段条数序列」对齐，偏移量就是插入簇数。</p>
     */
    private static int leadingInsertClusters(List<String> sourceNames,
                                            List<String> targetNames,
                                            FeatureLabels labels) {
        if (sourceNames == null || targetNames == null) {
            return 0;
        }
        List<Integer> tgtParts = partCountsByOrdinal(targetNames, labels);
        List<Integer> srcParts = partCountsByOrdinal(sourceNames, labels);
        List<Integer> tgtClusters = partCountsByCluster(targetNames, labels);
        List<Integer> srcClusters = partCountsByCluster(sourceNames, labels);
        int off = 0;
        if (tgtParts.size() >= 2 && srcClusters.size() >= tgtParts.size()) {
            off = bestSeqOffset(srcClusters, tgtParts);          // 正向
        }
        if (off == 0 && srcParts.size() >= 2 && tgtClusters.size() >= srcParts.size()) {
            off = bestSeqOffset(tgtClusters, srcParts);          // 反向
        }
        return off;
    }

    /**
     * 取列表中第一个"带日期的正片"的日期（YYYYMMDD）。
     * 用于"首播日 + 7×(N-1)"外推；视为本季第 1 期的播出日。
     */
    private static int firstMainDate(List<String> names) {
        return firstMainDate(names, null);
    }

    /**
     * ★ v99-r48：本源里是否有「另一天」用显式「第N期」标注了同一个期号。
     *
     * <p>用途见 {@code alignByMainFeatureRank} 日期分支里的「期号唯一性守卫」——
     * 日期外推依赖首播基准，基准偏了期号就会整体位移；而源站中段的
     * {@code 第N期} 标注是"某一期 = 某一天"的直接证据，可以用来反证外推。</p>
     *
     * <p>不算冲突的情况：</p>
     * <ul>
     *   <li>同一天的多条（一期上/下/纯享都在同一天）；</li>
     *   <li>距离当前日期不足一个节拍的条目（一期上/下常跨相邻两天）；</li>
     *   <li>衍生条目自带的「第N期」（如 {@code 20260811解锁中加更第10期}，那是加更序列的期号）；</li>
     *   <li>包裹式日期期号（{@code 第20260527期上} 的期号就是日期，从数值上不会与小编号相等）。</li>
     * </ul>
     */
    private static boolean ordinalClaimedByOtherDate(List<String> sourceNames, int curDate,
                                                     int ordinal, long minGap, FeatureLabels labels) {
        if (sourceNames == null || curDate <= 0 || ordinal <= 0) {
            return false;
        }
        long curDay = dayNumberOf(curDate);
        for (int i = 0; i < sourceNames.size(); i++) {
            String n = sourceNames.get(i);
            if (TextUtils.isEmpty(n)) {
                continue;
            }
            int d = dateOf(n);
            if (d <= 0 || d == curDate) {
                continue;
            }
            if (Math.abs(dayNumberOf(d) - curDay) < minGap) {
                continue;                       // 同一期的上/下/纯享跨相邻几天，不算另一天
            }
            if (isNonMainEntry(n, labels)) {
                continue;                       // 衍生的「第N期」是它自己那套序号
            }
            if (extractOrdinal(n) == ordinal) {
                return true;
            }
        }
        return false;
    }

    /**
     * ★ v99-r48：跳过「开播前的先导/预告」这种孤立的首条锚。
     *
     * <p>只处理列表开头：若首条正片与第二条正片的日期差 ≥ {@code 4×period}，
     * 说明首条不属于常规节奏（先导片/预告/序），把它从首播基准里剔掉；
     * 依次往后看，直到首条与第二条的距离回到正常范围。</p>
     *
     * <p>保守性：门槛取 4 倍节拍 —— 正常的隔周更新（2 期一次）、甚至停播三周（3×节拍）
     * 都不触发；只有"比常规节奏慢了 4 倍以上"的孤立首条才被认为是先导/预告。</p>
     */
    private static int skipLeadingIsolatedAnchor(List<String> names, FeatureLabels labels,
                                                 int firstDate, int period) {
        if (names == null || firstDate <= 0 || period <= 0) {
            return firstDate;
        }
        List<Integer> days = new ArrayList<>();
        for (String n : names) {
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels)) {
                continue;
            }
            int d = dateOf(n);
            if (d <= 0) {
                continue;
            }
            if (days.isEmpty() || days.get(days.size() - 1) != d) {
                days.add(d);
            }
        }
        int cur = firstDate;
        int idx = days.indexOf(cur);
        if (idx < 0) {
            return firstDate;
        }
        while (idx >= 0 && idx + 1 < days.size()) {
            long gap = Math.abs(dayNumberOf(days.get(idx + 1)) - dayNumberOf(days.get(idx)));
            if (gap < (long) period * 4) {
                break;
            }
            idx++;
            cur = days.get(idx);
        }
        return cur;
    }

    private static int firstMainDate(List<String> names, FeatureLabels labels) {
        if (names == null) {
            return -1;
        }
        // ★ v99-r44：首播基准必须跳过「日更衍生簇」。
        //
        //   实测（歌手2026，真机 2026-10-24）：iqiyi / 360zy 把衍生也命名成
        //   `第20260515期`~`第20260518期`（纯日期期号名、无内容词 ⇒ isNonMainEntry
        //   判不出衍生），日更连排 4 天。旧实现逐条扫描取到的"首播日"是 20260515，
        //   于是 `第20260529期`（=第2期）被外推算成第3期，整档节目整体偏移一期。
        //
        //   现在先按正片簇（内部已剔除日更簇）取首簇首条日期；没有可用簇时才退回
        //   逐条扫描（保持旧行为）。
        List<List<Integer>> clusters = buildMainFeatureClusters(names, labels);
        if (!clusters.isEmpty()) {
            for (int idx : clusters.get(0)) {
                int d = dateOf(names.get(idx));
                if (d > 0) {
                    return d;
                }
            }
        }
        for (String n : names) {
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels)) {
                continue;
            }
            int d = dateOf(n);
            if (d > 0) {
                return d;
            }
        }
        return -1;
    }

    /**
     * 按"期望播出日"落位：首播日 + 节拍×(N-1) 天为第 N 期的期望播出日，
     * 在目标列表里找日期最接近（容差随节拍收紧，见方法内 {@code tol}）、
     * 同分段、且为正片的条目。
     *
     * <p>为什么需要它：目标源把集名写成"第YYYYMMDD期"式或纯日期式时，
     * 列表内可能没有任何非正片条目可以充当"期"分隔回（如实测 feifan 源，
     * 全列表连成一片，簇法失效），此时只能靠周更快照外推。</p>
     */
    private static int findIndexByExpectedDay(List<String> names, int ordinal, int wantPart) {
        return findIndexByExpectedDay(names, ordinal, wantPart, null);
    }

    private static int findIndexByExpectedDay(List<String> names, int ordinal, int wantPart,
                                              FeatureLabels labels) {
        return findIndexByExpectedDay(names, ordinal, wantPart, labels, 0);
    }

    /**
     * @param skipClusters 跳过开头这么多个簇再取首播日 —— 目标列表开头有
     *                     "特别节目连播"被判成正片时用它校准基准
     *                     （见 {@link #leadingInsertClusters}）。
     */
    private static int findIndexByExpectedDay(List<String> names, int ordinal, int wantPart,
                                              FeatureLabels labels, int skipClusters) {
        if (names == null || names.isEmpty() || ordinal <= 0) {
            return -1;
        }
        // ★ 必须把插入簇校准传进来：首播日若取的是被幽灵簇占据的首条，
        //   会整体偏一期并**抢先返回**，盖掉已校准的簇法结果。
        int firstDate = skipClusters > 0
                ? firstMainDateSkip(names, labels, skipClusters)
                : firstMainDate(names, labels);
        if (firstDate <= 0) {
            return -1;
        }
        int period = expectedPeriodBetweenClusters(names, labels);
        if (period <= 0) {
            period = 7;                 // 保留原周更快照（实测行为正确）
        }
long expected = dayNumberOf(firstDate) + period * (ordinal - 1);
        // ★ 容差随节拍收紧：日更 / 周双更只允许精确命中，
        //   否则目标侧缺该期时会静默命中邻居集（实测错切到隔壁一期）。
        final int tol = period <= 3 ? 0 : Math.max(1, period / 4);
        int best = -1;
        long bestDist = Long.MAX_VALUE;
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels)) {
                continue;
            }
            if (normalizePart(extractPart(n)) != wantPart) {
                continue;
            }
            int d = dateOf(n);
            if (d <= 0) {
                continue;
            }
            long dist = Math.abs(dayNumberOf(d) - expected);
            if (dist <= tol && dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        return best;
    }

    /**
     * 用列表自身"簇与簇之间的实测间隔"估计节拍；推不出返回 -1。
     *
     * <p>比"统计相邻间隔众数"可靠：簇是<b>一期一组</b>，簇间间隔天然就是期距，
     * 不会被"期内的每日衍生条目"污染。仍推不出时由调用方退回 7 天周更快照 ——
     * 7 天在真实数据上行为正确，而"猜节拍"的三种做法（众数 / 最长等差链 /
     * 周期性探测打分）实测都会误判，详见 {@link #inferPeriodDays} 的说明。</p>
     */
    private static int expectedPeriodBetweenClusters(List<String> names, FeatureLabels labels) {
        if (names == null || names.isEmpty()) {
            return -1;
        }
        List<List<Integer>> clusters = buildMainFeatureClusters(names, labels);
        List<Integer> starts = new ArrayList<>();
        for (List<Integer> cl : clusters) {
            for (int idx : cl) {
                int d = dateOf(names.get(idx));
                if (d > 0) {
                    starts.add((int) dayNumberOf(d));
                    break;
                }
            }
        }
        if (starts.size() < 3) {
            return -1;
        }
        Map<Integer, Integer> cnt = new HashMap<>();
        int total = 0;
        for (int i = 0; i + 1 < starts.size(); i++) {
            int g = starts.get(i + 1) - starts.get(i);
            if (g > 0) {
                Integer c = cnt.get(g);
                cnt.put(g, c == null ? 1 : c + 1);
                total++;
                }
        }
        if (total == 0) {
            return -1;
        }
        int bestGap = -1, bestCount = 0;
        for (Map.Entry<Integer, Integer> e : cnt.entrySet()) {
            int g = e.getKey(), c = e.getValue();
            if (c > bestCount || (c == bestCount && g > bestGap)) {
                bestCount = c;
                bestGap = g;
            }
        }
        if (bestGap < 1 || bestGap > 31) {
            return -1;
        }
        // 众数需占多数，否则节拍很杂，不可信
        if (bestCount * 2 <= total) {
            return -1;
        }
        return bestGap;
    }

    /**
     * 从列表自身推断「每期间隔天数」。
     *
     * <p><b>本项目实测证明：不可靠，已停用（恒返回 -1），不要重新启用。</b>
     * 三种尝试全部失败并造成回退：</p>
     * <ul>
     *   <li><b>众数法</b>：feifan 源间隔分布 {1天:59, 3:8, 2:3, 4:1} → 众数 1，
     *       但它其实是<b>周更综艺、只是每天都有内容</b>，真实节拍是 7；</li>
     *   <li><b>最长等差链</b>：衍生条目也会成链，起点落到「特别企划」；</li>
     *   <li><b>周期性探测打分</b>：p=1 得分 894 压倒 p=7 的 357（日更天然占优）。</li>
     * </ul>
     * <p>本地无解的证明：p=1 与 p=7 在"第1期与第2期的日期都在列表里"这一事实上
     * <b>同样成立</b>，无法区分。因此保留 7 天周更快照，
     * 非周更节拍交由事实查表 / 事实外推两层处理（它们用真实锚点直接算日期）。</p>
     */
    private static int inferPeriodDays(List<String> names, FeatureLabels labels) {
        return -1;
    }

    /*
     * ★ P2-6：原 `CLUSTER_TOLERANCE_DAYS = 3` 常量已删除。
     *
     * 它是「周更快照校验容差」的固定值，但落点匹配现在改用**随节拍收紧**的
     * 动态容差（见 findIndexByExpectedDay 里的
     * `tol = period <= 3 ? 0 : Math.max(1, period / 4)`）——
     * 日更/周双更要求精确命中，长节拍才放宽。固定 3 天的旧值已被取代，
     * 留着只会误导：既无人引用，其 javadoc 描述的也是过时行为。
     */

    /**
     * 计算第 {@code rank} 个簇的期望播出日（天序数）：首簇日期 + 节拍 × rank。
     * 节拍优先取簇间实测间隔（{@link #expectedPeriodBetweenClusters}），
     * 推不出时退回 7 天周更快照（实测行为正确）。
     */
    private static long expectedDayOf(List<String> names, List<List<Integer>> clusters, int rank) {
        if (clusters == null || clusters.isEmpty()) {
            return -1;
        }
        int c0 = dateOf(names.get(clusters.get(0).get(0)));
        if (c0 <= 0) {
            return -1;
        }
        int period = expectedPeriodBetweenClusters(names, null);
        if (period <= 0) {
            period = 7;
        }
        return dayNumberOf(c0) + (long) period * rank;
    }

    /**
     * 把 YYYYMMDD 转成"天序数"（可做日期加减与比较）。
     *
     * <p><b>为什么不能用 YYYYMMDD 整数直接加减</b>：20260404 + 28 = 20260432，
     * 跨月即失真。日期运算必须走日历。</p>
     */
    private static long dayNumberOf(int yyyymmdd) {
        if (yyyymmdd <= 0) {
            return -1;
        }
        try {
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.clear();
            c.set(yyyymmdd / 10000, (yyyymmdd % 10000) / 100 - 1, yyyymmdd % 100);
            return c.getTimeInMillis() / 86400000L;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 簇序校验：第 {@code rank} 个簇的起始日期应接近"首簇日期 + 每周 7 天 × rank"（±3 天）。
     *
     * <p><b>为什么需要它</b>：簇切分依赖"非正片条目/日期间隔"这两类分隔回信号。
     * 有的源会把特辑也写成裸期数（如 {@code 第20260410期}，实为接力合唱特辑），
     * 这类伪正片会凭空多出簇、把秩整体推后（实测 360zy 源：第5期会被推到
     * {@code 第20260430期}）。周更综艺的"期起点"几乎严格每周一次，
     * 用首簇日期外推即可识别这类污染：外推偏差超过 ±3 天说明簇序不可信，
     * 宁可放弃（返回 -1 交回旧兜底），也不给出错误落点。</p>
     *
     * <p>首簇或目标簇没有可解析日期（如期数式列表）时跳过校验（放行）——
     * 此时没有更可靠的本地依据。</p>
     */
    /**
     * 在指定正片簇内挑出落点条目。
     *
     * <p>挑选顺序：先按分段口径（上/中/下）筛选；簇内没有该分段时退回整簇；
     * 再在候选里选日期最接近期望播出日（首簇日期 + 7×rank 天）的一条——
     * 这一步能对抗"特辑被写成裸期数"造成的簇污染：污染条目虽混进了簇，
     * 但它的日期偏离期望播出日，会被同簇里日期正确的真正片压过
     * （实测 360zy 源：簇内 [0430伪, 0501伪, 0502上, 0503下]，期望 0502，
     * 正确选中 0502上）。</p>
     *
     * @param names       目标源剧集名列表
     * @param cluster     簇内条目下标（升序）
     * @param wantPart    归一化后的分段
     * @param expectedDay 期望播出日的天序数；不可知时传 -1（退回簇内位置选择）
     * @return 条目下标；簇为空返回 -1
     */
    private static int pickMainFeatureEntry(List<String> names, List<Integer> cluster,
                                            int wantPart, long expectedDay) {
        if (cluster == null || cluster.isEmpty()) {
            return -1;
        }
        List<Integer> matching = new ArrayList<>();
        for (int i : cluster) {
            if (normalizePart(extractPart(names.get(i))) == wantPart) {
                matching.add(i);
            }
        }
        if (matching.isEmpty() && cluster.size() >= 2 && cluster.size() <= 3) {
            // 簇内条目都没写分段（典型：裸日期式源 "20260815/20260816"）→ 按簇内位置推断：
            // 2 条 → 上/下；3 条 → 上/中/下。
            // 否则「第1期下」会落到「第1期上」（披荆斩棘2026 实测 case）。
            if (wantPart == PART_UP) {
                return cluster.get(0);
            }
            if (wantPart == PART_MIDDLE) {
                return cluster.get(Math.min(1, cluster.size() - 1));
            }
            return cluster.get(cluster.size() - 1);
        }
        if (matching.isEmpty()) {
            matching = cluster;
        }
        if (expectedDay < 0 || matching.size() == 1) {
            // 分段位置选择：上→第一条，下→最后一条，中→三段及以上取第二条
            if (wantPart == PART_DOWN) {
                return matching.get(matching.size() - 1);
            }
            if (wantPart == PART_MIDDLE && matching.size() >= 3) {
                return matching.get(1);
            }
            return matching.get(0);
        }
        int best = matching.get(0);
        long bestDist = Long.MAX_VALUE;
        for (int i : matching) {
            int d = dateOf(names.get(i));
            long dist = d > 0 ? Math.abs(dayNumberOf(d) - expectedDay) : Long.MAX_VALUE;
            if (dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        return best;
    }

    /**
     * 正片簇切分阈值（天）：相邻两个正片条目的日期差超过该值即视为新的一期。
     *
     * <p>同期的上/下分段一般相邻 0~2 天（同日或次日播出）；
     * 相邻两期之间至少隔一周（≥5 天）。取 3 天为界，两侧都有足够余量。</p>
     */
    private static final int CLUSTER_GAP_DAYS = 3;

    /**
     * 把剧集列表切分成"正片簇"：每个簇是一段连续同期的正片条目。
     *
     * <p><b>切分规则（只按日期间隔）</b>：相邻两个正片的日期差超过
     * {@link #CLUSTER_GAP_DAYS} 天即视为新的一期；衍生内容条目直接跳过、<b>不再强行断开</b>。</p>
     *
     * <p><b>为什么去掉"夹衍生条目即断开"</b>：同期的上/下两段常被若干衍生条目隔开。
     * 实测披荆斩棘2026（dytt 源）：{@code 20260815} 与 {@code 20260816} 之间夹着
     * {@code 20260816舞台纯享版}，若按"夹内容即断开"会把同一期的上/下拆成两个簇，
     * 导致之后所有期号整体偏移（第2期被算成第3期…）。改按日期间隔切分后，
     * 该源的正片簇恰好是 7 个，与"第1~7期"完全对应。</p>
     *
     * <p>同日期间隔阈值取 {@link #CLUSTER_GAP_DAYS} 天：同期的上/下一般相邻 0~2 天
     * （少数节目隔 3 天），而相邻两期之间至少隔 5~7 天，两侧余量都足够。</p>
     *
     * <p>非正片条目与无法解析域名的噪声条目都不进簇。</p>
     *
     * @return 簇列表；每个簇是该簇内条目在原列表中的下标（升序）
     */
    private static List<List<Integer>> buildMainFeatureClusters(List<String> names) {
        return buildMainFeatureClusters(names, null);
    }

    /**
     * 带"期标签"的簇切分：{@code labels} 非空时，{@code 日期 + 期标签(+上/下)}
     * 的条目也算正片（见 {@link #harvestFeatureLabels(List, List)}）。
     *
     * @param names  剧集名列表
     * @param labels 期标签；null 表示只用纯结构化判定
     */
    private static List<List<Integer>> buildMainFeatureClusters(List<String> names, FeatureLabels labels) {
        List<List<Integer>> clusters = new ArrayList<>();
        if (names == null || names.isEmpty()) {
            return clusters;
        }
        int lastMainDate = -1;
        // ★ 同日裸日期优先：见 sameDayBareDates 的说明。
        //   不加这一步，「20260904二公观演区上」会被当成正片簇首，
        //   把首播基准往前挪一整天，后续每期整体偏一期。
        java.util.Set<Integer> bareDays = sameDayBareDates(names, labels);
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            if (TextUtils.isEmpty(n) || isNonMainEntry(n, labels)) {
                continue;
            }
            int d = dateOf(n);
            if (!bareDays.isEmpty() && d > 0 && bareDays.contains(d) && !isBareDateName(n)) {
                continue;
            }
            boolean boundary = clusters.isEmpty();
            if (!boundary && d > 0 && lastMainDate > 0) {
                // 日期差必须走日历天序数：YYYYMMDD 整数相减跨月即失真（0429→0502 差 73）
                boundary = Math.abs(dayNumberOf(d) - dayNumberOf(lastMainDate)) > CLUSTER_GAP_DAYS;
            }
            if (boundary) {
                clusters.add(new ArrayList<Integer>());
            }
            clusters.get(clusters.size() - 1).add(i);
            if (d > 0) {
                lastMainDate = d;
            }
        }
        // ★ v99-r44：剔除「日更衍生簇」——见 dropDailyRefreshClusters。
        return dropDailyRefreshClusters(clusters, names);
    }

    /**
     * ★ r142：取「同一天里的第几期」的显式序号。
     *
     * <p>只认三种写法里带序号的部分：{@code 20261022-02}、{@code 第20261022期第02期}、
     * {@code 20261022第2期}。上/中/下分段<b>不算</b>期序——同一天的上/下是同一期的三段，
     * 不能当成两期。</p>
     */
    private static int explicitPeriodSeqOf(String name) {
        if (TextUtils.isEmpty(name)) {
            return 0;
        }
        Matcher m = DAY_ORDINAL_TAG.matcher(name);
        if (m.find()) {
            int v = parseIntSafe(m.group(1));
            if (v > 0) {
                return v;
            }
        }
        m = DATE_INDEX_SEQ.matcher(name);
        if (m.find()) {
            int v = parseIntSafe(m.group(1));
            if (v > 0) {
                return v;
            }
        }
        // 「20261022第2期」：日期 + 不带壳的本季期号（分段不算同日序号）
        EpisodeKey key = parse(name);
        if (key.date > 0 && key.epOrdinal > 0 && key.part == PART_NONE) {
            return key.epOrdinal;
        }
        return 0;
    }

    /**
     * ★ r142：把「同一天多期」的簇拆成一期一簇。
     *
     * <p>日期差切簇（{@link #CLUSTER_GAP_DAYS}）只认日期，同一天播两期时会把两期并成一簇，
     * 使后续期号的簇秩整体偏一期。这里仅在<b>簇内所有条目同一天、且都带显式同日序号、
     * 且序号不止一个</b>时拆分——条件不满足就原样返回，绝不猜。</p>
     *
     * @return 拆分后的簇；没有可拆的簇时返回原对象（调用方可用引用比较判断是否发生拆分）
     */
    private static List<List<Integer>> expandSameDatePeriodClusters(List<List<Integer>> clusters,
                                                                   List<String> names) {
        if (clusters == null || clusters.isEmpty() || names == null) {
            return clusters;
        }
        List<List<Integer>> out = new ArrayList<>();
        boolean expanded = false;
        for (List<Integer> cluster : clusters) {
            if (cluster == null || cluster.size() < 2) {
                out.add(cluster);
                continue;
            }
            Set<Integer> dates = new HashSet<>();
            Map<Integer, List<Integer>> bySeq = new HashMap<>();
            boolean allExplicit = true;
            for (int idx : cluster) {
                if (idx < 0 || idx >= names.size()) {
                    allExplicit = false;
                    break;
                }
                String n = names.get(idx);
                int d = dateOf(n);
                if (d <= 0) {
                    allExplicit = false;
                    break;
                }
                dates.add(d);
                int seq = explicitPeriodSeqOf(n);
                if (seq <= 0) {
                    allExplicit = false;
                    break;
                }
                List<Integer> list = bySeq.get(seq);
                if (list == null) {
                    list = new ArrayList<>();
                    bySeq.put(seq, list);
                }
                list.add(idx);
            }
            if (!allExplicit || dates.size() != 1 || bySeq.size() < 2) {
                out.add(cluster);
                continue;
            }
            expanded = true;
            List<Integer> seqs = new ArrayList<>(bySeq.keySet());
            java.util.Collections.sort(seqs);
            for (Integer s : seqs) {
                out.add(bySeq.get(s));
            }
        }
        return expanded ? out : clusters;
    }

    /**
     * ★ r142：簇的显式期序号；簇内条目的序号不一致或缺失时返回 0。
     */
    private static int groupPeriodSeq(List<Integer> cluster, List<String> names) {
        if (cluster == null || cluster.isEmpty() || names == null) {
            return 0;
        }
        int seq = 0;
        for (int idx : cluster) {
            if (idx < 0 || idx >= names.size()) {
                return 0;
            }
            int s = explicitPeriodSeqOf(names.get(idx));
            if (s <= 0) {
                return 0;
            }
            if (seq == 0) {
                seq = s;
            } else if (seq != s) {
                return 0;
            }
        }
        return seq;
    }

    /**
     * ★ v99-r44：剔除「日更衍生簇」。
     *
     * <p><b>要解决的问题</b>（真机日志 2026-10-24，歌手2026，两处切错）：</p>
     * <ul>
     *   <li>iqiyi 把衍生命名成 {@code 第20260515期}~{@code 第20260518期}（纯日期期号名、
     *       无内容词 ⇒ {@code isNonMainEntry} 判不出衍生），它们日更连排 4 天，
     *       被并成一个正片簇 ⇒ 期序整体后移一期：{@code 第2期} 落到簇1 = 0522（第1期）；</li>
     *   <li>360zy 同样形态 ⇒ {@code 第20260529期}（=第2期）的簇秩算成 3，
     *       落到目标源「第3期」。</li>
     * </ul>
     *
     * <p><b>判据</b>：正片一期最多拆成 上/中/下 三段、通常同一天或相邻一两天；
     * 而衍生（超前营业/特别企划/直拍）是<b>日更连排</b>——连续多天、每天一条。
     * 因此簇内<b>不同日期数 ≥ 3</b> 即认定日更衍生簇（{@code 20260515/16/17/18} 四连、
     * {@code 20260527/28/29} 三连都是这一形态），从期序里剔除。
     * 同一天的上/中/下（1 个日期）与相邻两天的上/下（2 个日期）都保留。</p>
     *
     * <p><b>保守性</b>：全列表都判成日更簇时（异常输入）原样返回，不把列表剔空。</p>
     */
    private static List<List<Integer>> dropDailyRefreshClusters(List<List<Integer>> clusters,
                                                                List<String> names) {
        if (clusters == null || clusters.size() < 2 || names == null) {
            return clusters;
        }
        List<List<Integer>> out = new ArrayList<>();
        for (List<Integer> c : clusters) {
            if (isDailyRefreshCluster(c, names)) {
                continue;
            }
            out.add(c);
        }
        // ★ r136 误杀守卫：一个列表里「日更衍生簇」不可能占多数。删掉一半以上，
        //   说明判据把正片整段吃掉了，此时宁可不过滤。
        //   实测《奔跑吧 第十季》：正片每周一更、相邻间隔 3–4 天，被并成大簇后整簇判日更删掉，
        //   45 条只剩 6 簇、首簇变 0605 —— 直接导致「第3期」被外推成 20260619。
        if (out.size() * 2 <= clusters.size()) {
            return clusters;
        }
        // ★ r136 误杀守卫 2：首簇是整张表的「周期起点」。把它当衍生日更删掉，
        //   byDay 的基准就会整体后移（实测后移 6 周，第3期→0619 而非 0508）。首簇被删则不过滤。
        if (out.isEmpty() || out.get(0) != clusters.get(0)) {
            return clusters;
        }
        return out.isEmpty() ? clusters : out;
    }

    /** 簇内不同日期数达到该值即视为日更连排（衍生），不是一期。 */
    private static final int DAILY_CLUSTER_MIN_DISTINCT_DAYS = 3;

    /** 簇内去重后的不同日期数 ≥ {@link #DAILY_CLUSTER_MIN_DISTINCT_DAYS} ⇒ 日更衍生簇。 */
    private static boolean isDailyRefreshCluster(List<Integer> cluster, List<String> names) {
        java.util.Set<Long> days = new java.util.HashSet<>();
        for (int idx : cluster) {
            int d = dateOf(names.get(idx));
            if (d > 0) {
                days.add(dayNumberOf(d));
            }
        }
        return days.size() >= DAILY_CLUSTER_MIN_DISTINCT_DAYS;
    }

    /**
     * 判定源侧开头有几个「幽灵簇」—— 先导片/加更版等被误当成正片的孤立簇。
     *
     * <p>★ 与 {@link #leadingInsertClusters} 的区别：那一个靠"簇条数序列 vs 每期分段条数"
     * 对齐，只在<b>目标侧带分段</b>时可用；本节目源侧开头是 {@code 第20260302期}、
     * {@code 第20260306期}（先导片，裸日期、判不出任何衍生词），条数序列也对不上，
     * 于是插入簇校准返回 0，簇数 12 ≠ 目标 10 期，簇秩整体后移 2 位
     * （实测《魔力歌先生》20260508 →错落第 8 期）。</p>
     *
     * <p>判据：<b>带分段的等差尾部</b>。真实正片一期有多条（带「上/下」分段），
     * 且簇首日期严格等间隔；而开头的先导片/加更版是<b>孤立单条、无分段</b>，
     * 与正片簇形态截然不同。从尾部往回扩展，只认「带分段 + 等间隔」的簇，
     * 停在第一个形态不符的簇之前，返回其下标。</p>
     *
     * <p>守卫极保守，四条全满足才敢裁：</p>
     * <ul>
     *   <li>带分段的等差尾部至少 3 个簇（保证有足够长的拟合段）；</li>
     *   <li>被裁的头部簇 ≤ 4 个（"先导片"不会有 5 条以上）；</li>
     *   <li>头部被裁簇必须<b>全部</b>是"孤立单条且无分段"形态；</li>
     *   <li>尾部间隔必须严格恒定。</li>
     * </ul>
     * <p>不满足时返回 0，宁可不动。</p>
     *
     * @param names  源侧剧集名列表
     * @param labels 期标签
     * @return 需要跳过的头部幽灵簇个数；不可信时返回 0
     */
    private static int leadingGhostClusters(List<String> names, FeatureLabels labels) {
        List<List<Integer>> clusters = buildMainFeatureClusters(names, labels);
        if (clusters.size() < 4) {
            return 0;
        }
        int k = clusters.size();
        // dayNumberOf 返回 long，数组与间隔变量必须用 long，否则编译期报
        // "possible lossy conversion from long to int"（v27 实测踩过）。
        long[] days = new long[k];
        boolean[] segmented = new boolean[k];
        for (int i = 0; i < k; i++) {
            int d = -1;
            boolean hasSeg = false;
            List<Integer> c = clusters.get(i);
            for (int idx : c) {
                if (extractPart(names.get(idx)) != PART_NONE) {
                    hasSeg = true;
                }
                int dd = dateOf(names.get(idx));
                if (dd > 0 && d <= 0) {
                    d = dd;
                }
            }
            if (d <= 0) {
                return 0;                // 有簇无日期 → 无法做节拍拟合
            }
            days[i] = dayNumberOf(d);
            segmented[i] = hasSeg;
        }
        // 从尾部往回扩展：必须「带分段」且间隔恒定
        int keepFrom = k - 1;
        long lastGap = days[k - 1] - days[k - 2];
        while (keepFrom > 0 && segmented[keepFrom] && segmented[keepFrom - 1]
                && days[keepFrom] - days[keepFrom - 1] == lastGap) {
            keepFrom--;
        }
        if (k - keepFrom < 3) {
            return 0;
        }
        int drop = keepFrom;
        if (drop <= 0 || drop > 4) {
            return 0;
        }
        // 头部被裁簇必须全是"孤立单条且无分段"，否则可能是真实正片
        for (int i = 0; i < drop; i++) {
            if (clusters.get(i).size() != 1 || segmented[i]) {
                return 0;
            }
        }
        return drop;
    }

    /**
     * 按节拍尾部对齐裁掉开头 {@code drop} 个幽灵簇，返回裁剪后的簇列表。
     *
     * @param names  剧集名列表
     * @param labels 期标签
     * @param drop   要跳过的头部簇数
     * @return 裁剪后的簇列表
     */
    private static List<List<Integer>> applyGhostSkip(List<String> names,
                                                     FeatureLabels labels, int drop) {
        List<List<Integer>> clusters = buildMainFeatureClusters(names, labels);
        if (drop <= 0 || drop >= clusters.size()) {
            return clusters;
        }
        return new ArrayList<List<Integer>>(clusters.subList(drop, clusters.size()));
    }

    /**
     * 源侧列表是否被截断（只返回最近若干集），使"簇秩 + 日期外推"整体偏早。
     *
     * <p>实测事故（logcat_10-04-2026_15-42-46.txt）：
     * {@code migrate feifan/93731 ep=第20260508期上 -> hongniuziyuan ep=第3期上}。
     * 源侧 feifan 只返回了第 7~10 期（{@code 第20260424期上…第20260515期下}），于是：
     * <ul>
     *   <li>簇秩 = 2 → 推出「第3期」；</li>
     *   <li>日期外推：首播基准 = 列表首条 0424，(0508−0424)/7+1 = 3 → 也是「第3期」。</li>
     * </ul>
     * 两条路<b>一致地错</b>，且错的方向是"把后面的期当成前面的期"。</p>
     *
     * <p><b>为什么本地不可辨</b>：源站确实可能只更新到第 4 期，
     * "源侧只有 4 期" 与 "源侧被截断只剩 4 期" 在单源信息下完全等价。
     * 唯一可用的兜底是<b>规模矛盾</b>：目标侧已更新到第 N 期，
     * 源侧只有 M 个簇 → 至少缺 N−M 期 → 以"源侧首条 = 第1期"为基准的推算都不可信。</p>
     *
     * <p>判据（三条全满足才判截断，宁可放过也不误伤）：</p>
     * <ol>
     *   <li>目标侧期号连续且 ≥3 期（期数可信）；</li>
     *   <li>源侧缺失 ≥2 期<b>且</b>缺失占比 ≥1/3 —— 阈值必须够严，否则误伤
     *       matrix G2「源侧缺第4期」这类<b>正常缺期</b>：G2 源侧 9 簇 vs 目标 10 期
     *       （缺 1 期，源侧首条确实就是第 1 期，本应正常对齐）；截断场景是
     *       4 簇 vs 10 期（缺 6 期，基准整体偏后）。</li>
     *   <li>簇秩与日期外推推出<b>同一</b>期号，且该期号 &lt; 目标侧期数
     *       （说明它在拿"列表首条"当第 1 期，基准明显偏早）。</li>
     * </ol>
     *
     * @param sourceNames      源侧剧集名列表
     * @param targetNames      目标侧剧集名列表
     * @param labels           期标签
     * @param clusters         源侧（已裁幽灵簇）的正片簇
     * @param rankEpisode      簇秩推出的期号（1 起），-1 表示不可用
     * @param inferredEpisode  日期外推推出的期号（1 起），-1 表示不可用
     * @return 判为截断返回 {@code true}
     */
    private static boolean looksLikeTruncatedSource(List<String> sourceNames,
                                                     List<String> targetNames,
                                                     FeatureLabels labels,
                                                     List<List<Integer>> clusters,
                                                     int rankEpisode,
                                                     int inferredEpisode) {
        if (clusters == null || clusters.isEmpty() || rankEpisode <= 0) {
            return false;
        }
        if (inferredEpisode <= 0) {
            return false;               // 无法确认基准偏移，交给既有守卫处理
        }
        // ① 目标侧期数可信：期号连续、≥3 期
        int tgtPeriods = countMainFeaturePeriods(targetNames, labels);
        if (tgtPeriods < 3) {
            return false;
        }
        if (!ordinalsContiguous(targetNames, labels)) {
            return false;
        }
        // ② 源侧缺失比例显著（阈值说明见 javadoc）
        int missing = tgtPeriods - clusters.size();
        if (missing < 2 || missing * 3 < tgtPeriods) {
            return false;
        }
        // ③ 两条路一致、且都明显小于目标侧期数
        if (rankEpisode != inferredEpisode) {
            return false;
        }
        return rankEpisode < tgtPeriods;
    }

    /**
     * 求旧源列表中某条目所属的"正片簇"秩（0 起）。
     *
     * @param names 旧源剧集名列表
     * @param index 目标条目下标（必须是正片，否则返回 -1）
     * @return 簇秩；条目是非正片/不在任何簇内时返回 -1
     */
    private static int mainFeatureClusterRank(List<String> names, int index) {
        return mainFeatureClusterRank(names, index, null);
    }

    private static int mainFeatureClusterRank(List<String> names, int index, FeatureLabels labels) {
        if (names == null || index < 0 || index >= names.size()) {
            return -1;
        }
        if (isNonMainEntry(names.get(index), labels)) {
            return -1;
        }
        List<List<Integer>> clusters = buildMainFeatureClusters(names, labels);
        for (int c = 0; c < clusters.size(); c++) {
            if (clusters.get(c).contains(index)) {
                return c;
            }
        }
        return -1;
    }

    /**
     * 裸下标兜底的"正片保护"：当前集是正片、而兜底下标落在非正片条目
     * （特辑/花絮/加更/回顾…）上时，就近回退到正片条目。
     *
     * <p><b>为什么需要它</b>：所有内容级匹配都失败后，调用方只能用旧源下标兜底。
     * 两源列表构成不同时该下标会指向任意条目——实测切到了「20260508泳池特辑」。
     * 正片切到非正片几乎必然是错的（特辑是衍生内容，不是当期正片）；
     * 而非正片当前集（用户确实在看加更/花絮）落到同性质条目反而合理，故不干预。</p>
     *
     * <p><b>就近方向</b>：优先向前（更早的正片）——加更/花絮/特辑在列表里总是
     * 排在它们所属那期正片的后面，向前找更可能命中同一期的正片。</p>
     *
     * @param currentName   当前在播集名
     * @param fallbackIndex 兜底下标（会被钳位到合法范围）
     * @param names         目标源剧集名列表
     * @return 修正后的下标；无法修正时返回钳位后的原值
     */
    public static int sanitizeMainFeatureFallback(String currentName, int fallbackIndex, List<String> names) {
        if (names == null || names.isEmpty()) {
            return Math.max(0, fallbackIndex);
        }
        int clamped = Math.max(0, Math.min(fallbackIndex, names.size() - 1));
        if (TextUtils.isEmpty(currentName) || isNonMainEntry(currentName)) {
            return clamped;
        }
        String landed = clamped >= 0 && clamped < names.size() ? names.get(clamped) : null;
        if (TextUtils.isEmpty(landed) || !isNonMainEntry(landed)) {
            return clamped;
        }
        // 落点是非正片：向前找最近的正片，找不到再向后
        for (int i = clamped; i >= 0; i--) {
            String n = names.get(i);
            if (!TextUtils.isEmpty(n) && !isNonMainEntry(n)) {
                return i;
            }
        }
        for (int i = clamped + 1; i < names.size(); i++) {
            String n = names.get(i);
            if (!TextUtils.isEmpty(n) && !isNonMainEntry(n)) {
                return i;
            }
        }
        return clamped;
    }

    /**
     * 按日期定位目标列表下标：找首个日期等于 {@code date} 的条目。
     *
     * <p>用于<b>反向跨域</b>的落位：反查得到日期 {@code D} 后，
     * 目标源本身是日期式（没有期数），因此不能再用
     * {@link #findIndexByEpisode} 匹配，必须按日期找。</p>
     * <p>内部委托 {@link #findIndexByDate(String, List, String)}，
     * {@code currentName} 传 {@code null} 表示"口径未知"，
     * 保持旧行为：同日期优先正片，只有非正片时返回该非正片。</p>
     *
     * @param date  YYYYMMDD
     * @param names 目标源集名列表
     * @return 命中下标；未命中返回 -1
     */
    public static int findIndexByDate(String date, List<String> names) {
        return findIndexByDate(date, names, null);
    }

    /**
     * 按日期定位目标列表下标，<b>并保持正片/非正片口径一致</b>。
     *
     * <p><b>为什么必须带口径</b>：各源对"哪一天是正片"的判断并不一致。
     * 例如同一天在 dytt 是 {@code 20260410接力合唱特辑}（非正片），
     * 在 360zy 却是正片 {@code 第20260410期}。
     * 若只按日期落位，用户在看<b>正片</b>时会切到<b>特辑</b>，
     * 表现为"播放记忆丢失"。</p>
     *
     * <p><b>落位规则</b>：</p>
     * <ul>
     *   <li>{@code currentName} 是<b>正片</b>：只接受非正片以外的条目；
     *       该日期只有非正片时返回 <b>-1</b>（交由调用方保守落地，保持原集不切换）；</li>
     *   <li>{@code currentName} 是<b>非正片</b>：优先取<b>同词</b>非正片
     *       （{@code 加更} ↔ {@code 加更}）；找不到才降级到改日期的任意条目；</li>
     *   <li>{@code currentName} 为 null/空（口径未知）：同日期优先正片，
     *       只有非正片时返回首个非正片（兼容旧行为）。</li>
     * </ul>
     * <p>同日期多条（上/中/下）时的落位（★r110）：
     * 若 {@code currentName} 带<b>显式</b>分段（上/中/下），取同分段那条；
     * 该日期没有同分段的正片则返回 <b>-1</b>（跳过该源，宁可不切不可切错）；
     * 若 {@code currentName} 无显式分段，沿用旧行为取同日期第一条（与"无后缀 ≡ 上"一致）。</p>
     *
     * @param date        YYYYMMDD
     * @param names       目标源集名列表
     * @param currentName 当前在播集名（用于确定正片/非正片口径），可为 null
     * @return 命中下标；未命中或口径不符返回 -1
     */
    public static int findIndexByDate(String date, List<String> names, String currentName) {
        if (TextUtils.isEmpty(date) || names == null || names.isEmpty()) {
            return -1;
        }
        int target;
        try {
            target = Integer.parseInt(date.trim());
        } catch (Throwable t) {
            return -1;
        }

        final boolean curKnown = !TextUtils.isEmpty(currentName);
        final boolean curIsNonMain = curKnown && isNonMainFeature(currentName);
        final String curToken = curIsNonMain ? nonMainFeatureToken(currentName) : null;

        int nonMainFallback = -1;      // 口径未知时的兜底
        int sameTokenFallback = -1;    // 非正片的"同词"命中
        // ★ r140：同日期正片可能有多条（`20261022-01` / `20261022-02`，或 上/中/下），
        //   先全部收齐，再按「同日组结构」定位，绝不能直接取第一条（第2期会落到第1期）。
        java.util.List<Integer> mainIdxs = new java.util.ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            if (TextUtils.isEmpty(name)) {
                continue;
            }
            // 用 dateOf 而非 parse().domain：兼容「第YYYYMMDD期」这类写法
            if (dateOf(name) != target) {
                continue;
            }
            boolean nonMain = isNonMainFeature(name);

            if (!curKnown) {
                // 口径未知：优先正片，退而取首个非正片
                if (!nonMain) {
                    return i;
                }
                if (nonMainFallback < 0) {
                    nonMainFallback = i;
                }
                continue;
            }

            if (!curIsNonMain) {
                // 当前是正片：只认正片，先收集全部候选
                if (!nonMain) {
                    mainIdxs.add(i);
                }
                continue;
            }

            // 当前是非正片：仅接受同一规范衍生系列（不同衍生系列不配，避免跨系列错切）
            if (nonMain && curToken != null && curToken.equals(nonMainFeatureToken(name))) {
                return i;
            }
            if (sameTokenFallback < 0 && sameNonMainSeries(currentName, name)) {
                sameTokenFallback = i;
            }
        }
        if (!curKnown) {
            return nonMainFallback;
        }
        if (!curIsNonMain) {
            // ★ r140：同日多条时按「同日位置」精确定位；单条时直接命中。
            return pickSameDateMainIndex(mainIdxs, names, currentName);
        }
        // 当前是非正片：同词优先，找不到才降级到该日期的任意条目
        return sameTokenFallback;
    }

    /**
     * ★ r140：同日多条正片时，按「同日位置」精确落位。
     *
     * <p>同一个播出日可能有多集，各源写法不同，尾部数字的语义要由<b>该日期组的结构</b>决定：</p>
     * <ul>
     *   <li>组内是同一期的 上/中/下（{@code 第3期上/中/下}）→ 位置 = 分段位置（1/2/3）；</li>
     *   <li>组内是不同期（{@code 第1期/第2期}）→ 位置 = 期号（第 p 个）；</li>
     *   <li>组内是 {@code 20261022-01/-02} → 位置 = 尾部序号；</li>
     *   <li>结构混合、位置越界、多条同位置 → -1（宁可不切，不猜）。</li>
     * </ul>
     */
    private static int pickSameDateMainIndex(java.util.List<Integer> idxs, java.util.List<String> names,
                                             String currentName) {
        if (idxs == null || idxs.isEmpty()) {
            return -1;
        }
        if (idxs.size() == 1) {
            return idxs.get(0);
        }
        // 完全同名优先（例如当前就是裸日期 `20260906`，组内有 `20260906上/下`）
        for (int idx : idxs) {
            if (names.get(idx).equalsIgnoreCase(currentName)) {
                return idx;
            }
        }
        final int k = idxs.size();

        // ★ r147：组内只有「上/中/下」分段、没有任何期号信息时，这组只是同一期的分段，
        //   不能把 `第2期` 的 2 当成组内位置（否则会落到 `中`，把第2期切成第1期中段）。
        boolean groupOnlyParts = true;
        for (int idx : idxs) {
            if (rawSeqOf(names.get(idx)) > 0 || extractPart(names.get(idx)) == PART_NONE) {
                groupOnlyParts = false;
                break;
            }
        }

        // 组内是否全部为同一期号（用于「无分段 ≡ 上」与错期保护）
        int groupOrd = -1;
        boolean allSameOrd = true;
        for (int idx : idxs) {
            int o = rawSeqOf(names.get(idx));
            if (o <= 0) {
                allSameOrd = false;
                break;
            }
            if (groupOrd < 0) {
                groupOrd = o;
            } else if (groupOrd != o) {
                allSameOrd = false;
                break;
            }
        }
        int curOrd = rawSeqOf(currentName);
        boolean curIsDateSeq = DATE_INDEX_SEQ.matcher(currentName).find();
        // date-NN 的 NN 是「同日位置」而非期号（20261029-2 = 第3期中），不能拿它跟组内期号比。
        if (!curIsDateSeq && allSameOrd && groupOrd > 0 && curOrd > 0 && curOrd != groupOrd) {
            return -1;                       // 日期对上了但期号不同 → 不是同一集
        }

        // ★ r140：组内「序号」——date-NN 的 NN 或 第N期；全为正且连续时用绝对序号映射到组内位置。
        //   例：组 [20261016第8期, 20261016第9期, 20261016第10期] 的序号是 8/9/10，
        //   位置是 1/2/3 —— 不能把绝对序号直接当位置（否则第9期永远对不上）。
        int minSeq = Integer.MAX_VALUE;
        int maxSeq = Integer.MIN_VALUE;
        java.util.Set<Integer> seqSet = new java.util.HashSet<>();
        boolean allSeq = true;
        for (int idx : idxs) {
            int sq = rawSeqOf(names.get(idx));
            if (sq <= 0) { allSeq = false; break; }
            seqSet.add(sq);
            minSeq = Math.min(minSeq, sq);
            maxSeq = Math.max(maxSeq, sq);
        }
        boolean distinctSeq = allSeq && seqSet.size() == k && (maxSeq - minSeq + 1 == k);

        int curPart = extractPart(currentName);   // ★ 用原始分段：PART_NONE 不能归一成"上"
        int want;
        if (curPart == PART_UP) {
            want = 1;
        } else if (curPart == PART_MIDDLE) {
            want = 2;
        } else if (curPart == PART_DOWN) {
            want = (k >= 3 ? 3 : 2);
        } else {
            int curSeq = rawSeqOf(currentName);
            if (groupOnlyParts && !curIsDateSeq && curSeq > 1) {
                want = 0;                        // ★ r147：单期分段组没有第2期，宁可不切
            } else if (distinctSeq && curSeq >= minSeq && curSeq <= maxSeq) {
                want = curSeq - minSeq + 1;      // 组内不同期：第 N 期 → 组内第 (N-min+1) 条
            } else if (!curIsDateSeq && allSameOrd && curOrd == groupOrd) {
                want = 1;                        // 组内同期、当前无分段 → 无分段 ≡ 上
            } else if (curSeq > 0 && curSeq <= k) {
                want = curSeq;                   // 组内序号本身从 1 起（20261022-01/02）
            } else {
                want = 0;
            }
        }
        if (want <= 0) {
            return -1;
        }
        int hit = -1;
        for (int idx : idxs) {
            int sq = rawSeqOf(names.get(idx));
            int part = extractPart(names.get(idx));   // ★ 原始分段
            int pos;
            if (part == PART_UP) {
                pos = 1;
            } else if (part == PART_MIDDLE) {
                pos = 2;
            } else if (part == PART_DOWN) {
                pos = (k >= 3 ? 3 : 2);
            } else if (distinctSeq) {
                pos = sq - minSeq + 1;
            } else {
                pos = 0;
            }
            if (pos == want) {
                if (hit >= 0) {
                    return -1;               // 多条同位置 → 多义，不猜
                }
                hit = idx;
            }
        }
        return hit;
    }

    /** ★ r140：条目自身的「组内序号」——date-NN 的 NN，或 第N期 的 N；无则 0。 */
    private static int rawSeqOf(String name) {
        Matcher m = DATE_INDEX_SEQ.matcher(name);
        if (m.find()) {
            int v = parseIntSafe(m.group(1));
            if (v > 0) return v;
        }
        return parse(name).epOrdinal;
    }

    /** ★ r140：条目在「同一日期组」里的位置（1 起）。0 表示无法判定。 */
    private static int dayPositionOf(String name, int groupSize) {
        int part = extractPart(name);             // ★ 用原始分段：不要 normalizePart（NONE→UP）
        if (part == PART_UP) {
            return 1;
        }
        if (part == PART_MIDDLE) {
            return 2;
        }
        if (part == PART_DOWN) {
            return groupSize >= 3 ? 3 : 2;
        }
        Matcher m = DATE_INDEX_SEQ.matcher(name);
        if (m.find()) {
            int v = parseIntSafe(m.group(1));
            return v > 0 ? v : 0;
        }
        int ord = parse(name).epOrdinal;
        return ord > 0 ? ord : 0;
    }

    // ==================== ★ r239：同日「分P标签」等价判定 ====================
    //
    // 现场（0101 日志，喜人奇妙夜3）：
    //   旧源 169728：20261219下（当天正片只有这一条，另一个 20261219下纯享版 是衍生）
    //   新源 100808：第20261219期（当天正片也只有这一条）
    //   两边说的是同一集，5 个镜像站却被 alignNoEpisode 全拒。
    //
    // 根因：normalizePart 把"无分段"语义上等同"上"，于是「第20261219期」≡"上"、
    //   「20261219下」≡"下"，同域比分段不等 ⇒ sameEpisode=false ⇒ partConflict=true。
    //
    // 用户口径（情况1）：某一天的「上/下/中」只是该期的标签时，等价于另一侧同日无标记条目，
    //   进度位置含义相同 ⇒ 可直接 1:1 搬运。
    //   变体：旧源同日 2 条（上、下），新源同日也 2 条（一条显式"上"、一条无标记）
    //   ⇒ 那条无标记的应视为缺的"下"（组内第 2 位），需能与旧源"下"互切，反向亦然。
    //
    // 情况2（真分段 ↔ 整期完整版，进度需按各段时长偏移）不在本函数口径内：
    //   两侧同日正片条数不同且都 ≥2 时一律返回 false，仍走原有严格判定。

    /** ★ r239：同日正片条数统计口径与落点层保持一致（{@link #findIndexByDate}），排除纯享/花絮等衍生条目。 */
    private static boolean isSameDateMainEntry(String name) {
        return !TextUtils.isEmpty(name) && dateOf(name) > 0 && !isNonMainFeature(name);
    }

    /** ★ r239：某侧列表里与 {@code name} 同日（且同为正片口径）的条目名。 */
    private static java.util.List<String> sameDateMainSiblings(String name, List<String> names) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (names == null || names.isEmpty()) {
            return out;
        }
        int d = dateOf(name);
        for (String n : names) {
            if (d > 0 && dateOf(n) == d && isSameDateMainEntry(n)) {
                out.add(n);
            }
        }
        return out;
    }

    /**
     * ★ r239：条目在「同日正片组」里的有效位置（1 起）。{@link #dayPositionOf} 的等价版，
     * 区别在于 <b>k==1 时位置恒为 1</b>：单条日期的上/下只是标签，不代表"第 2 段"。
     *
     * <p>显式分段：上(前) = 1、中 = k≥3 时 2 / k==2 时 2、下(后) = k≥3 时 3 / k==2 时 2。</p>
     * <p>无显式分段：{@link #PART_NONE} 优先占"缺失位置"（组内没被显式分段占掉的那个位置），
     * 只有唯一一个缺失位时才可确定；否则退回 1（与"无分段 ≡ 上"一致）。</p>
     *
     * @return 位置；无法判定返回 0
     */
    private static int sameDateSlotOf(String name, java.util.List<String> group) {
        int k = group.size();
        if (k <= 0) {
            return 0;
        }
        if (k == 1) {
            return 1;
        }
        int part = extractPart(name);   // ★ 用原始分段，不 normalizePart
        if (part == PART_UP) {
            return 1;
        }
        if (part == PART_MIDDLE) {
            return k >= 3 ? 2 : 0;
        }
        if (part == PART_DOWN) {
            return k >= 3 ? 3 : 2;
        }
        // 无显式分段：先看组内已被显式分段占掉哪些位置，缺几个。
        //   ★ 注意：同名的"自己"也必须计入占用 —— 反向形态（旧源 上+无标记、新源 上+下）
        //   里两边名字可能相同（如 第20270102期上），跳过同名会把"上"算漏，
        //   于是无标记那条看到两处空位而退回 1，与旧源"下"对不上。
        boolean[] used = new boolean[k + 2];
        for (String n : group) {
            int p = extractPart(n);
            int slot = 0;
            if (p == PART_UP) {
                slot = 1;
            } else if (p == PART_MIDDLE) {
                slot = k >= 3 ? 2 : 0;
            } else if (p == PART_DOWN) {
                slot = k >= 3 ? 3 : 2;
            }
            if (slot > 0 && slot <= k) {
                used[slot] = true;
            }
        }
        int missing = 0;
        int missingCount = 0;
        for (int p = 1; p <= k; p++) {
            if (!used[p]) {
                missing = p;
                missingCount++;
            }
        }
        if (missingCount == 1) {
            return missing;      // 组内只有一个空位 ⇒ 这条无标记的正是它（用户口径的"缺下"）
        }
        return 1;                // 多义或全空 ⇒ 按"无分段 ≡ 上"保守处理
    }

    /**
     * ★ r239：两侧条目是否因「同日分P标签」而等价（情况1）。
     *
     * <p>入参需要各自所在源的同日正片组（{@link #sameDateMainSiblings} 的结果）。
     * 满足以下任一即返回 true：</p>
     * <ul>
     *   <li>任一侧同日正片只有 1 条，且另一侧也是同日正片 ⇒ 上/下/中只是该期标签；</li>
     *   <li>两侧同日正片条数相同（≥2），且按 {@link #sameDateSlotOf} 算出的组内位置相同
     *       ⇒ 覆盖「旧上/下 ↔ 新上/无标记」与反向。</li>
     * </ul>
     * <p>条数不同且都 ≥2（如一侧上/下两段、另一侧整期一条）属情况2，返回 false。</p>
     */
    public static boolean sameEpisodeByDayGroup(String a, String b,
                                                List<String> aList, List<String> bList) {
        if (TextUtils.isEmpty(a) || TextUtils.isEmpty(b)) {
            return false;
        }
        int da = dateOf(a);
        int db = dateOf(b);
        if (da <= 0 || da != db) {
            return false;                 // 必须同日；跨日/无日期一律不认
        }
        if (!isSameDateMainEntry(a) || !isSameDateMainEntry(b)) {
            return false;                 // 衍生内容（纯享/花絮/特辑）不走这条口径
        }
        java.util.List<String> ga = new java.util.ArrayList<>(sameDateMainSiblings(a, aList));
        java.util.List<String> gb = new java.util.ArrayList<>(sameDateMainSiblings(b, bList));
        if (ga.isEmpty()) {
            ga.add(a);
        }
        if (gb.isEmpty()) {
            gb.add(b);
        }
        int ka = ga.size();
        int kb = gb.size();
        // ★ r239 判定顺序（用户 0102 逐条确认）：
        //   ① 两侧都带**显式分段** ⇒ 只比分段是否一致，**不看条数/组结构**。
        //      旧源只有 `上`、新源有 `上`+`下` ⇒ pa==pb ⇒ true（落到新源的「上」），
        //      与既有 score()/findIndex 行为一致；`上 vs 下` 分段不同 ⇒ false。
        //   ② 否则（至少一侧无标记）⇒ 无标记那条是"整期"，另一侧的上下才是该期标签；
        //      且须与③区分：一侧无标记只 1 条、另一侧 上+下 两段 ⇒ 情况1，true。
        //   ③ 两侧都无标记且条数不同（都 ≥2）⇒ 整期 vs 分段，需按时长偏移，本轮不做，false。
        int pa = extractPart(a);
        int pb = extractPart(b);
        if (pa != PART_NONE && pb != PART_NONE) {
            return pa == pb;
        }
        if (ka == 1 || kb == 1) {
            // 走到这里说明**至少一侧是无标记**（两侧都带显式分段的情况已被上面分支 return）。
            //   无标记条目本身就是"整期" ⇒ 情况1：另一侧的上/下只是该期的标签，等价。
            //   注意：**不是**「短侧缺段就拒绝」——
            //     旧源只有 `上`、新源有 `上`+`下` 时，两侧都带显式分段且 pa==pb，
            //     已在上面的「只比分段」分支返回 true（落到新源的「上」）；
            //     只有 `上` vs `下` 这种**分段不同**才会 false。
            boolean aBlank = extractPart(a) == PART_NONE;
            boolean bBlank = extractPart(b) == PART_NONE;
            return aBlank || bBlank;
        }
        if (ka != kb) {
            return false;                 // 情况2：真分段 ↔ 整期，进度需偏移，不在本轮口径
        }
        int sa = sameDateSlotOfInGroup(a, ga);
        int sb = sameDateSlotOfInGroup(b, gb);
        return sa > 0 && sa == sb;
    }

    /**
     * ★ r239：条目在组内的<b>有效位置</b>，同样处理「无标记补缺位」，但用<b>集合</b>语义
     * 而不是按名字判断占用——因为两侧可能都有完全同名的条目（如都叫 {@code 第20270102期上}），
     * 按"名字==自己就跳过"会把对方的占用算到不同组里，导致反向形态对不上。
     *
     * <p>做法：先把组内所有<b>显式</b>分段（上/中/下）占的位置都打上标记（未被占的位置记 0）；
     * 再把「无标记」条目依次填进剩余空位；最后看 {@code name} 落到的位置。</p>
     *
     * @return 位置（1 起）；无法判定返回 0
     */
    private static int sameDateSlotOfInGroup(String name, java.util.List<String> group) {
        int k = group.size();
        if (k <= 0) {
            return 0;
        }
        if (k == 1) {
            return 1;
        }
        int[] slotOf = new int[k];               // 每个条目 → 位置，0 表示暂未定
        boolean[] used = new boolean[k + 2];
        java.util.List<Integer> blanks = new java.util.ArrayList<>();
        for (int i = 0; i < k; i++) {
            String n = group.get(i);
            int p = extractPart(n);
            int slot = 0;
            if (p == PART_UP) {
                slot = 1;
            } else if (p == PART_MIDDLE) {
                slot = k >= 3 ? 2 : 0;
            } else if (p == PART_DOWN) {
                slot = k >= 3 ? 3 : 2;
            }
            if (slot > 0 && slot <= k && !used[slot]) {
                used[slot] = true;
                slotOf[i] = slot;
                continue;                        // ★ 已定位置，不能落进 blanks 被空位覆盖
            } else if (slot > 0 && slot <= k) {
                slotOf[i] = slot;                // 重复标记（异常数据）按声明位置
                continue;
            } else {
                blanks.add(i);
            }
        }
        // 无标记条目填剩余空位；只有唯一空位时可确定，否则按「无分段 ≡ 上」保守取 1
        int missing = 0;
        int missingCount = 0;
        for (int p = 1; p <= k; p++) {
            if (!used[p]) {
                missing = p;
                missingCount++;
            }
        }
        for (int i : blanks) {
            slotOf[i] = (missingCount == 1) ? missing : 1;
        }
        int self = group.indexOf(name);
        if (self < 0) {
            return sameDateSlotOf(name, group);
        }
        return slotOf[self];
    }

    /**
     * ★ r239：{@link #sameEpisodeByDayGroup(String, String, List, List)} 的简化版，
     * 只有当前这一侧有列表上下文（例如只有新源列表在手、没有旧源列表快照）。
     * 此时仅使用「有列表的一侧」的条数信息：
     * <ul>
     *   <li>该侧同日正片只有 1 条 ⇒ 等价（情况1）；</li>
     *   <li>该侧同日正片 ≥2 条 ⇒ 改用该组的位置与"另一侧"比；另一侧组大小未知时
     *       只有"另一侧也是该日唯一的正片写法"才等价，故此处保守返回 false。</li>
     * </ul>
     */
    public static boolean sameEpisodeByDayGroupOneSide(String a, String b, List<String> knownList) {
        if (TextUtils.isEmpty(a) || TextUtils.isEmpty(b)) {
            return false;
        }
        int da = dateOf(a);
        int db = dateOf(b);
        if (da <= 0 || da != db) {
            return false;
        }
        if (!isSameDateMainEntry(a) || !isSameDateMainEntry(b)) {
            return false;
        }
        // ★ r239 修正：两侧都带显式分段时不看条数，直接按分段是否一致判。
        //   旧源只有"上"、新源只有"下"时两侧当天都仅 1 条，旧实现会误放行；
        //   但上/下是**真分段**，内容不重叠，必须拒绝。
        int pa = extractPart(a);
        int pb = extractPart(b);
        if (pa != PART_NONE && pb != PART_NONE) {
            return pa == pb;
        }
        // 至少一侧无标记：无标记 = 整期（覆盖该日全部正片），带标记 = 该日的某一段。
        //   ★ r239 修正（0102-1349 日志 id=52758）：
        //     原实现要求「该日正片只有 1 条」过严。该源当日 20261219 有 上/下 两段
        //     （20 261219第2期上、20261219第2期下），旧源是无标记的 第20261219期，
        //     落点已选到当天条目（idx=24），却因「组内 2 条」被判 false ⇒ alignNoEpisode。
        //     正确口径：整期覆盖该日所有分段，故只要「另一侧确实是该日正片组的成员」即同一集。
        java.util.List<String> group = sameDateMainSiblings(a, knownList);
        if (group.isEmpty()) {
            group = sameDateMainSiblings(b, knownList);
        }
        return !group.isEmpty();      // 能定位到该日正片组 ⇒ 整期与其中任一分段同属一集
    }

    /**
     * 列表级查找：在当前集与新源列表中定位匹配项。
     *
     * @param currentName 当前正在播放的集名（旧源）
     * @param targetList  新源的剧集列表，元素需为 {@link com.github.tvbox.osc.bean.VodInfo.VodSeries}
     *                    的 name 字符串（调用方自行映射）
     * @return 匹配到的下标；无法可靠匹配时返回 -1
     */
    public static int findIndex(String currentName, List<String> targetNames) {
        if (targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        if (targetNames.size() == 1) {
            return 0;
        }
        if (TextUtils.isEmpty(currentName)) {
            return -1;
        }
        // ★ r140：当前集带日期、且目标源同一日期有 ≥2 条正片时，先在「同日期组」内定位。
        //   score() 只有两条名字、看不到列表，无法判断"该日期是否只有一条"；而 `20261022第2期`
        //   这类写法（日期+第N期，无「第…期」壳）的 daySeq 在单条比较里恒为 0，会被同日第 1 条
        //   以 80 分抢走。列表级有上下文，交给 findIndexByDate 按组内位置精确判定。
        int curDateForSeq = dateOf(currentName);
        if (curDateForSeq > 0) {
            int sameDateMainCount = 0;
            for (String n : targetNames) {
                if (dateOf(n) == curDateForSeq && isMainFeatureEntry(n)) {
                    sameDateMainCount++;
                }
            }
            if (DATE_INDEX_SEQ.matcher(currentName).find() || sameDateMainCount >= 2) {
                int byDate = findIndexByDate(String.valueOf(curDateForSeq), targetNames, currentName);
                if (byDate >= 0) {
                    return byDate;
                }
                for (String n : targetNames) {
                    if (dateOf(n) == curDateForSeq) {
                        return -1;           // 同日组存在但无法唯一定位 → 不猜
                    }
                }
            }
        }
        // ★ r140：序号对位兜底——当前带「序号」（date-NN 或 第N期）、目标源是纯期号列表时，
        //   按序号唯一命中（列表里没有日期，findIndexByDate 无从下手）。
        int curSeq = rawSeqOf(currentName);
        if (curSeq > 0) {
            boolean anyDate = false;
            for (String n : targetNames) {
                if (dateOf(n) > 0) {
                    anyDate = true;
                    break;
                }
            }
            if (!anyDate) {
                int seqHit = -1;
                for (int i = 0; i < targetNames.size(); i++) {
                    if (rawSeqOf(targetNames.get(i)) == curSeq) {
                        if (seqHit >= 0) {
                            seqHit = -2;
                            break;
                        }
                        seqHit = i;
                    }
                }
                if (seqHit >= 0) {
                    return seqHit;
                }
            }
        }
        // 第一轮：同域精确匹配
        int matched = -1;
        int bestScore = 0;
        boolean matchedIsMain = false;
        final int curPartRaw = extractPart(currentName);
        int matchedPartExact = -1;
        for (int i = 0; i < targetNames.size(); i++) {
            int s = score(currentName, targetNames.get(i));
            if (s <= 0) {
                continue;
            }
            // ★ v99-r45：同分平手时优先【正片】条目，而不是"先到先得"。
            //
            // 实测（真机 2026-10-24，我家那闺女2026 → 最大资源）：源侧「第2期」在目标列表里
            // 同时命中衍生条目「20260829企划第2期」（80 分，排在索引 8）与正片
            // 「20260906第2期上」（80 分，索引 16）—— 旧规则取先到的那条，
            // 用户看到的就是切到衍生/错误集。衍生条目本就不该与正片同分竞争。
            boolean isMain = isMainFeatureEntry(targetNames.get(i));
            // ★ r120：分段精确优先。{@link #normalizePart} 把「无分段」等同「上」，于是「第2期」与
            //   「第2期上」在 {@link #score} 里同为 80；当前集显式带分段（如「20260906第2期上」）时，
            //   必须优先落到显式同分段的条目（「第2期上」），绝不能因无分段的「第2期」排在前面而错落。
            //   （实测 migrate wujin/168783 ep=20260906第2期上 -> xinlang/232380 ep=第2期 oldTime=13326）
            int partExact = (extractPart(targetNames.get(i)) == curPartRaw) ? 1 : 0;
            boolean take = false;
            if (s > bestScore) {
                take = true;
            } else if (s == bestScore) {
                if (isMain && !matchedIsMain) {
                    take = true;                       // 正片优先（r45 规则，优先级最高）
                } else if (isMain == matchedIsMain && partExact > matchedPartExact) {
                    take = true;                       // 正片性相同：分段精确者优先
                }
            }
            if (take) {
                bestScore = s;
                matched = i;
                matchedIsMain = isMain;
                matchedPartExact = partExact;
            }
        }
        // ★ r152：内容词兜底——当前集是「内容词+分段」写法（如「一公挑战赛（下）」），
        //   目标源却是「日期+第N期+内容词+分段」（如「第20260822期第02期一公挑战赛下」）时，
        //   两边没有共同的日期/期号锚，前面的 score 会给 0，旧逻辑直接返回 -1。
        //   这类同内容、同分段且目标唯一时要能互相认领；多义（同内容同分段多条）仍返回 -1。
        if (matched < 0) {
            int byContent = findIndexByContentLabel(currentName, targetNames);
            if (byContent >= 0) {
                return byContent;
            }
        }
        return matched;
    }

    /**
     * 纯内容词匹配：仅用于「当前集没有日期/期号、只有内容词+分段」的名字。
     *
     * <p>目标条目的内容词由 {@link #featureLabelOf(String)} 归一化，要求
     * 内容词相等或互相包含、分段相等（当前集显式带分段时），且候选唯一。</p>
     *
     * <p>只允许没有日期/期号的当前集进入，避免抢走已有日期锚/期号锚的精确路径。</p>
     */
    private static int findIndexByContentLabel(String currentName, List<String> targetNames) {
        if (TextUtils.isEmpty(currentName) || targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        if (dateOf(currentName) > 0 || extractOrdinal(currentName) > 0) {
            return -1;
        }
        // 非正片（直拍/预热/纯享等）走 findIndexForNonMain 的规范系列路径，不能按内容词
        // 认领到正片条目，否则「一公直拍机位（下）」可能被当成「一公挑战赛（下）」。
        if (isNonMainEntryName(currentName)) {
            return -1;
        }
        String curLabel = featureLabelOf(currentName);
        if (TextUtils.isEmpty(curLabel) || curLabel.length() < 2) {
            return -1;
        }
        int curPart = extractPart(currentName);
        int hit = -1;
        for (int i = 0; i < targetNames.size(); i++) {
            String targetName = targetNames.get(i);
            if (TextUtils.isEmpty(targetName) || isNonMainEntryName(targetName)) {
                continue;
            }
            String targetLabel = featureLabelOf(targetName);
            if (TextUtils.isEmpty(targetLabel) || targetLabel.length() < 2) {
                continue;
            }
            boolean labelMatch = targetLabel.equals(curLabel)
                    || targetLabel.contains(curLabel) || curLabel.contains(targetLabel);
            if (!labelMatch) {
                continue;
            }
            if (curPart != 0 && extractPart(targetName) != curPart) {
                continue;
            }
            if (hit >= 0) {
                return -1; // 同内容同分段多条：无法唯一确定，绝不猜
            }
            hit = i;
        }
        return hit;
    }

    /**
     * ★ r117：<b>非正片（衍生集）安全定位</b>——只在目标源里找"确定同一集"的非正片，找不到返回 -1。
     *
     * <p><b>为什么需要它</b>：切源锚（URL 日期锚 / 混合锚 / 正片簇秩）全部以正片为轴，且对
     * 非正片关门；一旦当前在播非正片，就只能落到 {@code alignByMainFeatureRank / alignByGroupPosition /
     * alignByOrder} 这些按位置猜的层 —— 实测「第20260511期彩蛋」被猜成「20260511特别加更」（错切）。
     * 用户口径（原则 A）：<b>宁可不切，也绝不按位置/簇秩/裸下标猜非正片</b>。</p>
     *
     * <p>匹配口径：①两侧都必须是可识别非正片；②{@link #canonicalNonMainSeries} 规范系列必须相同；
     * ③分段（上/中/下）必须相同；④在可用轴上必须一致——当前带播出日期则要求同日，否则当前带期号
     * 则要求同期号；一侧有日期一侧无（另一侧只有期号）不做跨域换算猜测。命中唯一才采纳，
     * 多义（多条同系列同名同日期）→ -1。</p>
     *
     * @param currentName 当前在播集名（旧源）
     * @param targetNames 目标源集名列表
     * @return 确定性命中的下标；无法确定返回 -1
     */
    public static int findIndexForNonMain(String currentName, List<String> targetNames) {
        return findIndexForNonMain(currentName, targetNames, null);
    }

    /**
     * ★ r118：在 r117 "规范系列 + 同日期/同期号" 基础上，增加<b>日期↔期号锚表互译</b>，
     * 使得"一侧日期式、另一侧期号式"的非正片也能确证同一集。
     *
     * <p>桥接只用<b>正向</b> {@link #ordinalOfDateFromAnchor(String, int)}（日期→期号）：
     * 同一期号往往对应多个播出日派生条（正片/加更/会员版…），反向 ord→date 天然多义，
     * 靠"目标日期译成期号"来比，等价且避免多义误判。锚表缺失则视为无法确证 → 跳过（宁可不切）。</p>
     *
     * @param showKey 片名（锚表按片隔离）；为 null 时退化为 r117 行为（不做跨轴互译）
     */
    public static int findIndexForNonMain(String currentName, List<String> targetNames, String showKey) {
        if (TextUtils.isEmpty(currentName) || targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        // ★ r148：完全同名直接命中。调用方可能把正片名误送进来（历史分类口径），
        //   这里先按字符串完全相同兜底，避免被下面的衍生词过滤误杀。
        for (int i = 0; i < targetNames.size(); i++) {
            if (TextUtils.equals(currentName, targetNames.get(i))) {
                return i;
            }
        }
        final String curSeries = canonicalNonMainSeries(currentName);
        if (curSeries == null) {
            return -1;                       // 当前非正片系列无法确定 → 宁可不切
        }
        final int curDate = dateOf(currentName);
        final int curEp = parse(currentName).epOrdinal;
        final int curPart = normalizePart(extractPart(currentName));
        // 当前带日期 → 预算出规范期号，供"当前日期 vs 目标期号"互译
        final int curAnchorOrd = curDate > 0 ? ordinalOfDateFromAnchor(showKey, curDate) : -1;
        int hit = -1;
        for (int i = 0; i < targetNames.size(); i++) {
            String name = targetNames.get(i);
            if (TextUtils.isEmpty(name)) {
                continue;
            }
            if (!isNonMainFeature(name)) {
                continue;
            }
            if (!curSeries.equals(canonicalNonMainSeries(name))) {
                continue;
            }
            if (normalizePart(extractPart(name)) != curPart) {
                continue;
            }
            final int tgtDate = dateOf(name);
            final int tgtEp = parse(name).epOrdinal;
            final boolean sameIdentity;
            if (curDate > 0 && tgtDate > 0) {
                // 同为日期式：同日即同一集
                sameIdentity = (tgtDate == curDate);
            } else if (curDate > 0 && tgtEp > 0) {
                // 当前日期式、目标期号式：锚表把当前日期译成期号再比
                sameIdentity = (curAnchorOrd > 0 && tgtEp == curAnchorOrd);
            } else if (curEp > 0 && tgtEp > 0) {
                // 同为期号式：同期号即同一集
                sameIdentity = (tgtEp == curEp);
            } else if (curEp > 0 && tgtDate > 0) {
                // 当前期号式、目标日期式：锚表把目标日期译成期号再比
                int ordOfTgt = ordinalOfDateFromAnchor(showKey, tgtDate);
                sameIdentity = (ordOfTgt > 0 && ordOfTgt == curEp);
            } else {
                // 双方都无日期也无期号：只按规范系列 + 分段判等
                sameIdentity = true;
            }
            if (!sameIdentity) {
                continue;
            }
            if (hit >= 0) {
                return -1;                   // 多义 → 宁可不切
            }
            hit = i;
        }
        return hit;
    }

    /**
     * 把「期数」映射到目标列表的下标。
     *
     * <p><b>为什么不能用 {@link #findIndex} 代替</b>：综艺列表里常有
     * 「重温经典1」「回顾往期2」这类非正片条目，它们的尾部数字会被
     * {@link #parse} 当成期数，于是 {@code score("第2期", "重温经典2")}
     * 与 {@code score("第2期", "第2期上")} <b>同为 80 分</b>，
     * {@code findIndex} 取靠前者，就把「第2期」错配到「重温经典2」。</p>
     *
     * <p>实测（线上日志）：跨域联网拿到权威期数 2 后，本该落到 {@code 第2期上}，
     * 却因上述平局落到 {@code 重温经典2}，用户看到"切源后集数完全不相干"。</p>
     *
     * <h3>匹配口径：解析式，而非字符串前缀</h3>
     *
     * <p><b>为什么不能用 {@code startsWith("第N期")}</b>：那是字面量口径，会把
     * 同义不同写法的正片全部漏掉。源站对同一期有多种写法，字面量匹配只认第一种：</p>
     * <pre>
     *   权威期数=2   目标列表              startsWith("第2期")    解析式(本方法)
     *   ────────────────────────────────────────────────────────────────────
     *   第2期上                           命中                  命中
     *   第02期上    （前导零，老站常见）    漏                    命中
     *   第002期上   （3 位零填充）          漏                    命中
     *   02期上      （无"第"字）           漏                    命中
     *   第2集       （用"集"字）           漏                    命中
     *   第二期上    （中文数字）           漏                    命中
     * </pre>
     *
     * <p>漏判的后果不是错配而是返回 <b>-1</b>：调用方会降级到 L3 {@code alignByOrder}
     * 兜底，等于绕过了联网权威数据，退化成旧行为——用户看到的错配可能因此复现。</p>
     *
     * <p>因此本方法复用 {@link #parse}，与 {@link #score} 用<b>同一套</b>解析逻辑：
     * 只要该条目属于序号域（{@link #DOMAIN_ORDINAL}）且 ordinal 等于权威期数，即为候选。
     * 写法差异（前导零 / 中文数字 / 期与集）由 {@code parse} 统一归一。</p>
     *
     * <h3>为什么不会重新踩「重温经典2」的坑（当前是正片时）</h3>
     *
     * <p>关键在于额外要求该条目是<b>正片</b>：用 {@link #isNonMainFeature} 排除
     * 非正片标记词。{@code 重温经典2} 的 ordinal 确实也是 2，会被解析命中，
     * 但它含"重温 / 经典"标记词，在此被过滤掉。
     * 这正是本方法与 {@code score} 的分工：{@code score} 只比数值，
     * 本方法额外加"必须是正片"这道语义约束。</p>
     *
     * <h3>当前正在看的本身就是非正片时</h3>
     *
     * <p>用户可能正在看「重温经典2」这类非正片。此时若仍按"只找正片"的口径，
     * 就会一头扎进正片区，把回顾内容对到当期正片上——同样是错。</p>
     *
     * <p>因此本方法<b>按当前条目的性质分流</b>：</p>
     * <table border="1">
     *   <tr><th>当前名</th><th>匹配口径</th><th>例子</th></tr>
     *   <tr><td>正片（不含标记词）</td><td>只在<b>正片</b>里找同序号</td>
     *       <td>{@code 第2期} → {@code 第02期上}</td></tr>
     *   <tr><td>非正片（含标记词）</td><td>只在<b>同一系列词</b>的非正片里找同序号</td>
     *       <td>{@code 重温经典2} → {@code 重温经典2}；
     *           不会对到 {@code 回顾往期2}（不同系列）</td></tr>
     * </table>
     *
     * <p>"同一系列"由 {@link #nonMainFeatureToken} 判断：共享同一个标记词
     * （都是"重温"或都是"回顾"）才互配。</p>
     *
     * <p><b>为什么不同系列不互配</b>：{@code 重温经典2} 与 {@code 回顾往期2}
     * 期数都是 2 纯属巧合，它们可能是完全不同的节目板块。宁可返回 -1
     * 交给 L3 按位置兜底，也不做这种没有依据的跨板块猜测。</p>
     *
     * <p><b>日期域条目直接跳过</b>：权威期数是序数（第N期），若目标条目是日期名
     * （{@code 20260412下}），其 ordinal 是 YYYYMMDD 这样的一大串数字，两者量纲不同，
     * 数值比较没有意义，必须排除。</p>
     *
     * <p>同一期数有多条（如"第2期上 / 下 / 加更"）时，返回<b>第一条</b>符合口径的条目——
     * 与"无后缀 ≡ 上"的既有归一一致（上段是当天首段）。</p>
     *
     * @param currentName 当前正在播放的集名（旧源）；用于判断走正片还是非正片口径
     * @param episode     期数（1 起）
     * @param targetNames 目标源集名列表
     * @return 命中的下标；目标列表里没有该期数时返回 -1
     */
    public static int findIndexByEpisode(String currentName, int episode, List<String> targetNames) {
        return findIndexByEpisode(currentName, episode, targetNames, -1);
    }

    /**
     * 带"分段口径覆盖"的期数匹配（内部实现）。
     *
     * @param wantPartOverride 调用方推断出的分段；传 {@code -1} 表示按 {@code currentName} 自身推断
     */
    public static int findIndexByEpisode(String currentName, int episode, List<String> targetNames,
                                          int wantPartOverride) {
        return findIndexByEpisode(currentName, episode, targetNames, wantPartOverride, null);
    }

    /**
     * 带"期标签"的期数匹配（内部实现）。
     *
     * @param labels 期标签；非空时 {@code 日期 + 期标签(+上/下)} 的目标条目也算正片，
     *               不再被当成衍生条目整条跳过（见 {@link #harvestFeatureLabels(List, List)}）
     */
    private static int findIndexByEpisode(String currentName, int episode, List<String> targetNames,
                                          int wantPartOverride, FeatureLabels labels) {
        if (episode <= 0 || targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        // 当前条目是否非正片，决定本次走哪套口径
        final boolean curIsNonMain = isNonMainFeature(currentName);
        final String curToken = nonMainFeatureToken(currentName);
        // 结构化判为非正片、又没有系列词可配对（如「突袭云小考」「一公挑战赛（下）」）：
        // 这类条目与"期"没有稳定对应关系，按期数硬匹配只会错位，直接交给上层兜底
        if (!curIsNonMain && isNonMainEntry(currentName, labels)) {
            return -1;
        }
        // ★ 分段口径：当前名带 上/中/下 时，必须挑到同分段的条目。
        //   否则「第2期下」会落到「第2期上」（findIndexByEpisode 早期只取第一条）。
        //   调用方也可直接给出推断分段（源侧裸日期没有分段标记时按簇内位置推断）。
        final boolean curHasPart = wantPartOverride > 0 || extractPart(currentName) != PART_NONE;
        final int wantPart = wantPartOverride > 0
                ? wantPartOverride : normalizePart(extractPart(currentName));
        // 分段不一致时的候选（用于兜底：目标源确实没有该分段时，仍给一个近似落点）
        int partMismatchFallback = -1;
        int nonLeadingFallback = -1;
        final boolean curIsNonMainEntry = isNonMainEntry(currentName, labels);
        for (int i = 0; i < targetNames.size(); i++) {
            String name = targetNames.get(i);
            if (TextUtils.isEmpty(name)) {
                continue;
            }
            EpisodeKey key = parse(name);
            // ★ r116 双维轴：用 epOrdinal（期号轴）判定，兼容「20260612(第4期)」这类
            //   日期+期号混合名（legacy domain=DATE，但 epOrdinal=4 仍应命中）。
            // ★ r140：`第20261022期第01期` 这类伪期号 parse 不出 epOrdinal，回退用混合名里的真期号。
            int tgtOrd = key.epOrdinal;
            if (tgtOrd <= 0) {
                String hof = hybridOrdinalForm(name);
                if (!TextUtils.isEmpty(hof)) tgtOrd = tblOrdinalOf(hof);
            }
            if (tgtOrd <= 0 || tgtOrd != episode) {
                continue;
            }
            if (curIsNonMain) {
                // 当前是非正片：只在同一系列词的非正片里找
                // （'重温经典2' 找 '重温经典2' ✅；不找 '回顾往期2' ❌）
                if (curToken == null || !curToken.equals(nonMainFeatureToken(name))) {
                    continue;
                }
            } else {
                // 当前是正片：只在<b>正片</b>里找，跳过一切衍生条目
                if (isNonMainEntry(name, labels)) {
                    continue;
                }
                // ★ 期号必须领衔（「第2期…」），否则是衍生条目把期号写在尾巴上：
                //   如「超前企划第2期」「预热直播第2期」「加更版第1期」——
                //   它们解析出的期号与真正片撞号，实测会让 20260815 落到「超前企划第2期」。
                //   这类条目降级为最后兜底，绝不抢占领衔条目的位置。
                if (!isLeadingOrdinal(name)) {
                    if (nonLeadingFallback < 0) {
                        nonLeadingFallback = i;
                    }
                    continue;
                }
            }
            if (curIsNonMainEntry && !curIsNonMain) {
                // 结构化判为非正片但没有系列词（如「突袭云小考」）：不参与正片匹配
                continue;
            }
            // ★ 当前集名**显式**写了分段（如「第1期上」）时，候选也必须显式带分段。
            //   原因：{@link #normalizePart} 会把 PART_NONE 归一化成 PART_UP，于是
            //   无分段的「第1期」与「第1期上」在归一化后**无法区分**——
            //   实测《我家那闺女2026》豪华源开头有 4 个孤立无分段的「第1期…第4期」
            //   （实为 EP00 特别节目），它们排在真正的「第1期上」之前，
            //   于是「第1期上」被误判成「第1期」，整体错到无分段的那批上。
            if (curHasPart && extractPart(name) == PART_NONE) {
                if (partMismatchFallback < 0) {
                    partMismatchFallback = i;      // 退而求其次：只作兜底，不优先
                }
                continue;
            }
            // 分段一致 → 直接命中
            if (!curHasPart || normalizePart(key.part) == wantPart) {
                return i;
            }
            // 分段不一致 → 记下首个候选作为兜底
            if (partMismatchFallback < 0) {
                partMismatchFallback = i;
            }
        }
        // 目标源没有同分段的条目时，退回首个候选（保持旧行为，避免整体失配）
        if (partMismatchFallback >= 0) {
            return partMismatchFallback;
        }
        return nonLeadingFallback;
    }

    /**
     * 兼容重载：不知道当前集名时退化为"只在正片里找"。
     *
     * <p>保留此重载是为了不破坏既有调用方与测试。
     * 新代码应优先使用带 {@code currentName} 的三参版本，
     * 这样用户在看非正片时也能正确匹配。</p>
     *
     * @param episode     期数（1 起）
     * @param targetNames 目标源集名列表
     * @return 命中的下标；未命中返回 -1
     */
    public static int findIndexByEpisode(int episode, List<String> targetNames) {
        return findIndexByEpisode(null, episode, targetNames);
    }

    /**
     * 同日分段对齐：新旧两源把同一天切成相同段数时，按"分集后缀身份"定位。
     *
     * <p><b>为什么 {@link #findIndex} 不够</b>：{@code findIndex} 是纯名字匹配。
     * 站点对同一天的切分写法不一致（一段写后缀、另一段不写）时它会失手：</p>
     * <pre>
     *   旧源: [20260910上, 20260910中, 20260910下]  当前=20260910中
     *   新源: [20260910上, 20260910  , 20260910下]  ← 中间那段没写后缀
     * </pre>
     * <p>{@code score(20260910中, 20260910)} 因分集不同得 0 分，{@code findIndex}
     * 返回 -1（跳过该源）。但新源那段其实就对应旧源的"中"，只是没写后缀。</p>
     *
     * <p><b>对齐算法</b>（前提：两侧同日总集数相等，否则直接放弃）：</p>
     * <ol>
     *   <li><b>两侧当天各只有一条</b> → 直接判定为同一集（当天不可能有第二种可能）。
     *       这一步专治 {@code 第20260405期} ↔ {@code 20260405下} 这类
     *       "无后缀单条" vs "带后缀单条" —— 纯名字匹配会因"无后缀≡上"的归一化误判为不等；</li>
     *   <li><b>旧源单条 → 新源多段</b> → 取新源的<b>"上"段</b>。
     *       旧源一天只出一条，说明它没把这一天拆开，那一条即当天的首段（上）；</li>
     *   <li><b>旧源多段 → 新源单条</b> → 仅当旧源当前段是<b>"上"</b>时命中那一条，
     *       否则放弃（"中/下"在新源里没有落点）；</li>
     *   <li><b>求旧源当前集的"实际后缀"</b>（{@link #resolvePart}）：
     *       有后缀就用它本身；<b>无后缀</b>时用同日其它条目已用的后缀反推；</li>
     *   <li><b>在新源同日组内按序查找</b>：
     *       先找<b>同后缀</b>条目 → 命中即用；
     *       找不到 → 退而选择<b>无后缀</b>条目 → 命中即用；
     *       都没有 → 放弃（返回 -1，由上层跳过该源）。</li>
     * </ol>
     *
     * <p><b>关于"无后缀 ≡ 上"这条归一</b>：它的适用范围是<b>"该源当天只有一条"</b>。
     * 若一条源确实把某天切成多段，其"无后缀"条目才需要用 {@link #resolvePart}
     * 结合同日其它后缀反推（见规则2反推表）。两种情形互不冲突：</p>
     * <ul>
     *   <li>该源当天 <b>=1 条</b> → 无后缀就是"上"（该源没切分，那一条即首段）；</li>
     *   <li>该源当天 <b>≥2 条</b> → 无后缀按同日已用后缀反推（可能是上/中/下）。</li>
     * </ul>
     *
     * <p><b>仅剩一种拒绝情形</b>：两侧段数不等且都 ≥2（如 3 段 vs 2 段）——
     * 后缀身份对不上，拒绝猜测。</p>
     *
     * <p><b>为什么用"后缀身份"而不是"组内位置"</b>：位置对齐需要组内顺序稳定，
     * 但同日可能出现多条语义相同的条目（如新源 {@code [20260910, 20260910上]} ——
     * 无后缀与"上"语义重叠），此时"第 N 位"完全由物理顺序决定，两侧互不相干，
     * 结果会随列表顺序漂移。按后缀身份匹配则与物理顺序无关。</p>
     *
     * <p><b>防护</b>：新源同日组出现 {@code >= 2} 条无后缀时直接放弃 ——
     * 多个"无后缀"候选择一不可，宁可跳过也不猜。</p>
     *
     * @param currentName  当前在播集名（旧源）
     * @param sourceIndex  当前集在旧源列表中的下标
     * @param sourceNames  旧源剧集名列表
     * @param targetNames  新源剧集名列表
     * @return 对齐后的新源下标；不具备对齐条件时返回 -1
     */
    public static int alignByGroupPosition(String currentName, int sourceIndex,
                                           List<String> sourceNames, List<String> targetNames) {
        if (sourceNames == null || targetNames == null
                || sourceNames.isEmpty() || targetNames.isEmpty()) {
            return -1;
        }
        if (sourceIndex < 0 || sourceIndex >= sourceNames.size()) {
            return -1;
        }
        EpisodeKey current = parse(currentName);
        if (current.domain != DOMAIN_DATE) {
            // 同日分段只存在于日期域；期数域（第N期）没有这个语义
            return -1;
        }

        // --- 旧源：与当前集同日的分组 ---
        List<Integer> sourceGroup = sameDayGroup(sourceNames, current.ordinal);
        if (sourceGroup.isEmpty()) {
            return -1;
        }
        // ★ v99-r42：当前集【自己不在】同日组里 ⇒ 同日分段逻辑对它根本不适用。
        //
        //   {@link #sameDayGroup} 会排除衍生条目（同一天正片/衍生混排时不能让衍生也参与
        //   位置对齐），于是「20260823特别企划」这类衍生条目不在组里，下面的
        //   {@link #resolvePart} 却仍会按"组内其它条目已占用的后缀"给它反推出一个
        //   它自己并没有的分段（实测被反推成「下」⇒ 落到「20260823下」，切错集）。
        //
        //   位置对齐的前提是"当前集就是组里的第 k 条"；不在组里就无从谈位置，
        //   一律放弃，交给后面的「同日期 + 内容残差」/ 名字匹配层。
        boolean inGroup = false;
        for (int i = 0; i < sourceGroup.size(); i++) {
            if (sourceGroup.get(i).intValue() == sourceIndex) {
                inGroup = true;
                break;
            }
        }
        if (!inGroup) {
            return -1;
        }

        // --- 新源：与当前集同日的分组 ---
        List<Integer> targetGroup = sameDayGroup(targetNames, current.ordinal);
        if (targetGroup.isEmpty()) {
            // 新源没有当天的条目 —— 是真的缺集，交给上层跳过
            return -1;
        }

        // 两侧都只有一条：同一天各一条，不存在第二种可能，必为同一集。
        // 这一步必须显式处理，因为纯名字匹配会被"无后缀≡上"的归一化挡住：
        //   旧源 第20260405期（无后缀） vs 新源 20260405下 → score 得 0 → findIndex 返回 -1
        // 但两侧当天都只有一条，语义上就是同一集。
        if (sourceGroup.size() == 1 && targetGroup.size() == 1) {
            // ★ v99-r39：1v1 也必须校验【正片/衍生属性】。
            //   {@code sameDayGroup} 会排除衍生条目，于是在"当天正片各只有一条"时，
            //   一条<b>衍生</b>的当前集会被硬配到目标当天唯一的那条<b>正片</b>上。
            //   实测（dytt→zy360）：「20260816舞台纯享版」（衍生）被配到「第20260816期下」
            //   （正片），而正确答案是「第20260816期舞台纯享」。
            //   属性不符就放弃，交给后面的「同日期 + 内容残差」层精确匹配。
            String only = targetNames.get(targetGroup.get(0));
            if (isNonMainEntry(currentName) != isNonMainEntry(only)) {
                return -1;
            }
            return targetGroup.get(0);
        }

        // 旧源当天只有一条（且无后缀，否则上面 1v1 已处理）、新源当天切成多段：
        // 旧源那条覆盖了当天的全部内容，其语义位置就是"上"—— 取新源的"上"段。
        // 依据："无后缀 ≡ 上" 这一归一在"该源当天只有一条"时仍然成立：
        // 一天只出一条，说明该源没有把这一天拆开，那一条即当天的首段（上）。
        if (sourceGroup.size() == 1) {
            // ★ v99-r39：同上，衍生条目不能落到正片的"上"段上
            boolean curNonMain = isNonMainEntry(currentName);
            for (int i : targetGroup) {
                if (extractPart(targetNames.get(i)) == PART_UP
                        && isNonMainEntry(targetNames.get(i)) == curNonMain) {
                    return i;
                }
            }
            // 新源多段但没写"上"（如只有 中+下）：无从安放，放弃
            return -1;
        }
        // 旧源多段、新源单条：只有"上"能落到新源那一条上。
        // 旧源"上" 与 新源无后缀 语义相同（无后缀 ≡ 上）；
        // 而"中/下"在新源里没有对应落点（新源没把那天拆开）—— 放弃，交给上层。
        if (targetGroup.size() < 2) {
            int want0 = resolvePart(sourceNames, sourceIndex);
            return want0 == PART_UP ? targetGroup.get(0) : -1;
        }
        if (targetGroup.size() != sourceGroup.size()) {
            // 切分粒度不同（如旧源 3 段、新源 2 段）：后缀身份对不上，拒绝猜测
            return -1;
        }

        // --- 防护：新源同日出现多条无后缀 → 候选择一不可，放弃 ---
        int bareCount = 0;
        for (int i : targetGroup) {
            if (extractPart(targetNames.get(i)) == PART_NONE) {
                bareCount++;
            }
        }
        if (bareCount >= 2) {
            return -1;
        }

        // --- 规则2：求旧源当前集的实际后缀 ---
        int want = resolvePart(sourceNames, sourceIndex);

        // --- 规则1：先找同后缀 ---
        for (int i : targetGroup) {
            if (extractPart(targetNames.get(i)) == want) {
                return i;
            }
        }
        // --- 规则1 后半：找不到同后缀，退而选择无后缀条目 ---
        for (int i : targetGroup) {
            if (extractPart(targetNames.get(i)) == PART_NONE) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 求旧源某条目在其"同日期组"内的<b>实际分集后缀</b>（规则2）。
     *
     * <p><b>为什么需要反推</b>：旧源可能把某一段写成裸日期（不带后缀），
     * 例如 {@code [20260910, 20260910下]}。此时不能笼统假定"无后缀 = 上"——
     * 要结合同日其它条目<b>已经占用</b>的后缀来推断（同一天的分段后缀互不重复）。</p>
     *
     * <p><b>推断规则</b>：</p>
     * <ul>
     *   <li>自身有后缀 → 直接用；</li>
     *   <li>同日共 <b>2</b> 条：另一条是"上" → 本条为<b>下</b>；否则（另一条是中/下）
     *       → 本条为<b>上</b>。现实里两段切分只会是"上/下"，不会出现"上/中"或"中/下"，
     *       因此 2 条场景下无后缀那条必是"上"或"下"两端之一，不会是"中"；</li>
     *   <li>同日 <b>3</b> 条及以上：取已用后缀集合的补集（唯一）；
     *       例如 {@code [无, 中, 下]} → 缺"上" → 本条为"上"。</li>
     * </ul>
     *
     * @param names 旧源剧集名列表
     * @param index 目标条目下标
     * @return 推断出的分集后缀（{@link #PART_UP}/{@link #PART_MIDDLE}/{@link #PART_DOWN}）
     */
    public static int resolvePart(List<String> names, int index) {
        if (names == null || index < 0 || index >= names.size()) {
            return PART_UP;
        }
        int self = extractPart(names.get(index));
        if (self != PART_NONE) {
            return self;
        }
        EpisodeKey key = parse(names.get(index));
        if (key.domain != DOMAIN_DATE) {
            return PART_UP;
        }
        List<Integer> group = sameDayGroup(names, key.ordinal);
        boolean[] used = new boolean[]{false, false, false, false};
        for (int i : group) {
            if (i == index) {
                continue;
            }
            int p = extractPart(names.get(i));
            if (p >= PART_UP && p <= PART_DOWN) {
                used[p] = true;
            }
        }
        if (group.size() == 2) {
            // 两段切分：另一条是"上"→ 本条"下"；否则（中/下）→ 本条"上"
            return used[PART_UP] ? PART_DOWN : PART_UP;
        }
        // 三条及以上：补集唯一
        for (int p = PART_UP; p <= PART_DOWN; p++) {
            if (!used[p]) {
                return p;
            }
        }
        return PART_UP;
    }

    /** 收集与指定日期（ordinal）同日的所有条目下标；不含则返回空列表。 */
    private static List<Integer> sameDayGroup(List<String> names, int ordinal) {
        List<Integer> out = new ArrayList<>();
        if (names == null) {
            return out;
        }
        // ★ 必须排除衍生条目：同一天里正片与衍生混排（如 20260904 有
        //   「二公观演区上」与「上」），把衍生也算进来会让"同日多段对齐"
        //   在衍生条目之间乱配。实测《披荆斩棘2026》：源侧
        //   「第20260904期预热直播」会通过本函数对到目标的
        //   「20260904二公观演区上」—— 两者都是衍生，毫无对应关系。
        java.util.Set<Integer> bareDays = sameDayBareDates(names, null);
        for (int i = 0; i < names.size(); i++) {
            EpisodeKey k = parse(names.get(i));
            if (k.domain != DOMAIN_DATE || k.ordinal != ordinal) {
                continue;
            }
            String n = names.get(i);
            if (isNonMainEntry(n) || !isMainEntry(n, null)) {
                continue;
            }
            int d = dateOf(n);
            if (!bareDays.isEmpty() && d > 0 && bareDays.contains(d) && !isBareDateName(n)) {
                continue;
            }
            out.add(i);
        }
        return out;
    }

    /**
     * 跨域按序对齐：当一侧为日期域、另一侧为期数域时，用"旧源下标 → 新源同下标"定位，
     * 并要求新源列表序号严格单调递增（防止源内顺序错乱导致对齐不可信）。
     *
     * @param sourceIndex    当前集在旧源列表中的下标
     * @param sourceNames    旧源剧集名列表
     * @param targetNames    新源剧集名列表
     * @return 对齐后的新源下标；不具备对齐条件时返回 -1
     */
    public static int alignByOrder(int sourceIndex, List<String> sourceNames, List<String> targetNames) {
        return alignByOrder(sourceIndex, sourceNames, targetNames, true);
    }

    /**
     * 按序对齐（可控制是否允许跨域）。
     *
     * <p><b>为什么需要 {@code allowCrossDomain}</b>：跨域（日期 ↔ 期数）时"同下标即同一期"
     * 只在两源列表<b>构成完全一致</b>时才成立。实际采集源常混入预告/花絮/特别篇，
     * 下标会静默错位。因此默认链路在跨域时<b>不</b>采用按序对齐的猜测结果，
     * 而是交给 {@link EpisodeOnlineResolver} 用站点权威数据换算；按序对齐仅保留
     * 作为同域场景（两源命名方式相同）的兜底。</p>
     *
     * <p><b>同域也要做规模校验</b>：即使两侧命名方式相同，"同下标即同一集"仍要求
     * 两源列表<b>可识别的集条目数一致</b>。反例（真实采集源）：</p>
     * <pre>
     *   旧源 feifan 23 条: [第20260404期 … 第20260508期]
     *   新源 dytt   24 条: [20260401回顾特辑, 20260404上 … 20260503下]
     * </pre>
     * <p>新源在<b>开头混入了一条"回顾特辑"</b>，此后每条都比旧源多偏移一格。
     * 此时按序对齐对下标 12 会给出 {@code 20260419下}，而正确答案是
     * {@code 20260418上} —— 静默错一集。因此条目数不等时直接放弃，
     * 让上层走权威解析，而不是给出一个"看起来很合理"的错答案。</p>
     *
     * <p>比的是"可识别条目数"而非列表长度：新源常混入 {@code 下期预告} 这类
     * 无法识别域名的噪声条目，它们本就不参与集数对应，计入长度会造成无谓误判。</p>
     *
     * @param allowCrossDomain false 表示只允许同域对齐（跨域直接返回 -1）
     */
    public static int alignByOrder(int sourceIndex, List<String> sourceNames, List<String> targetNames,
                                  boolean allowCrossDomain) {
        if (sourceNames == null || targetNames == null || sourceNames.isEmpty() || targetNames.isEmpty()) {
            return -1;
        }
        if (sourceIndex < 0 || sourceIndex >= sourceNames.size()) {
            return -1;
        }
        // ★ 衍生条目之间没有任何对应关系，同下标纯属巧合 —— 必须拒绝。
        //   实测《披荆斩棘2026》：源侧「20260904二公观演区上」（idx25，衍生）
        //   与目标侧「一公挑战赛（下）」（idx25，第2期的衍生）**恰好同下标**，
        //   被"同下标兜底"配成了一对，切到了完全错误的期次。
        //   同域判定对衍生条目不成立：它们只是"排在那个位置的衍生内容"。
        if (isNonMainEntry(sourceNames.get(sourceIndex))) {
            return -1;
        }
        EpisodeKey current = parse(sourceNames.get(sourceIndex));
        EpisodeKey targetProbe = parse(targetNames.get(Math.min(sourceIndex, targetNames.size() - 1)));
        if (current.domain == DOMAIN_UNKNOWN || targetProbe.domain == DOMAIN_UNKNOWN) {
            return -1;
        }
        if (current.domain != targetProbe.domain) {
            // 跨域：按序对齐本身不可能给出可靠答案（两源列表构成未必一致），
            // 只有显式允许时才退回这个猜测。
            if (!allowCrossDomain) {
                return -1;
            }
        }
        // 规模校验：两侧"可识别的集条目数"必须一致，否则"同下标即同一集"的前提不成立。
        // 反例（真实采集源）：旧源 feifan 23 条、新源 dytt 24 条，新源开头多一条
        // "回顾特辑"，此后每条都比旧源偏移一格 —— 按下标对齐会静默错一集。
        //
        // 之所以比"可识别条目数"而不是"列表长度"：新源常混入预告/花絮这类
        // 无法识别域名的噪声条目（"下期预告"→DOMAIN_UNKNOWN），它们本就不参与
        // 集数对应关系，计入长度会造成无谓的误判。
        //
        // 旧源可识别条目为 0（整个列表都无法解析）时不拦——此时没有基准可比，
        // 按下标是唯一可用依据。
        int srcCount = recognizableCount(sourceNames);
        int tgtCount = recognizableCount(targetNames);
        if (srcCount > 0 && srcCount != tgtCount) {
            return -1;
        }
        if (!isMonotonicAscending(targetNames)) {
            // 新源顺序无法确认单调递增，按序对齐不可信
            return -1;
        }
        // 两源期数排列顺序一致时，同下标即为同一期
        return sourceIndex < targetNames.size() ? sourceIndex : -1;
    }

    /**
     * ★ v99-r43：正片序列的【锚前缀校验】—— 判断 {@code srcSeq} 是否为 {@code tgtSeq} 的前缀。
     *
     * <p>锚的取法：能取到日期就用日期（用户口径：{@code 20260808} ≡ {@code 第20260808期} ≡
     * {@code 20260808期}，日期即真值）；取不到日期（期号式列表）用期号。任一侧取不到锚
     * （如纯内容词名）时该条无法比对 ⇒ 整体判不成立（宁可保守）。</p>
     *
     * <p>用途见 {@link #alignByMainFeatureRank} 第 0 层：源列表被站点 limit 截断时，
     * 只有确认"前 pos 条正片确实是同一批"才允许按位置映射。</p>
     */
    private static boolean isAnchorPrefix(List<Integer> srcSeq, List<String> srcNames,
                                          List<Integer> tgtSeq, List<String> tgtNames) {
        for (int k = 0; k < srcSeq.size(); k++) {
            String a = srcNames.get(srcSeq.get(k));
            String b = tgtNames.get(tgtSeq.get(k));
            int aa = anchorOf(a);
            int bb = anchorOf(b);
            if (aa <= 0 || bb <= 0 || aa != bb) {
                return false;
            }
        }
        return true;
    }

    /** 正片序列锚：优先日期，其次期号；都取不到返回 -1。 */
    private static int anchorOf(String name) {
        if (TextUtils.isEmpty(name)) {
            return -1;
        }
        int d = dateOf(name);
        if (d > 0) {
            return d;
        }
        return extractOrdinal(name);
    }

    /**
     * ★ v99-r43：期号式源 → 日期式目标时，「第 1 期」在目标正片簇里的下标（起算锚）。
     *
     * <p><b>为什么需要</b>：簇法旧假设「目标列表第 0 簇 = 第 1 期」。真实采集源常把
     * EP00/试播/先导当作正片排在最前（实测我家那闺女2026：目标侧
     * {@code [20260823EP00上/下, 20260830上/下, 20260906上/下, …]}，
     * 而源侧写的是 {@code 20260830第1期上} / {@code 20260906第2期上}）⇒
     * 直接按 {@code 期号-1} 取簇会整体少一期。</p>
     *
     * <p><b>口径</b>（用户：{@code 20260808} ≡ {@code 第20260808期} ≡ {@code 20260808期}，
     * 日期即真值）：源侧列表里「日期 + 期号」复合名中<b>期号最小的那条，
     * 其日期就是「第 1 期」的真值锚；在目标侧正片簇中定位该日期所在簇即为 rank 0。
     * 源侧没有带日期的期号条目（纯 {@code 第N期} 式源）或目标侧没有该日期 ⇒ 返回 -1（不校准）。</p>
     */
    private static int leadingOrdinalAnchorRank(List<String> sourceNames, List<String> targetNames,
                                                List<List<Integer>> clusters, FeatureLabels labels) {
        if (sourceNames == null || targetNames == null || clusters == null || clusters.isEmpty()) {
            return -1;
        }
        int anchorDate = -1;
        int anchorOrd = Integer.MAX_VALUE;
        for (String n : sourceNames) {
            if (TextUtils.isEmpty(n)) {
                continue;
            }
            EpisodeKey k = parse(n);
            if (k.domain != DOMAIN_ORDINAL || k.ordinal <= 0) {
                continue;                       // 只认「日期 + 期号」复合名
            }
            int d = dateOf(n);
            if (d <= 0) {
                continue;                       // 期号不带日期 ⇒ 没有真值锚
            }
            if (k.ordinal < anchorOrd) {
                anchorOrd = k.ordinal;
                anchorDate = d;
            }
        }
        if (anchorDate <= 0) {
            return -1;
        }
        for (int c = 0; c < clusters.size(); c++) {
            for (int idx : clusters.get(c)) {
                if (dateOf(targetNames.get(idx)) == anchorDate) {
                    return c;
                }
            }
        }
        return -1;
    }

    /** 统计列表中域名可识别（日期域或序号域）的条目数。 */
    private static int recognizableCount(List<String> names) {
        if (names == null) {
            return 0;
        }
        int count = 0;
        for (String name : names) {
            EpisodeKey k = parse(name);
            if (k.domain == DOMAIN_DATE || k.domain == DOMAIN_ORDINAL) {
                count++;
            }
        }
        return count;
    }

    /**
     * 判断是否处于"日期 ↔ 期数"跨域场景——即本地无法仅凭命名确定对应关系、
     * 需要外部信息（离线字典或在线查询）才能换算的情况。
     *
     * <p>这是在线查询的**启用闸门**：只有返回 true 时才值得发起网络请求。</p>
     *
     * <p>判定逻辑（两侧域必须都能识别，且互不相同）：
     * <ul>
     *   <li>当前集是日期域，目标列表"多数"是序号域 → 需要换算（日期→期数）</li>
     *   <li>当前集是序号域，目标列表"多数"是日期域 → 需要换算（期数→日期）</li>
     *   <li>同域（都是日期或都是期数）→ 本地匹配能力内，<b>不</b>触发在线查询</li>
     * </ul>
     * </p>
     *
     * @param currentName 当前在播集名
     * @param targetNames 新源剧集名列表
     * @return true 表示处于跨域场景，本地无法确定对应关系
     */
    public static boolean needsCrossDomainResolve(String currentName, List<String> targetNames) {
        EpisodeKey current = parse(currentName);
        if (targetNames == null || targetNames.size() < 2) {
            return false;
        }
        int dateCount = 0;
        int ordinalCount = 0;
        for (String name : targetNames) {
            EpisodeKey k = parse(name);
            if (k.domain == DOMAIN_DATE) {
                dateCount++;
            } else if (k.domain == DOMAIN_ORDINAL) {
                ordinalCount++;
            }
        }
        int recognized = dateCount + ordinalCount;
        if (recognized == 0) {
            return false;
        }
        // 目标列表的"主导域"：占比更高者
        int targetDomain = dateCount >= ordinalCount ? DOMAIN_DATE : DOMAIN_ORDINAL;
        if (current.domain == DOMAIN_UNKNOWN) {
            // 名字里既没有日期也没有期号 —— 但它可能是<b>靠期标签与另一侧交叉引用</b>的正片。
            // 实测（披荆斩棘2026）：豪华资源把第2期下写成「一公挑战赛（下）」，
            // 该名字自身解析不出任何序号，只有配合同期的「第2期一公挑战赛（上）」
            // 才能认出它属于第 2 期。旧实现在这里直接 return false，把这类条目
            // 挡在跨域对齐之外 —— 用户看这一集切源时集数完全不迁移。
            //
            // 同域匹配对"一侧可识别、一侧不可识别"本就给 0 分（见 score），
            // 所以放行不会引入误匹配；alignByMainFeatureRank 认不出会返回 -1。
            // 后续的直连层对"无日期且无序号"的名字也会立刻返回（前向需日期、
            // 反向需期号），因此放行<b>不会产生额外网络请求</b>。
            return true;
        }
        // 仅当两侧域不同，才是真正的跨域场景
        return current.domain != targetDomain;
    }

    /**
     * 校验列表中所有可识别序号的条目是否严格单调递增（忽略无法识别的条目）。 */
    public static boolean isMonotonicAscending(List<String> names) {
        if (names == null || names.isEmpty()) {
            return false;
        }
        int last = -1;
        int recognized = 0;
        for (String name : names) {
            EpisodeKey key = parse(name);
            if (!key.recognizable()) {
                continue;
            }
            if (recognized > 0 && key.ordinal <= last) {
                return false;
            }
            last = key.ordinal;
            recognized++;
        }
        return recognized >= 2;
    }

    /**
     * 综合定位（切源场景的推荐入口）。优先级从高到低：
     *
     * <ol>
     *   <li><b>同日分段对齐</b>（{@link #alignByGroupPosition}）——
     *       仅当"旧源当前集属于同日期多条目组、且新源同日组条数相同且 ≥2"时适用。
     *       这种情况必须最优先，因为同一天的多个段<b>日期完全相同</b>，
     *       纯名字匹配无法区分它们，也无法处理两源后缀写法不一致；</li>
     *   <li>同域精确匹配（{@link #findIndex}）；</li>
     *   <li>跨域按序对齐（{@link #alignByOrder}）。</li>
     * </ol>
     *
     * <p><b>为什么同日分段对齐要排在名字匹配之前</b>：考虑</p>
     * <pre>
     *   旧源: [20260910上, 20260910中, 20260910下]  当前=20260910中
     *   新源: [20260910上, 20260910  , 20260910下]
     * </pre>
     * <p>新源中间那段没写后缀，{@code score(20260910中, 20260910)} 得 0 分，
     * {@code findIndex} 直接返回 -1（跳过该源）—— 但它其实就是"中"段。
     * 同日分段对齐按后缀身份能找到它。因此只要分段对齐给出<b>可信</b>答案
     * （同日组条数一致、≥2、无多条无后缀歧义），就采用它。</p>
     *
     * <p>当分段对齐不可信时（条数不等、新源无当日条目、当前集不在多段组内、
     * 新源同日出现多条无后缀），才回退到名字匹配 —— 此时名字匹配是唯一可靠依据。</p>
     *
     * @param currentName    当前在播集名
     * @param sourceIndex    当前集在旧源列表中的下标
     * @param sourceNames    旧源剧集名列表
     * @param targetNames    新源剧集名列表
     * @return 新源下标；无法可靠匹配返回 -1
     */
    public static int locate(String currentName, int sourceIndex, List<String> sourceNames, List<String> targetNames) {
        if (targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        if (targetNames.size() == 1) {
            return 0;
        }
        // 1) 同日分段：按后缀身份对齐，优先。典型场景——旧源 [20260910上,中,下]、
        //    新源 [20260910上, 20260910, 20260910下]，两条列表日期完全相同，纯名字无法区分。
        int byPart = alignByGroupPosition(currentName, sourceIndex, sourceNames, targetNames);
        if (byPart >= 0) {
            return byPart;
        }
        // 2) ★ v99-r39：同日期 + 内容残差匹配。
        //   解决「裸日期式 ↔ 包裹日期式」——两侧同处日期域、日期完全相同，却因名字形态
        //   不同（{@code 20260817备战篇} ↔ {@code 第20260817期备战篇}）被下面的 findIndex
        //   判掉。真实样本（5 源 × 65 档综艺）里这一形态占全部「该切没切」的 80%。
        //
        //   排在 findIndex【之前】的原因：它是"同日期 + 分段一致 + 正片/衍生属性一致 +
        //   残差唯一命中"的确定性证据，比 findIndex 的模糊打分更硬。实测放在 findIndex
        //   之后会被模糊匹配抢先命中错误项（{@code 20260816舞台纯享版} 被模糊到
        //   {@code 第20260816期下}，而确定性答案是 {@code 第20260816期舞台纯享}）。
        int byResidue = alignByDateResidue(currentName, targetNames);
        if (byResidue >= 0) {
            return byResidue;
        }
        // 3) 名字可可靠区分时，用名字匹配
        //   ★ v99-r35：这里【不】做衍生纠正 —— 实测在 locate 层加纠正会让
        //   集对齐矩阵从 727 掉到 707（误伤 20 项）。纠正统一放在调用方
        //   DetailActivity / PlayFragment 的 findMatchingEpisodeIndex 末尾，
        //   那里是最终收口，只影响"真的落了衍生条目"的那一次切源。
        int exact = findIndex(currentName, targetNames);
        if (exact >= 0) {
            return exact;
        }
        // 4) 跨域（日期 ↔ 期数）兜底
        return alignByOrder(sourceIndex, sourceNames, targetNames);
    }

    /**
     * ★ v99-r39：同日期 + 内容残差匹配。
     *
     * <p><b>要解决的问题</b>：{@code 20260817备战篇}（裸日期）与
     * {@code 第20260817期备战篇}（包裹日期）指向同一集，日期都是 20260817、
     * 内容词都是「备战篇」，但字符串形态差太多，{@link #findIndex} 的模糊打分
     * 给不出分，{@link #alignByGroupPosition} 又因为「目标同日组全是无后缀」
     * 被 {@code bareCount >= 2} 的防护挡掉 —— 于是只能退化到按位置硬猜，整体偏移。</p>
     *
     * <p><b>做法</b>：两侧各剥掉「日期 / 第…期包裹 / 第N期 / 尾部分段 / 标点空白」，
     * 剩下<b>内容残差</b>；在同一日期的候选组内比较残差，<b>唯一命中</b>才采纳。</p>
     *
     * <p><b>三道安全门</b>（任一条不满足就不切，宁可不切也不猜）：</p>
     * <ul>
     *   <li>分段必须一致（{@code 上/中/下}）—— 同日常有多条，分段是唯一硬判据；</li>
     *   <li>正片/衍生属性必须一致 —— 防止正片切到「观演区 / 预热直播」那类衍生上；</li>
     *   <li><b>候选必须唯一</b> —— 出现 2 个以上同等候选就放弃（切错用户毫无察觉）。</li>
     * </ul>
     *
     * @param currentName 当前在播集名（旧源）
     * @param targetNames 新源完整集名列表
     * @return 新源下标；不具备条件或候选不唯一返回 -1
     */
    public static int alignByDateResidue(String currentName, List<String> targetNames) {
        if (TextUtils.isEmpty(currentName) || targetNames == null || targetNames.isEmpty()) {
            return -1;
        }
        int curDate = dateOf(currentName);
        if (curDate <= 0) {
            return -1;                              // 当前集没有日期 ⇒ 无从按日期对齐
        }
        int curPart = extractPart(currentName);
        String curRes = dateResidue(currentName);
        boolean curNonMain = isNonMainEntry(currentName);

        int exact = -1, exactCount = 0;             // 残差完全一致
        int sub = -1, subCount = 0;                 // 残差互为子串（一方是另一方的标题变体）
        // ★ v99-r43：同名多线路列表（MacCMS 的 `liangzi$$$lzm3u8` 会被解析成两个 flag、
        //   而 detailFallback 探测可能把两份同名列表拼在一起，实测 now=98 = 49×2）
        //   会让上面四个"唯一性"判据全部翻倍失效 —— 同一集名出现两次即 count=2。
        //   计数一律按**去重后的集名集合**统计，命中的索引仍取第一次出现的真实下标。
        java.util.Set<String> seenExact = new java.util.HashSet<>();
        java.util.Set<String> seenSub = new java.util.HashSet<>();
        for (int i = 0; i < targetNames.size(); i++) {
            String n = targetNames.get(i);
            if (TextUtils.isEmpty(n)) {
                continue;
            }
            if (dateOf(n) != curDate) {
                continue;                           // 不在同一天 ⇒ 不是候选
            }
            if (extractPart(n) != curPart) {
                continue;                           // 分段不同 ⇒ 不是同一集
            }
            if (isNonMainEntry(n) != curNonMain) {
                continue;                           // 正片/衍生属性不同 ⇒ 不是同一类内容
            }
            String res = dateResidue(n);
            if (res.equals(curRes)) {
                if (seenExact.add(n)) {
                    exact = i;
                    exactCount++;
                }
            } else if (res.length() >= 2 && curRes.length() >= 2
                    && (res.contains(curRes) || curRes.contains(res))) {
                if (seenSub.add(n)) {
                    sub = i;
                    subCount++;
                }
            }
        }
        // 只在唯一命中时采纳
        if (exactCount == 1) {
            return exact;
        }
        if (subCount == 1) {
            return sub;
        }
        // ★ v99-r42 兜底：残差判据在「不标内容的源」上必然失效。
        //
        //   真实源里有大量「只给日期、不写内容」的列表：{@code 第20260902期}、
        //   {@code 第20260830期下}；对端却写了 {@code 第20260902期盲盒放送}。
        //   两侧残差一个空一个非空 ⇒ 上面的 exact/sub 两档都不命中 ⇒ 整条链只能退化到
        //   按位置硬猜（系统性偏一期）。而「同一天目标源只有一条（或同分段只有一条）」
        //   是确定性证据：那天它就只发了这一集，不可能是别的。
        //
        //   ★ 仍然守「宁可不切、不可切错」：只在这两种唯一性成立时才采纳；
        //     同日多条且分段也多条 ⇒ 一律返回 -1。
        int onlyByDate = -1, onlyByDateCount = 0;   // 目标里该日期只有一条（分段相容即可）
        int onlyByPart = -1, onlyByPartCount = 0;   // 目标里该 (日期,分段) 只有一条
        java.util.Set<String> seenDay = new java.util.HashSet<>();
        java.util.Set<String> seenDayPart = new java.util.HashSet<>();
        for (int i = 0; i < targetNames.size(); i++) {
            String n = targetNames.get(i);
            if (TextUtils.isEmpty(n) || dateOf(n) != curDate) {
                continue;
            }
            if (normalizePart(extractPart(n)) == normalizePart(curPart)) {
                if (seenDay.add(n)) {
                    onlyByDate = i;
                    onlyByDateCount++;
                }
            }
            if (extractPart(n) == curPart) {
                if (seenDayPart.add(n)) {
                    onlyByPart = i;
                    onlyByPartCount++;
                }
            }
        }
        if (onlyByDateCount == 1) {
            return onlyByDate;                      // 那天目标源只有这一条 ⇒ 就是它
        }
        // 同日多条但分段唯一：只在「至少一侧没写内容」时才敢采纳 ——
        // 两侧都写了却不一致（{@code 看片会直播} vs {@code 特别企划}）说明内容真不同。
        if (onlyByPartCount == 1
                && (curRes.isEmpty() || dateResidue(targetNames.get(onlyByPart)).isEmpty())) {
            return onlyByPart;
        }
        return -1;
    }

    /**
     * 剥掉「日期 / 第…期包裹 / 第N期 / 尾部分段 / 标点空白」后剩下的<b>内容残差</b>。
     *
     * <p>{@code 第20260817期备战篇} 与 {@code 20260817备战篇} 都归一为 {@code 备战篇}；
     * {@code 第20260911期上} 与 {@code 20260911上} 都归一为空串（只剩分段）。</p>
     */
    private static String dateResidue(String name) {
        if (TextUtils.isEmpty(name)) {
            return "";
        }
        String s = WRAPPED_DATE.matcher(name).replaceAll(" ");
        s = DATE_COMPACT.matcher(s).replaceAll(" ");
        s = ORDINAL_ARABIC.matcher(s).replaceAll(" ");
        s = SEASON_TAG.matcher(s).replaceAll(" ");  // ★ r42：「第7季…」的季号不算内容词
        s = s.replaceAll("[上中下]\\s*$", " ");      // 只剥尾部的分段标记
        s = s.replaceAll("[\\s\\p{Punct}：（）()\\[\\]【】《》·、，。！？!?,.~“”\"'’‘:]+", "");
        // ★ v99-r42：残差只剩一个分段字 ⇒ 视为「没写内容」。
        //   {@code 20260830(第1期上)} 剥掉日期与「第1期」后括号里只剩「上」，
        //   而 {@code 20260830第1期上} 的「上」已被尾部分段规则剥掉 ⇒ 残差空串。
        //   两者是同一集，却因为一个「上」一个空串被残差判据挡掉（真实样本 8 条）。
        if (s.length() == 1 && "上中下一二三".indexOf(s.charAt(0)) >= 0) {
            return "";
        }
        return s;
    }

    /**
     * ★ v99-r35：公开的「非正片（衍生栏目）」判定。
     *
     * <p>给 DetailActivity / PlayFragment 在落点纠偏时用 —— 内部 {@code isNonMainEntry}
     * 是 private，这里只暴露一个只读判定，不改它的语义。</p>
     */
    public static boolean isNonMainEntryName(String name) {
        return name != null && name.length() > 0 && isNonMainEntry(name);
    }

    /**
     * ★ v99-r42：落点是不是「同日期确定性命中」。
     *
     * <p><b>为什么需要它</b>：真实源里有大量「只给日期、不写内容」的列表
     * （{@code 第20260831期}、{@code 第20260902期}），对端却写了内容
     * （{@code 第20260831期加更版}）。此时落点会被 {@link #isNonMainEntry} 判成
     * 「衍生」，而上层的"落衍生就纠正到正片"逻辑找不到同期号正片 ⇒ 直接放弃（-1）。
     * 放弃后上层退回【按原下标就近落地】，那才是真的切错集。</p>
     *
     * <p>同日期 + 目标源该日期只有这一条 = 确定性证据：那天它就只发了这一集。
     * 这种落点不该再被"正片/衍生"的属性判据推翻。</p>
     *
     * @param currentName 当前在播集名（旧源）
     * @param matchedName 落点集名（新源）
     * @param targetNames 新源完整集名列表
     * @return true 表示两侧同日期、且该日期（含分段）在新源里唯一
     */
    public static boolean isDateCertainLanding(String currentName, String matchedName,
                                               List<String> targetNames) {
        if (TextUtils.isEmpty(currentName) || TextUtils.isEmpty(matchedName) || targetNames == null) {
            return false;
        }
        int date = dateOf(currentName);
        if (date <= 0 || dateOf(matchedName) != date) {
            return false;
        }
        int part = extractPart(currentName);
        int exact = 0;      // 分段完全一致
        int compat = 0;     // 分段语义相容（无后缀 ≡ 上）
        for (String n : targetNames) {
            if (TextUtils.isEmpty(n) || dateOf(n) != date) {
                continue;
            }
            if (extractPart(n) == part) {
                exact++;
            }
            if (normalizePart(extractPart(n)) == normalizePart(part)) {
                compat++;
            }
            if (exact > 1 && compat > 1) {
                return false;                   // 同一天多条 ⇒ 日期不足以定案
            }
        }
        return exact == 1 || compat == 1;
    }

    /**
     * ★ v99-r35：模糊匹配落在衍生条目上时，改取「同期号的正片」。
     *
     * <p>优先「期号 + 分段」都一致的正片；没有则退到「同期号任意分段」的正片。</p>
     *
     * @return 正片下标；<b>找不到返回 -1（不落）</b>——
     *         保持原集不动，用户能立刻发现；静默切到预热直播/观演区那类衍生条目则完全察觉不到。
     */
    public static int findMainCounterpart(String currentName, List<String> targetNames) {
        if (currentName == null || targetNames == null) {
            return -1;
        }
        int curOrd = extractOrdinal(currentName);
        if (curOrd <= 0) {
            return -1;
        }
        int curPart = extractPart(currentName);
        int anyPart = -1;
        for (int i = 0; i < targetNames.size(); i++) {
            String n = targetNames.get(i);
            if (n == null || n.length() == 0) {
                continue;
            }
            if (isNonMainEntry(n)) {
                continue;                       // 衍生条目一律跳过
            }
            if (extractOrdinal(n) != curOrd) {
                continue;                       // 期号不同 ⇒ 不是同一期
            }
            if (extractPart(n) == curPart) {
                return i;                       // 期号 + 分段都一致 ⇒ 最佳
            }
            if (anyPart < 0) {
                anyPart = i;                    // 同期间、分段不同 ⇒ 次优
            }
        }
        return anyPart;
    }

    /**
     * ★ r115：当前是「纯期号正片」（如 第4期，无日期）时，在目标列表里找写成
     * 「日期(第N期)」的<b>同期正片</b>（如 {@code 20260612(第4期)} / {@code 20260612第4期}）。
     *
     * <p>为什么需要：{@link #parse} 会先去掉括号，{@code 20260612(第4期)} 只剩日期域
     * {@code 20260612}，与 {@code 第4期} 跨域 ⇒ {@link #score} 恒为 0；而同期号的衍生条
     * （{@code 直拍REACTION第4期}）虽也叫「第4期」，却<b>没有 8 位日期</b>、且属衍生
     * ⇒ 会被 {@code findIndex} 先到先得抢走（真机：歌手2026 切源把「第4期」错落到
     * {@code 直拍REACTION第4期}，应落 {@code 20260612(第4期)} 正片）。</p>
     *
     * <p>这里直接按「原名里 日期 + 第ord期」的结构精确找正片，天然排除无日期的衍生条。
     * 门控：只认同时带 8 位日期与「第ord期」、且不命中非正片词表、分段一致（无分段视作一致）的条目。</p>
     *
     * @param ordinal     当前期号（&gt;0）
     * @param part        当前分段（PART_NONE/上/中/下），需与目标一致
     * @param targetNames 目标源完整集名列表
     * @return 命中的下标；找不到返回 -1
     */
    public static int findDatePeriodMain(int ordinal, int part, java.util.List<String> targetNames) {
        if (targetNames == null || ordinal <= 0) {
            return -1;
        }
        final int wantPart = normalizePart(part);
        for (int i = 0; i < targetNames.size(); i++) {
            String n = targetNames.get(i);
            if (TextUtils.isEmpty(n)) {
                continue;
            }
            Matcher m = DATE_THEN_ORD.matcher(n);
            if (m.find() && parseIntSafe(m.group(1)) == ordinal) {
                if (isNonMainFeature(n)) {
                    continue;
                }
                if (normalizePart(extractPart(n)) != wantPart) {
                    continue;
                }
                return i;
            }
        }
        return -1;
    }

    /** 把剧集名列表转为纯名称列表，便于调用方复用 locate/alignByOrder。 */
    public static List<String> names(java.util.Collection<VodSeriesName> series) {
        List<String> list = new ArrayList<>();
        if (series == null) {
            return list;
        }
        for (VodSeriesName s : series) {
            list.add(s == null || s.getName() == null ? "" : s.getName());
        }
        return list;
    }

    /** 让调用方（VodSeries 等）无需为转换额外写循环。 */
    public interface VodSeriesName {
        String getName();
    }

    /**
     * 从字符串中识别「6 位 YYMMDD」紧凑日期并换算为 YYYYMMDD 整数；无则 -1。
     *
     * <p>世纪推断（用户口径）：{@code YY<=40 → 20YY，其余 → 19YY}。
     * 仅当匹配到的 6 位数字<b>紧随 期/集/话</b>，或<b>全名去非数字后恰为这 6 位</b>时
     * 才采纳为日期，降低误判（编号/分辨率等任意 6 位数字）。</p>
     */
    /**
     * ★ r164：解析 {@link #EP_PREFIXED_DATE} 命中的 {@code E{序号}.{日期}} 里的日期，返回 YYYYMMDD；无则 -1。
     * 6 位按 YYMMDD（世纪：YY≤40→20YY，其余 19YY），8 位按 YYYYMMDD；月/日非法则跳过。
     */
    private static int epPrefixedDateOf(String s) {
        if (TextUtils.isEmpty(s)) {
            return -1;
        }
        Matcher m = EP_PREFIXED_DATE.matcher(s);
        while (m.find()) {
            String g = m.group(1);
            int year;
            int month;
            int day;
            if (g.length() == 8) {
                year = parseIntSafe(g.substring(0, 4));
                month = parseIntSafe(g.substring(4, 6));
                day = parseIntSafe(g.substring(6, 8));
            } else if (g.length() == 6) {
                int yy = parseIntSafe(g.substring(0, 2));
                if (yy < 0) {
                    continue;
                }
                year = yy <= 40 ? 2000 + yy : 1900 + yy;
                month = parseIntSafe(g.substring(2, 4));
                day = parseIntSafe(g.substring(4, 6));
            } else {
                continue;
            }
            if (year > 0 && month >= 1 && month <= 12 && day >= 1 && day <= 31) {
                return year * 10000 + month * 100 + day;
            }
        }
        return -1;
    }

    private static int sixDigitDateOrdinal(String s) {
        if (TextUtils.isEmpty(s)) {
            return -1;
        }
        Matcher m = SIX_DIGIT_DATE.matcher(s);
        String digitsOnly = s.replaceAll("\\D+", "");
        boolean wholeNumber = digitsOnly.length() == 6;
        while (m.find()) {
            String tail = s.substring(m.end());
            boolean suffix = tail.matches("^\\s*[期集话話].*");
            if (!suffix && !wholeNumber) {
                continue;
            }
            int yy = parseIntSafe(m.group(1));
            if (yy < 0) {
                continue;
            }
            int year = yy <= 40 ? 2000 + yy : 1900 + yy;
            return buildDateOrdinal(String.valueOf(year), m.group(2), m.group(3));
        }
        return -1;
    }

    private static int buildDateOrdinal(String y, String m, String d) {
        try {
            int year = Integer.parseInt(y);
            int month = Integer.parseInt(m);
            int day = Integer.parseInt(d);
            return year * 10000 + month * 100 + day;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * 简易中文数字转阿拉伯数字，覆盖"一"~"九十九"及"一百"以内常见写法：
     * 八→8、十八→18、二十→20、二十一→21、一百→100。
     */
    static int chineseToNumber(String cn) {
        if (TextUtils.isEmpty(cn)) {
            return -1;
        }
        final String digits = "零一二三四五六七八九";
        int total = 0;   // 已结算部分
        int number = 0;  // 当前数字
        for (int i = 0; i < cn.length(); i++) {
            char c = cn.charAt(i);
            int digit = digits.indexOf(c);
            if (digit >= 0) {
                number = digit;
            } else if (c == '十') {
                total += (number == 0 ? 1 : number) * 10;
                number = 0;
            } else if (c == '百') {
                total += (number == 0 ? 1 : number) * 100;
                number = 0;
            } else {
                return -1;
            }
        }
        total += number;
        return total > 0 ? total : -1;
    }
}
