package os.sword.launcher;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.Settings;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Universal search beyond apps: calculator, Settings pages, contacts. */
final class Search {

    static final int KIND_CALC = 0, KIND_SETTING = 1, KIND_CONTACT = 2, KIND_CONTACTS_PERMISSION = 3;

    static final class Result {
        final int kind;
        final String title, subtitle;
        final Intent intent;     // null for calculator / permission rows
        Result(int kind, String title, String subtitle, Intent intent) {
            this.kind = kind; this.title = title; this.subtitle = subtitle; this.intent = intent;
        }
    }

    /** Settings pages: keywords (English + Arabic) -> intent action. */
    private static final String[][] SETTINGS = {
            {"Wi-Fi", "wifi wi-fi wireless internet واي فاي انترنت", Settings.ACTION_WIFI_SETTINGS},
            {"Bluetooth", "bluetooth بلوتوث", Settings.ACTION_BLUETOOTH_SETTINGS},
            {"Mobile network", "mobile data sim network cellular بيانات شبكة شريحة", Settings.ACTION_NETWORK_OPERATOR_SETTINGS},
            {"Display", "display brightness screen dark سطوع شاشة عرض", Settings.ACTION_DISPLAY_SETTINGS},
            {"Sound", "sound volume ringtone vibrate صوت رنين اهتزاز", Settings.ACTION_SOUND_SETTINGS},
            {"Battery", "battery power charge بطارية شحن", Intent.ACTION_POWER_USAGE_SUMMARY},
            {"Apps", "apps applications uninstall تطبيقات", Settings.ACTION_APPLICATION_SETTINGS},
            {"Storage", "storage space memory تخزين مساحة", Settings.ACTION_INTERNAL_STORAGE_SETTINGS},
            {"Location", "location gps موقع", Settings.ACTION_LOCATION_SOURCE_SETTINGS},
            {"Security", "security lock password pin fingerprint أمان قفل", Settings.ACTION_SECURITY_SETTINGS},
            {"Date & time", "date time clock تاريخ وقت", Settings.ACTION_DATE_SETTINGS},
            {"Language", "language keyboard input لغة لوحة", Settings.ACTION_LOCALE_SETTINGS},
            {"Accessibility", "accessibility إمكانية الوصول", Settings.ACTION_ACCESSIBILITY_SETTINGS},
            {"Developer options", "developer usb debugging مطور", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS},
            {"About phone", "about phone device version حول الهاتف", Settings.ACTION_DEVICE_INFO_SETTINGS},
            {"Notifications", "notifications إشعارات", "android.settings.NOTIFICATION_SETTINGS"},
            {"Hotspot", "hotspot tethering نقطة اتصال", "android.settings.TETHER_SETTINGS"},
            {"Airplane mode", "airplane flight طيران", Settings.ACTION_AIRPLANE_MODE_SETTINGS},
            {"Default apps", "default apps home launcher التطبيقات الافتراضية", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS},
            {"Wallpaper", "wallpaper background خلفية", Intent.ACTION_SET_WALLPAPER},
    };

    static List<Result> settings(String q) {
        List<Result> out = new ArrayList<>();
        String lq = q.toLowerCase(Locale.ROOT);
        for (String[] s : SETTINGS) {
            if (s[0].toLowerCase(Locale.ROOT).contains(lq) || s[1].contains(lq)) {
                out.add(new Result(KIND_SETTING, s[0], "Settings", new Intent(s[2])));
                if (out.size() == 3) break;
            }
        }
        return out;
    }

    static boolean hasContacts(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Contacts matching the query (worker thread). Max 4. */
    static List<Result> contacts(Context ctx, String q) {
        List<Result> out = new ArrayList<>();
        if (!hasContacts(ctx) || q.length() < 2) return out;
        Uri uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(q));
        String[] proj = {ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY};
        try (Cursor c = ctx.getContentResolver().query(uri, proj, null, null, null)) {
            while (c != null && c.moveToNext() && out.size() < 4) {
                long id = c.getLong(0);
                Intent open = new Intent(Intent.ACTION_VIEW,
                        ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id));
                out.add(new Result(KIND_CONTACT, c.getString(1), "Contact", open));
            }
        } catch (RuntimeException ignored) { }
        return out;
    }

    // ---------------------------------------------------------------- calculator

    /** Evaluate a plain arithmetic expression; null if it isn't one. */
    static String calculate(String q) {
        // Search runs on the UI thread. Bound parser depth even for pasted text.
        if (q.length() > 128) return null;
        boolean digit = false, operator = false;
        int first = 0;
        while (first < q.length() && q.charAt(first) == ' ') first++;
        for (int i = first; i < q.length(); i++) {
            char c = q.charAt(i);
            if (c >= '0' && c <= '9') digit = true;
            else if ("+-*/%^×÷".indexOf(c) >= 0) {
                if (c != '-' || i != first) operator = true;
            } else if (" ().,".indexOf(c) < 0) return null;
        }
        if (!digit || !operator && q.indexOf('(') < 0) return null;
        // A parenthesized literal alone was never a calculator query.
        if (!operator && (first == q.length() || q.charAt(first) != '-')) return null;
        String e = q.replace(" ", "").replace('×', '*').replace('÷', '/').replace(',', '.');
        try {
            Parser p = new Parser(e);
            BigDecimal v = p.expr();
            if (p.pos != e.length()) return null;
            BigDecimal r = v.round(new MathContext(12)).stripTrailingZeros();
            String s = r.abs().compareTo(new BigDecimal("1e12")) >= 0 ? r.toString() : r.toPlainString();
            return s;
        } catch (ArithmeticException | NumberFormatException | IndexOutOfBoundsException ex) {
            return null;
        }
    }

    /** Recursive-descent: expr = term (+|- term)*, term = factor (*|/|% factor)*, factor = unary (^ factor)? */
    private static final class Parser {
        final String s; int pos;
        Parser(String s) { this.s = s; }
        BigDecimal expr() {
            BigDecimal v = term();
            while (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                char op = s.charAt(pos++);
                BigDecimal r = term();
                v = op == '+' ? v.add(r) : v.subtract(r);
            }
            return v;
        }
        BigDecimal term() {
            BigDecimal v = factor();
            while (pos < s.length() && "*/%".indexOf(s.charAt(pos)) >= 0) {
                char op = s.charAt(pos++);
                BigDecimal r = factor();
                if (op == '*') v = v.multiply(r);
                else if (op == '/') v = v.divide(r, MathContext.DECIMAL64);
                else v = v.remainder(r);
                checkScale(v);
            }
            return v;
        }
        BigDecimal factor() {
            BigDecimal b = unary();
            if (pos < s.length() && s.charAt(pos) == '^') {
                pos++;
                BigDecimal exp = factor();
                int n = exp.intValueExact();
                if (Math.abs(n) > 999) throw new ArithmeticException("exponent");
                b = n >= 0 ? b.pow(n, MathContext.DECIMAL64) : BigDecimal.ONE.divide(b.pow(-n, MathContext.DECIMAL64), MathContext.DECIMAL64);
            }
            // Reject extreme scales before addition aligns operands or formatting
            // expands a tiny result into millions of decimal places.
            checkScale(b);
            return b;
        }
        void checkScale(BigDecimal value) {
            if (Math.abs((long) value.scale()) > 1024) throw new ArithmeticException("scale");
        }
        BigDecimal unary() {
            if (s.charAt(pos) == '-') { pos++; return unary().negate(); }
            if (s.charAt(pos) == '+') { pos++; return unary(); }
            if (s.charAt(pos) == '(') { pos++; BigDecimal v = expr(); if (s.charAt(pos++) != ')') throw new NumberFormatException(); return v; }
            int start = pos;
            while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
            return new BigDecimal(s.substring(start, pos));
        }
    }
}
