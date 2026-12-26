package com.mukele.carlife.box;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;

/**
 * 盒子模块自己的视觉构件与小工具。
 *
 * 色值不发明新的一套，直接用 CarLife mod31 那版的 endfield dark token
 * （panel/rule/ink/muted + 一个 signal lime），这样新加的卡片、选择器、管理页
 * 跟待机页连接卡是同一套颜色，不会出现"外挂了一个第三方界面"的感觉。
 */
public final class BoxUi {

    private static volatile Method u0Method;
    private static volatile boolean u0Resolved;

    /**
     * 自动 UI 缩放百分比（w6.smali 与 w5.smali 共用的唯一事实源）：
     * - 带鱼屏 1920×720 且 dpi <= 160：沿用原版目标 280dpi
     * - 常规低 DPI 车机（如 1280×720 @ 160dpi）：目标 224dpi（160dpi → 140%）
     * - 其余（含 240dpi 模拟器/高密度屏）：保持 100%
     */
    public static int autoScalePercent(int longSide, int shortSide, int sysDpi) {
        if (sysDpi <= 0) {
            return 100;
        }
        int pct;
        if (longSide == 1920 && shortSide == 720 && sysDpi <= 160) {
            pct = 28000 / sysDpi;
        } else if (sysDpi < 224) {
            pct = Math.round(22400f / sysDpi);
        } else {
            return 100;
        }
        if (pct < 50) {
            return 50;
        }
        if (pct > 200) {
            return 200;
        }
        return pct;
    }

    /**
     * 获取与 CarLife 原生一致的缩放 ConfigurationContext（反射调用 Lw6;->U0）。
     * 构造 Dialog 仍须传真实 Activity 以保留窗口 token，内部视图与 dp() 使用此 Context。
     */
    public static Context scaled(Context c) {
        if (c == null) {
            return null;
        }
        try {
            Method m = u0Method;
            if (!u0Resolved) {
                synchronized (BoxUi.class) {
                    if (!u0Resolved) {
                        u0Method = Class.forName("w6").getMethod("U0", Context.class);
                        u0Resolved = true;
                    }
                }
                m = u0Method;
            }
            if (m != null) {
                Object res = m.invoke(null, c);
                if (res instanceof Context) {
                    return (Context) res;
                }
            }
        } catch (Throwable ignored) {
        }
        return c;
    }

    public static float scaledDensity(Context c) {
        Context ui = scaled(c);
        return ui.getResources().getDisplayMetrics().density;
    }

    public static int screenWidthPx(Activity a) {
        try {
            View dv = a.getWindow().getDecorView();
            if (dv != null && dv.getWidth() > 0) {
                return dv.getWidth();
            }
        } catch (Throwable ignored) {
        }
        try {
            DisplayMetrics dm = new DisplayMetrics();
            a.getWindowManager().getDefaultDisplay().getMetrics(dm);
            if (dm.widthPixels > 0) {
                return dm.widthPixels;
            }
        } catch (Throwable ignored) {
        }
        return a.getResources().getDisplayMetrics().widthPixels;
    }

    public static int screenHeightPx(Activity a) {
        try {
            View dv = a.getWindow().getDecorView();
            if (dv != null && dv.getHeight() > 0) {
                return dv.getHeight();
            }
        } catch (Throwable ignored) {
        }
        try {
            DisplayMetrics dm = new DisplayMetrics();
            a.getWindowManager().getDefaultDisplay().getMetrics(dm);
            if (dm.heightPixels > 0) {
                return dm.heightPixels;
            }
        } catch (Throwable ignored) {
        }
        return a.getResources().getDisplayMetrics().heightPixels;
    }

    /**
     * 弹窗也按宿主 Activity 那样全屏、隐藏系统栏。
     *
     * Dialog 是独立 window，不继承 Activity 的 SYSTEM_UI_FLAG —— 不显式设置的话，
     * 弹窗一出现系统状态栏/导航栏就被带出来，盖在界面顶部（实测截图里顶部那条时间/电量就是这样）。
     */
    public static void fullscreen(Dialog d) {
        try {
            Window w = d.getWindow();
            if (w == null) {
                return;
            }
            w.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } catch (Throwable ignored) {
        }
    }


    /** 待机页卡片：endfield dark 的 panel。不透明，因为地面是更暗的 #171A1C 等高线。 */
    public static final int PANEL = 0xFF1F2326;
    /** 弹窗 / 管理页底：与卡片同值即可，保留名字是为了说明"这里必须是实底"。 */
    public static final int PANEL_SOLID = 0xFF1F2326;
    /** 地面色：管理页整页底、卡片之外的留白。 */
    public static final int GROUND = 0xFF171A1C;
    public static final int RULE = 0xFF323A3F;
    public static final int INK = 0xFFEDEDED;
    public static final int MUTED = 0xFFA3A3A3;
    public static final int CHIP = 0xFF2A3034;
    /** signal 只表示"当前/生效"：运行中的卡、序号、主操作文字。 */
    public static final int SIGNAL = 0xFFB8FF3D;
    /** endfield 规则里红色只给删除，所以它只出现在「移除」上。 */
    public static final int DANGER = 0xFFFF6B6B;

    private BoxUi() {
    }

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static int sp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                c.getResources().getDisplayMetrics());
    }

    public static GradientDrawable panel(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(0f);
        if (stroke != 0) {
            g.setStroke(1, stroke);
        }
        return g;
    }

    public static LinearLayout col(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    public static LinearLayout row(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }

    public static TextView text(Context c, String s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s == null ? "" : s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        }
        t.setIncludeFontPadding(false);
        return t;
    }

    /**
     * 眉标：`// XXX` 那种小字宽距标签，和待机页眉标同一语义。
     * setLetterSpacing 是 API 21 才有的方法，minSdk 17 上必须判断，
     * 否则 Android 4.x 直接 NoSuchMethodError 崩在页面上（carbox v21 踩过这个坑）。
     */
    public static TextView eyebrow(Context c, String s, int color) {
        TextView t = text(c, s, 10f, color, true);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            t.setLetterSpacing(0.14f);
        }
        return t;
    }

    public static TextView link(Context c, String s, int color) {
        TextView t = text(c, s, 13f, color, false);
        t.setPadding(dp(c, 6), dp(c, 8), dp(c, 6), dp(c, 8));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    public static TextView chip(Context c, String s, int fill, int color) {
        TextView t = text(c, s, 12f, color, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(panel(fill, RULE));
        t.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        return t;
    }

    public static View hairline(Context c, int color) {
        View v = new View(c);
        v.setBackgroundColor(color);
        return v;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    public static ViewGroup.LayoutParams matchHeight(int w) {
        return new ViewGroup.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
