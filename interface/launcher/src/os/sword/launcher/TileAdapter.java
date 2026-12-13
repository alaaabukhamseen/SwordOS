package os.sword.launcher;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Grid adapter for apps and folders (home grid, drawer grid, folder grid). */
final class TileAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final Apps apps;
    private List<Object> items = new ArrayList<>();

    TileAdapter(LayoutInflater inflater, Apps apps) {
        this.inflater = inflater;
        this.apps = apps;
    }

    void set(List<?> newItems) {
        items = new ArrayList<>(newItems);
        notifyDataSetChanged();
    }

    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int position) { return items.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView != null ? convertView : inflater.inflate(R.layout.item_app, parent, false);
        bind(v, items.get(position), apps);
        return v;
    }

    static void bind(View v, Object item, Apps apps) {
        ImageView icon = v.findViewById(R.id.icon);
        TextView label = v.findViewById(R.id.label);
        if (item instanceof HomeStore.Folder) {
            HomeStore.Folder f = (HomeStore.Folder) item;
            label.setText(f.name);
            v.setContentDescription(f.name + ", folder");
            apps.bindFolderIcon(f, icon);
        } else {
            Apps.App a = (Apps.App) item;
            label.setText(a.label);
            v.setContentDescription(a.label);
            apps.bindIcon(a, icon);
        }
    }
}
