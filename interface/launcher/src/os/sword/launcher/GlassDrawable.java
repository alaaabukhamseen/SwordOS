package os.sword.launcher;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;

/**
 * Liquid Glass surface.
 *
 *  1. body   - the blurred wallpaper behind the view, magnified slightly (lens)
 *  2. rim    - a ring at the edge sampled with stronger magnification, so the
 *              background visibly bends where the glass curves
 *  3. tint   - a faint theme-coloured film
 *  4. light  - specular top rim and a softer bottom catch-light
 *
 * Without a backdrop (wallpaper not picked through SwordOS) it draws the clear
 * glass fallback: tint + light only. All drawing is a handful of GPU ops and
 * happens only when the view redraws.
 */
final class GlassDrawable extends Drawable {

    private final View owner;
    private final float radius, rim, density;
    private final int tintTop, tintBottom, edge;
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final RectF rect = new RectF(), inner = new RectF();
    private final Path ring = new Path();
    private final int[] loc = new int[2];
    private BitmapShader shader;
    private Bitmap shaderBitmap;

    GlassDrawable(View owner, float radiusPx) {
        this.owner = owner;
        Context ctx = owner.getContext();
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.radius = radiusPx;
        this.rim = 9 * density;
        TypedArray a = ctx.obtainStyledAttributes(new int[]{R.attr.swordGlassTop, R.attr.swordGlassBottom, R.attr.swordGlassStroke});
        tintTop = a.getColor(0, 0x12FFFFFF);
        tintBottom = a.getColor(1, 0x05FFFFFF);
        edge = a.getColor(2, 0x80FFFFFF);
        a.recycle();
        light.setStyle(Paint.Style.STROKE);
        light.setStrokeWidth(1.3f * density);
    }

    /** Apply to a view, keeping its padding. */
    static GlassDrawable apply(View v, float radiusDp) {
        int l = v.getPaddingLeft(), t = v.getPaddingTop(), r = v.getPaddingRight(), b = v.getPaddingBottom();
        GlassDrawable g = new GlassDrawable(v, radiusDp * v.getResources().getDisplayMetrics().density);
        v.setBackground(g);
        v.setPadding(l, t, r, b);
        return g;
    }

    /** Redraw every glass surface under {@code root} (backdrop changed / layer moved). */
    static void invalidateAll(View root) {
        if (root.getBackground() instanceof GlassDrawable) root.invalidate();
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) invalidateAll(g.getChildAt(i));
        }
    }

    @Override
    protected void onBoundsChange(Rect b) {
        rect.set(b);
        float r = Math.min(radius, Math.min(rect.width(), rect.height()) / 2f);
        inner.set(rect);
        inner.inset(rim, rim);
        ring.reset();
        ring.addRoundRect(rect, r, r, Path.Direction.CW);
        if (inner.width() > 0 && inner.height() > 0) {
            float ri = Math.max(0, r - rim);
            ring.addRoundRect(inner, ri, ri, Path.Direction.CCW);
        }
        tint.setShader(new LinearGradient(b.left, b.top, b.left + Math.min(b.width(), b.height()), b.bottom, tintTop, tintBottom, Shader.TileMode.CLAMP));
        // Specular: bright top rim, fading, then a softer catch-light at the bottom.
        int top = (edge & 0x00FFFFFF) | 0xE6000000, mid = (edge & 0x00FFFFFF) | 0x14000000,
                bottom = (edge & 0x00FFFFFF) | 0x66000000;
        light.setShader(new LinearGradient(b.left, b.top, b.left + Math.min(b.width(), b.height()), b.bottom,
                new int[]{top, mid, mid, bottom}, new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        float r = Math.min(radius, Math.min(rect.width(), rect.height()) / 2f);
        Bitmap bd = LiquidGlass.backdrop();
        if (bd != null) {
            if (shaderBitmap != bd) {
                shader = new BitmapShader(bd, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                shaderBitmap = bd;
            }
            owner.getLocationOnScreen(loc);
            float s = LiquidGlass.screenW() / (float) bd.getWidth();
            float cx = rect.centerX(), cy = rect.centerY();

            // 1. body: slight lens magnification
            m.setScale(s, s);
            m.postTranslate(-loc[0], -loc[1]);
            m.postScale(1.04f, 1.04f, cx, cy);
            shader.setLocalMatrix(m);
            body.setShader(shader);
            c.drawRoundRect(rect, r, r, body);

            // 2. rim: stronger magnification inside the edge ring = bent background
            m.setScale(s, s);
            m.postTranslate(-loc[0], -loc[1]);
            m.postScale(1.14f, 1.14f, cx, cy);
            shader.setLocalMatrix(m);
            c.save();
            c.clipPath(ring);
            c.drawRoundRect(rect, r, r, body);
            c.restore();
        } else if (shaderBitmap != null) {
            body.setShader(null);
            shader = null;
            shaderBitmap = null;
        }
        // 3. tint film
        c.drawRoundRect(rect, r, r, tint);
        // 4. light
        float h = light.getStrokeWidth() / 2f;
        c.drawRoundRect(rect.left + h, rect.top + h, rect.right - h, rect.bottom - h, r, r, light);
    }

    @Override public void setAlpha(int alpha) { body.setAlpha(alpha); tint.setAlpha(alpha); light.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter cf) { body.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
