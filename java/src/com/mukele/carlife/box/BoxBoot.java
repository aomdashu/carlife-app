package com.mukele.carlife.box;

import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 启动行为：开机后自动打开某张卡片对应的 App；如果那张卡不是 CarLife 自己，
 * 再等几分钟把 CarLife 关掉——车机上内存就 2G，投屏入口用完就下船，别常驻。
 *
 * 三个设置都存在 carlife_settings：
 * box_boot_enabled     是否开机自动启动
 * box_boot_pkg         默认启动卡片的包名
 * box_boot_exit_min    启动后多少分钟关闭自己（0 = 不关）
 */
public final class BoxBoot {

    private static final String PREFS = "carlife_settings";
    private static final String K_ENABLE = "box_boot_enabled";
    private static final String K_PKG = "box_boot_pkg";
    private static final String K_AUTOCLOSE = "box_boot_autoclose";
    private static final String K_EXIT_MIN = "box_boot_exit_min";
    private static final String K_LAST = "box_boot_last";
    /** CarLife 自己的自动连接开关（同一个 carlife_settings 文件）。 */
    private static final String K_AUTO_CONNECT = "auto_connect";
    /** 我们临时关掉 auto_connect 时留的"原值是开的"标记，用户下次手动启动时还原。 */
    private static final String K_AC_PAUSED = "box_boot_ac_paused";
    /** 默认卡片选"CarLife 本机"时用本包名做标记。 */
    private static final String SELF_LABEL = "CarLife 车机端";
    private static final String HOME_ALIAS = "com.mukele.carlife.HomeAlias";

    private static int getExitMin(SharedPreferences sp) {
        if (sp.contains(K_EXIT_MIN)) {
            int v = sp.getInt(K_EXIT_MIN, 1);
            if (v < 0 || v > 3) {
                return 1;
            }
            return v;
        }
        return sp.getBoolean(K_AUTOCLOSE, true) ? 1 : 0;
    }

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static boolean applied;
    /** 失去前台的时间起点，0 = 当前在前台。 */
    private static long bgSince;
    /** 从本应用主动跳往系统无障碍/主屏幕/权限设置页时置 true，回前台后清零。 */
    private static volatile boolean systemJumpPending;

    public static void markSystemJump() {
        systemJumpPending = true;
    }

    private BoxBoot() {
    }

    /** ticker 入口：绑定 + 刷新 + 后台接管检测。 */
    public static void tick(Activity a) {
        bind(a);
        watchTakeover(a);
    }

    /**
     * 「其他互联接管即退」：CarLife 被挤到后台（用户点了 CarPlay/HiCar/音乐）满 1 分钟后断开并退出。
     *
     * 以下场景豁免不退：
     * - 开关关闭
     * - 投屏进行中（statusPanel 非 VISIBLE）
     * - 用户在同进程卡片管理页（BoxManageActivity.isActive()）
     * - 主动跳往系统无障碍/主屏幕/权限设置页（systemJumpPending）
     * - CarLife 已被设为系统默认桌面（isHome）
     * - 默认启动卡片选了「CarLife 车机端」本机
     */
    private static boolean isSelfPkg(Activity a, String pkg) {
        return pkg != null && (pkg.equals(a.getPackageName())
                || "com.baidu.carlifevehicle".equals(pkg)
                || "com.baidu.carlifevehicle.mod".equals(pkg));
    }

    private static void watchTakeover(Activity a) {
        if (a == null) {
            return;
        }
        boolean fg = foreground(a);
        if (fg) {
            systemJumpPending = false;
            if (bgSince != 0L) {
                android.util.Log.i("CarLifeBoot", "back to foreground, cancel");
            }
            bgSince = 0L;
            return;
        }
        SharedPreferences sp = prefs(a);
        int exitMin = getExitMin(sp);
        if (exitMin <= 0) {
            bgSince = 0L;
            return;
        }
        View panel = find(a, "statusPanel");
        boolean linking = panel != null && panel.getVisibility() != View.VISIBLE;
        if (linking || BoxManageActivity.isActive() || systemJumpPending || isHome(a)) {
            bgSince = 0L;
            return;
        }
        long now = System.currentTimeMillis();
        if (bgSince == 0L) {
            bgSince = now;
            android.util.Log.i("CarLifeBoot", "background detected, arming " + exitMin + "m timer");
            return;
        }
        if (now - bgSince < exitMin * 60_000L) {
            return;
        }
        bgSince = 0L;
        android.util.Log.i("CarLifeBoot", "taken over by another link, disconnecting");
        disconnect(a);
        try {
            a.finishAffinity();
            android.os.Process.killProcess(android.os.Process.myPid());
        } catch (Throwable ignored) {
        }
    }

    /**
     * 自己是不是还看得见。
     *
     * 不能用进程 importance 判断：CarLife 的 LinkService 是前台服务，按 HOME 之后
     * importance 仍停在 125（FOREGROUND_SERVICE），永远小于 VISIBLE 阈值，等于永远"在前台"。
     * 退回到窗口可见性：Activity 走 onStop 后 decorView 的 windowVisibility 变 GONE、isShown() 为 false。
     * 查不到就当可见，宁可不动手。
     */
    private static boolean foreground(Activity a) {
        try {
            View dv = a.getWindow().getDecorView();
            return dv.isShown() && dv.getWindowVisibility() == View.VISIBLE;
        } catch (Throwable ignored) {
        }
        return true;
    }

    /** 进设置页时刷新这三行的显示，并挂上点击（幂等）。 */
    public static void bind(final Activity a) {
        if (a == null) {
            return;
        }
        final View enable = find(a, "rowBootEnable");
        if (enable != null && enable.getTag() == null) {
            enable.setTag("box-boot");
            enable.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    SharedPreferences sp = prefs(a);
                    boolean on = !sp.getBoolean(K_ENABLE, false);
                    sp.edit().putBoolean(K_ENABLE, on).apply();
                    refresh(a);
                    BoxToast.show(a, on ? "开机后会自动启动默认卡片" : "已关闭开机自动启动");
                }
            });
        }
        View card = find(a, "rowBootCard");
        if (card != null && card.getTag() == null) {
            card.setTag("box-boot");
            card.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    pickCard(a);
                }
            });
        }
        View exit = find(a, "rowBootExit");
        if (exit != null && exit.getTag() == null) {
            exit.setTag("box-boot");
            exit.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    pickExitMin(a);
                }
            });
        }
        View home = find(a, "rowBootHome");
        if (home != null && home.getTag() == null) {
            home.setTag("box-boot");
            home.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    askHome(a);
                }
            });
        }
        View manage = find(a, "rowBoxManage");
        if (manage != null && manage.getTag() == null) {
            manage.setTag("box-boot");
            manage.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    a.startActivity(new Intent(a, BoxManageActivity.class));
                }
            });
        }
        if (enable != null && enable.isShown()) {
            refresh(a);
        }
    }

    private static void refresh(Activity a) {
        SharedPreferences sp = prefs(a);

        TextView tvEnable = (TextView) find(a, "tvBootEnable");
        if (tvEnable != null) {
            boolean on = sp.getBoolean(K_ENABLE, false);
            tvEnable.setText(on ? "开" : "关");
            tvEnable.setTextColor(on ? BoxUi.SIGNAL : BoxUi.MUTED);
        }

        String pkg = sp.getString(K_PKG, "");
        if (pkg.length() == 0) {
            pkg = a.getPackageName();
        }
        TextView tvCard = (TextView) find(a, "tvBootCard");
        String label = "";
        if (isSelfPkg(a, pkg)) {
            label = SELF_LABEL;
        } else {
            for (BoxCard c : BoxStore.load(a)) {
                if (c.pkg.equals(pkg)) {
                    label = c.displayName(a, a.getPackageManager());
                    break;
                }
            }
        }
        if (label.length() == 0) {
            label = pkg;      // 卡片被删了，但设置还留着，按包名显示
        }
        if (tvCard != null) {
            tvCard.setText(label + " \u203a");
            tvCard.setTextColor(BoxUi.INK);
        }

        TextView tvManageCount = (TextView) find(a, "tvBoxManageCount");
        if (tvManageCount != null) {
            tvManageCount.setText("已配 " + BoxStore.load(a).size() + " 张 \u203a");
            tvManageCount.setTextColor(BoxUi.INK);
        }

        boolean home = isHome(a);
        boolean aliasOn = isHomeAliasEnabled(a);
        TextView tvHome = (TextView) find(a, "tvBootHome");
        if (tvHome != null) {
            if (home) {
                tvHome.setText("已是桌面");
                tvHome.setTextColor(BoxUi.SIGNAL);
            } else if (aliasOn) {
                tvHome.setText("已开启 \u203a");
                tvHome.setTextColor(BoxUi.INK);
            } else {
                tvHome.setText("关（防抢主页）");
                tvHome.setTextColor(BoxUi.MUTED);
            }
        }

        TextView tvExit = (TextView) find(a, "tvBootExit");
        if (tvExit != null) {
            if (home) {
                tvExit.setText("桌面不退");
                tvExit.setTextColor(BoxUi.MUTED);
            } else {
                int exitMin = getExitMin(sp);
                if (exitMin <= 0) {
                    tvExit.setText("关闭 \u203a");
                    tvExit.setTextColor(BoxUi.MUTED);
                } else {
                    tvExit.setText(exitMin + "分钟 \u203a");
                    tvExit.setTextColor(BoxUi.SIGNAL);
                }
            }
        }
    }

    /** 选择后台自动退出时长：关闭 / 1 分钟 / 2 分钟 / 3 分钟。 */
    private static void pickExitMin(final Activity a) {
        final android.content.Context ui = BoxUi.scaled(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = BoxUi.col(ui);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
        box.setPadding(BoxUi.dp(ui, 22), BoxUi.dp(ui, 18), BoxUi.dp(ui, 22), BoxUi.dp(ui, 14));

        box.addView(BoxUi.eyebrow(ui, "// AUTO EXIT", BoxUi.MUTED));
        TextView title = BoxUi.text(ui, "后台自动退出", 18f, BoxUi.INK, true);
        title.setPadding(0, BoxUi.dp(ui, 8), 0, BoxUi.dp(ui, 4));
        box.addView(title);
        TextView tip = BoxUi.text(ui, "切到后台或被其他互联接管后，达到设定时长自动断开退出", 12f, BoxUi.MUTED, false);
        tip.setPadding(0, 0, 0, BoxUi.dp(ui, 10));
        box.addView(tip);

        final int cur = getExitMin(prefs(a));
        final int[] vals = {0, 1, 2, 3};
        final String[] labels = {"关闭（不自动退出）", "1 分钟", "2 分钟", "3 分钟"};
        for (int i = 0; i < vals.length; i++) {
            final int v = vals[i];
            final String lbl = labels[i];
            final boolean on = (cur == v);
            TextView chip = BoxUi.chip(ui, on ? lbl + "（当前）" : lbl,
                    on ? BoxUi.PANEL : BoxUi.CHIP, on ? BoxUi.SIGNAL : BoxUi.INK);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View vw) {
                    prefs(a).edit()
                            .putInt(K_EXIT_MIN, v)
                            .putBoolean(K_AUTOCLOSE, v > 0)
                            .apply();
                    d.dismiss();
                    refresh(a);
                    BoxToast.show(a, v <= 0
                            ? "已关闭后台自动退出"
                            : "切到后台 " + v + " 分钟后自动断开退出");
                }
            });
            LinearLayout.LayoutParams clp = BoxUi.lp(-1, BoxUi.dp(ui, 42));
            if (i > 0) {
                clp.topMargin = BoxUi.dp(ui, 8);
            }
            box.addView(chip, clp);
        }

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(BoxUi.dp(ui, 400), (int) (BoxUi.screenWidthPx(a) * 0.84f));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
        }
        BoxUi.fullscreen(d);
        d.show();
    }

    /** 从已添加的卡片里挑一张当默认启动目标。 */
    private static void pickCard(final Activity a) {
        final android.content.Context ui = BoxUi.scaled(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = BoxUi.col(ui);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
        box.setPadding(BoxUi.dp(ui, 22), BoxUi.dp(ui, 18), BoxUi.dp(ui, 22), BoxUi.dp(ui, 14));

        box.addView(BoxUi.eyebrow(ui, "// BOOT TARGET", BoxUi.MUTED));
        TextView title = BoxUi.text(ui, "默认启动卡片", 18f, BoxUi.INK, true);
        title.setPadding(0, BoxUi.dp(ui, 8), 0, BoxUi.dp(ui, 6));
        box.addView(title);

        List<BoxCard> cards = BoxStore.load(a);
        String rawCur = prefs(a).getString(K_PKG, "");
        final String current = rawCur.length() == 0 ? a.getPackageName() : rawCur;

        LinearLayout rowsBox = BoxUi.col(ui);

        // 本机也要能选：选了就等于"启动后不跳别的 App"，CarLife 自己留在前台
        LinearLayout selfRow = BoxUi.row(ui);
        selfRow.setGravity(Gravity.CENTER_VERTICAL);
        selfRow.setPadding(BoxUi.dp(ui, 6), 0, BoxUi.dp(ui, 6), 0);
        final boolean selfOn = isSelfPkg(a, current);
        selfRow.addView(BoxUi.text(ui, SELF_LABEL, 14f, selfOn ? BoxUi.SIGNAL : BoxUi.INK, false),
                BoxUi.lp(0, -2, 1f));
        selfRow.addView(BoxUi.text(ui, selfOn ? "当前" : "\u203a", 11f,
                selfOn ? BoxUi.SIGNAL : BoxUi.MUTED, false));
        selfRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                prefs(a).edit().putString(K_PKG, a.getPackageName()).apply();
                d.dismiss();
                refresh(a);
                BoxToast.show(a, "默认启动：" + SELF_LABEL);
            }
        });
        rowsBox.addView(selfRow, BoxUi.lp(-1, BoxUi.dp(ui, 46)));
        if (cards.isEmpty()) {
            TextView empty = BoxUi.text(ui, "还没有卡片，先去首页加一张", 12f, BoxUi.MUTED, false);
            empty.setPadding(0, BoxUi.dp(ui, 10), 0, 0);
            rowsBox.addView(empty);
        }
        for (final BoxCard c : cards) {
            LinearLayout row = BoxUi.row(ui);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(BoxUi.dp(ui, 6), 0, BoxUi.dp(ui, 6), 0);
            boolean on = c.pkg.equals(current);
            TextView name = BoxUi.text(ui, c.displayName(a, a.getPackageManager()), 14f,
                    on ? BoxUi.SIGNAL : BoxUi.INK, false);
            LinearLayout.LayoutParams nlp = BoxUi.lp(0, -2, 1f);
            row.addView(name, nlp);
            row.addView(BoxUi.text(ui, on ? "当前" : "\u203a", 11f,
                    on ? BoxUi.SIGNAL : BoxUi.MUTED, false));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    prefs(a).edit().putString(K_PKG, c.pkg).apply();
                    d.dismiss();
                    refresh(a);
                    BoxToast.show(a, "默认启动：" + c.displayName(a, a.getPackageManager()));
                }
            });
            rowsBox.addView(row, BoxUi.lp(-1, BoxUi.dp(ui, 46)));
        }

        android.widget.ScrollView sv = new android.widget.ScrollView(ui);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(rowsBox);
        int svH = (1 + cards.size() > 5)
                ? Math.min(BoxUi.dp(ui, 230), (int) (BoxUi.screenHeightPx(a) * 0.48f))
                : WindowManager.LayoutParams.WRAP_CONTENT;
        box.addView(sv, BoxUi.lp(-1, svH));

        TextView clear = BoxUi.link(ui, "恢复默认（CarLife 车机端）", BoxUi.MUTED);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                prefs(a).edit().putString(K_PKG, a.getPackageName()).apply();
                d.dismiss();
                refresh(a);
            }
        });
        LinearLayout.LayoutParams clp = BoxUi.lp(-1, -2);
        clp.topMargin = BoxUi.dp(ui, 12);
        box.addView(clear, clp);

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(BoxUi.dp(ui, 440), (int) (BoxUi.screenWidthPx(a) * 0.86f));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
        }
        BoxUi.fullscreen(d);
        d.show();
    }

    /**
     * 启动路径：等首页稳定后拉起默认卡片；如果目标不是本应用，再按设定时间关掉自己。
     * 只跑一次（applied），Activity 重建不重复触发。
     */
    public static void apply(final Activity a) {
        if (a == null || applied) {
            return;
        }
        applied = true;
        final SharedPreferences sp = prefs(a);
        // 只有"用户自己点开"才恢复自动连接。USB 插入 / 开机广播把我们拉起来时恢复，
        // 等于白断开一次——CarPlay 那边正等着这根 USB。
        Intent it = a.getIntent();
        if (it != null && Intent.ACTION_MAIN.equals(it.getAction())
                && sp.getBoolean(K_AC_PAUSED, false)) {
            sp.edit().putBoolean(K_AUTO_CONNECT, true).putBoolean(K_AC_PAUSED, false).apply();
        }
        if (!sp.getBoolean(K_ENABLE, false)) {
            return;
        }
        final String pkg = sp.getString(K_PKG, "");
        if (pkg.length() == 0) {
            return;
        }
        // 被自己 kill 掉之后系统会把 CarLife 再拉起来（它是投屏入口，有服务/广播盯着）。
        // 新进程里静态标记会重置，所以"这次要不要启动"必须落到盘上，否则就是
        // 「启动目标 App → 到点杀自己 → 被拉起 → 再启动目标 App」的死循环。
        long last = sp.getLong(K_LAST, 0L);
        if (System.currentTimeMillis() - last < 10 * 60_000L) {
            return;
        }
        sp.edit().putLong(K_LAST, System.currentTimeMillis()).apply();
        HANDLER.postDelayed(new Runnable() {
            public void run() {
                if (a.isFinishing()) {
                    return;
                }
                if (isSelfPkg(a, pkg)) {
                    // 默认卡片就是本机：什么都不用做，CarLife 自己停在待机页
                    return;
                }
                BoxCard target = null;
                for (BoxCard c : BoxStore.load(a)) {
                    if (c.pkg.equals(pkg)) {
                        target = c;
                        break;
                    }
                }
                if (target == null) {
                    BoxToast.show(a, "默认卡片已被移除，跳过自动启动");
                    return;
                }
                BoxLaunch.Result r = BoxLaunch.launch(a, target);
                if (!r.ok) {
                    BoxToast.show(a, r.message);
                    return;
                }
                // 拉起目标后 CarLife 就退到后台了，"要不要退出"由 watchTakeover 统一判断
            }
        }, 6000L);
    }

    /**
     * 真正断开互联，而不只是杀进程：
     * 1) 停掉投屏链路服务 LinkService —— 它是常驻的，不先停掉，killProcess 之后
     *    系统按粘性服务把它拉回来，USB 立刻又被占上；
     * 2) 临时把 auto_connect 关掉，避免插着 USB 时被 UsbAttachAlias 再次拉起；
     *    原值记在 box_boot_ac_paused 里，用户下次自己点开 CarLife 时还原。
     */
    static void disconnect(Activity a) {
        if (a == null) {
            return;
        }
        try {
            PackageManager pm = a.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(a.getPackageName(), PackageManager.GET_SERVICES);
            if (pi != null && pi.services != null) {
                for (ServiceInfo si : pi.services) {
                    a.stopService(new Intent().setComponent(
                            new ComponentName(a.getPackageName(), si.name)));
                }
            }
        } catch (Throwable ignored) {
        }
        SharedPreferences sp = prefs(a);
        if (sp.getBoolean(K_AUTO_CONNECT, false)) {
            sp.edit()
                    .putBoolean(K_AC_PAUSED, true)
                    .putBoolean(K_AUTO_CONNECT, false)
                    .apply();
        }
    }

    /** 现在是不是已经在当桌面用。 */
    private static boolean isHome(Activity a) {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            android.content.pm.ResolveInfo ri = a.getPackageManager()
                    .resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null
                    && a.getPackageName().equals(ri.activityInfo.packageName);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 让系统弹"选择主屏幕应用"。
     *
     * 只有 manifest 里带 CATEGORY_HOME 的组件才会出现在这个选择器里（本工程是 HomeAlias，
     * 指向 CarlifeActivity），所以这一步是必要条件，光靠代码调不起来。
     * 弹不出来（部分车机裁掉了该选择器）时退到系统的主屏幕设置页。
     */
    private static boolean isHomeAliasEnabled(Activity a) {
        try {
            ComponentName cn = new ComponentName(a.getPackageName(), HOME_ALIAS);
            int st = a.getPackageManager().getComponentEnabledSetting(cn);
            return st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void setHomeAliasEnabled(Activity a, boolean enabled) {
        try {
            ComponentName cn = new ComponentName(a.getPackageName(), HOME_ALIAS);
            a.getPackageManager().setComponentEnabledSetting(
                    cn,
                    enabled ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Throwable ignored) {
        }
    }

    private static void askHome(final Activity a) {
        if (!isHomeAliasEnabled(a)) {
            setHomeAliasEnabled(a, true);
            refresh(a);
            openHomeChooser(a);
            return;
        }
        final android.content.Context ui = BoxUi.scaled(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = BoxUi.col(ui);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
        box.setPadding(BoxUi.dp(ui, 22), BoxUi.dp(ui, 18), BoxUi.dp(ui, 22), BoxUi.dp(ui, 14));
        box.addView(BoxUi.eyebrow(ui, "// HOME LAUNCHER", BoxUi.MUTED));
        TextView title = BoxUi.text(ui, "设为桌面", 18f, BoxUi.INK, true);
        title.setPadding(0, BoxUi.dp(ui, 8), 0, BoxUi.dp(ui, 6));
        box.addView(title);
        TextView tip = BoxUi.text(ui,
                isHome(a) ? "当前已设为默认桌面；关闭后按主页键将交回车机原桌面。"
                        : "桌面入口已开启；若不想车机按主页键时弹窗抢焦点，可关闭。",
                12f, BoxUi.MUTED, false);
        tip.setPadding(0, 0, 0, BoxUi.dp(ui, 10));
        box.addView(tip);

        TextView pick = BoxUi.chip(ui, "选择主屏幕应用", BoxUi.PANEL, BoxUi.SIGNAL);
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
                openHomeChooser(a);
            }
        });
        box.addView(pick, BoxUi.lp(-1, BoxUi.dp(ui, 42)));

        TextView off = BoxUi.chip(ui, "关闭桌面入口（默认）", BoxUi.CHIP, BoxUi.INK);
        off.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
                setHomeAliasEnabled(a, false);
                refresh(a);
                BoxToast.show(a, "已关闭桌面入口，主页键不会再被抢");
            }
        });
        LinearLayout.LayoutParams olp = BoxUi.lp(-1, BoxUi.dp(ui, 42));
        olp.topMargin = BoxUi.dp(ui, 8);
        box.addView(off, olp);

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(BoxUi.dp(ui, 420), (int) (BoxUi.screenWidthPx(a) * 0.86f));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
        }
        BoxUi.fullscreen(d);
        d.show();
    }

    private static void openHomeChooser(Activity a) {
        try {
            markSystemJump();
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable t) {
            try {
                markSystemJump();
                a.startActivity(new Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t2) {
                BoxToast.show(a, "这台车机没有桌面选择入口");
            }
        }
    }

    private static SharedPreferences prefs(Activity a) {
        return a.getSharedPreferences(PREFS, 0);
    }

    private static View find(Activity a, String name) {
        int id = a.getResources().getIdentifier(name, "id", a.getPackageName());
        return id == 0 ? null : a.findViewById(id);
    }
}
