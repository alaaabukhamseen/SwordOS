package os.sword.launcher;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.SectionIndexer;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Grid adapter for apps and folders (home grid, drawer grid, folder grid).
 * Implements SectionIndexer so the All-apps fast-scroll shows A–Z letters.
 */
final class TileAdapter extends BaseAdapter implements SectionIndexer {

    /** Set by HomeActivity from Prefs.badges(). */
    static boolean showBadges = true;

    private final LayoutInflater inflater;
    private final Apps apps;
    private final int iconPx;
    private List<Object> items = new ArrayList<>();

    private String[] sections = new String[0];
    private int[] sectionStart = new int[0];
    private int[] positionSection = new int[0];

    TileAdapter(LayoutInflater inflater, Apps apps, int iconPx) {
        this.inflater = inflater;
        this.apps = apps;
        this.iconPx = iconPx;
    }

    void set(List<?> newItems) {
        items = new ArrayList<>(newItems);
        buildSections();
        notifyDataSetChanged();
    }

    private void buildSections() {
        List<String> secs = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        positionSection = new int[items.size()];
        for (int i = 0; i < items.size(); i++) {
            String letter = letterOf(items.get(i));
            if (secs.isEmpty() || !secs.get(secs.size() - 1).equals(letter)) {
                secs.add(letter);
                starts.add(i);
            }
            positionSection[i] = secs.size() - 1;
        }
        sections = secs.toArray(new String[0]);
        sectionStart = new int[starts.size()];
        for (int i = 0; i < starts.size(); i++) sectionStart[i] = starts.get(i);
    }

    private static String letterOf(Object o) {
        String label = o instanceof HomeStore.Folder ? ((HomeStore.Folder) o).name : ((Apps.App) o).label;
        if (label.isEmpty()) return "#";
        int cp = label.codePointAt(0);
        return Character.isLetter(cp) ? new String(Character.toChars(cp)).toUpperCase(Locale.getDefault()) : "#";
    }

    @Override public Object[] getSections() { return sections; }
    @Override public int getPositionForSection(int s) {
        if (sectionStart.length == 0) return 0;
        return sectionStart[Math.max(0, Math.min(s, sectionStart.length - 1))];
    }
    @Override public int getSectionForPosition(int p) {
        if (positionSection.length == 0) return 0;
        return positionSection[Math.max(0, Math.min(p, positionSection.length - 1))];
    }

    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int position) { return items.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView != null ? convertView : inflater.inflate(R.layout.item_app, parent, false);
        bind(v, items.get(position), apps, iconPx);
        return v;
    }

    static void bind(View v, Object item, Apps apps, int iconPx) {
        ImageView icon = v.findViewById(R.id.icon);
        TextView label = v.findViewById(R.id.label);
        ViewGroup.LayoutParams lp = icon.getLayoutParams();
        if (lp.width != iconPx) { lp.width = iconPx; lp.height = iconPx; icon.setLayoutParams(lp); }
        View badge = v.findViewById(R.id.badge);
        int count = 0;
        if (item instanceof HomeStore.Folder) {
            HomeStore.Folder f = (HomeStore.Folder) item;
            label.setText(f.name);
            v.setContentDescription(f.name);
            apps.bindFolderIcon(f, icon);
            if (showBadges) for (String k : f.keys) {
                Apps.App a = apps.byKey(k);
                if (a != null) count += Badges.count(a.pkg);
            }
        } else {
            Apps.App a = (Apps.App) item;
            label.setText(a.label);
            if (showBadges) count = Badges.count(a.pkg);
            v.setContentDescription(count > 0 ? a.label + ", " + count + " notifications" : a.label);
            apps.bindIcon(a, icon);
        }
        if (badge != null) badge.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
    }
}
