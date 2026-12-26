package os.sword.launcher;

import android.accessibilityservice.AccessibilityService;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Swipe up from just above the gesture line to open Android's recent apps.
 *
 * itel's system drops the normal "swipe up and hold" when another home app is
 * the default, so this puts a small strip above the system gesture area (which
 * keeps handling "go home"). It is an accessibility service only because that is
 * the one way an app may open Recents: it reads no screen content and listens
 * to no events.
 */
public final class RecentsSwipeService extends AccessibilityService {

    private static RecentsSwipeService running;
    private View strip;

    /** Open Recents for the home screen; false if the service is off or the
     *  phone isn't using gesture navigation. */
    static boolean openRecents() {
        RecentsSwipeService s = running;
        return s != null && s.gestureMode() && s.performGlobalAction(GLOBAL_ACTION_RECENTS);
    }

    private boolean gestureMode() {
        return Settings.Secure.getInt(getContentResolver(), "navigation_mode", 0) == 2;
    }

    @Override
    protected void onServiceConnected() {
        running = this;
        float d = getResources().getDisplayMetrics().density;
        strip = new View(this);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0x59FFFFFF);
        pill.setCornerRadius(2 * d);
        // A faint 3dp pill shows where to swipe; the rest of the strip is clear.
        strip.setBackground(new InsetDrawable(pill, (int) (50 * d), (int) (6 * d), (int) (50 * d), (int) (5 * d)));
        final float[] start = new float[1];
        final boolean[] done = new boolean[1];
        final float threshold = 18 * d;
        strip.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                start[0] = e.getRawY();
                done[0] = false;
            } else if (!done[0] && start[0] - e.getRawY() > threshold
                    && e.getActionMasked() != MotionEvent.ACTION_CANCEL) {
                done[0] = true;
                openRecents();   // no-op with three buttons: there is a Recents key
            }
            return true;
        });
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                (int) (170 * d), (int) (14 * d),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        // The system's "go home" gesture wins near the bottom edge, and on this
        // phone it reaches further up than the reported insets (measured: about
        // 64px of 1208). Sit above it.
        WindowManager wm = getSystemService(WindowManager.class);
        lp.setFitInsetsTypes(0);
        lp.y = wm.getMaximumWindowMetrics().getWindowInsets()
                .getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom;
        lp.y += (int) (24 * d);
        wm.addView(strip, lp);
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        running = null;
        if (strip != null) {
            getSystemService(WindowManager.class).removeView(strip);
            strip = null;
        }
        return super.onUnbind(intent);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
}
