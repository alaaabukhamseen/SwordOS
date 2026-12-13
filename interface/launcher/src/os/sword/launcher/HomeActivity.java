package os.sword.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.TextView;

import java.text.Collator;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SwordOS home screen.
 *
 * Performance rules for a 2 GB, 32-bit device:
 *  - no continuous animation or timers (the clock updates on ACTION_TIME_TICK only)
 *  - app list and icons load off the main thread; icons are cached by count
 *  - no blur; the "glass" is a static drawable over the system wallpaper
 */
public final class HomeActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sword-loader");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });

    private LauncherApps launcherApps;
    private AppAdapter adapter;
    private TextView clock, date;
    private EditText search;
    private GridView grid;
    private DateFormat timeFmt;
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault());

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

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_home);
        launcherApps = getSystemService(LauncherApps.class);

        clock = findViewById(R.id.clock);
        date = findViewById(R.id.date);
        search = findViewById(R.id.search);
        grid = findViewById(R.id.grid);
        timeFmt = android.text.format.DateFormat.getTimeFormat(this);

        int iconPx = getResources().getDimensionPixelSize(R.dimen.icon_size);
        adapter = new AppAdapter(this, worker, main, iconPx);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, pos, id) -> launch(adapter.getItem(pos)));
        grid.setOnItemLongClickListener((parent, view, pos, id) -> {
            openAppInfo(adapter.getItem(pos));
            return true;
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { adapter.filter(s.toString()); }
        });
        search.setOnEditorActionListener((v, actionId, ev) -> {
            boolean enter = ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if ((actionId == EditorInfo.IME_ACTION_GO || enter) && adapter.getCount() > 0) {
                launch(adapter.getItem(0));
                return true;
            }
            return false;
        });

        launcherApps.registerCallback(pkgCallback, main);
        reload();
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(timeReceiver, f);
        updateClock();
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterReceiver(timeReceiver);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while already home: reset to a clean state.
        resetSearch();
        grid.smoothScrollToPosition(0);
    }

    @Override
    public void onBackPressed() {
        // A home screen has nowhere to go back to; just clear search.
        resetSearch();
    }

    @Override
    protected void onDestroy() {
        launcherApps.unregisterCallback(pkgCallback);
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) adapter.trimIcons();
    }

    private void updateClock() {
        Date now = new Date();
        clock.setText(timeFmt.format(now));
        date.setText(dateFmt.format(now));
    }

    private void resetSearch() {
        if (search.length() > 0) search.setText("");
        search.clearFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void reload() {
        final UserHandle me = Process.myUserHandle();
        worker.execute(() -> {
            List<LauncherActivityInfo> all = launcherApps.getActivityList(null, me);
            List<AppAdapter.App> apps = new ArrayList<>(all.size());
            for (LauncherActivityInfo info : all) {
                if (getPackageName().equals(info.getComponentName().getPackageName())) continue;
                apps.add(new AppAdapter.App(info, info.getLabel().toString()));
            }
            Collator c = Collator.getInstance();
            Collections.sort(apps, (a, b) -> c.compare(a.label, b.label));
            main.post(() -> adapter.setApps(apps, search.getText().toString()));
        });
    }

    private void launch(AppAdapter.App app) {
        try {
            launcherApps.startMainActivity(app.info.getComponentName(), app.info.getUser(), null, null);
            resetSearch();
        } catch (RuntimeException e) {
            reload(); // app vanished or is disabled
        }
    }

    private void openAppInfo(AppAdapter.App app) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", app.info.getComponentName().getPackageName(), null));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }
}
