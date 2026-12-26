import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Calendar;

/**
 * 首页与设置页的运行时补丁（默认包，供 smali 与 BoardBackdrop/BoxWallpaperPicker 调用）。
 *
 * 已清理 3.2.329 旧基线遗留的未引用代码（handleLaunchIntent / wireSettings / paintHomeChrome 等）。
 * 静态引用统一改用 WeakReference，防止设置页「立即重启」重建 Activity 时泄漏旧视图树或跳过深色重绘。
 */
public final class Extras {

    public static final String PREFS = "carlife_settings";

    private static WeakReference<Activity> navPaintedAct;
    private static BoardBackdrop lastBackdrop;
    private static WeakReference<View> backdropHostRef;

    private static String clockText;
    private static SpannableString clockSpannable;
    private static int clockMinute = -1;
    private static String dateText;
    private static int dateDay = -1;
    private static final String[] WEEK_DAYS = {"", "周日", "周一", "周二", "周三", "周四", "周五", "周六"};

    private static String trFps, trStatus;
    private static int trPanel = -1;

    private static float touchX;
    private static float touchY;

    private Extras() {
    }

    /** 首页背景层：深色等高线纹理（BoardBackdrop），挂到 statusPanel 并守住被 app 覆写的情况。 */
    public static void installBackdrop(final Activity a) {
        applyBackdrop(a);
        try {
            a.getWindow().getDecorView().postDelayed(new Runnable() {
                public void run() {
                    applyBackdrop(a);
                }
            }, 600L);
        } catch (Throwable ignored) {
        }
    }

    private static void applyBackdrop(Activity a) {
        if (a == null || a.isFinishing()) {
            return;
        }
        try {
            int sp = a.getResources().getIdentifier("statusPanel", "id", a.getPackageName());
            if (sp == 0) {
                android.util.Log.w("CarLifeExtras", "backdrop: statusPanel id missing");
                return;
            }
            final View panel = a.findViewById(sp);
            if (panel == null) {
                android.util.Log.w("CarLifeExtras", "backdrop: statusPanel not found");
                return;
            }
            View prevHost = backdropHostRef == null ? null : backdropHostRef.get();
            if (panel == prevHost && lastBackdrop != null) {
                // 已经挂过了：只刷新图，不再注册监听器，避免双监听互相 setBackgroundDrawable 死循环
                BoardBackdrop old = lastBackdrop;
                old.reload();
                if (panel.getBackground() != old) {
                    panel.setBackgroundDrawable(old);
                }
                return;
            }
            final BoardBackdrop bd = new BoardBackdrop(a);
            lastBackdrop = bd;
            backdropHostRef = new WeakReference<View>(panel);
            bd.setHost(panel);
            panel.setBackgroundDrawable(bd);

            panel.getViewTreeObserver().addOnPreDrawListener(
                    new ViewTreeObserver.OnPreDrawListener() {
                        public boolean onPreDraw() {
                            if (panel.getBackground() != bd) {
                                panel.setBackgroundDrawable(bd);
                            }
                            return true;
                        }
                    });
            final Runnable chrome = new Runnable() {
                public void run() {
                    tidyHeaderStub(a);
                    paintHeaderDot(a);
                    tintIcons(findById(a, "actionDock"), 0xFFE8EEF4);
                }
            };
            panel.postDelayed(chrome, 300L);
            panel.postDelayed(chrome, 1200L);
            final Runnable bright = new Runnable() {
                public void run() {
                    tintIcons(panel, 0xFFE8EEF4);
                }
            };
            panel.postDelayed(bright, 260L);
            panel.postDelayed(bright, 1100L);
            startChromeTicker(a, bd);
            android.util.Log.i("CarLifeExtras", "backdrop attached to statusPanel");
        } catch (Throwable t) {
            android.util.Log.e("CarLifeExtras", "backdrop failed", t);
        }
    }

    /**
     * 首页顶部的大时间：冒号弱化，分钟变了才重建字符串。
     */
    private static void paintClock(Activity a) {
        try {
            TextView c = (TextView) findById(a, "boxClock");
            if (c == null) {
                return;
            }
            Calendar cal = Calendar.getInstance();
            int m = cal.get(Calendar.MINUTE);
            if (m != clockMinute || clockSpannable == null) {
                clockMinute = m;
                int h = cal.get(Calendar.HOUR_OF_DAY);
                String hh = (h < 10 ? "0" : "") + h;
                String mm = (m < 10 ? "0" : "") + m;
                clockText = hh + ":" + mm;
                SpannableString ss = new SpannableString(clockText);
                int colon = hh.length();
                ss.setSpan(new ForegroundColorSpan(0xFF7C848C),
                        colon, colon + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                clockSpannable = ss;
            }
            if (!clockText.contentEquals(c.getText())) {
                c.setText(clockSpannable);
            }
            TextView dv = (TextView) findById(a, "boxDate");
            if (dv != null) {
                int doy = cal.get(Calendar.DAY_OF_YEAR);
                if (doy != dateDay || dateText == null) {
                    dateDay = doy;
                    int mon = cal.get(Calendar.MONTH) + 1;
                    int dom = cal.get(Calendar.DAY_OF_MONTH);
                    int dow = cal.get(Calendar.DAY_OF_WEEK);
                    String w = (dow >= 1 && dow <= 7) ? WEEK_DAYS[dow] : "";
                    dateText = mon + "月" + dom + "日 \u00b7 " + w;
                }
                if (!dateText.contentEquals(dv.getText())) {
                    dv.setText(dateText);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 断连取证日志：只在 fps / 状态文案 / 面板可见性变化时记录一条。 */
    private static void traceLink(Activity a) {
        try {
            TextView fps = (TextView) findById(a, "tvFps");
            TextView st = (TextView) findById(a, "tvHeaderStatus");
            View panel = findById(a, "statusPanel");
            if (fps == null || st == null || panel == null) {
                return;
            }
            String f = String.valueOf(fps.getText());
            String t = String.valueOf(st.getText());
            int p = panel.getVisibility();
            if (f.equals(trFps) && t.equals(trStatus) && p == trPanel) {
                return;
            }
            trFps = f;
            trStatus = t;
            trPanel = p;
            View surface = findById(a, "surfaceVideo");
            android.util.Log.i("CarLifeLink", "fps=[" + f + "] status=[" + t
                    + "] panelVis=" + p + " surfaceVis=" + (surface == null ? -1 : surface.getVisibility()));
        } catch (Throwable ignored) {
        }
    }

    private static void startChromeTicker(final Activity a, final BoardBackdrop bd) {
        final Runnable tick = new Runnable() {
            public void run() {
                if (a.isFinishing()) {
                    return;
                }
                try {
                    paintSettingsChrome(a);
                    tidyHeaderStub(a);
                    paintHeaderDot(a);
                    lockSwipeRow(a);
                    syncSwipePages(a);
                    paintSideNav(a);
                    com.mukele.carlife.box.SettingsNav.install(a);
                    bindWallpaperRow(a);
                    com.mukele.carlife.box.BoxBoot.tick(a);
                    traceLink(a);
                    paintClock(a);
                    bd.applyModeFromPrefs();
                } catch (Throwable ignored) {
                }
                a.getWindow().getDecorView().postDelayed(this, 600L);
            }
        };
        a.getWindow().getDecorView().postDelayed(tick, 400L);
    }

    /** 设置页左栏与背景在运行时刷成 endfield 深色，按 Activity 实例判重防止重启后跳过。 */
    private static void paintSettingsChrome(Activity a) {
        try {
            View settings = findById(a, "settingsHost");
            boolean shown = settings != null && settings.isShown();
            if (!shown) {
                navPaintedAct = null;
                return;
            }
            if (navPaintedAct != null && navPaintedAct.get() == a) {
                return;
            }
            View nav = findById(a, "navScroll");
            if (nav == null) {
                return;
            }
            ViewGroup panel = (nav.getParent() instanceof ViewGroup) ? (ViewGroup) nav.getParent() : null;
            if (panel != null) {
                panel.setBackgroundColor(0xFF171A1C);
            }
            nav.setBackgroundColor(0xFF171A1C);
            recolor(nav);
            int wall = a.getResources().getIdentifier("bgWallpaper", "id", a.getPackageName());
            int terrain = a.getResources().getIdentifier("terrain_map", "drawable", a.getPackageName());
            if (wall != 0 && terrain != 0) {
                View w = a.findViewById(wall);
                if (w instanceof ImageView) {
                    ImageView iv = (ImageView) w;
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setImageResource(terrain);
                    iv.setColorFilter(0x66000000);
                }
            }
            endfieldPills(a, (ViewGroup) settings);
            navPaintedAct = new WeakReference<Activity>(a);
        } catch (Throwable ignored) {
        }
    }

    private static void recolor(View v) {
        if (v.isSelected()) {
            v.setBackgroundColor(0xFF2A3034);
        }
        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            if (v.isSelected()) {
                tv.setTextColor(0xFFB8FF3D);
                tv.setTypeface(null, android.graphics.Typeface.BOLD);
            } else if (tv.getTextSize() < 30f) {
                tv.setTextColor(0xFFA3A3A3);
            } else {
                tv.setTextColor(0xFFEDEDED);
            }
        } else if (v instanceof ImageView) {
            ((ImageView) v).setColorFilter(0xFFEDEDED, android.graphics.PorterDuff.Mode.SRC_IN);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                recolor(g.getChildAt(i));
            }
        }
    }

    private static void tidyHeaderStub(Activity a) {
        try {
            View status = findById(a, "tvHeaderStatus");
            String s = (status instanceof TextView)
                    ? ((TextView) status).getText().toString() : "";
            if (status instanceof TextView && s.trim().isEmpty()) {
                ((TextView) status).setText("等待连接");
                s = "等待连接";
            }
            boolean idle = s.contains("搜索") || s.contains("等待") || s.isEmpty();
            int vis = idle ? View.GONE : View.VISIBLE;
            View p = findById(a, "tvProtocol");
            View f = findById(a, "tvFps");
            String pt = (p instanceof TextView)
                    ? ((TextView) p).getText().toString() : "";
            if (p != null) {
                p.setVisibility(vis);
            }
            if (f != null) {
                f.setVisibility(vis);
            }
            View bar = findById(a, "headerBar");
            if (bar != null) {
                bar.setVisibility(View.VISIBLE);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void paintHeaderDot(Activity a) {
        try {
            View dot = findById(a, "headerDot");
            View status = findById(a, "tvHeaderStatus");
            if (dot == null) {
                return;
            }
            String s = (status instanceof TextView)
                    ? ((TextView) status).getText().toString() : "";
            boolean idle = s.contains("搜索") || s.contains("等待") || s.isEmpty();
            int color = idle ? 0xFFEBB24C : 0xFF1B3AC8;
            Drawable bg = dot.getBackground();
            if (bg instanceof android.graphics.drawable.GradientDrawable) {
                ((android.graphics.drawable.GradientDrawable) bg).setColor(color);
            } else {
                dot.setBackgroundColor(color);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void paintSideNav(Activity a) {
        int cur = modeIndex(a);
        String[] navs = {"sideNavWifi", "sideNavCable", "sideNavP2p"};
        String[] texts = {"sideTxtWifi", "sideTxtCable", "sideTxtP2p"};
        String[] bars = {"sideBarWifi", "sideBarCable", "sideBarP2p"};
        for (int i = 0; i < navs.length; i++) {
            View nav = findById(a, navs[i]);
            if (nav != null) {
                nav.setBackgroundColor(i == cur ? 0x332A3034 : 0x00000000);
            }
            View txt = findById(a, texts[i]);
            if (txt instanceof TextView) {
                TextView t = (TextView) txt;
                t.setTextColor(i == cur ? 0xFFB8FF3D : 0xFFA3A3A3);
                t.setTypeface(t.getTypeface(),
                        i == cur ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            }
            View bar = findById(a, bars[i]);
            if (bar != null && bar.getVisibility() == View.VISIBLE) {
                bar.setBackgroundColor(0xFFB8FF3D);
            }
        }
    }

    private static void endfieldPills(Activity a, ViewGroup group) {
        int pill = a.getResources().getIdentifier("statusPill", "id", a.getPackageName());
        if (pill == 0) {
            return;
        }
        View v = group.findViewById(pill);
        if (v == null) {
            return;
        }
        float den = a.getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        d.setCornerRadius(0f);
        d.setColor(0xFF2A3034);
        d.setStroke(Math.round(den), 0xFF323A3F);
        v.setBackgroundDrawable(d);
    }

    private static void lockSwipeRow(Activity a) {
        final View row = findById(a, "swipeRow");
        if (row == null || row.getTag() != null) {
            return;
        }
        row.setTag("box-locked");
        row.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    touchX = e.getX();
                    touchY = e.getY();
                    return false;
                }
                if (act == MotionEvent.ACTION_MOVE) {
                    float dx = Math.abs(e.getX() - touchX);
                    float dy = Math.abs(e.getY() - touchY);
                    return dx > dy && dx > 24;
                }
                return false;
            }
        });
    }

    private static void syncSwipePages(Activity a) {
        int cur = modeIndex(a);
        String[] pages = {"swWifiPage", "swCablePage", "swP2pPage"};
        View row = findById(a, "swipeRow");
        if (row == null) {
            return;
        }
        for (int i = 0; i < pages.length; i++) {
            View p = findById(a, pages[i]);
            if (p == null) {
                continue;
            }
            int want = i == cur ? View.VISIBLE : View.INVISIBLE;
            if (p.getVisibility() != want) {
                p.setVisibility(want);
            }
        }
    }

    public static void refreshBackdrop(Activity a) {
        try {
            if (lastBackdrop != null) {
                lastBackdrop.reload();
                return;
            }
            applyBackdrop(a);
        } catch (Throwable ignored) {
        }
    }

    private static void bindWallpaperRow(final Activity a) {
        final View row = findById(a, "rowWallpaperLocal");
        if (row != null && row.getTag() == null) {
            row.setTag("box-bound");
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    BoxWallpaperPicker.show(a);
                }
            });
        }
        final View reset = findById(a, "rowWallpaperReset");
        if (reset != null && reset.getTag() == null) {
            reset.setTag("box-reset-bound");
            reset.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    a.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .remove("box_wallpaper")
                            .remove("wallpaper_path")
                            .apply();
                    refreshBackdrop(a);
                    com.mukele.carlife.box.BoxToast.show(a, "已恢复默认壁纸");
                }
            });
        }
    }

    private static int modeIndex(Activity a) {
        String m = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("connection_mode", "wifi");
        if ("cable".equals(m)) {
            return 1;
        }
        if ("p2p".equals(m)) {
            return 2;
        }
        return 0;
    }

    private static View findById(Activity a, String name) {
        int id = a.getResources().getIdentifier(name, "id", a.getPackageName());
        return id == 0 ? null : a.findViewById(id);
    }

    /** 给一棵子树里的 ImageView 上色（跳过带 cfl_box* 标记的盒子卡片子树）。 */
    public static void tintIcons(View root, final int color) {
        if (root == null) {
            return;
        }
        Object tag = root.getTag();
        if (tag instanceof String && ((String) tag).startsWith("cfl_box")) {
            return;
        }
        if (root instanceof ImageView) {
            ((ImageView) root).setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                tintIcons(g.getChildAt(i), color);
            }
        }
    }
}
