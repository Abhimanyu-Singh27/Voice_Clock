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
        acquireStaticWakeLocks(context, !isPrewake);

        if (isPrewake) {
            if (alarmId != null && AlarmPreferences.isAlarmActive(context, alarmId)
                    && !AlarmPreferences.isAlarmPermanentlyDeleted(context, alarmId)) {
                Log.d("VOICE_CLOCK", "AlarmReceiver: Early wake guard received for " + alarmId);
                AlarmWakeGuardService.arm(context, intent);
            } else {
                Log.d("VOICE_CLOCK", "AlarmReceiver: Ignoring inactive wake guard for " + alarmId);
            }
            releaseStaticWakeLocks();
            return;
        }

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

        // Clean up snoozed state now that the alarm has triggered and is actively ringing
        if (alarmId != null) {
            AlarmPreferences.clearSnooze(context, alarmId);
        }

        // Notify first; Android launches the full-screen intent while the display is off.
        AlarmNotificationHelper.postAlarmNotification(context, intent);

        // The notification full-screen intent opens AlarmActivity while the display is off.
        // Start the ringing foreground service immediately without a competing activity launch.

        // Restore any muted audio streams immediately so alarm is 100% audible
        SilentSpeechAudioHelper.restoreGlobalAudio(context);

        // STEP 3: Start foreground alarm service for continuous audio / TTS and notification management
        try {
            Intent serviceIntent = new Intent(context, AlarmService.class);
            serviceIntent.setAction("START_ALARM");
            if (intent.getExtras() != null) {
                serviceIntent.putExtras(intent.getExtras());
            }
            ContextCompat.startForegroundService(context, serviceIntent);
        } catch (Exception e) {
            Log.e("VOICE_CLOCK", "AlarmReceiver: startForegroundService failed: ", e);
        }

        // STEP 4: Notify MainActivity so the in-app modal also wakes up if in foreground
        try {
            Intent mainAlarmIntent = new Intent("com.voiceclock.vc.ALARM_TRIGGER");
            mainAlarmIntent.setPackage(context.getPackageName());
            if (intent.getExtras() != null) {
                mainAlarmIntent.putExtras(intent.getExtras());
            }
            context.sendBroadcast(mainAlarmIntent);
        } catch (Exception ignored) {}
    }
}
