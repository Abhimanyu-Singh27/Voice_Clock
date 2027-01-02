package com.voiceclock.vc;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.view.MotionEvent;
import android.view.View;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AlarmSnoozeTest {
    private static final String ID = "snooze-regression-test";
    private Context context;
    private SharedPreferences prefs;
    private Map<String, ?> original;

    @Before public void prepare() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        prefs = context.getSharedPreferences("VoiceClockPrefs", Context.MODE_PRIVATE);
        original = new HashMap<>(prefs.getAll());
        prefs.edit().putInt("snooze_duration", 1)
                .putInt("silence_after", -1).commit();
        AlarmPreferences.saveAlarm(context, ID, System.currentTimeMillis() - 1000,
                "Snooze regression", "tts", "Wake up", "female_1", 60000L);
    }

    @After public void cleanup() {
        String[] queuedIds = { ID + "-queue-first", ID + "-queue-second", ID + "-queue-third" };
        for (String queuedId : queuedIds) AlarmTriggerQueue.remove(context, queuedId);
        onMain(() -> AlarmService.stopRinging(context));
        AlarmPreferences.cancelAllAlarmIntents(context, ID);
        for (String queuedId : queuedIds) AlarmPreferences.cancelAllAlarmIntents(context, queuedId);
        NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        notificationManager.cancel(AlarmNotificationHelper.NOTIFICATION_ID);
        notificationManager.cancel(1002);
        SharedPreferences.Editor editor = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : original.entrySet()) {
            Object value = entry.getValue();
            String key = entry.getKey();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Set) editor.putStringSet(key, (Set<String>) value);
        }
        editor.commit();
    }

    @Test public void snoozeFromNotificationAndScreenRingsAgain() throws Exception {
        sleepDisplay();
        long initialTime = System.currentTimeMillis() + 5000L;
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;
        AlarmPreferences.saveAlarm(context, ID, initialTime + clockOffset,
                "Snooze regression", "tts", "Wake up", "female_1", 60000L);
        AlarmPreferences.scheduleAlarmClock(context, ID, initialTime + clockOffset,
                "Snooze regression", "tts", "Wake up", "female_1", 60000L);
        long initialObserved = awaitRinging();
        logTiming("Repeating alarm initial", initialTime, initialObserved);
        assertAlarmScreen();

        Notification first = notification();
        assertNotNull(first);
        assertEquals(2, first.actions.length);
        assertEquals("Snooze 1m", first.actions[1].title.toString());
        first.actions[1].actionIntent.send(); // Actual notification Snooze PendingIntent.
        awaitStopped();
        long deadline = awaitSnoozeSchedule();
        assertOriginalTrigger(initialTime + clockOffset, "Alarm after first snooze");
        assertEquals("Default scheduled mode should snooze to the next interval boundary",
                initialTime + clockOffset + 60000L, deadline);
        sleepDisplay();
        long firstSnoozedObserved = awaitRinging();
        logTiming("Repeating alarm notification snooze", deadline, firstSnoozedObserved);
        assertEquals(0L, AlarmPreferences.getAlarm(context, ID).snoozedUntil);
        assertAlarmScreen();
        assertOriginalDisplayed(initialTime + clockOffset, "Alarm screen after first snooze");

        // Snooze again from the actual full-screen control, then dismiss the new ring.
        onMain(() -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)) {
                if (activity instanceof AlarmActivity) {
                    activity.findViewById(R.id.btnSnooze).performClick();
                    // A power-button event may already be queued as the screen closes.
                    try {
                        java.lang.reflect.Method dismiss = AlarmActivity.class.getDeclaredMethod("performDismiss");
                        dismiss.setAccessible(true);
                        dismiss.invoke(activity);
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                    return;
                }
            }
            fail("No alarm screen available to snooze");
        });
        awaitStopped();
        long screenDeadline = awaitSnoozeSchedule();
        assertOriginalTrigger(initialTime + clockOffset, "Alarm after second snooze");
        assertEquals("Screen snooze must use the next boundary from the occurrence that just rang",
                deadline + 60000L, screenDeadline);
        sleepDisplay();
        long secondSnoozedObserved = awaitRinging();
        logTiming("Repeating alarm screen snooze", screenDeadline, secondSnoozedObserved);
        assertAlarmScreen();
        assertOriginalDisplayed(initialTime + clockOffset, "Alarm screen after second snooze");
        notification().actions[0].actionIntent.send(); // Actual notification Dismiss.
        awaitStopped();
        assertEquals(0L, AlarmPreferences.getAlarm(context, ID).snoozedUntil);
        // Dismiss may schedule the next hourly occurrence. It must clear the snooze
        // deadline, which is asserted above; getNextAlarmClock() is device-global.
    }

    @Test public void scheduledModeSnoozesToNextIntervalBoundary() {
        long scheduled = System.currentTimeMillis() - 20_000L;
        long snoozedAt = scheduled + 20_000L;
        AlarmPreferences.saveAlarm(context, ID, scheduled, "Scheduled mode", "tts", "Wake up", "female_1", 60_000L);
        AlarmPreferences.setAlarmSnoozeMode(context, ID, "scheduled");

        long next = AlarmPreferences.getNextSnoozeTime(context, ID, snoozedAt, 10);

        assertEquals("Scheduled mode should use the next original interval boundary", scheduled + 60_000L, next);
    }

    @Test public void scheduledModeUsesTheOccurrenceThatActuallyRang() {
        long original = System.currentTimeMillis() - 120_000L;
        long currentOccurrence = original + 80_000L;
        long snoozedAt = currentOccurrence + 20_000L;
        AlarmPreferences.saveAlarm(context, ID, original, "Current occurrence", "tts", "Wake up", "female_1", 60_000L);
        AlarmPreferences.setAlarmSnoozeMode(context, ID, "scheduled");
        AlarmPreferences.markAlarmTriggered(context, ID, currentOccurrence);

        AlarmPreferences.SavedAlarm saved = AlarmPreferences.getAlarm(context, ID);
        assertEquals("The original alarm time must remain available", original, saved.originalTriggerTime);
        assertEquals("Recording a ring must preserve the stored original trigger",
                original, saved.triggerTime);
        assertEquals("The currently ringing occurrence must be the native snooze anchor",
                currentOccurrence, saved.currentScheduledTime);
        assertEquals("Scheduled mode must use the next boundary from the occurrence that rang",
                currentOccurrence + 60_000L,
                AlarmPreferences.getNextSnoozeTime(context, ID, snoozedAt, 10));
    }

    @Test public void fromNowModeSnoozesFromTheMomentSnoozeWasPressed() {
        long scheduled = System.currentTimeMillis() - 20_000L;
        long snoozedAt = scheduled + 20_000L;
        AlarmPreferences.saveAlarm(context, ID, scheduled, "From now mode", "tts", "Wake up", "female_1", 60_000L);
        AlarmPreferences.setAlarmSnoozeMode(context, ID, "from_now");

        long next = AlarmPreferences.getNextSnoozeTime(context, ID, snoozedAt, 10);

        assertEquals("From now mode should count the interval from the snooze action", snoozedAt + 60_000L, next);
    }

    @Test public void packageUpdateRestoresSnoozeWithManualClock() {
        prefs.edit().putBoolean("manual_time_enabled", true)
                .putLong("manual_time_offset", 3600000L).commit();
        long deadline = System.currentTimeMillis() + 120000L;
        AlarmPreferences.snoozeAlarm(context, ID, deadline);
        onMain(() -> new BootReceiver().onReceive(context, new Intent(Intent.ACTION_MY_PACKAGE_REPLACED)));
        assertEquals(deadline, AlarmPreferences.getAlarm(context, ID).snoozedUntil);
        assertTrue(AlarmPreferences.getAlarm(context, ID).triggerTime < System.currentTimeMillis());
    }

    @Test public void oneTimeAlarmKeepsTenMinuteDefaultSnooze() throws Exception {
        prefs.edit().putInt("snooze_duration", 10).commit();
        long target = System.currentTimeMillis() + 5000L;
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;
        AlarmPreferences.saveAlarm(context, ID, target + clockOffset,
                "One-time snooze default", "tts", "Wake up", "female_1", 0L);
        AlarmPreferences.scheduleAlarmClock(context, ID, target + clockOffset,
                "One-time snooze default", "tts", "Wake up", "female_1", 0L);
        sleepDisplay();
        awaitRinging();

        Notification current = notification();
        assertNotNull(current);
        assertEquals("Snooze 10m", current.actions[1].title.toString());
        long clickedAt = System.currentTimeMillis();
        current.actions[1].actionIntent.send();
        awaitStopped();
        long deadline = awaitSnoozeSchedule();
        logTiming("One-time alarm snooze deadline", clickedAt + 10 * 60 * 1000L,
                deadline);
        assertTrue("One-time alarm must retain the ten-minute default",
                deadline >= clickedAt + 9 * 60 * 1000L
                        && deadline <= clickedAt + 11 * 60 * 1000L);
    }

    @Test public void dismissDoesNotFallThroughToSnoozeForAlarmAndTask() throws Exception {
        prefs.edit().putString("power_button_action", "Remind me later")
                .putInt("snooze_duration", 1).commit();

        runDismissCase("tts", "Alarm notification Dismiss", false);
        runDismissCase("task", "Task notification Dismiss", false);
        runDismissCase("tts", "Alarm screen Dismiss", true);
        runDismissCase("task", "Task screen Dismiss", true);
    }

    @Test public void onePowerPressDismissesRingingAlarmAndTask() throws Exception {
        prefs.edit().putString("power_button_action", "Dismiss").commit();
        runSinglePowerPressDismissCase("tts", "Alarm single power press");
        runSinglePowerPressDismissCase("task", "Task single power press");
    }

    @Test public void simultaneousAlarmAndTaskTriggersRingOldestFirstWithTheirOwnMessages() throws Exception {
        String firstId = ID + "-queue-first";
        String secondId = ID + "-queue-second";
        String thirdId = ID + "-queue-third";
        String[] ids = { firstId, secondId, thirdId };
        long target = System.currentTimeMillis() + 6000L;
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;

        AlarmPreferences.saveAlarm(context, firstId, target + clockOffset,
                "Oldest alarm", "tts", "Message from oldest alarm", "female_1", 0L);
        SystemClock.sleep(5L);
        AlarmPreferences.saveAlarm(context, secondId, target + clockOffset,
                "Middle task", "task", "Message from middle task", "female_1", 0L);
        SystemClock.sleep(5L);
        AlarmPreferences.saveAlarm(context, thirdId, target + clockOffset,
                "Latest alarm", "tts", "Message from latest alarm", "female_1", 0L);
        for (String id : ids) {
            AlarmPreferences.scheduleAlarmClock(context, id, target + clockOffset,
                    id.equals(firstId) ? "Oldest alarm" : (id.equals(secondId) ? "Middle task" : "Latest alarm"),
                    id.equals(secondId) ? "task" : "tts",
                    id.equals(firstId) ? "Message from oldest alarm" : (id.equals(secondId)
                            ? "Message from middle task" : "Message from latest alarm"),
                    "female_1", 0L);
        }

        sleepDisplay();
        awaitNotificationContaining("Message from oldest alarm");
        notification().actions[0].actionIntent.send();
        awaitNotificationContaining("Message from middle task");
        notification().actions[0].actionIntent.send();
        awaitNotificationContaining("Message from latest alarm");
        notification().actions[0].actionIntent.send();
        awaitStopped();

        for (String id : ids) AlarmPreferences.cancelAllAlarmIntents(context, id);
    }

    private void runSinglePowerPressDismissCase(String type, String label) throws Exception {
        long target = System.currentTimeMillis() + 5000L;
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;
        AlarmPreferences.saveAlarm(context, ID, target + clockOffset,
                label, type, label, "female_1", 60000L);
        AlarmPreferences.scheduleAlarmClock(context, ID, target + clockOffset,
                label, type, label, "female_1", 60000L);
        sleepDisplay();
        awaitRinging();
        assertAlarmScreen();

        // Let the full-screen alarm finish waking, then send exactly one system power-key press.
        SystemClock.sleep(1500L);
        InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .executeShellCommand("input keyevent 26").close();
        awaitStopped();

        AlarmPreferences.SavedAlarm saved = AlarmPreferences.getAlarm(context, ID);
        assertNotNull(saved);
        assertEquals(label + " must not snooze after one power press", 0L, saved.snoozedUntil);
        assertNull(label + " must remove the ringing notification", notification());
        AlarmPreferences.cancelAllAlarmIntents(context, ID);
    }

    @Test public void draggingCenterRightDismissesAlarmAndTask() throws Exception {
        prefs.edit().putString("power_button_action", "Remind me later")
                .putInt("snooze_duration", 1).commit();
        runRightSwipeDismissCase("tts", "Alarm right swipe Dismiss");
        runRightSwipeDismissCase("task", "Task right swipe Dismiss");
    }

    private void runRightSwipeDismissCase(String type, String label) throws Exception {
        long target = System.currentTimeMillis() + 5000L;
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;
        AlarmPreferences.saveAlarm(context, ID, target + clockOffset,
                label, type, label, "female_1", 60000L);
        AlarmPreferences.scheduleAlarmClock(context, ID, target + clockOffset,
                label, type, label, "female_1", 60000L);
        awaitRinging();
        assertAlarmScreen();

        onMain(() -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)) {
                if (activity instanceof AlarmActivity) {
                    View center = activity.findViewById(R.id.btnCenterAlarm);
                    assertNotNull(center);
                    int[] location = new int[2];
                    center.getLocationOnScreen(location);
                    float x = location[0] + center.getWidth() / 2f;
                    float y = location[1] + center.getHeight() / 2f;
                    long downAt = SystemClock.uptimeMillis();
                    dispatchTouch(center, MotionEvent.ACTION_DOWN, x, y, downAt, downAt);
                    dispatchTouch(center, MotionEvent.ACTION_MOVE, x + 90f, y,
                            downAt, downAt + 80L);
                    dispatchTouch(center, MotionEvent.ACTION_UP, x + 90f, y,
                            downAt, downAt + 140L);
                    return;
                }
            }
            fail("No alarm screen available for " + label);
        });

        awaitStopped();
        AlarmPreferences.SavedAlarm saved = AlarmPreferences.getAlarm(context, ID);
        assertNotNull(saved);
        assertEquals(label + " saved a snooze instead of dismissing", 0L, saved.snoozedUntil);
        AlarmPreferences.cancelAllAlarmIntents(context, ID);
    }

    private void dispatchTouch(View view, int action, float x, float y, long downAt, long eventAt) {
        MotionEvent event = MotionEvent.obtain(downAt, eventAt, action, x, y, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    private void runDismissCase(String type, String label, boolean useScreenButton) throws Exception {
        long target = System.currentTimeMillis() + 5000L;
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;
        AlarmPreferences.saveAlarm(context, ID, target + clockOffset,
                label, type, label, "female_1", 60000L);
        AlarmPreferences.scheduleAlarmClock(context, ID, target + clockOffset,
                label, type, label, "female_1", 60000L);
        sleepDisplay();
        awaitRinging();
        assertAlarmScreen();

        if (useScreenButton) {
            onMain(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)) {
                    if (activity instanceof AlarmActivity) {
                        activity.findViewById(R.id.btnDismiss).performClick();
                        // Simulate a queued screen-off/power-button Snooze after Dismiss.
                        try {
                            java.lang.reflect.Method snooze = AlarmActivity.class
                                    .getDeclaredMethod("performSnooze");
                            snooze.setAccessible(true);
                            snooze.invoke(activity);
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                        return;
                    }
                }
                fail("No alarm screen available for " + label);
            });
        } else {
            Notification current = notification();
            assertNotNull("Notification missing for " + label, current);
            assertEquals("Dismiss", current.actions[0].title.toString());
            current.actions[0].actionIntent.send();
        }

        awaitStopped();
        AlarmPreferences.SavedAlarm saved = AlarmPreferences.getAlarm(context, ID);
        assertNotNull(saved);
        assertEquals(label + " must not save a snooze deadline", 0L, saved.snoozedUntil);
        assertNull(label + " must remove the ringing notification", notification());
        AlarmPreferences.cancelAllAlarmIntents(context, ID);
    }

    @Test public void prewakeAlarmRingsAtDeadlineWithScreenOff() throws Exception {
        sleepDisplay();
        long target = System.currentTimeMillis() + AlarmWakeGuardService.PREWAKE_WINDOW_MS + 10000L;
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;
        AlarmPreferences.scheduleAlarmClock(context, ID, target + clockOffset,
                "Wake guard regression", "tts", "Wake up", "female_1", 3600000L);
        long end = SystemClock.elapsedRealtime() + AlarmWakeGuardService.PREWAKE_WINDOW_MS + 25000L;
        while (SystemClock.elapsedRealtime() < end) {
            if (playing() && notification() != null) {
                assertTrue("Wake guard rang more than 15 seconds after the deadline",
                        System.currentTimeMillis() - target <= 15000L);
                return;
            }
            SystemClock.sleep(200L);
        }
        fail("Wake guard did not ring at the screen-off deadline");
    }

    @Test public void taskUsesWakeGuardWithScreenOff() throws Exception {
        sleepDisplay();
        long target = System.currentTimeMillis() + 20000L;
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;
        AlarmPreferences.saveAlarm(context, ID, target + clockOffset,
                "Task wake guard", "task", "Task reminder", "female_1", 60000L);
        AlarmPreferences.scheduleAlarmClock(context, ID, target + clockOffset,
                "Task wake guard", "task", "Task reminder", "female_1", 60000L);
        long end = SystemClock.elapsedRealtime() + 30000L;
        while (SystemClock.elapsedRealtime() < end) {
            if (playing() && notification() != null) {
                long observedAt = System.currentTimeMillis();
                long deltaMs = observedAt - target;
                System.out.println("Task screen-off start delta: " + deltaMs + "ms");
                assertTrue("Task started more than two seconds early: " + deltaMs + "ms", deltaMs >= -2000L);
                assertTrue("Task started after its scheduled time: " + deltaMs + "ms", deltaMs <= 0L);
                assertAlarmScreen();
                return;
            }
            SystemClock.sleep(200L);
        }
        fail("Task wake guard did not ring with the screen off");
    }

    @Test public void repeatedTaskSnoozesRingOnEachDeadlineWithScreenOff() throws Exception {
        long clockOffset = prefs.getBoolean("manual_time_enabled", false)
                ? prefs.getLong("manual_time_offset", 0L) : 0L;
        long firstTarget = System.currentTimeMillis() + 10000L;
        AlarmPreferences.saveAlarm(context, ID, firstTarget + clockOffset,
                "Task snooze timing", "task", "Task reminder", "female_1", 60000L);
        AlarmPreferences.scheduleAlarmClock(context, ID, firstTarget + clockOffset,
                "Task snooze timing", "task", "Task reminder", "female_1", 60000L);
        sleepDisplay();

        long firstObserved = awaitTaskRing(firstTarget);
        assertTaskTiming(firstTarget, firstObserved, "Initial task");
        assertAlarmScreen();
        assertOriginalDisplayed(firstTarget + clockOffset, "Initial task screen");
        snoozeTaskFromNotification();
        long firstSnoozeDeadline = awaitSnoozeSchedule();
        assertOriginalTrigger(firstTarget + clockOffset, "Task after first snooze");
        assertTaskTiming(firstSnoozeDeadline, awaitTaskRing(firstSnoozeDeadline), "First snoozed task");
        assertAlarmScreen();
        assertOriginalDisplayed(firstTarget + clockOffset, "Task screen after first snooze");

        snoozeTaskFromNotification();
        long secondSnoozeDeadline = awaitSnoozeSchedule();
        assertOriginalTrigger(firstTarget + clockOffset, "Task after second snooze");
        assertTaskTiming(secondSnoozeDeadline, awaitTaskRing(secondSnoozeDeadline), "Second snoozed task");
        assertAlarmScreen();
        assertOriginalDisplayed(firstTarget + clockOffset, "Task screen after second snooze");

        notification().actions[0].actionIntent.send();
        awaitStopped();
    }

    private long awaitTaskRing(long target) throws Exception {
        sleepDisplay();
        long end = SystemClock.elapsedRealtime() + Math.max(30000L,
                target - System.currentTimeMillis() + 10000L);
        while (SystemClock.elapsedRealtime() < end) {
            if (playingUnchecked() && notification() != null) return System.currentTimeMillis();
            SystemClock.sleep(50L);
        }
        throw new AssertionError("Task did not ring near deadline " + target);
    }

    private boolean playingUnchecked() {
        try { return playing(); }
        catch (Exception e) { throw new AssertionError(e); }
    }

    private void assertTaskTiming(long target, long observed, String name) {
        long delta = observed - target;
        logTiming(name, target, observed);
        System.out.println(name + " screen-off start delta: " + delta + "ms");
        assertTrue(name + " started more than two seconds early: " + delta + "ms", delta >= -2000L);
        assertTrue(name + " started after its scheduled time: " + delta + "ms", delta <= 0L);
    }

    private void assertOriginalTrigger(long expected, String name) {
        AlarmPreferences.SavedAlarm saved = AlarmPreferences.getAlarm(context, ID);
        assertNotNull(name + " native saved item missing", saved);
        assertEquals(name + " changed the original scheduled time", expected, saved.triggerTime);
        assertTrue(name + " did not retain its separate snooze deadline", saved.snoozedUntil > 0L);
    }

    private void assertOriginalDisplayed(long expected, String name) {
        String expectedText = new java.text.SimpleDateFormat("hh:mm", java.util.Locale.getDefault())
                .format(new java.util.Date(expected));
        String[] actualText = {null};
        onMain(() -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)) {
                if (activity instanceof AlarmActivity) {
                    android.widget.TextView view = activity.findViewById(R.id.alarmClock);
                    if (view != null) actualText[0] = view.getText().toString();
                    return;
                }
            }
        });
        assertEquals(name + " displayed the temporary snooze deadline", expectedText, actualText[0]);
    }

    private void logTiming(String name, long target, long observed) {
        Log.i("VOICE_CLOCK_TEST", name + " targetEpochMs=" + target
                + " observedEpochMs=" + observed + " deltaMs=" + (observed - target));
    }

    private void snoozeTaskFromNotification() throws Exception {
        Notification current = notification();
        assertNotNull("Task notification missing before snooze", current);
        assertEquals("Snooze 1m", current.actions[1].title.toString());
        current.actions[1].actionIntent.send();
        awaitStopped();
    }

    private void schedule(long deadline) {
        AlarmPreferences.scheduleSnoozedAlarm(context, ID, deadline, "Snooze regression",
                "tts", "Wake up", "female_1", 0L);
    }

    private long nextAlarmTime() {
        AlarmManager.AlarmClockInfo next = ((AlarmManager) context.getSystemService(Context.ALARM_SERVICE)).getNextAlarmClock();
        assertNotNull(next);
        return next.getTriggerTime();
    }

    private Notification notification() {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        for (StatusBarNotification item : manager.getActiveNotifications()) {
            if (item.getId() == AlarmNotificationHelper.NOTIFICATION_ID) return item.getNotification();
        }
        return null;
    }

    private void awaitNotificationContaining(String expectedText) {
        long end = SystemClock.elapsedRealtime() + 15000L;
        while (SystemClock.elapsedRealtime() < end) {
            Notification current = notification();
            if (current != null && current.extras != null) {
                String title = String.valueOf(current.extras.getCharSequence(Notification.EXTRA_TITLE));
                String text = String.valueOf(current.extras.getCharSequence(Notification.EXTRA_TEXT));
                String bigText = String.valueOf(current.extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
                if ((title + " " + text + " " + bigText).contains(expectedText)) return;
            }
            SystemClock.sleep(100L);
        }
        fail("Ringing notification did not contain the active item's own message: " + expectedText);
    }

    private boolean playing() throws Exception {
        AlarmService service = AlarmService.activeInstance;
        if (service == null) return false;
        Field field = AlarmService.class.getDeclaredField("mediaPlayer");
        field.setAccessible(true);
        MediaPlayer player = (MediaPlayer) field.get(service);
        Field ringing = AlarmService.class.getDeclaredField("isRinging");
        ringing.setAccessible(true);
        // TTS has no MediaPlayer; check its native ringing lifecycle without requiring
        // the emulator's network voice to synthesize audio.
        try { return (Boolean) ringing.get(service) && (player == null || player.isPlaying()); }
        catch (IllegalStateException ignored) { return false; }
    }

    private long awaitRinging() throws Exception {
        long end = SystemClock.elapsedRealtime() + 85000L;
        long firstObserved = 0L;
        while (SystemClock.elapsedRealtime() < end) {
            if (playing() && notification() != null) {
                if (firstObserved == 0L) firstObserved = System.currentTimeMillis();
                Field speaking = AlarmService.class.getDeclaredField("isTtsActive");
                speaking.setAccessible(true);
                if ((Boolean) speaking.get(AlarmService.activeInstance)) return firstObserved;
            }
            SystemClock.sleep(200L);
        }
        fail("Alarm did not enter ringing state and post its notification at the deadline");
        return 0L;
    }

    private void awaitStopped() throws Exception {
        long end = SystemClock.elapsedRealtime() + 25000L;
        while (SystemClock.elapsedRealtime() < end) {
            if (!playing() && notification() == null) { SystemClock.sleep(500L); return; }
            SystemClock.sleep(100L);
        }
        fail("Snooze/Dismiss did not stop sound and remove the notification");
    }

    private long awaitSnoozeSchedule() {
        long end = SystemClock.elapsedRealtime() + 15000L;
        while (SystemClock.elapsedRealtime() < end) {
            long deadline = AlarmPreferences.getAlarm(context, ID).snoozedUntil;
            if (deadline > System.currentTimeMillis()) return deadline;
            SystemClock.sleep(100L);
        }
        throw new AssertionError("Snooze did not persist and schedule the same future deadline");
    }

    private void assertAlarmScreen() {
        long end = SystemClock.elapsedRealtime() + 30000L;
        while (SystemClock.elapsedRealtime() < end) {
            boolean[] shown = {false};
            onMain(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)) {
                    if (activity instanceof AlarmActivity) shown[0] = true;
                }
            });
            if (shown[0]) {
                assertTrue(((PowerManager) context.getSystemService(Context.POWER_SERVICE)).isInteractive());
                return;
            }
            SystemClock.sleep(200L);
        }
        fail("Alarm screen did not appear over the sleeping display");
    }

    private void sleepDisplay() throws Exception {
        InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .executeShellCommand("input keyevent 223").close();
        SystemClock.sleep(1000L);
    }

    private void onMain(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }
}
