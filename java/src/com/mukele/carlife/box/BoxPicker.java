package com.mukele.carlife.box;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 「+」打开的应用选择面板。
 *
 * 与 mod2 那版相比多两件事（都是从 carbox 的选择器带过来的）：
 * 1. 搜索框：车机装的应用往往几十个，纯滚动找太慢；
 * 2. 每行显示包名：同名应用（比如两个"音乐"）只能靠包名分辨。
 *
 * 仍然是自绘 BaseAdapter 而不是系统 simple_list_item_1——系统行在 Holo 深底上是灰字、且不带图标。
 */
public final class BoxPicker {

    private BoxPicker() {
    }

    public static void show(final Activity a, final LinearLayout grid) {
        show(a, new Runnable() {
            public void run() {
                BoxDesktop.renderAll(a);
            }
        });
    }

    public static void show(final Activity a, final Runnable onAdded) {
        List<String[]> apps = BoxIcons.candidates(a, false);
        if (apps.isEmpty()) {
            BoxToast.show(a, "没有更多可添加的应用");
            return;
        }

        final Context ui = BoxUi.scaled(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = BoxUi.col(ui);
        panel.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
        panel.setPadding(BoxUi.dp(ui, 18), BoxUi.dp(ui, 14), BoxUi.dp(ui, 18), BoxUi.dp(ui, 8));

        panel.addView(BoxUi.eyebrow(ui, "// ADD CARD", BoxUi.MUTED));
        TextView head = BoxUi.text(ui, "添加卡片", 16f, BoxUi.INK, true);
        head.setPadding(0, BoxUi.dp(ui, 4), 0, 0);
        panel.addView(head);

        TextView hint = BoxUi.text(ui, "选择要放到待机页的应用 · 共 " + apps.size() + " 个可添加",
                10f, BoxUi.MUTED, false);
        hint.setPadding(0, BoxUi.dp(ui, 4), 0, BoxUi.dp(ui, 8));
        panel.addView(hint);

        final EditText search = new EditText(ui);
        search.setHint("搜索应用名或包名");
        search.setSingleLine(true);
        search.setTextSize(12f);
        search.setTextColor(BoxUi.INK);
        search.setHintTextColor(BoxUi.MUTED);
        search.setBackgroundDrawable(BoxUi.panel(BoxUi.CHIP, BoxUi.RULE));
        search.setPadding(BoxUi.dp(ui, 10), BoxUi.dp(ui, 6), BoxUi.dp(ui, 10), BoxUi.dp(ui, 6));
        LinearLayout.LayoutParams slp = BoxUi.lp(-1, -2);
        slp.bottomMargin = BoxUi.dp(ui, 6);
        panel.addView(search, slp);

        final List<String[]> all = apps;
        final List<String[]> filtered = new ArrayList<String[]>(apps);

        final ListView lv = new ListView(ui);
        lv.setDividerHeight(0);
        lv.setCacheColorHint(Color.TRANSPARENT);
        lv.setBackgroundColor(BoxUi.PANEL_SOLID);

        final BaseAdapter adapter = new BaseAdapter() {
            public int getCount() {
                return filtered.size();
            }

            public Object getItem(int i) {
                return filtered.get(i);
            }

            public long getItemId(int i) {
                return i;
            }

            public View getView(int pos, View convert, ViewGroup parent) {
                String[] app = filtered.get(pos);
                LinearLayout row = BoxUi.row(ui);
                row.setPadding(BoxUi.dp(ui, 4), BoxUi.dp(ui, 6), BoxUi.dp(ui, 6), BoxUi.dp(ui, 6));

                Bitmap bmp = BoxIcons.icon(ui, a.getPackageManager(), app[1]);
                if (bmp != null) {
                    ImageView iv = new ImageView(ui);
                    iv.setImageBitmap(bmp);
                    row.addView(iv, BoxUi.lp(BoxUi.dp(ui, 34), BoxUi.dp(ui, 34)));
                }

                LinearLayout texts = BoxUi.col(ui);
                TextView nm = BoxUi.text(ui, app[0], 13f, BoxUi.INK, false);
                nm.setSingleLine(true);
                nm.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(nm);
                TextView pk = BoxUi.text(ui, app[1], 9f, BoxUi.MUTED, false);
                pk.setSingleLine(true);
                pk.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(pk);
                LinearLayout.LayoutParams tlp = BoxUi.lp(0, -2, 1f);
                tlp.leftMargin = BoxUi.dp(ui, 12);
                row.addView(texts, tlp);

                TextView plus = BoxUi.text(ui, "＋", 16f, BoxUi.SIGNAL, true);
                plus.setGravity(Gravity.CENTER);
                row.addView(plus);
                return row;
            }
        };
        lv.setAdapter(adapter);
        panel.addView(lv, BoxUi.lp(-1, 0, 1f));

        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {
            }

            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            public void afterTextChanged(Editable s) {
                String q = s == null ? "" : s.toString().trim().toLowerCase();
                filtered.clear();
                for (int i = 0; i < all.size(); i++) {
                    String[] app = all.get(i);
                    if (q.length() == 0
                            || app[0].toLowerCase().contains(q)
                            || app[1].toLowerCase().contains(q)) {
                        filtered.add(app);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });

        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                String[] app = filtered.get(pos);
                boolean added = BoxStore.add(a, app[1], app[2]);
                if (!added) {
                    BoxToast.show(a, "卡片已满或已存在（上限 " + BoxStore.MAX + " 张）");
                    return;
                }
                d.dismiss();
                if (onAdded != null) {
                    onAdded.run();
                }
                BoxToast.show(a, "已添加 " + app[0]);
            }
        });

        LinearLayout foot = BoxUi.row(ui);
        foot.setGravity(Gravity.END);
        TextView cancel = BoxUi.link(ui, "取消", BoxUi.MUTED);
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
            }
        });
        foot.addView(cancel);
        panel.addView(foot, BoxUi.lp(-1, -2));

        d.setContentView(panel);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            WindowManager.LayoutParams lp = w.getAttributes();
            int maxW = (int) (BoxUi.screenWidthPx(a) * 0.86f);
            int maxH = (int) (BoxUi.screenHeightPx(a) * 0.88f);
            lp.width = Math.min(BoxUi.dp(ui, 500), maxW);
            lp.height = Math.min(BoxUi.dp(ui, 430), maxH);
            w.setAttributes(lp);
            // 搜索框不自动抢焦点：车机上软键盘一弹就把列表挡住一半，用户还得先关键盘才能选应用
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        BoxUi.fullscreen(d);
        d.show();
    }
}
