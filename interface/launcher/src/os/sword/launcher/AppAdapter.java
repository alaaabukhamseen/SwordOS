package os.sword.launcher;

import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

/** App grid adapter with off-main-thread icon loading and a bounded icon cache. */
final class AppAdapter extends BaseAdapter {

    static final class App {
        final LauncherActivityInfo info;
        final String label;
        final String key;
        final String search;
        App(LauncherActivityInfo info, String label) {
            this.info = info;
            this.label = label;
            this.key = info.getComponentName().flattenToShortString();
            this.search = label.toLowerCase(Locale.ROOT);
        }
    }

    private static final class Holder {
        ImageView icon;
        TextView label;
        String key;
    }

    private final LayoutInflater inflater;
    private final ExecutorService worker;
    private final Handler main;
    private final int iconDensity;
    /** Icons are ~48dp bitmaps at hdpi (72 px); 120 entries ≈ 2.5 MB worst case. */
    private final LruCache<String, Drawable> icons = new LruCache<>(120);

    private List<App> all = new ArrayList<>();
    private List<App> shown = new ArrayList<>();

    AppAdapter(Context ctx, ExecutorService worker, Handler main, int iconPx) {
        this.inflater = LayoutInflater.from(ctx);
        this.worker = worker;
        this.main = main;
        this.iconDensity = ctx.getResources().getDisplayMetrics().densityDpi;
    }

    void setApps(List<App> apps, String query) {
        all = apps;
        filter(query);
    }

    void filter(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            shown = all;
        } else {
            List<App> prefix = new ArrayList<>(), contains = new ArrayList<>();
            for (App a : all) {
                if (a.search.startsWith(q)) prefix.add(a);
                else if (a.search.contains(q)) contains.add(a);
            }
            prefix.addAll(contains);
            shown = prefix;
        }
        notifyDataSetChanged();
    }

    void trimIcons() { icons.evictAll(); }

    @Override public int getCount() { return shown.size(); }
    @Override public App getItem(int position) { return shown.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        Holder h;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_app, parent, false);
            h = new Holder();
            h.icon = convertView.findViewById(R.id.icon);
            h.label = convertView.findViewById(R.id.label);
            convertView.setTag(h);
        } else {
            h = (Holder) convertView.getTag();
        }
        App app = shown.get(position);
        h.key = app.key;
        h.label.setText(app.label);
        convertView.setContentDescription(app.label);

        Drawable cached = icons.get(app.key);
        if (cached != null) {
            h.icon.setImageDrawable(cached);
        } else {
            h.icon.setImageDrawable(null);
            final Holder target = h;
            worker.execute(() -> {
                Drawable d = app.info.getBadgedIcon(iconDensity);
                main.post(() -> {
                    icons.put(app.key, d);
                    if (app.key.equals(target.key)) target.icon.setImageDrawable(d);
                });
            });
        }
        return convertView;
    }
}
