package com.mukele.carlife.box;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 待机页的竖卡一行（版式参考 carlink / carbox，皮肤是 endfield dark）。
 *
 * 一张卡的信息层级：眉标 `// 序号` → 图标 → 名称 → 副行 → 状态 → 版本，中间 1px 细线分区。
 *
 * **三套待机布局都要有卡片**：CarLife 首页有三种模式（简约 / 滑动 / 左侧），三份布局同时 include 在
 * statusPanel 里、由代码切换可见性。所以同一份数据要渲染到三个宿主（desktopAppGrid / …Swipe / …Side），
 * 这样切换布局时不用重画，也不会出现"切过去是空白"。
 *
 * 注入：CarlifeActivity.onCreate 末尾
 * `invoke-static/range {p0 .. p0}, Lcom/mukele/carlife/box/BoxDesktop;->attach(Landroid/app/Activity;)V`
 *
 * 卡片宽高运行时算：车机 1280×720、density 2.0 左右，窄屏一行放 4 格、宽屏 6 格，
 * 写死在 xml 里换个分辨率就崩版。
 */
public final class BoxDesktop {

    /** 卡片最小宽（dp）：适当收紧让宽屏/长屏能放下更多卡片，再窄名称就只剩两个字 + 省略号。 */
    private static final int MIN_CARD_DP = 112;
    private static final int MAX_CARD_DP = 220;
    private static final int CARD_H_DP = 248;
    /** 紧凑卡（滑动 / 左侧布局用）：一列竖排，只放得下"图标 + 名称 + 状态"。 */
    private static final int SQUARE_W_DP = 156;    // 滑动模式方卡：好点又不太吃内容区
    private static final int SQUARE_H_DP = 132;
    private static final int SQUARE_SIDE_W_DP = 132;  // 左侧模式：左栏占 230dp，再放宽就压到副标题
    private static final int SQUARE_SIDE_H_DP = 118;
    /** 「+」是入口不是卡片：96 的小方块，与竖卡同一行、垂直居中。 */
    private static final int GAP_DP = 10;
    /** 屏左右留白（dp），和 CarLife 顶栏的边距同一量级。 */
    private static final int SIDE_DP = 12;
    private static final int CAPSULE_DP = 72;   // 右侧竖胶囊 48dp + 14dp 边距 + 余量

    /** 三套布局的宿主 id 后缀：简约 = 空、滑动 = Swipe、左侧 = Side。 */
    private static final String[] HOST_SUFFIX = {"", "Swipe", "Side"};

    /**
     * 卡片子树的标记。Extras 会给 statusPanel 里所有 ImageView 套 SRC_IN 染色，
     * 但卡片里是**应用自己的图标**，染一次就变成纯白方块 —— 带这个 tag 的子树必须跳过。
     * 字面量必须与 Extras.tintIcons 里的判断一致（默认包的类无法被跨包 import）。
     */
    static final String TAG_NO_TINT = "cfl_box_card";

    private static int page = 0;

    /** 上一轮渲染的数据指纹，用来判断管理页/别处改完要不要重画。 */
    private static String lastSignature = "";

    private static final ArrayList<LinearLayout> HOST_GRIDS = new ArrayList<LinearLayout>();
    private static final ArrayList<String> HOST_KEYS = new ArrayList<String>();

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    private BoxDesktop() {
    }

    public static void attach(final Activity a) {
        if (a == null) {
            return;
        }
        a.getWindow().getDecorView().post(new Runnable() {
            public void run() {
                collectHosts(a);
                if (HOST_GRIDS.isEmpty()) {
                    return;
                }
                renderAll(a);
                probeRunning(a);
                watch(a);
            }
        });
    }

    private static void probeRunning(final Activity a) {
        BoxLaunch.refreshRunningAsync(a, new Runnable() {
            public void run() {
                if (!HOST_GRIDS.isEmpty() && attached(HOST_GRIDS.get(0))) {
                    renderAll(a);
                }
            }
        });
    }

    private static void collectHosts(Activity a) {
        HOST_GRIDS.clear();
        HOST_KEYS.clear();
        for (int i = 0; i < HOST_SUFFIX.length; i++) {
            String key = HOST_SUFFIX[i];
            int id = a.getResources().getIdentifier("desktopAppGrid" + key, "id", a.getPackageName());
            if (id == 0) {
                continue;
            }
            View v = a.findViewById(id);
            if (v instanceof LinearLayout) {
                HOST_GRIDS.add((LinearLayout) v);
                HOST_KEYS.add(key);
            }
        }
    }

    /**
     * 管理页是独立 Activity，返回待机页时拿不到回调（不能覆写 CarlifeActivity），
     * 所以 1 秒比一次数据指纹：变了才重画。窗口没了自动停表。
     */
    private static void watch(final Activity a) {
        HANDLER.postDelayed(new Runnable() {
            public void run() {
                if (HOST_GRIDS.isEmpty() || !attached(HOST_GRIDS.get(0))) {
                    return;
                }
                if (!signature(a).equals(lastSignature)) {
                    renderAll(a);
                }
                probeRunning(a);
                HANDLER.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    /** isAttachedToWindow() 是 API 19 才有的方法，minSdk 17 上车机会 NoSuchMethodError。 */
    private static boolean attached(View v) {
        return v != null && v.getWindowToken() != null;
    }

    private static String signature(Activity a) {
        List<BoxCard> cards = BoxStore.visible(a);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cards.size(); i++) {
            BoxCard c = cards.get(i);
            sb.append(c.pkg).append(':')
                    .append(c.activity).append(':')
                    .append(c.alias == null ? "" : c.alias).append(':')
                    .append(c.enabled).append('|');
        }
        sb.append('#').append(BoxLaunch.runningSignature());
        return sb.toString();
    }

    private static int widthDp(Activity a) {
        return Math.round(BoxUi.screenWidthPx(a) / BoxUi.scaledDensity(a));
    }

    private static int heightDp(Activity a) {
        return Math.round(BoxUi.screenHeightPx(a) / BoxUi.scaledDensity(a));
    }

    /** 一行放几张：按真实可用宽（扣除左右边距与右侧胶囊）动态计算，上限放宽至 8。 */
    private static int slots(Activity a) {
        int usable = widthDp(a) - SIDE_DP * 2 - CAPSULE_DP + GAP_DP;
        int n = usable / (MIN_CARD_DP + GAP_DP);
        if (n < 3) {
            n = 3;
        }
        if (n > 8) {
            n = 8;
        }
        return n;
    }

    /**
     * 按本页实际张数均分可用宽度 —— 只有 2 张卡时不应该还用 4 格的宽度，
     * 那样右侧会空出一大块。连"连接卡"一起计入格数（它总是第一格）。
     */
    private static int adaptiveWidth(Activity a, int cells) {
        Context ui = BoxUi.scaled(a);
        if (cells < 1) cells = 1;
        int usable = widthDp(a) - SIDE_DP * 2 - CAPSULE_DP - GAP_DP * (cells - 1);
        int w = usable / cells;
        if (w < MIN_CARD_DP) w = MIN_CARD_DP;
        if (w > MAX_CARD_DP) w = MAX_CARD_DP;
        return BoxUi.dp(ui, w);
    }

    /** 卡片高度：不能超过屏幕可用高，否则长屏/宽屏下卡片会顶到顶部时钟或底部模式栏。 */
    private static int cardHeight(Activity a) {
        Context ui = BoxUi.scaled(a);
        int avail = heightDp(a) - 138; // 顶部时钟+日期 + 底部模式切换栏 + 上下留白
        int h = Math.min(CARD_H_DP, Math.max(164, avail));
        return BoxUi.dp(ui, h);
    }

    static void renderAll(Activity a) {
        lastSignature = signature(a);
        for (int i = 0; i < HOST_GRIDS.size(); i++) {
            render(a, HOST_GRIDS.get(i), HOST_KEYS.get(i));
        }
    }

    private static void bindAddOnLongPress(final Activity a, final LinearLayout grid, View... targets) {
        View.OnLongClickListener listener = new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                BoxPicker.show(a, grid);
                return true;
            }
        };
        for (View t : targets) {
            if (t != null) {
                t.setOnLongClickListener(listener);
            }
        }
    }

    private static View findByName(Activity a, String name) {
        int id = a.getResources().getIdentifier(name, "id", a.getPackageName());
        return id == 0 ? null : a.findViewById(id);
    }

    public static void render(final Activity a, final LinearLayout grid, final String key) {
        grid.removeAllViews();
        List<BoxCard> cards = BoxStore.visible(a);
        if (key.length() != 0) {
            // 滑动 / 左侧布局：页面主体占满，只有右侧一条窄带能放卡 → 一列紧凑卡
            renderCompact(a, grid, key, cards);
            return;
        }

        // 方案 2B：首页不放空态占位框，仅保持右侧与空白区域可长按打开添加面板
        bindAddOnLongPress(a, grid, grid, findByName(a, "desktopAppCol"), findByName(a, "homeSimpleHost"));

        int cells = Math.min(cards.size() + 1, slots(a));            // +1 = 连接卡
        int width = adaptiveWidth(a, cells);
        int height = cardHeight(a);
        // 只有「简约」布局有连接卡，滑动/左侧的连接信息在各自的页面结构里
        if (key.length() == 0) {
            sizeConnCard(a, width, height);
        }

        // 连接卡与「+」各占一格；滑动/左侧没有连接卡，只留「+」
        // 只给连接卡留一格；「＋」占位已经取消（长按加卡）
        int reserved = key.length() == 0 ? 1 : 0;
        int perPage = Math.max(1, slots(a) - reserved);
        int pages = Math.max(1, (cards.size() + perPage - 1) / perPage);
        if (page >= pages) {
            page = pages - 1;
        }
        if (page < 0) {
            page = 0;
        }

        Context ui = BoxUi.scaled(a);
        LinearLayout row = BoxUi.row(ui);
        row.setGravity(Gravity.CENTER);
        grid.addView(row);

        int start = page * perPage;
        int end = Math.min(cards.size(), start + perPage);
        for (int i = start; i < end; i++) {
            row.addView(buildCard(a, grid, key, cards.get(i), i + 1, width, height),
                    cellParams(a, width, height));
        }
        bindPager(a, grid, key, pages);
    }

    /** 连接卡必须和 app 卡同宽同高 —— 这是"一排卡"观感成立的前提。 */
    private static void sizeConnCard(Activity a, int width, int height) {
        Context ui = BoxUi.scaled(a);
        int id = a.getResources().getIdentifier("desktopConnCard", "id", a.getPackageName());
        if (id == 0) {
            return;
        }
        View conn = a.findViewById(id);
        if (conn == null) {
            return;
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height);
        lp.rightMargin = BoxUi.dp(ui, GAP_DP);
        conn.setLayoutParams(lp);
    }

    private static LinearLayout.LayoutParams cellParams(Activity a, int w, int h) {
        Context ui = BoxUi.scaled(a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.rightMargin = BoxUi.dp(ui, GAP_DP);
        return lp;
    }

    private static void bindPager(Activity a, LinearLayout grid, String key, int pages) {
        int pagerId = a.getResources().getIdentifier("desktopAppPager" + key, "id", a.getPackageName());
        int pageId = a.getResources().getIdentifier("desktopAppPage" + key, "id", a.getPackageName());
        int prevId = a.getResources().getIdentifier("desktopAppPrev" + key, "id", a.getPackageName());
        int nextId = a.getResources().getIdentifier("desktopAppNext" + key, "id", a.getPackageName());
        if (pagerId == 0) {
            return;
        }
        View pager = a.findViewById(pagerId);
        if (pager == null) {
            return;
        }
        // 只有一页时收起翻页条：不要「1 / 1」这种没有信息量的装饰
        pager.setVisibility(pages > 1 ? View.VISIBLE : View.GONE);
        TextView label = pageId == 0 ? null : (TextView) a.findViewById(pageId);
        if (label != null) {
            label.setText((page + 1) + " / " + pages);
        }
        final LinearLayout fg = grid;
        final String fk = key;
        TextView prev = prevId == 0 ? null : (TextView) a.findViewById(prevId);
        if (prev != null) {
            prev.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (page > 0) {
                        page--;
                    }
                    renderAll((Activity) v.getContext());
                }
            });
        }
        TextView next = nextId == 0 ? null : (TextView) a.findViewById(nextId);
        if (next != null) {
            next.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    page++;
                    renderAll((Activity) v.getContext());
                }
            });
        }
    }

    /**
     * 紧凑卡：96×96 方形横排，一排 3 格 —— 2 张卡 + 一个「+」。
     *
     * 为什么不做成一列竖卡：竖排一列只能靠"每张卡一行文字"撑住信息，右侧一条窄带
     * 看起来像抽屉；改成方卡横排后与简约模式的"一排卡"是同一个语言，
     * 代价是主内容让出 304dp（paddingEnd 从 200 提到 382）。
     */
    private static void renderCompact(final Activity a, final LinearLayout grid, final String key,
                                      List<BoxCard> cards) {
        final Context ui = BoxUi.scaled(a);
        final boolean side = "Side".equals(key);
        if (!side) {
            // 滑动模式：3×3 九宫格应用列表（每页 9 张，适配车机右侧区域）
            final int cols = 3;
            final int rows = 3;
            final int perPage = cols * rows;
            final int gapDp = 8;
            final int gap = BoxUi.dp(ui, gapDp);
            int availH = heightDp(a) - 136;
            int cellHDp = Math.min(92, Math.max(70, (availH - gapDp * 2) / rows));
            int cellWDp = Math.min(112, Math.max(82, cellHDp + 14));
            final int cw = BoxUi.dp(ui, cellWDp);
            final int ch = BoxUi.dp(ui, cellHDp);

            int pages = Math.max(1, (cards.size() + perPage - 1) / perPage);
            if (page >= pages) page = pages - 1;
            if (page < 0) page = 0;

            bindAddOnLongPress(a, grid, grid, findByName(a, "desktopAppCol" + key));

            if (cards.isEmpty()) {
                View hit = new View(ui);
                bindAddOnLongPress(a, grid, hit);
                grid.addView(hit, new LinearLayout.LayoutParams(cw * cols + gap * 2, ch * 2 + gap));
            } else {
                int start = page * perPage;
                int end = Math.min(cards.size(), start + perPage);
                int count = end - start;
                int usedRows = (count + cols - 1) / cols;
                for (int r = 0; r < usedRows; r++) {
                    LinearLayout row = BoxUi.row(ui);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams rlp = BoxUi.lp(-2, -2);
                    if (r > 0) rlp.topMargin = gap;
                    grid.addView(row, rlp);
                    for (int c = 0; c < cols; c++) {
                        int idx = start + r * cols + c;
                        if (idx >= end) break;
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cw, ch);
                        if (c > 0) lp.leftMargin = gap;
                        row.addView(buildGridTile(a, grid, cards.get(idx)), lp);
                    }
                }
            }
            bindPager(a, grid, key, pages);
            return;
        }

        final int baseW = SQUARE_SIDE_W_DP;
        final int baseH = SQUARE_SIDE_H_DP;
        final int gap = BoxUi.dp(ui, 8);

        int perPage = 2;
        int pages = Math.max(1, (cards.size() + perPage - 1) / perPage);
        if (page >= pages) {
            page = pages - 1;
        }
        if (page < 0) {
            page = 0;
        }

        bindAddOnLongPress(a, grid, grid, findByName(a, "desktopAppCol" + key));

        int startRow = page * perPage;
        int n = Math.max(1, Math.min(perPage, cards.size() - startRow));
        int cwDp = n >= 2 ? baseW : Math.min(baseW + 52, 184);
        int chDp = n >= 2 ? baseH : Math.min(baseH + 18, 156);
        final int cw = BoxUi.dp(ui, cwDp);
        final int ch = BoxUi.dp(ui, chDp);

        LinearLayout row = BoxUi.row(ui);
        row.setGravity(Gravity.CENTER_VERTICAL);
        grid.addView(row);

        if (cards.isEmpty()) {
            View hit = new View(ui);
            bindAddOnLongPress(a, grid, hit);
            row.addView(hit, new LinearLayout.LayoutParams(cw, ch));
        } else {
            int start = page * perPage;
            int end = Math.min(cards.size(), start + perPage);
            for (int i = start; i < end; i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cw, ch);
                lp.rightMargin = gap;
                row.addView(buildSquareCard(a, grid, cards.get(i), i + 1), lp);
            }
        }
        bindPager(a, grid, key, pages);
    }

    /** 九宫格小卡：图标 + 单行名称，紧凑清晰，运行中给 lime 边，未安装给 danger 边。 */
    private static View buildGridTile(final Activity a, final LinearLayout grid, final BoxCard card) {
        Context ui = BoxUi.scaled(a);
        Bitmap bmp = BoxIcons.icon(ui, a.getPackageManager(), card.pkg);
        String label = card.displayName(a, a.getPackageManager());
        boolean installed = BoxIcons.installed(a, card.pkg);
        boolean running = installed && BoxLaunch.isRunningCached(card.pkg);

        LinearLayout box = BoxUi.col(ui);
        box.setTag(TAG_NO_TINT);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL,
                running ? BoxUi.SIGNAL : (installed ? BoxUi.RULE : BoxUi.DANGER)));
        box.setPadding(BoxUi.dp(ui, 6), BoxUi.dp(ui, 8), BoxUi.dp(ui, 6), BoxUi.dp(ui, 6));

        int icon = BoxUi.dp(ui, 34);
        if (bmp != null) {
            ImageView iv = new ImageView(ui);
            iv.setImageBitmap(bmp);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (!installed) iv.setAlpha(0.45f);
            box.addView(iv, BoxUi.lp(icon, icon));
        } else {
            TextView ghost = BoxUi.text(ui, label.length() > 0 ? label.substring(0, 1) : "?",
                    14f, BoxUi.MUTED, true);
            ghost.setGravity(Gravity.CENTER);
            ghost.setBackgroundDrawable(BoxUi.panel(BoxUi.CHIP, BoxUi.RULE));
            box.addView(ghost, BoxUi.lp(icon, icon));
        }

        TextView name = BoxUi.text(ui, label, 11f,
                installed ? BoxUi.INK : BoxUi.MUTED, false);
        name.setSingleLine(true);
        name.setGravity(Gravity.CENTER);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = BoxUi.lp(-1, -2);
        nlp.topMargin = BoxUi.dp(ui, 5);
        box.addView(name, nlp);

        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!BoxIcons.installed(a, card.pkg)) {
                    BoxToast.show(a, "未安装 · 长按可移除卡片");
                    return;
                }
                BoxLaunch.Result r = BoxLaunch.launch(a, card);
                BoxToast.show(a, r.message);
            }
        });
        box.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                showCardMenu(a, grid, card);
                return true;
            }
        });
        return box;
    }

    /** 方形卡：图标居中、名称一行；运行中给 lime 边，未安装给 danger 边。 */
    private static View buildSquareCard(final Activity a, final LinearLayout grid,
                                        final BoxCard card, final int order) {
        Context ui = BoxUi.scaled(a);
        Bitmap bmp = BoxIcons.icon(ui, a.getPackageManager(), card.pkg);
        String label = card.displayName(a, a.getPackageManager());
        boolean installed = BoxIcons.installed(a, card.pkg);
        boolean running = installed && BoxLaunch.isRunningCached(card.pkg);

        LinearLayout box = BoxUi.col(ui);
        box.setTag(TAG_NO_TINT);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL,
                running ? BoxUi.SIGNAL : (installed ? BoxUi.RULE : BoxUi.DANGER)));
        box.setPadding(BoxUi.dp(ui, 10), BoxUi.dp(ui, 14), BoxUi.dp(ui, 10), BoxUi.dp(ui, 10));

        TextView no = BoxUi.eyebrow(ui, "// " + pad2(order), running ? BoxUi.SIGNAL : BoxUi.MUTED);
        no.setGravity(Gravity.CENTER);
        box.addView(no);

        int icon = BoxUi.dp(ui, 40);
        if (bmp != null) {
            ImageView iv = new ImageView(ui);
            iv.setImageBitmap(bmp);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (!installed) iv.setAlpha(0.45f);
            box.addView(iv, BoxUi.lp(icon, icon));
        } else {
            TextView ghost = BoxUi.text(ui, label.length() > 0 ? label.substring(0, 1) : "?",
                    15f, BoxUi.MUTED, true);
            ghost.setGravity(Gravity.CENTER);
            ghost.setBackgroundDrawable(BoxUi.panel(BoxUi.CHIP, BoxUi.RULE));
            box.addView(ghost, BoxUi.lp(icon, icon));
        }

        TextView name = BoxUi.text(ui, label, 12f,
                installed ? BoxUi.INK : BoxUi.MUTED, false);
        name.setSingleLine(true);
        name.setGravity(Gravity.CENTER);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = BoxUi.lp(-1, -2);
        nlp.topMargin = BoxUi.dp(ui, 8);
        box.addView(name, nlp);

        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!BoxIcons.installed(a, card.pkg)) {
                    BoxToast.show(a, "未安装 · 长按可移除卡片");
                    return;
                }
                BoxLaunch.Result r = BoxLaunch.launch(a, card);
                BoxToast.show(a, r.message);
            }
        });
        box.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                showCardMenu(a, grid, card);
                return true;
            }
        });
        return box;
    }

    /** 「+」也是 96×96 的一格：横排里它和卡片等大，节奏才整齐。 */
    
    private static View buildCard(final Activity a, final LinearLayout grid, final String key,
                                  final BoxCard card, final int order, int width, int height) {
        Context ui = BoxUi.scaled(a);
        Bitmap bmp = BoxIcons.icon(ui, a.getPackageManager(), card.pkg);
        String label = card.displayName(a, a.getPackageManager());
        boolean installed = BoxIcons.installed(a, card.pkg);
        boolean running = installed && BoxLaunch.isRunningCached(card.pkg);

        LinearLayout box = BoxUi.col(ui);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setTag(TAG_NO_TINT);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL, running ? BoxUi.SIGNAL : BoxUi.RULE));
        box.setPadding(BoxUi.dp(ui, 10), BoxUi.dp(ui, 10), BoxUi.dp(ui, 10), BoxUi.dp(ui, 10));

        TextView tag = BoxUi.eyebrow(ui, "// " + pad2(order), running ? BoxUi.SIGNAL : BoxUi.MUTED);
        tag.setGravity(Gravity.CENTER);
        box.addView(tag);

        if (bmp != null) {
            ImageView iv = new ImageView(ui);
            iv.setImageBitmap(bmp);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ilp = BoxUi.lp(BoxUi.dp(ui, 76), BoxUi.dp(ui, 76));
            ilp.topMargin = BoxUi.dp(ui, 14);
            box.addView(iv, ilp);
        } else {
            // 应用被卸载也要留一张看得见的卡，否则用户没有地方长按删掉它
            TextView ghost = BoxUi.text(ui, label.length() > 0 ? label.substring(0, 1) : "?",
                    24f, BoxUi.MUTED, true);
            ghost.setGravity(Gravity.CENTER);
            ghost.setBackgroundDrawable(BoxUi.panel(BoxUi.CHIP, BoxUi.RULE));
            LinearLayout.LayoutParams glp = BoxUi.lp(BoxUi.dp(ui, 76), BoxUi.dp(ui, 76));
            glp.topMargin = BoxUi.dp(ui, 14);
            box.addView(ghost, glp);
        }

        TextView en = BoxUi.eyebrow(ui, "CRATE / " + pad2(order), BoxUi.MUTED);
        en.setGravity(Gravity.CENTER);
        en.setPadding(0, BoxUi.dp(ui, 10), 0, 0);
        box.addView(en);

        box.addView(BoxUi.hairline(ui, BoxUi.RULE), BoxUi.lp(-1, 1));

        TextView kind = BoxUi.text(ui, order == 1 ? "01 / DEFAULT" : pad2(order) + " / LINK",
                11f, running ? BoxUi.SIGNAL : BoxUi.MUTED, true);
        kind.setGravity(Gravity.CENTER);
        kind.setPadding(0, BoxUi.dp(ui, 8), 0, 0);
        box.addView(kind);

        TextView name = BoxUi.text(ui, label, 22f, installed ? BoxUi.INK : BoxUi.MUTED, true);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = BoxUi.lp(-1, -2);
        nlp.topMargin = BoxUi.dp(ui, 6);
        box.addView(name, nlp);

        String realName = label;
        try {
            realName = a.getPackageManager()
                    .getApplicationLabel(a.getPackageManager().getApplicationInfo(card.pkg, 0)).toString();
        } catch (Throwable ignored) {
        }
        String tail = card.pkg.substring(card.pkg.lastIndexOf('.') + 1);
        TextView sub = BoxUi.text(ui, realName + " / " + tail, 10f, BoxUi.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = BoxUi.lp(-1, -2);
        slp.topMargin = BoxUi.dp(ui, 3);
        box.addView(sub, slp);

        // 中间留白把"状态 / 版本"压到卡底 —— carlink 的卡片就是这种上重下轻的结构
        View spacer = new View(ui);
        box.addView(spacer, BoxUi.lp(-1, 0, 1f));

        box.addView(BoxUi.hairline(ui, BoxUi.RULE), BoxUi.lp(-1, 1));

        String status = running ? "● 运行中" : (installed ? "○ 就绪" : "未安装");
        TextView st = BoxUi.text(ui, status, 10f,
                running ? BoxUi.SIGNAL : (installed ? BoxUi.MUTED : BoxUi.DANGER), false);
        st.setGravity(Gravity.CENTER);
        st.setPadding(0, BoxUi.dp(ui, 7), 0, 0);
        box.addView(st);

        TextView ver = BoxUi.text(ui,
                installed ? BoxIcons.versionOf(a, card.pkg) : "NOT INSTALLED", 12f, BoxUi.MUTED, false);
        ver.setGravity(Gravity.CENTER);
        ver.setSingleLine(true);
        ver.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ver.setPadding(0, BoxUi.dp(ui, 3), 0, 0);
        box.addView(ver);

        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!BoxIcons.installed(a, card.pkg)) {
                    BoxToast.show(a, "未安装 · 长按可移除卡片");
                    return;
                }
                BoxLaunch.Result r = BoxLaunch.launch(a, card);
                BoxToast.show(a, r.message);
            }
        });
        box.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                showCardMenu(a, grid, card);
                return true;
            }
        });
        return box;
    }

    
    /** 长按卡片：顺序调整放在这里而不是拖拽——车机上手一抖就把卡拖飞，显式"左移/右移"更可靠。 */
    /**
     * 长按卡片的编辑面板：改成"一行一个操作"的列表，而不是挤在一条横排文字里。
     *
     * 横排那版每个操作只有 2~3 个字、行高不到 20dp，车机上基本点不准；
     * 现在每行 48dp、左侧带序号、右侧带指示箭头，主操作（移除）用 danger 色单独隔开。
     */
    static void showCardMenu(final Activity a, final LinearLayout grid, final BoxCard card) {
        final Context ui = BoxUi.scaled(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        boolean installed = BoxIcons.installed(a, card.pkg);
        boolean running = installed && BoxLaunch.isRunningCached(card.pkg);

        LinearLayout box = BoxUi.col(ui);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
        box.setPadding(BoxUi.dp(ui, 26), BoxUi.dp(ui, 20), BoxUi.dp(ui, 26), BoxUi.dp(ui, 16));

        box.addView(BoxUi.eyebrow(ui, "// CARD", running ? BoxUi.SIGNAL : BoxUi.MUTED));
        TextView title = BoxUi.text(ui, card.displayName(a, a.getPackageManager()),
                20f, BoxUi.INK, true);
        title.setPadding(0, BoxUi.dp(ui, 8), 0, 0);
        box.addView(title);

        TextView pkg = BoxUi.text(ui, card.pkg, 10f, BoxUi.MUTED, false);
        pkg.setPadding(0, BoxUi.dp(ui, 4), 0, 0);
        box.addView(pkg);

        String status = running ? "● 运行中" : (installed ? "○ 就绪" : "未安装");
        TextView st = BoxUi.text(ui, status, 11f,
                running ? BoxUi.SIGNAL : (installed ? BoxUi.MUTED : BoxUi.DANGER), false);
        st.setPadding(0, BoxUi.dp(ui, 6), 0, 0);
        box.addView(st);

        LinearLayout.LayoutParams hlp = BoxUi.lp(-1, 1);
        hlp.topMargin = BoxUi.dp(ui, 14);
        box.addView(BoxUi.hairline(ui, BoxUi.RULE), hlp);

        menuRow(ui, box, d, "01", "重命名", BoxUi.INK, new Runnable() {
            public void run() {
                BoxRename.show(a, card, new Runnable() {
                    public void run() {
                        renderAll(a);
                    }
                });
            }
        });
        menuRow(ui, box, d, "02", "添加卡片", BoxUi.SIGNAL, new Runnable() {
            public void run() {
                BoxPicker.show(a, grid);
            }
        });
        menuRow(ui, box, d, "03", "左移一位", BoxUi.INK, new Runnable() {
            public void run() {
                if (BoxStore.move(a, card.pkg, -1)) {
                    page = 0;
                    renderAll(a);
                } else {
                    BoxToast.show(a, "已经在最前面");
                }
            }
        });
        menuRow(ui, box, d, "04", "右移一位", BoxUi.INK, new Runnable() {
            public void run() {
                if (BoxStore.move(a, card.pkg, 1)) {
                    page = 0;
                    renderAll(a);
                } else {
                    BoxToast.show(a, "已经在最后面");
                }
            }
        });
        menuRow(ui, box, d, "05", card.enabled ? "隐藏" : "显示",
                BoxUi.INK, new Runnable() {
                    public void run() {
                        BoxStore.setEnabled(a, card.pkg, !card.enabled);
                        page = 0;
                        renderAll(a);
                    }
                });
        menuRow(ui, box, d, "06", "移除", BoxUi.DANGER, new Runnable() {
            public void run() {
                BoxStore.remove(a, card.pkg);
                page = 0;
                renderAll(a);
            }
        });

        LinearLayout.LayoutParams hlp2 = BoxUi.lp(-1, 1);
        hlp2.topMargin = BoxUi.dp(ui, 12);
        box.addView(BoxUi.hairline(ui, BoxUi.RULE), hlp2);

        LinearLayout foot = BoxUi.row(ui);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        TextView manage = BoxUi.link(ui, "管理全部卡片", BoxUi.SIGNAL);
        manage.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
                a.startActivity(new Intent(a, BoxManageActivity.class));
            }
        });
        foot.addView(manage);
        View grow = new View(ui);
        foot.addView(grow, BoxUi.lp(0, 1, 1f));
        TextView cancel = BoxUi.link(ui, "取消", BoxUi.MUTED);
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
            }
        });
        foot.addView(cancel);
        LinearLayout.LayoutParams flp = BoxUi.lp(-1, -2);
        flp.topMargin = BoxUi.dp(ui, 12);
        box.addView(foot, flp);

        android.widget.ScrollView sv = new android.widget.ScrollView(ui);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFillViewport(false);
        sv.addView(box);
        d.setContentView(sv);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(BoxUi.dp(ui, 470), (int) (BoxUi.screenWidthPx(a) * 0.88f));
            lp.height = Math.min(BoxUi.dp(ui, 452), (int) (BoxUi.screenHeightPx(a) * 0.90f));
            w.setAttributes(lp);
        }
        BoxUi.fullscreen(d);
        d.show();
    }

    /** 弹窗里的一行操作：序号 + 文字 + 右侧箭头，整行 44dp 可点。 */
    private static void menuRow(Context ui, LinearLayout parent, final Dialog d,
                                String no, String label, int color, final Runnable action) {
        LinearLayout row = BoxUi.row(ui);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(BoxUi.dp(ui, 2), 0, BoxUi.dp(ui, 2), 0);
        row.setTag(TAG_NO_TINT);
        row.addView(BoxUi.eyebrow(ui, no, BoxUi.MUTED));

        TextView t = BoxUi.text(ui, label, 14f, color, false);
        LinearLayout.LayoutParams tlp = BoxUi.lp(0, -2, 1f);
        tlp.leftMargin = BoxUi.dp(ui, 14);
        row.addView(t, tlp);

        row.addView(BoxUi.text(ui, "\u203a", 18f,
                color == BoxUi.DANGER ? BoxUi.DANGER : BoxUi.MUTED, false));

        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
                action.run();
            }
        });
        parent.addView(row, BoxUi.lp(-1, BoxUi.dp(ui, 44)));
    }




    static String pad2(int v) {
        return v < 10 ? "0" + v : String.valueOf(v);
    }
}
