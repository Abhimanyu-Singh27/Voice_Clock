package com.voiceclock.vc;

import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Arms a short real alarm and leaves it ringing for a person to test physical keys. */
@RunWith(AndroidJUnit4.class)
public class ManualHardwareButtonCheck {
    private static final String ID = "manual-hardware-button-check";
    private static final String PREFIX = "manual_button_backup_";

    @Test public void armAlarmForPhysicalButtonCheck() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("VoiceClockPrefs", Context.MODE_PRIVATE);
        saveOriginal(prefs, "volume_button_action");
        saveOriginal(prefs, "power_button_action");
        saveOriginal(prefs, "snooze_duration");
        saveOriginal(prefs, "silence_after");

        prefs.edit()
                .putString("volume_button_action", "Remind me later")
                .putString("power_button_action", "Dismiss")
                .putInt("snooze_duration", 1)
                .putInt("silence_after", -1)
                .commit();

        long trigger = System.currentTimeMillis() + 45_000L;
        AlarmPreferences.permanentlyDeleteAlarm(context, ID);
        AlarmPreferences.saveAlarm(context, ID, trigger, "Physical button check",
                "tts", "Press a volume button to snooze. Press the power button when it rings again to dismiss.",
                "female_1", 60_000L);
        AlarmPreferences.scheduleAlarmClock(context, ID, trigger, "Physical button check",
                "tts", "Press volume to snooze, then power to dismiss.", "female_1", 60_000L);

        assertNotNull(AlarmPreferences.getAlarm(context, ID));
        System.out.println("BUTTON_CHECK_READY id=" + ID + " trigger=" + trigger
                + "; volume=Remind me later; power=Dismiss; snooze=1m; silence=off");
    }

    @Test public void cleanUpAfterPhysicalButtonCheck() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("VoiceClockPrefs", Context.MODE_PRIVATE);
        AlarmService.stopRinging(context);
        AlarmPreferences.cancelAllAlarmIntents(context, ID);
        AlarmPreferences.permanentlyDeleteAlarm(context, ID);
        restoreOriginal(prefs, "volume_button_action", true);
        restoreOriginal(prefs, "power_button_action", true);
        restoreOriginal(prefs, "snooze_duration", false);
        restoreOriginal(prefs, "silence_after", false);
    }

    private void saveOriginal(SharedPreferences prefs, String key) {
        String backupKey = PREFIX + key;
        String existsKey = backupKey + "_exists";
        SharedPreferences.Editor editor = prefs.edit().putBoolean(existsKey, prefs.contains(key));
        if ("volume_button_action".equals(key) || "power_button_action".equals(key)) {
            editor.putString(backupKey, prefs.getString(key, "Remind me later"));
        } else {
            editor.putInt(backupKey, prefs.getInt(key, "snooze_duration".equals(key) ? 10 : 60));
        }
        editor.commit();
    }

    private void restoreOriginal(SharedPreferences prefs, String key, boolean isString) {
        String backupKey = PREFIX + key;
        String existsKey = backupKey + "_exists";
        SharedPreferences.Editor editor = prefs.edit();
        if (prefs.getBoolean(existsKey, false)) {
            if (isString) editor.putString(key, prefs.getString(backupKey, "Remind me later"));
            else editor.putInt(key, prefs.getInt(backupKey, 10));
        } else {
            editor.remove(key);
        }
        editor.remove(backupKey).remove(existsKey).commit();
    }
}
