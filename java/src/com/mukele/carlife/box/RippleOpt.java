package com.mukele.carlife.box;

import android.os.SystemClock;
import android.view.View;
import android.view.ViewParent;

import java.util.WeakHashMap;

/**
 * 低配车机优化：对 HomeRippleView（首页外放环）做帧率节流与可见性门控。
 *
 * 原版 60fps 全速 invalidate()，且未判断 isShown / 窗口可见性 / 投屏状态，
 * 会导致隐藏布局和后台态也持续触发重绘。这里改为：
 *   1. 不可见或窗口不可见时直接跳过（0 开销）；
 *   2. 节流到 ~24fps（42ms 间隔），低配车机降低约 60% 重绘开销；
 *   3. 自动跳过不在前台的 statusPanel。
 */
public final class RippleOpt {

    private static final long MIN_INTERVAL_MS = 42L;
    private static final WeakHashMap<View, Long> LAST_DRAW = new WeakHashMap<>();

    private RippleOpt() {
    }

    public static void invalidateIfVisible(View v) {
        if (v == null) {
            return;
        }
        if (!v.isShown() || v.getWindowVisibility() != View.VISIBLE) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        Long prev;
        synchronized (LAST_DRAW) {
            prev = LAST_DRAW.get(v);
            if (prev != null && now - prev < MIN_INTERVAL_MS) {
                return;
            }
            LAST_DRAW.put(v, now);
        }
        v.invalidate();
    }
}
