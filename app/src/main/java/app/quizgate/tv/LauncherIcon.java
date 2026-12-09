package app.quizgate.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

/**
 * 1.7.1「隐藏图标」：只摘掉桌面启动入口，不碰进程、服务、通知。
 *
 * <p>桌面图标来自 Manifest 里的 {@code .LauncherEntry} activity-alias。禁用它之后
 * MainActivity 仍然可以被显式 Intent 拉起——前台服务通知的 PendingIntent、遮罩输对口令后的
 * openApp() 都走这条路，所以家长不会把自己锁在门外。
 *
 * <p>状态判定刻意集中在 {@link #sync(Context)}：守护中且开关开着才隐藏；停止、会话结束、
 * 熔断、缺授权、恢复出厂偏好等任何一条不满足就立刻恢复。系统包管理器会持久化组件的启停状态，
 * 覆盖升级/重启后由 BootReceiver、App.onCreate、GateService.reconcile() 重新对齐一次，
 * 不依赖进程内存。
 */
public final class LauncherIcon {
    private static final String TAG = "QuizGate";
    private static final String ALIAS = "app.quizgate.tv.LauncherEntry";

    private LauncherIcon() {}

    /** 桌面入口当前是否被禁掉；读不到时按「没隐藏」处理，宁可多显示也别把家长关在门外。 */
    public static boolean hidden(Context c) {
        try {
            return c.getPackageManager().getComponentEnabledSetting(alias(c))
                    == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (Throwable ignore) {
            return false;
        }
    }

    /** 按当前偏好 + 守护状态对齐；返回是否真的改了组件状态。 */
    public static boolean sync(Context c) {
        Prefs p;
        try {
            p = new Prefs(c);
        } catch (Throwable ignore) {
            return false;
        }
        // 通知使用权是隐藏后唯一的回家路：它不在就绝不摘图标，宁可让孩子看见入口，
        // 也不能让家长被锁在外面（卸载/pm clear 会清掉这项授权）。
        boolean shouldHide = p.hideIcon() && p.gateOn()
                && p.phase() != Prefs.IDLE && !p.safeMode() && notifListenerOn(c);
        return setHidden(c, shouldHide);
    }

    /** 显式设置；DONT_KILL_APP 是关键，不能因为换桌面图标把守护进程一起杀掉。 */
    public static boolean setHidden(Context c, boolean hide) {
        if (hidden(c) == hide) return false;
        try {
            int state = hide ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    : PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
            c.getPackageManager().setComponentEnabledSetting(alias(c), state,
                    PackageManager.DONT_KILL_APP);
            Log.i(TAG, "launcher_icon " + (hide ? "hidden" : "restored"));
            return true;
        } catch (Throwable t) {
            // 某些定制桌面不给改组件状态；功能降级为「图标还在」，守护逻辑不能因此中断
            Log.w(TAG, "launcher_icon failed: " + t);
            return false;
        }
    }

    /** 与 MainActivity.notifOn() 同一判据；这里独立实现，避免为了读一个设置反向依赖 Activity。 */
    public static boolean notifListenerOn(Context c) {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            return s != null && s.contains(c.getPackageName());
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static ComponentName alias(Context c) {
        return new ComponentName(c, ALIAS);
    }
}
