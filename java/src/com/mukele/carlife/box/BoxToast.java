package com.mukele.carlife.box;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/**
 * 应用内提示条，替代系统 Toast。
 *
 * 为什么不用 Toast：系统 Toast 是浅色圆角胶囊（Holo/Material 由系统主题决定），
 * 在这套深色直角 UI 上像一张贴纸；而且它挂在 WindowManager 上，位置与样式都改不了。
 * 这里直接在 decorView 上加一个 TextView —— 同一套 token（panel/rule/ink），
 * 位置固定在底部居中，2 秒后自己收起。
 *
 * 用 WeakReference 持有当前 TextView，避免静态引用泄漏已销毁的 Activity。
 */
public final class BoxToast {

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static WeakReference<TextView> currentRef;
    private static Runnable pending;

    private BoxToast() {
    }

    public static void show(Activity a, String msg) {
        if (a == null || a.isFinishing() || msg == null || msg.length() == 0) {
            return;
        }
        ViewGroup root = (ViewGroup) a.getWindow().getDecorView();
        if (root == null) {
            return;
        }

        TextView t = currentRef == null ? null : currentRef.get();
        if (t == null || t.getParent() != root) {
            android.content.Context ui = BoxUi.scaled(a);
            t = new TextView(ui);
            t.setTextSize(12f);
            t.setTextColor(BoxUi.INK);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setBackgroundDrawable(BoxUi.panel(BoxUi.PANEL_SOLID, BoxUi.RULE));
            t.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
            t.setPadding(BoxUi.dp(ui, 18), BoxUi.dp(ui, 9), BoxUi.dp(ui, 16), BoxUi.dp(ui, 9));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = BoxUi.dp(ui, 26);
            root.addView(t, lp);
            currentRef = new WeakReference<TextView>(t);
        }

        t.setText(msg);
        t.setVisibility(View.VISIBLE);
        if (pending != null) {
            HANDLER.removeCallbacks(pending);
        }
        final WeakReference<TextView> targetRef = currentRef;
        pending = new Runnable() {
            public void run() {
                TextView cur = targetRef == null ? null : targetRef.get();
                if (cur != null) {
                    cur.setVisibility(View.GONE);
                }
            }
        };
        HANDLER.postDelayed(pending, 2000L);
    }

    /** Activity 销毁前调用，避免把 View 留在已经拆掉的窗口里。 */
    public static void detach() {
        if (pending != null) {
            HANDLER.removeCallbacks(pending);
            pending = null;
        }
        currentRef = null;
    }
}
