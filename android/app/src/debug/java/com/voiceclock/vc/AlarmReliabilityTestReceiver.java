package com.voiceclock.vc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Shell-only debug helper for exercising the real delayed alarm backup in Doze. */
public final class AlarmReliabilityTestReceiver extends BroadcastReceiver {
    public static final String TEST_ID = "TEST_FORCED_DOZE_BACKUP";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String suppliedId = intent.getStringExtra("testId");
        String testId = suppliedId != null && suppliedId.matches("TEST_FORCED_DOZE_BACKUP_[0-9]+")
                ? suppliedId : TEST_ID;
        if ("overnight_start".equals(intent.getStringExtra("operation"))) {
            OvernightAlarmTest.schedule(context, System.currentTimeMillis() + 70000L);
            return;
        }
        if ("overnight_cleanup".equals(intent.getStringExtra("operation"))) {
            try {
                String id = new org.json.JSONObject(OvernightAlarmTest.read(context)).optString("id");
                if (id.startsWith(OvernightAlarmTest.PREFIX) && id.equals(suppliedId)) {
                    AlarmService.stopRinging(context, id);
                    AlarmPreferences.cancelAllAlarmIntents(context, id);
                    AlarmPreferences.permanentlyDeleteAlarm(context, id);
                    OvernightAlarmTest.clear(context);
                }
            } catch (Exception ignored) {}
            return;
        }
        if ("hold".equals(intent.getStringExtra("operation"))) {
            AlarmCpuProtectionService.startForNextAlarm(context);
        } else if ("release".equals(intent.getStringExtra("operation"))) {
            AlarmCpuProtectionService.stop(context);
        } else if ("cleanup".equals(intent.getStringExtra("operation"))) {
            AlarmService.stopRinging(context, testId);
            AlarmPreferences.cancelAllAlarmIntents(context, testId);
            AlarmPreferences.permanentlyDeleteAlarm(context, testId);
        } else if ("schedule".equals(intent.getStringExtra("operation"))
                || "primary".equals(intent.getStringExtra("operation"))
                || "guard_only".equals(intent.getStringExtra("operation"))
                || "backup_only".equals(intent.getStringExtra("operation"))) {
            long delay = Math.max(45000L, Math.min(600000L, intent.getLongExtra("delayMs", 45000L)));
            long at = System.currentTimeMillis() + delay;
            AlarmPreferences.saveAlarm(context, testId, at, "Doze test", "tts", "Alarm reliability test");
            AlarmPreferences.scheduleAlarmClock(context, testId, at, "Doze test", "tts",
                    "Alarm reliability test", "female_1", 0L);
            // The remaining idle-capable backup is due 15 seconds after the primary.
            if (!"primary".equals(intent.getStringExtra("operation"))) {
                AlarmPreferences.cancelPrimaryTrigger(context, testId);
            }
            if ("guard_only".equals(intent.getStringExtra("operation"))) {
                AlarmPreferences.cancelBackupTrigger(context, testId);
            } else if ("backup_only".equals(intent.getStringExtra("operation"))) {
                AlarmPreferences.cancelWakeGuard(context, testId);
            }
        }
    }
}
