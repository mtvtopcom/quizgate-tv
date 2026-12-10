package app.quizgate.tv;

import android.content.Context;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * 升级提示页（ADR-9）。**可取消**：家长不想现在升级就点「以后再说」，
 * 本次运行不再打扰，下次冷启动照旧提示。
 *
 * <p>刻意不做「强制」：强制升级意味着「服务器挂了 / 电视没网 = 应用完全不能用」，
 * 这个代价远大于「晚几天升级」。所以这里只有软提醒。
 *
 * <p>交互是两段式，和很多应用「点一下就开始装」不一样，这里是有意的：
 * <ol>
 *   <li><b>下载</b>：只把包存进「下载」目录，不动系统、不弹任何窗</li>
 *   <li><b>安装</b>：下载完把保存路径亮出来，家长确认后才拉起系统安装页</li>
 * </ol>
 * 好处是每一步都看得见、可回退：包在硬盘上，没装也不会白下。
 */
public class UpgradeView extends FrameLayout {

    public interface Listener {
        /** 用户选择跳过（或装完了）。 */
        void onDone();
    }

    private enum State {
        READY_TO_DOWNLOAD, DOWNLOADING, DOWNLOADED, INSTALLING, FAILED,
        /** 签名不一致：包是好的，但系统不允许覆盖安装，等家长决定要不要卸载换装。 */
        SIGNATURE_MISMATCH,
        /** 已经拉起系统卸载页，等家长自己确认。 */
        UNINSTALL_OPENED
    }

    private final Context ctx;
    private final Updater.Result info;
    private final Listener listener;

    private TextView state;
    private ProgressBar bar;
    private TextView primary;
    private TextView secondary;
    private State st = State.READY_TO_DOWNLOAD;
    /** 自绘选中态：两个按钮 + 当前下标。电视上不能只靠 requestFocus()，见 consumeKey。 */
    private TextView[] keys;
    private int sel = 0;
    /** 签名不一致时那个已经落盘的包：家长选强制换装时还要用它。 */
    private Updater.Saved mismatchSaved;
    /** 「卸载旧版并安装」点过一次＝进入二次确认，避免一眼看成普通更新就点下去。 */
    private boolean confirmUninstall;

    public UpgradeView(Context c, Updater.Result r, Listener l) {
        super(c);
        ctx = c;
        info = r;
        listener = l;
        setBackgroundColor(Ui.BG);

        LinearLayout wrap = Ui.col(c);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setBackgroundResource(R.drawable.panel_bg);
        wrap.setPadding(Ui.dp(c, 56), Ui.dp(c, 40), Ui.dp(c, 56), Ui.dp(c, 40));

        wrap.addView(Ui.title(c, "发现新版本 " + info.versionName, 32));

        TextView ver = Ui.label(c,
                "当前 " + Updater.selfVersionName(c) + "　→　" + info.versionName, 20, Ui.DIM);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, -2);
        vlp.topMargin = Ui.dp(c, 10);
        wrap.addView(ver, vlp);

        if (info.notes != null && !info.notes.trim().isEmpty()) {
            // 升级说明可能很长（1.2.6 的 notes 有八行）。不限制行数会把下面两个按钮
            // 顶出 1080p 屏幕，家长看得见提示却按不到「立即更新」——D1 真机截到过。
            // 超过四行就省略，完整说明在 Release 正文 / README 里。
            TextView notes = Ui.label(c, info.notes.trim(), 18, Ui.TEXT);
            notes.setMaxLines(4);
            notes.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
            nlp.topMargin = Ui.dp(c, 14);
            wrap.addView(notes, nlp);
        }

        bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(0);
        bar.setVisibility(INVISIBLE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, Ui.dp(c, 10));
        blp.topMargin = Ui.dp(c, 26);
        wrap.addView(bar, blp);

        state = Ui.label(c, "", 18, Ui.DIM);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = Ui.dp(c, 14);
        wrap.addView(state, slp);

        LinearLayout btns = Ui.row(c);
        LinearLayout.LayoutParams btnlp = new LinearLayout.LayoutParams(-1, -2);
        btnlp.topMargin = Ui.dp(c, 28);
        wrap.addView(btns, btnlp);

        primary = Ui.key(c, "立即更新", 22);
        primary.setFocusable(false);       // 选中态由 paint() 自绘，不交给焦点树
        primary.setMinWidth(Ui.dp(c, 220));
        primary.setMinHeight(Ui.dp(c, 62));
        primary.setOnClickListener(v -> onPrimary());
        btns.addView(primary);

        secondary = Ui.key(c, "以后再说", 22);
        secondary.setFocusable(false);
        secondary.setMinWidth(Ui.dp(c, 200));
        secondary.setMinHeight(Ui.dp(c, 62));
        secondary.setOnClickListener(v -> onSecondary());
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(-2, -2);
        klp.leftMargin = Ui.dp(c, 24);
        btns.addView(secondary, klp);

        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(
                (int) (c.getResources().getDisplayMetrics().widthPixels * 0.72f),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.gravity = Gravity.CENTER;
        addView(wrap, wlp);

        // 上一次下载下来的包签名对不上：直接回到「要不要卸载换装」那一页，
        // 别让家长再点一次「立即安装」去撞系统冲突。
        Updater.Saved mm = Updater.mismatch();
        boolean remembered = Updater.rememberedMismatch(c, info.versionName);
        if (mm != null || remembered) {
            showSignatureMismatch(mm);
        } else {
            // 上一次可能已经下载好了（甚至进程被系统回收过）：直接进「待安装」态，
            // 别让家长白下一遍。
            Updater.Saved done = Updater.staged();
            if (done == null) done = Updater.findDownloaded(c, info.versionName);
            if (done != null) {
                Updater.adopt(done);
                showDownloaded(done);
            } else {
                showReadyToDownload();
            }
        }

        keys = new TextView[]{primary, secondary};
        paint();
    }

    /**
     * 升级弹层自己路由遥控器，不依赖焦点树。D2(Android 14) 上 overlay 根容器会
     * 抢走焦点，按钮永远 focused=false，{@code primary.post(primary::requestFocus)}
     * 抢不回来，方向键/OK 全判 Unhandled key —— 和恢复码面板是同一个坑。
     *
     * @return false 只留给 BACK（MainActivity 当作「以后再说」）
     */
    public boolean consumeKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;   // 抬键也吞
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK) return false;
        if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_UP
                || k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_DOWN) {
            int next = (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_DOWN) ? 1 : 0;
            if (next != sel) { sel = next; paint(); }
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER
                || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (keys[sel].isEnabled()) keys[sel].performClick();
            return true;
        }
        return true;   // 其余键一律吞，别漏给背后的页面
    }

    private void paint() {
        if (keys == null) return;
        for (int i = 0; i < keys.length; i++) {
            boolean on = (i == sel);
            keys[i].setBackground(Ui.box(ctx,
                    on ? 0x33FDC90C : 0x1AFFFFFF,
                    on ? 0xFFFDC90C : 0x33FFFFFF,
                    Ui.dp(ctx, on ? 3 : 2), 14));
        }
    }

    // ---------- 四个状态 ----------

    private void showReadyToDownload() {
        st = State.READY_TO_DOWNLOAD;
        bar.setVisibility(INVISIBLE);
        state.setTextColor(Ui.DIM);
        state.setText("下载后安装包会存到电视的「下载」目录，\n"
                + "装不装、什么时候装，都由你决定。");
        primary.setText("立即更新");
        secondary.setText("以后再说");
        setButtonsEnabled(true);
    }

    private void showDownloaded(Updater.Saved saved) {
        st = State.DOWNLOADED;
        bar.setVisibility(VISIBLE);
        bar.setProgress(1000);
        state.setTextColor(Ui.OK);
        state.setText("安装包已下载到电视：\n" + saved.shown + "\n\n"
                + "点「立即安装」会打开电视的安装页，在那一页按「安装」即可。");
        primary.setText("立即安装");
        secondary.setText("稍后再说");
        setButtonsEnabled(true);
    }

    private void showFailed(String why) {
        st = State.FAILED;
        bar.setVisibility(INVISIBLE);
        state.setTextColor(Ui.BAD);
        state.setText("更新失败：" + why + "\n\n可以先点「以后再说」继续用当前版本。");
        primary.setText("重试");
        secondary.setText("以后再说");
        setButtonsEnabled(true);
    }

    // ---------- 动作 ----------

    private void onPrimary() {
        switch (st) {
            case DOWNLOADED: startInstall(); break;
            case DOWNLOADING: break;
            case INSTALLING: listener.onDone(); break;   // 已经交给系统安装页，按钮此时是「知道了」
            case SIGNATURE_MISMATCH: onMismatchPrimary(); break;
            case UNINSTALL_OPENED: listener.onDone(); break;   // 卸载页已拉起，这里只剩「知道了」
            default: startDownload(); break;
        }
    }

    private void startDownload() {
        if (st == State.DOWNLOADING) return;
        st = State.DOWNLOADING;
        setButtonsEnabled(false);
        bar.setVisibility(VISIBLE);
        bar.setProgress(0);
        state.setTextColor(Ui.DIM);
        state.setText("正在下载安装包…");

        Updater.stage(ctx, info,
                (done, total) -> {
                    if (total > 0) {
                        bar.setProgress((int) (done * 1000 / total));
                        state.setText("正在下载 " + (done * 100 / total) + "%");
                    } else {
                        state.setText("正在下载 " + (done / 1024) + " KB");
                    }
                },
                new Updater.StageCb() {
                    @Override public void on(boolean ok, String msg, Updater.Saved saved) {
                        if (ok && saved != null) {
                            showDownloaded(saved);
                        } else {
                            showFailed(msg);
                        }
                    }

                    @Override public void onSignatureMismatch(Updater.Saved saved, String msg) {
                        showSignatureMismatch(saved);
                    }
                });
    }

    /**
     * 点「立即安装」才动系统安装器。没给「安装未知应用」权限时先引导 ——
     * 电视上这个开关有的叫「安装未知应用」，有的被安全中心接管，所以打不开设置页
     * 不是致命问题，提示已经写在文字里。
     */
    private void startInstall() {
        if (!Updater.canInstall(ctx)) {
            state.setTextColor(Ui.BAD);
            state.setText("需要先允许本应用「安装未知应用」。\n"
                    + "如果设置页没弹出来：设置 → 应用 → 安全 → 安装未知应用 → 答题续时 → 允许\n"
                    + "（安装包已经下载好了，授权后回来点「立即安装」就行）");
            try {
                ctx.startActivity(Updater.installSettingsIntent(ctx));
            } catch (Throwable ignore) {
                // 很多电视固件没这个页面，提示已经写在上面
            }
            return;
        }

        st = State.INSTALLING;
        setButtonsEnabled(false);
        state.setTextColor(Ui.DIM);
        state.setText("正在打开电视的安装页…");

        Updater.install(ctx, (ok, msg, installerOpened) -> {
            if (ok && installerOpened) {
                st = State.INSTALLING;   // 已经交给系统安装页，本页只做说明
                state.setTextColor(Ui.OK);
                state.setText("已打开电视的安装页，请在那一页按「安装」。\n\n"
                        + "安装包位置：" + msg + "\n"
                        + "装完后应用会变成新版本，下次打开就不会再提示了。");
                primary.setText("知道了");
                setButtonsEnabled(true);
            } else if (ok) {
                st = State.INSTALLING;
                state.setTextColor(Ui.DIM);
                state.setText(msg);
                primary.setText("知道了");
                setButtonsEnabled(true);
            } else {
                showFailed(msg);
            }
        });
    }

    // ---------- 签名不一致：把「死路」变成家长自己选的路（1.7.2） ----------

    /**
     * 关键取舍：<b>跨签名覆盖安装是系统级禁止的</b>，唯一出路是先卸载旧版。
     * 卸载会连 /data/data 一起清空——口令、恢复码、做题设置、余额、自传题库全没。
     * 所以这里不替家长做决定，只把后果写在脸上，让他自己点。
     */
    private void showSignatureMismatch(Updater.Saved saved) {
        st = State.SIGNATURE_MISMATCH;
        mismatchSaved = saved;
        confirmUninstall = false;
        bar.setVisibility(INVISIBLE);
        state.setTextColor(Ui.BAD);
        state.setText("这台电视上装的旧版，和更新包不是同一个签名，系统不允许直接覆盖安装。\n\n"
                + "安装包已经下载好了：" + (saved == null ? "「下载」目录" : saved.shown) + "\n\n"
                + "要装新版只有一条路：先卸载旧版再装。"
                + "卸载会把口令、恢复码、做题设置、已攒积分、自传题库一起清掉，且不可撤销。");
        primary.setText("卸载旧版并安装");
        secondary.setText("先不升级");
        setButtonsEnabled(true);
        sel = 1;      // 默认落在「先不升级」：危险操作必须多按一次才选中
        paint();
    }

    private void onMismatchPrimary() {
        if (!confirmUninstall) {
            // 第一次点：把「会发生什么」摆清楚，按钮改成「确认卸载」，默认仍停在「返回」
            confirmUninstall = true;
            state.setTextColor(Ui.BAD);
            state.setText("确认要卸载旧版吗？\n\n"
                    + "① 点下面的「确认卸载」，电视会弹出系统卸载确认页；\n"
                    + "② 卸载完成后，用电视的「文件管理 / 媒体中心」打开：\n   "
                    + (mismatchSaved == null ? "Download/quizgate-*.apk" : mismatchSaved.shown) + "\n"
                    + "③ 装好后需要重新设 6 位家长口令，攒的积分和自传题库都从零开始。");
            primary.setText("确认卸载");
            secondary.setText("返回");
            sel = 1;
            paint();
            return;
        }
        openSystemUninstall();
    }

    private void openSystemUninstall() {
        try {
            android.content.Intent it = new android.content.Intent(
                    android.content.Intent.ACTION_DELETE,
                    android.net.Uri.parse("package:" + ctx.getPackageName()));
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(it);
        } catch (Throwable t) {
            // 有些固件没有卸载页：把路径写清楚，让家长自己去文件管理里操作
            state.setText("打不开系统的卸载页。请到 电视设置 → 应用 → 答题续时 → 卸载，\n"
                    + "再打开这个安装包：" + (mismatchSaved == null ? "「下载」目录" : mismatchSaved.shown));
            primary.setText("知道了");
            setButtonsEnabled(true);
            return;
        }
        st = State.UNINSTALL_OPENED;
        state.setTextColor(Ui.DIM);
        state.setText("已打开系统的卸载页。确认卸载后，请用电视的「文件管理」打开：\n"
                + (mismatchSaved == null ? "Download/quizgate-*.apk" : mismatchSaved.shown) + "\n\n"
                + "装好后重新设一个 6 位家长口令即可。");
        primary.setText("知道了");
        secondary.setText("以后再说");
        setButtonsEnabled(true);
    }

    private void onSecondary() {
        if (st == State.DOWNLOADING) return;
        if (st == State.SIGNATURE_MISMATCH && confirmUninstall) {
            // 「返回」= 退回到说明页，不动任何东西
            showSignatureMismatch(mismatchSaved);
            return;
        }
        listener.onDone();
    }

    private void setButtonsEnabled(boolean on) {
        primary.setEnabled(on);
        primary.setAlpha(on ? 1f : 0.4f);
        secondary.setEnabled(on);
        secondary.setAlpha(on ? 1f : 0.4f);
        if (on) { sel = 0; paint(); }
    }
}
