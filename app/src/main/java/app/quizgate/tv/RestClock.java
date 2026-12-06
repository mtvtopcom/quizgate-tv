package app.quizgate.tv;

/**
 * 休息时钟的纯逻辑（不依赖 Android，方便 JVM 单测）。
 *
 * <p>规则只有两条：
 * <ol>
 *   <li>休息以「绝对截止时刻」为准，关机/待机期间时间照走；</li>
 *   <li>没有 RTC 电池的电视开机后系统时间可能先回到过去，这时不能把剩余时间越算越长，
 *       检测到 now 早于开始时刻就按「已结束」处理。</li>
 * </ol>
 */
public final class RestClock {
    private RestClock() {}

    /**
     * @param now        当前墙上时钟
     * @param until      休息截止时刻；0 表示没记录
     * @param startedAt  本轮休息开始时刻；0 表示老数据
     * @param durationMs 本轮休息总时长
     */
    public static long left(long now, long until, long startedAt, long durationMs) {
        if (until > 0L) {
            if (startedAt > 0L && now < startedAt) return 0L;
            return Math.max(0L, until - now);
        }
        if (startedAt > 0L) return Math.max(0L, startedAt + durationMs - now);
        return 0L;
    }

    /**
     * 结算一段「熄屏/待机」：亮屏时用熄屏那一刻的剩余减去实际经过的时间。
     *
     * @param now       亮屏时刻
     * @param markAt    熄屏时刻
     * @param leftAtOff 熄屏那一刻还剩多少
     * @return 新的休息截止时刻
     */
    public static long settle(long now, long markAt, long leftAtOff) {
        if (markAt <= 0L || leftAtOff <= 0L) return now;
        long elapsed = now - markAt;
        if (elapsed < 0L) return now + leftAtOff;      // 时钟回拨：保持原剩余，不反向延长
        if (elapsed < leftAtOff) return now + (leftAtOff - elapsed);
        return now;
    }
}
