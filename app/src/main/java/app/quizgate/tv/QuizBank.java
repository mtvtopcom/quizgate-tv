package app.quizgate.tv;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 题库：assets/quiz/&lt;subject&gt;_grade_&lt;1..9&gt;.json，按科目 + 年级分片。
 * 规则（见决策文档 ADR-6）：
 *  - 抽题 grade<=当前年级，向低年级回退，任何回退都不突破年级下限（初中不回落小学）
 *  - 判题用下标，选项打乱后重算下标
 *  - 空池兜底到口算生成器（仅数学；语文/英语没有算术兜底，改为回退最低年级）
 */
public final class QuizBank {
    private static final String TAG = "QuizGate";

    public static final class Q {
        public String stem = "";
        public String[] options = new String[]{"", "", "", ""};
        public int answer = 0;
        public String explain = "";
        /** 科目中文名（语文/数学/英语），遮罩右上角用。 */
        public String subject = "";
        /** 知识点（K12 的 topic_name），题库没写就是空串。 */
        public String topic = "";
        /** 用户题库缺当前年级题目、已回退默认题库；只在第一次回退时置 true。 */
        public boolean fallback = false;
    }

    private final Context ctx;
    private final BankStore bankStore;
    private final Prefs prefs;
    /**
     * 单年级分片最大 3.7MB（13 万题全量内置），27 片全缓存会吃掉上百 MB 堆。
     * 只保留最近用到的 4 片：三科当前年级 + 一档回退足够，切换时再按需解析。
     */
    private static final int CACHE_MAX = 4;
    private final Map<String, List<Q>> cache =
            new java.util.LinkedHashMap<String, List<Q>>(8, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, List<Q>> eldest) {
                    return size() > CACHE_MAX;
                }
            };
    private final Map<String, String> lastStem = new HashMap<>();
    private boolean pendingFallback = false;
    private String lastPickedSubject = "";

    public QuizBank(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.bankStore = new BankStore(this.ctx);
        this.prefs = new Prefs(this.ctx);
    }

    /**
     * 判对：下标相同，或所选选项与正确选项文本相同（去空白、忽略大小写）。
     *
     * <p>题库里约 0.5% 的题两个选项只差大小写（如 ri / r 与 r），孩子选了「看起来一样」
     * 的那个会被判错。判对时按文本比较，这类题选任一个都算对，不必删题。
     */
    public static boolean isCorrect(Q q, int picked) {
        if (q == null) return false;
        String[] o = q.options;
        if (o == null) return false;
        if (picked < 0 || picked >= o.length || q.answer < 0 || q.answer >= o.length) return false;
        if (picked == q.answer) return true;
        return sameOption(o[picked], o[q.answer]);
    }

    private static boolean sameOption(String a, String b) {
        if (a == null || b == null) return false;
        a = a.replaceAll("\\s+", "").toLowerCase(java.util.Locale.ROOT);
        b = b.replaceAll("\\s+", "").toLowerCase(java.util.Locale.ROOT);
        return !a.isEmpty() && a.equals(b);
    }

    /** 打乱选项，返回打乱后正确答案的下标。 */
    public static int shuffle(String[] opts, int answerIdx, Random r) {
        int[] idx = {0, 1, 2, 3};
        for (int i = 3; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int t = idx[i]; idx[i] = idx[j]; idx[j] = t;
        }
        String[] copy = opts.clone();
        for (int i = 0; i < 4; i++) opts[i] = copy[idx[i]];
        for (int i = 0; i < 4; i++) if (idx[i] == answerIdx) return i;
        return 0;
    }

    /**
     * 1.5.0：科目可多选，每次出题在已选科目里挑一科。
     *
     * <p>多科时尽量不连续出同一科（两科轮换比随机更像「轮流出题」）；
     * 只有一科时就是原来的单选行为。
     */
    public Q nextAny(int grade, int floor, Random r) {
        String[] keys = prefs.subjectKeys();
        String key;
        if (keys.length <= 1) {
            key = keys.length == 1 ? keys[0] : prefs.subjectKey();
        } else {
            int start = r.nextInt(keys.length);
            key = keys[start];
            for (int i = 0; i < keys.length; i++) {
                String cand = keys[(start + i) % keys.length];
                if (!cand.equals(lastPickedSubject)) {
                    key = cand;
                    break;
                }
            }
        }
        lastPickedSubject = key;
        return next(key, grade, floor, r);
    }

    /**
     * @param subjectKey 题库前缀：chinese / math / english
     * @param floor      最低可回落的年级。初中（7-9）要传 7，否则题库缺片时会退到小学题。
     */
    public Q next(String subjectKey, int grade, int floor, Random r) {
        pendingFallback = false;
        int g = Math.max(1, Math.min(9, grade));

        Q user = fromUserBank(subjectKey, g, r);
        if (user != null) return user;

        Q q = nextBuiltin(subjectKey, grade, floor, r);
        if (pendingFallback) {
            q.fallback = true;
            pendingFallback = false;
        }
        return q;
    }

    /**
     * 用户题库只按当前年级精确匹配：它是家长按某个年级存的，跨年级回退会把
     * 三年级的口算塞给六年级。没有就返回 null，由内置题库接手。
     */
    private Q fromUserBank(String subjectKey, int grade, Random r) {
        String id = prefs.activeBankId();
        if (BankStore.BUILTIN_ID.equals(id)) return null;
        List<BankQuestion> list = bankStore.load(id, subjectKey, grade);
        if (list.isEmpty()) {
            if (!prefs.fallbackNoticed(id)) {
                prefs.setFallbackNoticed(id);
                pendingFallback = true;
            }
            return null;
        }
        String key = "user|" + id + "|" + subjectKey + grade;
        String last = lastStem.get(key);
        for (int attempt = 0; attempt < 6; attempt++) {
            BankQuestion src = list.get(r.nextInt(list.size()));
            if (last == null || !last.equals(src.stem)) {
                lastStem.put(key, src.stem);
                return toQ(src, r);
            }
        }
        BankQuestion src = list.get(r.nextInt(list.size()));
        lastStem.put(key, src.stem);
        return toQ(src, r);
    }

    private Q toQ(BankQuestion src, Random r) {
        Q out = new Q();
        out.stem = src.stem;
        out.options = src.options.clone();
        out.answer = src.answerIndex;
        out.explain = src.explanation;
        out.subject = src.subject;
        out.topic = src.topicName;
        out.answer = shuffle(out.options, out.answer, r);
        return out;
    }

    private Q nextBuiltin(String subjectKey, int grade, int floor, Random r) {
        int g = Math.max(1, Math.min(9, grade));
        int lo = Math.max(1, Math.min(g, floor));
        for (int cur = g; cur >= lo; cur--) {
            List<Q> list = load(subjectKey, cur);
            if (list.isEmpty()) continue;
            Q src = pick(list, subjectKey + cur, r);
            if (src == null) continue;
            Q out = new Q();
            out.stem = src.stem;
            out.options = src.options.clone();
            out.answer = src.answer;
            out.explain = src.explain;
            out.subject = src.subject;
            out.topic = src.topic;
            out.answer = shuffle(out.options, out.answer, r);
            return out;
        }
        // 语文 / 英语没有「口算」这种万能兜底：退到该科目最低年级的题库再抽一次
        for (int cur = lo; cur <= g; cur++) {
            List<Q> list = load(subjectKey, cur);
            if (list.isEmpty()) continue;
            Q src = list.get(r.nextInt(list.size()));
            Q out = new Q();
            out.stem = src.stem;
            out.options = src.options.clone();
            out.answer = src.answer;
            out.explain = src.explain;
            out.subject = src.subject;
            out.topic = src.topic;
            out.answer = shuffle(out.options, out.answer, r);
            return out;
        }
        // 最后兜底：数学用口算，其它科目给一道通用常识题，保证永远有题
        if ("math".equals(subjectKey)) return Core.arithmetic(g, r);
        Q q = new Q();
        q.stem = "下面哪一项是正确的中文标点用法？";
        q.options = new String[]{"句子结束用句号。", "句子结束用逗号，", "句子结束用顿号、", "句子结束用分号；"};
        q.answer = 0;
        q.explain = "陈述句末尾用句号。";
        q.subject = "语文";
        q.topic = "标点符号";
        q.answer = shuffle(q.options, q.answer, r);
        return q;
    }

    private Q pick(List<Q> list, String key, Random r) {
        String last = lastStem.get(key);
        for (int attempt = 0; attempt < 6; attempt++) {
            Q q = list.get(r.nextInt(list.size()));
            if (last == null || !last.equals(q.stem)) {
                lastStem.put(key, q.stem);
                return q;
            }
        }
        Q q = list.get(r.nextInt(list.size()));
        lastStem.put(key, q.stem);
        return q;
    }

    private List<Q> load(String subjectKey, int grade) {
        String key = subjectKey + grade;
        synchronized (cache) {
            List<Q> cached = cache.get(key);
            if (cached != null) return cached;
        }
        List<Q> list = new ArrayList<>();
        String path = "quiz/" + subjectKey + "_grade_" + grade + ".json";
        long t0 = android.os.SystemClock.uptimeMillis();
        try {
            AssetManager am = ctx.getAssets();
            InputStream in = am.open(path);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            JSONObject root = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
            JSONArray items = root.optJSONArray("items");
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject o = items.getJSONObject(i);
                    JSONArray opts = o.getJSONArray("options");
                    if (opts.length() != 4) continue;
                    Q q = new Q();
                    q.stem = o.getString("stem");
                    q.options = new String[]{opts.getString(0), opts.getString(1), opts.getString(2), opts.getString(3)};
                    q.answer = parseAnswer(o);
                    if (q.answer < 0 || q.answer > 3) continue;
                    q.explain = o.optString("explanation", "");
                    q.subject = BankStore.subjectName(subjectKey);
                    q.topic = o.optString("topic_name", "");
                    list.add(q);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "quiz asset missing/broken: " + path + " (" + e.getClass().getSimpleName() + ")");
        }
        synchronized (cache) {
            cache.put(key, list);
        }
        Log.i(TAG, "quiz_load " + path + " items=" + list.size()
                + " ms=" + (android.os.SystemClock.uptimeMillis() - t0));
        return list;
    }

    /**
     * 后台预热当前年级的三科分片。第一次出题时就不用在主线程解析 3MB JSON；
     * 失败无所谓，{@link #load} 仍会同步兜底。
     */
    public void warm(String[] subjectKeys, int grade) {
        if (subjectKeys == null || subjectKeys.length == 0) return;
        final int g = Math.max(1, Math.min(9, grade));
        final String[] keys = subjectKeys.clone();
        new Thread(() -> {
            for (String k : keys) {
                try {
                    load(k, g);
                } catch (Throwable ignore) {
                }
            }
        }, "quiz-warm").start();
    }

    /**
     * 读答案下标。K12 结构用 {@code answer} 字母（A–D），旧题库用
     * {@code answerIndex} 下标；两种都兼容，字母优先。非法返回 -1。
     */
    static int parseAnswer(JSONObject o) {
        String a = o.optString("answer", "").trim();
        if (a.length() > 0) {
            int i = "ABCD".indexOf(Character.toUpperCase(a.charAt(0)));
            if (i >= 0) return i;
        }
        return o.has("answerIndex") ? o.optInt("answerIndex", -1) : -1;
    }
}
