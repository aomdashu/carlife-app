package com.mukele.carlife.box;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 卡片改名。
 *
 * 为什么需要它：卡片名字默认取系统的应用名，车机上常见"同名应用"（两个"音乐"、两个"投屏"），
 * 或者应用名本身就是一串英文（Free Auto），放进两三个字的格子里只能被截断。
 * 改名只影响显示，不改包名、不改启动入口 —— 所以不需要动任何权限或系统设置。
 */
public final class BoxRename {

    private BoxRename() {
    }

    /**
     * 常用名。车机上多数没有软键盘（这块屏是投屏用的，系统输入法往往被裁掉），
     * 所以改名不能只靠 EditText —— 这里给一组点选名，点一下填进输入框，再点保存。
     * 输入框仍然保留：有键盘的设备可以直接打。
     */
    private static final String[] PRESETS = {
            "投屏", "盒子", "导航", "音乐", "视频", "电话",
            "设置", "文件", "浏览", "地图", "语音", "相机"
    };

    public static void show(final Activity a, final BoxCard card, final Runnable onDone) {
        final Context ui = BoxUi.scaled(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = BoxUi.col(ui);
        box.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
        box.setPadding(BoxUi.dp(ui, 20), BoxUi.dp(ui, 16), BoxUi.dp(ui, 20), BoxUi.dp(ui, 12));

        box.addView(BoxUi.eyebrow(ui, "// RENAME", BoxUi.MUTED));

        TextView title = BoxUi.text(ui,
                BoxIcons.label(a, a.getPackageManager(), card.pkg), 15f, BoxUi.INK, true);
        title.setPadding(0, BoxUi.dp(ui, 6), 0, 0);
        box.addView(title);

        TextView pkg = BoxUi.text(ui, card.pkg, 10f, BoxUi.MUTED, false);
        pkg.setPadding(0, BoxUi.dp(ui, 3), 0, 0);
        box.addView(pkg);

        final EditText input = new EditText(ui);
        input.setSingleLine(true);
        input.setText(card.alias == null ? "" : card.alias);
        input.setHint(BoxIcons.label(a, a.getPackageManager(), card.pkg));
        input.setTextColor(BoxUi.INK);
        input.setHintTextColor(BoxUi.MUTED);
        input.setTextSize(14f);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        // 卡片名只有一两行宽，超过 12 个字必然被截断，直接在输入层拦住
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(12)});
        input.setBackgroundDrawable(BoxUi.panel(BoxUi.CHIP, BoxUi.RULE));
        input.setPadding(BoxUi.dp(ui, 10), BoxUi.dp(ui, 8), BoxUi.dp(ui, 10), BoxUi.dp(ui, 8));
        LinearLayout.LayoutParams ilp = BoxUi.lp(-1, -2);
        ilp.topMargin = BoxUi.dp(ui, 12);
        box.addView(input, ilp);

        TextView hint = BoxUi.text(ui, "留空 = 用系统应用名 · 最多 12 字", 9f, BoxUi.MUTED, false);
        hint.setPadding(0, BoxUi.dp(ui, 6), 0, 0);
        box.addView(hint);

        // 点选常用名：不需要键盘
        LinearLayout presetRows = BoxUi.col(ui);
        presetRows.setPadding(0, BoxUi.dp(ui, 10), 0, 0);
        LinearLayout line = null;
        for (int i = 0; i < PRESETS.length; i++) {
            if (i % 6 == 0) {
                line = BoxUi.row(ui);
                presetRows.addView(line);
            }
            final String name = PRESETS[i];
            TextView chip = BoxUi.chip(ui, name, BoxUi.CHIP, BoxUi.INK);
            chip.setTextSize(11f);
            chip.setSingleLine(true);
            chip.setPadding(BoxUi.dp(ui, 4), BoxUi.dp(ui, 6), BoxUi.dp(ui, 4), BoxUi.dp(ui, 6));
            LinearLayout.LayoutParams clp = BoxUi.lp(0, -2, 1f);
            if (i % 6 != 0) {
                clp.leftMargin = BoxUi.dp(ui, 4);
            }
            clp.topMargin = BoxUi.dp(ui, 4);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    input.setText(name);
                    input.setSelection(input.getText().length());
                }
            });
            line.addView(chip, clp);
        }
        box.addView(presetRows);

        LinearLayout acts = BoxUi.row(ui);
        acts.setGravity(Gravity.END);
        acts.setPadding(0, BoxUi.dp(ui, 14), 0, 0);

        TextView clear = BoxUi.link(ui, "用系统名", BoxUi.MUTED);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                input.setText("");
            }
        });
        acts.addView(clear);

        TextView cancel = BoxUi.link(ui, "取消", BoxUi.MUTED);
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
            }
        });
        acts.addView(cancel);

        TextView save = BoxUi.link(ui, "保存", BoxUi.SIGNAL);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                // 变量名不能也叫 v：外层 onClick(View v) 的参数会遮蔽同名局部变量
                String value = input.getText() == null ? "" : input.getText().toString();
                BoxStore.rename(a, card.pkg, value);
                d.dismiss();
                if (onDone != null) {
                    onDone.run();
                }
                BoxToast.show(a, value.trim().length() == 0 ? "已恢复系统名" : "已改名");
            }
        });
        acts.addView(save);
        box.addView(acts);

        ScrollView sv = new ScrollView(ui);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(box);
        d.setContentView(sv);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min(BoxUi.dp(ui, 380), (int) (BoxUi.screenWidthPx(a) * 0.86f));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
            int maxH = (int) (BoxUi.screenHeightPx(a) * 0.90f);
            sv.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            if (sv.getMeasuredHeight() > maxH) {
                lp.height = maxH;
                w.setAttributes(lp);
            }
        }
        BoxUi.fullscreen(d);
        d.show();
        // 不 requestFocus：车机软键盘常是全屏的，一弹出来就把对话框遮住
        if (w != null) {
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
    }
}
