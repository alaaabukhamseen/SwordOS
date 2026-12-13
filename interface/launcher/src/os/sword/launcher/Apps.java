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
import java.util.concurrent.ExecutorService;

/** Launchable-app repository with a bounded, off-main-thread icon cache. */
final class Apps {

    static final class App {
        final LauncherActivityInfo info;
        final String label, key, pkg, search;
        App(LauncherActivityInfo info) {
            this.info = info;
            this.label = info.getLabel().toString();
            this.key = info.getComponentName().flattenToShortString();
            this.pkg = info.getComponentName().getPackageName();
            this.search = label.toLowerCase(Locale.ROOT);
        }
    }

    private final Context ctx;
    private final LauncherApps launcherApps;
    private final ExecutorService worker;
    private final Handler main;
    private final int density;
    /** ~72 px icons at hdpi; 160 entries stay well under 4 MB. */
    private final LruCache<String, Drawable> icons = new LruCache<>(160);

    private volatile List<App> all = new ArrayList<>();
    private volatile Map<String, App> byKey = new HashMap<>();
    private volatile Map<String, App> byPkg = new HashMap<>();

    Apps(Context ctx, ExecutorService worker, Handler main) {
        this.ctx = ctx;
        this.launcherApps = ctx.getSystemService(LauncherApps.class);
        this.worker = worker;
        this.main = main;
        this.density = ctx.getResources().getDisplayMetrics().densityDpi;
    }

    LauncherApps launcherApps() { return launcherApps; }
    List<App> all() { return all; }
    App byKey(String key) { return byKey.get(key); }
    App byPackage(String pkg) { return pkg == null ? null : byPkg.get(pkg); }

    /** Reload on the worker thread; {@code done} runs on the main thread. */
    void reload(Runnable done) {
        worker.execute(() -> {
            List<App> list = new ArrayList<>();
            Map<String, App> k = new HashMap<>(), p = new HashMap<>();
            for (LauncherActivityInfo info : launcherApps.getActivityList(null, Process.myUserHandle())) {
                App a = new App(info);
                if (a.pkg.equals(ctx.getPackageName())) continue;
                list.add(a);
                k.put(a.key, a);
                if (!p.containsKey(a.pkg)) p.put(a.pkg, a);
            }
            Collator c = Collator.getInstance();
            Collections.sort(list, (x, y) -> c.compare(x.label, y.label));
            main.post(() -> {
                all = list; byKey = k; byPkg = p;
                done.run();
            });
        });
    }

    Drawable cachedIcon(App a) { return icons.get(a.key); }

    /** Load synchronously (worker thread only). */
    Drawable loadIconBlocking(App a) {
        Drawable d = icons.get(a.key);
        if (d == null) {
            d = a.info.getBadgedIcon(density);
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
        final String tag = "folder:" + f.name + ":" + f.keys;
        v.setTag(tag);
        v.setImageDrawable(null);
        final List<App> members = new ArrayList<>();
        for (String key : f.keys) { App a = byKey.get(key); if (a != null) members.add(a); }
        worker.execute(() -> {
            List<Drawable> ds = new ArrayList<>();
            for (int i = 0; i < members.size() && i < 4; i++) ds.add(loadIconBlocking(members.get(i)));
            Drawable folder = new FolderDrawable(ds);
            main.post(() -> { if (tag.equals(v.getTag())) v.setImageDrawable(folder); });
        });
    }

    void trim() { icons.evictAll(); }
}
