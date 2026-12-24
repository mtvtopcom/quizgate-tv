package app.quizgate.tv;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 给小朋友改名（1.8.0）。
 *
 * <p>两种方式：
 * <ol>
 *   <li>常用名字网格：方向键选中、OK 立刻生效（遥控器最省事，不用打字）；</li>
 *   <li>自定义输入：切到真实的 {@link EditText}，用电视输入法（D1 上是搜狗 TV 输入法）
 *       输入最多 6 个字。收起键盘后按 OK 保存、BACK 返回。收起键盘后的按键由本面板自路由，
 *       不依赖焦点树，D2 那种「requestFocus 假成功」的机器也能保存。</li>
 * </ol>
 */
public final class NamePanel extends FrameLayout {

    public interface Listener {
        void onSaved(String name);
        void onCancel();
    }

    private static final String[] PRESETS = {
            "大宝", "二宝", "三宝", "小宝", "老大",
            "老二", "老三", "哥哥", "姐姐", "弟弟",
            "妹妹", "小明", "小红"
    };
    private static final int COLS = 5;
    private static final int IDX_CUSTOM = 13;
    private static final int IDX_CANCEL = 14;
    private static final int ITEM_COUNT = 15;

    private final Context ctx;
    private final Listener listener;
    private final String listSub;
    private final String origTitle;
    private final int maxLen;

    private final LinearLayout box;
    private final TextView titleView;
    private final TextView subView;
    private final TextView hintView;
    private final TextView note;
    private final LinearLayout listBox;
    private final TextView[] chips = new TextView[ITEM_COUNT];
    private final LinearLayout editBox;
    private EditText editText;
    private TextView saveBtn;

    private int sel;
    private boolean editing = false;
    private boolean imeVisible = false;

    public NamePanel(Context c, String title, String initial, Listener l) {
        this(c, title, "选一个常用名字（OK 立即生效），或选「自定义输入」用遥控器打字 · BACK 取消",
                initial, 6, l);
    }

    public NamePanel(Context c, String title, String listSub, String initial, int maxLen, Listener l) {
        super(c);
        this.ctx = c;
        this.listener = l;
        this.listSub = listSub;
        this.origTitle = title;
        this.maxLen = Math.max(1, maxLen);
        String cur = initial == null ? "" : initial.trim();
        this.sel = IDX_CUSTOM;
        for (int i = 0; i < PRESETS.length; i++) {
            if (PRESETS[i].equals(cur)) { this.sel = i; break; }
        }

        setBackgroundColor(0xE6000000);
        setClickable(true);
        setFocusable(true);

        box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackgroundResource(R.drawable.panel_bg);
        box.setPadding(Ui.dp(c, 36), Ui.dp(c, 22), Ui.dp(c, 36), Ui.dp(c, 22));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                (int) (c.getResources().getDisplayMetrics().widthPixels * 0.84f),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        addView(box, lp);

        titleView = Ui.title(c, title, 26);
        box.addView(titleView);

        subView = Ui.label(c, listSub, 15, Ui.DIM);
        subView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = Ui.dp(c, 8);
        box.addView(subView, slp);

        // ---- 列表模式：15 格（13 个常用名 + 自定义 + 取消），3 行 × 5 列 ----
        listBox = new LinearLayout(c);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
        llp.topMargin = Ui.dp(c, 12);
        box.addView(listBox, llp);
        for (int r = 0; r < 3; r++) {
            LinearLayout row = Ui.row(c);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, Ui.dp(c, 44));
            rlp.topMargin = Ui.dp(c, r == 0 ? 0 : 8);
            listBox.addView(row, rlp);
            for (int col = 0; col < COLS; col++) {
                final int idx = r * COLS + col;
                String txt = idx < PRESETS.length ? PRESETS[idx]
                        : (idx == IDX_CUSTOM ? "自定义输入…" : "取消");
                TextView chip = Ui.label(c, txt, idx >= PRESETS.length ? 18 : 20,
                        idx == IDX_CANCEL ? Ui.DIM : Ui.TEXT);
                chip.setGravity(Gravity.CENTER);
                chip.setFocusable(false);
                chip.setClickable(true);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -1, 1f);
                blp.leftMargin = Ui.dp(c, 4);
                blp.rightMargin = Ui.dp(c, 4);
                row.addView(chip, blp);
                chip.setOnClickListener(v -> { sel = idx; paintList(); okList(); });
                chips[idx] = chip;
            }
        }

        // ---- 输入模式：真实 EditText + 输入法 ----
        editBox = new LinearLayout(c);
        editBox.setOrientation(LinearLayout.VERTICAL);
        editBox.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
        elp.topMargin = Ui.dp(c, 14);
        box.addView(editBox, elp);
        editBox.setVisibility(GONE);

        editText = new EditText(c);
        editText.setSingleLine(true);
        editText.setTextSize(24);
        editText.setTextColor(Ui.TEXT);
        editText.setHintTextColor(Ui.DIM);
        editText.setHint("输入名字（最多 " + maxLen + " 个字）");
        editText.setBackgroundResource(R.drawable.opt_bg);
        editText.setPadding(Ui.dp(c, 18), Ui.dp(c, 12), Ui.dp(c, 18), Ui.dp(c, 12));
        editText.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLen)});
        editText.setImeOptions(EditorInfo.IME_ACTION_DONE);
        editText.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        editText.setText(cur);
        editText.setSelection(editText.getText().length());
        editText.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_UNSPECIFIED) {
                save();
                return true;
            }
            return false;
        });
        editText.setOnClickListener(v -> showIme());
        editBox.addView(editText, new LinearLayout.LayoutParams(-1, Ui.dp(c, 54)));

        saveBtn = Ui.label(c, "保存这个名字", 20, Ui.TEXT);
        saveBtn.setGravity(Gravity.CENTER);
        saveBtn.setFocusable(true);
        saveBtn.setClickable(true);
        saveBtn.setBackground(bg(false));
        saveBtn.setOnClickListener(v -> save());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(c, 240), Ui.dp(c, 46));
        blp.topMargin = Ui.dp(c, 12);
        editBox.addView(saveBtn, blp);
        saveBtn.setOnFocusChangeListener((v, has) -> saveBtn.setBackground(bg(has)));

        note = Ui.label(c, "", 15, Ui.BAD);
        note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.topMargin = Ui.dp(c, 8);
        box.addView(note, nlp);

        hintView = Ui.label(c, "方向键移动 · OK 确认 · BACK 取消", 14, Ui.DIM);
        hintView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.topMargin = Ui.dp(c, 6);
        box.addView(hintView, hlp);

        // 输入法弹出时窗口可见区域变矮：据此判断键盘是否还开着（收起键盘后 OK=保存）
        getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                if (editText == null) return;
                int full = getRootView().getHeight();
                Rect r = new Rect();
                getWindowVisibleDisplayFrame(r);
                boolean vis = full > 0 && (full - r.bottom) > Ui.dp(getContext(), 120);
                if (vis != imeVisible) {
                    imeVisible = vis;
                    if (editing) updateEditSub();
                }
            }
        });

        paintList();
    }

    private GradientDrawable bg(boolean on) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(on ? 0x33FFC24A : 0x1AFFFFFF);
        d.setStroke(Ui.dp(ctx, on ? 3 : 1), on ? Ui.ACCENT : 0x33FFFFFF);
        d.setCornerRadius(Ui.dp(ctx, 12));
        return d;
    }

    private void paintList() {
        for (int i = 0; i < ITEM_COUNT; i++) {
            boolean on = sel == i;
            TextView t = chips[i];
            t.setBackground(bg(on));
            if (i == IDX_CANCEL) t.setTextColor(on ? Ui.ACCENT : Ui.DIM);
            else if (i == IDX_CUSTOM) t.setTextColor(on ? Ui.ACCENT : Ui.ACCENT);
            else t.setTextColor(on ? Ui.ACCENT : Ui.TEXT);
        }
    }

    private void okList() {
        note.setText("");
        if (sel < PRESETS.length) {
            listener.onSaved(PRESETS[sel]);
        } else if (sel == IDX_CUSTOM) {
            enterEdit();
        } else {
            listener.onCancel();
        }
    }

    private void moveList(int dx, int dy) {
        int row = sel / COLS, col = sel % COLS;
        col = Math.max(0, Math.min(COLS - 1, col + dx));
        row = Math.max(0, Math.min(2, row + dy));
        sel = row * COLS + col;
        paintList();
    }

    private void enterEdit() {
        editing = true;
        imeVisible = false;
        listBox.setVisibility(GONE);
        editBox.setVisibility(VISIBLE);
        titleView.setText("自定义名字");
        subView.setText("用电视输入法输入，最多 " + maxLen + " 个字");
        hintView.setText("收起键盘后按 OK 保存 · BACK 返回");
        note.setText("");
        String cur = editText.getText() == null ? "" : editText.getText().toString().trim();
        if (!cur.isEmpty()) {
            // 当前名字是常用名之一：清空输入框，家长直接打新名字；
            // 本来就不在列表里（自定义名）：保留原名字，方便在它基础上改。
            boolean isPreset = false;
            for (String p : PRESETS) if (p.equals(cur)) { isPreset = true; break; }
            if (isPreset) editText.setText("");
        }
        editText.setSelection(editText.getText().length());
        editText.requestFocus();
        postDelayed(this::showIme, 150);
    }

    private void exitEdit() {
        hideIme();
        editing = false;
        imeVisible = false;
        editBox.setVisibility(GONE);
        listBox.setVisibility(VISIBLE);
        titleView.setText(origTitle);
        subView.setText(listSub);
        hintView.setText("方向键移动 · OK 确认 · BACK 取消");
        note.setText("");
        paintList();
        requestFocus();
    }

    private void updateEditSub() {
        hintView.setText(imeVisible
                ? "输完按输入法的「完成 / 收起」或 BACK 收起键盘"
                : "按 OK 保存这个新名字 · BACK 返回上一步");
    }

    private void showIme() {
        if (!editing || editText == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) getContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                editText.requestFocus();
                imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT);
            }
        } catch (Throwable ignore) { }
    }

    public void hideIme() {
        try {
            InputMethodManager imm = (InputMethodManager) getContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && editText != null) {
                imm.hideSoftInputFromWindow(editText.getWindowToken(), 0);
            }
        } catch (Throwable ignore) { }
    }

    private void save() {
        if (!editing || editText == null) return;
        String s = editText.getText() == null ? "" : editText.getText().toString();
        s = s.trim().replaceAll("\\s+", " ");
        if (s.isEmpty()) {
            note.setText("名字不能为空");
            return;
        }
        if (s.length() > maxLen) s = s.substring(0, maxLen);
        hideIme();
        listener.onSaved(s);
    }

    /**
     * @return true = 本面板已处理（吞掉）；false = 交给系统（输入法开着时的输入、光标移动等）。
     */
    public boolean consumeKey(KeyEvent e) {
        if (editing) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                int kc = e.getKeyCode();
                if (kc == KeyEvent.KEYCODE_BACK) {
                    if (imeVisible) {
                        hideIme();
                    } else {
                        exitEdit();
                    }
                    return true;
                }
                if (!imeVisible) {
                    if (kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER
                            || kc == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        save();
                        return true;
                    }
                    if (kc == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (saveBtn != null) saveBtn.requestFocus();
                        return true;
                    }
                }
            }
            return false;
        }
        if (e.getAction() == KeyEvent.ACTION_UP) return true;
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:  moveList(-1, 0); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: moveList(1, 0); return true;
            case KeyEvent.KEYCODE_DPAD_UP:    moveList(0, -1); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:  moveList(0, 1); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                okList();
                return true;
            case KeyEvent.KEYCODE_BACK:
                listener.onCancel();
                return true;
            default:
                return true;
        }
    }
}
