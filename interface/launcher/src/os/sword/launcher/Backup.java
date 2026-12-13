package os.sword.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Export/import of the whole launcher setup (home layout, dock, folders,
 * hidden apps, renamed labels, appearance) as one JSON document.
 */
final class Backup {

    private static final String FORMAT = "swordos-launcher-backup";
    private static final int VERSION = 1;

    static String export(Context ctx) throws JSONException {
        SharedPreferences home = ctx.getSharedPreferences("home", Context.MODE_PRIVATE);
        SharedPreferences settings = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE);
        JSONObject o = new JSONObject();
        o.put("format", FORMAT).put("version", VERSION);
        o.put("home", new JSONObject(home.getString("model", "{}")));
        JSONObject s = new JSONObject();
        for (Map.Entry<String, ?> e : settings.getAll().entrySet()) {
            Object v = e.getValue();
            if (v instanceof Set) s.put(e.getKey(), new JSONArray((Set<?>) v));
            else s.put(e.getKey(), v);
        }
        o.put("settings", s);
        return o.toString(2);
    }

    static boolean restore(Context ctx, String json) {
        try {
            JSONObject o = new JSONObject(json);
            if (!FORMAT.equals(o.optString("format"))) return false;
            JSONObject homeModel = o.getJSONObject("home");
            JSONObject s = o.optJSONObject("settings");
            ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit()
                    .putString("model", homeModel.toString()).apply();
            if (s != null) {
                SharedPreferences.Editor ed = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit();
                for (Iterator<String> it = s.keys(); it.hasNext(); ) {
                    String k = it.next();
                    Object v = s.get(k);
                    if (v instanceof JSONArray) {
                        Set<String> set = new HashSet<>();
                        JSONArray a = (JSONArray) v;
                        for (int i = 0; i < a.length(); i++) set.add(a.getString(i));
                        ed.putStringSet(k, set);
                    } else if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
                    else if (v instanceof Integer) ed.putInt(k, (Integer) v);
                    else if (v instanceof Long) ed.putInt(k, ((Long) v).intValue());
                    else ed.putString(k, String.valueOf(v));
                }
                ed.apply();
            }
            new Prefs(ctx).bump();
            return true;
        } catch (JSONException | ClassCastException e) {
            return false;
        }
    }
}
