package app.quizgate.tv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.AbsoluteSizeSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 小朋友档位面板（1.8.0）：选择当前作答的小朋友、添加 / 重命名 / 删除。
 *
 * <p>和 {@link OptionPanel} / {@link SubjectPanel} 一样自绘选中态、自路由按键：
 * 不依赖焦点树（D2 上浮层焦点是假成功），遥控器方向键 + OK 就能完成全部操作。
 *
 * <p>布局：上方 3 列卡片（每位小朋友一张，末尾可多一张「＋ 添加」），下方一行操作键
 * 「重命名 / 删除 / 完成」。删除需要按两次 OK 确认（第一次只是把按钮变成确认态）。
 */
public final class KidPanel extends FrameLayout {

    public interface Host {
        void onSwitch(int kid);
        void onAdd();
        void onRename(int kid);
        void onDelete(int kid);
        void onClose();
    }

    private final Context ctx;
    private final String[] names;
    private final String[] subs;
    private final int active;
    private final int n;
    private final int gridCount;
    private final Host host;

    private final LinearLayout box;
    private final TextView[] cards;
    private final TextView[] acts = new TextView[3];
    private final TextView summary;
    private final TextView note;

    /** 0 = 卡片区，1 = 操作行。 */
    private int region = 0;
    private int gridSel;
    private int actSel = 0;
    private boolean armed = false;

    public KidPanel(Context c, String[] names, String[] subs, int active, int maxKids, Host host) {
        super(c);
        this.ctx = c;
        this.names = names;
        this.subs = subs;
        this.active = Math.max(0, Math.min(active, names.length - 1));
        this.n = names.length;
        this.host = host;
        boolean canAdd = n < maxKids;
        this.gridCount = n + (canAdd ? 1 : 0);
        this.cards = new TextView[gridCount];
        this.gridSel = this.active;

        setBackgroundColor(0xE6000000);
        setClickable(true);
        setFocusable(true);

        box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackgroundResource(R.drawable.panel_bg);
        box.setPadding(Ui.dp(c, 40), Ui.dp(c, 22), Ui.dp(c, 40), Ui.dp(c, 22));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                (int) (c.getResources().getDisplayMetrics().widthPixels * 0.86f),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        addView(box, lp);

        box.addView(Ui.title(c, "小朋友", 28));

        summary = Ui.label(c, "", 15, Ui.DIM);
        summary.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = Ui.dp(c, 6);
        box.addView(summary, slp);

        TextView hint = Ui.label(c, "方向键选择 · OK 切换 · 重命名/删除作用于当前小朋友 · BACK 返回",
                14, Ui.DIM);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.topMargin = Ui.dp(c, 4);
        box.addView(hint, hlp);

        // 3 列卡片：小朋友 + 可选的「＋ 添加」
        int rows = (gridCount + 2) / 3;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = Ui.row(c);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, Ui.dp(c, 62));
            rlp.topMargin = Ui.dp(c, r == 0 ? 14 : 8);
            box.addView(row, rlp);
            for (int col = 0; col < 3; col++) {
                int idx = r * 3 + col;
                ViewGroup.LayoutParams clp = new LinearLayout.LayoutParams(0, -1, 1f);
                ((LinearLayout.LayoutParams) clp).leftMargin = Ui.dp(c, 5);
                ((LinearLayout.LayoutParams) clp).rightMargin = Ui.dp(c, 5);
                if (idx >= gridCount) {
                    row.addView(new android.view.View(c), clp);
                    continue;
                }
                final int i = idx;
                boolean add = idx >= n;
                String a = add ? "＋ 添加" : ((idx == this.active ? "● " : "") + names[idx]);
                String b = add ? "复制当前规则 · 余额 0" : (subs != null && idx < subs.length ? subs[idx] : "");
                TextView card = Ui.label(c, "", 20, add ? Ui.DIM : Ui.TEXT);
                card.setText(cardText(a, b));
                card.setGravity(Gravity.CENTER);
                card.setLineSpacing(Ui.dp(c, 3), 1f);
                card.setFocusable(false);
                card.setClickable(true);
                card.setOnClickListener(v -> tapCard(i));
                row.addView(card, clp);
                cards[i] = card;
            }
        }

        // 操作行
        LinearLayout actsRow = Ui.row(c);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, Ui.dp(c, 48));
        alp.topMargin = Ui.dp(c, 14);
        box.addView(actsRow, alp);
        String[] actLabels = {"重命名", "删除", "完成"};
        for (int i = 0; i < 3; i++) {
            final int ai = i;
            TextView b = Ui.label(c, actLabels[i], 20, Ui.TEXT);
            b.setGravity(Gravity.CENTER);
            b.setFocusable(false);
            b.setClickable(true);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -1, 1f);
            blp.leftMargin = Ui.dp(c, 5);
            blp.rightMargin = Ui.dp(c, 5);
            b.setOnClickListener(v -> tapAct(ai));
            actsRow.addView(b, blp);
            acts[i] = b;
        }

        note = Ui.label(c, "", 15, Ui.BAD);
        note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.topMargin = Ui.dp(c, 8);
        box.addView(note, nlp);

        paint();
    }

    private CharSequence cardText(String a, String b) {
        SpannableStringBuilder sb = new SpannableStringBuilder(a);
        if (b != null && !b.isEmpty()) {
            sb.append('\n').append(b);
            sb.setSpan(new AbsoluteSizeSpan(Ui.dp(ctx, 13)), a.length() + 1, sb.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    private String summaryText() {
        String head = "当前：" + names[active] + " · 共 " + n + " 位（最多 " + Prefs.MAX_KIDS + " 位）";
        return head + "\n每位小朋友各自保存已攒时间、年级科目与答题规则";
    }

    private GradientDrawable bg(boolean on) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(on ? 0x33FFC24A : 0x1AFFFFFF);
        d.setStroke(Ui.dp(ctx, on ? 3 : 1), on ? Ui.ACCENT : 0x33FFFFFF);
        d.setCornerRadius(Ui.dp(ctx, 12));
        return d;
    }

    private void paint() {
        summary.setText(summaryText());
        for (int i = 0; i < gridCount; i++) {
            boolean on = region == 0 && gridSel == i;
            TextView t = cards[i];
            if (t == null) continue;
            t.setBackground(bg(on));
            boolean isAdd = i >= n;
            boolean isActive = !isAdd && i == active;
            t.setTextColor(on ? Ui.ACCENT : (isAdd ? Ui.DIM : Ui.TEXT));
            if (isActive && !on) t.setTextColor(Ui.TEXT);
        }
        for (int i = 0; i < 3; i++) {
            boolean on = region == 1 && actSel == i;
            acts[i].setBackground(bg(on));
            acts[i].setTextColor(on ? Ui.ACCENT : Ui.TEXT);
        }
        note.setVisibility(note.getText().length() == 0 ? android.view.View.INVISIBLE : android.view.View.VISIBLE);
    }

    private void setNote(String s, int color) {
        note.setText(s == null ? "" : s);
        note.setTextColor(color);
        paint();
    }

    private void tapCard(int i) {
        region = 0;
        gridSel = i;
        armed = false;
        note.setText("");
        ok();
    }

    private void tapAct(int ai) {
        region = 1;
        actSel = ai;
        ok();
    }

    private void move(int dx, int dy) {
        armed = false;
        note.setText("");
        if (region == 0) {
            int row = gridSel / 3, col = gridSel % 3;
            int rows = (gridCount + 2) / 3;
            if (dy > 0) {
                // 下一行可能不满 3 格（比如 6 格已满时没有「＋ 添加」、或只有一张添加卡）：
                // 落在下一行的同列，越界就收到该行最后一格；已经是最后一行才进操作行。
                int nextRow = row + 1;
                if (nextRow < rows) {
                    int start = nextRow * 3;
                    int count = Math.min(3, gridCount - start);
                    gridSel = start + Math.min(col, count - 1);
                } else {
                    region = 1;
                    actSel = Math.min(col, 2);
                    paint();
                    return;
                }
            } else if (dy < 0) {
                if (row > 0) gridSel = gridSel - 3;
            } else if (dx != 0) {
                int target = gridSel + dx;
                // 行内到头就停住，不跨行（跨行会让人分不清自己选到了哪一格）
                if (target >= 0 && target < gridCount && target / 3 == gridSel / 3) gridSel = target;
            }
        } else {
            if (dx != 0) {
                actSel = Math.max(0, Math.min(2, actSel + dx));
            } else if (dy < 0) {
                region = 0;
                int lastRow = (gridCount - 1) / 3;
                int start = lastRow * 3;
                int count = gridCount - start;
                gridSel = start + Math.min(actSel, count - 1);
            }
        }
        paint();
    }

    private void ok() {
        if (region == 0) {
            if (gridSel < n) {
                if (gridSel == active) {
                    setNote("「" + names[active] + "」就是当前小朋友", Ui.DIM);
                } else {
                    host.onSwitch(gridSel);
                }
            } else {
                host.onAdd();
            }
            return;
        }
        switch (actSel) {
            case 0:
                host.onRename(active);
                break;
            case 1:
                if (n <= 1) {
                    setNote("至少保留一位小朋友", Ui.BAD);
                    return;
                }
                if (!armed) {
                    armed = true;
                    setNote("再按一次 OK 确认删除「" + names[active] + "」及其已攒时间", Ui.BAD);
                    return;
                }
                armed = false;
                host.onDelete(active);
                break;
            default:
                host.onClose();
                break;
        }
    }

    /** @return 永远 true：面板打开期间按键一个都不许漏给底下的设置页。 */
    public boolean consumeKey(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_UP) return true;
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:  move(-1, 0); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: move(1, 0);  return true;
            case KeyEvent.KEYCODE_DPAD_UP:    move(0, -1); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:  move(0, 1);  return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                ok();
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (armed) {
                    armed = false;
                    note.setText("");
                    paint();
                } else {
                    host.onClose();
                }
                return true;
            default:
                return true;
        }
    }
}
