package os.sword.launcher;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

/** Animate the real folder panel between the home icon and its measured size. */
final class FolderDialog extends Dialog {
    private final View panel;
    private final View scrim;
    private final Rect source;
    private float dx, dy, startScale;
    private boolean ready, closing;

    FolderDialog(Context context, View panel, Rect source) {
        super(context);
        this.panel = panel;
        this.source = new Rect(source);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout stage = new FrameLayout(context);
        scrim = new View(context);
        scrim.setBackgroundColor(Color.BLACK);
        scrim.setAlpha(0f);
        scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        scrim.setOnClickListener(v -> close());
        stage.addView(scrim, -1, -1);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        int margin = Math.round(16 * context.getResources().getDisplayMetrics().density);
        lp.setMargins(margin, margin, margin, margin);
        panel.setClickable(true);
        panel.setAlpha(0f);
        stage.addView(panel, lp);
        setContentView(stage);
        Window w = getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setWindowAnimations(0);
        panel.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (r <= l || b <= t) return;
                panel.removeOnLayoutChangeListener(this);
                int[] loc = new int[2];
                panel.getLocationOnScreen(loc);
                dx = source.exactCenterX() - (loc[0] + panel.getWidth() / 2f);
                dy = source.exactCenterY() - (loc[1] + panel.getHeight() / 2f);
                startScale = Math.min(1f, Math.min(source.width() / (float) panel.getWidth(),
                        source.height() / (float) panel.getHeight()));
                ready = true;
                if (ValueAnimator.areAnimatorsEnabled()) {
                    panel.setScaleX(startScale);
                    panel.setScaleY(startScale);
                    panel.setTranslationX(dx);
                    panel.setTranslationY(dy);
                    panel.animate().scaleX(1).scaleY(1).translationX(0).translationY(0)
                            .alpha(1).setDuration(300).setInterpolator(new PathInterpolator(.2f,.75f,.2f,1f)).start();
                    scrim.animate().alpha(.45f).setDuration(220).start();
                } else {
                    panel.setAlpha(1f);
                    scrim.setAlpha(.45f);
                }
            }
        });
    }

    @Override public void onBackPressed() { close(); }
    @Override public void cancel() { close(); }

    void close() {
        if (closing) return;
        closing = true;
        if (!ready || !ValueAnimator.areAnimatorsEnabled()) { dismiss(); return; }
        panel.animate().cancel();
        scrim.animate().cancel();
        panel.animate().scaleX(startScale).scaleY(startScale).translationX(dx).translationY(dy)
                .alpha(0f).setDuration(210).setInterpolator(new PathInterpolator(.4f,0f,.8f,.4f))
                .withEndAction(this::dismiss).start();
        scrim.animate().alpha(0f).setDuration(210).start();
    }
}
