package app.quizgate.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 开机/更新后恢复会话：只恢复未结束的会话，IDLE 不启动任何东西。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        Prefs p = new Prefs(c);
        // 覆盖升级装完，系统会先把进程杀掉再抛这个广播：家长眼前是电视桌面，
        // 装了「隐藏图标」的机器连图标都没有，只能去通知栏找。这里把界面直接拉回来，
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
        if (p.safeMode()) {
            LauncherIcon.setHidden(c, false);
            return;
        }
        if (p.phase() == Prefs.IDLE) {
            // 会话已结束/未开始：组件状态可能被上一次守护留在「禁用」，这里补回来
            LauncherIcon.setHidden(c, false);
            return;
        }
        // 覆盖升级/开机后按当前偏好 + 会话快照对齐一次（服务起来后还会再对齐）
        LauncherIcon.sync(c);
        Intent s = new Intent(c, GateService.class).setAction(GateService.ACTION_RESTORE);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
        } catch (Throwable t) {
            // Android 12+ 对 MY_PACKAGE_REPLACED 等后台启动有限制：这里失败只是「没恢复」，不能崩
        }
    }
}
