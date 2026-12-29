package com.voiceclock.vc;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;
import java.util.List;

public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "VOICE_CLOCK_BOOT";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        Log.d(TAG, "Boot event received: " + action);

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED".equals(action)) {

            boolean isDeviceRestart = Intent.ACTION_BOOT_COMPLETED.equals(action)
                    || "android.intent.action.QUICKBOOT_POWERON".equals(action);
            if (isDeviceRestart && !AlarmPreferences.shouldRestoreAlarmsAfterRestart(context)) {
                Log.i(TAG, "Alarm restoration after restart is disabled by the user's setting");
                return;
            }

            List<AlarmPreferences.SavedAlarm> alarms = AlarmPreferences.getAlarms(context);
            AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (alarmManager == null) return;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                Log.w(TAG, "Exact alarm access is unavailable; pending events cannot be restored exactly yet");
                return;
            }

            long now = System.currentTimeMillis();
            boolean manualEnabled = AlarmPreferences.isManualTimeEnabled(context);
            long manualOffset = AlarmPreferences.getManualTimeOffset(context);

            for (AlarmPreferences.SavedAlarm al : alarms) {
                if (al == null || al.id == null || !AlarmPreferences.isAlarmActive(context, al.id)) {
                    continue;
                }
                if (al.snoozedUntil > 0) {
                    // Restore the snooze deadline, including ringing promptly if reboot passed it.
                    long snoozeTrigger = Math.max(now + 1000L, al.snoozedUntil);
                    AlarmPreferences.scheduleSnoozedAlarm(context, al.id, snoozeTrigger,
                            al.label, al.type, al.text, al.voice, al.intervalMs);
                    continue;
                }
                long physicalTrigger = manualEnabled ? (al.triggerTime - manualOffset) : al.triggerTime;
                if (physicalTrigger <= now) {
                    if (al.intervalMs > 0 || !"task".equals(al.type)) {
                        AlarmPreferences.rescheduleNextTrigger(context, al.id);
                    }
                    continue;
                }
                if (physicalTrigger > now) {
                    int reqCode = al.id.hashCode();

                    Intent showIntent = new Intent(context, AlarmActivity.class);
                    showIntent.setAction("com.voiceclock.vc.ACTION_ALARM_SHOW_" + al.id);
                    showIntent.putExtra("alarmId", al.id);
                    showIntent.putExtra("label", al.label);
                    showIntent.putExtra("type", al.type);
                    showIntent.putExtra("text", al.text);
                    showIntent.putExtra("voice", al.voice != null ? al.voice : "female_1");
                    if (al.audioUri != null) showIntent.putExtra("uri", al.audioUri);
                    showIntent.putExtra("mode", "task".equals(al.type) ? "task" : "alarm");
                    showIntent.putExtra("triggerTime", physicalTrigger);
                    showIntent.putExtra("intervalMs", al.intervalMs);
                    showIntent.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    );

                    android.os.Bundle optionsBundle = null;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        android.app.ActivityOptions options = android.app.ActivityOptions.makeBasic();
                        options.setPendingIntentCreatorBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                        optionsBundle = options.toBundle();
                    }

                    PendingIntent showPi = PendingIntent.getActivity(
                            context,
                            reqCode,
                            showIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE,
                            optionsBundle
                    );

                    Intent broadcastIntent = new Intent(context, AlarmReceiver.class);
                    broadcastIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                    broadcastIntent.setAction("com.voiceclock.vc.ACTION_ALARM_TRIGGER_" + al.id);
                    broadcastIntent.setPackage(context.getPackageName());
                    broadcastIntent.putExtra("alarmId", al.id);
                    broadcastIntent.putExtra("label", al.label);
                    broadcastIntent.putExtra("type", al.type);
                    broadcastIntent.putExtra("text", al.text);
                    broadcastIntent.putExtra("voice", al.voice != null ? al.voice : "female_1");
                    if (al.audioUri != null) broadcastIntent.putExtra("uri", al.audioUri);
                    broadcastIntent.putExtra("mode", "task".equals(al.type) ? "task" : "alarm");
                    broadcastIntent.putExtra("triggerTime", physicalTrigger);
                    broadcastIntent.putExtra("intervalMs", al.intervalMs);

                    PendingIntent broadcastPi = PendingIntent.getBroadcast(
                            context,
                            reqCode,
                            broadcastIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                    );

                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            AlarmManager.AlarmClockInfo clockInfo = new AlarmManager.AlarmClockInfo(physicalTrigger, showPi);
                            alarmManager.setAlarmClock(clockInfo, broadcastPi);
                        } else {
                            alarmManager.setExact(AlarmManager.RTC_WAKEUP, physicalTrigger, broadcastPi);
                        }
                            Log.d(TAG, "Rescheduled alarm " + al.id + " for: " + physicalTrigger);
                    } catch (Exception e) {
                        try {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, physicalTrigger, broadcastPi);
                            } else {
                                alarmManager.set(AlarmManager.RTC_WAKEUP, physicalTrigger, broadcastPi);
                            }
                        } catch (Exception ex) {
                            Log.e(TAG, "Failed to reschedule alarm fallback " + al.id, ex);
                        }
                    }
                }
            }
        }
    }
}
