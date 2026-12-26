package com.mukele.carlife.box;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * 卡片管理页：顺序、移除、批量查看都在这儿。
 *
 * 为什么不跟待机页合并成一个可拖拽网格：车机屏幕是电阻/电容触摸、手指粗、
 * 车在动，拖拽排序的成功率极低。这里用显式的 ↑ ↓ 按钮，一次一格，
 * 按下去就有反馈，比"按住拖动"可靠得多。
 *
 * 这个 Activity 在构建时由 manifest.py 注册为 {@code com.mukele.carlife.box.BoxManageActivity}，
 * 因此必须放在带包名的类里（默认包的类无法在 manifest 里被正确解析）。
 */
public class BoxManageActivity extends Activity {

    /** 同进程活跃计数：用户在卡片管理页时暂停 BoxBoot 后台接管自杀计时。 */
    private static int activeCount = 0;
    private static long lastStopAt = 0L;

    public static boolean isActive() {
        return activeCount > 0 || (System.currentTimeMillis() - lastStopAt < 2000L);
    }

    private LinearLayout listBox;
    private TextView empty;
    private TextView countLabel;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(BoxUi.scaled(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 深色、无标题栏：这个页面只服务于卡片，不能带 ActionBar 把车机的红色主题露出来
        if (Build.VERSION.SDK_INT >= 11) {
            setTheme(android.R.style.Theme_Holo_NoActionBar);
        }
        super.onCreate(savedInstanceState);
        buildUi();
        applyFullscreen();
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        activeCount++;
    }

    @Override
    protected void onStop() {
        super.onStop();
        activeCount = Math.max(0, activeCount - 1);
        lastStopAt = System.currentTimeMillis();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyFullscreen();
        }
    }

    private void applyFullscreen() {
        try {
            android.view.Window w = getWindow();
            if (w == null) {
                return;
            }
            w.setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } catch (Throwable ignored) {
        }
    }

    private void buildUi() {
        Context ui = BoxUi.scaled(this);
        LinearLayout root = BoxUi.col(ui);
        root.setBackgroundColor(BoxUi.GROUND);
        root.setPadding(BoxUi.dp(ui, 40), BoxUi.dp(ui, 24), BoxUi.dp(ui, 40), BoxUi.dp(ui, 20));

        LinearLayout bar = BoxUi.row(ui);
        TextView back = BoxUi.chip(ui, "‹ 返回", BoxUi.CHIP, BoxUi.INK);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        bar.addView(back);

        LinearLayout titleBox = BoxUi.col(ui);
        TextView eyebrow = BoxUi.eyebrow(ui, "// APPLICATION CARDS", BoxUi.MUTED);
        titleBox.addView(eyebrow);
        TextView title = BoxUi.text(ui, "卡片管理", 24f, BoxUi.INK, true);
        title.setPadding(0, BoxUi.dp(ui, 4), 0, 0);
        titleBox.addView(title);
        LinearLayout.LayoutParams tlp = BoxUi.lp(0, -2, 1f);
        tlp.leftMargin = BoxUi.dp(ui, 20);
        bar.addView(titleBox, tlp);

        TextView add = BoxUi.chip(ui, "＋ 添加应用", BoxUi.CHIP, BoxUi.SIGNAL);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                BoxPicker.show(BoxManageActivity.this, new Runnable() {
                    public void run() {
                        refresh();
                    }
                });
            }
        });
        bar.addView(add);
        root.addView(bar);

        root.addView(BoxUi.hairline(ui, BoxUi.RULE), BoxUi.lp(-1, 1));

        LinearLayout meta = BoxUi.row(ui);
        meta.setPadding(0, BoxUi.dp(ui, 10), 0, BoxUi.dp(ui, 10));
        countLabel = BoxUi.text(ui, "", 11f, BoxUi.MUTED, false);
        meta.addView(countLabel, BoxUi.lp(0, -2, 1f));
        TextView tip = BoxUi.text(ui, "启动一张卡会先停掉其它卡片的应用", 10f, BoxUi.MUTED, false);
        meta.addView(tip);
        root.addView(meta);

        ScrollView sv = new ScrollView(ui);
        listBox = BoxUi.col(ui);
        sv.addView(listBox, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, BoxUi.lp(-1, 0, 1f));

        empty = BoxUi.text(ui, "还没有卡片 · 点右上角「＋ 添加应用」，或在待机页空白处长按添加",
                12f, BoxUi.MUTED, false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, BoxUi.dp(ui, 40), 0, 0);
        root.addView(empty);

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        if (listBox == null) {
            return;
        }
        listBox.removeAllViews();
        List<BoxCard> cards = BoxStore.load(this);
        empty.setVisibility(cards.isEmpty() ? View.VISIBLE : View.GONE);
        countLabel.setText("已配置 " + cards.size() + " / " + BoxStore.MAX + " 张");

        for (int i = 0; i < cards.size(); i++) {
            final BoxCard card = cards.get(i);
            listBox.addView(buildRow(card, i + 1, cards.size()));
        }
    }

    private void rename(BoxCard card) {
        BoxRename.show(this, card, new Runnable() {
            public void run() {
                refresh();
            }
        });
    }

    private View buildRow(final BoxCard card, final int order, int total) {
        Context ui = BoxUi.scaled(this);
        LinearLayout row = BoxUi.row(ui);
        row.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
        row.setPadding(BoxUi.dp(ui, 14), BoxUi.dp(ui, 14), BoxUi.dp(ui, 10), BoxUi.dp(ui, 14));

        Bitmap bmp = BoxIcons.icon(ui, getPackageManager(), card.pkg);
        if (bmp != null) {
            ImageView iv = new ImageView(ui);
            iv.setImageBitmap(bmp);
            row.addView(iv, BoxUi.lp(BoxUi.dp(ui, 40), BoxUi.dp(ui, 40)));
        } else {
            TextView ghost = BoxUi.text(ui, "?", 16f, BoxUi.MUTED, true);
            ghost.setGravity(Gravity.CENTER);
            ghost.setBackgroundDrawable(BoxUi.panel(BoxUi.CHIP, BoxUi.RULE));
            row.addView(ghost, BoxUi.lp(BoxUi.dp(ui, 40), BoxUi.dp(ui, 40)));
        }

        LinearLayout texts = BoxUi.col(ui);
        String label = card.displayName(this, getPackageManager());
        boolean installed = BoxIcons.installed(this, card.pkg);
        TextView nm = BoxUi.text(ui, label, 14f, installed ? BoxUi.INK : BoxUi.MUTED, true);
        nm.setSingleLine(true);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        // 名字本身就是改名入口：车机上多一个"改名"按钮不如直接点名字自然
        nm.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                rename(card);
            }
        });
        texts.addView(nm);

        String detail = BoxDesktop.pad2(order) + (card.enabled ? "" : " · 已隐藏") + " · " + card.pkg
                + (installed ? "" : " · 未安装")
                + (TextUtils.isEmpty(card.activity) ? "" : "\n" + card.activity);
        TextView pk = BoxUi.text(ui, detail, 9f, BoxUi.MUTED, false);
        pk.setMaxLines(2);
        pk.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(pk);
        LinearLayout.LayoutParams tlp = BoxUi.lp(0, -2, 1f);
        tlp.leftMargin = BoxUi.dp(ui, 12);
        row.addView(texts, tlp);

        TextView rename = BoxUi.link(ui, "改名", BoxUi.INK);
        rename.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                rename(card);
            }
        });
        row.addView(rename);

        // 隐藏 ≠ 移除：隐藏只是不在首页出现，配置与顺序都留着，想用再打开
        TextView toggle = BoxUi.link(ui, card.enabled ? "隐藏" : "显示",
                card.enabled ? BoxUi.MUTED : BoxUi.SIGNAL);
        toggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                BoxStore.setEnabled(BoxManageActivity.this, card.pkg, !card.enabled);
                // 不再传 BoxManageActivity.this 调 BoxDesktop.renderAll，避免跨 Activity Context 泄漏和 BadTokenException；
                // 首页 BoxDesktop.watch 会在 1 秒内用 CarlifeActivity Context 自动重画。
                refresh();
            }
        });
        row.addView(toggle);

        TextView up = BoxUi.link(ui, "↑", order > 1 ? BoxUi.INK : BoxUi.CHIP);
        up.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!BoxStore.move(BoxManageActivity.this, card.pkg, -1)) {
                    BoxToast.show(BoxManageActivity.this, "已经在最前面");
                }
                refresh();
            }
        });
        row.addView(up);

        TextView down = BoxUi.link(ui, "↓", order < total ? BoxUi.INK : BoxUi.CHIP);
        down.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!BoxStore.move(BoxManageActivity.this, card.pkg, 1)) {
                    BoxToast.show(BoxManageActivity.this, "已经在最后面");
                }
                refresh();
            }
        });
        row.addView(down);

        TextView del = BoxUi.link(ui, "移除", BoxUi.DANGER);
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                BoxStore.remove(BoxManageActivity.this, card.pkg);
                BoxToast.show(BoxManageActivity.this, "已移除");
                refresh();
            }
        });
        row.addView(del);

        LinearLayout.LayoutParams rlp = BoxUi.lp(-1, -2);
        rlp.bottomMargin = BoxUi.dp(ui, 8);
        row.setLayoutParams(rlp);
        return row;
    }
}
