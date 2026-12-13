package os.sword.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Third-party icon packs in the common ADW/Nova format: an app exposing one of
 * the THEME intent actions and an appfilter.xml mapping
 * ComponentInfo{pkg/cls} -> drawable name.
 */
final class IconPack {

    private static final String[] ACTIONS = {
            "org.adw.launcher.THEMES", "com.novalauncher.THEME",
            "com.teslacoilsw.launcher.THEME", "com.gau.go.launcherex.theme",
    };

    private final Resources res;
    private final String pkg;
    private final Map<String, String> map = new HashMap<>();

    private IconPack(Resources res, String pkg) { this.res = res; this.pkg = pkg; }

    /** Installed icon packs: package -> label. */
    static Map<String, String> installed(Context ctx) {
        Map<String, String> out = new LinkedHashMap<>();
        PackageManager pm = ctx.getPackageManager();
        for (String action : ACTIONS) {
            List<ResolveInfo> list = pm.queryIntentActivities(new Intent(action), PackageManager.GET_META_DATA);
            for (ResolveInfo ri : list) {
                String p = ri.activityInfo.packageName;
                if (!out.containsKey(p)) out.put(p, ri.loadLabel(pm).toString());
            }
        }
        return out;
    }

    /** Load a pack's mapping (worker thread). Returns null if it can't be read. */
    static IconPack load(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        try {
            Resources res = ctx.getPackageManager().getResourcesForApplication(pkg);
            IconPack ip = new IconPack(res, pkg);
            XmlPullParser xpp;
            int id = res.getIdentifier("appfilter", "xml", pkg);
            InputStream in = null;
            if (id != 0) {
                xpp = res.getXml(id);
            } else {
                in = res.getAssets().open("appfilter.xml");
                xpp = XmlPullParserFactory.newInstance().newPullParser();
                xpp.setInput(in, "utf-8");
            }
            for (int ev = xpp.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = xpp.next()) {
                if (ev != XmlPullParser.START_TAG || !"item".equals(xpp.getName())) continue;
                String comp = xpp.getAttributeValue(null, "component");
                String draw = xpp.getAttributeValue(null, "drawable");
                if (comp == null || draw == null) continue;
                int a = comp.indexOf('{'), b = comp.indexOf('}');
                if (a < 0 || b <= a) continue;
                ip.map.put(comp.substring(a + 1, b), draw);
            }
            if (in != null) in.close();
            return ip;
        } catch (Exception e) {
            return null;
        }
    }

    /** Icon for a component, or null if the pack doesn't cover it. */
    Drawable iconFor(ComponentName cn, int density) {
        String name = map.get(cn.getPackageName() + "/" + cn.getClassName());
        if (name == null) return null;
        int id = res.getIdentifier(name, "drawable", pkg);
        if (id == 0) return null;
        try { return res.getDrawableForDensity(id, density, null); }
        catch (Resources.NotFoundException e) { return null; }
    }

    int size() { return map.size(); }
}
