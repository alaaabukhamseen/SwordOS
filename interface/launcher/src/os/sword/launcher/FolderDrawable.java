package os.sword.launcher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import java.util.List;

/** Folder icon: a rounded glass tile with up to four app icons in a 2x2 grid. */
final class FolderDrawable extends Drawable {

    private final List<Drawable> icons;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    FolderDrawable(List<Drawable> source, int color) {
        // Private copies once, so setBounds() never disturbs the shared cached icons.
        this.icons = new java.util.ArrayList<>();
        for (int i = 0; i < source.size() && i < 4; i++) {
            Drawable d = source.get(i);
            Drawable.ConstantState cs = d.getConstantState();
            icons.add(cs != null ? cs.newDrawable().mutate() : d);
        }
        // Folder colour keeps ~40% opacity so it still reads as glass.
        fill.setColor(color == 0 ? 0x66FFFFFF : (color & 0x00FFFFFF) | 0x80000000);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2f);
        stroke.setColor(0x80FFFFFF);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float r = b.width() * 0.26f;
        rect.set(b.left + 1, b.top + 1, b.right - 1, b.bottom - 1);
        c.drawRoundRect(rect, r, r, fill);
        c.drawRoundRect(rect, r, r, stroke);

        int pad = Math.round(b.width() * 0.14f);
        int gap = Math.round(b.width() * 0.06f);
        int cell = (b.width() - 2 * pad - gap) / 2;
        for (int i = 0; i < icons.size() && i < 4; i++) {
            int col = i % 2, row = i / 2;
            int l = b.left + pad + col * (cell + gap);
            int t = b.top + pad + row * (cell + gap);
            Drawable d = icons.get(i);
            d.setBounds(l, t, l + cell, t + cell);
            d.draw(c);
        }
    }

    @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return 144; }
    @Override public int getIntrinsicHeight() { return 144; }
}
