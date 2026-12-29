package com.voiceclock.vc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class AlarmNotificationHelper {

    public static final String CHANNEL_ID = "voice_clock_alarm_channel_v17";
    public static final String TTS_CHANNEL_ID = "voice_clock_tts_alarm_channel_v1";
    public static final int NOTIFICATION_ID = 1001;

    public static void createNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return;

            // Delete obsolete channels so Android uses the silent channel for this build.
            for (int i = 1; i <= 16; i++) {
                try {
                    manager.deleteNotificationChannel("voice_clock_alarm_channel_v" + i);
                } catch (Exception ignored) {}
            }

            NotificationChannel channel =
                    new NotificationChannel(
                            CHANNEL_ID,
                            "Voice Clock Alarm & Task",
                            NotificationManager.IMPORTANCE_HIGH
                    );
            channel.setDescription("Critical alarm and task reminders that wake up the screen");
            channel.enableLights(true);
            channel.setLightColor(android.graphics.Color.RED);
            channel.enableVibration(true);
            channel.setVibrationPattern(new long[]{ 0, 800, 500, 800, 500 });
            channel.setBypassDnd(true);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);

            channel.setSound(null, null);

            manager.createNotificationChannel(channel);
        }
    }

    public static Notification createNotification(Context context, Intent alarmIntent) {
        createNotificationChannel(context);

        String alarmId = alarmIntent.getStringExtra("alarmId");
        String label = alarmIntent.getStringExtra("label");
        String type = alarmIntent.getStringExtra("type");
        boolean ttsOnly = "tts".equalsIgnoreCase(type);
        if (ttsOnly) createTtsNotificationChannel(context);
        String text = alarmIntent.getStringExtra("text");
        boolean isHi = "hi".equalsIgnoreCase(AlarmPreferences.getAppLanguage(context));
        boolean isTask = "task".equalsIgnoreCase(type) || (alarmId != null && alarmId.startsWith("TSK"));

        long triggerTime = 0L;
        if (alarmId != null) {
            AlarmPreferences.SavedAlarm sa = AlarmPreferences.getAlarm(context, alarmId);
            if (sa != null) {
                boolean snoozedTrigger = alarmIntent.getBooleanExtra("isSnoozedTrigger", false);
                triggerTime = snoozedTrigger && sa.originalTriggerTime > 0L
                        ? sa.originalTriggerTime : sa.triggerTime;
            }
        }
        if (triggerTime <= 0) {
            triggerTime = alarmIntent.getLongExtra("triggerTime", 0L);
        }
        if (triggerTime <= 0) {
            triggerTime = System.currentTimeMillis();
        }

        java.text.DateFormat timeFormat = android.text.format.DateFormat.getTimeFormat(context);
        String formattedTime = timeFormat.format(new Date(triggerTime));

        String displayTitle;
        if (label != null && !label.trim().isEmpty() && !label.equalsIgnoreCase("Alarm") && !label.equalsIgnoreCase("अलार्म") && !label.equalsIgnoreCase("Task") && !label.equalsIgnoreCase("कार्य")) {
            displayTitle = label.trim();
        } else if (text != null && !text.trim().isEmpty() && !text.equalsIgnoreCase("Alarm") && !text.equalsIgnoreCase("अलार्म") && !text.equalsIgnoreCase("Task") && !text.equalsIgnoreCase("कार्य")) {
            displayTitle = text.trim();
        } else {
            displayTitle = isTask ? (isHi ? "कार्य" : "Task") : (isHi ? "अलार्म" : "Alarm");
        }

        String notifTitle;
        String notifBody;
        if (isTask) {
            notifTitle = "📋 " + (isHi ? "कार्य: " : "Task: ") + displayTitle + " (" + formattedTime + ")";
            if (text != null && !text.trim().isEmpty() && !text.equalsIgnoreCase(displayTitle)) {
                notifBody = text.trim() + " • " + formattedTime;
            } else {
                notifBody = isHi ? ("कार्य का समय हो गया (" + formattedTime + ")") : ("Task reminder is due (" + formattedTime + ")");
            }
        } else {
            notifTitle = "⏰ " + (isHi ? "अलार्म: " : "Alarm: ") + displayTitle + " (" + formattedTime + ")";
            if (text != null && !text.trim().isEmpty() && !text.equalsIgnoreCase(displayTitle)) {
                notifBody = text.trim() + " • " + formattedTime;
            } else {
                notifBody = isHi ? ("अलार्म बज रहा है (" + formattedTime + ")") : ("Alarm is ringing (" + formattedTime + ")");
            }
        }

        NotificationCompat.BigTextStyle bigTextStyle = new NotificationCompat.BigTextStyle()
                .setBigContentTitle(notifTitle)
                .bigText(notifBody)
                .setSummaryText(isTask ? (isHi ? "कार्य" : "Task") : (isHi ? "अलार्म" : "Alarm"));

        // Intent to open full AlarmActivity
        Intent openIntent = new Intent(context, AlarmActivity.class);
        openIntent.setAction("com.voiceclock.vc.ACTION_ALARM_RING_" + ((alarmId != null) ? alarmId : ""));
        openIntent.setPackage(context.getPackageName());
        if (alarmIntent.getExtras() != null) {
            openIntent.putExtras(alarmIntent.getExtras());
        }
        if (triggerTime > 0) {
            openIntent.putExtra("triggerTime", triggerTime);
        }
        openIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        );

        android.os.Bundle optionsBundle = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            android.app.ActivityOptions options = android.app.ActivityOptions.makeBasic();
            options.setPendingIntentCreatorBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            options.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            optionsBundle = options.toBundle();
        }

        int reqCode = (alarmId != null) ? alarmId.hashCode() : 1001;

        PendingIntent fullScreenPendingIntent =
                PendingIntent.getActivity(
                        context,
                        reqCode + 50000,
                        openIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE,
                        optionsBundle
                );

        // Action: Dismiss (broadcast to AlarmReceiver to guarantee execution even from background)
        Intent dismissIntent = new Intent(context, AlarmReceiver.class);
        dismissIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        dismissIntent.setAction("com.voiceclock.vc.ACTION_DISMISS_" + ((alarmId != null) ? alarmId : ""));
        dismissIntent.setPackage(context.getPackageName());
        if (alarmIntent.getExtras() != null) {
            dismissIntent.putExtras(alarmIntent.getExtras());
        }
        if (alarmId != null) {
            dismissIntent.putExtra("alarmId", alarmId);
        }
        if (triggerTime > 0) {
            dismissIntent.putExtra("triggerTime", triggerTime);
        }
        dismissIntent.putExtra("action", "dismiss");
        PendingIntent dismissPendingIntent = PendingIntent.getBroadcast(
                context,
                reqCode + 2000,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        long intervalMs = alarmIntent.getLongExtra("intervalMs", 0);
        if (intervalMs <= 0 && alarmId != null) {
            AlarmPreferences.SavedAlarm sa = AlarmPreferences.getAlarm(context, alarmId);
            if (sa != null && sa.intervalMs > 0) {
                intervalMs = sa.intervalMs;
            }
        }
        int snoozeMins = 10;
        if (intervalMs > 0) {
            snoozeMins = (int) Math.max(1, Math.round((double) intervalMs / 60000.0));
        } else {
            int defMins = AlarmPreferences.getSnoozeDuration(context);
            if (defMins > 0) snoozeMins = defMins;
        }

        Intent snoozeIntent = new Intent(context, AlarmReceiver.class);
        snoozeIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        snoozeIntent.setAction("com.voiceclock.vc.ACTION_SNOOZE_" + ((alarmId != null) ? alarmId : ""));
        snoozeIntent.setPackage(context.getPackageName());
        if (alarmIntent.getExtras() != null) {
            snoozeIntent.putExtras(alarmIntent.getExtras());
        }
        if (alarmId != null) {
            snoozeIntent.putExtra("alarmId", alarmId);
        }
        snoozeIntent.putExtra("action", "snooze");
        snoozeIntent.putExtra("intervalMs", intervalMs);
        if (triggerTime > 0) {
            snoozeIntent.putExtra("triggerTime", triggerTime);
        }
        snoozeIntent.putExtra("snoozeMins", snoozeMins);
        PendingIntent snoozePendingIntent = PendingIntent.getBroadcast(
                context,
                reqCode + 3000,
                snoozeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String dismissTitle = isHi ? "बंद करें" : "Dismiss";
        String snoozeTitle = isHi ? (snoozeMins + " मिनट स्नूज़") : ("Snooze " + snoozeMins + "m");

        int smallIcon = context.getApplicationInfo().icon;
        if (smallIcon == 0) {
            smallIcon = android.R.drawable.ic_lock_idle_alarm;
        }

        Notification notification = new NotificationCompat.Builder(context, ttsOnly ? TTS_CHANNEL_ID : CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setContentTitle(notifTitle)
                .setContentText(notifBody)
                .setStyle(bigTextStyle)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(false)
                .setSound(null)
                .setVibrate(new long[]{ 0, 800, 500, 800, 500 })
                .setContentIntent(fullScreenPendingIntent)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, dismissTitle, dismissPendingIntent)
                .addAction(android.R.drawable.ic_popup_reminder, snoozeTitle, snoozePendingIntent)
                .build();
        // Continuous sound belongs to AlarmService so Snooze/Dismiss stops it immediately.
        return notification;
    }

    private static void createTtsNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null || manager.getNotificationChannel(TTS_CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(TTS_CHANNEL_ID,
                "Voice Clock TTS Alarms", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Text-to-speech alarms with spoken messages");
        channel.setSound(null, null);
        channel.enableLights(true);
        channel.setLightColor(android.graphics.Color.RED);
        channel.enableVibration(true);
        channel.setVibrationPattern(new long[]{ 0, 800, 500, 800, 500 });
        channel.setBypassDnd(true);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(channel);
    }

    public static void postAlarmNotification(Context context, Intent alarmIntent) {
        if (context == null || alarmIntent == null) return;
        try {
            createNotificationChannel(context);

            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                Notification notif = createNotification(context, alarmIntent);
                nm.notify(NOTIFICATION_ID, notif);
                Log.d("VOICE_CLOCK", "AlarmNotificationHelper: Posted alarm notification immediately for " + alarmIntent.getStringExtra("alarmId"));
            }
        } catch (Exception e) {
            Log.e("VOICE_CLOCK", "AlarmNotificationHelper: Failed to post alarm notification", e);
        }
    }

    public static void cancelAlarmNotification(Context context) {
        if (context == null) return;
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIFICATION_ID);
            }
        } catch (Exception ignored) {}
    }

    public static void cancelAlarmNotification(Context context, String alarmId) {
        if (context == null) return;
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIFICATION_ID);
                if (alarmId != null) {
                    nm.cancel(alarmId.hashCode());
                }
            }
        } catch (Exception ignored) {}
    }
}
