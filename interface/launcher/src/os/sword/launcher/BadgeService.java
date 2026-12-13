package os.sword.launcher;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.Map;

/**
 * Notification-dot source. Runs only after the user grants Notification access.
 * Counts dismissible notifications per package; ongoing/foreground-service
 * notifications (music, downloads, USB) don't produce dots.
 */
public final class BadgeService extends NotificationListenerService {

    @Override public void onListenerConnected() { recount(); }
    @Override public void onListenerDisconnected() { Badges.update(new HashMap<>()); }
    @Override public void onNotificationPosted(StatusBarNotification sbn) { recount(); }
    @Override public void onNotificationRemoved(StatusBarNotification sbn) { recount(); }

    private void recount() {
        Map<String, Integer> counts = new HashMap<>();
        StatusBarNotification[] active;
        try { active = getActiveNotifications(); } catch (RuntimeException e) { return; }
        if (active == null) return;
        for (StatusBarNotification n : active) {
            if (!n.isClearable()) continue;
            Notification no = n.getNotification();
            if ((no.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue; // count children, not summaries
            Integer c = counts.get(n.getPackageName());
            counts.put(n.getPackageName(), c == null ? 1 : c + 1);
        }
        Badges.update(counts);
    }
}
