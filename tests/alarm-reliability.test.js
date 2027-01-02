const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const root = path.join(__dirname, '..');
const native = name => fs.readFileSync(path.join(root, 'android/app/src/main/java/com/voiceclock/vc', name + '.java'), 'utf8');
const script = fs.readFileSync(path.join(root, 'www/script.js'), 'utf8');

test('primary alarm clock remains independent of the bounded pre-wake fallback', () => {
  const prefs = native('AlarmPreferences');
  const receiver = native('AlarmReceiver');
  assert.match(prefs, /alarmManager\.setAlarmClock\(clockInfo, broadcastPi\)/);
  const schedule = prefs.slice(prefs.indexOf('private static void scheduleAlarmClock('), prefs.indexOf('private static void warnSchedulingUnavailable('));
  assert.match(schedule, /setExactAndAllowWhileIdle\(AlarmManager\.RTC_WAKEUP, prepareAt, guardPi\)/);
  assert.match(receiver, /AlarmWakeGuardService\.arm\(context, intent\)/);
  assert.match(native('AlarmWakeGuardService'), /ACTION_ALARM_GUARD_/);
});

test('restoring an overdue alarm never records a user dismissal', () => {
  const boot = native('BootReceiver');
  const prefs = native('AlarmPreferences');
  assert.match(boot, /Math\.max\(alarm\.triggerTime, now \+ offset \+ 1000L\)/);
  assert.match(boot, /AlarmTriggerQueue\.contains\(context, alarm\.id\)/);
  const reschedule = prefs.slice(prefs.indexOf('long rescheduleNextTrigger('), prefs.indexOf('void permanentlyDeleteAlarm('));
  assert.doesNotMatch(reschedule, /recordPendingAction/);
  assert.match(native('MainActivity'), /BootReceiver\.restoreAlarms\(this\)/);
});

test('automatic silence and screen-off transitions cannot masquerade as user dismissals', () => {
  const service = native('AlarmService');
  const activity = native('AlarmActivity');
  const silence = service.slice(service.indexOf('autoSilenceRunnable = () ->'), service.indexOf('silenceHandler.postDelayed'));
  assert.match(silence, /"silenced"/);
  assert.doesNotMatch(silence, /"dismiss"/);
  assert.doesNotMatch(activity, /Intent\.ACTION_SCREEN_OFF/);
  assert.match(script, /if \(action === 'silenced'\)/);
  assert.match(service, /startBackupSound\(\)/);
});

test('backup delivery is idle-capable, canceled on success, and deduplicated', () => {
  const prefs = native('AlarmPreferences');
  const receiver = native('AlarmReceiver');
  assert.match(prefs, /setAlarmClock\(new AlarmManager\.AlarmClockInfo\(backupTime, showPi\), backupPi\)/);
  assert.match(prefs, /long backupTime = scheduledTrigger \+ 15000L/);
  assert.match(receiver, /"clock_backup_delivered"/);
  assert.match(prefs, /lastDeliveredOccurrence/);
  assert.match(receiver, /claimDelivery\(context, alarmId, occurrence\)/);
  assert.match(receiver, /cancelBackupTrigger\(context, alarmId\)/);
  assert.match(receiver, /releaseDelivery\(context, alarmId, occurrence\)/);
});

test('alarm health records delivery and audio without storing message text', () => {
  const health = native('AlarmHealthLog');
  assert.match(health, /LIMIT = 100/);
  assert.doesNotMatch(health, /put\("label"|put\("text"/);
  assert.match(native('AlarmReceiver'), /record\(context, "delivered"/);
  assert.match(native('AlarmService'), /"speech_started"/);
  assert.match(native('AlarmService'), /"backup_audio_started"/);
  assert.match(script, /getAlarmHealthJson/);
});

test('alarm permission review opens the relevant Android permission settings', () => {
  const activity = native('MainActivity');
  assert.match(activity, /result\.put\("powerSaver", pm != null && pm\.isPowerSaveMode\(\)\)/);
  assert.match(activity, /ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS/);
  assert.match(activity, /ACTION_REQUEST_SCHEDULE_EXACT_ALARM/);
  assert.match(activity, /ACTION_APP_NOTIFICATION_SETTINGS/);
  assert.match(script, /reviewAlarmPermissions\(\)/);
});

test('opt-in CPU protection dispatches at the deadline and preserves the OS fallback', () => {
  const protection = native('AlarmCpuProtectionService');
  const prefs = native('AlarmPreferences');
  const receiver = native('AlarmReceiver');
  assert.match(protection, /lock\.acquire\(duration\)/);
  assert.match(protection, /handler\.postDelayed\(fire,/);
  assert.match(protection, /isDeliveryClaimed\(this, alarmId, deadline\)/);
  assert.match(protection, /new AlarmReceiver\(\)\.onReceive\(this, trigger\)/);
  assert.match(receiver, /ACTION_ALARM_CPU_PROTECTED_/);
  assert.match(prefs, /setAlarmClock\(clockInfo, broadcastPi\)/);
  assert.match(protection, /isIgnoringBatteryOptimizations/);
  assert.match(protection, /MAX_AHEAD_MS = 12 \*/);
});
