package com.mukele.carlife.box;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 设置页的两级导航：左栏四个大分组，右侧顶部横排该组的小功能。
 *
 * 为什么这么做：CarLife 原本是左栏 7 个平铺项（连接 / 画质 / 显示 / 音频 / 按键 / 日志 / 声明），
 * 一屏放不下也不成体系。现在按「全局设置 / 高级功能 / CarLife 设置 / 关于」归到四组，
 * 组内功能横排成一行 tab。
 *
 * 关键约束：**不改 app 的切换逻辑**。原来的 7 个 nav 项只是被设成 gone，仍然留在视图树里，
 * 点击时我们对它 performClick() —— 页面切换、选中态、滚动位置全由 CarLife 自己处理。
 * 这样即使它内部还依赖这些 View（之前删指示点就崩过），也不会踩到。
 */
public final class SettingsNav {

    /** 组：{分组标题 id, 组内 nav id...} */
    private static final String[][] GROUPS = {
            {"grpGlobal", "navDisplay"},
            {"grpAdvanced", "BOOT", "FLOAT", "navLog"},
            {"grpCarlife", "navVehicle", "navConn", "navAudio", "navKeys"},
            {"grpAbout", "navAbout"},
    };

    private static final String[] NAV_IDS = {
            "navConn", "navVehicle", "navDisplay", "navAudio", "navKeys", "navLog", "navAbout"};
    private static final String[] NAV_LABELS = {
            "连接", "画质与性能", "显示与壁纸", "语音与音频", "按键", "日志", "应用信息"};

    /** 悬浮球的设置块从「显示与壁纸」页里剪出来单独成页（pageFloat），这里用一个虚拟 id 指向它。 */
    private static final String FLOAT = "FLOAT";
    private static final String BOOT = "BOOT";
    private static final String[] PAGES = {"Conn", "Vehicle", "Display", "Audio", "Keys", "Log", "About"};

    private static int group;
    private static String tab = "";

    private SettingsNav() {
    }

    /**
     * 每次 ticker 都会进来，所以要幂等：
     * 绑定与首次构建用 tag 挡一次；高亮每次可见都重刷 —— 否则进设置页时左栏是"没选中"的灰白字，
     * 得手动点一下才亮（install 第一次跑的时候设置页可能还没显示，paintHeads 等于空转）。
     */
    public static void install(final Activity a) {
        final View bar = find(a, "settingsTabs");
        if (bar == null) {
            return;
        }
        if (!"box-tabs".equals(String.valueOf(bar.getTag()))) {
            bar.setTag("box-tabs");
            detect(a);
        for (int g = 0; g < GROUPS.length; g++) {
            final int gi = g;
            View head = find(a, GROUPS[g][0]);
            if (head == null) {
                continue;
            }
            head.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    group = gi;
                    tab = GROUPS[gi][1];
                    paintHeads(a);
                    buildTabs(a);
                    clickNav(a, tab);
                }
            });
        }
            buildTabs(a);
        }
        if (visible(a)) {
            paintHeads(a);
        }
    }

    /** 设置页是否正在显示（用任一分组标题的可见性判断，比遍历 7 个 page 便宜）。 */
    private static boolean visible(Activity a) {
        View head = find(a, GROUPS[0][0]);
        return head != null && head.isShown();
    }

    /** 跟着 app 当前显示的页面决定初始分组（它默认停在"连接"页）。 */
    private static void detect(Activity a) {
        for (int g = 0; g < GROUPS.length; g++) {
            for (int i = 1; i < GROUPS[g].length; i++) {
                if (FLOAT.equals(GROUPS[g][i]) || BOOT.equals(GROUPS[g][i])) {
                    continue;
                }
                View page = find(a, "page" + GROUPS[g][i].substring(3));
                if (page != null && page.getVisibility() == View.VISIBLE) {
                    group = g;
                    tab = GROUPS[g][i];
                    return;
                }
            }
        }
        group = 0;
        tab = GROUPS[0][1];
    }

    private static void buildTabs(Activity a) {
        View v = find(a, "settingsTabs");
        if (!(v instanceof LinearLayout)) {
            return;
        }
        LinearLayout bar = (LinearLayout) v;
        bar.removeAllViews();

        android.content.Context ui = BoxUi.scaled(a);
        String[] items = GROUPS[group];
        for (int i = 1; i < items.length; i++) {
            final String nav = items[i];
            final boolean on = nav.equals(tab);

            TextView t = BoxUi.text(ui, labelOf(nav), 13f, on ? BoxUi.SIGNAL : BoxUi.MUTED, on);
            t.setGravity(Gravity.CENTER);
            t.setPadding(BoxUi.dp(ui, 16), BoxUi.dp(ui, 9), BoxUi.dp(ui, 16), BoxUi.dp(ui, 9));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(0f);
            bg.setColor(on ? BoxUi.PANEL : 0x00000000);
            t.setBackgroundDrawable(bg);
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    tab = nav;
                    buildTabs(a);
                    paintHeads(a);
                    clickNav(a, nav);
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = BoxUi.dp(ui, 6);
            bar.addView(t, lp);
        }
    }

    private static void paintHeads(Activity a) {
        for (int g = 0; g < GROUPS.length; g++) {
            View head = find(a, GROUPS[g][0]);
            if (!(head instanceof TextView)) {
                continue;
            }
            boolean on = g == group;
            ((TextView) head).setTextColor(on ? BoxUi.SIGNAL : BoxUi.INK);
            head.setBackgroundColor(on ? 0x332A3034 : 0x00000000);
        }
    }

    private static void clickNav(Activity a, String navId) {
        if (FLOAT.equals(navId) || BOOT.equals(navId)) {
            showOwn(a, FLOAT.equals(navId) ? "pageFloat" : "pageBoot");
            return;
        }
        // 走 app 自己的页面切换前，先把自己造的页收起来
        hideOwn(a);
        View v = find(a, navId);
        if (v != null) {
            v.performClick();
        }
    }

    /** 自建页（悬浮球 / 启动行为）不归 app 管：先把其它页收掉再显示它。 */
    private static void showOwn(Activity a, String ownId) {
        for (String p : PAGES) {
            View v = find(a, "page" + p);
            if (v != null) {
                v.setVisibility(View.GONE);
            }
        }
        hideOwn(a);
        View v = find(a, ownId);
        if (v != null) {
            v.setVisibility(View.VISIBLE);
        }
    }

    private static void hideOwn(Activity a) {
        String[] owns = {"pageFloat", "pageBoot"};
        for (String id : owns) {
            View v = find(a, id);
            if (v != null) {
                v.setVisibility(View.GONE);
            }
        }
    }

    private static String labelOf(String navId) {
        if (FLOAT.equals(navId)) {
            return "悬浮球";
        }
        if (BOOT.equals(navId)) {
            return "启动行为";
        }
        for (int i = 0; i < NAV_IDS.length; i++) {
            if (NAV_IDS[i].equals(navId)) {
                return NAV_LABELS[i];
            }
        }
        return navId;
    }

    private static View find(Activity a, String name) {
        int id = a.getResources().getIdentifier(name, "id", a.getPackageName());
        return id == 0 ? null : a.findViewById(id);
    }
}
