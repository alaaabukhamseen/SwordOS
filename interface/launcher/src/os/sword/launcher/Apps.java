package os.sword.launcher;

import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Process;
import android.util.LruCache;
import android.widget.ImageView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/** Launchable-app repository with a bounded, off-main-thread icon cache. */
final class Apps {

    static final class App {
        final LauncherActivityInfo info;
        final String label, original, key, pkg, search;
        final boolean hidden;
        final int category;   // ApplicationInfo.CATEGORY_*
        App(LauncherActivityInfo info, String rename, boolean hidden) {
            this.category = info.getApplicationInfo().category;
            this.info = info;
            this.original = info.getLabel().toString();
            this.label = rename != null ? rename : original;
            this.key = info.getComponentName().flattenToShortString();
            this.pkg = info.getComponentName().getPackageName();
            this.search = (label + " " + original).toLowerCase(Locale.ROOT);
            this.hidden = hidden;
        }
    }

    private final Context ctx;
    private final LauncherApps launcherApps;
    private final ExecutorService worker;
    private final Handler main;
    private final int density;
    /** ~72 px icons at hdpi; 160 entries stay well under 4 MB. */
    private final LruCache<String, Drawable> icons = new LruCache<>(160);

    private volatile List<App> all = new ArrayList<>();      // includes hidden
    private volatile List<App> visible = new ArrayList<>();  // drawer list
    private volatile Map<String, App> byKey = new HashMap<>();
    private volatile Map<String, App> byPkg = new HashMap<>();
    private volatile IconPack pack;
    private volatile String packPkg = "";

    Apps(Context ctx, ExecutorService worker, Handler main) {
        this.ctx = ctx;
        this.launcherApps = ctx.getSystemService(LauncherApps.class);
        this.worker = worker;
        this.main = main;
        this.density = ctx.getResources().getDisplayMetrics().densityDpi;
    }

    LauncherApps launcherApps() { return launcherApps; }
    List<App> all() { return all; }
    List<App> visible() { return visible; }
    App byKey(String key) { return byKey.get(key); }
    App byPackage(String pkg) { return pkg == null ? null : byPkg.get(pkg); }

    /** Reload on the worker thread; {@code done} runs on the main thread. */
    void reload(Prefs prefs, Runnable done) {
        final Map<String, String> renames = prefs.renames();
        final Set<String> hidden = prefs.hidden();
        final String wantPack = prefs.iconPack();
        worker.execute(() -> {
            if (!wantPack.equals(packPkg)) {           // icon pack changed: reload mapping, drop cache
                pack = wantPack.isEmpty() ? null : IconPack.load(ctx, wantPack);
                packPkg = wantPack;
                icons.evictAll();
            }
            List<App> list = new ArrayList<>(), vis = new ArrayList<>();
            Map<String, App> k = new HashMap<>(), p = new HashMap<>();
            for (LauncherActivityInfo info : launcherApps.getActivityList(null, Process.myUserHandle())) {
                String key = info.getComponentName().flattenToShortString();
                App a = new App(info, renames.get(key), hidden.contains(key));
                if (a.pkg.equals(ctx.getPackageName())) continue;
                list.add(a);
                k.put(a.key, a);
                if (!p.containsKey(a.pkg)) p.put(a.pkg, a);
            }
            Collator c = Collator.getInstance();
            Collections.sort(list, (x, y) -> c.compare(x.label, y.label));
            for (App a : list) if (!a.hidden) vis.add(a);
            main.post(() -> {
                all = list; visible = vis; byKey = k; byPkg = p;
                done.run();
            });
        });
    }

    /** Load synchronously (worker thread only). */
    Drawable loadIconBlocking(App a) {
        Drawable d = icons.get(a.key);
        if (d == null) {
            IconPack p = pack;
            if (p != null) d = p.iconFor(a.info.getComponentName(), density);
            if (d == null) d = a.info.getBadgedIcon(density);
            icons.put(a.key, d);
        }
        return d;
    }

    /** Bind an icon to a view; the view's tag guards against recycling races. */
    void bindIcon(App a, ImageView v) {
        v.setTag(a.key);
        Drawable d = icons.get(a.key);
        if (d != null) { v.setImageDrawable(d); return; }
        v.setImageDrawable(null);
        worker.execute(() -> {
            Drawable loaded = loadIconBlocking(a);
            main.post(() -> { if (a.key.equals(v.getTag())) v.setImageDrawable(loaded); });
        });
    }

    void bindFolderIcon(HomeStore.Folder f, ImageView v) {
        final String tag = "folder:" + f.name + ":" + f.color + ":" + f.keys;
        v.setTag(tag);
        v.setImageDrawable(null);
        final List<App> members = new ArrayList<>();
        for (String key : f.keys) { App a = byKey.get(key); if (a != null) members.add(a); }
        worker.execute(() -> {
            List<Drawable> ds = new ArrayList<>();
            for (int i = 0; i < members.size() && i < 4; i++) ds.add(loadIconBlocking(members.get(i)));
            Drawable folder = new FolderDrawable(ds, f.color);
            main.post(() -> { if (tag.equals(v.getTag())) v.setImageDrawable(folder); });
        });
    }

    void trim() { icons.evictAll(); }
}
