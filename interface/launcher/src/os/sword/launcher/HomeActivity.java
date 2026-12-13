package os.sword.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.Dialog;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.LauncherApps;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.provider.Telephony;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SwordOS home screen.
 *
 *  Home:   clock, user-arranged apps and folders (max 4x5), dock (max 5).
 *  Drawer: swipe up -> search, Recent (usage stats or own launch history),
 *          All apps A-Z. Swipe down / Back / Home closes it.
 *
 * Performance rules for a 2 GB, 32-bit device: no timers (clock uses
 * ACTION_TIME_TICK), all loading off the main thread, bounded icon cache,
 * no blur, only translation/alpha animations.
 */
public final class HomeActivity extends Activity {

    private static final int RECENT_COUNT = 4;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sword-loader");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });

    private Apps apps;
    private HomeStore store;
    private Prefs prefs;
    private int seenGen, iconPx;
    private TileAdapter homeAdapter, allAdapter;

    private View homeLayer, drawer, recentSection;
    private TextView clock, date, hijri, homeHint, recentEnable, mostTitle;
    private GridView homeGrid, allGrid;
    private LinearLayout dock, recentRow, mostRow;
    private EditText search;
    private DateFormat timeFmt;
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault());
    private GestureDetector gestures;
    private boolean drawerOpen;
    private Dialog openFolder;

    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateClock(); }
    };

    private final LauncherApps.Callback pkgCallback = new LauncherApps.Callback() {
        @Override public void onPackageRemoved(String p, UserHandle u) { reload(); }
        @Override public void onPackageAdded(String p, UserHandle u) { reload(); }
        @Override public void onPackageChanged(String p, UserHandle u) { reload(); }
        @Override public void onPackagesAvailable(String[] p, UserHandle u, boolean r) { reload(); }
        @Override public void onPackagesUnavailable(String[] p, UserHandle u, boolean r) { reload(); }
    };

    // ------------------------------------------------------------------ setup

    @Override
    protected void onCreate(Bundle state) {
        prefs = new Prefs(this);
        setTheme(prefs.isLight(this) ? R.style.Theme_Sword_Light : R.style.Theme_Sword);
        super.onCreate(state);
        setContentView(R.layout.activity_home);
        seenGen = prefs.generation();
        iconPx = dp(prefs.iconDp());
        apps = new Apps(this, worker, main);
        store = HomeStore.load(this);

        homeLayer = findViewById(R.id.home);
        drawer = findViewById(R.id.drawer);
        clock = findViewById(R.id.clock);
        date = findViewById(R.id.date);
        hijri = findViewById(R.id.hijri);
        homeGrid = findViewById(R.id.home_grid);
        homeHint = findViewById(R.id.home_hint);
        dock = findViewById(R.id.dock);
        search = findViewById(R.id.search);
        recentSection = findViewById(R.id.usage_sections);
        mostTitle = findViewById(R.id.most_title);
        mostRow = findViewById(R.id.most_row);
        recentRow = findViewById(R.id.recent_row);
        recentEnable = findViewById(R.id.recent_enable);
        allGrid = findViewById(R.id.all_grid);
        timeFmt = android.text.format.DateFormat.getTimeFormat(this);

        LayoutInflater inf = getLayoutInflater();
        homeAdapter = new TileAdapter(inf, apps, iconPx);
        allAdapter = new TileAdapter(inf, apps, iconPx);
        homeGrid.setNumColumns(prefs.columns());
        allGrid.setNumColumns(prefs.columns());
        homeGrid.setAdapter(homeAdapter);
        allGrid.setAdapter(allAdapter);
        applyAccent();
        findViewById(R.id.btn_settings).setOnClickListener(v -> openSettings());
        findViewById(R.id.btn_linux).setOnClickListener(v -> openLinux());

        homeGrid.setOnItemClickListener((p, v, pos, id) -> {
            Object it = homeAdapter.getItem(pos);
            if (it instanceof HomeStore.Folder) showFolder((HomeStore.Folder) it);
            else launch((Apps.App) it);
        });
        homeGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            homeMenu(v, homeAdapter.getItem(pos));
            return true;
        });
        allGrid.setOnItemClickListener((p, v, pos, id) -> launch((Apps.App) allAdapter.getItem(pos)));
        allGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            drawerMenu(v, (Apps.App) allAdapter.getItem(pos));
            return true;
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { refreshAllApps(); }
        });
        search.setOnEditorActionListener((v, actionId, ev) -> {
            boolean enter = ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if ((actionId == EditorInfo.IME_ACTION_GO || enter) && allAdapter.getCount() > 0) {
                launch((Apps.App) allAdapter.getItem(0));
                return true;
            }
            return false;
        });
        recentEnable.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            i.setData(Uri.fromParts("package", getPackageName(), null));
            try { startActivity(i); }
            catch (RuntimeException e) { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
        });

        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null) return false;
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dy) < Math.abs(e2.getX() - e1.getX())) return false;
                if (!drawerOpen && dy < -dp(80) && vy < -600) { openDrawer(); return true; }
                if (!drawerOpen && dy > dp(80) && vy > 600 && prefs.swipeDown() == Prefs.SWIPE_NOTIFICATIONS) {
                    expandNotifications(); return true;
                }
                if (drawerOpen && dy > dp(80) && vy > 600 && !allGrid.canScrollVertically(-1)) {
                    closeDrawer(); return true;
                }
                return false;
            }
        });

        apps.launcherApps().registerCallback(pkgCallback, main);
        reload();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (openFolder == null && gestures.onTouchEvent(ev)) {
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(timeReceiver, f);
        if (prefs.generation() != seenGen) { recreate(); return; }
        updateClock();
        if (drawerOpen) refreshRecent();
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterReceiver(timeReceiver);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while SwordOS is in front: return to a clean home screen.
        dismissFolder();
        if (drawerOpen) closeDrawer();
    }

    @Override
    public void onBackPressed() {
        if (openFolder != null) dismissFolder();
        else if (drawerOpen) closeDrawer();
    }

    @Override
    protected void onDestroy() {
        apps.launcherApps().unregisterCallback(pkgCallback);
        dismissFolder();
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) apps.trim();
    }

    // ------------------------------------------------------------------ data

    private void reload() {
        apps.reload(prefs, () -> {
            if (!store.initialized) seedDefaults();
            refreshHome();
            refreshAllApps();
            if (drawerOpen) refreshRecent();
        });
    }

    /** First run: put the default phone, messages, camera and browser in the dock. */
    private void seedDefaults() {
        List<String> pkgs = new ArrayList<>();
        pkgs.add(resolvePkg(new Intent(Intent.ACTION_DIAL)));
        pkgs.add(Telephony.Sms.getDefaultSmsPackage(this));
        pkgs.add(resolvePkg(new Intent(MediaStore.ACTION_IMAGE_CAPTURE)));
        pkgs.add(resolvePkg(new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))));
        for (String p : pkgs) {
            Apps.App a = apps.byPackage(p);
            if (a != null && !store.dock.contains(a.key)) store.dock.add(a.key);
        }
        store.initialized = true;
        store.save();
    }

    private String resolvePkg(Intent i) {
        ResolveInfo ri = getPackageManager().resolveActivity(i, 0);
        if (ri == null || ri.activityInfo == null) return null;
        String p = ri.activityInfo.packageName;
        return "android".equals(p) ? null : p; // "android" = chooser, no default set
    }

    private void refreshHome() {
        List<Object> items = new ArrayList<>();
        for (Object it : store.home) {
            if (it instanceof HomeStore.Folder) {
                HomeStore.Folder f = (HomeStore.Folder) it;
                f.keys.removeIf(k -> apps.byKey(k) == null);
                if (!f.keys.isEmpty()) items.add(f);
            } else {
                Apps.App a = apps.byKey((String) it);
                if (a != null) items.add(a);
            }
        }
        homeAdapter.set(items);
        homeHint.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);

        dock.removeAllViews();
        LayoutInflater inf = getLayoutInflater();
        for (String key : store.dock) {
            Apps.App a = apps.byKey(key);
            if (a == null) continue;
            View v = inf.inflate(R.layout.item_app, dock, false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.gravity = Gravity.CENTER_VERTICAL;
            v.setLayoutParams(lp);
            TileAdapter.bind(v, a, apps, iconPx);
            v.setOnClickListener(x -> launch(a));
            v.setOnLongClickListener(x -> { dockMenu(x, a); return true; });
            dock.addView(v);
        }
        dock.setVisibility(dock.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void refreshAllApps() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            allAdapter.set(apps.visible());
        } else {
            List<Apps.App> prefix = new ArrayList<>(), contains = new ArrayList<>();
            for (Apps.App a : apps.visible()) {
                if (a.search.startsWith(q)) prefix.add(a);
                else if (a.search.contains(q)) contains.add(a);
            }
            prefix.addAll(contains);
            allAdapter.set(prefix);
        }
        recentSection.setVisibility(q.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private boolean hasUsageAccess() {
        AppOpsManager ops = getSystemService(AppOpsManager.class);
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    private void refreshRecent() {
        final boolean usage = hasUsageAccess();
        recentEnable.setVisibility(usage ? View.GONE : View.VISIBLE);
        worker.execute(() -> {
            Set<String> pkgs = new LinkedHashSet<>();
            if (usage) {
                UsageStatsManager usm = getSystemService(UsageStatsManager.class);
                long now = System.currentTimeMillis();
                List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST,
                        now - 3L * 24 * 3600 * 1000, now);
                if (stats != null) {
                    stats.sort((x, y) -> Long.compare(y.getLastTimeUsed(), x.getLastTimeUsed()));
                    for (UsageStats s : stats) if (s.getTotalTimeInForeground() > 0) pkgs.add(s.getPackageName());
                }
            }
            for (String key : store.mru) { Apps.App a = apps.byKey(key); if (a != null) pkgs.add(a.pkg); }
            List<Apps.App> recent = new ArrayList<>();
            for (String p : pkgs) {
                Apps.App a = apps.byPackage(p);
                if (a != null && !a.hidden && !isHomeApp(p)) recent.add(a);
                if (recent.size() == RECENT_COUNT) break;
            }
            List<Apps.App> most = new ArrayList<>();
            if (usage) {
                UsageStatsManager usm = getSystemService(UsageStatsManager.class);
                long now = System.currentTimeMillis();
                java.util.Map<String, UsageStats> agg = usm.queryAndAggregateUsageStats(now - 7L * 24 * 3600 * 1000, now);
                List<UsageStats> byTime = new ArrayList<>(agg.values());
                byTime.sort((x, y) -> Long.compare(y.getTotalTimeInForeground(), x.getTotalTimeInForeground()));
                for (UsageStats s : byTime) {
                    Apps.App a = apps.byPackage(s.getPackageName());
                    if (a == null || a.hidden || isHomeApp(a.pkg) || recent.contains(a)) continue;
                    most.add(a);
                    if (most.size() == RECENT_COUNT) break;
                }
            }
            main.post(() -> { showRow(recentRow, recent); showRow(mostRow, most);
                mostTitle.setVisibility(most.isEmpty() ? View.GONE : View.VISIBLE); });
        });
    }

    private boolean isHomeApp(String pkg) {
        return pkg.equals(resolvePkg(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)))
                || pkg.equals(getPackageName());
    }

    private void showRow(LinearLayout row, List<Apps.App> recent) {
        row.removeAllViews();
        LayoutInflater inf = getLayoutInflater();
        for (Apps.App a : recent) {
            View v = inf.inflate(R.layout.item_app, row, false);
            v.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TileAdapter.bind(v, a, apps, iconPx);
            v.setOnClickListener(x -> launch(a));
            v.setOnLongClickListener(x -> { drawerMenu(x, a); return true; });
            row.addView(v);
        }
        // Keep cells the same width as the All-apps grid when fewer than 4.
        for (int i = recent.size(); i < RECENT_COUNT; i++) {
            View spacer = new View(this);
            spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
            row.addView(spacer);
        }
        row.setVisibility(recent.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------------ drawer

    private void openDrawer() {
        if (drawerOpen) return;
        drawerOpen = true;
        refreshRecent();
        allGrid.setSelection(0);
        drawer.setVisibility(View.VISIBLE);
        drawer.setTranslationY(homeLayer.getHeight() * 0.35f);
        drawer.setAlpha(0f);
        drawer.animate().translationY(0).alpha(1f).setDuration(200)
                .setInterpolator(new DecelerateInterpolator()).withLayer()
                .withEndAction(() -> homeLayer.setVisibility(View.INVISIBLE)).start();
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        hideKeyboard();
        if (search.length() > 0) search.setText("");
        homeLayer.setVisibility(View.VISIBLE);
        drawer.animate().translationY(homeLayer.getHeight() * 0.35f).alpha(0f).setDuration(160)
                .setInterpolator(new DecelerateInterpolator()).withLayer()
                .withEndAction(() -> drawer.setVisibility(View.GONE)).start();
    }

    // ------------------------------------------------------------------ menus

    private void drawerMenu(View anchor, Apps.App a) {
        PopupMenu m = new PopupMenu(this, anchor);
        boolean onHome = store.onHome(a.key);
        if (!onHome) m.getMenu().add(0, 1, 0, R.string.m_add_home);
        if (!store.dock.contains(a.key)) m.getMenu().add(0, 2, 0, R.string.m_add_dock);
        m.getMenu().add(0, 3, 0, R.string.m_add_folder);
        m.getMenu().add(0, 10, 0, R.string.m_rename);
        m.getMenu().add(0, 11, 0, R.string.m_hide);
        m.getMenu().add(0, 9, 0, R.string.m_app_info);
        m.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: addToHome(a.key); break;
                case 2: addToDock(a.key); break;
                case 3: chooseFolder(a.key); break;
                case 9: appInfo(a); break;
                case 10: renameApp(a); break;
                case 11: prefs.setHidden(a.key, true); seenGen = prefs.generation();
                         toast(getString(R.string.t_hidden, a.label)); reload(); break;
            }
            return true;
        });
        m.show();
    }

    private void homeMenu(View anchor, Object item) {
        PopupMenu m = new PopupMenu(this, anchor);
        int idx = store.home.indexOf(item instanceof Apps.App ? ((Apps.App) item).key : item);
        if (idx > 0) m.getMenu().add(0, 5, 0, R.string.m_move_left);
        if (idx >= 0 && idx < store.home.size() - 1) m.getMenu().add(0, 6, 0, R.string.m_move_right);
        if (item instanceof HomeStore.Folder) {
            HomeStore.Folder f = (HomeStore.Folder) item;
            m.getMenu().add(0, 7, 0, R.string.m_rename_folder);
            m.getMenu().add(0, 8, 0, R.string.m_ungroup);
            m.setOnMenuItemClickListener(mi -> {
                switch (mi.getItemId()) {
                    case 5: move(idx, -1); break;
                    case 6: move(idx, +1); break;
                    case 7: renameFolder(f); break;
                    case 8: ungroup(f); break;
                }
                return true;
            });
        } else {
            Apps.App a = (Apps.App) item;
            m.getMenu().add(0, 3, 0, R.string.m_add_folder);
            if (!store.dock.contains(a.key)) m.getMenu().add(0, 2, 0, R.string.m_add_dock);
            m.getMenu().add(0, 4, 0, R.string.m_remove_home);
            m.getMenu().add(0, 10, 0, R.string.m_rename);
            m.getMenu().add(0, 9, 0, R.string.m_app_info);
            m.setOnMenuItemClickListener(mi -> {
                switch (mi.getItemId()) {
                    case 2: addToDock(a.key); break;
                    case 3: chooseFolder(a.key); break;
                    case 4: store.home.remove(a.key); commit(); break;
                    case 5: move(idx, -1); break;
                    case 6: move(idx, +1); break;
                    case 9: appInfo(a); break;
                    case 10: renameApp(a); break;
                }
                return true;
            });
        }
        m.show();
    }

    private void dockMenu(View anchor, Apps.App a) {
        PopupMenu m = new PopupMenu(this, anchor);
        int idx = store.dock.indexOf(a.key);
        if (idx > 0) m.getMenu().add(0, 5, 0, R.string.m_move_left);
        if (idx < store.dock.size() - 1) m.getMenu().add(0, 6, 0, R.string.m_move_right);
        m.getMenu().add(0, 4, 0, R.string.m_remove_dock);
        m.getMenu().add(0, 9, 0, R.string.m_app_info);
        m.setOnMenuItemClickListener(mi -> {
            switch (mi.getItemId()) {
                case 4: store.dock.remove(a.key); commit(); break;
                case 5: store.dock.add(idx - 1, store.dock.remove(idx)); commit(); break;
                case 6: store.dock.add(idx + 1, store.dock.remove(idx)); commit(); break;
                case 9: appInfo(a); break;
            }
            return true;
        });
        m.show();
    }

    // ------------------------------------------------------------------ edits

    private void commit() { store.save(); refreshHome(); }

    private void addToHome(String key) {
        if (store.onHome(key)) return;
        if (store.home.size() >= maxHome()) {
            toast(getString(R.string.t_home_full));
            return;
        }
        store.home.add(key);
        commit();
        toast(getString(R.string.t_added_home));
    }

    private void addToDock(String key) {
        if (store.dock.size() >= HomeStore.MAX_DOCK) { toast(getString(R.string.t_dock_full)); return; }
        store.dock.add(key);
        commit();
    }

    private void move(int idx, int delta) {
        int to = idx + delta;
        if (idx < 0 || to < 0 || to >= store.home.size()) return;
        store.home.add(to, store.home.remove(idx));
        commit();
    }

    private void chooseFolder(String key) {
        List<HomeStore.Folder> folders = store.folders();
        String[] names = new String[folders.size() + 1];
        for (int i = 0; i < folders.size(); i++) names[i] = folders.get(i).name;
        names[folders.size()] = getString(R.string.new_folder);
        dialog().setTitle(R.string.add_to_folder).setItems(names, (d, which) -> {
            if (which < folders.size()) putInFolder(folders.get(which), key);
            else askName(null, name -> {
                HomeStore.Folder f = new HomeStore.Folder(name);
                int at = store.home.indexOf(key);
                if (at >= 0) store.home.set(at, f);
                else if (store.home.size() < maxHome()) store.home.add(f);
                else { toast(getString(R.string.t_home_full)); return; }
                putInFolder(f, key);
            });
        }).show();
    }

    private void putInFolder(HomeStore.Folder f, String key) {
        store.home.remove(key);   // an app lives either loose on home or in one folder
        for (HomeStore.Folder other : store.folders()) other.keys.remove(key);
        if (!f.keys.contains(key)) f.keys.add(key);
        commit();
    }

    private void renameFolder(HomeStore.Folder f) {
        askName(f.name, name -> { f.name = name; commit(); });
    }

    private void ungroup(HomeStore.Folder f) {
        int at = store.home.indexOf(f);
        store.home.remove(f);
        for (String k : f.keys) if (!store.home.contains(k) && store.home.size() < maxHome())
            store.home.add(Math.min(at++, store.home.size()), k);
        commit();
    }

    private interface NameCallback { void onName(String name); }

    private void askName(String initial, NameCallback cb) {
        EditText input = new EditText(this);
        input.setHint(R.string.folder_name);
        input.setSingleLine(true);
        if (initial != null) { input.setText(initial); input.selectAll(); }
        int pad = dp(20);
        input.setPadding(pad, pad / 2, pad, pad / 2);
        AlertDialog d = dialog().setTitle(initial == null ? R.string.new_folder_title : R.string.m_rename_folder)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (x, w) -> {
                    String name = input.getText().toString().trim();
                    cb.onName(name.isEmpty() ? "Folder" : name);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        Window w = d.getWindow();
        if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

    // ------------------------------------------------------------------ folder view

    private void showFolder(HomeStore.Folder f) {
        dismissFolder();
        View content = getLayoutInflater().inflate(R.layout.folder_view, null);
        ((TextView) content.findViewById(R.id.folder_title)).setText(f.name);
        GridView grid = content.findViewById(R.id.folder_grid);
        grid.setNumColumns(prefs.columns());
        TileAdapter adapter = new TileAdapter(getLayoutInflater(), apps, iconPx);
        List<Apps.App> members = new ArrayList<>();
        for (String k : f.keys) { Apps.App a = apps.byKey(k); if (a != null) members.add(a); }
        adapter.set(members);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> { dismissFolder(); launch(members.get(pos)); });
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            Apps.App a = members.get(pos);
            PopupMenu m = new PopupMenu(this, v);
            m.getMenu().add(0, 1, 0, R.string.m_remove_folder);
            m.getMenu().add(0, 9, 0, R.string.m_app_info);
            m.setOnMenuItemClickListener(mi -> {
                if (mi.getItemId() == 1) {
                    f.keys.remove(a.key);
                    if (f.keys.isEmpty()) store.home.remove(f);
                    commit();
                    showFolder(f);
                    if (f.keys.isEmpty()) dismissFolder();
                } else appInfo(a);
                return true;
            });
            m.show();
            return true;
        });

        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(content);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setLayout(getResources().getDisplayMetrics().widthPixels - dp(32), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.45f);
        }
        d.setOnDismissListener(x -> { if (openFolder == d) openFolder = null; });
        openFolder = d;
        d.show();
    }

    private void dismissFolder() {
        if (openFolder != null) { Dialog d = openFolder; openFolder = null; d.dismiss(); }
    }

    // ------------------------------------------------------------------ actions

    private void launch(Apps.App a) {
        try {
            apps.launcherApps().startMainActivity(a.info.getComponentName(), a.info.getUser(), null, null);
            store.recordLaunch(a.key);
            if (drawerOpen) main.postDelayed(this::closeDrawer, 300);
        } catch (RuntimeException e) {
            toast(getString(R.string.t_cant_open, a.label));
            reload();
        }
    }

    private void appInfo(Apps.App a) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.pkg, null));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    private int maxHome() { return prefs.columns() * 5; }

    private void renameApp(Apps.App a) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(a.label);
        input.selectAll();
        int pad = dp(20);
        input.setPadding(pad, pad / 2, pad, pad / 2);
        AlertDialog d = dialog().setTitle(R.string.m_rename).setView(input)
                .setPositiveButton(android.R.string.ok, (x, w) -> {
                    String name = input.getText().toString().trim();
                    prefs.setRename(a.key, name.equals(a.original) ? null : name);
                    seenGen = prefs.generation();
                    reload();
                })
                .setNegativeButton(android.R.string.cancel, null).create();
        Window w = d.getWindow();
        if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    private void openLinux() {
        Intent i = getPackageManager().getLaunchIntentForPackage("com.termux");
        if (i == null) { toast(getString(R.string.t_no_termux)); return; }
        startActivity(i);
    }

    /** Pull down the notification shade (StatusBarManager, needs EXPAND_STATUS_BAR). */
    @SuppressWarnings("JavaReflectionMemberAccess")
    private void expandNotifications() {
        try {
            Object sbm = getSystemService("statusbar");
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sbm);
        } catch (Exception ignored) { }
    }

    private void applyAccent() {
        int c = prefs.accent();
        ((TextView) findViewById(R.id.recent_title)).setTextColor(c);
        mostTitle.setTextColor(c);
        ((TextView) findViewById(R.id.all_title)).setTextColor(c);
        findViewById(R.id.grabber).getBackground().mutate().setTint(c);
    }

    // ------------------------------------------------------------------ helpers

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private void updateClock() {
        Date now = new Date();
        clock.setText(timeFmt.format(now));
        date.setText(dateFmt.format(now));
        if (prefs.hijri()) {
            android.icu.util.ULocale loc = android.icu.util.ULocale.getDefault()
                    .setKeywordValue("calendar", "islamic-umalqura");
            hijri.setText(new android.icu.text.SimpleDateFormat("d MMMM y", loc).format(now));
            hijri.setVisibility(View.VISIBLE);
        } else {
            hijri.setVisibility(View.GONE);
        }
    }

    private void hideKeyboard() {
        search.clearFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
