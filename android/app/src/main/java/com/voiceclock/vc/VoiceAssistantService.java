package com.voiceclock.vc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Continuous Foreground Service for Voice Clock Assistant.
 * Listens continuously and silently without default start/stop beeps.
 * Runs in background while the app is active/minimized.
 * Automatically stops when the app task is removed from tab history / recents.
 */
public class VoiceAssistantService extends Service {

    private static final String CHANNEL_ID = "voice_assistant_channel_v3";
    private static final int NOTIF_ID = 2002;
    private static final String TAG = "VOICE_ASSISTANT_SVC";

    public static volatile VoiceAssistantService activeService = null;

    private SpeechRecognizer speechRecognizer;
    private SilentSpeechAudioHelper audioHelper;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean shouldRun = false;
    private volatile boolean isTtsSpeaking = false;
    private volatile boolean wakeWordMode = false;
    private volatile long wakeCommandDeadlineElapsed = 0L;
    // Start with Android's configured recognizer so missing offline language packs
    // do not prevent the bilingual voice assistant from hearing commands.
    private volatile boolean preferOnDeviceRecognizer = false;
    private Handler mainHandler;
    private final Runnable restartRunnable = this::startListeningLoop;
    private String currentVoiceLanguage = "bilingual";

    public static boolean isRunning() {
        return activeService != null && activeService.shouldRun;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeService = this;
        mainHandler = new Handler(Looper.getMainLooper());
        audioHelper = SilentSpeechAudioHelper.getInstance(this);
        createNotificationChannel();
        acquireCpuWakeLock();
    }

    private void acquireCpuWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            try {
                if (wakeLock == null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceClock:VoiceAssistantCpuWake");
                    wakeLock.setReferenceCounted(false);
                }
                if (!wakeLock.isHeld()) {
                    wakeLock.acquire();
                }
            } catch (Exception e) {
                Log.w(TAG, "Could not acquire CPU wake lock", e);
            }
        }
    }

    private void releaseCpuWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (Exception ignored) {}
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "VOICE Clock Continuous Assistant",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Voice commands are processed by Android speech recognition");
            channel.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private Notification createNotification() {
        Intent appIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, appIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0)
        );

        Intent stopIntent = new Intent(this, VoiceAssistantService.class);
        stopIntent.setAction("STOP");
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0)
        );

        boolean isHi = "hi".equalsIgnoreCase(AlarmPreferences.getAppLanguage(this));
        String title = isHi ? "वॉयस क्लॉक सहायक सक्रिय है" : "VOICE Clock Assistant Active";
        String content = isHi ? "Hey Clock या Ok Clock कहें, फिर निर्देश बोलें" : "Say Hey Clock or Ok Clock, then give your command";
        String stopLabel = isHi ? "बंद करें" : "Stop";

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(title)
                .setContentText(content)
                .setContentIntent(pi)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, stopLabel, stopPi)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopListeningAndCleanup();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (intent != null && intent.hasExtra("lang")) {
            String l = intent.getStringExtra("lang");
            if (l != null && !l.trim().isEmpty()) {
                currentVoiceLanguage = l;
            }
        }
        wakeWordMode = intent != null && intent.getBooleanExtra("wakeWordMode", false);
        wakeCommandDeadlineElapsed = 0L;

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                androidx.core.app.ServiceCompat.startForeground(
                        this,
                        NOTIF_ID,
                        createNotification(),
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                );
            } else {
                startForeground(NOTIF_ID, createNotification());
            }
        } catch (Exception e) {
            Log.e("VOICE_CLOCK", "VoiceAssistantService startForeground failed: ", e);
        }
        shouldRun = true;
        activeService = this;

        if (MainActivity.activeInstance != null) {
            MainActivity.activeInstance.runOnUiThread(() -> MainActivity.activeInstance.onVoiceServiceStarted());
        }

        scheduleRestart(200);
        // The activity starts the service when the app opens. Do not resurrect it
        // after the user exits the app or Android stops the process.
        return START_NOT_STICKY;
    }

    private void scheduleRestart(long delayMs) {
        if (!shouldRun || isTtsSpeaking) return;
        mainHandler.removeCallbacks(restartRunnable);
        mainHandler.postDelayed(restartRunnable, Math.max(100, delayMs));
    }

    private void startListeningLoop() {
        if (!shouldRun || isTtsSpeaking) return;

        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Audio record permission not granted, pausing loop");
            return;
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Log.w(TAG, "SpeechRecognizer not available on device");
            scheduleRestart(4000);
            return;
        }

        mainHandler.post(() -> {
            if (!shouldRun || isTtsSpeaking) return;

            try {
                if (speechRecognizer == null) {
                    if (preferOnDeviceRecognizer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                            && SpeechRecognizer.isOnDeviceRecognitionAvailable(VoiceAssistantService.this)) {
                        try {
                            speechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(VoiceAssistantService.this);
                        } catch (Exception e) {
                            preferOnDeviceRecognizer = false;
                            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(VoiceAssistantService.this);
                        }
                    } else {
                        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(VoiceAssistantService.this);
                    }
                }

                Intent recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000L);

                String primaryLang = "hi-IN";
                if ("en-US".equalsIgnoreCase(currentVoiceLanguage)) {
                    primaryLang = "en-US";
                    recognizerIntent.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", new String[]{"hi-IN", "en-IN"});
                } else if ("en-IN".equalsIgnoreCase(currentVoiceLanguage)) {
                    primaryLang = "en-IN";
                    recognizerIntent.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", new String[]{"hi-IN", "en-US"});
                } else if ("hi-IN".equalsIgnoreCase(currentVoiceLanguage) || "hi".equalsIgnoreCase(currentVoiceLanguage)) {
                    primaryLang = "hi-IN";
                    recognizerIntent.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", new String[]{"en-IN", "en-US"});
                } else {
                    // English (India) is the primary model for automatic bilingual mode;
                    // Hindi and US English remain alternatives for providers that support them.
                    primaryLang = "en-IN";
                    recognizerIntent.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", new String[]{"hi-IN", "en-US"});
                }
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, primaryLang);
                recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, primaryLang);

                speechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override
                    public void onReadyForSpeech(Bundle params) {
                        // After recognizer is ready, unmute music stream (start beep has passed in silence)
                        mainHandler.postDelayed(() -> {
                            if (audioHelper != null) {
                                audioHelper.unmuteMusicAfterStart();
                            }
                        }, 300);

                        if (MainActivity.activeInstance != null) {
                            MainActivity.activeInstance.runOnUiThread(() -> MainActivity.activeInstance.updateVoiceState("listening"));
                        }
                    }

                    @Override
                    public void onBeginningOfSpeech() {
                        if (MainActivity.activeInstance != null) {
                            MainActivity.activeInstance.runOnUiThread(() -> MainActivity.activeInstance.updateVoiceState("speaking"));
                        }
                    }

                    @Override
                    public void onRmsChanged(float rmsdB) {}

                    @Override
                    public void onBufferReceived(byte[] buffer) {}

                    @Override
                    public void onEndOfSpeech() {
                        if (MainActivity.activeInstance != null) {
                            MainActivity.activeInstance.runOnUiThread(() -> MainActivity.activeInstance.updateVoiceState("processing"));
                        }
                    }

                    @Override
                    public void onError(int error) {
                        if (!shouldRun || isTtsSpeaking) return;
                        Log.w(TAG, "Speech recognition error=" + error
                                + (preferOnDeviceRecognizer ? " (on-device; will try system recognizer)" : " (system recognizer)"));

                        if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) {
                            // Normal silence timeout; restart silently without delay
                            scheduleRestart(250);
                        } else if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                            if (speechRecognizer != null) {
                                try { speechRecognizer.cancel(); } catch (Exception ignored) {}
                            }
                            scheduleRestart(500);
                        } else {
                            // A service can exist while its language pack is missing. Fall
                            // back to Android's default recognizer so Hindi/English can use
                            // whichever recognition path the device has available.
                            if (preferOnDeviceRecognizer) preferOnDeviceRecognizer = false;
                            destroyRecognizer();
                            scheduleRestart(500);
                        }
                    }

                    @Override
                    public void onResults(Bundle results) {
                        if (results != null) {
                            ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                            if (matches != null && !matches.isEmpty()) {
                                String chosenMatch = null;
                                boolean waitingForCommand = SystemClock.elapsedRealtime() <= wakeCommandDeadlineElapsed;
                                for (String match : matches) {
                                    if (match == null || match.trim().isEmpty()) continue;
                                    if (!wakeWordMode || waitingForCommand || containsWakeWord(match)) {
                                        chosenMatch = match.trim();
                                        break;
                                    }
                                }

                                if (chosenMatch != null) {
                                    if (wakeWordMode && containsWakeWord(chosenMatch)
                                            && stripWakeWord(chosenMatch).trim().isEmpty()) {
                                        wakeCommandDeadlineElapsed = SystemClock.elapsedRealtime() + 8000L;
                                        notifyWakeWordHeard();
                                    } else if (!wakeWordMode || waitingForCommand || containsWakeWord(chosenMatch)) {
                                        wakeCommandDeadlineElapsed = 0L;
                                        handleRecognizedSpeech(chosenMatch);
                                    }
                                }
                            }
                        }

                        scheduleRestart(600);
                    }

                    @Override
                    public void onPartialResults(Bundle partialResults) {
                        if (partialResults != null && MainActivity.activeInstance != null) {
                            ArrayList<String> partials = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                            if (partials != null && !partials.isEmpty()) {
                                final String text = partials.get(0);
                                MainActivity.activeInstance.runOnUiThread(() -> MainActivity.activeInstance.handleLiveTranscript(text));
                            }
                        }
                    }

                    @Override
                    public void onEvent(int eventType, Bundle params) {}
                });

                speechRecognizer.startListening(recognizerIntent);

            } catch (Exception e) {
                Log.e(TAG, "Error in speech listener start", e);
                destroyRecognizer();
                scheduleRestart(2000);
            }
        });
    }

    private boolean containsWakeWord(String raw) {
        if (raw == null) return false;
        String value = raw.toLowerCase(Locale.ROOT);
        return value.matches("(?s).*\\b(?:hey|ok|okay)\\s+clock\\b.*")
                || value.matches("(?s).*(?:हे|ओके)\\s*क्लॉक.*");
    }

    private String stripWakeWord(String raw) {
        if (raw == null) return "";
        return raw.trim().replaceFirst(
                "(?iu)^(?:(?:hey|ok(?:ay)?|हे|ओके)\\s*)?(?:clock|क्लॉक)[,:.!?\\s-]*",
                "");
    }

    private void notifyWakeWordHeard() {
        if (MainActivity.activeInstance != null) {
            MainActivity.activeInstance.runOnUiThread(() ->
                    MainActivity.activeInstance.updateVoiceState("wake"));
        }
    }

    private void handleRecognizedSpeech(String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        Log.d(TAG, "Speech recognized: " + raw);

        // Restore audio completely so TTS or media can respond loudly
        audioHelper.restoreAllAudio();

        if (MainActivity.activeInstance != null && MainActivity.activeInstance.getWebView() != null) {
            MainActivity.activeInstance.runOnUiThread(() -> MainActivity.activeInstance.handleVoiceInput(raw));
        } else {
            // MainActivity is not currently visible or active; wake it up and deliver command
            Intent activityIntent = new Intent(this, MainActivity.class);
            activityIntent.setAction("com.voiceclock.vc.WAKE_VOICE");
            activityIntent.putExtra("command", raw);
            activityIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            );
            try {
                startActivity(activityIntent);
            } catch (Exception e) {
                Log.e(TAG, "Failed to start MainActivity for voice wake", e);
            }

            Intent broadcast = new Intent("com.voiceclock.vc.VOICE_COMMAND");
            broadcast.setPackage(getPackageName());
            broadcast.putExtra("command", raw);
            sendBroadcast(broadcast);
        }
    }

    public void pauseListeningForTTS() {
        isTtsSpeaking = true;
        mainHandler.removeCallbacks(restartRunnable);
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); } catch (Exception ignored) {}
        }
        if (audioHelper != null) {
            audioHelper.restoreAllAudio();
        }
    }

    public void resumeListeningAfterTTS() {
        isTtsSpeaking = false;
        if (shouldRun) {
            scheduleRestart(400);
        }
    }

    public void setVoiceLanguage(String lang) {
        if (lang != null && !lang.trim().isEmpty()) {
            this.currentVoiceLanguage = lang;
            preferOnDeviceRecognizer = false;
            if (shouldRun && !isTtsSpeaking) {
                if (speechRecognizer != null) {
                    try { speechRecognizer.cancel(); } catch (Exception ignored) {}
                }
                scheduleRestart(250);
            }
        }
    }

    private void destroyRecognizer() {
        if (speechRecognizer != null) {
            try {
                speechRecognizer.cancel();
                speechRecognizer.destroy();
            } catch (Exception ignored) {}
            speechRecognizer = null;
        }
    }

    private void stopListeningAndCleanup() {
        shouldRun = false;
        mainHandler.removeCallbacks(restartRunnable);
        destroyRecognizer();
        if (audioHelper != null) {
            audioHelper.restoreAllAudio();
        }
        releaseCpuWakeLock();
        stopForeground(true);
        activeService = null;

        if (MainActivity.activeInstance != null) {
            MainActivity.activeInstance.runOnUiThread(() -> MainActivity.activeInstance.onVoiceServiceStopped());
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        Log.d(TAG, "App task removed from recents / all tab history. Automatically stopping VoiceAssistantService.");
        stopListeningAndCleanup();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopListeningAndCleanup();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
