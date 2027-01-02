package com.voiceclock.vc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

/** Explicitly enabled, one-alarm protection. Can consume significant battery. */
public final class AlarmCpuProtectionService extends Service {
    private static final long MAX_AHEAD_MS = 12 * 60 * 60 * 1000L;
    private static final long GRACE_MS = 30000L;
    private static final String CHANNEL = "alarm_cpu_protection";
    private static final int NOTIFICATION = 1004;
    private static final String STOP = "com.voiceclock.vc.STOP_CPU_PROTECTION";
    private static volatile AlarmCpuProtectionService active;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable check = this::checkAlarm;
    private final Runnable fire = this::deliverProtectedAlarm;
    private PowerManager.WakeLock lock;
    private String alarmId;
    private long deadline;

    private static long deadline(Context context, AlarmPreferences.SavedAlarm alarm) {
        if (alarm.snoozedUntil > 0L) return alarm.snoozedUntil;
        long offset = AlarmPreferences.isManualTimeEnabled(context)
                ? AlarmPreferences.getManualTimeOffset(context) : 0L;
        return alarm.triggerTime - offset;
    }

    /** The next alarm must be within the bounded protection window. */
    private static AlarmPreferences.SavedAlarm next(Context context) {
        long now = System.currentTimeMillis();
        AlarmPreferences.SavedAlarm best = null;
        long bestTime = Long.MAX_VALUE;
        for (AlarmPreferences.SavedAlarm alarm : AlarmPreferences.getAlarms(context)) {
            if (alarm.id == null || AlarmPreferences.isAlarmPermanentlyDeleted(context, alarm.id)) continue;
            long at = deadline(context, alarm);
            if (at > now && at - now <= MAX_AHEAD_MS && at < bestTime) {
                best = alarm;
                bestTime = at;
            }
        }
        return best;
    }

    public static long nextDeadline(Context context) {
        AlarmPreferences.SavedAlarm alarm = next(context);
        return alarm == null ? 0L : deadline(context, alarm);
    }

    public static boolean isActive() {
        AlarmCpuProtectionService service = active;
        return service != null && service.lock != null && service.lock.isHeld();
    }

    /** Call only from a visible activity after the user explicitly agrees. */
    public static boolean startForNextAlarm(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || next(context) == null) return false;
        PowerManager pm = context.getSystemService(PowerManager.class);
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        android.app.AlarmManager am = context.getSystemService(android.app.AlarmManager.class);
        if (pm == null || !pm.isIgnoringBatteryOptimizations(context.getPackageName())
                || nm == null || !nm.areNotificationsEnabled() || am == null
                || (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())) return false;
        try {
            ContextCompat.startForegroundService(context, new Intent(context, AlarmCpuProtectionService.class));
            return true;
        } catch (RuntimeException e) {
            AlarmHealthLog.record(context, "cpu_protection_failed", null, 0L);
            return false;
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, AlarmCpuProtectionService.class));
    }

    public static void reconcile() {
        AlarmCpuProtectionService service = active;
        if (service != null) service.handler.post(service.check);
    }

    private void checkAlarm() {
        handler.removeCallbacks(check);
        if (alarmId == null) return;
        AlarmPreferences.SavedAlarm alarm = AlarmPreferences.getAlarm(this, alarmId);
        if (alarm == null || deadline(this, alarm) != deadline || System.currentTimeMillis() >= deadline + GRACE_MS) {
            if (alarm == null || deadline(this, alarm) != deadline) {
                AlarmHealthLog.record(this, "cpu_protection_alarm_changed", alarmId, deadline);
            }
            stopSelf();
            return;
        }
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm == null || !pm.isIgnoringBatteryOptimizations(getPackageName())) {
            AlarmHealthLog.record(this, "cpu_protection_exemption_revoked", alarmId, deadline);
            stopSelf();
            return;
        }
        if (System.currentTimeMillis() >= deadline) deliverProtectedAlarm();
        handler.postDelayed(check, Math.min(60000L,
                Math.max(1000L, deadline + GRACE_MS - System.currentTimeMillis())));
    }

    /** Dispatch locally if Android's wakeup request is still pending. */
    private void deliverProtectedAlarm() {
        if (alarmId == null || lock == null || !lock.isHeld()) return;
        long remaining = deadline - System.currentTimeMillis();
        if (remaining > 0L) {
            handler.removeCallbacks(fire);
            handler.postDelayed(fire, remaining);
            return;
        }
        AlarmPreferences.SavedAlarm alarm = AlarmPreferences.getAlarm(this, alarmId);
        if (alarm == null || deadline(this, alarm) != deadline
                || AlarmPreferences.isDeliveryClaimed(this, alarmId, deadline)) return;
        Intent trigger = new Intent(this, AlarmReceiver.class)
                .setAction("com.voiceclock.vc.ACTION_ALARM_CPU_PROTECTED_" + alarmId)
                .putExtra("alarmId", alarmId).putExtra("triggerTime", deadline)
                .putExtra("isSnoozedTrigger", alarm.snoozedUntil > 0L)
                .putExtra("label", alarm.label).putExtra("type", alarm.type)
                .putExtra("text", alarm.text).putExtra("voice", alarm.voice)
                .putExtra("uri", alarm.audioUri).putExtra("snoozeMode", alarm.snoozeMode)
                .putExtra("intervalMs", alarm.intervalMs);
        AlarmHealthLog.record(this, "cpu_protection_dispatch", alarmId, deadline);
        new AlarmReceiver().onReceive(this, trigger);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (lock != null && lock.isHeld()) return START_NOT_STICKY;
        AlarmPreferences.SavedAlarm alarm = next(this);
        PowerManager pm = getSystemService(PowerManager.class);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (alarm == null || pm == null || !pm.isIgnoringBatteryOptimizations(getPackageName())
                || nm == null || !nm.areNotificationsEnabled()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        alarmId = alarm.id;
        deadline = deadline(this, alarm);
        long duration = Math.min(MAX_AHEAD_MS + GRACE_MS, deadline + GRACE_MS - System.currentTimeMillis());
        if (duration <= 0L) { stopSelf(); return START_NOT_STICKY; }
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel = new NotificationChannel(CHANNEL, "Alarm protection",
                        NotificationManager.IMPORTANCE_LOW);
                channel.setSound(null, null);
                nm.createNotificationChannel(channel);
            }
            Intent stopIntent = new Intent(this, AlarmCpuProtectionService.class).setAction(STOP);
            PendingIntent stopPi = PendingIntent.getService(this, 0, stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new NotificationCompat.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_alarm_black).setContentTitle("Next alarm protected")
                    .setContentText("CPU stays awake until the next alarm. Battery use may increase.")
                    .setContentIntent(openPi).setOngoing(true).setOnlyAlertOnce(true)
                    .addAction(0, "Stop protection", stopPi).build();
            ServiceCompat.startForeground(this, NOTIFICATION, notification,
                    Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceClock:AlarmProtection");
            lock.setReferenceCounted(false);
            lock.acquire(duration);
            active = this;
            AlarmHealthLog.record(this, "cpu_protection_started", alarmId, deadline);
            handler.postDelayed(fire, Math.max(0L, deadline - System.currentTimeMillis()));
            handler.postDelayed(check, Math.min(60000L, duration));
        } catch (RuntimeException e) {
            AlarmHealthLog.record(this, "cpu_protection_failed", alarmId, deadline);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (lock != null && lock.isHeld()) lock.release();
        if (active == this) active = null;
        if (alarmId != null) AlarmHealthLog.record(this, "cpu_protection_stopped", alarmId, deadline);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
