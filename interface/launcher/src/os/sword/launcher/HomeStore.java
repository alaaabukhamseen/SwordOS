package os.sword.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persistent home-screen model: ordered home items (app keys or folders),
 * the dock, and the launcher's own most-recently-launched list.
 */
final class HomeStore {

    static final int MAX_HOME = 20;   // 4 columns x 5 rows
    static final int MAX_DOCK = 5;
    static final int MAX_MRU = 12;

    static final class Folder {
        String name;
        final List<String> keys = new ArrayList<>();
        Folder(String name) { this.name = name; }
    }

    /** Each element is either a String (app key) or a Folder. */
    final List<Object> home = new ArrayList<>();
    final List<String> dock = new ArrayList<>();
    final List<String> mru = new ArrayList<>();
    boolean initialized;

    private final SharedPreferences prefs;

    private HomeStore(SharedPreferences prefs) { this.prefs = prefs; }

    static HomeStore load(Context ctx) {
        HomeStore s = new HomeStore(ctx.getSharedPreferences("home", Context.MODE_PRIVATE));
        String json = s.prefs.getString("model", null);
        if (json == null) return s;
        try {
            JSONObject o = new JSONObject(json);
            s.initialized = o.optBoolean("init", false);
            JSONArray items = o.optJSONArray("home");
            if (items != null) for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.getJSONObject(i);
                if ("f".equals(it.optString("t"))) {
                    Folder f = new Folder(it.optString("n", "Folder"));
                    JSONArray ks = it.optJSONArray("k");
                    if (ks != null) for (int j = 0; j < ks.length(); j++) f.keys.add(ks.getString(j));
                    s.home.add(f);
                } else {
                    s.home.add(it.getString("k"));
                }
            }
            readList(o.optJSONArray("dock"), s.dock);
            readList(o.optJSONArray("mru"), s.mru);
        } catch (JSONException e) {
            // Corrupt model: start clean rather than crash the home screen.
            s.home.clear(); s.dock.clear(); s.mru.clear(); s.initialized = false;
        }
        return s;
    }

    private static void readList(JSONArray a, List<String> out) throws JSONException {
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
    }

    void save() {
        try {
            JSONObject o = new JSONObject();
            o.put("init", initialized);
            JSONArray items = new JSONArray();
            for (Object it : home) {
                JSONObject j = new JSONObject();
                if (it instanceof Folder) {
                    Folder f = (Folder) it;
                    j.put("t", "f").put("n", f.name).put("k", new JSONArray(f.keys));
                } else {
                    j.put("t", "a").put("k", it);
                }
                items.put(j);
            }
            o.put("home", items).put("dock", new JSONArray(dock)).put("mru", new JSONArray(mru));
            prefs.edit().putString("model", o.toString()).apply();
        } catch (JSONException ignored) { }
    }

    boolean onHome(String key) {
        for (Object it : home) {
            if (key.equals(it)) return true;
            if (it instanceof Folder && ((Folder) it).keys.contains(key)) return true;
        }
        return false;
    }

    List<Folder> folders() {
        List<Folder> out = new ArrayList<>();
        for (Object it : home) if (it instanceof Folder) out.add((Folder) it);
        return out;
    }

    void recordLaunch(String key) {
        mru.remove(key);
        mru.add(0, key);
        while (mru.size() > MAX_MRU) mru.remove(mru.size() - 1);
        save();
    }
}
