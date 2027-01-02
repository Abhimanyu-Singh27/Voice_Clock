package com.voiceclock.vc;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public class AlarmPreferences {

    private static final String PREF_NAME = "VoiceClockPrefs";
    private static final String KEY_ALARMS = "saved_alarms";
    private static final String KEY_DELETED_ALARMS = "deleted_alarm_ids";

    public static class SavedAlarm {
        public String id;
        public long triggerTime;
        public long originalTriggerTime;
        public long currentScheduledTime;
        public long snoozedUntil;
        public String label;
        public String type;
        public String text;
        public String voice;
        public String audioUri;
        public String snoozeMode;
        public long intervalMs;
        public List<Integer> repeatDays = new ArrayList<>();
    }

    public static synchronized void saveAlarm(Context context, String id, long triggerTime, String label, String type, String text) {
        saveAlarm(context, id, triggerTime, label, type, text, "female_1", 0L);
    }

    public static synchronized void saveAlarm(Context context, String id, long triggerTime, String label, String type, String text, String voice) {
        saveAlarm(context, id, triggerTime, label, type, text, voice, 0L);
    }

    public static synchronized void saveAlarm(Context context, String id, long triggerTime, String label, String type, String text, String voice, long intervalMs) {
        saveAlarm(context, id, triggerTime, label, type, text, voice, intervalMs, null);
    }

    public static synchronized void saveAlarm(Context context, String id, long triggerTime, String label, String type, String text, String voice, long intervalMs, String audioUri) {
        if (context == null || id == null || id.trim().isEmpty()) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String jsonStr = prefs.getString(KEY_ALARMS, "[]");
            JSONArray arr = new JSONArray(jsonStr);

            JSONArray newArr = new JSONArray();
            String existingAudioUri = null;
            long lastDeliveredOccurrence = 0L;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if (id.equals(obj.optString("id"))) {
                    existingAudioUri = obj.optString("audioUri", null);
                    lastDeliveredOccurrence = obj.optLong("lastDeliveredOccurrence", 0L);
                } else {
                    newArr.put(obj);
                }
            }

            JSONObject newObj = new JSONObject();
            newObj.put("id", id);
            newObj.put("triggerTime", triggerTime);
            newObj.put("originalTriggerTime", triggerTime);
            newObj.put("currentScheduledTime", triggerTime);
            if (lastDeliveredOccurrence > 0L) newObj.put("lastDeliveredOccurrence", lastDeliveredOccurrence);
            newObj.put("label", label);
            newObj.put("type", type);
            newObj.put("text", text);
            newObj.put("voice", (voice != null && !voice.trim().isEmpty()) ? voice : "female_1");
            newObj.put("intervalMs", intervalMs);
            newObj.put("repeatDays", new JSONArray());
            String selectedAudioUri = audioUri;
            if (selectedAudioUri == null && ("upload".equalsIgnoreCase(type) || "file".equalsIgnoreCase(type))) {
                selectedAudioUri = existingAudioUri;
            }
            if (selectedAudioUri != null && !selectedAudioUri.trim().isEmpty()) {
                newObj.put("audioUri", selectedAudioUri);
            }
            newArr.put(newObj);

            // If this ID was previously marked as deleted, un-blacklist it now that user explicitly recreated it
            String deletedJson = prefs.getString(KEY_DELETED_ALARMS, "[]");
            JSONArray delArr = new JSONArray(deletedJson);
            JSONArray newDelArr = new JSONArray();
            for (int i = 0; i < delArr.length(); i++) {
                String dId = delArr.optString(i);
                if (!id.equals(dId)) {
                    newDelArr.put(dId);
                }
            }

            prefs.edit()
                    .putString(KEY_ALARMS, newArr.toString())
                    .putString(KEY_DELETED_ALARMS, newDelArr.toString())
                    .commit();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized void snoozeAlarm(Context context, String id, long newTriggerTime) {
        if (context == null || id == null) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String jsonStr = prefs.getString(KEY_ALARMS, "[]");
            JSONArray arr = new JSONArray(jsonStr);

            JSONArray newArr = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if (id.equals(obj.optString("id"))) {
                    // Snooze only changes the temporary deadline. Preserve both the current
                    // scheduled occurrence and the user-entered original time.
                    if (obj.optLong("originalTriggerTime", 0L) <= 0L) {
                        obj.put("originalTriggerTime", obj.optLong("triggerTime", 0L));
                    }
                    obj.put("snoozedUntil", newTriggerTime);
                    obj.put("snoozedAt", System.currentTimeMillis());
                }
                newArr.put(obj);
            }

            // Un-blacklist if present in deleted list so snooze trigger is guaranteed active
            String deletedJson = prefs.getString(KEY_DELETED_ALARMS, "[]");
            JSONArray delArr = new JSONArray(deletedJson);
            JSONArray newDelArr = new JSONArray();
            for (int i = 0; i < delArr.length(); i++) {
                String dId = delArr.optString(i);
                if (!id.equals(dId)) {
                    newDelArr.put(dId);
                }
            }

            prefs.edit()
                    .putString(KEY_ALARMS, newArr.toString())
                    .putString(KEY_DELETED_ALARMS, newDelArr.toString())
                    .commit();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized void setAlarmSnoozeMode(Context context, String id, String snoozeMode) {
        if (context == null || id == null || id.trim().isEmpty()) return;
        String normalizedMode = "from_now".equalsIgnoreCase(snoozeMode) ? "from_now" : "scheduled";
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            JSONArray alarms = new JSONArray(prefs.getString(KEY_ALARMS, "[]"));
            boolean changed = false;
            for (int i = 0; i < alarms.length(); i++) {
                JSONObject alarm = alarms.getJSONObject(i);
                if (id.equals(alarm.optString("id"))) {
                    alarm.put("snoozeMode", normalizedMode);
                    changed = true;
                    break;
                }
            }
            if (changed) prefs.edit().putString(KEY_ALARMS, alarms.toString()).commit();
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not save snooze mode for " + id, e);
        }
    }

    public static synchronized long getNextSnoozeTime(Context context, String id, long now, int defaultMinutes) {
        SavedAlarm saved = getAlarm(context, id);
        long interval = saved != null && saved.intervalMs > 0L
                ? saved.intervalMs
                : Math.max(1, defaultMinutes) * 60_000L;
        if (saved != null && "from_now".equalsIgnoreCase(saved.snoozeMode)) return now + interval;

        long anchor = 0L;
        if (saved != null) {
            anchor = saved.currentScheduledTime > 0L
                    ? saved.currentScheduledTime
                    : (saved.triggerTime > 0L ? saved.triggerTime : saved.originalTriggerTime);
        }
        if (anchor <= 0L) return now + interval;
        long elapsed = now - anchor;
        long steps = elapsed < 0L ? 1L : elapsed / interval + 1L;
        long next = anchor + steps * interval;
        if (saved != null && saved.repeatDays != null && !saved.repeatDays.isEmpty()) {
            java.util.Calendar calendar = java.util.Calendar.getInstance();
            while (true) {
                calendar.setTimeInMillis(next);
                int day = calendar.get(java.util.Calendar.DAY_OF_WEEK) - java.util.Calendar.SUNDAY;
                if (saved.repeatDays.contains(day)) break;
                next += interval;
            }
        }
        return next;
    }

    public static synchronized void clearSnooze(Context context, String id) {
        if (context == null || id == null || id.trim().isEmpty()) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String jsonStr = prefs.getString(KEY_ALARMS, "[]");
            JSONArray arr = new JSONArray(jsonStr);

            JSONArray newArr = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if (id.equals(obj.optString("id"))) {
                    obj.remove("snoozedUntil");
                }
                newArr.put(obj);
            }

            prefs.edit().putString(KEY_ALARMS, newArr.toString()).commit();
            Log.d("VOICE_CLOCK", "Cleared snooze state for alarm: " + id);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /** Deduplicate the primary alarm and its delayed backup across process restarts. */
    public static synchronized boolean claimDelivery(Context context, String id, long occurrence) {
        if (context == null || id == null || occurrence <= 0L) return true;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            JSONArray alarms = new JSONArray(prefs.getString(KEY_ALARMS, "[]"));
            for (int i = 0; i < alarms.length(); i++) {
                JSONObject alarm = alarms.getJSONObject(i);
                if (!id.equals(alarm.optString("id"))) continue;
                if (alarm.optLong("lastDeliveredOccurrence", 0L) == occurrence) return false;
                alarm.put("lastDeliveredOccurrence", occurrence);
                prefs.edit().putString(KEY_ALARMS, alarms.toString()).commit();
                return true;
            }
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not claim alarm delivery", e);
        }
        return true;
    }

    public static synchronized boolean isDeliveryClaimed(Context context, String id, long occurrence) {
        if (context == null || id == null || occurrence <= 0L) return false;
        try {
            String saved = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_ALARMS, "[]");
            JSONArray alarms = new JSONArray(saved);
            for (int i = 0; i < alarms.length(); i++) {
                JSONObject alarm = alarms.getJSONObject(i);
                if (id.equals(alarm.optString("id"))) return alarm.optLong("lastDeliveredOccurrence", 0L) == occurrence;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static synchronized void releaseDelivery(Context context, String id, long occurrence) {
        if (context == null || id == null) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            JSONArray alarms = new JSONArray(prefs.getString(KEY_ALARMS, "[]"));
            for (int i = 0; i < alarms.length(); i++) {
                JSONObject alarm = alarms.getJSONObject(i);
                if (id.equals(alarm.optString("id")) && alarm.optLong("lastDeliveredOccurrence", 0L) == occurrence) {
                    alarm.remove("lastDeliveredOccurrence");
                    prefs.edit().putString(KEY_ALARMS, alarms.toString()).commit();
                    return;
                }
            }
        } catch (Exception e) { Log.w("VOICE_CLOCK", "Could not release delivery", e); }
    }

    /** Records the scheduled occurrence that is currently ringing without changing its original time. */
    public static synchronized void markAlarmTriggered(Context context, String id, long scheduledOccurrence) {
        if (context == null || id == null || id.trim().isEmpty() || scheduledOccurrence <= 0L) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            JSONArray alarms = new JSONArray(prefs.getString(KEY_ALARMS, "[]"));
            boolean changed = false;
            for (int i = 0; i < alarms.length(); i++) {
                JSONObject alarm = alarms.getJSONObject(i);
                if (!id.equals(alarm.optString("id"))) continue;
                if (alarm.optLong("originalTriggerTime", 0L) <= 0L) {
                    alarm.put("originalTriggerTime", alarm.optLong("triggerTime", scheduledOccurrence));
                }
                alarm.put("currentScheduledTime", scheduledOccurrence);
                alarm.remove("snoozedUntil");
                changed = true;
                break;
            }
            if (changed) prefs.edit().putString(KEY_ALARMS, alarms.toString()).commit();
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not record active occurrence for " + id, e);
        }
    }

    public static synchronized void updateAlarmTrigger(Context context, String id, long nextTriggerTime) {
        if (context == null || id == null) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String jsonStr = prefs.getString(KEY_ALARMS, "[]");
            JSONArray arr = new JSONArray(jsonStr);

            JSONArray newArr = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if (id.equals(obj.optString("id"))) {
                    if (obj.optLong("originalTriggerTime", 0L) <= 0L) {
                        obj.put("originalTriggerTime", obj.optLong("triggerTime", 0L));
                    }
                    obj.put("triggerTime", nextTriggerTime);
                    obj.put("currentScheduledTime", nextTriggerTime);
                    obj.remove("snoozedUntil");
                }
                newArr.put(obj);
            }

            // Un-blacklist if present in deleted list
            String deletedJson = prefs.getString(KEY_DELETED_ALARMS, "[]");
            JSONArray delArr = new JSONArray(deletedJson);
            JSONArray newDelArr = new JSONArray();
            for (int i = 0; i < delArr.length(); i++) {
                String dId = delArr.optString(i);
                if (!id.equals(dId)) {
                    newDelArr.put(dId);
                }
            }

            prefs.edit()
                    .putString(KEY_ALARMS, newArr.toString())
                    .putString(KEY_DELETED_ALARMS, newDelArr.toString())
                    .commit();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized long rescheduleNextTrigger(Context context, String alarmId) {
        if (context == null || alarmId == null || alarmId.trim().isEmpty()) return 0L;
        SavedAlarm sa = getAlarm(context, alarmId);
        if (sa == null) return 0L;

        long nextTrigger;
        if (sa.intervalMs > 0) {
            nextTrigger = System.currentTimeMillis() + sa.intervalMs;
        } else if (sa.repeatDays == null || sa.repeatDays.isEmpty()) {
            // A one-time alarm or task is complete after Dismiss. Do not turn it
            // into a daily event by rescheduling it for tomorrow.
            cancelAllAlarmIntents(context, alarmId);
            permanentlyDeleteAlarm(context, alarmId);
            AlarmNotificationHelper.cancelAlarmNotification(context, alarmId);
            return 0L;
        } else if (sa.repeatDays != null && !sa.repeatDays.isEmpty()) {
            java.util.Calendar base = java.util.Calendar.getInstance();
            long baseTime = sa.originalTriggerTime > 0L ? sa.originalTriggerTime : sa.triggerTime;
            base.setTimeInMillis(baseTime > 0L ? baseTime : System.currentTimeMillis());
            int hour = base.get(java.util.Calendar.HOUR_OF_DAY);
            int minute = base.get(java.util.Calendar.MINUTE);
            java.util.Calendar next = java.util.Calendar.getInstance();
            next.set(java.util.Calendar.HOUR_OF_DAY, hour);
            next.set(java.util.Calendar.MINUTE, minute);
            next.set(java.util.Calendar.SECOND, 0);
            next.set(java.util.Calendar.MILLISECOND, 0);
            if (next.getTimeInMillis() <= System.currentTimeMillis() + 5000L) {
                next.add(java.util.Calendar.DAY_OF_YEAR, 1);
            }
            for (int attempts = 0; attempts < 7; attempts++) {
                int dayIndex = next.get(java.util.Calendar.DAY_OF_WEEK) - java.util.Calendar.SUNDAY;
                if (sa.repeatDays.contains(dayIndex)) break;
                next.add(java.util.Calendar.DAY_OF_YEAR, 1);
            }
            nextTrigger = next.getTimeInMillis();
        } else {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(sa.triggerTime > 0 ? sa.triggerTime : System.currentTimeMillis());
            int h = cal.get(java.util.Calendar.HOUR_OF_DAY);
            int m = cal.get(java.util.Calendar.MINUTE);
            java.util.Calendar next = java.util.Calendar.getInstance();
            next.set(java.util.Calendar.HOUR_OF_DAY, h);
            next.set(java.util.Calendar.MINUTE, m);
            next.set(java.util.Calendar.SECOND, 0);
            next.set(java.util.Calendar.MILLISECOND, 0);
            if (next.getTimeInMillis() <= System.currentTimeMillis() + 5000L) {
                next.add(java.util.Calendar.DAY_OF_YEAR, 1);
            }
            nextTrigger = next.getTimeInMillis();
        }
        updateAlarmTrigger(context, alarmId, nextTrigger);
        scheduleAlarmClock(context, alarmId, nextTrigger, sa.label, sa.type, sa.text, sa.voice, sa.intervalMs);
        Log.d("VOICE_CLOCK", "rescheduleNextTrigger: Rescheduled alarm " + alarmId + " for timestamp: " + nextTrigger + " (intervalMs=" + sa.intervalMs + ")");
        return nextTrigger;
    }

    public static synchronized void permanentlyDeleteAlarm(Context context, String id) {
        if (context == null || id == null || id.trim().isEmpty()) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);

            // 1. Remove from active saved alarms
            String jsonStr = prefs.getString(KEY_ALARMS, "[]");
            JSONArray arr = new JSONArray(jsonStr);
            JSONArray newArr = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if (!id.equals(obj.optString("id"))) {
                    newArr.put(obj);
                }
            }

            // 2. Add to deleted blacklist (keep up to 300 entries to prevent infinite memory growth)
            String deletedJson = prefs.getString(KEY_DELETED_ALARMS, "[]");
            JSONArray delArr = new JSONArray(deletedJson);
            JSONArray newDelArr = new JSONArray();
            newDelArr.put(id);
            for (int i = 0; i < delArr.length() && newDelArr.length() < 300; i++) {
                String oldId = delArr.optString(i);
                if (!id.equals(oldId)) {
                    newDelArr.put(oldId);
                }
            }

            SharedPreferences.Editor editor = prefs.edit();
            editor.putString(KEY_ALARMS, newArr.toString());
            editor.putString(KEY_DELETED_ALARMS, newDelArr.toString());

            // 3. Clear pending action if it corresponds to this alarm
            String pendingActionStr = prefs.getString(KEY_PENDING_ACTION, null);
            if (pendingActionStr != null && pendingActionStr.contains(id)) {
                editor.remove(KEY_PENDING_ACTION);
            }

            editor.commit();
            AlarmCpuProtectionService.reconcile();
            Log.d("VOICE_CLOCK", "Permanently deleted and blacklisted alarm: " + id);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized void removeAlarm(Context context, String id) {
        permanentlyDeleteAlarm(context, id);
    }

    public static synchronized boolean isAlarmPermanentlyDeleted(Context context, String id) {
        if (context == null || id == null || id.trim().isEmpty()) return false;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String deletedJson = prefs.getString(KEY_DELETED_ALARMS, "[]");
            JSONArray delArr = new JSONArray(deletedJson);
            for (int i = 0; i < delArr.length(); i++) {
                if (id.equals(delArr.optString(i))) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static synchronized boolean isAlarmActive(Context context, String id) {
        if (context == null || id == null || id.trim().isEmpty()) return false;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String jsonStr = prefs.getString(KEY_ALARMS, "[]");
            JSONArray arr = new JSONArray(jsonStr);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                if (id.equals(obj.optString("id"))) {
                    return true;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    public static void cancelAllAlarmIntents(Context context, String alarmId) {
        if (context == null || alarmId == null || alarmId.trim().isEmpty()) return;
        try {
            AlarmTriggerQueue.remove(context, alarmId);
            cancelBackupTrigger(context, alarmId);
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            int reqCode = alarmId.hashCode();

            int[] codes = new int[]{ reqCode, reqCode + 3000, reqCode + 2000, reqCode + 50000 };
            String[] actions = new String[]{
                    "com.voiceclock.vc.ACTION_ALARM_SHOW_" + alarmId,
                    "com.voiceclock.vc.ACTION_ALARM_TRIGGER_" + alarmId,
                    "com.voiceclock.vc.ACTION_ALARM_PREWAKE_" + alarmId,
                    "com.voiceclock.vc.ACTION_SNOOZE_" + alarmId,
                    "com.voiceclock.vc.ACTION_ALARM_RING_" + alarmId,
                    "com.voiceclock.vc.ACTION_DISMISS_" + alarmId
            };

            if (am != null) {
                // Cancel all Activity PendingIntents
                for (int code : codes) {
                    for (String act : actions) {
                        try {
                            Intent showIntent = new Intent(context, AlarmActivity.class);
                            if (act != null) showIntent.setAction(act);
                            PendingIntent pi = PendingIntent.getActivity(
                                    context,
                                    code,
                                    showIntent,
                                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                            );
                            am.cancel(pi);
                            pi.cancel();
                        } catch (Exception ignored) {}
                    }
                }

                // Cancel all Broadcast PendingIntents
                for (int code : codes) {
                    for (String act : actions) {
                        try {
                            Intent bIntent = new Intent(context, AlarmReceiver.class);
                            if (act != null) bIntent.setAction(act);
                            bIntent.setPackage(context.getPackageName());
                            PendingIntent pi = PendingIntent.getBroadcast(
                                    context,
                                    code,
                                    bIntent,
                                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                            );
                            am.cancel(pi);
                            pi.cancel();
                        } catch (Exception ignored) {}
                    }
                }

                // Cancel all Service PendingIntents
                for (int code : codes) {
                    try {
                        Intent sIntent = new Intent(context, AlarmService.class);
                        sIntent.setAction("START_ALARM");
                        PendingIntent pi = PendingIntent.getService(
                                context,
                                code,
                                sIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                        );
                        am.cancel(pi);
                        pi.cancel();
                    } catch (Exception ignored) {}
                }
            }

            // Cancel any system notifications for this alarm
            try {
                NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    nm.cancel(AlarmNotificationHelper.NOTIFICATION_ID);
                    nm.cancel(reqCode);
                    nm.cancel(reqCode + 50000);
                }
            } catch (Exception ignored) {}

            // Stop AlarmService if it is currently ringing for this alarm
            AlarmService.stopRinging(context, alarmId);
            AlarmWakeGuardService.cancel(alarmId);

            // Broadcast to dismiss AlarmActivity if currently visible
            try {
                Intent dismissAct = new Intent("com.voiceclock.vc.ACTION_DISMISS_ALARM_ACTIVITY");
                dismissAct.putExtra("alarmId", alarmId);
                dismissAct.setPackage(context.getPackageName());
                context.sendBroadcast(dismissAct);
            } catch (Exception ignored) {}

            Log.d("VOICE_CLOCK", "Exhaustively canceled all AlarmManager intents and notifications for " + alarmId);
        } catch (Exception e) {
            Log.e("VOICE_CLOCK", "Error in cancelAllAlarmIntents for " + alarmId, e);
        }
    }

    public static void scheduleAlarmClock(
            Context context,
            String alarmId,
            long triggerAtMillis,
            String label,
            String type,
            String text,
            String voice,
            long intervalMs
    ) {
        scheduleAlarmClock(context, alarmId, triggerAtMillis, label, type, text, voice, intervalMs, false);
    }

    public static void scheduleSnoozedAlarm(
            Context context, String alarmId, long triggerAtMillis, String label,
            String type, String text, String voice, long intervalMs
    ) {
        // Snooze is an elapsed delay measured against the phone clock, independent of manual time.
        scheduleAlarmClock(context, alarmId, triggerAtMillis, label, type, text, voice, intervalMs, true);
    }

    private static void scheduleAlarmClock(
            Context context, String alarmId, long triggerAtMillis, String label,
            String type, String text, String voice, long intervalMs, boolean physicalTime
    ) {
        if (context == null || alarmId == null || alarmId.trim().isEmpty()) return;
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            AlarmHealthLog.record(context, "exact_permission_denied", alarmId, triggerAtMillis);
            Log.e("VOICE_CLOCK", "Exact alarm access denied for " + alarmId);
            warnSchedulingUnavailable(context);
            return;
        }

        long physicalTrigger = triggerAtMillis;
        if (!physicalTime && isManualTimeEnabled(context)) {
            physicalTrigger -= getManualTimeOffset(context);
        }
        // Start task delivery one second before the requested deadline. This
        // small task-only lead is intended to absorb receiver/service startup
        // latency while staying inside the user's two-second early tolerance.
        long scheduledTrigger = physicalTrigger;
        if ("task".equalsIgnoreCase(type)) {
            scheduledTrigger = Math.max(System.currentTimeMillis(), physicalTrigger - 1000L);
        }
        cancelWakeGuard(context, alarmId);
        cancelBackupTrigger(context, alarmId);

        final String selectedVoice = (voice != null && !voice.trim().isEmpty()) ? voice : "female_1";
        int reqCode = alarmId.hashCode();

        // The system's next-alarm affordance opens the app without starting
        // the ringing screen before the alarm is due.
        Intent showIntent = new Intent(context, MainActivity.class);
        showIntent.setAction("com.voiceclock.vc.ACTION_ALARM_SHOW_" + alarmId);
        showIntent.putExtra("alarmId", alarmId);
        showIntent.putExtra("triggerTime", physicalTrigger);
        showIntent.putExtra("isSnoozedTrigger", physicalTime);
        showIntent.putExtra("label", label);
        showIntent.putExtra("type", type);
        showIntent.putExtra("text", text);
        showIntent.putExtra("voice", selectedVoice);
        SavedAlarm savedAlarm = getAlarm(context, alarmId);
        if (savedAlarm != null && savedAlarm.audioUri != null) showIntent.putExtra("uri", savedAlarm.audioUri);
        if (savedAlarm != null) showIntent.putExtra("snoozeMode", savedAlarm.snoozeMode);
        showIntent.putExtra("mode", "task".equals(type) ? "task" : "alarm");
        showIntent.putExtra("intervalMs", intervalMs);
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
            options.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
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
        broadcastIntent.setAction("com.voiceclock.vc.ACTION_ALARM_TRIGGER_" + alarmId);
        broadcastIntent.setPackage(context.getPackageName());
        broadcastIntent.putExtra("alarmId", alarmId);
        broadcastIntent.putExtra("triggerTime", physicalTrigger);
        broadcastIntent.putExtra("isSnoozedTrigger", physicalTime);
        broadcastIntent.putExtra("label", label);
        broadcastIntent.putExtra("type", type);
        broadcastIntent.putExtra("text", text);
        broadcastIntent.putExtra("voice", selectedVoice);
        if (savedAlarm != null && savedAlarm.audioUri != null) broadcastIntent.putExtra("uri", savedAlarm.audioUri);
        if (savedAlarm != null) broadcastIntent.putExtra("snoozeMode", savedAlarm.snoozeMode);
        broadcastIntent.putExtra("mode", "task".equals(type) ? "task" : "alarm");
        broadcastIntent.putExtra("intervalMs", intervalMs);

        PendingIntent broadcastPi = PendingIntent.getBroadcast(
                context,
                reqCode,
                broadcastIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AlarmManager.AlarmClockInfo clockInfo = new AlarmManager.AlarmClockInfo(scheduledTrigger, showPi);
                alarmManager.setAlarmClock(clockInfo, broadcastPi);
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, scheduledTrigger, broadcastPi);
            }
            AlarmHealthLog.record(context, "scheduled", alarmId, scheduledTrigger);
            Log.d("VOICE_CLOCK", "Successfully scheduled setAlarmClock for " + alarmId + " at " + scheduledTrigger
                    + " (requested=" + physicalTrigger + ")");
        } catch (SecurityException se) {
            Log.e("VOICE_CLOCK", "SecurityException during setAlarmClock for " + alarmId + ": ", se);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, scheduledTrigger, broadcastPi);
                } else {
                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, scheduledTrigger, broadcastPi);
                }
            } catch (Exception e1) {
                AlarmHealthLog.record(context, "schedule_failed", alarmId, scheduledTrigger);
                Log.e("VOICE_CLOCK", "Exact alarm scheduling failed for " + alarmId + "; event remains saved for recovery", e1);
                warnSchedulingUnavailable(context);
            }
        }

        // The backup is also an alarm-clock request. Unlike allow-while-idle
        // alarms, alarm clocks are not subject to the per-app idle frequency
        // limit. Both carry the same occurrence and are deduplicated on receipt.
        Intent backup = new Intent(broadcastIntent);
        backup.setAction("com.voiceclock.vc.ACTION_ALARM_BACKUP_" + alarmId);
        PendingIntent backupPi = PendingIntent.getBroadcast(context, reqCode, backup,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            long backupTime = scheduledTrigger + 15000L;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAlarmClock(new AlarmManager.AlarmClockInfo(backupTime, showPi), backupPi);
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, backupTime, backupPi);
            }
        } catch (Exception e) {
            AlarmHealthLog.record(context, "backup_schedule_failed", alarmId, scheduledTrigger);
            Log.w("VOICE_CLOCK", "Could not schedule backup for " + alarmId, e);
        }
        // Prepare a short-lived local fallback before the alarm. Android may
        // defer this request too, so the primary and backup remain scheduled.
        long now = System.currentTimeMillis();
        if (physicalTrigger - now >= 5000L) {
            Intent prewake = new Intent(broadcastIntent)
                    .setAction("com.voiceclock.vc.ACTION_ALARM_PREWAKE_" + alarmId)
                    .putExtra("deliveryTime", physicalTrigger + 15000L);
            PendingIntent guardPi = PendingIntent.getBroadcast(context, reqCode + 3000, prewake,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            long prepareAt = Math.max(now + 1000L,
                    physicalTrigger - AlarmWakeGuardService.PREWAKE_WINDOW_MS);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, prepareAt, guardPi);
                } else {
                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, prepareAt, guardPi);
                }
                AlarmHealthLog.record(context, "wake_guard_scheduled", alarmId, prepareAt);
            } catch (Exception e) {
                guardPi.cancel();
                AlarmHealthLog.record(context, "wake_guard_schedule_failed", alarmId, physicalTrigger);
                Log.w("VOICE_CLOCK", "Could not schedule wake guard", e);
            }
        }
        AlarmCpuProtectionService.reconcile();

    }

    public static void cancelBackupTrigger(Context context, String id) {
        cancelBackupAction(context, id, "com.voiceclock.vc.ACTION_ALARM_BACKUP_");
    }

    private static void cancelBackupAction(Context context, String id, String action) {
        if (context == null || id == null) return;
        Intent intent = new Intent(context, AlarmReceiver.class);
        intent.setAction(action + id);
        intent.setPackage(context.getPackageName());
        PendingIntent pi = PendingIntent.getBroadcast(context, id.hashCode(), intent,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pi != null) {
            AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (manager != null) manager.cancel(pi);
            pi.cancel();
        }
    }

    private static void warnSchedulingUnavailable(Context context) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                android.widget.Toast.makeText(context.getApplicationContext(),
                        "Exact alarms are unavailable. Allow Alarms & reminders in Android settings.",
                        android.widget.Toast.LENGTH_LONG).show());
    }

    public static void cancelWakeGuard(Context context, String alarmId) {
        if (context == null || alarmId == null || alarmId.trim().isEmpty()) return;
        try {
            Intent guardIntent = new Intent(context, AlarmReceiver.class);
            guardIntent.setAction("com.voiceclock.vc.ACTION_ALARM_PREWAKE_" + alarmId);
            guardIntent.setPackage(context.getPackageName());
            PendingIntent guardPi = PendingIntent.getBroadcast(
                    context, alarmId.hashCode() + 3000, guardIntent,
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
            );
            if (guardPi != null) {
                AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
                if (am != null) am.cancel(guardPi);
                guardPi.cancel();
            }
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not cancel wake guard for " + alarmId, e);
        }
        AlarmWakeGuardService.cancel(alarmId);
    }

    public static void cancelPrimaryTrigger(Context context, String alarmId) {
        if (context == null || alarmId == null || alarmId.trim().isEmpty()) return;
        try {
            Intent triggerIntent = new Intent(context, AlarmReceiver.class);
            triggerIntent.setAction("com.voiceclock.vc.ACTION_ALARM_TRIGGER_" + alarmId);
            triggerIntent.setPackage(context.getPackageName());
            PendingIntent triggerPi = PendingIntent.getBroadcast(
                    context, alarmId.hashCode(), triggerIntent,
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
            );
            if (triggerPi != null) {
                AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
                if (am != null) am.cancel(triggerPi);
                triggerPi.cancel();
            }
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not cancel primary duplicate trigger for " + alarmId, e);
        }
    }

    public static synchronized void setRepeatDays(Context context, String alarmId, String repeatDaysJson) {
        if (context == null || alarmId == null || alarmId.trim().isEmpty()) return;
        try {
            JSONArray days = new JSONArray(repeatDaysJson == null || repeatDaysJson.trim().isEmpty()
                    ? "[]" : repeatDaysJson);
            JSONArray alarms = new JSONArray(context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_ALARMS, "[]"));
            boolean changed = false;
            for (int i = 0; i < alarms.length(); i++) {
                JSONObject alarm = alarms.getJSONObject(i);
                if (!alarmId.equals(alarm.optString("id"))) continue;
                alarm.put("repeatDays", days);
                if (alarm.optLong("originalTriggerTime", 0L) <= 0L) {
                    alarm.put("originalTriggerTime", alarm.optLong("triggerTime", 0L));
                }
                changed = true;
                break;
            }
            if (changed) {
                context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                        .putString(KEY_ALARMS, alarms.toString()).commit();
            }
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not save repeat days for " + alarmId, e);
        }
    }

    public static synchronized String getAlarmsJson(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_ALARMS, "[]");
    }

    private static final String KEY_PENDING_ACTION = "pending_alarm_action";

    public static synchronized void recordPendingAction(Context context, String alarmId, String action) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            JSONObject obj = new JSONObject();
            obj.put("alarmId", alarmId);
            obj.put("action", action);
            obj.put("timestamp", System.currentTimeMillis());
            prefs.edit().putString(KEY_PENDING_ACTION, obj.toString()).apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized String consumePendingAction(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String actionStr = prefs.getString(KEY_PENDING_ACTION, null);
            if (actionStr != null) {
                prefs.edit().remove(KEY_PENDING_ACTION).apply();
                return actionStr;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    public static synchronized List<SavedAlarm> getAlarms(Context context) {
        List<SavedAlarm> list = new ArrayList<>();
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String jsonStr = prefs.getString(KEY_ALARMS, "[]");
            JSONArray arr = new JSONArray(jsonStr);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                SavedAlarm a = new SavedAlarm();
                a.id = obj.optString("id");
                a.triggerTime = obj.optLong("triggerTime");
                a.originalTriggerTime = obj.optLong("originalTriggerTime", a.triggerTime);
                a.currentScheduledTime = obj.optLong("currentScheduledTime", a.triggerTime);
                a.snoozedUntil = obj.optLong("snoozedUntil", 0);
                a.label = obj.optString("label");
                a.type = obj.optString("type");
                a.text = obj.optString("text");
                a.voice = obj.optString("voice", "female_1");
                a.audioUri = obj.optString("audioUri", null);
                a.snoozeMode = obj.optString("snoozeMode", "scheduled");
                a.intervalMs = obj.optLong("intervalMs", 0);
                JSONArray repeatDays = obj.optJSONArray("repeatDays");
                if (repeatDays != null) {
                    for (int dayIndex = 0; dayIndex < repeatDays.length(); dayIndex++) {
                        int day = repeatDays.optInt(dayIndex, -1);
                        if (day >= 0 && day <= 6 && !a.repeatDays.contains(day)) {
                            a.repeatDays.add(day);
                        }
                    }
                }
                list.add(a);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return list;
    }

    public static synchronized SavedAlarm getAlarm(Context context, String id) {
        if (id == null) return null;
        List<SavedAlarm> alarms = getAlarms(context);
        for (SavedAlarm sa : alarms) {
            if (id.equals(sa.id)) return sa;
        }
        return null;
    }

    private static final String KEY_VOLUME_ACTION = "volume_button_action";
    private static final String KEY_POWER_ACTION = "power_button_action";
    private static final String KEY_TIMER_VIBRATE = "timer_vibrate";
    private static final String KEY_SNOOZE_DURATION = "snooze_duration";
    private static final String KEY_SILENCE_AFTER = "silence_after";
    private static final String KEY_ALARM_VOLUME = "alarm_volume";
    private static final String KEY_GRADUAL_VOLUME = "gradual_volume";
    private static final String KEY_TIMER_SOUND = "timer_sound";
    private static final String KEY_RESTORE_ALARMS_AFTER_RESTART = "restore_alarms_after_restart";
    private static final String KEY_TIMEZONE_IANA = "timezone_iana";
    private static final String KEY_MANUAL_TIME_OFFSET = "manual_time_offset";
    private static final String KEY_MANUAL_TIME_ENABLED = "manual_time_enabled";

    public static synchronized void syncHardwareSettings(
            Context context,
            String volumeAction,
            String powerAction,
            boolean timerVibrate,
            int snoozeDuration
    ) {
        syncAllSettings(context, volumeAction, powerAction, timerVibrate, snoozeDuration, -1, -1, -1, null, null, 0, false);
    }

    public static synchronized void syncAllSettings(
            Context context,
            String volumeAction,
            String powerAction,
            boolean timerVibrate,
            int snoozeDuration,
            int silenceAfterSeconds,
            int alarmVolume,
            int gradualVolumeSeconds,
            String timerSound,
            String timezoneIana,
            long manualTimeOffset,
            boolean manualTimeEnabled
    ) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = prefs.edit();
            if (volumeAction != null) editor.putString(KEY_VOLUME_ACTION, volumeAction);
            if (powerAction != null) editor.putString(KEY_POWER_ACTION, powerAction);
            editor.putBoolean(KEY_TIMER_VIBRATE, timerVibrate);
            if (snoozeDuration > 0) editor.putInt(KEY_SNOOZE_DURATION, snoozeDuration);
            if (silenceAfterSeconds >= 0 || silenceAfterSeconds == -1) editor.putInt(KEY_SILENCE_AFTER, silenceAfterSeconds);
            if (alarmVolume >= 0) editor.putInt(KEY_ALARM_VOLUME, alarmVolume);
            if (gradualVolumeSeconds >= 0) editor.putInt(KEY_GRADUAL_VOLUME, gradualVolumeSeconds);
            if (timerSound != null) editor.putString(KEY_TIMER_SOUND, timerSound);
            if (timezoneIana != null) editor.putString(KEY_TIMEZONE_IANA, timezoneIana);
            editor.putLong(KEY_MANUAL_TIME_OFFSET, manualTimeOffset);
            editor.putBoolean(KEY_MANUAL_TIME_ENABLED, manualTimeEnabled);
            editor.apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized String getVolumeButtonAction(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_VOLUME_ACTION, "Remind me later");
    }

    public static synchronized String getPowerButtonAction(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_POWER_ACTION, "Dismiss");
    }

    public static synchronized boolean isTimerVibrate(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_TIMER_VIBRATE, true);
    }

    public static synchronized int getSnoozeDuration(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_SNOOZE_DURATION, 10);
    }

    public static synchronized int getSilenceAfter(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_SILENCE_AFTER, -1); // Ring until explicitly stopped by default
    }

    public static synchronized int getAlarmVolume(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_ALARM_VOLUME, 80); // default 80%
    }

    public static synchronized int getGradualVolumeSeconds(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_GRADUAL_VOLUME, 0); // default 0 (Off)
    }

    public static synchronized String getTimerSound(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_TIMER_SOUND, "Om Namo Bhagavate Vasudevaya _ Mahavatar Narsimha Ringtone Download - MobCup.Com.Co");
    }

    public static synchronized void setRestoreAlarmsAfterRestart(Context context, boolean enabled) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_RESTORE_ALARMS_AFTER_RESTART, enabled).apply();
    }

    public static synchronized boolean shouldRestoreAlarmsAfterRestart(Context context) {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_RESTORE_ALARMS_AFTER_RESTART, true);
    }

    public static synchronized String getTimezoneIana(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_TIMEZONE_IANA, "Asia/Kolkata");
    }

    public static synchronized long getManualTimeOffset(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getLong(KEY_MANUAL_TIME_OFFSET, 0L);
    }

    public static synchronized boolean isManualTimeEnabled(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_MANUAL_TIME_ENABLED, false);
    }

    public static synchronized String getAppLanguage(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getString("app_language", "en");
    }

    public static synchronized void setAppLanguage(Context context, String lang) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString("app_language", lang != null ? lang : "en").apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized boolean isBatteryOptimizationAllowed(Context context) {
        if (context == null) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean("battery_optimization_allowed", false);
    }

    public static synchronized void setBatteryOptimizationAllowed(Context context, boolean allowed) {
        if (context == null) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            prefs.edit()
                    .putBoolean("battery_optimization_allowed", allowed)
                    .putBoolean("battery_optimization_prompted", true)
                    .apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized boolean hasPromptedBatteryOptimization(Context context) {
        if (context == null) return true;
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        // Older installs that already recorded an allowance have completed setup.
        if (prefs.getBoolean("battery_optimization_prompted", false)
                || prefs.getBoolean("battery_optimization_allowed", false)) return true;

        // If this is an app update, do not show a first-install setup prompt again.
        if (!prefs.contains("battery_optimization_prompted")) {
            try {
                android.content.pm.PackageInfo packageInfo = context.getPackageManager()
                        .getPackageInfo(context.getPackageName(), 0);
                if (packageInfo.lastUpdateTime > packageInfo.firstInstallTime) {
                    markBatteryOptimizationPrompted(context);
                    return true;
                }
            } catch (Exception ignored) {}
        }
        return false;
    }

    public static synchronized void markBatteryOptimizationPrompted(Context context) {
        if (context == null) return;
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean("battery_optimization_prompted", true)
                .apply();
    }

    public static synchronized void clearBrevoConfig(Context context) {
        if (context == null) return;
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .remove("brevo_api_key")
                .remove("brevo_sender_email")
                .remove("brevo_sender_name")
                .apply();
    }

    public static synchronized void saveVcAccount(Context context, String accountJson) {
        if (context == null) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            if (accountJson != null && !accountJson.trim().isEmpty()) {
                prefs.edit().putString("vc_account_json", accountJson.trim()).apply();
            } else {
                prefs.edit().remove("vc_account_json").apply();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static synchronized String getVcAccount(Context context) {
        if (context == null) return "";
        try {
            return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString("vc_account_json", "");
        } catch (Exception e) {
            return "";
        }
    }
}
