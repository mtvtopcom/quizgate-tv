package app.quizgate.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 开机/更新后恢复会话：只恢复未结束的会话，IDLE 不启动任何东西。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        // 1.8.1：升级/重启后先恢复桌面入口组件——旧版「隐藏图标」遗留的禁用状态必须清掉，
        // 否则桌面图标不会自己回来（包管理器会持久化组件启停）。
        LauncherEntryRestore.restore(c);
        Prefs p = new Prefs(c);
        // 覆盖升级装完，系统会先把进程杀掉再抛这个广播：这里把界面直接拉回来，
        // 拉不起来（某些 ROM 限制后台启动界面）就退化成原来的「恢复会话」。
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            try {
                c.startActivity(new Intent(c, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            } catch (Throwable ignore) {
                // 后台启动界面被拦是常态，不是错误
            }
        }
        // 熔断期间绝不拉起服务：否则「开机 → 崩 → 重启 → 崩」这个循环会一直在后台闪
        if (p.safeMode()) return;
        if (p.phase() == Prefs.IDLE) return;
        Intent s = new Intent(c, GateService.class).setAction(GateService.ACTION_RESTORE);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
        } catch (Throwable t) {
            // Android 12+ 对 MY_PACKAGE_REPLACED 等后台启动有限制：这里失败只是「没恢复」，不能崩
        }
    }
}
