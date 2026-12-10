package com.mist.launcher.sidepanel;

import android.app.Notification;
import android.app.NotificationManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

/**
 * Mist's own ear for new notifications: it draws the pop-up banner. Android's pop-up is silenced
 * in SystemUI, so one banner shows, and in Mist's style.
 */
public final class NotesService extends NotificationListenerService {
    private static final String TAG = "MistNotes";
    private Banner banner;
    private StatusPill pill;

    @Override
    public void onListenerConnected() {
        banner = new Banner(this, android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        if (pill == null) {
            pill = new StatusPill(this);
            pill.attach();
        }
        Log.i(TAG, "listening");
    }

    @Override
    public void onListenerDisconnected() {
        banner = null;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification n, RankingMap ranking) {
        if (banner == null || !worthAPopUp(n, ranking)) return;
        banner.post(n);
    }

    /** Roughly what Android itself pops up: loud, not a summary, not a running service. */
    private boolean worthAPopUp(StatusBarNotification n, RankingMap map) {
        Notification note = n.getNotification();
        if ((note.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        if ((note.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) return false;
        if (n.isOngoing()) return false;
        Ranking ranking = new Ranking();
        if (!map.getRanking(n.getKey(), ranking)) return false;
        return ranking.getImportance() >= NotificationManager.IMPORTANCE_HIGH
                && ranking.matchesInterruptionFilter() && !ranking.isSuspended();
    }
}
