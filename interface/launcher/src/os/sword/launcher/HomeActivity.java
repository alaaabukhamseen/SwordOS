package os.sword.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.Dialog;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.provider.Telephony;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.DragEvent;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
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

import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * SwordOS home screen.
 *
 *  Home:   clock (+Hijri), widgets (page 1), pages of apps/folders with drag and
 *          drop, page dots, dock. Gestures: swipe up = drawer, swipe down =
 *          notifications, swipe left/right = pages, configurable double-tap and
 *          two-finger swipes.
 *  Drawer: search (+calculator, Settings pages, contacts), category chips,
 *          Recent, Most used, All apps A-Z.
 *
 * Performance rules for a 2 GB, 32-bit device: no timers (clock uses
 * ACTION_TIME_TICK), loading off the main thread, bounded icon cache, no blur,
 * only translation/alpha animations.
 */
public final class HomeActivity extends Activity implements Badges.Listener, LiquidGlass.Listener {

    private static final int ROW_COUNT = 4;          // icons per Recent / Most used row
    private static final int ROWS_PER_PAGE = 5;
    private static final int MAX_WIDGETS = 3;
    private static final int REQ_BIND = 11, REQ_CONFIG = 12, REQ_CONTACTS = 13;
    private static final int HOST_ID = 0x5A5D;
    private static final int CAT_ALL = Integer.MIN_VALUE, CAT_MEDIA = 1000, CAT_OTHER = 1001;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** One background thread. Late work after onDestroy is dropped, not thrown: a
     *  rebuilt home screen (e.g. navigation mode change) can still get callbacks. */
    private final ExecutorService worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "sword-loader");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    }, new ThreadPoolExecutor.DiscardPolicy());

    private Apps apps;
    private HomeStore store;
    private Prefs prefs;
    private int seenGen, iconPx, page, catFilter = CAT_ALL;
    private volatile int searchToken;
    private TileAdapter homeAdapter, allAdapter;

    private View homeLayer, drawer, usageSections;
    private TextView clock, date, hijri, homeHint, recentEnable, mostTitle;
    private GridView homeGrid, allGrid;
    private LinearLayout dock, recentRow, mostRow, widgetsBox, pageDots, categories, results;
    private EditText search;
    private DateFormat timeFmt;
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault());
    private GestureDetector gestures;
    private boolean drawerOpen, torchOn;
    /** App Library overlay; built on first use and kept until the app list changes. */
    private View libraryView;
    private boolean libraryOpen;
    private FolderDialog openFolder;
    private AppWidgetHost widgetHost;
    private AppWidgetManager widgetManager;
    private int pendingWidgetId = -1;
    private AppWidgetProviderInfo pendingWidgetInfo;
    private float downRawX, downRawY, twoStartY;
    private long focusLostAt;
    private boolean stopped;
    private int recentsTries;
    private long recentsAskedAt;
    /** Ask for Recents, and ask again if we still hold focus afterwards: the
     *  home transition sometimes swallows the request, and how long it takes varies. */
    private final Runnable recentsFromBottomEdge = new Runnable() {
        @Override public void run() {
            if (recentsTries > 0 && (stopped || !hasWindowFocus())) return;   // it opened
            if (recentsTries++ < 3 && RecentsSwipeService.openRecents()) main.postDelayed(this, 400);
        }
    };
    private boolean twoFinger;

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

    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override public void onTorchModeChanged(String id, boolean enabled) { torchOn = enabled; }
    };

    // ================================================================== lifecycle

    @Override
    protected void onCreate(Bundle state) {
        prefs = new Prefs(this);
        setTheme(prefs.themeRes(this));
        super.onCreate(state);
        setContentView(R.layout.activity_home);
        seenGen = prefs.generation();
        iconPx = dp(prefs.iconDp());
        TileAdapter.showBadges = prefs.badges();
        apps = new Apps(this, worker, main);
        store = HomeStore.load(this);
        widgetManager = AppWidgetManager.getInstance(this);
        widgetHost = new AppWidgetHost(getApplicationContext(), HOST_ID);

        homeLayer = findViewById(R.id.home);
        drawer = findViewById(R.id.drawer);
        clock = findViewById(R.id.clock);
        date = findViewById(R.id.date);
        hijri = findViewById(R.id.hijri);
        homeGrid = findViewById(R.id.home_grid);
        homeHint = findViewById(R.id.home_hint);
        dock = findViewById(R.id.dock);
        widgetsBox = findViewById(R.id.widgets);
        pageDots = findViewById(R.id.page_dots);
        search = findViewById(R.id.search);
        categories = findViewById(R.id.categories);
        results = findViewById(R.id.results);
        usageSections = findViewById(R.id.usage_sections);
        recentRow = findViewById(R.id.recent_row);
        recentEnable = findViewById(R.id.recent_enable);
        mostTitle = findViewById(R.id.most_title);
        mostRow = findViewById(R.id.most_row);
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
        applyGlass();
        findViewById(R.id.btn_settings).setOnClickListener(v -> openSettings());
        findViewById(R.id.home_search).setOnClickListener(v -> perform(Prefs.ACTION_SEARCH));
        findViewById(R.id.btn_linux).setOnClickListener(v -> openLinux());

        homeGrid.setOnItemClickListener((p, v, pos, id) -> {
            Object it = homeAdapter.getItem(pos);
            if (it instanceof HomeStore.Folder) {
                Rect source = new Rect();
                v.findViewById(R.id.icon).getGlobalVisibleRect(source);
                showFolder((HomeStore.Folder) it, source);
            }
            else launch((Apps.App) it);
        });
        homeGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            startDrag(v, new DragInfo(DragInfo.FROM_HOME, page, pos, modelItem(homeAdapter.getItem(pos))));
            return true;
        });
        allGrid.setOnItemClickListener((p, v, pos, id) -> launch((Apps.App) allAdapter.getItem(pos)));
        allGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            drawerMenu(v, (Apps.App) allAdapter.getItem(pos));
            return true;
        });
        homeLayer.setOnDragListener(this::onHomeDrag);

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
        recentEnable.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));

        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || twoFinger) return false;
                float dy = e2.getY() - e1.getY(), dx = e2.getX() - e1.getX();
                if (libraryOpen) {
                    boolean rtl = homeLayer.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                    if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > dp(70) && Math.abs(vx) > 500 && (dx > 0) != rtl) {
                        hideLibrary();
                        return true;
                    }
                    return false;
                }
                if (Math.abs(dx) > Math.abs(dy)) {
                    if (!drawerOpen && Math.abs(dx) > dp(70) && Math.abs(vx) > 500) {
                        boolean rtl = homeLayer.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                        boolean next = (dx < 0) != rtl;
                        if (next && page == store.pages.size() - 1) showLibrary();
                        else showPage(page + (next ? 1 : -1), next);
                        return true;
                    }
                    return false;
                }
                if (!drawerOpen && dy < -dp(80) && vy < -600) { openDrawer(); return true; }
                if (!drawerOpen && dy > dp(80) && vy > 600 ) {
                    if (prefs.swipeDown() == Prefs.SWIPE_SEARCH) perform(Prefs.ACTION_SEARCH);
                    else if (prefs.swipeDown() == Prefs.SWIPE_NOTIFICATIONS) expandNotifications();
                    else return false;
                    return true;
                }
                if (drawerOpen && dy > dp(80) && vy > 600 && !allGrid.canScrollVertically(-1)) {
                    closeDrawer(); return true;
                }
                return false;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                int action = prefs.gesture(Prefs.G_DOUBLE_TAP);
                if (drawerOpen || libraryOpen || action == Prefs.ACTION_NONE || overHomeItem(e.getRawX(), e.getRawY())) return false;
                perform(action);
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (drawerOpen || libraryOpen || openFolder != null || overHomeItem(e.getRawX(), e.getRawY())) return;
                if (isOver(dock, e.getRawX(), e.getRawY()) || isOver(widgetsBox, e.getRawX(), e.getRawY())) return;
                emptyHomeMenu();
            }
        });

        apps.launcherApps().registerCallback(pkgCallback, main);
        Badges.setListener(this);
        LiquidGlass.setListener(this);
        worker.execute(() -> LiquidGlass.load(getApplicationContext()));
        CameraManager cm = getSystemService(CameraManager.class);
        if (cm != null) cm.registerTorchCallback(torchCallback, main);
        reload();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) focusLostAt = SystemClock.uptimeMillis();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downRawX = ev.getRawX(); downRawY = ev.getRawY(); twoFinger = false;
        }
        if (!drawerOpen && !libraryOpen && openFolder == null) trackTwoFinger(ev);
        // A swipe that starts below the dock opens Recents as soon as it moves up.
        if (!drawerOpen && !libraryOpen && openFolder == null && !twoFinger
                && ev.getActionMasked() == MotionEvent.ACTION_MOVE && belowDock(downRawY)
                && downRawY - ev.getRawY() > dp(16) && RecentsSwipeService.openRecents()) {
            downRawY = -1;   // once per touch
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            gestures.onTouchEvent(cancel);
            cancel.recycle();
            return true;
        }
        if (openFolder == null && gestures.onTouchEvent(ev)) {
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    /** Two-finger vertical swipes (#13). */
    private void trackTwoFinger(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                if (ev.getPointerCount() == 2) { twoFinger = true; twoStartY = (ev.getY(0) + ev.getY(1)) / 2f; }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (twoFinger && ev.getPointerCount() == 2) {
                    float dy = (ev.getY(0) + ev.getY(1)) / 2f - twoStartY;
                    if (Math.abs(dy) > dp(80)) {
                        int a = prefs.gesture(dy < 0 ? Prefs.G_TWO_UP : Prefs.G_TWO_DOWN);
                        if (a != Prefs.ACTION_NONE) perform(a);
                    }
                }
                break;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        try { widgetHost.startListening(); } catch (RuntimeException ignored) { }
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopped = true;
        try { widgetHost.stopListening(); } catch (RuntimeException ignored) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        stopped = false;
        if (prefs.generation() != seenGen) { recreate(); return; }
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(timeReceiver, f);
        updateClock();
        refreshRecent();   // ready before the drawer is opened
        clearRecentsStrip();
    }

    /** Lift the dock while the swipe-for-recents strip sits under it (gesture mode only). */
    private void clearRecentsStrip() {
        String on = Settings.Secure.getString(getContentResolver(), "enabled_accessibility_services");
        boolean strip = on != null && on.contains("RecentsSwipeService")
                && Settings.Secure.getInt(getContentResolver(), "navigation_mode", 0) == 2;
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) dock.getLayoutParams();
        int margin = strip ? dp(52) : 0;
        if (lp.bottomMargin != margin) {
            lp.bottomMargin = margin;
            dock.setLayoutParams(lp);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (actionMenu != null) { actionMenu.dismiss(); actionMenu = null; }
        try { unregisterReceiver(timeReceiver); } catch (IllegalArgumentException ignored) { }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Swiping up from the very bottom sends "go home". If the plain home
        // screen is already in front, that gesture opens Recents instead.
        // Coming from an app we are stopped here. On the home screen we are only
        // paused, and the swipe itself has just taken window focus. An app
        // merely asking for home keeps focus; a shade took it much earlier.
        boolean alreadyHome = !stopped && !drawerOpen && !libraryOpen && openFolder == null && page == 0
                && !hasWindowFocus() && SystemClock.uptimeMillis() - focusLostAt < 1500;
        long now = SystemClock.uptimeMillis();
        if (now - recentsAskedAt < 1000) return;   // repeat of the same swipe
        if (alreadyHome) {
            recentsAskedAt = now;
            // One swipe can deliver "go home" twice, and Recents asked for while
            // the home transition runs gets overridden: wait, then ask once.
            main.removeCallbacks(recentsFromBottomEdge);
            recentsTries = 0;
            main.postDelayed(recentsFromBottomEdge, 100);
            return;
        }
        hideLibrary();
        dismissFolder();
        if (drawerOpen) closeDrawer();
        else if (page != 0) showPage(0, false);
    }

    @Override
    public void onBackPressed() {
        if (openFolder != null) openFolder.close();
        else if (libraryOpen) hideLibrary();
        else if (drawerOpen) closeDrawer();
    }

    @Override
    protected void onDestroy() {
        apps.launcherApps().unregisterCallback(pkgCallback);
        Badges.setListener(null);
        LiquidGlass.setListener(null);
        CameraManager cm = getSystemService(CameraManager.class);
        if (cm != null) cm.unregisterTorchCallback(torchCallback);
        dismissFolder();
        searchToken++;
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) apps.trim();
    }

    @Override
    public void onGlassChanged() {
        GlassDrawable.invalidateAll(findViewById(R.id.root));
    }

    /** Liquid Glass on every glass surface + springy touch on tappable ones. */
    private void applyGlass() {
        int[] panels = {R.id.search, R.id.recent_row, R.id.most_row, R.id.recent_enable, R.id.results, R.id.all_grid, R.id.dock};
        for (int id : panels) GlassDrawable.apply(findViewById(id), 22);
        for (int id : new int[]{R.id.btn_linux, R.id.btn_settings}) {
            View v = findViewById(id);
            GlassDrawable.apply(v, 23);
            Springs.press(v);
        }
    }

    @Override
    public void onBadgesChanged() {
        homeAdapter.notifyDataSetChanged();
        allAdapter.notifyDataSetChanged();
        renderDock();
    }

    // ================================================================== data

    private void reload() {
        apps.reload(prefs, () -> {
            if (isDestroyed()) return;
            if (!store.initialized) seedDefaults();
            refreshHome();
            renderWidgets();
            buildCategories();
            refreshAllApps();
            discardLibrary();
            refreshRecent();
        });
    }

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
        return "android".equals(p) ? null : p;
    }

    private int perPage() { return prefs.columns() * ROWS_PER_PAGE; }

    /** Display objects (Apps.App / Folder) for a page; prunes uninstalled apps. */
    private List<Object> pageItems(int p) {
        List<Object> out = new ArrayList<>();
        List<Object> model = store.pages.get(p);
        for (int i = model.size() - 1; i >= 0; i--) {
            Object it = model.get(i);
            if (it instanceof HomeStore.Folder) {
                HomeStore.Folder f = (HomeStore.Folder) it;
                f.keys.removeIf(k -> apps.byKey(k) == null);
                if (f.keys.isEmpty()) model.remove(i);
            } else if (apps.byKey((String) it) == null) {
                model.remove(i);
            }
        }
        for (Object it : model) out.add(it instanceof HomeStore.Folder ? it : apps.byKey((String) it));
        return out;
    }

    /** Display object -> model object (String key or the Folder itself). */
    private static Object modelItem(Object display) {
        return display instanceof Apps.App ? ((Apps.App) display).key : display;
    }

    private void refreshHome() {
        // Drop empty pages, but never the one being shown (a just-added page starts empty).
        for (int p = store.pages.size() - 1; p > 0; p--) {
            if (p != page && store.pages.get(p).isEmpty()) { store.pages.remove(p); if (p < page) page--; }
        }
        if (page >= store.pages.size()) page = store.pages.size() - 1;
        List<Object> items = pageItems(page);
        homeAdapter.set(items);
        boolean allEmpty = true;
        for (List<Object> pg : store.pages) if (!pg.isEmpty()) { allEmpty = false; break; }
        homeHint.setVisibility(allEmpty && store.widgets.isEmpty() ? View.VISIBLE : View.GONE);
        widgetsBox.setVisibility(page == 0 && widgetsBox.getChildCount() > 0 ? View.VISIBLE : View.GONE);
        renderDots();
        renderDock();
    }

    private void renderDots() {
        pageDots.removeAllViews();
        int n = store.pages.size();
        pageDots.setVisibility(n > 1 ? View.VISIBLE : View.INVISIBLE);
        for (int i = 0; i < n; i++) {
            View d = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(6), dp(6));
            lp.setMargins(dp(4), 0, dp(4), 0);
            d.setLayoutParams(lp);
            d.setBackgroundResource(R.drawable.page_dot);
            d.setAlpha(i == page ? 0.95f : 0.35f);
            pageDots.addView(d);
        }
    }

    private void renderDock() {
        dock.removeAllViews();
        LayoutInflater inf = getLayoutInflater();
        for (String key : new ArrayList<>(store.dock)) {
            Apps.App a = apps.byKey(key);
            if (a == null) continue;
            View v = inf.inflate(R.layout.item_app, dock, false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.gravity = Gravity.CENTER_VERTICAL;
            v.setLayoutParams(lp);
            TileAdapter.bind(v, a, apps, iconPx);
            v.findViewById(R.id.label).setVisibility(View.GONE);
            Springs.press(v);
            v.setOnClickListener(x -> launch(a));
            v.setOnLongClickListener(x -> {
                startDrag(x, new DragInfo(DragInfo.FROM_DOCK, -1, store.dock.indexOf(a.key), a.key));
                return true;
            });
            dock.addView(v);
        }
        dock.setVisibility(dock.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void showPage(int target, boolean forward) {
        if (target < 0 || target >= store.pages.size() || target == page) return;
        float w = homeGrid.getWidth();
        homeGrid.animate().translationX(forward ? -w * 0.25f : w * 0.25f).alpha(0f).setDuration(110)
                .withEndAction(() -> {
                    page = target;
                    refreshHome();
                    homeGrid.setTranslationX(forward ? w * 0.25f : -w * 0.25f);
                    homeGrid.animate().translationX(0).alpha(1f).setDuration(150)
                            .setInterpolator(new DecelerateInterpolator()).start();
                }).start();
    }

    // ================================================================== drag and drop (#1, #2, #4)

    private static final class DragInfo {
        static final int FROM_HOME = 0, FROM_DOCK = 1;
        final int from, startPage, index;
        final Object item;        // model object: String key or Folder
        boolean moved;
        DragInfo(int from, int startPage, int index, Object item) {
            this.from = from; this.startPage = startPage; this.index = index; this.item = item;
        }
    }

    private GlassActionMenu actionMenu;
    private boolean previewMenu;
    private GlassActionMenu newMenu(View anchor) {
        if (actionMenu != null) actionMenu.dismiss();
        return actionMenu = new GlassActionMenu(this, anchor, previewMenu);
    }

    private Runnable edgeFlip;

    private void startDrag(View v, DragInfo info) {
        previewMenu = v.startDragAndDrop(ClipData.newPlainText("sword", ""), new View.DragShadowBuilder(v), info, 0);
        if (info.from == DragInfo.FROM_DOCK) {
            Apps.App a = apps.byKey((String) info.item);
            if (a != null) dockMenu(v, a);
        } else {
            homeMenu(v, info.item);
        }
        previewMenu = false;
    }

    private boolean onHomeDrag(View host, DragEvent e) {
        if (!(e.getLocalState() instanceof DragInfo)) return false;
        DragInfo info = (DragInfo) e.getLocalState();
        switch (e.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return true;
            case DragEvent.ACTION_DRAG_LOCATION: {
                int[] loc = new int[2];
                homeLayer.getLocationOnScreen(loc);
                float rx = e.getX() + loc[0], ry = e.getY() + loc[1];
                if (!info.moved && Math.hypot(rx - downRawX, ry - downRawY) > dp(24)) {
                    info.moved = true;
                    if (actionMenu != null) actionMenu.dismiss();
                }
                int edge = dp(28);
                boolean left = e.getX() < edge, right = e.getX() > homeLayer.getWidth() - edge;
                if ((left || right) && edgeFlip == null && info.moved) {
                    boolean next = right != (homeLayer.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
                    edgeFlip = () -> {
                        edgeFlip = null;
                        int target = page + (next ? 1 : -1);
                        if (next && target == store.pages.size() && store.pages.size() < HomeStore.MAX_PAGES
                                && !store.pages.get(page).isEmpty()) {
                            store.pages.add(new ArrayList<>());   // drag past the last page = new page
                        }
                        showPage(target, next);
                    };
                    main.postDelayed(edgeFlip, 550);
                } else if (!left && !right && edgeFlip != null) {
                    main.removeCallbacks(edgeFlip);
                    edgeFlip = null;
                }
                return true;
            }
            case DragEvent.ACTION_DROP:
                if (info.moved) handleDrop(info, e.getX(), e.getY());
                return true;
            case DragEvent.ACTION_DRAG_ENDED:
                if (edgeFlip != null) { main.removeCallbacks(edgeFlip); edgeFlip = null; }
                if (!info.moved && actionMenu != null) actionMenu.activate();
                if (info.moved) commit();
                return true;
        }
        return true;
    }

    private void handleDrop(DragInfo info, float x, float y) {
        Rect dockRect = new Rect(), gridRect = new Rect();
        dock.getDrawingRect(dockRect);
        ((ViewGroup) homeLayer).offsetDescendantRectToMyCoords(dock, dockRect);
        homeGrid.getDrawingRect(gridRect);
        ((ViewGroup) homeLayer).offsetDescendantRectToMyCoords(homeGrid, gridRect);
        List<Object> target = store.pages.get(page);

        if (dock.getVisibility() == View.VISIBLE && dockRect.contains((int) x, (int) y)) {
            if (!(info.item instanceof String)) { toast(getString(R.string.t_dock_apps_only)); return; }
            String key = (String) info.item;
            if (info.from == DragInfo.FROM_DOCK) {                         // reorder dock
                int to = dockIndexAt(x - dockRect.left);
                store.dock.remove(key);
                store.dock.add(Math.min(Math.max(0, to), store.dock.size()), key);
            } else if (!store.dock.contains(key)) {
                if (store.dock.size() >= HomeStore.MAX_DOCK) { toast(getString(R.string.t_dock_full)); return; }
                store.removeKeyEverywhere(key);                            // home -> dock moves it
                store.dock.add(Math.min(dockIndexAt(x - dockRect.left), store.dock.size()), key);
            }
            return;
        }

        if (y < gridRect.top) return;                                      // dropped on the clock area
        int pos = homeGrid.pointToPosition((int) (x - gridRect.left), (int) (y - gridRect.top));
        Object over = pos >= 0 && pos < target.size() ? target.get(pos) : null;

        if (info.from == DragInfo.FROM_HOME && info.startPage == page && pos == info.index) return;

        if (info.item instanceof String && over instanceof String && !over.equals(info.item)) {
            // #4 drop an app on an app -> new folder at that spot
            HomeStore.Folder f = new HomeStore.Folder(getString(R.string.folder_default_name));
            f.keys.add((String) over);
            f.keys.add((String) info.item);
            int at = target.indexOf(over);
            target.set(at, f);
            if (info.from == DragInfo.FROM_DOCK) store.dock.remove(info.item);
            else store.pages.get(info.startPage).remove(info.item);
            return;
        }
        if (info.item instanceof String && over instanceof HomeStore.Folder) {
            HomeStore.Folder f = (HomeStore.Folder) over;
            if (info.from == DragInfo.FROM_DOCK) store.dock.remove(info.item);
            else store.pages.get(info.startPage).remove(info.item);
            if (!f.keys.contains(info.item)) f.keys.add((String) info.item);
            return;
        }
        // Move / reorder.
        if (info.from == DragInfo.FROM_DOCK) {
            if (store.onHome((String) info.item)) { store.dock.remove(info.item); return; }
            if (target.size() >= perPage()) { toast(getString(R.string.t_home_full)); return; }
            store.dock.remove(info.item);
        } else {
            if (info.startPage != page && target.size() >= perPage()) { toast(getString(R.string.t_home_full)); return; }
            store.pages.get(info.startPage).remove(info.item);
        }
        int insert = pos < 0 ? target.size() : Math.min(pos, target.size());
        target.add(insert, info.item);
    }

    private int dockIndexAt(float x) {
        int n = Math.max(1, dock.getChildCount());
        int idx = (int) (x / (dock.getWidth() / (float) n));
        if (dock.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) idx = n - 1 - idx;
        return Math.max(0, Math.min(idx, store.dock.size()));
    }

    // ================================================================== widgets (#10)

    private void renderWidgets() {
        widgetsBox.removeAllViews();
        for (Integer id : new ArrayList<>(store.widgets)) {
            AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(id);
            if (info == null) { store.widgets.remove(id); continue; }
            AppWidgetHostView v = widgetHost.createView(getApplicationContext(), id, info);
            int h = Math.max(dp(72), Math.min(info.minHeight, dp(220)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h);
            lp.bottomMargin = dp(8);
            v.setLayoutParams(lp);
            widgetsBox.addView(v);
        }
        widgetsBox.setVisibility(page == 0 && widgetsBox.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void pickWidget() {
        if (store.widgets.size() >= MAX_WIDGETS) { toast(getString(R.string.t_widgets_full)); return; }
        List<AppWidgetProviderInfo> providers = new ArrayList<>(
                widgetManager.getInstalledProvidersForProfile(Process.myUserHandle()));
        Collections.sort(providers, (a, b) -> a.loadLabel(getPackageManager()).compareToIgnoreCase(b.loadLabel(getPackageManager())));
        String[] labels = new String[providers.size()];
        for (int i = 0; i < providers.size(); i++) {
            AppWidgetProviderInfo p = providers.get(i);
            String app = "";
            try { app = getPackageManager().getApplicationLabel(getPackageManager()
                    .getApplicationInfo(p.provider.getPackageName(), 0)).toString(); } catch (Exception ignored) { }
            labels[i] = p.loadLabel(getPackageManager()) + "  ·  " + app;
        }
        dialog().setTitle(R.string.m_add_widget).setItems(labels, (d, which) -> {
            AppWidgetProviderInfo info = providers.get(which);
            int id = widgetHost.allocateAppWidgetId();
            if (widgetManager.bindAppWidgetIdIfAllowed(id, info.getProfile(), info.provider, null)) {
                configureOrAdd(id, info);
            } else {
                pendingWidgetId = id; pendingWidgetInfo = info;
                Intent i = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.getProfile());
                startActivityForResult(i, REQ_BIND);
            }
        }).show();
    }

    private void configureOrAdd(int id, AppWidgetProviderInfo info) {
        if (info.configure != null) {
            pendingWidgetId = id;
            try { widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null); }
            catch (RuntimeException e) { widgetHost.deleteAppWidgetId(id); toast(getString(R.string.t_widget_failed)); }
            return;
        }
        addWidget(id);
    }

    private void addWidget(int id) {
        store.widgets.add(id);
        store.save();
        if (page != 0) { page = 0; }
        renderWidgets();
        refreshHome();
    }

    private void removeWidgetDialog() {
        List<Integer> ids = new ArrayList<>(store.widgets);
        if (ids.isEmpty()) return;
        String[] labels = new String[ids.size()];
        for (int i = 0; i < ids.size(); i++) {
            AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(ids.get(i));
            labels[i] = info == null ? "?" : info.loadLabel(getPackageManager());
        }
        dialog().setTitle(R.string.m_remove_widget).setItems(labels, (d, which) -> {
            int id = ids.get(which);
            store.widgets.remove(Integer.valueOf(id));
            widgetHost.deleteAppWidgetId(id);
            store.save();
            renderWidgets();
            refreshHome();
        }).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_BIND) {
            if (res == RESULT_OK && pendingWidgetInfo != null) {
                AppWidgetProviderInfo info = pendingWidgetInfo;
                pendingWidgetInfo = null;
                configureOrAdd(pendingWidgetId, info);
            } else if (pendingWidgetId != -1) {
                widgetHost.deleteAppWidgetId(pendingWidgetId);
                pendingWidgetId = -1; pendingWidgetInfo = null;
            }
        } else if (req == REQ_CONFIG) {
            if (res == RESULT_OK) addWidget(pendingWidgetId);
            else widgetHost.deleteAppWidgetId(pendingWidgetId);
            pendingWidgetId = -1;
        }
    }

    // ================================================================== drawer: categories (#14)

    /** The library groups visible apps using the same categories as drawer search. */
    private void showLibrary() {
        if (libraryView == null) {
            libraryView = buildLibrary();
            ((ViewGroup) findViewById(R.id.root)).addView(libraryView, -1, -1);
            libraryView.requestApplyInsets();
        }
        libraryOpen = true;
        ((android.widget.ScrollView) libraryView).scrollTo(0, 0);
        libraryView.setVisibility(View.VISIBLE);
        homeLayer.setVisibility(View.INVISIBLE);
        GlassDrawable.invalidateAll(libraryView);
    }

    private void hideLibrary() {
        if (!libraryOpen) return;
        libraryOpen = false;
        libraryView.setVisibility(View.INVISIBLE);
        homeLayer.setVisibility(View.VISIBLE);
    }

    /** Drop the cached library after the app list changed. */
    private void discardLibrary() {
        if (libraryView == null) return;
        boolean reopen = libraryOpen;
        hideLibrary();
        ((ViewGroup) findViewById(R.id.root)).removeView(libraryView);
        libraryView = null;
        if (reopen) showLibrary();
    }

    private View buildLibrary() {
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.setBackgroundResource(R.drawable.drawer_bg);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(16), dp(20), dp(16), dp(20));
        scroll.addView(column);
        TextView heading = new TextView(this, null, 0, R.style.Sword_Text_Primary);
        heading.setText(R.string.app_library);
        heading.setTextSize(32);
        column.addView(heading);
        android.widget.Button searchButton = new android.widget.Button(this);
        searchButton.setText(R.string.search_hint);
        searchButton.setAllCaps(false);
        GlassDrawable.apply(searchButton, 24);
        searchButton.setTextColor(heading.getCurrentTextColor());
        searchButton.setOnClickListener(v -> { hideLibrary(); perform(Prefs.ACTION_SEARCH); });
        column.addView(searchButton);
        Map<Integer,List<Apps.App>> groups = new LinkedHashMap<>();
        for (Apps.App a : apps.visible())
            groups.computeIfAbsent(bucket(a.category), key -> new ArrayList<>()).add(a);
        LinearLayout row = null;
        int index = 0;
        for (Map.Entry<Integer,List<Apps.App>> group : groups.entrySet()) {
            if (index++ % 2 == 0) {
                row = new LinearLayout(this);
                row.setWeightSum(2);
                column.addView(row);
            }
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(116), 1);
            lp.setMargins(dp(3), dp(5), dp(3), dp(5));
            row.addView(card, lp);
            GlassDrawable.apply(card, 22);
            LinearLayout icons = new LinearLayout(this);
            icons.setGravity(Gravity.CENTER);
            card.addView(icons);
            List<Apps.App> items = group.getValue();
            for (int i = 0; i < Math.min(3, items.size()); i++) {
                android.widget.ImageView icon = new android.widget.ImageView(this);
                icons.addView(icon, dp(32), dp(32));
                apps.bindIcon(items.get(i), icon);
            }
            int category = group.getKey();
            TextView title = new TextView(this, null, 0, R.style.Sword_Text_Primary);
            title.setPadding(0, dp(9), 0, 0);
            title.setText(catName(category));
            card.addView(title);
            card.setContentDescription(catName(category));
            card.setFocusable(true);
            card.setOnClickListener(v -> {
                hideLibrary();
                catFilter = category;
                styleChips();
                refreshAllApps();
                openDrawer();
            });
        }
        return scroll;
    }

    private void buildCategories() {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        for (Apps.App a : apps.visible()) {
            int c = bucket(a.category);
            Integer n = counts.get(c);
            counts.put(c, n == null ? 1 : n + 1);
        }
        int[] order = {ApplicationInfo.CATEGORY_GAME, ApplicationInfo.CATEGORY_SOCIAL, CAT_MEDIA,
                ApplicationInfo.CATEGORY_PRODUCTIVITY, ApplicationInfo.CATEGORY_NEWS, ApplicationInfo.CATEGORY_MAPS, CAT_OTHER};
        categories.removeAllViews();
        addChip(CAT_ALL, getString(R.string.cat_all));
        for (int c : order) if (counts.containsKey(c)) addChip(c, catName(c));
        if (catFilter != CAT_ALL && !counts.containsKey(catFilter)) catFilter = CAT_ALL;
        styleChips();
    }

    private static int bucket(int category) {
        switch (category) {
            case ApplicationInfo.CATEGORY_GAME: case ApplicationInfo.CATEGORY_SOCIAL:
            case ApplicationInfo.CATEGORY_PRODUCTIVITY: case ApplicationInfo.CATEGORY_NEWS:
            case ApplicationInfo.CATEGORY_MAPS:
                return category;
            case ApplicationInfo.CATEGORY_AUDIO: case ApplicationInfo.CATEGORY_VIDEO:
            case ApplicationInfo.CATEGORY_IMAGE:
                return CAT_MEDIA;
            default:
                return CAT_OTHER;
        }
    }

    private String catName(int c) {
        switch (c) {
            case ApplicationInfo.CATEGORY_GAME: return getString(R.string.cat_games);
            case ApplicationInfo.CATEGORY_SOCIAL: return getString(R.string.cat_social);
            case CAT_MEDIA: return getString(R.string.cat_media);
            case ApplicationInfo.CATEGORY_PRODUCTIVITY: return getString(R.string.cat_productivity);
            case ApplicationInfo.CATEGORY_NEWS: return getString(R.string.cat_news);
            case ApplicationInfo.CATEGORY_MAPS: return getString(R.string.cat_maps);
            default: return getString(R.string.cat_other);
        }
    }

    private void addChip(int cat, String label) {
        TextView chip = new TextView(this, null, 0, R.style.Sword_Text_Primary);
        chip.setText(label);
        chip.setTag(cat);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(14), 0, dp(14), 0);
        GlassDrawable.apply(chip, 17);
        Springs.press(chip);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.setMarginEnd(dp(6));
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> { catFilter = cat; styleChips(); refreshAllApps(); });
        categories.addView(chip);
    }

    private void styleChips() {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(R.attr.swordText, tv, true);
        for (int i = 0; i < categories.getChildCount(); i++) {
            TextView t = (TextView) categories.getChildAt(i);
            boolean sel = ((Integer) t.getTag()) == catFilter;
            t.setAlpha(sel ? 1f : 0.75f);
            t.setTextColor(sel ? prefs.accent() : tv.data);
        }
    }

    // ================================================================== drawer: list + universal search (#17)

    private void refreshAllApps() {
        String q = search.getText().toString().trim();
        String lq = q.toLowerCase(Locale.ROOT);
        List<Apps.App> prefix = new ArrayList<>(), contains = new ArrayList<>();
        for (Apps.App a : apps.visible()) {
            if (catFilter != CAT_ALL && bucket(a.category) != catFilter) continue;
            if (lq.isEmpty() || a.search.startsWith(lq)) prefix.add(a);
            else if (a.search.contains(lq)) contains.add(a);
        }
        prefix.addAll(contains);
        allAdapter.set(prefix);
        int listVis = prefix.isEmpty() && !lq.isEmpty() ? View.GONE : View.VISIBLE;
        allGrid.setVisibility(listVis);
        findViewById(R.id.all_title).setVisibility(listVis);
        usageSections.setVisibility(!prefs.fastDrawer() && lq.isEmpty() && catFilter == CAT_ALL ? View.VISIBLE : View.GONE);
        renderResults(q);
    }

    private void renderResults(String q) {
        final int token = ++searchToken;
        List<Search.Result> rs = new ArrayList<>();
        boolean searchContacts = q.length() >= 2 && Search.hasContacts(this);
        if (!q.isEmpty()) {
            String calc = Search.calculate(q);
            if (calc != null) rs.add(new Search.Result(Search.KIND_CALC, "= " + calc, getString(R.string.r_calc_copy), null));
            rs.addAll(Search.settings(q));
            if (q.length() >= 2 && !searchContacts)
                rs.add(new Search.Result(Search.KIND_CONTACTS_PERMISSION, getString(R.string.r_contacts_allow), "", null));
        }
        showResults(rs);
        if (searchContacts) {
            worker.execute(() -> {
                if (token != searchToken) return;
                List<Search.Result> cs = Search.contacts(this, q);
                main.post(() -> {
                    if (token != searchToken || cs.isEmpty()) return;
                    List<Search.Result> all = new ArrayList<>(rs);
                    all.addAll(cs);
                    showResults(all);
                });
            });
        }
    }

    private void showResults(List<Search.Result> rs) {
        results.removeAllViews();
        LayoutInflater inf = getLayoutInflater();
        for (Search.Result r : rs) {
            View v = inf.inflate(R.layout.item_result, results, false);
            ((TextView) v.findViewById(R.id.r_icon)).setText(
                    r.kind == Search.KIND_CALC ? "=" : r.kind == Search.KIND_SETTING ? "⚙" : "👤");
            ((TextView) v.findViewById(R.id.r_title)).setText(r.title);
            TextView sub = v.findViewById(R.id.r_sub);
            sub.setText(r.subtitle);
            sub.setVisibility(r.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            v.setOnClickListener(x -> onResult(r));
            results.addView(v);
        }
        results.setVisibility(rs.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void onResult(Search.Result r) {
        switch (r.kind) {
            case Search.KIND_CALC:
                ClipboardManager cb = getSystemService(ClipboardManager.class);
                if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("result", r.title.substring(2)));
                toast(getString(R.string.t_copied));
                break;
            case Search.KIND_CONTACTS_PERMISSION:
                requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_CONTACTS);
                break;
            default:
                try {
                    startActivity(new Intent(r.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    main.postDelayed(this::closeDrawer, 300);
                } catch (RuntimeException e) {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                }
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_CONTACTS) refreshAllApps();
    }

    // ================================================================== drawer: Recent / Most used

    private boolean hasUsageAccess() {
        AppOpsManager ops = getSystemService(AppOpsManager.class);
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    private void refreshRecent() {
        if (prefs.fastDrawer()) { usageSections.setVisibility(View.GONE); return; }
        final boolean usage = hasUsageAccess();
        recentEnable.setVisibility(usage ? View.GONE : View.VISIBLE);
        worker.execute(() -> {
            Set<String> pkgs = new LinkedHashSet<>();
            UsageStatsManager usm = getSystemService(UsageStatsManager.class);
            long now = System.currentTimeMillis();
            if (usage) {
                List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - 3L * 24 * 3600 * 1000, now);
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
                if (recent.size() == ROW_COUNT) break;
            }
            List<Apps.App> most = new ArrayList<>();
            if (usage) {
                Map<String, UsageStats> agg = usm.queryAndAggregateUsageStats(now - 7L * 24 * 3600 * 1000, now);
                List<UsageStats> byTime = new ArrayList<>(agg.values());
                byTime.sort((x, y) -> Long.compare(y.getTotalTimeInForeground(), x.getTotalTimeInForeground()));
                for (UsageStats s : byTime) {
                    Apps.App a = apps.byPackage(s.getPackageName());
                    if (a == null || a.hidden || isHomeApp(a.pkg) || recent.contains(a)) continue;
                    most.add(a);
                    if (most.size() == ROW_COUNT) break;
                }
            }
            main.post(() -> {
                showRow(recentRow, recent);
                showRow(mostRow, most);
                mostTitle.setVisibility(most.isEmpty() ? View.GONE : View.VISIBLE);
            });
        });
    }

    private boolean isHomeApp(String pkg) {
        return pkg.equals(resolvePkg(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)))
                || pkg.equals(getPackageName());
    }

    private void showRow(LinearLayout row, List<Apps.App> list) {
        StringBuilder sig = new StringBuilder("r");
        for (Apps.App a : list) sig.append(System.identityHashCode(a)).append(':').append(Badges.count(a.pkg)).append(',');
        if (sig.toString().equals(row.getTag())) return;
        row.setTag(sig.toString());
        row.removeAllViews();
        LayoutInflater inf = getLayoutInflater();
        for (Apps.App a : list) {
            View v = inf.inflate(R.layout.item_app, row, false);
            v.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TileAdapter.bind(v, a, apps, iconPx);
            Springs.press(v);
            v.setOnClickListener(x -> launch(a));
            v.setOnLongClickListener(x -> { drawerMenu(x, a); return true; });
            row.addView(v);
        }
        for (int i = list.size(); i < ROW_COUNT; i++) {
            View spacer = new View(this);
            spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
            row.addView(spacer);
        }
        row.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ================================================================== drawer open/close

    private void openDrawer() {
        if (drawerOpen) return;
        drawerOpen = true;
        drawer.setVisibility(View.VISIBLE);
        drawer.setTranslationY(homeLayer.getHeight() * 0.35f);
        drawer.setAlpha(0f);
        drawer.animate().translationY(0).alpha(1f).setDuration(prefs.fastDrawer() ? 0 : 200)
                .setInterpolator(new DecelerateInterpolator()).withLayer()
                .withEndAction(() -> {
                    homeLayer.setVisibility(View.INVISIBLE);
                    if (LiquidGlass.backdrop() != null) GlassDrawable.invalidateAll(drawer);
                    refreshRecent();
                }).start();
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        hideKeyboard();
        if (search.length() > 0) search.setText("");
        if (catFilter != CAT_ALL) { catFilter = CAT_ALL; styleChips(); refreshAllApps(); }
        homeLayer.setVisibility(View.VISIBLE);
        drawer.animate().translationY(homeLayer.getHeight() * 0.35f).alpha(0f).setDuration(prefs.fastDrawer() ? 0 : 160)
                .setInterpolator(new DecelerateInterpolator()).withLayer()
                .withEndAction(() -> {
                    drawer.setVisibility(View.INVISIBLE);
                    allGrid.setSelection(0);
                    if (LiquidGlass.backdrop() != null) GlassDrawable.invalidateAll(homeLayer);
                }).start();
    }

    // ================================================================== menus (+ app shortcuts #21)

    private List<ShortcutInfo> shortcutsFor(Apps.App a) {
        LauncherApps la = apps.launcherApps();
        try {
            if (!la.hasShortcutHostPermission()) return Collections.emptyList();
            LauncherApps.ShortcutQuery q = new LauncherApps.ShortcutQuery().setPackage(a.pkg)
                    .setActivity(a.info.getComponentName())
                    .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                            | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                            | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
            List<ShortcutInfo> list = la.getShortcuts(q, a.info.getUser());
            if (list == null) return Collections.emptyList();
            List<ShortcutInfo> out = new ArrayList<>(list);
            out.sort((x, y) -> Integer.compare(x.getRank(), y.getRank()));
            return out.size() > 4 ? new ArrayList<>(out.subList(0, 4)) : out;
        } catch (RuntimeException e) {
            return Collections.emptyList();
        }
    }

    /** Adds shortcut entries (ids 100+) to a menu; returns the list for the click handler. */
    private List<ShortcutInfo> addShortcuts(Menu menu, Apps.App a) {
        if (!prefs.actionEnabled(R.string.app_shortcuts)) return Collections.emptyList();
        List<ShortcutInfo> sc = shortcutsFor(a);
        for (int i = 0; i < sc.size(); i++) {
            CharSequence label = sc.get(i).getShortLabel();
            menu.add(1, 100 + i, i, "↗ " + (label == null ? "" : label));
        }
        return sc;
    }

    private boolean runShortcut(List<ShortcutInfo> sc, int id) {
        if (id < 100 || id - 100 >= sc.size()) return false;
        try {
            apps.launcherApps().startShortcut(sc.get(id - 100), null, null);
            if (drawerOpen) main.postDelayed(this::closeDrawer, 300);
        } catch (RuntimeException e) { toast(getString(R.string.t_shortcut_failed)); }
        return true;
    }

    private void drawerMenu(View anchor, Apps.App a) {
        GlassActionMenu m = newMenu(anchor);
        List<ShortcutInfo> sc = addShortcuts(m.getMenu(), a);
        if (!store.onHome(a.key)) m.getMenu().add(2, 1, 10, R.string.m_add_home);
        if (!store.dock.contains(a.key)) m.getMenu().add(2, 2, 11, R.string.m_add_dock);
        m.getMenu().add(2, 3, 12, R.string.m_add_folder);
        if (prefs.actionEnabled(R.string.m_rename)) m.getMenu().add(2, 10, 13, R.string.m_rename);
        if (prefs.actionEnabled(R.string.m_hide)) m.getMenu().add(2, 11, 14, R.string.m_hide);
        m.getMenu().add(2, 9, 15, R.string.m_app_info);
        if (prefs.actionEnabled(R.string.m_uninstall)) m.getMenu().add(2, 12, 16, R.string.m_uninstall);
        m.setOnMenuItemClickListener(item -> {
            if (runShortcut(sc, item.getItemId())) return true;
            switch (item.getItemId()) {
                case 1: addToHome(a.key); break;
                case 2: addToDock(a.key); break;
                case 3: chooseFolder(a.key); break;
                case 9: appInfo(a); break;
                case 12: uninstallApp(a); break;
                case 10: renameApp(a); break;
                case 11: prefs.setHidden(a.key, true); seenGen = prefs.generation();
                         toast(getString(R.string.t_hidden, a.label)); reload(); break;
            }
            return true;
        });
        m.show();
    }

    private void homeMenu(View anchor, Object item) {
        GlassActionMenu m = newMenu(anchor);
        if (item instanceof HomeStore.Folder) {
            HomeStore.Folder f = (HomeStore.Folder) item;
            m.getMenu().add(0, 7, 0, R.string.m_rename_folder);
            m.getMenu().add(0, 12, 1, R.string.m_folder_colour);
            m.getMenu().add(0, 8, 2, R.string.m_ungroup);
            m.setOnMenuItemClickListener(mi -> {
                switch (mi.getItemId()) {
                    case 7: renameFolder(f); break;
                    case 8: ungroup(f); break;
                    case 12: folderColour(f); break;
                }
                return true;
            });
        } else {
            Apps.App a = apps.byKey((String) item);
            if (a == null) return;
            List<ShortcutInfo> sc = addShortcuts(m.getMenu(), a);
            m.getMenu().add(2, 3, 10, R.string.m_add_folder);
            if (!store.dock.contains(a.key)) m.getMenu().add(2, 2, 11, R.string.m_add_dock);
            m.getMenu().add(2, 4, 12, R.string.m_remove_home);
            if (prefs.actionEnabled(R.string.m_rename)) m.getMenu().add(2, 10, 13, R.string.m_rename);
            m.getMenu().add(2, 9, 14, R.string.m_app_info);
            if (prefs.actionEnabled(R.string.m_uninstall)) m.getMenu().add(2, 12, 15, R.string.m_uninstall);
            m.setOnMenuItemClickListener(mi -> {
                if (runShortcut(sc, mi.getItemId())) return true;
                switch (mi.getItemId()) {
                    case 2: addToDock(a.key); break;
                    case 3: chooseFolder(a.key); break;
                    case 4: for (List<Object> pg : store.pages) pg.remove(a.key); commit(); break;
                    case 9: appInfo(a); break;
                    case 12: uninstallApp(a); break;
                    case 10: renameApp(a); break;
                }
                return true;
            });
        }
        m.show();
    }

    private void dockMenu(View anchor, Apps.App a) {
        GlassActionMenu m = newMenu(anchor);
        List<ShortcutInfo> sc = addShortcuts(m.getMenu(), a);
        m.getMenu().add(2, 4, 10, R.string.m_remove_dock);
        m.getMenu().add(2, 9, 11, R.string.m_app_info);
        if (prefs.actionEnabled(R.string.m_uninstall)) m.getMenu().add(2, 12, 12, R.string.m_uninstall);
        m.setOnMenuItemClickListener(mi -> {
            if (runShortcut(sc, mi.getItemId())) return true;
            if (mi.getItemId() == 4) { store.dock.remove(a.key); commit(); }
            else if (mi.getItemId() == 9) appInfo(a);
            else if (mi.getItemId() == 12) uninstallApp(a);
            return true;
        });
        m.show();
    }

    /** Long-press on empty home space. */
    private void emptyHomeMenu() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(getString(R.string.m_add_widget)); actions.add(this::pickWidget);
        if (!store.widgets.isEmpty()) { labels.add(getString(R.string.m_remove_widget)); actions.add(this::removeWidgetDialog); }
        if (store.pages.size() < HomeStore.MAX_PAGES) {
            labels.add(getString(R.string.m_add_page));
            actions.add(() -> { store.pages.add(new ArrayList<>()); store.save(); renderDots(); showPage(store.pages.size() - 1, true); });
        }
        labels.add(getString(R.string.m_wallpaper));
        actions.add(() -> startActivity(new Intent(this, SettingsActivity.class)
                .putExtra(SettingsActivity.EXTRA_PICK_WALLPAPER, true)));
        labels.add(getString(R.string.m_sword_settings)); actions.add(this::openSettings);
        dialog().setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run()).show();
    }

    // ================================================================== edits

    private void commit() { store.save(); refreshHome(); }

    private void addToHome(String key) {
        if (store.onHome(key)) return;
        int p = store.addToFirstFree(key, perPage(), page);
        if (p < 0) { toast(getString(R.string.t_home_full)); return; }
        commit();
        toast(getString(R.string.t_added_home));
    }

    private void addToDock(String key) {
        if (store.dock.size() >= HomeStore.MAX_DOCK) { toast(getString(R.string.t_dock_full)); return; }
        store.dock.add(key);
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
                int[] at = store.locate(key);
                if (at != null) store.pages.get(at[0]).set(at[1], f);
                else if (store.addToFirstFree(f, perPage(), page) < 0) { toast(getString(R.string.t_home_full)); return; }
                putInFolder(f, key);
            });
        }).show();
    }

    private void putInFolder(HomeStore.Folder f, String key) {
        for (List<Object> pg : store.pages) pg.remove(key);
        for (HomeStore.Folder other : store.folders()) if (other != f) other.keys.remove(key);
        if (!f.keys.contains(key)) f.keys.add(key);
        commit();
    }

    private void renameFolder(HomeStore.Folder f) {
        askName(f.name, name -> { f.name = name; commit(); });
    }

    private void folderColour(HomeStore.Folder f) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(8), dp(16), dp(8), dp(8));
        AlertDialog d = dialog().setTitle(R.string.m_folder_colour).setView(row).create();
        int[] colours = new int[Prefs.ACCENTS.length + 1];
        System.arraycopy(Prefs.ACCENTS, 0, colours, 1, Prefs.ACCENTS.length);
        for (int c : colours) {
            View s = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(c == 0 ? 0x66FFFFFF : c);
            g.setStroke(dp(1), 0x99FFFFFF);
            s.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(32));
            lp.setMargins(dp(5), 0, dp(5), 0);
            s.setLayoutParams(lp);
            s.setOnClickListener(v -> { f.color = c; commit(); d.dismiss(); });
            row.addView(s);
        }
        d.show();
    }

    private void ungroup(HomeStore.Folder f) {
        int[] at = store.locate(f);
        if (at == null) return;
        List<Object> pg = store.pages.get(at[0]);
        pg.remove(at[1]);
        int idx = at[1];
        for (String k : f.keys) {
            if (store.onHome(k)) continue;
            if (pg.size() < perPage()) pg.add(Math.min(idx++, pg.size()), k);
            else store.addToFirstFree(k, perPage(), at[0]);
        }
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
                    cb.onName(name.isEmpty() ? getString(R.string.folder_default_name) : name);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        Window w = d.getWindow();
        if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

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

    // ================================================================== folder view

    private void showFolder(HomeStore.Folder f, Rect source) {
        dismissFolder();
        View content = getLayoutInflater().inflate(R.layout.folder_view, null);
        ((TextView) content.findViewById(R.id.folder_title)).setText(f.name);
        content.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                content.getBackground(), new GlassDrawable(content, dp(28))
        }));
        GridView grid = content.findViewById(R.id.folder_grid);
        grid.setNumColumns(Math.min(4, prefs.columns()));
        TileAdapter adapter = new TileAdapter(getLayoutInflater(), apps, iconPx);
        List<Apps.App> members = new ArrayList<>();
        for (String k : f.keys) { Apps.App a = apps.byKey(k); if (a != null) members.add(a); }
        adapter.set(members);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> { dismissFolder(); launch(members.get(pos)); });
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            Apps.App a = members.get(pos);
            GlassActionMenu m = newMenu(v);
            List<ShortcutInfo> sc = addShortcuts(m.getMenu(), a);
            m.getMenu().add(2, 1, 10, R.string.m_remove_folder);
            m.getMenu().add(2, 9, 11, R.string.m_app_info);
            if (prefs.actionEnabled(R.string.m_uninstall)) m.getMenu().add(2, 12, 12, R.string.m_uninstall);
            m.setOnMenuItemClickListener(mi -> {
                if (runShortcut(sc, mi.getItemId())) { dismissFolder(); return true; }
                if (mi.getItemId() == 1) {
                    f.keys.remove(a.key);
                    int[] at = store.locate(f);
                    if (f.keys.isEmpty() && at != null) store.pages.get(at[0]).remove(at[1]);
                    store.addToFirstFree(a.key, perPage(), page);
                    commit();
                    if (f.keys.isEmpty()) dismissFolder(); else showFolder(f, source);
                } else if (mi.getItemId() == 12) uninstallApp(a);
                else appInfo(a);
                return true;
            });
            m.show();
            return true;
        });

        FolderDialog d = new FolderDialog(this, content, source);
        d.setOnDismissListener(x -> { if (openFolder == d) openFolder = null; });
        openFolder = d;
        d.show();
    }

    private void dismissFolder() {
        if (openFolder != null) { Dialog d = openFolder; openFolder = null; d.dismiss(); }
    }

    // ================================================================== actions + gestures (#13)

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

    private void perform(int action) {
        switch (action) {
            case Prefs.ACTION_FLASHLIGHT: toggleTorch(); break;
            case Prefs.ACTION_CAMERA:
                try { startActivity(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)); }
                catch (RuntimeException e) { toast(getString(R.string.t_widget_failed)); }
                break;
            case Prefs.ACTION_SEARCH:
                openDrawer();
                search.requestFocus();
                InputMethodManager imm = getSystemService(InputMethodManager.class);
                if (imm != null) main.postDelayed(() -> imm.showSoftInput(search, 0), 220);
                break;
            case Prefs.ACTION_NOTIFICATIONS: expandNotifications(); break;
            case Prefs.ACTION_QUICK_SETTINGS: expandStatusBar("expandSettingsPanel"); break;
            case Prefs.ACTION_SWORD_SETTINGS: openSettings(); break;
        }
    }

    private void toggleTorch() {
        CameraManager cm = getSystemService(CameraManager.class);
        if (cm == null) return;
        try {
            for (String id : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(flash)) { cm.setTorchMode(id, !torchOn); return; }
            }
            toast(getString(R.string.t_no_flash));
        } catch (CameraAccessException | RuntimeException e) {
            toast(getString(R.string.t_no_flash));
        }
    }

    /** Ask Android Package Installer to confirm uninstalling a user app. */
    private void uninstallApp(Apps.App a) {
        Intent intent = new Intent(Intent.ACTION_DELETE, Uri.fromParts("package", a.pkg, null));
        try {
            startActivity(intent);
        } catch (RuntimeException e) {
            toast(getString(R.string.t_cant_open, a.label));
        }
    }

    private void appInfo(Apps.App a) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.pkg, null));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    private void openSettings() { startActivity(new Intent(this, SettingsActivity.class)); }

    private void openLinux() {
        Intent terminal = getPackageManager().getLaunchIntentForPackage("com.termux");
        if (terminal == null) {
            dialog().setTitle(R.string.linux_workspace).setMessage(R.string.install_termux)
                    .setPositiveButton(R.string.get_termux, (d, w) -> startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://f-droid.org/packages/com.termux/"))))
                    .setNegativeButton(android.R.string.cancel, null).show();
            return;
        }
        String command = "pkg install git python clang make openssh && mkdir -p ~/projects && cd ~/projects";
        dialog().setTitle(R.string.linux_workspace).setMessage(getString(R.string.linux_setup, command))
                .setPositiveButton(R.string.open_terminal, (d, w) -> startActivity(terminal))
                .setNeutralButton(R.string.copy_setup, (d, w) -> {
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Linux setup", command));
                    startActivity(terminal);
                }).show();
    }

    private void expandNotifications() { expandStatusBar("expandNotificationsPanel"); }

    /** StatusBarManager (needs EXPAND_STATUS_BAR). */
    private void expandStatusBar(String method) {
        try {
            Object sbm = getSystemService("statusbar");
            Class.forName("android.app.StatusBarManager").getMethod(method).invoke(sbm);
        } catch (Exception ignored) { }
    }

    // ================================================================== helpers

    private boolean belowDock(float rawY) {
        if (rawY < 0 || dock.getVisibility() != View.VISIBLE) return false;
        int[] l = new int[2];
        dock.getLocationOnScreen(l);
        return rawY >= l[1] + dock.getHeight();
    }

    private boolean isOver(View v, float rawX, float rawY) {
        if (v.getVisibility() != View.VISIBLE) return false;
        int[] l = new int[2];
        v.getLocationOnScreen(l);
        return rawX >= l[0] && rawX < l[0] + v.getWidth() && rawY >= l[1] && rawY < l[1] + v.getHeight();
    }

    private boolean overHomeItem(float rawX, float rawY) {
        if (!isOver(homeGrid, rawX, rawY)) return false;
        int[] l = new int[2];
        homeGrid.getLocationOnScreen(l);
        return homeGrid.pointToPosition((int) (rawX - l[0]), (int) (rawY - l[1])) != GridView.INVALID_POSITION;
    }

    private void applyAccent() {
        int c = prefs.accent();
        ((TextView) findViewById(R.id.recent_title)).setTextColor(c);
        mostTitle.setTextColor(c);
        ((TextView) findViewById(R.id.all_title)).setTextColor(c);
        findViewById(R.id.grabber).getBackground().mutate().setTint(c);
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, R.style.SwordDialog);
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
