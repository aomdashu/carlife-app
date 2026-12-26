package com.mukele.carlife.box;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * 一张"第三方应用卡"的数据模型。
 *
 * 从 carbox（启动盒子）的 CardConfig 合并而来，但砍掉了盒子特有的
 * title/subtitle/accent/stopPkgs：在 CarLife 里卡片的身份就是它指向的 app，
 * 名字与图标一律从 PackageManager 实时取，这样应用改名/升级图标后卡片自动跟上，
 * 不会出现"卡片叫旧名字、点开是新应用"的错位。
 */
public final class BoxCard {

    /** 目标应用包名，必填。 */
    public String pkg;

    /** 目标 Activity（全限定名）。空串表示走系统 LAUNCHER 入口。 */
    public String activity;

    /**
     * 自定义显示名。空串 = 用系统应用名。
     * 为什么要它：同一个应用在不同车机上叫法不同（"Free Auto" / "车机投屏"），
     * 用户车里可能同时装了两个同类应用，只能靠改名区分。
     */
    public String alias;

    /** 是否在待机页显示。关掉的卡留在配置里，方便再打开，不丢用户数据。 */
    public boolean enabled;

    public BoxCard(String pkg, String activity) {
        this.pkg = pkg == null ? "" : pkg;
        this.activity = activity == null ? "" : activity;
        this.alias = "";
        this.enabled = true;
    }

    /** 卡片上显示什么名字：自定义名优先，否则取系统的应用名。 */
    public String displayName(android.content.Context c, android.content.pm.PackageManager pm) {
        if (alias != null && alias.length() > 0) {
            return alias;
        }
        return BoxIcons.label(c, pm, pkg);
    }

    public boolean isValid() {
        return pkg != null && pkg.length() > 0;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("pkg", pkg);
            o.put("activity", activity);
            o.put("alias", alias);
            o.put("enabled", enabled);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static BoxCard fromJson(JSONObject o) {
        if (o == null) {
            return null;
        }
        String pkg = o.optString("pkg", "");
        if (pkg.length() == 0) {
            return null;
        }
        BoxCard c = new BoxCard(pkg, o.optString("activity", ""));
        c.alias = o.optString("alias", "");
        c.enabled = o.optBoolean("enabled", true);
        return c;
    }
}
