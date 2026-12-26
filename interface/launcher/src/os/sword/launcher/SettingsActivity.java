package os.sword.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** SwordOS launcher settings. Plain views built in code: no preference library. */
public final class SettingsActivity extends Activity {

    static final String EXTRA_PICK_WALLPAPER = "pick_wallpaper";
    private static final int REQ_EXPORT = 1, REQ_IMPORT = 2, REQ_WALLPAPER = 3;

    private Prefs prefs;
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        list.setPadding(p, p, p, p * 2);
        scroll.addView(list);
        setContentView(scroll);
        if (state == null && getIntent().getBooleanExtra(EXTRA_PICK_WALLPAPER, false)) pickWallpaper();
    }

    private void pickWallpaper() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        startActivityForResult(i, REQ_WALLPAPER);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build(); // reflects permission changes made in system Settings
    }

    private void build() {
        list.removeAllViews();
        TextView title = text(getString(R.string.settings_name), 26, R.color.settings_text);
        title.setPadding(dp(4), dp(8), 0, dp(12));
        list.addView(title);

        section(R.string.performance);
        row(R.string.fast_drawer, getString(prefs.fastDrawer() ? R.string.fast_on : R.string.fast_off), v -> {
            prefs.setFastDrawer(!prefs.fastDrawer());
            build();
        });
        row(R.string.quick_actions, null, v -> {
            int[] options = Prefs.OPTIONAL_ACTIONS;
            String[] names = new String[options.length];
            boolean[] enabled = new boolean[options.length];
            for (int i = 0; i < options.length; i++) {
                names[i] = getString(options[i]);
                enabled[i] = prefs.actionEnabled(options[i]);
            }
            new AlertDialog.Builder(this, R.style.SwordDialog).setTitle(R.string.quick_actions)
                    .setMultiChoiceItems(names, enabled, (dialog, i, checked) ->
                            prefs.setActionEnabled(options[i], checked))
                    .setPositiveButton(android.R.string.ok, null).show();
        });
        row(R.string.recents_swipe, getString(R.string.recents_swipe_setup),
                v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        section(R.string.s_appearance);
        boolean glass = LiquidGlass.backdrop() != null;
        row(R.string.s_liquid, getString(glass ? R.string.s_liquid_on : R.string.s_liquid_off), v -> pickWallpaper());
        String[] themes = {getString(R.string.s_theme_auto), getString(R.string.s_theme_dark), getString(R.string.s_theme_light), getString(R.string.s_theme_clear)};
        row(R.string.s_theme, themes[prefs.theme()], v -> choose(R.string.s_theme, themes, prefs.theme(), i -> prefs.setTheme(i)));
        row(R.string.s_accent, null, v -> chooseAccent()).addView(swatch(prefs.accent()));
        String[] cols = {"4", "5"};
        row(R.string.s_columns, String.valueOf(prefs.columns()), v -> choose(R.string.s_columns, cols, prefs.columns() - 4, i -> prefs.setColumns(i + 4)));
        String[] sizes = {getString(R.string.s_small), getString(R.string.s_medium), getString(R.string.s_large)};
        row(R.string.s_icon_size, sizes[prefs.iconSize()], v -> choose(R.string.s_icon_size, sizes, prefs.iconSize(), i -> prefs.setIconSize(i)));
        java.util.Map<String, String> packs = IconPack.installed(this);
        String current = prefs.iconPack();
        String packLabel = current.isEmpty() ? getString(R.string.s_icon_pack_none)
                : packs.containsKey(current) ? packs.get(current) : getString(R.string.s_icon_pack_none);
        row(R.string.s_icon_pack, packs.isEmpty() ? getString(R.string.s_icon_pack_get) : packLabel, v -> {
            if (packs.isEmpty()) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=icon%20pack"))); }
                catch (RuntimeException e) { /* no store */ }
                return;
            }
            List<String> keys = new ArrayList<>(); keys.add("");
            List<String> names = new ArrayList<>(); names.add(getString(R.string.s_icon_pack_none));
            for (java.util.Map.Entry<String, String> e : packs.entrySet()) { keys.add(e.getKey()); names.add(e.getValue()); }
            choose(R.string.s_icon_pack, names.toArray(new String[0]), Math.max(0, keys.indexOf(current)),
                    i -> prefs.setIconPack(keys.get(i)));
        });

        section(R.string.s_home);
        row(R.string.s_hijri, getString(prefs.hijri() ? R.string.on : R.string.off), v -> { prefs.setHijri(!prefs.hijri()); build(); });
        String[] swipe = {getString(R.string.s_swipe_notifications), getString(R.string.s_swipe_nothing), getString(R.string.home_search)};
        row(R.string.s_swipe_down, swipe[prefs.swipeDown()], v -> choose(R.string.s_swipe_down, swipe, prefs.swipeDown(), i -> prefs.setSwipeDown(i)));

        section(R.string.s_gestures);
        String[] actions = {getString(R.string.a_none), getString(R.string.a_flashlight), getString(R.string.a_camera),
                getString(R.string.a_search), getString(R.string.a_notifications), getString(R.string.a_quick_settings),
                getString(R.string.a_sword_settings)};
        gestureRow(R.string.s_g_double, Prefs.G_DOUBLE_TAP, actions);
        gestureRow(R.string.s_g_two_up, Prefs.G_TWO_UP, actions);
        gestureRow(R.string.s_g_two_down, Prefs.G_TWO_DOWN, actions);

        section(R.string.s_apps);
        boolean listening = hasNotificationAccess();
        row(R.string.s_badges, listening ? getString(prefs.badges() ? R.string.on : R.string.off) : getString(R.string.s_badges_off), v -> {
            if (!listening) startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            else { prefs.setBadges(!prefs.badges()); build(); }
        });
        Set<String> hidden = prefs.hidden();
        row(R.string.s_hidden_apps, hidden.isEmpty() ? getString(R.string.s_hidden_none)
                : getString(R.string.s_hidden_count, hidden.size()), v -> unhideDialog());
        Map<String, String> renames = prefs.renames();
        if (!renames.isEmpty()) row(R.string.s_renamed_apps, getString(R.string.s_renamed_reset) + " (" + renames.size() + ")",
                v -> { prefs.clearRenames(); build(); });
        row(R.string.s_usage, getString(hasUsageAccess() ? R.string.s_usage_on : R.string.s_usage_off),
                v -> startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));

        section(R.string.s_backup);
        row(R.string.s_export, null, v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "swordos-home.json");
            startActivityForResult(i, REQ_EXPORT);
        });
        row(R.string.s_import, null, v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            startActivityForResult(i, REQ_IMPORT);
        });

        section(R.string.s_about);
        row(R.string.s_default_home, null, v -> startActivity(new Intent(Settings.ACTION_HOME_SETTINGS)));
        String ver = "?";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) { }
        list.addView(text(getString(R.string.s_version, ver), 13, R.color.settings_sub));
    }

    private void gestureRow(int title, String gesture, String[] actions) {
        int cur = Math.max(0, Math.min(actions.length - 1, prefs.gesture(gesture)));
        row(title, actions[cur], v -> choose(title, actions, cur, i -> prefs.setGesture(gesture, i)));
    }

    private boolean hasNotificationAccess() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName() + "/");
    }

    // ------------------------------------------------------------ dialogs

    private interface Pick { void on(int i); }

    private void choose(int titleRes, String[] options, int current, Pick pick) {
        new AlertDialog.Builder(this, R.style.SwordDialog)
                .setTitle(titleRes)
                .setSingleChoiceItems(options, current, (d, which) -> { pick.on(which); d.dismiss(); build(); })
                .show();
    }

    private void chooseAccent() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(8), dp(16), dp(8), dp(8));
        AlertDialog d = new AlertDialog.Builder(this, R.style.SwordDialog)
                .setTitle(R.string.s_accent).setView(row).create();
        for (int c : Prefs.ACCENTS) {
            View s = swatch(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
            lp.setMargins(dp(6), 0, dp(6), 0);
            s.setLayoutParams(lp);
            s.setOnClickListener(v -> { prefs.setAccent(c); d.dismiss(); build(); });
            row.addView(s);
        }
        d.show();
    }

    private void unhideDialog() {
        Set<String> hidden = prefs.hidden();
        if (hidden.isEmpty()) return;
        List<String> keys = new ArrayList<>(hidden);
        String[] labels = new String[keys.size()];
        for (int i = 0; i < keys.size(); i++) labels[i] = labelFor(keys.get(i));
        new AlertDialog.Builder(this, R.style.SwordDialog)
                .setTitle(R.string.s_hidden_apps)
                .setItems(labels, (d, which) -> { prefs.setHidden(keys.get(which), false); build(); })
                .show();
    }

    private String labelFor(String key) {
        try {
            String pkg = key.substring(0, key.indexOf('/'));
            return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return key; }
    }

    // ------------------------------------------------------------ backup

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_WALLPAPER) {
            new AlertDialog.Builder(this, R.style.SwordDialog)
                    .setTitle(R.string.s_wall_where)
                    .setItems(new String[]{getString(R.string.s_wall_home), getString(R.string.s_wall_both)}, (d, which) -> {
                        toast(R.string.t_wall_working);
                        new Thread(() -> {
                            boolean ok = LiquidGlass.applyWallpaper(getApplicationContext(), uri, which == 1);
                            runOnUiThread(() -> {
                                toast(ok ? R.string.t_wall_ok : R.string.t_wall_bad);
                                build();
                                if (ok && getIntent().getBooleanExtra(EXTRA_PICK_WALLPAPER, false)) finish();
                            });
                        }, "sword-wallpaper").start();
                    }).show();
            return;
        }
        try {
            if (req == REQ_EXPORT) {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(Backup.export(this).getBytes(StandardCharsets.UTF_8));
                }
                toast(R.string.t_backup_ok);
            } else if (req == REQ_IMPORT) {
                StringBuilder sb = new StringBuilder();
                try (InputStream in = getContentResolver().openInputStream(uri);
                     BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    char[] buf = new char[4096]; int n;
                    while ((n = r.read(buf)) > 0 && sb.length() < 1_000_000) sb.append(buf, 0, n);
                }
                toast(Backup.restore(this, sb.toString()) ? R.string.t_restore_ok : R.string.t_restore_bad);
                build();
            }
        } catch (Exception e) {
            toast(R.string.t_restore_bad);
        }
    }

    // ------------------------------------------------------------ views

    private void section(int res) {
        TextView t = text(getString(res).toUpperCase(), 12, 0);
        t.setTextColor(prefs.accent());
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(6), dp(18), 0, dp(6));
        list.addView(t);
    }

    private LinearLayout row(int titleRes, String summary, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackgroundResource(R.drawable.settings_card);
        r.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        r.setLayoutParams(lp);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(text(getString(titleRes), 16, R.color.settings_text));
        if (summary != null) texts.addView(text(summary, 13, R.color.settings_sub));
        r.addView(texts);
        r.setOnClickListener(click);
        r.setClickable(true);
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        r.setForeground(getDrawable(tv.resourceId));
        list.addView(r);
        return r;
    }

    private View swatch(int color) {
        View v = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(dp(1), Color.argb(120, 255, 255, 255));
        v.setBackground(g);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(26), dp(26)));
        return v;
    }

    private TextView text(String s, int sp, int colorRes) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (colorRes != 0) t.setTextColor(getColor(colorRes));
        return t;
    }

    private boolean hasUsageAccess() {
        AppOpsManager ops = getSystemService(AppOpsManager.class);
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName())
                == AppOpsManager.MODE_ALLOWED;
    }

    private void toast(int res) { Toast.makeText(this, res, Toast.LENGTH_SHORT).show(); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
