package com.doubao.syswlanswitch;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * v3：让 HyperOS / MIUI 手机管家(com.miui.securitycenter) 的“应用信息 → 联网方式”
 * 对独立 UID 的系统应用也显示并可操作 WLAN 开关。
 *
 * 仅对“FLAG_SYSTEM 且独占 UID”的系统应用生效；与 android.uid.system 等共享 UID 的
 * 核心系统应用保持原样（底层 FirewallService 会对同 UID 全部包写规则，放开共享 UID 会
 * 误伤 SystemUI/Settings 等几十个系统包）。
 *
 * 实现：
 * 1) hook miuix.appcompat.app.AlertDialog$Builder.setMultiChoiceItems：
 *    在系统应用弹窗的选项前插入 "WLAN" 项，勾选状态取 G0(B0)，点击事件映射回原 listener
 *    （原 listener 在系统应用分支下把 index0 映射为 E0/卡1、index1 映射为 F0/卡2）。
 * 2) hook ApplicationsDetailsActivity.Z2() 摘要：独立 UID 系统应用且 WLAN 允许时，
 *    在摘要前补上 WLAN。
 */
public class Hook implements IXposedHookLoadPackage {

    private static final String TAG = "SysWlanSwitch";
    private static final String SECURITY_CENTER_PKG = "com.miui.securitycenter";
    private static final String TARGET_ACTIVITY = "com.miui.appmanager.ApplicationsDetailsActivity";
    private static final String DIALOG_BUILDER = "miuix.appcompat.app.AlertDialog$Builder";

    @Override
    public void handleLoadPackage(LoadPackageParam lpparam) throws Throwable {
        if (!SECURITY_CENTER_PKG.equals(lpparam.packageName)) {
            return;
        }
        Log.i(TAG, "handleLoadPackage: " + lpparam.packageName + " process=" + lpparam.processName);
        try {
            Class<?> actCls = XposedHelpers.findClass(TARGET_ACTIVITY, lpparam.classLoader);
            Log.i(TAG, "found class: " + actCls);
            hookSummary(actCls);
            hookDialogBuilder(lpparam.classLoader);
            Log.i(TAG, "hooks installed (summary + dialog)");
        } catch (Throwable t) {
            Log.e(TAG, "hook install failed", t);
        }
    }

    /** 是否为“独占 UID 的系统应用” */
    private static boolean shouldUnlock(Activity activity) {
        try {
            if (activity == null || !TARGET_ACTIVITY.equals(activity.getClass().getName())) {
                return false;
            }
            Intent intent = activity.getIntent();
            String pkg = intent != null ? intent.getStringExtra("package_name") : null;
            if (pkg == null || pkg.isEmpty()) {
                return false;
            }
            PackageManager pm = activity.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0) {
                return false;
            }
            String[] sameUid = pm.getPackagesForUid(ai.uid);
            int n = sameUid == null ? 0 : sameUid.length;
            return n <= 1;
        } catch (Throwable t) {
            Log.e(TAG, "shouldUnlock error", t);
            return false;
        }
    }

    private static Activity unwrapActivity(Context ctx) {
        Context c = ctx;
        for (int i = 0; i < 6 && c != null; i++) {
            if (c instanceof Activity) {
                return (Activity) c;
            }
            if (!(c instanceof ContextWrapper)) {
                return null;
            }
            Context base = ((ContextWrapper) c).getBaseContext();
            if (base == null || base == c) {
                return null;
            }
            c = base;
        }
        return null;
    }

    private static String getStringRes(Activity a, String name, String fallback) {
        try {
            int id = a.getResources().getIdentifier(name, "string", SECURITY_CENTER_PKG);
            if (id != 0) {
                return a.getString(id);
            }
        } catch (Throwable t) {
            Log.e(TAG, "getStringRes " + name + " error", t);
        }
        return fallback;
    }

    /** hook 摘要 Z2()，为独立 UID 系统应用补上 WLAN */
    private static void hookSummary(Class<?> actCls) {
        XposedHelpers.findAndHookMethod(actCls, "Z2", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                try {
                    Object self = param.thisObject;
                    if (!(self instanceof Activity)) {
                        return;
                    }
                    Activity activity = (Activity) self;
                    if (!shouldUnlock(activity)) {
                        return;
                    }
                    boolean B0 = XposedHelpers.getBooleanField(self, "B0");
                    boolean C0 = XposedHelpers.getBooleanField(self, "C0");
                    boolean D0 = XposedHelpers.getBooleanField(self, "D0");
                    String wifi = getStringRes(activity, "app_manager_net_wifi", "WLAN");
                    String sep = getStringRes(activity, "app_manger_des_separator", "、");
                    String orig = (String) param.getResult();
                    if (!C0 && !D0) {
                        if (B0) {
                            param.setResult(wifi);
                        } else {
                            param.setResult(getStringRes(activity, "app_manager_disable", orig));
                        }
                        return;
                    }
                    if (B0) {
                        if (orig == null || orig.length() == 0) {
                            param.setResult(wifi);
                        } else if (!orig.startsWith(wifi)) {
                            param.setResult(wifi + sep + orig);
                        }
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "Z2 hook error", t);
                }
            }
        });
    }

    /** hook miuix AlertDialog.Builder.setMultiChoiceItems，在系统应用弹窗中插入 WLAN 项 */
    private static void hookDialogBuilder(ClassLoader cl) {
        Class<?> builderCls = XposedHelpers.findClass(DIALOG_BUILDER, cl);
        XposedHelpers.findAndHookMethod(builderCls, "setMultiChoiceItems",
                CharSequence[].class, boolean[].class, DialogInterface.OnMultiChoiceClickListener.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                        try {
                            Object builder = param.thisObject;
                            Object ctxObj = XposedHelpers.callMethod(builder, "getContext");
                            if (!(ctxObj instanceof Context)) {
                                return;
                            }
                            Activity activity = unwrapActivity((Context) ctxObj);
                            if (activity == null || !shouldUnlock(activity)) {
                                return;
                            }
                            CharSequence[] items = (CharSequence[]) param.args[0];
                            boolean[] checked = (boolean[]) param.args[1];
                            DialogInterface.OnMultiChoiceClickListener orig =
                                    (DialogInterface.OnMultiChoiceClickListener) param.args[2];
                            if (items == null || checked == null || items.length == 0
                                    || checked.length != items.length) {
                                return;
                            }
                            String wifi = getStringRes(activity, "app_manager_net_wifi", "WLAN");
                            if (wifi.contentEquals(items[0])) {
                                return;
                            }
                            boolean wifiChecked;
                            try {
                                wifiChecked = XposedHelpers.getBooleanField(activity, "G0");
                            } catch (Throwable t) {
                                wifiChecked = XposedHelpers.getBooleanField(activity, "B0");
                            }
                            CharSequence[] newItems = new CharSequence[items.length + 1];
                            boolean[] newChecked = new boolean[checked.length + 1];
                            newItems[0] = wifi;
                            newChecked[0] = wifiChecked;
                            System.arraycopy(items, 0, newItems, 1, items.length);
                            System.arraycopy(checked, 0, newChecked, 1, checked.length);

                            final Activity act = activity;
                            DialogInterface.OnMultiChoiceClickListener wrapper =
                                    new DialogInterface.OnMultiChoiceClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which, boolean isChecked) {
                                            if (which == 0) {
                                                XposedHelpers.setBooleanField(act, "G0", isChecked);
                                                Log.i(TAG, "WLAN toggled -> G0=" + isChecked);
                                                return;
                                            }
                                            if (orig != null) {
                                                orig.onClick(dialog, which - 1, isChecked);
                                            }
                                        }
                                    };
                            param.args[0] = newItems;
                            param.args[1] = newChecked;
                            param.args[2] = wrapper;
                            Log.i(TAG, "dialog WLAN option added pkg="
                                    + activity.getIntent().getStringExtra("package_name")
                                    + " items=" + items.length + " wifiChecked=" + wifiChecked);
                        } catch (Throwable t) {
                            Log.e(TAG, "setMultiChoiceItems hook error", t);
                        }
                    }
                });
    }
}