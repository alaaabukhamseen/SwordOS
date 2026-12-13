package os.sword.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** Launcher settings. Small, synchronous SharedPreferences; read once per screen. */
final class Prefs {

    static final int THEME_AUTO = 0, THEME_DARK = 1, THEME_LIGHT = 2, THEME_CLEAR = 3;
    static final int SWIPE_NOTIFICATIONS = 0, SWIPE_NOTHING = 1, SWIPE_SEARCH = 2;
    static final int[] ACCENTS = {
            0xFF8AB4FF, // sky
            0xFF7EE0B5, // mint
            0xFFFFB86B, // amber
            0xFFFF7A90, // rose
            0xFFC3A6FF, // lavender
            0xFFFFFFFF, // white
    };

    private final SharedPreferences sp;

    Prefs(Context ctx) { sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    boolean fastDrawer() { return sp.getBoolean("fast_drawer", false); }
    void setFastDrawer(boolean enabled) {
        sp.edit().putBoolean("fast_drawer", enabled).apply();
        bump();
    }

    static final int[] OPTIONAL_ACTIONS = {R.string.app_shortcuts, R.string.m_rename,
            R.string.m_hide, R.string.m_uninstall};
    boolean actionEnabled(int label) {
        return sp.getBoolean("action_" + actionKey(label), true);
    }
    void setActionEnabled(int label, boolean enabled) {
        sp.edit().putBoolean("action_" + actionKey(label), enabled).apply();
    }
    private String actionKey(int label) {
        if (label == R.string.m_rename) return "rename";
        if (label == R.string.m_hide) return "hide";
        if (label == R.string.m_uninstall) return "delete";
        return "shortcuts";
    }

    int theme()        { return sp.getInt("theme", THEME_CLEAR); }
    int accent()       { return sp.getInt("accent", ACCENTS[0]); }
    int columns()      { return sp.getInt("columns", 4); }
    /** 0 small (40dp), 1 medium (48dp), 2 large (56dp). */
    int iconSize()     { return sp.getInt("icon_size", 1); }
    boolean hijri()    { return sp.getBoolean("hijri", true); }
    int swipeDown()    { return sp.getInt("swipe_down", SWIPE_SEARCH); }
    String iconPack()  { return sp.getString("icon_pack", ""); }
    /** Gesture -> action; see ACTION_* constants. */
    int gesture(String g) { return sp.getInt("g_" + g, ACTION_NONE); }
    boolean badges()   { return sp.getBoolean("badges", true); }

    void setTheme(int v)     { sp.edit().putInt("theme", v).apply(); bump(); }
    void setAccent(int v)    { sp.edit().putInt("accent", v).apply(); bump(); }
    void setColumns(int v)   { sp.edit().putInt("columns", v).apply(); bump(); }
    void setIconSize(int v)  { sp.edit().putInt("icon_size", v).apply(); bump(); }
    void setHijri(boolean v) { sp.edit().putBoolean("hijri", v).apply(); bump(); }
    void setSwipeDown(int v) { sp.edit().putInt("swipe_down", v).apply(); }
    void setIconPack(String v) { sp.edit().putString("icon_pack", v).apply(); bump(); }
    void setGesture(String g, int a) { sp.edit().putInt("g_" + g, a).apply(); }
    void setBadges(boolean v) { sp.edit().putBoolean("badges", v).apply(); bump(); }

    static final String G_DOUBLE_TAP = "double_tap", G_TWO_UP = "two_up", G_TWO_DOWN = "two_down";
    static final int ACTION_NONE = 0, ACTION_FLASHLIGHT = 1, ACTION_CAMERA = 2, ACTION_SEARCH = 3,
            ACTION_NOTIFICATIONS = 4, ACTION_QUICK_SETTINGS = 5, ACTION_SWORD_SETTINGS = 6;

    /** Increments whenever something changes that needs the home screen rebuilt. */
    int generation() { return sp.getInt("gen", 0); }
    void bump() { sp.edit().putInt("gen", generation() + 1).apply(); }

    int iconDp() { return new int[]{40, 48, 56}[Math.max(0, Math.min(2, iconSize()))]; }

    /** Theme resource for the home screen. */
    int themeRes(Context ctx) {
        if (theme() == THEME_CLEAR) return R.style.Theme_Sword_Clear;
        return isLight(ctx) ? R.style.Theme_Sword_Light : R.style.Theme_Sword;
    }

    boolean isLight(Context ctx) {
        int t = theme();
        if (t == THEME_LIGHT) return true;
        if (t == THEME_DARK) return false;
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_NO;
    }

    // ---- hidden apps (by component key) ----
    Set<String> hidden() { return new HashSet<>(sp.getStringSet("hidden", new HashSet<>())); }
    void setHidden(String key, boolean hide) {
        Set<String> s = hidden();
        if (hide) s.add(key); else s.remove(key);
        sp.edit().putStringSet("hidden", s).apply();
        bump();
    }

    // ---- renamed labels (component key -> label) ----
    Map<String, String> renames() {
        Map<String, String> out = new HashMap<>();
        try {
            JSONObject o = new JSONObject(sp.getString("renames", "{}"));
            for (Iterator<String> it = o.keys(); it.hasNext(); ) { String k = it.next(); out.put(k, o.getString(k)); }
        } catch (JSONException ignored) { }
        return out;
    }
    void setRename(String key, String label) {
        Map<String, String> m = renames();
        if (label == null || label.trim().isEmpty()) m.remove(key); else m.put(key, label.trim());
        sp.edit().putString("renames", new JSONObject(m).toString()).apply();
        bump();
    }
    void clearRenames() { sp.edit().remove("renames").apply(); bump(); }
}
