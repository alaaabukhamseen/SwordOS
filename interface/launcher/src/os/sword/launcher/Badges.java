package os.sword.launcher;

import android.os.Handler;
import android.os.Looper;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Per-package count of active, dismissible notifications, fed by BadgeService. */
final class Badges {

    interface Listener { void onBadgesChanged(); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Map<String, Integer> counts = Collections.emptyMap();
    private static Listener listener;

    static int count(String pkg) {
        Integer c = counts.get(pkg);
        return c == null ? 0 : c;
    }

    static void setListener(Listener l) { listener = l; }

    static void update(Map<String, Integer> next) {
        Map<String, Integer> copy = new HashMap<>(next);
        MAIN.post(() -> {
            if (copy.equals(counts)) return;
            counts = copy;
            if (listener != null) listener.onBadgesChanged();
        });
    }
}
