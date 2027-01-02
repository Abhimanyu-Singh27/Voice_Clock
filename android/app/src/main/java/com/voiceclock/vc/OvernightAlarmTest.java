package com.voiceclock.vc;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PowerManager;
import org.json.JSONObject;
import java.util.UUID;

/** A real one-time alarm with a durable, separate test result. */
public final class OvernightAlarmTest {
    private static final String PREFS = "OvernightAlarmTest";
    private static final String KEY = "result";
    public static final String PREFIX = "AL_OVERNIGHT_TEST_";

    private OvernightAlarmTest() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized String read(Context context) {
        return prefs(context).getString(KEY, "{}");
    }

    private static void save(Context context, JSONObject result) {
        prefs(context).edit().putString(KEY, result.toString()).commit();
    }

    /** Returns an error code, or an empty string when scheduled. */
    public static String schedule(Context context, long at) {
        long now = System.currentTimeMillis();
        if (at < now + 60000L || at > now + 48 * 60 * 60 * 1000L) return "invalid_time";
        AlarmManager am = context.getSystemService(AlarmManager.class);
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (am == null || (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
                || nm == null || !nm.areNotificationsEnabled()) return "permissions";
        try {
            JSONObject previous = new JSONObject(read(context));
            if (!previous.optString("id").isEmpty()) return "already_scheduled";
            String id = PREFIX + UUID.randomUUID().toString();
            JSONObject result = new JSONObject();
            result.put("id", id);
            result.put("expected", at);
            save(context, result);
            long offset = AlarmPreferences.isManualTimeEnabled(context)
                    ? AlarmPreferences.getManualTimeOffset(context) : 0L;
            long logicalTime = at + offset;
            AlarmPreferences.saveAlarm(context, id, logicalTime, "Overnight alarm test",
                    "tts", "Your overnight alarm test is ringing.", "female_1", 0L);
            AlarmPreferences.scheduleAlarmClock(context, id, logicalTime, "Overnight alarm test",
                    "tts", "Your overnight alarm test is ringing.", "female_1", 0L);
            if (!new JSONObject(read(context)).has("scheduled")) {
                AlarmPreferences.cancelAllAlarmIntents(context, id);
                AlarmPreferences.permanentlyDeleteAlarm(context, id);
                prefs(context).edit().remove(KEY).commit();
                return "schedule_failed";
            }
            return "";
        } catch (Exception e) {
            return "schedule_failed";
        }
    }

    /** Called from the alarm health log. Preserve the first occurrence of each event. */
    public static synchronized void record(Context context, String event, String id) {
        if (id == null || !id.startsWith(PREFIX)) return;
        if (!event.equals("scheduled") && !event.equals("delivered") && !event.equals("speech_started")
                && !event.equals("file_audio_started") && !event.equals("backup_audio_started")
                && !event.equals("schedule_failed") && !event.equals("service_start_failed")
                && !event.equals("foreground_failed")) return;
        try {
            JSONObject result = new JSONObject(read(context));
            if (!id.equals(result.optString("id")) || result.has(event)) return;
            result.put(event, System.currentTimeMillis());
            if (event.equals("delivered")) {
                PowerManager pm = context.getSystemService(PowerManager.class);
                if (pm != null) {
                    result.put("powerSaverAtDelivery", pm.isPowerSaveMode());
                    result.put("interactiveAtDelivery", pm.isInteractive());
                    if (Build.VERSION.SDK_INT >= 23) result.put("dozeAtDelivery", pm.isDeviceIdleMode());
                }
            }
            save(context, result);
        } catch (Exception ignored) {}
    }

    public static void clear(Context context) {
        try {
            JSONObject result = new JSONObject(read(context));
            String id = result.optString("id");
            if (id.startsWith(PREFIX) && !result.has("delivered")) {
                AlarmPreferences.cancelAllAlarmIntents(context, id);
                AlarmPreferences.permanentlyDeleteAlarm(context, id);
            }
            prefs(context).edit().remove(KEY).commit();
        } catch (Exception ignored) {}
    }
}
