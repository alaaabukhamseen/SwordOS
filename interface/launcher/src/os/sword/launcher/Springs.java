package os.sword.launcher;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * "Liquid" touch: a view squeezes when pressed and springs back with a small
 * overshoot when released. Runs only during touch (no idle animation).
 */
final class Springs {

    private Springs() { }

    static void press(View v) {
        StateListAnimator s = new StateListAnimator();
        ObjectAnimator down = ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.92f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.92f));
        down.setDuration(110);
        down.setInterpolator(new DecelerateInterpolator());
        ObjectAnimator up = ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f));
        up.setDuration(340);
        up.setInterpolator(new OvershootInterpolator(3f));
        s.addState(new int[]{android.R.attr.state_pressed}, down);
        s.addState(new int[0], up);
        v.setStateListAnimator(s);
    }
}
