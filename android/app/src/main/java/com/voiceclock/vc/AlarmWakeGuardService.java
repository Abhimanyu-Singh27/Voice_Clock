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
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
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
        if (!ACTION_ARM.equals(intent.getAction()) || id == null || id.trim().isEmpty()) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        startAsForeground(intent);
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
        long triggerTime = savedAlarm.getLongExtra(
                "deliveryTime", savedAlarm.getLongExtra("triggerTime", 0L));
        long delay = Math.max(0L, triggerTime - System.currentTimeMillis());
        Runnable callback = () -> {
            pending.remove(id);
            if (AlarmPreferences.isAlarmPermanentlyDeleted(this, id)
                    || !AlarmPreferences.isAlarmActive(this, id)) {
                Log.d("VOICE_CLOCK", "Wake guard skipped inactive/deleted alarm " + id);
                stopIfIdle();
                return;
            }
            Log.d("VOICE_CLOCK", "Wake guard reached alarm deadline for " + id);
            AlarmPreferences.cancelPrimaryTrigger(this, id);
            Intent trigger = new Intent(this, AlarmReceiver.class);
            trigger.setAction("com.voiceclock.vc.ACTION_ALARM_TRIGGER_" + id);
            trigger.putExtras(savedAlarm);
            trigger.putExtra("alarmId", id);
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
        String label = intent.getStringExtra("label");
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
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
