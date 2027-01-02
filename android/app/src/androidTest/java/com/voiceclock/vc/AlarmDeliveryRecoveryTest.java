package com.voiceclock.vc;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AlarmDeliveryRecoveryTest {
    @Test public void duplicateOccurrenceIsClaimedOnlyOnce() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String id = "TEST_DELIVERY_CLAIM";
        long at = System.currentTimeMillis() + 60000L;
        try {
            AlarmPreferences.saveAlarm(context, id, at, "Test", "tts", "Test");
            assertTrue(AlarmPreferences.claimDelivery(context, id, at));
            assertFalse(AlarmPreferences.claimDelivery(context, id, at));
            AlarmPreferences.releaseDelivery(context, id, at);
            assertTrue(AlarmPreferences.claimDelivery(context, id, at));
        } finally {
            AlarmPreferences.cancelAllAlarmIntents(context, id);
            AlarmPreferences.permanentlyDeleteAlarm(context, id);
        }
    }

    @Test public void backupDeliversWhenPrimaryIsCanceled() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String id = "TEST_BACKUP_DELIVERY";
        long at = System.currentTimeMillis() + 5000L;
        try {
            AlarmPreferences.saveAlarm(context, id, at, "Backup test", "tts", "Backup test");
            AlarmPreferences.scheduleAlarmClock(context, id, at, "Backup test", "tts", "Backup test", "female_1", 0L);
            AlarmPreferences.cancelPrimaryTrigger(context, id);
            long deadline = at + 45000L;
            boolean delivered = false;
            while (System.currentTimeMillis() < deadline && !delivered) {
                JSONArray events = new JSONArray(AlarmHealthLog.read(context));
                for (int i = 0; i < events.length(); i++) {
                    JSONObject event = events.optJSONObject(i);
                    if (event != null && id.equals(event.optString("id"))
                            && "delivered".equals(event.optString("event"))
                            && event.optLong("expected") == at) delivered = true;
                }
                if (!delivered) Thread.sleep(500L);
            }
            assertTrue("Delayed idle-capable backup did not deliver", delivered);
        } finally {
            AlarmPreferences.cancelAllAlarmIntents(context, id);
            AlarmPreferences.permanentlyDeleteAlarm(context, id);
        }
    }
}
