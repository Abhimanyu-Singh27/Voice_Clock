package com.voiceclock.vc;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded, local-only delivery history. Never stores alarm labels or speech text. */
public final class AlarmHealthLog {
    private static final String PREFS = "AlarmHealth";
    private static final String EVENTS = "events";
    private static final int LIMIT = 100;

    private AlarmHealthLog() {}

    public static synchronized void record(Context context, String event, String id, long expected) {
        if (context == null) return;
        OvernightAlarmTest.record(context, event, id);
        try {
            SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray old = new JSONArray(prefs.getString(EVENTS, "[]"));
            JSONObject entry = new JSONObject();
            entry.put("event", event);
            entry.put("time", System.currentTimeMillis());
            if (id != null) entry.put("id", id);
            if (expected > 0L) entry.put("expected", expected);
            JSONArray next = new JSONArray();
            next.put(entry);
            for (int i = 0; i < old.length() && next.length() < LIMIT; i++) {
                JSONObject item = old.optJSONObject(i);
                if (item != null) next.put(item);
            }
            prefs.edit().putString(EVENTS, next.toString()).apply();
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not record alarm health event", e);
        }
    }

    public static synchronized String read(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(EVENTS, "[]");
    }

    public static synchronized void delete(Context context, String event, long time, String id, long expected) {
        if (context == null) return;
        try {
            SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray old = new JSONArray(prefs.getString(EVENTS, "[]"));
            JSONArray next = new JSONArray();
            boolean removed = false;
            for (int i = 0; i < old.length(); i++) {
                JSONObject item = old.optJSONObject(i);
                if (!removed && item != null
                        && event.equals(item.optString("event", ""))
                        && time == item.optLong("time", 0L)
                        && id.equals(item.optString("id", ""))
                        && expected == item.optLong("expected", 0L)) {
                    removed = true;
                } else if (item != null) {
                    next.put(item);
                }
            }
            prefs.edit().putString(EVENTS, next.toString()).apply();
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not delete alarm health event", e);
        }
    }

    public static synchronized void clear(Context context) {
        if (context == null) return;
        try {
            context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(EVENTS, "[]").apply();
        } catch (Exception e) {
            Log.w("VOICE_CLOCK", "Could not clear alarm health events", e);
        }
    }
}
