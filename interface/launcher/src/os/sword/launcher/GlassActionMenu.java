package os.sword.launcher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.transition.Fade;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.graphics.drawable.ColorDrawable;

/** Native action stack anchored to a tile. PopupMenu supplies the ordered action model. */
final class GlassActionMenu extends PopupMenu {
    private final View anchor;
    private final PopupWindow window = new PopupWindow();
    private boolean preview;

    GlassActionMenu(Context context, View anchor, boolean preview) {
        super(context, anchor);
        this.anchor = anchor;
        this.preview = preview;
    }

    void activate() {
        preview = false;
        window.setTouchable(true);
        window.setFocusable(true);
        window.update();
    }

    @Override public void dismiss() { window.dismiss(); }

    private int dp(int value) {
        return Math.round(value * anchor.getResources().getDisplayMetrics().density);
    }

    @Override public void show() {
        if (!anchor.isAttachedToWindow()) return;
        Context ctx = anchor.getContext();
        Rect frame = new Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        int gap = dp(8);
        int width = Math.min(dp(236), frame.width() - gap * 2);
        if (width <= 0 || frame.height() <= gap * 2) return;
        int text = Color.WHITE;
        GradientDrawable plate = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x49566a78, 0x51273843, 0x67475864});
        plate.setStroke(dp(1), 0x83eaf7ff);
        plate.setCornerRadius(dp(20));
        ScrollView surface = new ScrollView(ctx);
        surface.setBackground(plate);
        surface.setClipToOutline(true);
        LinearLayout rows = new LinearLayout(ctx);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(6), dp(5), dp(6), dp(5));
        if (LiquidGlass.backdrop() != null) GlassDrawable.apply(rows, 20);
        surface.addView(rows);
        for (int i = 0; i < getMenu().size(); i++) {
            MenuItem item = getMenu().getItem(i);
            if (i > 0) {
                boolean group = item.getGroupId() != getMenu().getItem(i - 1).getGroupId();
                View divider = new View(ctx);
                divider.setBackgroundColor((text & 0xffffff) | 0x20000000);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, group ? dp(3) : 1);
                lp.setMargins(dp(10), 0, dp(10), 0);
                rows.addView(divider, lp);
            }
            TextView row = new TextView(ctx);
            row.setText(item.getTitle());
            row.setTextColor(text);
            row.setShadowLayer(dp(2), 0f, dp(1), 0xe6000000);
            row.setTextSize(16);
            row.setMinHeight(dp(48));
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setPaddingRelative(dp(12), dp(4), dp(12), dp(4));
            row.setBackground(new RippleDrawable(ColorStateList.valueOf((text & 0xffffff) | 0x28000000), null, null));
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                dismiss();
                getMenu().performIdentifierAction(item.getItemId(), 0);
            });
            rows.addView(row);
        }
        surface.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        int above = loc[1] - frame.top - 2 * gap;
        int below = frame.bottom - loc[1] - anchor.getHeight() - 2 * gap;
        int desired = surface.getMeasuredHeight();
        boolean down = desired <= below || (desired > above && below >= above);
        int height = Math.min(desired, Math.min(frame.height() - 2 * gap,
                Math.max(dp(96), down ? below : above)));
        int x = Math.max(frame.left + gap, Math.min(loc[0] + (anchor.getWidth() - width) / 2, frame.right - width - gap));
        int y = down ? loc[1] + anchor.getHeight() + gap : loc[1] - height - gap;
        y = Math.max(frame.top + gap, Math.min(y, frame.bottom - gap - height));
        window.setContentView(surface);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setElevation(dp(9));
        window.setWidth(width);
        window.setHeight(height);
        window.setFocusable(!preview);
        window.setTouchable(!preview);
        window.setOutsideTouchable(true);
        window.setIsLaidOutInScreen(true);
        window.setEnterTransition(null);
        window.setExitTransition(new Fade().setDuration(95));
        window.setAnimationStyle(0);
        surface.setPivotX(Math.max(0, Math.min(width, loc[0] + anchor.getWidth()/2f - x)));
        surface.setPivotY(down ? 0 : height);
        surface.setScaleX(.90f);
        surface.setScaleY(.90f);
        surface.setAlpha(0f);
        window.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT, x, y);
        surface.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(155)
                .setInterpolator(new DecelerateInterpolator()).start();
    }
}
