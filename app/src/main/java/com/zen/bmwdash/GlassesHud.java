package com.zen.bmwdash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import com.zen.bmwdash.core.HudPicker;

/**
 * Sends BMW Dash's alerts to display glasses (INMO GO3 and similar) as one phone notification that the glasses'
 * own app mirrors to the lens. Nothing runs on the glasses. One notification is updated in place, so the lens
 * shows the newest line instead of a stack, and it is removed when the road is calm.
 * The channel is silent and does not pop up on the phone: BMW Dash already beeps and speaks.
 */
final class GlassesHud {
    static final String CHANNEL = "glasses_hud";
    private static final int ID = 4301;

    private final Context context;
    private final NotificationManager manager;
    private final HudPicker picker = new HudPicker();
    private boolean posted;

    GlassesHud(Context context) {
        this.context = context.getApplicationContext();
        manager = context.getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Glasses HUD", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("Short driving alerts for display glasses such as INMO GO3. Turn on mirroring for BMW Dash in the glasses app.");
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setShowBadge(false);
        manager.createNotificationChannel(ch);
    }

    /** called on every dash refresh; does nothing unless the line for the lens has changed */
    void update(HudPicker.Input in) {
        switch (picker.update(in)) {
            case HudPicker.POST: post(picker.line()); break;
            case HudPicker.CLEAR: clear(); break;
            default: break;
        }
    }

    void clear() {
        if (posted) manager.cancel(ID);
        posted = false;
    }

    /** a line to check the glasses are mirroring BMW Dash, from Setup */
    void test() { post("BMW DASH - glasses link OK"); }

    private void post(String line) {
        if (!manager.areNotificationsEnabled()) return;
        Intent open = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(line)
                .setContentText("BMW Dash")
                .setCategory(Notification.CATEGORY_NAVIGATION)
                .setOngoing(false)
                .setAutoCancel(true)
                .setShowWhen(false)
                .setContentIntent(tap)
                .build();
        manager.notify(ID, n);
        posted = true;
    }
}
