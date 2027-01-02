package com.voiceclock.vc;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Keeps simultaneous alarm and task triggers ordered until each one is dismissed or snoozed. */
public final class AlarmTriggerQueue {
    private static final String PREFS = "VoiceClockPrefs";
    private static final String KEY_QUEUE = "pending_alarm_trigger_queue";
    private static final long MATCH_WINDOW_MS = 2000L;

    private AlarmTriggerQueue() {}

    public static synchronized void enqueueDueAlarms(Context context, Intent firedIntent) {
        if (context == null || firedIntent == null) return;
        long firedAt = firedIntent.getLongExtra("triggerTime", 0L);
        String firedId = firedIntent.getStringExtra("alarmId");
        List<AlarmPreferences.SavedAlarm> saved = AlarmPreferences.getAlarms(context);
        boolean added = false;
        for (int i = 0; i < saved.size(); i++) {
            AlarmPreferences.SavedAlarm alarm = saved.get(i);
            long occurrence = alarm.snoozedUntil > 0L ? alarm.snoozedUntil
                    : (alarm.currentScheduledTime > 0L ? alarm.currentScheduledTime : alarm.triggerTime);
            if (occurrence <= 0L || firedAt <= 0L || Math.abs(occurrence - firedAt) > MATCH_WINDOW_MS) continue;
            if (AlarmPreferences.isAlarmPermanentlyDeleted(context, alarm.id)) continue;
            enqueue(context, alarm, occurrence, i);
            added = true;
        }

        // Preserve unexpected/direct receiver triggers even when their record is not available.
        if (!added && firedId != null) {
            AlarmPreferences.SavedAlarm alarm = AlarmPreferences.getAlarm(context, firedId);
            if (alarm != null) enqueue(context, alarm, firedAt > 0L ? firedAt : alarm.triggerTime, saved.size());
            else enqueueFallback(context, firedIntent, saved.size());
        }
    }

    public static synchronized void enqueueIntent(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String id = intent.getStringExtra("alarmId");
        List<AlarmPreferences.SavedAlarm> saved = AlarmPreferences.getAlarms(context);
        AlarmPreferences.SavedAlarm alarm = null;
        int order = saved.size();
        if (id != null) {
            for (int i = 0; i < saved.size(); i++) {
                if (id.equals(saved.get(i).id)) {
                    alarm = saved.get(i);
                    order = i;
                    break;
                }
            }
        }
        if (alarm != null) {
            enqueue(context, alarm, intent.getLongExtra("triggerTime", alarm.triggerTime), order);
        } else {
            enqueueFallback(context, intent, order);
        }
    }

    private static void enqueue(Context context, AlarmPreferences.SavedAlarm alarm, long occurrence, int order) {
        if (alarm == null || alarm.id == null || alarm.id.trim().isEmpty()) return;
        try {
            JSONArray queue = readQueue(context);
            for (int i = 0; i < queue.length(); i++) {
                JSONObject item = queue.optJSONObject(i);
                if (item != null && alarm.id.equals(item.optString("id"))) return;
            }
            JSONObject item = new JSONObject();
            item.put("id", alarm.id);
            item.put("type", alarm.type);
            item.put("label", alarm.label);
            item.put("text", alarm.text);
            item.put("voice", alarm.voice);
            item.put("uri", alarm.audioUri);
            item.put("intervalMs", alarm.intervalMs);
            item.put("triggerTime", occurrence);
            item.put("order", Math.max(0, order));
            queue.put(item);
            writeQueue(context, sort(queue));
        } catch (Exception e) {
            Log.e("VOICE_CLOCK", "Could not queue alarm " + alarm.id, e);
        }
    }

    private static void enqueueFallback(Context context, Intent intent, int order) {
        String id = intent.getStringExtra("alarmId");
        if (id == null || id.trim().isEmpty()) return;
        try {
            JSONArray queue = readQueue(context);
            for (int i = 0; i < queue.length(); i++) {
                JSONObject item = queue.optJSONObject(i);
                if (item != null && id.equals(item.optString("id"))) return;
            }
            JSONObject item = new JSONObject();
            item.put("id", id);
            item.put("type", intent.getStringExtra("type"));
            item.put("label", intent.getStringExtra("label"));
            item.put("text", intent.getStringExtra("text"));
            item.put("voice", intent.getStringExtra("voice"));
            item.put("uri", intent.getStringExtra("uri"));
            item.put("intervalMs", intent.getLongExtra("intervalMs", 0L));
            item.put("triggerTime", intent.getLongExtra("triggerTime", System.currentTimeMillis()));
            item.put("order", Math.max(0, order));
            queue.put(item);
            writeQueue(context, sort(queue));
        } catch (Exception e) {
            Log.e("VOICE_CLOCK", "Could not queue direct trigger " + id, e);
        }
    }

    public static synchronized boolean contains(Context context, String id) {
        if (context == null || id == null) return false;
        JSONArray queue = readQueue(context);
        for (int i = 0; i < queue.length(); i++) {
            JSONObject item = queue.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) return true;
        }
        return false;
    }

    public static synchronized Intent peekNext(Context context) {
        if (context == null) return null;
        JSONArray queue = sort(readQueue(context));
        if (queue.length() == 0) return null;
        JSONObject item = queue.optJSONObject(0);
        if (item == null) return null;
        Intent intent = new Intent(context, AlarmService.class);
        intent.setAction("START_ALARM");
        intent.putExtra("alarmId", item.optString("id"));
        intent.putExtra("type", item.optString("type"));
        intent.putExtra("label", item.optString("label"));
        intent.putExtra("text", item.optString("text"));
        intent.putExtra("voice", item.optString("voice", "female_1"));
        intent.putExtra("uri", item.optString("uri"));
        intent.putExtra("intervalMs", item.optLong("intervalMs", 0L));
        intent.putExtra("triggerTime", item.optLong("triggerTime", 0L));
        return intent;
    }

    public static synchronized void remove(Context context, String id) {
        if (context == null || id == null || id.trim().isEmpty()) return;
        JSONArray queue = readQueue(context);
        JSONArray remaining = new JSONArray();
        for (int i = 0; i < queue.length(); i++) {
            JSONObject item = queue.optJSONObject(i);
            if (item != null && !id.equals(item.optString("id"))) remaining.put(item);
        }
        writeQueue(context, remaining);
    }

    private static JSONArray readQueue(Context context) {
        try {
            return new JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_QUEUE, "[]"));
        } catch (Exception ignored) {
            return new JSONArray();
        }
    }

    private static void writeQueue(Context context, JSONArray queue) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_QUEUE, queue.toString()).commit();
    }

    private static JSONArray sort(JSONArray input) {
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < input.length(); i++) {
            JSONObject item = input.optJSONObject(i);
            if (item != null) items.add(item);
        }
        Collections.sort(items, Comparator
                .comparingLong((JSONObject item) -> item.optLong("triggerTime", 0L))
                .thenComparingInt(item -> item.optInt("order", Integer.MAX_VALUE))
                .thenComparing(item -> item.optString("id")));
        JSONArray sorted = new JSONArray();
        for (JSONObject item : items) sorted.put(item);
        return sorted;
    }
}
