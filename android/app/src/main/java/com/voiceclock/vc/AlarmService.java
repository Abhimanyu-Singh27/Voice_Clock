package com.voiceclock.vc;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Vibrator;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

public class AlarmService extends Service {

    private static final String WAKELOCK_TAG = "VoiceClock:AlarmWakeLock";

    private MediaPlayer mediaPlayer;
    private PowerManager.WakeLock cpuWakeLock;
    private String currentAlarmId;
    private final Handler ttsHandler = new Handler(Looper.getMainLooper());
    private Runnable ttsRepeatRunnable = null;
    private final Handler silenceHandler = new Handler(Looper.getMainLooper());
    private Runnable autoSilenceRunnable = null;
    private final Handler gradualHandler = new Handler(Looper.getMainLooper());
    private Runnable gradualRunnable = null;
    private Vibrator vibrator = null;
    private float currentVolume = 1.0f;
    private float targetVolume = 1.0f;
    private volatile boolean isRinging = false;
    private volatile boolean isTtsActive = false;
    public static volatile AlarmService activeInstance = null;

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        AlarmNotificationHelper.createNotificationChannel(this);
        createWakeLocks();
        acquireWakeLocks();
    }

    private void createWakeLocks() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null) {
            // CPU lock ensures background processing and audio continue
            cpuWakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    WAKELOCK_TAG + ":CPU"
            );
            cpuWakeLock.setReferenceCounted(false);

        }
    }

    private void acquireWakeLocks() {
        if (cpuWakeLock != null) {
            try {
                if (cpuWakeLock.isHeld()) cpuWakeLock.release();
                cpuWakeLock.acquire(10 * 60 * 1000L); // 10 minutes
            } catch (Exception ignored) {}
        }
    }

    private void releaseWakeLocks() {
        if (cpuWakeLock != null && cpuWakeLock.isHeld()) {
            try {
                cpuWakeLock.release();
            } catch (Exception ignored) {}
        }
        AlarmReceiver.releaseStaticWakeLocks();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d("VOICE_CLOCK", "AlarmService onStartCommand");

        if (intent == null || intent.getAction() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        String action = intent.getAction();

        if ("STOP_ALARM".equals(action)) {
            String targetId = intent.getStringExtra("alarmId");
            if (targetId == null) targetId = currentAlarmId;
            boolean reschedule = intent.getBooleanExtra("reschedule", false);
            if (reschedule && targetId != null) {
                AlarmPreferences.recordPendingAction(this, targetId, "dismiss");
                AlarmPreferences.rescheduleNextTrigger(this, targetId);
                try {
                    Intent bIntent = new Intent("com.voiceclock.vc.ACTION_ALARM_EVENT");
                    bIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                    bIntent.putExtra("action", "dismiss");
                    bIntent.putExtra("alarmId", targetId);
                    bIntent.setPackage(getPackageName());
                    sendBroadcast(bIntent);
                } catch (Exception ignored) {}
            }
            stopAlarm();
            return START_NOT_STICKY;
        }

        if (!"START_ALARM".equals(action)) {
            return START_NOT_STICKY;
        }

        String newAlarmId = intent.getStringExtra("alarmId");
        if (newAlarmId != null && AlarmPreferences.isAlarmPermanentlyDeleted(this, newAlarmId)) {
            Log.w("VOICE_CLOCK", "AlarmService: Alarm " + newAlarmId + " is deleted. Stopping service!");
            stopAlarm();
            return START_NOT_STICKY;
        }

        if (isRinging && currentAlarmId != null && currentAlarmId.equals(newAlarmId)) {
            Log.d("VOICE_CLOCK", "AlarmService already actively ringing for " + currentAlarmId);
            return START_STICKY;
        }

        isRinging = true;
        currentAlarmId = newAlarmId;

        // Restore all audio streams immediately so alarm sound is completely audible
        SilentSpeechAudioHelper.restoreGlobalAudio(this);
        if (VoiceAssistantService.activeService != null) {
            VoiceAssistantService.activeService.pauseListeningForTTS();
        }

        // Keep audio running while the notification launches the alarm screen.
        acquireWakeLocks();

        // Start foreground notification with full-screen intent (using ServiceCompat with required Android 14 type)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                androidx.core.app.ServiceCompat.startForeground(
                        this,
                        AlarmNotificationHelper.NOTIFICATION_ID,
                        AlarmNotificationHelper.createNotification(this, intent),
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                );
            } else {
                startForeground(
                        AlarmNotificationHelper.NOTIFICATION_ID,
                        AlarmNotificationHelper.createNotification(this, intent)
                );
            }
        } catch (Exception e) {
            Log.e("VOICE_CLOCK", "AlarmService startForeground failed: ", e);
        }

        // The foreground notification owns the full-screen launch; opening the activity
        // here can race notification actions and restart a dismissed alarm.

        // 1. Auto-silence setup
        final int silenceSecs = AlarmPreferences.getSilenceAfter(this);
        if (autoSilenceRunnable != null) {
            silenceHandler.removeCallbacks(autoSilenceRunnable);
            autoSilenceRunnable = null;
        }
        if (silenceSecs > 0) {
            autoSilenceRunnable = () -> {
                Log.d("VOICE_CLOCK", "Auto-silence duration reached: " + silenceSecs + "s. Rescheduling and stopping alarm.");
                if (currentAlarmId != null) {
                    AlarmPreferences.recordPendingAction(this, currentAlarmId, "dismiss");
                    AlarmPreferences.rescheduleNextTrigger(this, currentAlarmId);
                    try {
                        Intent bIntent = new Intent("com.voiceclock.vc.ACTION_ALARM_EVENT");
                        bIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                        bIntent.putExtra("action", "dismiss");
                        bIntent.putExtra("alarmId", currentAlarmId);
                        bIntent.setPackage(getPackageName());
                        sendBroadcast(bIntent);
                    } catch (Exception ignored) {}
                }
                stopAlarm();
            };
            silenceHandler.postDelayed(autoSilenceRunnable, silenceSecs * 1000L);
        }

        // 2. Volume and gradual increase setup
        final int alarmVol = AlarmPreferences.getAlarmVolume(this);
        targetVolume = Math.max(0.0f, Math.min(1.0f, alarmVol / 100.0f));
        final int gradualSecs = AlarmPreferences.getGradualVolumeSeconds(this);

        if (gradualRunnable != null) {
            gradualHandler.removeCallbacks(gradualRunnable);
            gradualRunnable = null;
        }

        if (gradualSecs > 0) {
            currentVolume = Math.min(0.05f, targetVolume);
            final long intervalMs = 250L;
            final float totalSteps = (gradualSecs * 1000f) / intervalMs;
            final float startingVolume = currentVolume;
            final float stepVolume = (targetVolume - startingVolume) / Math.max(1f, totalSteps);

            gradualRunnable = new Runnable() {
                @Override
                public void run() {
                    if (!isRinging) return;
                    currentVolume = Math.min(targetVolume, currentVolume + stepVolume);
                    if (mediaPlayer != null) {
                        try {
                            float vol = isTtsActive ? currentVolume * 0.15f : currentVolume;
                            mediaPlayer.setVolume(vol, vol);
                        } catch (Exception ignored) {}
                    }
                    if (currentVolume < targetVolume) {
                        gradualHandler.postDelayed(this, intervalMs);
                    }
                }
            };
            gradualHandler.postDelayed(gradualRunnable, intervalMs);
        } else {
            currentVolume = targetVolume;
        }

        // 3. Vibration setup
        if (AlarmPreferences.isTimerVibrate(this)) {
            try {
                vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (vibrator != null && vibrator.hasVibrator()) {
                    long[] pattern = { 0, 800, 600 };
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build();
                        vibrator.vibrate(android.os.VibrationEffect.createWaveform(pattern, 0), audioAttributes);
                    } else {
                        vibrator.vibrate(pattern, 0);
                    }
                }
            } catch (Exception ignored) {}
        }

        String type = intent.getStringExtra("type");
        String label = intent.getStringExtra("label");
        String text = intent.getStringExtra("text");
        String voice = intent.getStringExtra("voice");
        String uri = intent.getStringExtra("uri");
        AlarmPreferences.SavedAlarm savedAlarm = newAlarmId != null
                ? AlarmPreferences.getAlarm(this, newAlarmId) : null;
        if ((type == null || type.trim().isEmpty()) && savedAlarm != null) type = savedAlarm.type;
        if ((uri == null || uri.trim().isEmpty()) && savedAlarm != null) uri = savedAlarm.audioUri;
        final String selectedVoice = (voice != null && !voice.trim().isEmpty()) ? voice : "female_1";

        boolean hasChosenAudioFile = ("file".equalsIgnoreCase(type) || "upload".equalsIgnoreCase(type))
                && (uri != null && !uri.trim().isEmpty());

        if (hasChosenAudioFile) {
            // ONLY if user explicitly chose an audio file to play
            try {
                mediaPlayer = new MediaPlayer();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build());
                }
                mediaPlayer.setDataSource(this, Uri.parse(uri));
                mediaPlayer.setLooping(true);
                mediaPlayer.prepare();
                mediaPlayer.setVolume(currentVolume, currentVolume);
                mediaPlayer.start();
            } catch (Exception e) {
                Log.e("VOICE_CLOCK", "Failed to play chosen audio file", e);
            }
        } else if ("upload".equalsIgnoreCase(type) || "file".equalsIgnoreCase(type)) {
            Log.e("VOICE_CLOCK", "Audio mode alarm has no readable selected audio file: " + currentAlarmId);
        } else {
            // TTS mode (and task reminders) speak only; they never start a fallback sound.
            if (mediaPlayer != null) {
                try { mediaPlayer.release(); } catch (Exception ignored) {}
                mediaPlayer = null;
            }

            final String speakText =
                    (text == null || text.trim().isEmpty())
                            ? ((label == null || label.trim().isEmpty()) ? "Alarm" : label)
                            : text;

            AppTtsManager ttsMgr = AppTtsManager.getInstance(this);
            if (ttsMgr.isReady()) {
                speakTtsWithDucking(speakText, selectedVoice);
            } else {
                ttsMgr.waitForReady(new AppTtsManager.OnInitCallback() {
                    @Override
                    public void onReady() {
                        if (!isRinging) return;
                        speakTtsWithDucking(speakText, selectedVoice);
                    }

                    @Override
                    public void onError() {
                        Log.e("VOICE_CLOCK", "TTS failed to initialize for alarm");
                    }
                });
            }
        }

        return START_STICKY;
    }

    private void speakTtsWithDucking(final String speakText, final String selectedVoice) {
        if (!isRinging) return;
        AppTtsManager ttsMgr = AppTtsManager.getInstance(this);
        ttsMgr.configureVoice(selectedVoice, speakText);

        isTtsActive = false;
        // Duck background ringtone so spoken voice is clear and crisp
        if (mediaPlayer != null && isRinging) {
            try {
                mediaPlayer.setVolume(currentVolume, currentVolume);
            } catch (Exception ignored) {}
        }

        ttsMgr.speak(speakText, currentVolume, "VOICE_CLOCK", new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
                isTtsActive = true;
                if (mediaPlayer != null && isRinging) {
                    try {
                        mediaPlayer.setVolume(currentVolume * 0.15f, currentVolume * 0.15f);
                    } catch (Exception ignored) {}
                }
            }

            @Override
            public void onDone(String utteranceId) {
                if (!isRinging) return;
                isTtsActive = false;
                // Restore ringtone volume between voice repeats
                if (mediaPlayer != null) {
                    try {
                        mediaPlayer.setVolume(currentVolume, currentVolume);
                    } catch (Exception ignored) {}
                }
                ttsRepeatRunnable = () -> {
                    if (!isRinging) return;
                    speakTtsWithDucking(speakText, selectedVoice);
                };
                ttsHandler.postDelayed(ttsRepeatRunnable, 2500);
            }

            @Override
            public void onError(String utteranceId) {
                if (!isRinging) return;
                isTtsActive = false;
                if (mediaPlayer != null) {
                    try {
                        mediaPlayer.setVolume(currentVolume, currentVolume);
                    } catch (Exception ignored) {}
                }
                ttsRepeatRunnable = () -> {
                    if (!isRinging) return;
                    speakTtsWithDucking(speakText, selectedVoice);
                };
                ttsHandler.postDelayed(ttsRepeatRunnable, 2500);
            }
        });
    }

    private synchronized void stopAlarm() {
        isRinging = false;
        isTtsActive = false;
        currentAlarmId = null;

        if (autoSilenceRunnable != null) {
            silenceHandler.removeCallbacks(autoSilenceRunnable);
            autoSilenceRunnable = null;
        }
        silenceHandler.removeCallbacksAndMessages(null);

        if (gradualRunnable != null) {
            gradualHandler.removeCallbacks(gradualRunnable);
            gradualRunnable = null;
        }
        gradualHandler.removeCallbacksAndMessages(null);

        if (vibrator != null) {
            try {
                vibrator.cancel();
            } catch (Exception ignored) {}
            vibrator = null;
        }

        if (ttsRepeatRunnable != null) {
            ttsHandler.removeCallbacks(ttsRepeatRunnable);
            ttsRepeatRunnable = null;
        }
        ttsHandler.removeCallbacksAndMessages(null);

        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.stop();
                }
                mediaPlayer.reset();
                mediaPlayer.release();
            } catch (Exception ignored) {}
            mediaPlayer = null;
        }

        AppTtsManager.getInstance(this).stop();

        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(AlarmNotificationHelper.NOTIFICATION_ID);
            }
        } catch (Exception ignored) {}

        try {
            stopForeground(true);
        } catch (Exception ignored) {}

        // Broadcast to close AlarmActivity if it's currently showing
        try {
            Intent dismissAct = new Intent("com.voiceclock.vc.ACTION_DISMISS_ALARM_ACTIVITY");
            dismissAct.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            dismissAct.setPackage(getPackageName());
            sendBroadcast(dismissAct);
        } catch (Exception ignored) {}

        releaseWakeLocks();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (activeInstance == this) {
            activeInstance = null;
        }
        stopAlarm();
        super.onDestroy();
    }

    public static void stopRinging(Context context) {
        if (activeInstance != null) {
            try {
                activeInstance.stopAlarm();
            } catch (Exception ignored) {}
        }
        if (context != null) {
            try {
                Intent stop = new Intent(context, AlarmService.class);
                stop.setAction("STOP_ALARM");
                context.stopService(stop);
            } catch (Exception ignored) {}
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
