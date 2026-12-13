package os.sword.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persistent home-screen model: pages of items (app keys or folders), the dock,
 * widgets on the first page, and the launcher's own most-recently-launched list.
 *
 * JSON v2: {"v":2,"pages":[[item...]...],"dock":[...],"mru":[...],"widgets":[id...]}
 * v1 files ({"home":[item...]}) load as a single page.
 */
final class HomeStore {

    static final int MAX_PAGES = 5;
    static final int MAX_DOCK = 5;
    static final int MAX_MRU = 12;

    static final class Folder {
        String name;
        int color;                               // 0 = default glass
        final List<String> keys = new ArrayList<>();
        Folder(String name) { this.name = name; }
    }

    /** pages.get(p) holds Strings (app keys) and Folders. Always at least one page. */
    final List<List<Object>> pages = new ArrayList<>();
    final List<String> dock = new ArrayList<>();
    final List<String> mru = new ArrayList<>();
    final List<Integer> widgets = new ArrayList<>();
    boolean initialized;

    private final SharedPreferences prefs;

    private HomeStore(SharedPreferences prefs) { this.prefs = prefs; }

    static HomeStore load(Context ctx) {
        HomeStore s = new HomeStore(ctx.getSharedPreferences("home", Context.MODE_PRIVATE));
        String json = s.prefs.getString("model", null);
        try {
            if (json != null) {
                JSONObject o = new JSONObject(json);
                s.initialized = o.optBoolean("init", false);
                JSONArray pages = o.optJSONArray("pages");
                if (pages != null) {
                    for (int p = 0; p < pages.length(); p++) s.pages.add(readItems(pages.getJSONArray(p)));
                } else if (o.optJSONArray("home") != null) {
                    s.pages.add(readItems(o.getJSONArray("home")));   // v1 migration
                }
                readList(o.optJSONArray("dock"), s.dock);
                readList(o.optJSONArray("mru"), s.mru);
                JSONArray w = o.optJSONArray("widgets");
                if (w != null) for (int i = 0; i < w.length(); i++) s.widgets.add(w.getInt(i));
            }
        } catch (JSONException e) {
            // Corrupt model: start clean rather than crash the home screen.
            s.pages.clear(); s.dock.clear(); s.mru.clear(); s.widgets.clear(); s.initialized = false;
        }
        if (s.pages.isEmpty()) s.pages.add(new ArrayList<>());
        return s;
    }

    private static List<Object> readItems(JSONArray items) throws JSONException {
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.getJSONObject(i);
            if ("f".equals(it.optString("t"))) {
                Folder f = new Folder(it.optString("n", "Folder"));
                f.color = it.optInt("c", 0);
                JSONArray ks = it.optJSONArray("k");
                if (ks != null) for (int j = 0; j < ks.length(); j++) f.keys.add(ks.getString(j));
                out.add(f);
            } else {
                out.add(it.getString("k"));
            }
        }
        return out;
    }

    private static void readList(JSONArray a, List<String> out) throws JSONException {
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
    }

    void save() {
        try {
            JSONObject o = new JSONObject();
            o.put("v", 2).put("init", initialized);
            JSONArray pagesJson = new JSONArray();
            for (List<Object> page : pages) {
                JSONArray items = new JSONArray();
                for (Object it : page) {
                    JSONObject j = new JSONObject();
                    if (it instanceof Folder) {
                        Folder f = (Folder) it;
                        j.put("t", "f").put("n", f.name).put("c", f.color).put("k", new JSONArray(f.keys));
                    } else {
                        j.put("t", "a").put("k", it);
                    }
                    items.put(j);
                }
                pagesJson.put(items);
            }
            o.put("pages", pagesJson).put("dock", new JSONArray(dock))
             .put("mru", new JSONArray(mru)).put("widgets", new JSONArray(widgets));
            prefs.edit().putString("model", o.toString()).apply();
        } catch (JSONException ignored) { }
    }

    // ---------------------------------------------------------------- queries

    boolean onHome(String key) {
        for (List<Object> page : pages) for (Object it : page) {
            if (key.equals(it)) return true;
            if (it instanceof Folder && ((Folder) it).keys.contains(key)) return true;
        }
        return false;
    }

    List<Folder> folders() {
        List<Folder> out = new ArrayList<>();
        for (List<Object> page : pages) for (Object it : page) if (it instanceof Folder) out.add((Folder) it);
        return out;
    }

    /** {page, index} of an item (String key or Folder identity), or null. */
    int[] locate(Object item) {
        for (int p = 0; p < pages.size(); p++) {
            List<Object> page = pages.get(p);
            for (int i = 0; i < page.size(); i++) if (page.get(i) == item || page.get(i).equals(item)) return new int[]{p, i};
        }
        return null;
    }

    /** Remove an app key from every page and folder (empty folders are dropped). */
    void removeKeyEverywhere(String key) {
        for (List<Object> page : pages) {
            page.remove(key);
            for (int i = page.size() - 1; i >= 0; i--) {
                Object it = page.get(i);
                if (it instanceof Folder) {
                    ((Folder) it).keys.remove(key);
                    if (((Folder) it).keys.isEmpty()) page.remove(i);
                }
            }
        }
    }

    /** Add to the first page with room (from {@code startPage}); creates a page if needed. Returns page or -1. */
    int addToFirstFree(Object item, int perPage, int startPage) {
        for (int p = Math.max(0, startPage); p < pages.size(); p++) {
            if (pages.get(p).size() < perPage) { pages.get(p).add(item); return p; }
        }
        for (int p = 0; p < Math.min(startPage, pages.size()); p++) {
            if (pages.get(p).size() < perPage) { pages.get(p).add(item); return p; }
        }
        if (pages.size() < MAX_PAGES) { List<Object> np = new ArrayList<>(); np.add(item); pages.add(np); return pages.size() - 1; }
        return -1;
    }

    /** Drop empty pages except the first. */
    void compactPages() {
        for (int p = pages.size() - 1; p > 0; p--) if (pages.get(p).isEmpty()) pages.remove(p);
    }

    void recordLaunch(String key) {
        mru.remove(key);
        mru.add(0, key);
        while (mru.size() > MAX_MRU) mru.remove(mru.size() - 1);
        save();
    }
}
