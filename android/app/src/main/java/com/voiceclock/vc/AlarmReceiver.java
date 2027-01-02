package com.voiceclock.vc;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;
import androidx.core.content.ContextCompat;

public class AlarmReceiver extends BroadcastReceiver {

    private static PowerManager.WakeLock sCpuWakeLock;
    private static PowerManager.WakeLock sScreenWakeLock;

    public static synchronized void acquireStaticWakeLocks(Context context) {
        acquireStaticWakeLocks(context, true);
    }

    public static synchronized void acquireStaticWakeLocks(Context context, boolean wakeScreen) {
        if (context == null) return;
        PowerManager pm = (PowerManager) context.getApplicationContext().getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;

        // 1. Partial CPU wakelock guarantees CPU stays awake to process receiver, service and activity launch
        try {
            if (sCpuWakeLock == null) {
                sCpuWakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "VoiceClock:AlarmReceiverCpuWake"
                );
                sCpuWakeLock.setReferenceCounted(false);
            }
            if (sCpuWakeLock.isHeld()) {
                sCpuWakeLock.release();
            }
            sCpuWakeLock.acquire(120000); // 2 minutes
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not acquire CPU wakelock in AlarmReceiver", e);
        }

        if (!wakeScreen) return;

        // 2. Wake the display for the actual alarm/action, never for an early guard.
        try {
            if (sScreenWakeLock == null) {
                sScreenWakeLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "VoiceClock:AlarmReceiverScreenWake"
                );
                sScreenWakeLock.setReferenceCounted(false);
            }
            if (sScreenWakeLock.isHeld()) {
                sScreenWakeLock.release();
            }
            sScreenWakeLock.acquire(15000); // 15 seconds
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not acquire screen wakelock in AlarmReceiver", e);
        }
    }

    public static synchronized void releaseStaticWakeLocks() {
        try {
            if (sCpuWakeLock != null && sCpuWakeLock.isHeld()) {
                sCpuWakeLock.release();
            }
        } catch (Exception ignored) {}
        try {
            if (sScreenWakeLock != null && sScreenWakeLock.isHeld()) {
                sScreenWakeLock.release();
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String alarmId = intent.getStringExtra("alarmId");
        String action = intent.getAction();
        boolean isPrewake = action != null && action.startsWith("com.voiceclock.vc.ACTION_ALARM_PREWAKE_");
        if (isPrewake) {
            long occurrence = intent.getLongExtra("triggerTime", 0L);
            if (AlarmWakeGuardService.isCurrent(context, alarmId, occurrence)
                    && System.currentTimeMillis() <= occurrence + 30000L) {
                if (!AlarmWakeGuardService.arm(context, intent)) {
                    AlarmHealthLog.record(context, "wake_guard_start_failed", alarmId, occurrence);
                }
            }
            return;
        }
        // Let the full-screen alarm notification wake the display. Waking it
        // here can make Android treat the notification as a heads-up alert.
        acquireStaticWakeLocks(context, false);

        // 1. HANDLE DISMISS ACTION (e.g. from notification "Dismiss" button)
        if (action != null && action.startsWith("com.voiceclock.vc.ACTION_DISMISS_")) {
            Log.d("VOICE_CLOCK", "AlarmReceiver: Dismiss action received from notification for " + alarmId);

            // Cancel alarm notification
            AlarmNotificationHelper.cancelAlarmNotification(context, alarmId);

            // Stop active alarm service safely
            AlarmService.stopRinging(context);

            // Close any open AlarmActivity
            try {
                Intent dismissAct = new Intent("com.voiceclock.vc.ACTION_DISMISS_ALARM_ACTIVITY");
                dismissAct.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                dismissAct.setPackage(context.getPackageName());
                context.sendBroadcast(dismissAct);
            } catch (Exception ignored) {}

            // Reschedule next trigger for interval repeating alarm or tomorrow
            if (alarmId != null) {
                AlarmPreferences.recordPendingAction(context, alarmId, "dismiss");
                AlarmPreferences.rescheduleNextTrigger(context, alarmId);
            }

            // Notify MainActivity so in-app state updates
            try {
                Intent bIntent = new Intent("com.voiceclock.vc.ACTION_ALARM_EVENT");
                bIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                bIntent.putExtra("action", "dismiss");
                bIntent.putExtra("alarmId", alarmId);
                bIntent.setPackage(context.getPackageName());
                context.sendBroadcast(bIntent);
            } catch (Exception ignored) {}

            releaseStaticWakeLocks();
            return;
        }

        // 2. HANDLE SNOOZE ACTION (from notification "Snooze" button or snooze request)
        boolean isSnoozeAction = (action != null && action.startsWith("com.voiceclock.vc.ACTION_SNOOZE_"))
                || "snooze".equalsIgnoreCase(action)
                || "snooze".equalsIgnoreCase(intent.getStringExtra("action"));
        if (isSnoozeAction) {
            long snoozeTrigger = intent.getLongExtra("snoozeTrigger", 0);
            Log.d("VOICE_CLOCK", "AlarmReceiver: Snooze action received for " + alarmId);

            if (snoozeTrigger <= System.currentTimeMillis()) {
                boolean isTask = "task".equalsIgnoreCase(intent.getStringExtra("type"))
                        || (alarmId != null && alarmId.startsWith("TSK"));
                int defMins = isTask
                        ? intent.getIntExtra("snoozeMins", AlarmPreferences.getSnoozeDuration(context))
                        : AlarmPreferences.getSnoozeDuration(context);
                snoozeTrigger = AlarmPreferences.getNextSnoozeTime(
                        context, alarmId, System.currentTimeMillis(), defMins > 0 ? defMins : 10);
            }

            // Cancel alarm notification
            AlarmNotificationHelper.cancelAlarmNotification(context, alarmId);

            // Stop active alarm service safely
            AlarmService.stopRinging(context);

            // Close any open AlarmActivity
            try {
                Intent dismissAct = new Intent("com.voiceclock.vc.ACTION_DISMISS_ALARM_ACTIVITY");
                dismissAct.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                dismissAct.setPackage(context.getPackageName());
                context.sendBroadcast(dismissAct);
            } catch (Exception ignored) {}

            // Update AlarmPreferences so native state reflects the snoozed future time
            if (alarmId != null) {
                AlarmPreferences.snoozeAlarm(context, alarmId, snoozeTrigger);
                AlarmPreferences.recordPendingAction(context, alarmId, "snooze");
            }

            // Re-schedule snoozed alarm through centralized AlarmPreferences method
            if (alarmId != null) {
                AlarmPreferences.SavedAlarm sa = AlarmPreferences.getAlarm(context, alarmId);
                String finalLabel = (sa != null && sa.label != null) ? sa.label : intent.getStringExtra("label");
                String finalType = (sa != null && sa.type != null) ? sa.type : intent.getStringExtra("type");
                String finalText = (sa != null && sa.text != null) ? sa.text : intent.getStringExtra("text");
                String finalVoice = (sa != null && sa.voice != null) ? sa.voice : intent.getStringExtra("voice");
                long finalInterval = (sa != null && sa.intervalMs > 0) ? sa.intervalMs : intent.getLongExtra("intervalMs", 0);

                AlarmPreferences.scheduleSnoozedAlarm(
                        context,
                        alarmId,
                        snoozeTrigger,
                        finalLabel,
                        finalType,
                        finalText,
                        finalVoice,
                        finalInterval
                );
            }

            // Notify MainActivity so in-app state updates
            try {
                Intent bIntent = new Intent("com.voiceclock.vc.ACTION_ALARM_EVENT");
                bIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                bIntent.putExtra("action", "snooze");
                bIntent.putExtra("alarmId", alarmId);
                bIntent.setPackage(context.getPackageName());
                context.sendBroadcast(bIntent);
            } catch (Exception ignored) {}

            releaseStaticWakeLocks();
            return;
        }

        // 3. EXACT TIME TRIGGER - RING ALARM
        if (alarmId != null && AlarmPreferences.isAlarmPermanentlyDeleted(context, alarmId)) {
            releaseStaticWakeLocks();
            return;
        }
        long occurrence = intent.getLongExtra("triggerTime", 0L);
        if (!AlarmPreferences.claimDelivery(context, alarmId, occurrence)) {
            Log.d("VOICE_CLOCK", "Ignoring duplicate alarm delivery for " + alarmId);
            releaseStaticWakeLocks();
            return;
        }
        AlarmHealthLog.record(context, "delivered", alarmId, occurrence);
        if (action != null && action.startsWith("com.voiceclock.vc.ACTION_ALARM_BACKUP_")) {
            AlarmHealthLog.record(context, "clock_backup_delivered", alarmId, occurrence);
        }
        Log.d("VOICE_CLOCK", "AlarmReceiver: Triggered exact alarm for " + alarmId);

        if (alarmId != null) {
            AlarmPreferences.cancelWakeGuard(context, alarmId);
        }

        // Drop trigger ONLY if user explicitly deleted this alarm permanently
        if (alarmId != null && AlarmPreferences.isAlarmPermanentlyDeleted(context, alarmId)) {
            Log.w("VOICE_CLOCK", "AlarmReceiver: Alarm " + alarmId + " is blacklisted/deleted. Dropping trigger.");
            releaseStaticWakeLocks();
            return;
        }

        // Preserve the occurrence deadline that just rang. Scheduled-mode snooze
        // must be anchored to this occurrence, not an older original occurrence.
        if (alarmId != null) {
            long scheduledOccurrence = intent.getLongExtra("triggerTime", 0L);
            if (scheduledOccurrence <= 0L) {
                AlarmPreferences.SavedAlarm saved = AlarmPreferences.getAlarm(context, alarmId);
                if (saved != null) scheduledOccurrence = saved.snoozedUntil > 0L
                        ? saved.snoozedUntil : saved.triggerTime;
            }
            AlarmPreferences.markAlarmTriggered(context, alarmId, scheduledOccurrence);
            AlarmPreferences.clearSnooze(context, alarmId);
        }

        // Collect every due alarm/task with this occurrence before ringing the oldest one.
        // AlarmService owns the single visible notification and advances this queue on dismiss/snooze.
        try {
            AlarmTriggerQueue.enqueueDueAlarms(context, intent);
            Intent serviceIntent = new Intent(context, AlarmService.class);
            serviceIntent.setAction("START_ALARM_QUEUE");
            ContextCompat.startForegroundService(context, serviceIntent);
            AlarmPreferences.cancelBackupTrigger(context, alarmId);
            if (action != null && (action.startsWith("com.voiceclock.vc.ACTION_ALARM_BACKUP_")
                    || action.startsWith("com.voiceclock.vc.ACTION_ALARM_CPU_PROTECTED_")
                    || action.startsWith("com.voiceclock.vc.ACTION_ALARM_GUARD_"))) {
                AlarmPreferences.cancelPrimaryTrigger(context, alarmId);
            }
        } catch (Exception e) {
            AlarmPreferences.releaseDelivery(context, alarmId, occurrence);
            AlarmHealthLog.record(context, "service_start_failed", alarmId, 0L);
            Log.e("VOICE_CLOCK", "AlarmReceiver: startForegroundService failed: ", e);
        }
    }
}
