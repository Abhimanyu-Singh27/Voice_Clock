package com.voiceclock.vc;

import static org.junit.Assert.*;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import androidx.core.content.ContextCompat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.lang.reflect.Field;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AlarmAudioChoiceTest {
    private static final String SCHEDULED_TTS_ID = "audio-choice-scheduled-tts";
    private Context context;
    private SharedPreferences prefs;
    private int originalSilence;
    private boolean hadSilence;
    private File testAudioFile;

    @Before public void prepare() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        prefs = context.getSharedPreferences("VoiceClockPrefs", Context.MODE_PRIVATE);
        hadSilence = prefs.contains("silence_after");
        originalSilence = prefs.getInt("silence_after", 60);
        prefs.edit().putInt("silence_after", -1).commit();
        try {
            testAudioFile = File.createTempFile("voice-clock-test-audio", ".wav", context.getCacheDir());
            byte[] pcm = new byte[44100]; // One second of valid mono PCM silence.
            ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            header.put(new byte[] {'R','I','F','F'}).putInt(36 + pcm.length);
            header.put(new byte[] {'W','A','V','E','f','m','t',' '}).putInt(16).putShort((short) 1)
                    .putShort((short) 1).putInt(44100).putInt(44100).putShort((short) 1).putShort((short) 8);
            header.put(new byte[] {'d','a','t','a'}).putInt(pcm.length);
            try (FileOutputStream output = new FileOutputStream(testAudioFile)) {
                output.write(header.array());
                output.write(pcm);
            }
        } catch (Exception e) {
            throw new AssertionError("Could not create test audio WAV", e);
        }
    }

    @After public void cleanup() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> AlarmService.stopRinging(context));
        AlarmPreferences.cancelAllAlarmIntents(context, SCHEDULED_TTS_ID);
        AlarmNotificationHelper.cancelAlarmNotification(context, SCHEDULED_TTS_ID);
        SharedPreferences.Editor editor = prefs.edit();
        if (hadSilence) editor.putInt("silence_after", originalSilence);
        else editor.remove("silence_after");
        editor.commit();
        if (testAudioFile != null) testAudioFile.delete();
    }

    @Test public void ttsIgnoresAudioUriAndHasNoRingtone() throws Exception {
        Intent intent = alarm("tts"); // Includes an audio URI left from an earlier choice.
        Notification notification = AlarmNotificationHelper.createNotification(context, intent);
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        assertEquals(AlarmNotificationHelper.TTS_CHANNEL_ID, notification.getChannelId());
        assertNull(notification.sound);
        assertNull(manager.getNotificationChannel(notification.getChannelId()).getSound());
        assertEquals(NotificationManager.IMPORTANCE_HIGH,
                manager.getNotificationChannel(notification.getChannelId()).getImportance());
        assertNotNull(notification.fullScreenIntent);
        assertEquals(2, notification.actions.length);

        start(intent);
        long end = SystemClock.elapsedRealtime() + 45000L;
        while (SystemClock.elapsedRealtime() < end) {
            AlarmService service = AlarmService.activeInstance;
            if (service != null) {
                assertNull("TTS must never start an audio-file/ringtone player", value(service, "mediaPlayer"));
                if ((Boolean) value(service, "isTtsActive")) {
                    SystemClock.sleep(6000L);
                    assertNull("TTS must remain speech-only while repeating", value(service, "mediaPlayer"));
                    return;
                }
            }
            SystemClock.sleep(100L);
        }
        fail("Alarm did not begin TTS speech");
    }

    @Test public void selectedAudioFileStillPlaysWithoutSpeech() throws Exception {
        Intent intent = alarm("file");
        Notification notification = AlarmNotificationHelper.createNotification(context, intent);
        assertEquals(AlarmNotificationHelper.CHANNEL_ID, notification.getChannelId());
        start(intent);
        long end = SystemClock.elapsedRealtime() + 25000L;
        while (SystemClock.elapsedRealtime() < end) {
            AlarmService service = AlarmService.activeInstance;
            if (service != null) {
                MediaPlayer player = (MediaPlayer) value(service, "mediaPlayer");
                if (player != null && player.isPlaying()) {
                    SystemClock.sleep(6000L);
                    assertTrue("Selected audio must keep playing", player.isPlaying());
                    assertFalse((Boolean) value(service, "isTtsActive"));
                    assertNull(value(service, "ttsRepeatRunnable"));
                    return;
                }
            }
            SystemClock.sleep(100L);
        }
        fail("Selected audio file did not play");
    }

    @Test public void scheduledTtsAlarmUsesSpeechOnlyAfterScreenOffWake() throws Exception {
        long target = System.currentTimeMillis() + 12000L;
        AlarmPreferences.saveAlarm(context, SCHEDULED_TTS_ID, target,
                "Scheduled TTS choice", "tts", "Only the spoken message should sound.",
                "female_1", 0L);
        AlarmPreferences.scheduleAlarmClock(context, SCHEDULED_TTS_ID, target,
                "Scheduled TTS choice", "tts", "Only the spoken message should sound.",
                "female_1", 0L);
        InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .executeShellCommand("input keyevent 223").close();

        long end = SystemClock.elapsedRealtime() + 40000L;
        while (SystemClock.elapsedRealtime() < end) {
            AlarmService service = AlarmService.activeInstance;
            if (service != null && (Boolean) value(service, "isTtsActive")) {
                NotificationManager manager = (NotificationManager) context
                        .getSystemService(Context.NOTIFICATION_SERVICE);
                assertNotNull(manager);
                Notification posted = null;
                for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications()) {
                    if (item.getId() == AlarmNotificationHelper.NOTIFICATION_ID) {
                        posted = item.getNotification();
                        break;
                    }
                }
                assertNotNull("Scheduled TTS alarm notification missing", posted);
                assertEquals(AlarmNotificationHelper.TTS_CHANNEL_ID, posted.getChannelId());
                assertNull("Scheduled TTS notification must not play an alarm sound", posted.sound);
                assertNull("Scheduled TTS ring must not start a media/ringtone player",
                        value(service, "mediaPlayer"));
                SystemClock.sleep(3000L);
                assertNull("Scheduled TTS must stay speech-only while repeating",
                        value(service, "mediaPlayer"));
                return;
            }
            SystemClock.sleep(100L);
        }
        fail("Scheduled alarm did not start TTS speech through AlarmReceiver");
    }

    private Intent alarm(String type) {
        return new Intent(context, AlarmService.class).setAction("START_ALARM")
                .putExtra("alarmId", "audio-choice-regression-" + type)
                .putExtra("type", type).putExtra("label", "Audio choice regression")
                .putExtra("text", "This alarm uses only the selected text to speech voice.")
                .putExtra("voice", "female_1")
                .putExtra("uri", android.net.Uri.fromFile(testAudioFile).toString());
    }

    private void start(Intent intent) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                ContextCompat.startForegroundService(context, intent));
    }

    private Object value(AlarmService service, String name) throws Exception {
        Field field = AlarmService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(service);
    }
}
