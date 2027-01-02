package com.voiceclock.vc;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class AlarmActivity extends AppCompatActivity {

    public static volatile boolean isShowingAlarmScreen = false;

    private String alarmId;
    private String label;
    private String type;
    private String text;
    private String voice;
    private Handler timeHandler;
    private Runnable timeRunnable;
    private TextView clockView;
    private Vibrator vibrator;
    private BroadcastReceiver dismissReceiver;
    private boolean isDismissReceiverRegistered = false;
    private PowerManager.WakeLock activityWakeLock;
    private long createTimestamp = 0;
    private long intervalMs = 0;
    private boolean hasGainedFocus = false;
    private boolean actionHandled = false;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hasGainedFocus = true;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        isShowingAlarmScreen = true;
        createTimestamp = System.currentTimeMillis();

        // 1. Forcefully wake up screen and display UI directly over lockscreen
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }

        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON
        );

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            try {
                activityWakeLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "VoiceClock:AlarmActivityWake"
                );
                activityWakeLock.setReferenceCounted(false);
                activityWakeLock.acquire(120000); // Keep screen actively awake for 2 mins while ringing
            } catch (Exception ignored) {}
        }

        setContentView(R.layout.activity_alarm);

        alarmId = getIntent().getStringExtra("alarmId");
        if (alarmId == null || !AlarmPreferences.isAlarmActive(this, alarmId)
                || AlarmPreferences.isAlarmPermanentlyDeleted(this, alarmId)) {
            Log.w("VOICE_CLOCK", "AlarmActivity: Alarm " + alarmId + " is blacklisted/deleted. Dismissing immediately!");
            finishAlarmActivitySilently();
            return;
        }

        label = getIntent().getStringExtra("label");
        type = getIntent().getStringExtra("type");
        text = getIntent().getStringExtra("text");
        voice = getIntent().getStringExtra("voice");
        intervalMs = getIntent().getLongExtra("intervalMs", 0);
        if (intervalMs <= 0 && alarmId != null) {
            AlarmPreferences.SavedAlarm sa = AlarmPreferences.getAlarm(this, alarmId);
            if (sa != null && sa.intervalMs > 0) {
                intervalMs = sa.intervalMs;
            }
        }

        // 2. Ensure AlarmService is running to play voice TTS / audio loop and maintain foreground notification
        try {
            Intent serviceIntent = new Intent(this, AlarmService.class);
            serviceIntent.setAction("START_ALARM");
            if (getIntent().getExtras() != null) {
                serviceIntent.putExtras(getIntent().getExtras());
            }
            ContextCompat.startForegroundService(this, serviceIntent);
        } catch (Exception e) {
            e.printStackTrace();
        }

        // 3. Start repeating vibration for alarm
        if (AlarmPreferences.isTimerVibrate(this)) {
            try {
                vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (vibrator != null && vibrator.hasVibrator()) {
                    long[] pattern = { 0, 800, 600 };
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        android.media.AudioAttributes audioAttributes = new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build();
                        vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0), audioAttributes);
                    } else {
                        vibrator.vibrate(pattern, 0);
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        // SCREEN_OFF also occurs on timeout and during system transitions.
        // It cannot reliably identify a physical power-button press.
        // Keep ringing until an explicit alarm action or configured timeout.

        // 5. Listen for external dismiss broadcast (e.g. from notification actions)
        dismissReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent != null && "com.voiceclock.vc.ACTION_DISMISS_ALARM_ACTIVITY".equals(intent.getAction())) {
                    finishAlarmActivitySilently();
                }
            }
        };
        IntentFilter dismissFilter = new IntentFilter("com.voiceclock.vc.ACTION_DISMISS_ALARM_ACTIVITY");
        ContextCompat.registerReceiver(this, dismissReceiver, dismissFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
        isDismissReceiverRegistered = true;

        clockView = findViewById(R.id.alarmClock);
        View btnSnooze = findViewById(R.id.btnSnooze);
        View btnCenter = findViewById(R.id.btnCenterAlarm);
        View btnDismiss = findViewById(R.id.btnDismiss);

        updateSwipeHintText();

        updateAlarmData(getIntent());

        // Update time display HH:mm
        updateTimeDisplay();
        timeHandler = new Handler(Looper.getMainLooper());
        timeRunnable = new Runnable() {
            @Override
            public void run() {
                updateTimeDisplay();
                timeHandler.postDelayed(this, 1000);
            }
        };
        timeHandler.postDelayed(timeRunnable, 1000);

        btnSnooze.setOnClickListener(v -> performSnooze());
        btnDismiss.setOnClickListener(v -> performDismiss());
        btnSnooze.setContentDescription("Snooze");
        btnDismiss.setContentDescription("Dismiss");

        if ("hi".equalsIgnoreCase(AlarmPreferences.getAppLanguage(this))) {
            btnSnooze.setContentDescription("स्नूज़");
            btnDismiss.setContentDescription("बंद करें");
        }

        // Accept horizontal swipes from the center, either icon, or the screen
        // background. The labeled buttons also work with taps and accessibility.
        btnCenter.setOnTouchListener(alarmSwipeListener(btnCenter, false));
        btnSnooze.setOnTouchListener(alarmSwipeListener(btnCenter, true));
        btnDismiss.setOnTouchListener(alarmSwipeListener(btnCenter, true));
        findViewById(R.id.bottomButtonsTrack).setOnTouchListener(alarmSwipeListener(btnCenter, false));
        findViewById(R.id.bottomControls).setOnTouchListener(alarmSwipeListener(btnCenter, false));
        findViewById(android.R.id.content).setOnTouchListener(alarmSwipeListener(btnCenter, false));
    }

    private View.OnTouchListener alarmSwipeListener(View center, boolean allowClick) {
        final float density = getResources().getDisplayMetrics().density;
        final float threshold = 40f * density;
        final float maxDrag = 95f * density;
        final int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        return new View.OnTouchListener() {
            private float downX, downY;
            private boolean tracking;

            private void reset() {
                center.animate().translationX(0f).setDuration(160).start();
                View left = findViewById(R.id.btnSnooze);
                View right = findViewById(R.id.btnDismiss);
                left.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start();
                right.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start();
            }

            @Override public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        tracking = true;
                        center.animate().cancel();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!tracking) return false;
                        float dx = event.getRawX() - downX;
                        if (Math.abs(dx) > slop) {
                            center.setTranslationX(Math.max(-maxDrag, Math.min(maxDrag, dx)));
                            float progress = Math.min(1f, Math.abs(dx) / threshold);
                            View left = findViewById(R.id.btnSnooze);
                            View right = findViewById(R.id.btnDismiss);
                            View target = dx < 0 ? left : right;
                            View other = dx < 0 ? right : left;
                            target.setScaleX(1f + progress * 0.3f);
                            target.setScaleY(1f + progress * 0.3f);
                            other.setScaleX(1f - progress * 0.3f);
                            other.setScaleY(1f - progress * 0.3f);
                            other.setAlpha(1f - progress * 0.8f);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!tracking) return false;
                        tracking = false;
                        float x = event.getRawX() - downX;
                        float y = event.getRawY() - downY;
                        reset();
                        if (Math.abs(x) >= threshold && Math.abs(x) > Math.abs(y)) {
                            if (x < 0) performSnooze();
                            else performDismiss();
                        } else if (allowClick && Math.abs(x) <= slop && Math.abs(y) <= slop) {
                            view.performClick();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        tracking = false;
                        reset();
                        return true;
                    default:
                        return true;
                }
            }
        };
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON
        );
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON
        );
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        actionHandled = false;
        createTimestamp = System.currentTimeMillis();
        hasGainedFocus = false;

        String newId = intent != null ? intent.getStringExtra("alarmId") : null;
        if (newId == null || !AlarmPreferences.isAlarmActive(this, newId)) {
            Log.w("VOICE_CLOCK", "AlarmActivity received an inactive alarm");
            finishAlarmActivitySilently();
            return;
        }

        // Reacquire screen wake lock with ACQUIRE_CAUSES_WAKEUP to forcefully wake sleeping display
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            try {
                if (activityWakeLock != null && activityWakeLock.isHeld()) {
                    activityWakeLock.release();
                }
                activityWakeLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "VoiceClock:AlarmActivityWake"
                );
                activityWakeLock.setReferenceCounted(false);
                activityWakeLock.acquire(120000);
            } catch (Exception ignored) {}
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON
        );

        updateAlarmData(intent);
        updateTimeDisplay();

        // Ensure AlarmService is running to play voice TTS / audio and maintain notification
        try {
            Intent serviceIntent = new Intent(this, AlarmService.class);
            serviceIntent.setAction("START_ALARM");
            if (intent != null && intent.getExtras() != null) {
                serviceIntent.putExtras(intent.getExtras());
            }
            ContextCompat.startForegroundService(this, serviceIntent);
        } catch (Exception e) {
            e.printStackTrace();
        }

        // Restart repeating vibration if enabled
        if (AlarmPreferences.isTimerVibrate(this)) {
            try {
                if (vibrator != null) {
                    vibrator.cancel();
                }
                vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (vibrator != null && vibrator.hasVibrator()) {
                    long[] pattern = { 0, 800, 600 };
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        android.media.AudioAttributes audioAttributes = new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build();
                        vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0), audioAttributes);
                    } else {
                        vibrator.vibrate(pattern, 0);
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private void updateAlarmData(Intent intent) {
        if (intent == null) return;
        alarmId = intent.getStringExtra("alarmId");
        label = intent.getStringExtra("label");
        type = intent.getStringExtra("type");
        text = intent.getStringExtra("text");
        voice = intent.getStringExtra("voice");

        long extraInterval = intent.getLongExtra("intervalMs", 0);
        if (extraInterval > 0) {
            intervalMs = extraInterval;
        } else if (intervalMs <= 0 && alarmId != null) {
            AlarmPreferences.SavedAlarm sa = AlarmPreferences.getAlarm(this, alarmId);
            if (sa != null && sa.intervalMs > 0) {
                intervalMs = sa.intervalMs;
            }
        }
        updateSwipeHintText();

        TextView titleView = findViewById(R.id.alarmTitle);
        TextView messageView = findViewById(R.id.alarmMessage);
        boolean isHi = "hi".equalsIgnoreCase(AlarmPreferences.getAppLanguage(this));

        if (titleView != null) {
            if (label != null && !label.trim().isEmpty() && !label.equalsIgnoreCase("Alarm") && !label.equalsIgnoreCase("अलार्म") && !label.equalsIgnoreCase("Task") && !label.equalsIgnoreCase("कार्य")) {
                titleView.setText(label);
            } else if ("task".equalsIgnoreCase(type)) {
                titleView.setText(isHi ? "कार्य" : "Task");
            } else {
                titleView.setText(isHi ? "अलार्म" : "Alarm");
            }
        }

        if (messageView != null) {
            if (text != null && !text.trim().isEmpty() && !text.equalsIgnoreCase(label)) {
                messageView.setText(text);
                messageView.setVisibility(View.VISIBLE);
            } else {
                messageView.setVisibility(View.GONE);
            }
        }
    }

    private void updateSwipeHintText() {
        TextView swipeHint = findViewById(R.id.swipeHintText);
        if (swipeHint != null) {
            boolean isHi = "hi".equalsIgnoreCase(AlarmPreferences.getAppLanguage(this));
            int snoozeMinutes = 10;
            if (intervalMs > 0) {
                snoozeMinutes = (int) Math.max(1, Math.round((double) intervalMs / 60000.0));
            } else {
                int defMins = AlarmPreferences.getSnoozeDuration(this);
                if (defMins > 0) snoozeMinutes = defMins;
            }
            if (isHi) {
                swipeHint.setText("◂ स्नूज़ (" + snoozeMinutes + " मिनट)      बंद करने के लिए स्लाइड करें ▸");
            } else {
                swipeHint.setText("◂ Slide left to Snooze (" + snoozeMinutes + "m)      Slide right to Dismiss ▸");
            }
        }
    }

    private void updateTimeDisplay() {
        if (clockView != null) {
            SimpleDateFormat sdf = new SimpleDateFormat("hh:mm", Locale.getDefault());
            long triggerTime = 0L;
            if (alarmId != null) {
                AlarmPreferences.SavedAlarm sa = AlarmPreferences.getAlarm(this, alarmId);
                if (sa != null) {
                    boolean snoozedTrigger = getIntent() != null
                            && getIntent().getBooleanExtra("isSnoozedTrigger", false);
                    triggerTime = snoozedTrigger && sa.originalTriggerTime > 0L
                            ? sa.originalTriggerTime : sa.triggerTime;
                }
            }
            if (triggerTime <= 0 && getIntent() != null) {
                triggerTime = getIntent().getLongExtra("triggerTime", 0L);
            }
            if (triggerTime > 0) {
                clockView.setText(sdf.format(new Date(triggerTime)));
            } else {
                clockView.setText(sdf.format(new Date()));
            }
        }
    }

    private void finishAlarmActivitySilently() {
        // A dismiss broadcast can finish the screen as it turns off. Ignore the
        // queued power-button screen-off event so it cannot convert dismiss to snooze.
        actionHandled = true;
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            finishAndRemoveTask();
        } else {
            finish();
        }
    }

    private void performDismiss() {
        // Ignore a queued power/volume event from the screen that just snoozed.
        if (actionHandled) return;
        actionHandled = true;
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }

        // Instantly stop ringing service and cut off audio
        AlarmService.stopRinging(this, alarmId);

        // Cancel system notifications for this alarm
        AlarmNotificationHelper.cancelAlarmNotification(this, alarmId);

        if (alarmId != null) {
            AlarmPreferences.recordPendingAction(this, alarmId, "dismiss");
            AlarmPreferences.rescheduleNextTrigger(this, alarmId);
        }

        // Inform MainActivity via broadcast so in-app state updates
        try {
            Intent bIntent = new Intent("com.voiceclock.vc.ACTION_ALARM_EVENT");
            bIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            bIntent.putExtra("action", "dismiss");
            bIntent.putExtra("alarmId", alarmId);
            bIntent.setPackage(getPackageName());
            sendBroadcast(bIntent);
        } catch (Exception ignored) {}

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            finishAndRemoveTask();
        } else {
            finish();
        }
    }

    private void performSnooze() {
        if (actionHandled) return;
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }

        if (alarmId != null && AlarmPreferences.isAlarmPermanentlyDeleted(this, alarmId)) {
            Log.w("VOICE_CLOCK", "AlarmActivity performSnooze: Alarm " + alarmId + " is deleted. Aborting.");
            AlarmPreferences.cancelAllAlarmIntents(this, alarmId);
            finishAlarmActivitySilently();
            return;
        }

        int snoozeMins = intervalMs > 0
                ? (int) Math.max(1, Math.round((double) intervalMs / 60000.0))
                : AlarmPreferences.getSnoozeDuration(this);
        if (snoozeMins <= 0) snoozeMins = 10;
        long trigger = AlarmPreferences.getNextSnoozeTime(this, alarmId, System.currentTimeMillis(), snoozeMins);
        actionHandled = true;

        if (alarmId != null) {
            AlarmPreferences.snoozeAlarm(this, alarmId, trigger);
            AlarmPreferences.recordPendingAction(this, alarmId, "snooze");

            AlarmPreferences.SavedAlarm sa = AlarmPreferences.getAlarm(this, alarmId);
            String finalLabel = (sa != null && sa.label != null) ? sa.label : label;
            String finalType = (sa != null && sa.type != null) ? sa.type : type;
            String finalText = (sa != null && sa.text != null) ? sa.text : text;
            String finalVoice = (sa != null && sa.voice != null) ? sa.voice : voice;
            long finalInterval = (sa != null && sa.intervalMs > 0) ? sa.intervalMs : intervalMs;

            AlarmPreferences.scheduleSnoozedAlarm(
                    this,
                    alarmId,
                    trigger,
                    finalLabel,
                    finalType,
                    finalText,
                    finalVoice,
                    finalInterval
            );
        }

        // Instantly stop current ringing service audio
        AlarmService.stopRinging(this, alarmId);
        AlarmNotificationHelper.cancelAlarmNotification(this, alarmId);

        // Inform MainActivity via broadcast
        try {
            Intent bIntent = new Intent("com.voiceclock.vc.ACTION_ALARM_EVENT");
            bIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            bIntent.putExtra("action", "snooze");
            bIntent.putExtra("alarmId", alarmId);
            bIntent.putExtra("intervalMs", intervalMs);
            bIntent.putExtra("snoozeMins", snoozeMins);
            bIntent.setPackage(getPackageName());
            sendBroadcast(bIntent);
        } catch (Exception ignored) {}

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            finishAndRemoveTask();
        } else {
            finish();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int keyCode = event.getKeyCode();
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                String volAction = AlarmPreferences.getVolumeButtonAction(this);
                if ("Remind me later".equalsIgnoreCase(volAction) || "Snooze".equalsIgnoreCase(volAction)) {
                    performSnooze();
                    return true;
                } else if ("Dismiss".equalsIgnoreCase(volAction)) {
                    performDismiss();
                    return true;
                } else if ("Do nothing".equalsIgnoreCase(volAction)) {
                    return true;
                }
                // Else "Control volume" -> let system handle volume
            } else if (keyCode == KeyEvent.KEYCODE_POWER && event.getRepeatCount() == 0) {
                // Most devices reserve Power for the system. Honor the setting
                // only when Android actually delivers a key event to this activity.
                String powerAction = AlarmPreferences.getPowerButtonAction(this);
                if ("Dismiss".equalsIgnoreCase(powerAction)) performDismiss();
                else if ("Remind me later".equalsIgnoreCase(powerAction) || "Snooze".equalsIgnoreCase(powerAction)) performSnooze();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_BACK) {
                performSnooze();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        isShowingAlarmScreen = false;
        if (activityWakeLock != null && activityWakeLock.isHeld()) {
            try { activityWakeLock.release(); } catch (Exception ignored) {}
        }
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }
        if (isDismissReceiverRegistered && dismissReceiver != null) {
            try { unregisterReceiver(dismissReceiver); } catch (Exception ignored) {}
            isDismissReceiverRegistered = false;
        }
        if (timeHandler != null && timeRunnable != null) {
            timeHandler.removeCallbacks(timeRunnable);
        }
        super.onDestroy();
    }
}
