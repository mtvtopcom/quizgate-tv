package app.quizgate.tv;

/**
 * 规则内核单测：纯 Java，不依赖 Android。
 *
 * <p>运行（先 ./build.sh release 拿到 build/classes）：
 * <pre>
 * javac --release 11 -cp "$ANDROID_HOME/platforms/android-35/android.jar:build/classes" \
 *       -d build/grtest tools/GateRulesTest.java
 * java -cp "build/classes:build/grtest" app.quizgate.tv.GateRulesTest
 * </pre>
 */
public final class GateRulesTest {
    private static int passed = 0, failed = 0;

    private static void eq(String name, long expect, long actual) {
        if (expect == actual) { passed++; }
        else { failed++; System.out.println("FAIL " + name + ": expect=" + expect + " actual=" + actual); }
    }

    private static void yes(String name, boolean v) { eq(name, 1L, v ? 1L : 0L); }

    private static void strEq(String name, String expect, String actual) {
        if (expect.equals(actual)) { passed++; }
        else { failed++; System.out.println("FAIL " + name + ": expect=" + expect + " actual=" + actual); }
    }

    public static void main(String[] args) {
        // 休息时钟：关机/待机按墙上时间走；时钟回拨不把剩余越算越长
        eq("rest left normal", 60000L, RestClock.left(1000L, 61000L, 0L, 60000L));
        eq("rest left done", 0L, RestClock.left(61000L, 61000L, 1000L, 60000L));
        eq("rest left clock back", 0L, RestClock.left(500L, 61000L, 1000L, 60000L));
        eq("rest left fallback", 30000L, RestClock.left(31000L, 0L, 1000L, 60000L));
        eq("rest settle partial", 70000L, RestClock.settle(40000L, 10000L, 60000L));
        eq("rest settle done", 70000L, RestClock.settle(70000L, 10000L, 60000L));
        eq("rest settle clock back", 65000L, RestClock.settle(5000L, 10000L, 60000L));

        // 判对：选项文本相同也算对（题库里 675 道题的两个选项只差大小写）
        QuizBank.Q twin = new QuizBank.Q();
        twin.options = new String[]{"ri", "r", "l", "r"};
        twin.answer = 1;
        yes("correct same index", QuizBank.isCorrect(twin, 1));
        yes("correct twin option", QuizBank.isCorrect(twin, 3));
        yes("wrong option", !QuizBank.isCorrect(twin, 0));
        QuizBank.Q spaced = new QuizBank.Q();
        spaced.options = new String[]{"A ", "a", "c", "d"};
        spaced.answer = 0;
        yes("correct ignore case and spaces", QuizBank.isCorrect(spaced, 1));
        yes("correct null safe", !QuizBank.isCorrect(null, 0));

        eq("delay payout", GateRules.PAYOUT_IMMEDIATE, GateRules.payout(GateRules.MODE_DELAY));
        eq("bank payout", GateRules.PAYOUT_BANK, GateRules.payout(GateRules.MODE_BANK));
        eq("delay threshold", GateRules.TH_SINGLE, GateRules.threshold(GateRules.MODE_DELAY));
        eq("streak threshold", GateRules.TH_FIXED, GateRules.threshold(GateRules.MODE_STREAK));
        eq("unlock threshold", GateRules.TH_LADDER, GateRules.threshold(GateRules.MODE_UNLOCK));

        eq("single need", 1, GateRules.needed(GateRules.MODE_DELAY, 2, 5, 2, 0));
        eq("fixed need", 2, GateRules.needed(GateRules.MODE_STREAK, 2, 5, 2, 0));
        eq("fixed need clamp low", 1, GateRules.needed(GateRules.MODE_STREAK, 0, 5, 2, 0));
        eq("fixed need clamp high", 10, GateRules.needed(GateRules.MODE_STREAK, 99, 5, 2, 0));
        eq("ladder first", 5, GateRules.needed(GateRules.MODE_UNLOCK, 2, 5, 2, 0));
        eq("ladder second", 2, GateRules.needed(GateRules.MODE_UNLOCK, 2, 5, 2, 1));
        eq("ladder tenth", 2, GateRules.needed(GateRules.MODE_UNLOCK, 2, 5, 2, 9));

        eq("cooldown 0", 0L, GateRules.cooldownMs(0));
        eq("cooldown 1", 5000L, GateRules.cooldownMs(1));
        eq("cooldown 2", 10000L, GateRules.cooldownMs(2));
        eq("cooldown 3", 20000L, GateRules.cooldownMs(3));
        eq("cooldown 4", 30000L, GateRules.cooldownMs(4));
        eq("cooldown 9", 30000L, GateRules.cooldownMs(9));
        yes("cooldown on delay", GateRules.cooldownApplies(GateRules.MODE_DELAY));
        yes("cooldown on streak", GateRules.cooldownApplies(GateRules.MODE_STREAK));
        yes("cooldown on unlock", GateRules.cooldownApplies(GateRules.MODE_UNLOCK));
        yes("no cooldown on bank (deducts balance instead)",
                !GateRules.cooldownApplies(GateRules.MODE_BANK));
        yes("no cooldown on off", !GateRules.cooldownApplies(GateRules.MODE_OFF));

        yes("window full day", GateRules.inWindow(0, 0, 1440));
        yes("window start", GateRules.inWindow(1080, 1080, 1260));
        yes("window end excluded", !GateRules.inWindow(1260, 1080, 1260));
        yes("window before", !GateRules.inWindow(600, 1080, 1260));
        yes("window overnight evening", GateRules.inWindow(1380, 1320, 240));
        yes("window overnight morning", GateRules.inWindow(120, 1320, 240));
        yes("window overnight middle", !GateRules.inWindow(720, 1320, 240));

        eq("wait full day", 0L, GateRules.secondsUntilWindow(36000, 0, 1440));
        eq("wait inside window", 0L, GateRules.secondsUntilWindow(64860, 1080, 1260));
        eq("wait before window", 600L, GateRules.secondsUntilWindow(34800, 590, 1440));
        eq("wait seconds precision", 30L, GateRules.secondsUntilWindow(35370, 590, 1440));
        eq("wait after window next day", 75600L, GateRules.secondsUntilWindow(75600, 1080, 1260));
        eq("wait overnight evening inside", 0L, GateRules.secondsUntilWindow(82800, 1320, 240));
        eq("wait overnight morning inside", 0L, GateRules.secondsUntilWindow(7200, 1320, 240));
        eq("wait overnight outside", 36000L, GateRules.secondsUntilWindow(43200, 1320, 240));

        eq("day cross-day", 0L, "20261125".equals(
                GateRules.logicalDay("20261125", "20261124", 10, false, 0)) ? 0L : 1L);
        eq("day fixed before", 0L, "20261124".equals(
                GateRules.logicalDay("20261125", "20261124", 119, true, 120)) ? 0L : 1L);
        eq("day fixed after", 0L, "20261125".equals(
                GateRules.logicalDay("20261125", "20261124", 120, true, 120)) ? 0L : 1L);

        strEq("bank progress sub-minute", "已攒 0:30 / 1:00",
                GateRules.progressText(GateRules.MODE_BANK, 0, 1, 30000L, 60000L));
        strEq("bank progress whole minutes", "已攒 3 / 10 分钟",
                GateRules.progressText(GateRules.MODE_BANK, 0, 1, 180000L, 600000L));
        strEq("bank progress mixed", "已攒 1:30 / 5:00",
                GateRules.progressText(GateRules.MODE_BANK, 0, 1, 90000L, 300000L));
        yes("bank locked below min", !GateRules.unlocked(GateRules.MODE_BANK, 9 * 60000L, 10 * 60000L, 99, 1));
        yes("bank unlocked at min", GateRules.unlocked(GateRules.MODE_BANK, 10 * 60000L, 10 * 60000L, 0, 1));
        yes("streak locked below", !GateRules.unlocked(GateRules.MODE_STREAK, 0, 0, 1, 2));
        yes("streak unlocked", GateRules.unlocked(GateRules.MODE_STREAK, 0, 0, 2, 2));
        yes("delay one correct", GateRules.unlocked(GateRules.MODE_DELAY, 0, 0, 1, 1));

        // 1.7.1 答题积分：秒级加减、扣分封底 0、上限封顶
        eq("add 30s", 30_000L, GateRules.addSec(0L, 30));
        eq("add 90s", 150_000L, GateRules.addSec(60_000L, 90));
        eq("add negative sec ignored", 60_000L, GateRules.addSec(60_000L, -5));
        eq("sub 10s", 50_000L, GateRules.subSec(60_000L, 10));
        eq("sub floor zero", 0L, GateRules.subSec(10_000L, 90));
        eq("sub from zero", 0L, GateRules.subSec(0L, 60));
        eq("cap bank", 120 * 60_000L, GateRules.capBank(200 * 60_000L));
        eq("cap bank untouched", 45_000L, GateRules.capBank(45_000L));
        eq("sec text short", 0L, "30 秒".equals(GateRules.secText(30)) ? 0L : 1L);
        eq("sec text mixed", 0L, "1 分 30 秒".equals(GateRules.secText(90)) ? 0L : 1L);
        eq("sec text minute", 0L, "5 分钟".equals(GateRules.secText(300)) ? 0L : 1L);
        eq("sec text zero", 0L, "0 秒".equals(GateRules.secText(0)) ? 0L : 1L);

        System.out.println("GateRulesTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
