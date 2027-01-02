package com.voiceclock.vc;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "VOICE_CLOCK_BOOT";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        boolean restart = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action);
        if (!restart && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                && !Intent.ACTION_TIME_CHANGED.equals(action)
                && !Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                && !"android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED".equals(action)) return;
        if (restart && !AlarmPreferences.shouldRestoreAlarmsAfterRestart(context)) {
            Log.i(TAG, "Restore after restart disabled by user");
            return;
        }
        restoreAlarms(context);
    }

    /** Recover an overdue alarm when the user returns to an existing activity. */
    public static void recoverOverdueAlarms(Context context) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && !manager.canScheduleExactAlarms())) return;
        long now = System.currentTimeMillis();
        long offset = AlarmPreferences.isManualTimeEnabled(context)
                ? AlarmPreferences.getManualTimeOffset(context) : 0L;
        for (AlarmPreferences.SavedAlarm alarm : AlarmPreferences.getAlarms(context)) {
            if (alarm == null || alarm.id == null || AlarmTriggerQueue.contains(context, alarm.id)
                    || !AlarmPreferences.isAlarmActive(context, alarm.id)) continue;
            long deadline = alarm.snoozedUntil > 0L ? alarm.snoozedUntil : alarm.triggerTime - offset;
            if (deadline <= 0L || now - deadline < 60000L) continue;
            AlarmHealthLog.record(context, "overdue_recovery", alarm.id, deadline);
            if (alarm.snoozedUntil > 0L) {
                AlarmPreferences.scheduleSnoozedAlarm(context, alarm.id, now + 1000L,
                        alarm.label, alarm.type, alarm.text, alarm.voice, alarm.intervalMs);
            } else {
                AlarmPreferences.scheduleAlarmClock(context, alarm.id, now + offset + 1000L,
                        alarm.label, alarm.type, alarm.text, alarm.voice, alarm.intervalMs);
            }
        }
    }

    /** Re-arm durable schedules after boot, permission changes, or app launch. */
    public static void restoreAlarms(Context context) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !manager.canScheduleExactAlarms()) {
            Log.w(TAG, "Exact alarm access unavailable; cannot restore exact alarms");
            return;
        }
        long now = System.currentTimeMillis();
        long offset = AlarmPreferences.isManualTimeEnabled(context)
                ? AlarmPreferences.getManualTimeOffset(context) : 0L;
        for (AlarmPreferences.SavedAlarm alarm : AlarmPreferences.getAlarms(context)) {
            if (alarm == null || alarm.id == null || !AlarmPreferences.isAlarmActive(context, alarm.id)) continue;
            if (AlarmTriggerQueue.contains(context, alarm.id)) continue;
            try {
                // Preserve a missed occurrence and deliver it promptly. Never
                // interpret a clock change or reboot as a user dismissal.
                if (alarm.snoozedUntil > 0L) {
                    AlarmPreferences.scheduleSnoozedAlarm(context, alarm.id,
                            Math.max(now + 1000L, alarm.snoozedUntil),
                            alarm.label, alarm.type, alarm.text, alarm.voice, alarm.intervalMs);
                } else if (alarm.triggerTime > 0L) {
                    long logicalTime = Math.max(alarm.triggerTime, now + offset + 1000L);
                    AlarmPreferences.scheduleAlarmClock(context, alarm.id, logicalTime,
                            alarm.label, alarm.type, alarm.text, alarm.voice, alarm.intervalMs);
                }
            } catch (Exception e) {
                Log.e(TAG, "Could not restore " + alarm.id, e);
            }
        }
    }
}
