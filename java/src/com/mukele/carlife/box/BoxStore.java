package com.mukele.carlife.box;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 卡片列表的读写与顺序维护。
 *
 * 存储位置刻意复用 CarLife 自己的 prefs（carlife_settings），
 * 不另开文件：卸载/备份 CarLife 时卡片跟着走，不会出现"设置还在、卡片没了"。
 *
 * 兼容旧的桌面卡片：mod2~mod7 那几版把包名直接塞在 desktop_cards（JSON 字符串数组）里，
 * 这里首次读取时自动迁移成对象数组，老用户的卡片不会丢，迁移完就删掉旧键。
 */
public final class BoxStore {

    public static final String PREFS = "carlife_settings";
    public static final String KEY = "box_cards";
    public static final String KEY_LEGACY = "desktop_cards";

    /** 卡片上限。2G 车机上每张卡的图标位图都占内存，12 张够用且不会把界面撑爆。 */
    public static final int MAX = 12;

    private BoxStore() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<BoxCard> load(Context c) {
        List<BoxCard> out = new ArrayList<BoxCard>();
        String raw = prefs(c).getString(KEY, "");
        if (raw == null || raw.length() == 0) {
            return migrateLegacy(c);
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                BoxCard card = BoxCard.fromJson(arr.optJSONObject(i));
                if (card != null && !contains(out, card.pkg)) {
                    out.add(card);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 旧格式（纯包名数组）迁移：一次读、一次写，写完删除旧键。 */
    private static List<BoxCard> migrateLegacy(Context c) {
        List<BoxCard> out = new ArrayList<BoxCard>();
        String raw = prefs(c).getString(KEY_LEGACY, "");
        if (raw == null || raw.length() == 0) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String pkg = arr.optString(i, "");
                if (pkg != null && pkg.length() > 0 && !contains(out, pkg)) {
                    out.add(new BoxCard(pkg, BoxIcons.launcherActivity(c, pkg)));
                }
            }
        } catch (Exception ignored) {
        }
        if (!out.isEmpty()) {
            save(c, out);
            prefs(c).edit().remove(KEY_LEGACY).apply();
        }
        return out;
    }

    public static void save(Context c, List<BoxCard> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            int n = Math.min(list.size(), MAX);
            for (int i = 0; i < n; i++) {
                BoxCard card = list.get(i);
                if (card != null && card.isValid()) {
                    arr.put(card.toJson());
                }
            }
        }
        prefs(c).edit().putString(KEY, arr.toString()).apply();
    }

    public static List<BoxCard> visible(Context c) {
        List<BoxCard> all = load(c);
        List<BoxCard> out = new ArrayList<BoxCard>();
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).enabled) {
                out.add(all.get(i));
            }
        }
        return out;
    }

    /** 已存在返回 false（同一应用不允许重复占两格）。 */
    public static boolean add(Context c, String pkg, String activity) {
        if (pkg == null || pkg.length() == 0) {
            return false;
        }
        List<BoxCard> list = load(c);
        if (contains(list, pkg) || list.size() >= MAX) {
            return false;
        }
        list.add(new BoxCard(pkg, activity));
        save(c, list);
        return true;
    }

    public static void remove(Context c, String pkg) {
        List<BoxCard> list = load(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).pkg.equals(pkg)) {
                list.remove(i);
            }
        }
        save(c, list);
    }

    /**
     * 移动卡片顺序。delta = -1 前移一格，+1 后移一格。
     * 越界返回 false，调用方据此决定要不要提示。
     */
    public static boolean move(Context c, String pkg, int delta) {
        List<BoxCard> list = load(c);
        int from = indexOf(list, pkg);
        if (from < 0) {
            return false;
        }
        int to = from + delta;
        if (to < 0 || to >= list.size()) {
            return false;
        }
        BoxCard card = list.remove(from);
        list.add(to, card);
        save(c, list);
        return true;
    }

    /** 改名。alias 传空串 = 恢复系统应用名。 */
    public static boolean rename(Context c, String pkg, String alias) {
        List<BoxCard> list = load(c);
        int at = indexOf(list, pkg);
        if (at < 0) {
            return false;
        }
        String v = alias == null ? "" : alias.trim();
        list.get(at).alias = v;
        save(c, list);
        return true;
    }

    public static boolean setEnabled(Context c, String pkg, boolean enabled) {
        List<BoxCard> list = load(c);
        int at = indexOf(list, pkg);
        if (at < 0) {
            return false;
        }
        list.get(at).enabled = enabled;
        save(c, list);
        return true;
    }

    public static boolean contains(List<BoxCard> list, String pkg) {
        return indexOf(list, pkg) >= 0;
    }

    private static int indexOf(List<BoxCard> list, String pkg) {
        if (list == null || pkg == null) {
            return -1;
        }
        for (int i = 0; i < list.size(); i++) {
            BoxCard card = list.get(i);
            if (card != null && pkg.equals(card.pkg)) {
                return i;
            }
        }
        return -1;
    }
}
