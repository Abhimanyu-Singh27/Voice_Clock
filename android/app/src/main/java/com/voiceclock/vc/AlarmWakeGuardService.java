package com.voiceclock.vc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.content.pm.ServiceInfo;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import java.util.HashMap;
import java.util.Map;

/** Keeps the CPU awake during the final minutes before an alarm after an early wakeup alarm. */
public class AlarmWakeGuardService extends Service {
    static final String ACTION_ARM = "com.voiceclock.vc.ACTION_ARM_WAKE_GUARD";
    static final String ACTION_CANCEL = "com.voiceclock.vc.ACTION_CANCEL_WAKE_GUARD";
    static final long PREWAKE_WINDOW_MS = 3 * 60 * 1000L;
    private static final long WAKELOCK_MAX_MS = 6 * 60 * 1000L;
    private static final int NOTIFICATION_ID = 1002;
    private static final String CHANNEL_ID = "voice_clock_wake_guard_v1";
    private static volatile AlarmWakeGuardService activeInstance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Runnable> pending = new HashMap<>();
    private PowerManager.WakeLock wakeLock;
    private boolean foregroundReady;

    static boolean isCurrent(Context context, String id, long occurrence) {
        if (context == null || id == null || occurrence <= 0L
                || AlarmPreferences.isAlarmPermanentlyDeleted(context, id)) return false;
        AlarmPreferences.SavedAlarm alarm = AlarmPreferences.getAlarm(context, id);
        if (alarm == null) return false;
        long offset = AlarmPreferences.isManualTimeEnabled(context)
                ? AlarmPreferences.getManualTimeOffset(context) : 0L;
        long expected = alarm.snoozedUntil > 0L ? alarm.snoozedUntil : alarm.triggerTime - offset;
        return expected == occurrence && !AlarmPreferences.isDeliveryClaimed(context, id, occurrence);
    }

    public static boolean arm(Context context, Intent alarmIntent) {
        if (context == null || alarmIntent == null) return false;
        Intent serviceIntent = new Intent(context, AlarmWakeGuardService.class);
        serviceIntent.setAction(ACTION_ARM);
        serviceIntent.putExtras(alarmIntent);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, serviceIntent);
            } else {
                context.startService(serviceIntent);
            }
            return true;
        } catch (Exception e) {
            Log.e("VOICE_CLOCK", "Wake guard service could not start; primary exact alarm remains scheduled", e);
            return false;
        }
    }

    public static void cancel(String alarmId) {
        AlarmWakeGuardService service = activeInstance;
        if (service != null && alarmId != null) {
            service.handler.post(() -> {
                service.cancelGuard(alarmId);
                service.stopIfIdle();
            });
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        activeInstance = this;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceClock:WakeGuard");
            wakeLock.setReferenceCounted(false);
        }
        ensureChannel();
        // Promote immediately: Android can deliver a fresh command while an earlier
        // wake-guard start is stopping, and every foreground start must beat the timeout.
        try {
            startAsForeground(null);
            foregroundReady = true;
        } catch (RuntimeException e) {
            Log.e("VOICE_CLOCK", "Wake guard foreground start failed", e);
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!foregroundReady) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (intent == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        String id = intent.getStringExtra("alarmId");
        if (ACTION_CANCEL.equals(intent.getAction())) {
            cancelGuard(id);
            stopIfIdle();
            return START_NOT_STICKY;
        }
        long occurrence = intent.getLongExtra("triggerTime", 0L);
        if (!ACTION_ARM.equals(intent.getAction()) || !isCurrent(this, id, occurrence)
                || System.currentTimeMillis() > occurrence + 30000L) {
            stopIfIdle();
            return START_NOT_STICKY;
        }

        try {
            startAsForeground(intent);
        } catch (RuntimeException e) {
            Log.e("VOICE_CLOCK", "Wake guard notification failed", e);
            stopIfIdle();
            return START_NOT_STICKY;
        }
        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) wakeLock.release();
                wakeLock.acquire(WAKELOCK_MAX_MS);
            } catch (Exception e) {
                Log.e("VOICE_CLOCK", "Wake guard CPU lock could not be acquired", e);
            }
        }

        cancelGuard(id);
        Intent savedAlarm = new Intent(intent);
        long triggerTime = occurrence + 15000L;
        AlarmHealthLog.record(this, "wake_guard_started", id, occurrence);
        long delay = Math.max(0L, triggerTime - System.currentTimeMillis());
        Runnable callback = () -> {
            pending.remove(id);
            if (!isCurrent(this, id, occurrence)) {
                Log.d("VOICE_CLOCK", "Wake guard skipped inactive/deleted alarm " + id);
                stopIfIdle();
                return;
            }
            Log.d("VOICE_CLOCK", "Wake guard reached alarm deadline for " + id);
            Intent trigger = new Intent(this, AlarmReceiver.class);
            trigger.setAction("com.voiceclock.vc.ACTION_ALARM_GUARD_" + id);
            trigger.putExtras(savedAlarm);
            trigger.putExtra("alarmId", id);
            AlarmHealthLog.record(this, "wake_guard_dispatch", id, occurrence);
            new AlarmReceiver().onReceive(this, trigger);
            stopIfIdle();
        };
        pending.put(id, callback);
        handler.postDelayed(callback, delay);
        Log.d("VOICE_CLOCK", "Wake guard armed for " + id + "; target=" + triggerTime + " delay=" + delay);
        return START_NOT_STICKY;
    }

    private void cancelGuard(String id) {
        if (id == null) return;
        Runnable old = pending.remove(id);
        if (old != null) handler.removeCallbacks(old);
    }

    private void stopIfIdle() {
        if (!pending.isEmpty()) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIFICATION_ID);
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopSelf();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                "Alarm wake preparation", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Briefly prepares the phone to ring an upcoming alarm on time");
        channel.setSound(null, null);
        channel.enableVibration(false);
        nm.createNotificationChannel(channel);
    }

    private void startAsForeground(Intent intent) {
        String label = intent == null ? null : intent.getStringExtra("label");
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_alarm_black)
                .setContentTitle("Alarm ready")
                .setContentText(label == null || label.trim().isEmpty()
                        ? "Preparing the scheduled alarm" : "Preparing: " + label)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
                Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
    }

    @Override public void onDestroy() {
        for (Runnable callback : pending.values()) handler.removeCallbacks(callback);
        pending.clear();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIFICATION_ID);
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (activeInstance == this) activeInstance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
