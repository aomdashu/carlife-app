package com.mukele.carlife.box;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * 图标、名称、可启动入口的查询与缓存。
 *
 * 为什么要缓存成 96px 位图：系统给的是 192~512px 的 adaptive icon，
 * 待机页一次最多 6 张卡、管理页一次十几行，每次都让 ImageView 拖着大图解码，
 * 2G 车机上光是 GC 就会卡顿。缓存键只有包名（不含尺寸），因为到处都用同一个 96px。
 */
public final class BoxIcons {

    private static final int PX = 96;
    private static final HashMap<String, Bitmap> CACHE = new HashMap<String, Bitmap>();

    private BoxIcons() {
    }

    public static Bitmap icon(Context c, PackageManager pm, String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return null;
        }
        Bitmap cached = CACHE.get(pkg);
        if (cached != null) {
            return cached;
        }
        try {
            Drawable d = pm.getApplicationIcon(pkg);
            Bitmap bmp = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            d.setBounds(0, 0, PX, PX);
            d.draw(canvas);
            CACHE.put(pkg, bmp);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    public static String label(Context c, PackageManager pm, String pkg) {
        try {
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg == null ? "" : pkg;
        }
    }

    public static boolean installed(Context c, String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return false;
        }
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 版本号文案，例如 `3.2.340 (657)`；取不到返回空串（卡片上显示 NOT INSTALLED 的另一半）。 */
    public static String versionOf(Context c, String pkg) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Exception e) {
            return "";
        }
    }

    /** 该包的 LAUNCHER 入口 Activity 名；没有入口返回空串。 */
    public static String launcherActivity(Context c, String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return "";
        }
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            i.setPackage(pkg);
            List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
            if (ris != null && !ris.isEmpty() && ris.get(0).activityInfo != null) {
                return String.valueOf(ris.get(0).activityInfo.name);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /**
     * 可添加的应用（有 LAUNCHER 入口的第三方应用）。
     * 排除自己与已经在卡片里的包，返回 [label, pkg, activity] 三元组，按名称排序。
     */
    public static List<String[]> candidates(Context c, boolean includeAdded) {
        List<String[]> out = new ArrayList<String[]>();
        PackageManager pm = c.getPackageManager();
        List<BoxCard> added = BoxStore.load(c);
        String self = c.getPackageName();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
        for (int i = 0; i < ris.size(); i++) {
            ResolveInfo ri = ris.get(i);
            if (ri == null || ri.activityInfo == null) {
                continue;
            }
            String pkg = ri.activityInfo.packageName;
            if (pkg == null || pkg.equals(self)) {
                continue;
            }
            boolean already = BoxStore.contains(added, pkg);
            if (already && !includeAdded) {
                continue;
            }
            String[] row = new String[]{String.valueOf(ri.loadLabel(pm)), pkg,
                    String.valueOf(ri.activityInfo.name)};
            boolean dup = false;
            for (int k = 0; k < out.size(); k++) {
                if (out.get(k)[1].equals(pkg)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                out.add(row);
            }
        }
        Collections.sort(out, new Comparator<String[]>() {
            public int compare(String[] a, String[] b) {
                return a[0].compareToIgnoreCase(b[0]);
            }
        });
        return out;
    }
}
