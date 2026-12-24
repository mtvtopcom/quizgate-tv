package app.quizgate.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

/**
 * 1.8.1：把 1.7.1–1.8.0「隐藏图标」遗留在包管理器里的桌面入口禁用状态改回可用。
 *
 * <p>那个功能在守护期间禁用 {@code .LauncherEntry} 隐藏桌面图标；Android 会把组件启停
 * 持久化，所以 1.8.1 删掉功能还不够——旧机器升级后必须显式改回 ENABLED，否则图标不会回来。
 * 保留 alias 本身作正常桌面入口，这里只做状态修复。
 */
final class LauncherEntryRestore {
    private static final String TAG = "QuizGate";
    private static final String ALIAS = "app.quizgate.tv.LauncherEntry";

    private LauncherEntryRestore() {}

    static void restore(Context c) {
        try {
            ComponentName cn = new ComponentName(c, ALIAS);
            PackageManager pm = c.getPackageManager();
            int st = pm.getComponentEnabledSetting(cn);
            if (st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP);
                Log.i(TAG, "launcher_entry_restored");
            }
        } catch (Throwable t) {
            Log.w(TAG, "launcher_entry_restore failed: " + t);
        }
    }
}
