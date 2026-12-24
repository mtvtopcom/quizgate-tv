package app.quizgate.tv;

/**
 * 答题规则内核：纯 Java，不依赖 Android，可在桌面 javac 下单测。
 *
 * <p>首页的四种模式只是「配置模板」：
 * <pre>
 *   答题延时 = 即时续时 + 单题门槛
 *   连对答题 = 即时续时 + 固定连对 N 题
 *   答题解锁 = 即时续时 + 阶梯（首题数 / 之后增量）
 *   答题积累 = 时间银行 + 单题门槛（攒够最低时长才放行）
 * </pre>
 * 底层只有两个正交维度：时间产出方式 × 门槛策略。
 */
public final class GateRules {
    private GateRules() {}

    public static final int MODE_DELAY = 0, MODE_STREAK = 1, MODE_UNLOCK = 2, MODE_BANK = 3;

    /**
     * 「答题关」不是第五种规则，而是「不出题」这个状态本身（Prefs.quizOn == false）。
     * 只在 UI 层用这个值表示，绝不写进 Prefs.mode（那里保持 0..3），
     * 这样家长切回来时还是上次那种方式，不用另存字段。
     */
    public static final int MODE_OFF = -1;

    /** 时间产出：答对立即续一段观看时长 / 答对攒进余额。 */
    public static final int PAYOUT_IMMEDIATE = 0, PAYOUT_BANK = 1;

    /** 门槛策略：单题 / 连对固定 N / 阶梯首 M 后 +K。 */
    public static final int TH_SINGLE = 0, TH_FIXED = 1, TH_LADDER = 2;

    /**
     * 答题积累的余额上限（分钟）。攒到这里就停止累加：
     * 一是防止一口气答几十题攒出一整天，二是防止 balanceMs 被无限撑大。
     */
    public static final int BANK_MAX_MIN = 120;

    public static int payout(int mode) {
        return mode == MODE_BANK ? PAYOUT_BANK : PAYOUT_IMMEDIATE;
    }

    public static int threshold(int mode) {
        switch (mode) {
            case MODE_STREAK: return TH_FIXED;
            case MODE_UNLOCK: return TH_LADDER;
            default: return TH_SINGLE;
        }
    }

    public static String modeName(int mode) {
        switch (mode) {
            case MODE_STREAK: return "连对答题";
            case MODE_UNLOCK: return "答题解锁";
            case MODE_BANK: return "答题积累";
            case MODE_OFF: return "答题关";
            default: return "答题延时";
        }
    }

    /** 首页按钮只放得下短名（一行三颗按钮，1080p 视口只有 960dp 宽）。 */
    public static String shortName(int mode) {
        switch (mode) {
            case MODE_STREAK: return "连对";
            case MODE_UNLOCK: return "解锁";
            case MODE_BANK: return "积累";
            case MODE_OFF: return "关";
            default: return "延时";
        }
    }

    // ---------- 答题方式页的「按需显示」判定 ----------
    // 放在规则层而不是 MainActivity 里堆 if：以后加方式只要改这里。

    /** 是否用「本次时长」起手（时间银行按余额起手，不用它）。 */
    public static boolean usesDuration(int mode) {
        return mode != MODE_OFF && payout(mode) == PAYOUT_IMMEDIATE;
    }

    /** 答对后是否立即续一段时长（只有即时产出用「答对延长」）。 */
    public static boolean usesExtend(int mode) {
        return usesDuration(mode);
    }

    public static boolean usesFixedNeed(int mode) { return mode == MODE_STREAK; }

    public static boolean usesLadder(int mode) { return mode == MODE_UNLOCK; }

    public static boolean usesBankParams(int mode) { return mode == MODE_BANK; }

    /**
     * 本轮需要连对多少题。阶梯模式按「当天已经成功解锁过几次」取值：
     * 第一次用 firstNeed，之后每次都用 stepAdd（不是累加成 7、9、11）。
     */
    public static int needed(int mode, int fixedNeed, int firstNeed, int stepAdd, int unlockToday) {
        switch (threshold(mode)) {
            case TH_FIXED: return clamp(fixedNeed, 1, 10);
            case TH_LADDER: return unlockToday <= 0 ? clamp(firstNeed, 1, 20) : clamp(stepAdd, 1, 10);
            default: return 1;
        }
    }

    /** 当日第 n 次答错的冷却时长。n &lt;= 0 返回 0。 */
    public static long cooldownMs(int n) {
        if (n <= 0) return 0L;
        if (n == 1) return 5_000L;
        if (n == 2) return 10_000L;
        if (n == 3) return 20_000L;
        return 30_000L;
    }

    /**
     * 答错是否进入冷却，走 5/10/20/30 秒阶梯。
     * <p>延时 / 连对 / 解锁三种答错都罚等：延时的门槛虽是单题（答对 1 题就放行），
     * 但答错仍要等，避免孩子连蒙直到蒙对。**答题积累不冷却**——它答错走的是扣积分，
     * 再叠一层罚等等于双重惩罚，且那里罚等的落盘字段与上面积分规则共用。
     */
    public static boolean cooldownApplies(int mode) {
        return mode == MODE_DELAY || mode == MODE_STREAK || mode == MODE_UNLOCK;
    }

    /**
     * 是否处于「看电视时间」内。start == end 视为全天；start &gt; end 表示跨午夜。
     * minuteOfDay 取 0..1439（本地墙上时钟）。
     */
    public static boolean inWindow(int minuteOfDay, int start, int end) {
        start = clamp(start, 0, 1440);
        end = clamp(end, 0, 1440);
        if (start == end) return true;
        if (start < end) return minuteOfDay >= start && minuteOfDay < end;
        return minuteOfDay >= start || minuteOfDay < end;
    }

    /**
     * 距离下一次「到看电视时间」还有多少秒（0..86400）。
     * <p>时间窗内或全天返回 0；窗外返回到 start 的距离，跨午夜窗口也适用。
     * 例如 9:40:00、窗口 9:50–24:00 → 600；23:30、窗口 22:00–04:00 → 0（窗内）；
     * 12:00、窗口 22:00–04:00 → 36000。首页用它显示「还有多久能看电视」。
     * <p>按秒算是因为首页大字是逐秒刷新的倒计时：只到分钟会出现「5:00」实际只剩
     * 4 分 30 秒的偏差，家长会以为时间没算对。
     */
    public static int secondsUntilWindow(int secondOfDay, int start, int end) {
        start = clamp(start, 0, 1440);
        end = clamp(end, 0, 1440);
        if (start == end || inWindow(secondOfDay / 60, start, end)) return 0;
        int diff = start * 60 - secondOfDay;
        return diff <= 0 ? diff + 86400 : diff;
    }

    /**
     * 逻辑日 key。resetMode=false 表示「跨天重置」（0 点直接翻页），
     * true 表示「固定时刻重置」：当天 resetAtMin 之前仍算前一天。
     */
    public static String logicalDay(String todayKey, String yesterdayKey, int minuteOfDay,
                                    boolean fixedMoment, int resetAtMin) {
        if (!fixedMoment) return todayKey;
        return minuteOfDay < clamp(resetAtMin, 0, 1439) ? yesterdayKey : todayKey;
    }

    /** 答对后是否放行观看。时间银行看余额门槛，其余看连对门槛。 */
    public static boolean unlocked(int mode, long balanceMs, long minBalanceMs,
                                   int streak, int need) {
        if (payout(mode) == PAYOUT_BANK) return balanceMs >= Math.max(0L, minBalanceMs);
        return streak >= need;
    }

    /**
     * 答题加时间 / 答题减时间（1.7.1）：按秒加减积分，结果永不为负。
     * <p>故意放在规则层而不是塞进 GateService：扣分封底、秒→毫秒换算这些边界
     * 可以在桌面 JVM 单测里覆盖，不用为了验一道算术题去装真机。
     */
    public static long addSec(long balanceMs, int sec) {
        return Math.max(0L, balanceMs + Math.max(0, sec) * 1000L);
    }

    /** 答错扣分：扣到 0 为止，不产生负余额。 */
    public static long subSec(long balanceMs, int sec) {
        return Math.max(0L, balanceMs - Math.max(0, sec) * 1000L);
    }

    /** 上限钳制：答题加时间的积分池封顶。 */
    public static long capBank(long balanceMs) {
        return Math.min(BANK_MAX_MIN * 60_000L, Math.max(0L, balanceMs));
    }

    /** 秒数文案：30 秒 / 1 分 30 秒 / 5 分钟。 */
    public static String secText(int sec) {
        if (sec <= 0) return "0 秒";
        if (sec < 60) return sec + " 秒";
        int m = sec / 60, s = sec % 60;
        return s == 0 ? m + " 分钟" : m + " 分 " + s + " 秒";
    }

    /** 进度文案，遮罩顶部一行直接显示。 */
    public static String progressText(int mode, int streak, int need,
                                      long balanceMs, long minBalanceMs) {
        if (payout(mode) == PAYOUT_BANK) {
            long bal = Math.max(0L, balanceMs), min = Math.max(0L, minBalanceMs);
            // 1.7.1 起积分可精确到秒：30 秒时不能显示成「已攒 0 / 1 分钟」（看着像没加上）。
            // 整分钟才用「x / y 分钟」，带秒就统一用 m:ss。
            if (bal % 60_000L == 0L && min % 60_000L == 0L) {
                return "已攒 " + bal / 60_000L + " / " + min / 60_000L + " 分钟";
            }
            return "已攒 " + mss(bal) + " / " + mss(min);
        }
        if (threshold(mode) == TH_SINGLE) return "答对 1 题即可观看";
        return "已连对 " + Math.min(streak, need) + " / " + need + " 题";
    }

    /** 毫秒 → m:ss（向上取整到秒，30 秒不会显示成 0:29）。纯字符串拼装，不依赖 Android。 */
    static String mss(long ms) {
        long s = Math.max(0L, (ms + 999L) / 1000L);
        long m = s / 60, r = s % 60;
        return m + ":" + (r < 10 ? "0" : "") + r;
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
