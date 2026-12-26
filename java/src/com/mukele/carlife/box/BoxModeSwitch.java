package com.mukele.carlife.box;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.UsbAccessory;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.HashMap;

/**
 * 首页「自动 / 无线 / 有线 / 直连」切换。
 *
 * 切换动作仍派发给 CarLife 原生的 sideNavWifi / sideNavCable / sideNavP2p（三套布局同在视图树里），
 * 避免破坏原生状态机与 connection_mode 白名单。
 *
 * 「自动」模式（独立偏好 box_conn_auto）：
 *   - 平时停留在上次使用的无线模式（box_last_wireless_mode，默认 "wifi" 热点）；
 *   - 检测到手机或 AOA USB 设备接入时，自动切到有线（cable）；
 *   - 拔线且总线上无手机/AOA 设备时，自动切回上次使用的无线模式（默认热点）；
 *   - 用户手动点击「无线 / 有线 / 直连」时，自动关闭「自动」。
 */
public final class BoxModeSwitch {

    private static final String[][] BTN_GROUPS = {
            {"homeModeAuto", "homeModeWireless", "homeModeCable", "homeModeP2p"},
            {"swipeModeAuto", "swipeModeWireless", "swipeModeCable", "swipeModeP2p"},
    };
    private static final String[] SIDE_IDS = {null, "sideNavWifi", "sideNavCable", "sideNavP2p"};
    private static final String PREFS = "carlife_settings";
    private static final String KEY_MODE = "connection_mode";
    private static final String KEY_AUTO = "box_conn_auto";
    private static final String KEY_LAST_WIRELESS = "box_last_wireless_mode";

    /** 与 c0.smali 一致的手机厂商 VID 白名单（18 家）。 */
    private static final int[] PHONE_VIDS = {
            0x18d1, 0x2717, 0x12d1, 0x339b, 0x2d95, 0x22d9,
            0x2a70, 0x2a45, 0x04e8, 0x0bb4, 0x22b8, 0x0fce,
            0x17ef, 0x19d2, 0x0a8d, 0x1314, 0x1742, 0x183d,
    };

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static String lastStateKey = "";
    private static WeakReference<Activity> hostRef;
    private static BroadcastReceiver usbReceiver;

    private BoxModeSwitch() {
    }

    public static void attach(final Activity a) {
        if (a == null) {
            return;
        }
        hostRef = new WeakReference<>(a);
        a.getWindow().getDecorView().post(new Runnable() {
            public void run() {
                bind(a);
                registerUsb(a);
                refresh(a);
                if (isAuto(a)) {
                    syncAuto(a, false);
                }
                watch(a);
            }
        });
    }

    private static void bind(final Activity a) {
        for (String[] group : BTN_GROUPS) {
            for (int i = 0; i < group.length; i++) {
                final int idx = i;
                final View btn = find(a, group[i]);
                if (btn == null) {
                    continue;
                }
                btn.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        SharedPreferences sp = prefs(a);
                        if (idx == 0) {
                            String cur = currentMode(a);
                            SharedPreferences.Editor ed = sp.edit().putBoolean(KEY_AUTO, true);
                            if ("wifi".equals(cur) || "p2p".equals(cur)) {
                                ed.putString(KEY_LAST_WIRELESS, cur);
                            }
                            ed.apply();
                            syncAuto(a, true);
                            refresh(a);
                            return;
                        }
                        String target = modeOf(idx);
                        SharedPreferences.Editor ed = sp.edit().putBoolean(KEY_AUTO, false);
                        if ("wifi".equals(target) || "p2p".equals(target)) {
                            ed.putString(KEY_LAST_WIRELESS, target);
                        }
                        ed.apply();
                        triggerSide(a, target);
                        HANDLER.postDelayed(new Runnable() {
                            public void run() {
                                refresh(a);
                            }
                        }, 300L);
                    }
                });
            }
        }
        View row = find(a, "homeModeRow");
        if (row != null) {
            row.setBackgroundDrawable(BoxUi.panel(BoxUi.CHIP, BoxUi.RULE));
        }
    }

    private static void registerUsb(final Activity a) {
        if (usbReceiver != null) {
            return;
        }
        final Context appCtx = a.getApplicationContext();
        usbReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) {
                    return;
                }
                Activity host = hostRef == null ? null : hostRef.get();
                if (host == null || host.isFinishing() || !isAuto(host)) {
                    return;
                }
                String action = intent.getAction();
                if (UsbManager.ACTION_USB_ACCESSORY_ATTACHED.equals(action)) {
                    switchToCable(host);
                } else if (UsbManager.ACTION_USB_ACCESSORY_DETACHED.equals(action)) {
                    scheduleDetachFallback();
                } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                    UsbDevice dev = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                    if (dev != null && isPhoneOrAoa(dev)) {
                        switchToCable(host);
                    }
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                    UsbDevice dev = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                    if (dev != null && isPhoneOrAoa(dev)) {
                        scheduleDetachFallback();
                    }
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(usbReceiver, f, 4 /* RECEIVER_NOT_EXPORTED */);
            } else {
                appCtx.registerReceiver(usbReceiver, f);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void scheduleDetachFallback() {
        HANDLER.postDelayed(new Runnable() {
            public void run() {
                Activity h = hostRef == null ? null : hostRef.get();
                if (h != null && !h.isFinishing() && isAuto(h) && !hasPhoneUsb(h)) {
                    switchToWireless(h);
                }
            }
        }, 400L);
    }

    private static void syncAuto(Activity a, boolean showToast) {
        if (hasPhoneUsb(a)) {
            if (!"cable".equals(currentMode(a))) {
                switchToCable(a);
            } else if (showToast) {
                BoxToast.show(a, "已开启自动：当前检测到 USB，保持有线");
            }
        } else {
            String target = lastWireless(a);
            if (!target.equals(currentMode(a))) {
                switchToWireless(a);
            } else if (showToast) {
                BoxToast.show(a, "已开启自动：未插线时使用" + labelOfMode(target));
            }
        }
    }

    private static void switchToCable(Activity a) {
        if ("cable".equals(currentMode(a))) {
            return;
        }
        String cur = currentMode(a);
        if ("wifi".equals(cur) || "p2p".equals(cur)) {
            prefs(a).edit().putString(KEY_LAST_WIRELESS, cur).apply();
        }
        if (triggerSide(a, "cable")) {
            BoxToast.show(a, "检测到 USB，自动切换为有线");
            HANDLER.postDelayed(new Runnable() {
                public void run() {
                    Activity h = hostRef == null ? null : hostRef.get();
                    if (h != null && !h.isFinishing()) {
                        refresh(h);
                    }
                }
            }, 300L);
        }
    }

    private static void switchToWireless(Activity a) {
        String target = lastWireless(a);
        if (target.equals(currentMode(a))) {
            return;
        }
        if (triggerSide(a, target)) {
            BoxToast.show(a, "USB 已断开，自动切回" + labelOfMode(target));
            HANDLER.postDelayed(new Runnable() {
                public void run() {
                    Activity h = hostRef == null ? null : hostRef.get();
                    if (h != null && !h.isFinishing()) {
                        refresh(h);
                    }
                }
            }, 300L);
        }
    }

    private static boolean triggerSide(Activity a, String mode) {
        int idx = "wifi".equals(mode) ? 1 : ("cable".equals(mode) ? 2 : 3);
        View side = find(a, SIDE_IDS[idx]);
        if (side == null) {
            BoxToast.show(a, "切换入口不可用（该布局未加载）");
            return false;
        }
        side.performClick();
        return true;
    }

    private static void refresh(Activity a) {
        boolean auto = isAuto(a);
        String mode = currentMode(a);
        lastStateKey = (auto ? "auto:" : "manual:") + mode;
        for (String[] group : BTN_GROUPS) {
            for (int i = 0; i < group.length; i++) {
                View v = find(a, group[i]);
                if (!(v instanceof TextView)) {
                    continue;
                }
                TextView t = (TextView) v;
                boolean on = auto ? (i == 0) : modeOf(i).equals(mode);
                t.setTextColor(on ? BoxUi.SIGNAL : BoxUi.MUTED);
                t.setGravity(Gravity.CENTER);
                t.setTypeface(t.getTypeface(), on
                        ? android.graphics.Typeface.BOLD
                        : android.graphics.Typeface.NORMAL);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(0f);
                bg.setColor(on ? BoxUi.PANEL : 0x00000000);
                t.setBackgroundDrawable(bg);
            }
        }
    }

    private static void watch(final Activity a) {
        HANDLER.postDelayed(new Runnable() {
            public void run() {
                View first = find(a, BTN_GROUPS[0][0]);
                if (first == null || first.getWindowToken() == null) {
                    return;
                }
                String key = (isAuto(a) ? "auto:" : "manual:") + currentMode(a);
                if (!key.equals(lastStateKey)) {
                    refresh(a);
                }
                HANDLER.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    private static boolean hasPhoneUsb(Context c) {
        try {
            UsbManager um = (UsbManager) c.getSystemService(Context.USB_SERVICE);
            if (um == null) {
                return false;
            }
            UsbAccessory[] accs = um.getAccessoryList();
            if (accs != null && accs.length > 0) {
                return true;
            }
            HashMap<String, UsbDevice> list = um.getDeviceList();
            if (list == null) {
                return false;
            }
            for (UsbDevice d : list.values()) {
                if (d != null && isPhoneOrAoa(d)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isPhoneOrAoa(UsbDevice d) {
        int vid = d.getVendorId();
        int pid = d.getProductId();
        // AOA accessory mode
        if (vid == 0x18d1 && ((pid >= 0x2d00 && pid < 0x2d06) || (pid >= 0x4e11 && pid < 0x4e13))) {
            return true;
        }
        boolean known = false;
        for (int v : PHONE_VIDS) {
            if (vid == v) {
                known = true;
                break;
            }
        }
        if (!known) {
            return false;
        }
        // Exclude HID / mass storage / USB hub
        int cls = d.getDeviceClass();
        if (cls == 3 || cls == 8 || cls == 9) {
            return false;
        }
        try {
            if (d.getInterfaceCount() >= 1) {
                UsbInterface iface = d.getInterface(0);
                if (iface != null && iface.getInterfaceClass() == 8) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean isAuto(Context c) {
        return prefs(c).getBoolean(KEY_AUTO, false);
    }

    private static String lastWireless(Context c) {
        String v = prefs(c).getString(KEY_LAST_WIRELESS, "wifi");
        return "p2p".equals(v) ? "p2p" : "wifi";
    }

    private static String currentMode(Context c) {
        String v = prefs(c).getString(KEY_MODE, "");
        return (v == null || v.length() == 0) ? "wifi" : v;
    }

    private static String modeOf(int index) {
        if (index == 1) {
            return "wifi";
        }
        if (index == 2) {
            return "cable";
        }
        if (index == 3) {
            return "p2p";
        }
        return "auto";
    }

    private static String labelOfMode(String mode) {
        return "p2p".equals(mode) ? "WLAN 直连" : "热点";
    }

    private static View find(Activity a, String idName) {
        int id = a.getResources().getIdentifier(idName, "id", a.getPackageName());
        return id == 0 ? null : a.findViewById(id);
    }
}
