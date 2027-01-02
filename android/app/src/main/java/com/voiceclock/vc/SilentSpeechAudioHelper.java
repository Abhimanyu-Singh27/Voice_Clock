package com.voiceclock.vc;

import android.content.Context;

/** Compatibility facade for old call sites. Speech recognition must not change system audio. */
public final class SilentSpeechAudioHelper {

    private static volatile SilentSpeechAudioHelper instance;

    public SilentSpeechAudioHelper(Context context) {}

    public static synchronized SilentSpeechAudioHelper getInstance(Context context) {
        if (instance == null) instance = new SilentSpeechAudioHelper(context);
        return instance;
    }

    /** Kept for compatibility; recognizer startup no longer mutes any audio stream. */
    public synchronized void muteBeforeStartListening() {}

    public synchronized void unmuteMusicAfterStart() {}

    public synchronized void restoreAllAudio() {}

    public synchronized boolean isCurrentlyMuted() {
        return false;
    }

    public static void restoreGlobalAudio(Context context) {}
}
