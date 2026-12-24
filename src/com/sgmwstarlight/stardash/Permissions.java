package com.sgmwstarlight.stardash;

import android.Manifest;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which of the permissions the app relies on are missing. Installs done with a Windows shell often skip
 * the README's grant step (its quoted multi-line command does not run there), which left one user with
 * "open failed: ENOENT" because the recording folder could not be created.
 */
final class Permissions {
    private static final String PKG = "com.sgmwstarlight.stardash";

    /** One missing permission: what breaks without it, and a one-line command that grants it. */
    static final class Missing {
        final String permission, label, effect, command;
        /** True when the system permission dialog can grant it (dangerous permissions). */
        final boolean runtime;

        Missing(String permission, String label, String effect, String command, boolean runtime) {
            this.permission = permission;
            this.label = label;
            this.effect = effect;
            this.command = command;
            this.runtime = runtime;
        }
    }

    private static final String[][] NEEDED = {
            {Manifest.permission.WRITE_EXTERNAL_STORAGE, "存储", "无法保存录像"},
            {Manifest.permission.READ_EXTERNAL_STORAGE, "存储（读取）", "无法回放录像"},
            {"android.car.permission.CAR_SPEED", "车速", "信息栏不显示车速，悬浮画面和停车判断不准"},
            {"android.car.permission.CAR_INFO", "车辆信息", "信息栏部分状态不显示"},
            {"android.car.permission.CAR_POWERTRAIN", "档位", "信息栏不显示档位，悬浮画面和停车判断不准"},
    };

    private Permissions() {
    }

    static List<Missing> missing(Context c) {
        List<Missing> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        for (String[] n : NEEDED) {
            if (c.checkSelfPermission(n[0]) == PackageManager.PERMISSION_GRANTED) continue;
            boolean runtime = false;
            try {
                PermissionInfo info = pm.getPermissionInfo(n[0], 0);
                runtime = (info.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS;
            } catch (PackageManager.NameNotFoundException e) {
                continue; // not defined on this system, nothing to grant
            }
            out.add(new Missing(n[0], n[1], n[2], "adb shell pm grant " + PKG + " " + n[0], runtime));
        }
        if (!Settings.canDrawOverlays(c)) {
            out.add(new Missing(null, "悬浮窗", "不显示转向/刹车悬浮画面和状态栏录像图标",
                    "adb shell appops set " + PKG + " SYSTEM_ALERT_WINDOW allow", false));
        }
        return out;
    }

    /**
     * Grants what is missing through the head unit's own adb (see RootShell), so owners need no computer.
     * Also allows usage access (home-screen icon tint), which the card does not list. Returns how many
     * permissions are still missing afterwards. Blocking; call off the main thread.
     */
    static int autoGrant(Context c) {
        try {
            return grantMissing(c);
        } finally {
            autoGrantDone = true;
        }
    }

    /** False until the first automatic attempt after the app started has finished. */
    static volatile boolean autoGrantDone;

    private static synchronized int grantMissing(Context c) {
        List<Missing> list = missing(c);
        StringBuilder cmd = new StringBuilder();
        for (Missing m : list) {
            cmd.append(m.command.replaceFirst("^adb shell ", "")).append("; ");
        }
        if (!usageAllowed(c)) cmd.append("appops set ").append(PKG).append(" GET_USAGE_STATS allow; ");
        if (cmd.length() == 0) return 0;
        RootShell.Result r = RootShell.run(cmd.toString(), 30);
        int left = missing(c).size();
        Log.i("StarDash", "auto grant (" + list.size() + " missing): " + (r.code == -1 ? r.out : "done")
                + ", still missing " + left);
        return left;
    }

    private static boolean usageAllowed(Context c) {
        AppOpsManager ops = c.getSystemService(AppOpsManager.class);
        if (ops == null) return true;
        String op = AppOpsManager.OPSTR_GET_USAGE_STATS, pkg = c.getPackageName();
        // unsafeCheckOpNoThrow is new in Android 10; calling it on Android 9 head units crashed the app at launch.
        int mode = Build.VERSION.SDK_INT >= 29 ? ops.unsafeCheckOpNoThrow(op, Process.myUid(), pkg)
                : ops.checkOpNoThrow(op, Process.myUid(), pkg);
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    /** Every permission the app uses and whether it has it, for the log. */
    static Map<String, String> status(Context c) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String[] n : NEEDED) {
            boolean has = c.checkSelfPermission(n[0]) == PackageManager.PERMISSION_GRANTED;
            String state = has ? "已允许" : "未允许（" + n[2] + "）";
            if (!has) {
                try {
                    c.getPackageManager().getPermissionInfo(n[0], 0);
                } catch (PackageManager.NameNotFoundException e) {
                    state = "这台车机没有这项权限";
                }
            }
            out.put(n[1], state);
        }
        out.put("悬浮窗", Settings.canDrawOverlays(c) ? "已允许" : "未允许");
        out.put("使用情况访问", usageAllowed(c) ? "已允许" : "未允许");
        return out;
    }

    static boolean storageMissing(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED;
    }

    /** Permissions from {@code list} that the system dialog can grant. */
    static String[] runtime(List<Missing> list) {
        List<String> out = new ArrayList<>();
        for (Missing m : list) if (m.runtime) out.add(m.permission);
        return out.toArray(new String[0]);
    }
}
