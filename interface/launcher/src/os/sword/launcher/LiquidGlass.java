package os.sword.launcher;

import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Liquid Glass backdrop: a small, blurred, colour-boosted copy of the home
 * wallpaper. Built ONCE per wallpaper (about 135x302 px ≈ 160 KB) and sampled by
 * every GlassDrawable, so no live blur ever runs.
 *
 * Android 14 does not let launchers read the current wallpaper, so the copy
 * comes from a wallpaper the user picks through SwordOS (which also sets it
 * as the system wallpaper). If the system wallpaper is changed elsewhere, the
 * colour fingerprint no longer matches and glass falls back to the clear style.
 */
final class LiquidGlass {

    interface Listener { void onGlassChanged(); }

    static final int SCALE = 4;                    // backdrop is 1/4 screen size
    private static final String FILE = "glass_wallpaper.jpg";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile Bitmap backdrop;
    private static volatile int screenW, screenH;
    private static Listener listener;

    static Bitmap backdrop() { return backdrop; }
    static int screenW() { return screenW; }
    static void setListener(Listener l) { listener = l; }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("glass", Context.MODE_PRIVATE); }

    static boolean hasCopy(Context ctx) { return new File(ctx.getFilesDir(), FILE).exists(); }

    /** Load the backdrop if our copy still matches the system wallpaper (worker thread). */
    static void load(Context ctx) {
        Bitmap result = null;
        try {
            measure(ctx);
            File f = new File(ctx.getFilesDir(), FILE);
            if (f.exists() && stillCurrent(ctx)) {
                Bitmap full = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (full != null) { result = buildBackdrop(full); full.recycle(); }
            }
        } catch (RuntimeException | OutOfMemoryError ignored) { }
        publish(result);
    }

    /**
     * Pick result: crop to the screen, set as system wallpaper (home, and lock if
     * asked), keep our copy, rebuild the backdrop. Worker thread. Returns success.
     */
    static boolean applyWallpaper(Context ctx, Uri src, boolean lockToo) {
        try {
            measure(ctx);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = ctx.getContentResolver().openInputStream(src)) { BitmapFactory.decodeStream(in, null, o); }
            if (o.outWidth <= 0) return false;
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= screenW && o.outHeight / (o.inSampleSize * 2) >= screenH) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            Bitmap raw;
            try (InputStream in = ctx.getContentResolver().openInputStream(src)) { raw = BitmapFactory.decodeStream(in, null, o); }
            if (raw == null) return false;

            // Centre-crop to the exact screen size so the system shows it 1:1.
            Bitmap screen = Bitmap.createBitmap(screenW, screenH, Bitmap.Config.ARGB_8888);
            float s = Math.max(screenW / (float) raw.getWidth(), screenH / (float) raw.getHeight());
            float dw = raw.getWidth() * s, dh = raw.getHeight() * s;
            Canvas c = new Canvas(screen);
            c.translate((screenW - dw) / 2f, (screenH - dh) / 2f);
            c.scale(s, s);
            c.drawBitmap(raw, 0, 0, new Paint(Paint.FILTER_BITMAP_FLAG));
            raw.recycle();

            WallpaperManager wm = WallpaperManager.getInstance(ctx);
            try { wm.suggestDesiredDimensions(screenW, screenH); } catch (RuntimeException ignored) { }
            int which = WallpaperManager.FLAG_SYSTEM | (lockToo ? WallpaperManager.FLAG_LOCK : 0);
            wm.setBitmap(screen, null, true, which);

            try (FileOutputStream out = new FileOutputStream(new File(ctx.getFilesDir(), FILE))) {
                screen.compress(Bitmap.CompressFormat.JPEG, 92, out);
            }
            sp(ctx).edit().putInt("fingerprint", WallpaperColors.fromBitmap(screen).getPrimaryColor().toArgb()).apply();
            Bitmap b = buildBackdrop(screen);
            screen.recycle();
            publish(b);
            return true;
        } catch (Exception | OutOfMemoryError e) {
            return false;
        }
    }

    private static void measure(Context ctx) {
        Rect r = ctx.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        screenW = Math.min(r.width(), r.height());
        screenH = Math.max(r.width(), r.height());
    }

    /** Compare the system wallpaper's primary colour with the one we stored. */
    private static boolean stillCurrent(Context ctx) {
        int saved = sp(ctx).getInt("fingerprint", 0);
        WallpaperColors now = WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM);
        if (saved == 0 || now == null) return saved != 0;   // colours unavailable: trust our copy
        int a = now.getPrimaryColor().toArgb();
        int d = Math.abs(((a >> 16) & 255) - ((saved >> 16) & 255)) + Math.abs(((a >> 8) & 255) - ((saved >> 8) & 255))
                + Math.abs((a & 255) - (saved & 255));
        return d < 48;
    }

    /** Downscale, boost saturation slightly, blur. */
    private static Bitmap buildBackdrop(Bitmap screen) {
        int w = Math.max(1, screen.getWidth() / SCALE), h = Math.max(1, screen.getHeight() / SCALE);
        Bitmap half = Bitmap.createScaledBitmap(screen, Math.max(1, screen.getWidth() / 2), Math.max(1, screen.getHeight() / 2), true);
        Bitmap small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(small);
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(1.35f);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setColorFilter(new ColorMatrixColorFilter(cm));
        c.drawBitmap(half, new Rect(0, 0, half.getWidth(), half.getHeight()), new Rect(0, 0, w, h), p);
        half.recycle();
        boxBlur(small, 3, 3);
        return small;
    }

    /** Separable box blur, {@code passes} times (≈ Gaussian). */
    private static void boxBlur(Bitmap b, int radius, int passes) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h], tmp = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        for (int p = 0; p < passes; p++) {
            blur1d(px, tmp, w, h, radius, true);
            blur1d(tmp, px, w, h, radius, false);
        }
        b.setPixels(px, 0, w, 0, 0, w, h);
    }

    private static void blur1d(int[] in, int[] out, int w, int h, int r, boolean horizontal) {
        int len = horizontal ? w : h, lines = horizontal ? h : w, win = 2 * r + 1;
        for (int line = 0; line < lines; line++) {
            int sa = 0, sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[idx(line, Math.max(0, Math.min(len - 1, i)), w, horizontal)];
                sa += c >>> 24; sr += (c >> 16) & 255; sg += (c >> 8) & 255; sb += c & 255;
            }
            for (int i = 0; i < len; i++) {
                out[idx(line, i, w, horizontal)] = ((sa / win) << 24) | ((sr / win) << 16) | ((sg / win) << 8) | (sb / win);
                int add = in[idx(line, Math.min(len - 1, i + r + 1), w, horizontal)];
                int sub = in[idx(line, Math.max(0, i - r), w, horizontal)];
                sa += (add >>> 24) - (sub >>> 24);
                sr += ((add >> 16) & 255) - ((sub >> 16) & 255);
                sg += ((add >> 8) & 255) - ((sub >> 8) & 255);
                sb += (add & 255) - (sub & 255);
            }
        }
    }

    private static int idx(int line, int i, int w, boolean horizontal) {
        return horizontal ? line * w + i : i * w + line;
    }

    private static void publish(Bitmap b) {
        MAIN.post(() -> {
            backdrop = b;
            if (listener != null) listener.onGlassChanged();
        });
    }
}
