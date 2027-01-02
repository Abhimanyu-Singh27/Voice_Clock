const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

const source = fs.readFileSync(path.join(__dirname, '..', 'www', 'script.js'), 'utf8');

function sectionBetween(startMarker, endMarker) {
  const start = source.indexOf(startMarker);
  const end = source.indexOf(endMarker, start + startMarker.length);
  assert.notEqual(start, -1, `Missing source marker: ${startMarker}`);
  assert.notEqual(end, -1, `Missing source marker: ${endMarker}`);
  return source.slice(start, end);
}

function extractFunction(name) {
  const start = source.indexOf(`function ${name}(`);
  assert.notEqual(start, -1, `Repeat helper ${name} is present`);
  const bodyStart = source.indexOf('{', start);
  let depth = 0;
  let end = -1;
  for (let i = bodyStart; i < source.length; i++) {
    if (source[i] === '{') depth++;
    if (source[i] === '}' && --depth === 0) {
      end = i + 1;
      break;
    }
  }
  assert.notEqual(end, -1, `Repeat helper ${name} has a complete body`);
  return source.slice(start, end);
}

function runNextRepeat(item, fromTime) {
  const helpers = new Function(
    `${extractFunction('getConfiguredRepeatIntervalMs')}; ${extractFunction('getNextIntervalRepeatAt')}; return getNextIntervalRepeatAt;`
  )();
  const fn = helpers;
  return fn(item, fromTime);
}

function runSnoozeDuration(item) {
  const intervalFn = extractFunction('getConfiguredRepeatIntervalMs');
  const durationFn = extractFunction('getSnoozeDurationMinutes');
  const helpers = new Function('userSettings', `${intervalFn}; ${durationFn}; return getSnoozeDurationMinutes;`)(
    { snoozeDuration: '10 minutes' }
  );
  return helpers(item);
}

function runSnoozeTarget(item, snoozedAt) {
  const helpers = new Function(
    'userSettings',
    `${extractFunction('getConfiguredRepeatIntervalMs')}; ${extractFunction('getSnoozeDurationMinutes')}; ${extractFunction('getSnoozeTargetTime')}; return getSnoozeTargetTime;`
  )({ snoozeDuration: '10 minutes' });
  return helpers(item, snoozedAt);
}

test('dismissing repeating alarms preserves original time and stores next repeat time', () => {
  const dismiss = sectionBetween('function dismissAlarmById(', 'function handleAlarmSnooze()');
  const repeatBranch = dismiss.slice(dismiss.indexOf('if (hasInterval)'), dismiss.indexOf('} else if (hasDays)'));
  assert.match(repeatBranch, /al\.snoozedUntil\s*=\s*nextTime/);
  assert.match(repeatBranch, /al\.nextRepeatAt\s*=\s*nextTime/);
  assert.doesNotMatch(repeatBranch, /al\.time\s*=/);
  assert.match(dismiss, /!hasInterval\s*&&\s*window\.AndroidVoice\s*&&\s*window\.AndroidVoice\.scheduleAlarm/);
});

test('dismissing repeating tasks preserves original time and stores next repeat time', () => {
  const dismiss = sectionBetween('function dismissTaskById(', 'function handleTaskSnooze()');
  const repeatBranch = dismiss.slice(dismiss.indexOf('if (hasInterval)'), dismiss.indexOf('} else if (hasDays)'));
  assert.match(repeatBranch, /t\.snoozedUntil\s*=\s*nextTime/);
  assert.match(repeatBranch, /t\.nextRepeatAt\s*=\s*nextTime/);
  assert.doesNotMatch(repeatBranch, /t\.time\s*=/);
  assert.match(dismiss, /!hasInterval\s*&&\s*window\.AndroidVoice\s*&&\s*window\.AndroidVoice\.scheduleAlarm/);
});

test('repeat badge stays visible while ringing and points to the next interval', () => {
  const alarmRender = sectionBetween('function renderAlarms()', 'function openEditAlarm(');
  const taskRender = sectionBetween('function renderTasks()', 'function openEditTask(');
  assert.match(alarmRender, /al\.nextRepeatAt\s*>\s*Date\.now\(\)/);
  assert.match(taskRender, /t\.nextRepeatAt\s*>\s*Date\.now\(\)/);
  assert.match(source, /al\.nextRepeatAt\s*=\s*getNextIntervalRepeatAt\(al\)/);
  assert.match(source, /t\.nextRepeatAt\s*=\s*getNextIntervalRepeatAt\(t\)/);
});

test('next repeat calculation honors interval and allowed repeat days', () => {
  const now = new Date(2025, 0, 6, 8, 0).getTime(); // Monday
  assert.equal(runNextRepeat({ repeat: '5 min', repeatDays: [] }, now), now + 5 * 60 * 1000);
  const nextAllowed = runNextRepeat({ repeat: 'custom', intervalMs: 5 * 60 * 1000, repeatDays: [2] }, now);
  assert.equal(new Date(nextAllowed).getDay(), 2); // Tuesday
  assert.ok(nextAllowed > now);
});

test('snooze label and snooze duration use the configured repeat interval', () => {
  assert.equal(runSnoozeDuration({ repeat: '1 min', intervalMs: null }), 1);
  assert.equal(runSnoozeDuration({ repeat: '5 min', intervalMs: 300000 }), 5);
  assert.equal(runSnoozeDuration({ repeat: 'custom', intervalMs: 120000 }), 2);
  assert.equal(runSnoozeDuration({ repeat: 'once', intervalMs: null }), 10);
  assert.match(source, /const snoozeMins = getSnoozeDurationMinutes\(al\)/);
  assert.match(source, /const snoozeMins = getSnoozeDurationMinutes\(t\)/);
});

test('casual alarms keep weekday repetition and hide interval repetition while editing', () => {
  assert.match(source, /creationMode:\s*isCasual\s*\?\s*'casual'\s*:\s*'advanced'/);
  assert.match(source, /function isCasualAlarmRecord\(al\)/);
  assert.match(source, /return hasDays && !hasInterval/);
  assert.match(source, /editAlarmAdvancedRepeatControls'\)\?\.classList\.toggle\('hidden',\s*isCasualAlarm\)/);
  assert.match(source, /const rep = isCasualAlarm \? 'once'/);
  const html = fs.readFileSync(path.join(__dirname, '..', 'www', 'index.html'), 'utf8');
  assert.match(html, /<div id="editAlarmAdvancedRepeatControls">[\s\S]*?<select id="editAlarmRepeat">/);
});

test('scheduled snooze aligns to the next interval boundary by default', () => {
  const scheduled = new Date(2025, 0, 6, 12, 30, 0).getTime();
  const pressed = scheduled + 20_000;
  const repeatingItem = { time: new Date(scheduled), repeat: '1 min', intervalMs: 60_000, snoozeMode: 'scheduled' };
  assert.equal(runSnoozeTarget(repeatingItem, pressed), scheduled + 60_000);
  assert.equal(runSnoozeTarget({ ...repeatingItem, snoozeMode: 'from_now' }, pressed), pressed + 60_000);
  assert.equal(
    runSnoozeTarget({ time: new Date(scheduled), repeat: 'once', snoozeMode: 'scheduled' }, pressed),
    scheduled + 10 * 60_000
  );
  const html = fs.readFileSync(path.join(__dirname, '..', 'www', 'index.html'), 'utf8');
  for (const id of ['alarmSnoozeMode', 'editAlarmSnoozeMode', 'taskSnoozeMode', 'editTaskSnoozeMode']) {
    assert.match(html, new RegExp(`<select id="${id}"[\\s\\S]*?<option value="scheduled">Exact scheduled time</option>[\\s\\S]*?<option value="from_now">Exact snooze time</option>`));
  }
});

test('scheduled snooze uses the occurrence that is ringing after a repeated dismissal', () => {
  const original = new Date(2025, 0, 6, 12, 30, 0).getTime();
  const nextOccurrence = original + 80_000; // Dismiss scheduling shifted this occurrence by 20 seconds.
  const pressed = nextOccurrence + 20_000;
  const repeatingItem = {
    time: new Date(original),
    currentScheduledTime: nextOccurrence,
    ringing: true,
    repeat: '1 min',
    intervalMs: 60_000,
    snoozeMode: 'scheduled'
  };
  assert.equal(runSnoozeTarget(repeatingItem, pressed), nextOccurrence + 60_000);

  const pendingItem = { ...repeatingItem, ringing: false, currentScheduledTime: null, snoozedUntil: nextOccurrence };
  assert.equal(runSnoozeTarget(pendingItem, pressed), nextOccurrence + 60_000);
});

test('re-enabling a missed repeating alarm or task skips to the next interval and notifies', () => {
  const prepareSource = extractFunction('prepareScheduledItemAfterEnable');
  const now = 1_800_000_000_000;
  const notices = [];
  const prepare = new Function(
    'userSettings', 'window', 'formatAlarmTimeString', 'showPopup', 'Date',
    `${prepareSource}; return prepareScheduledItemAfterEnable;`
  )(
    { appLanguage: 'en' },
    { AndroidVoice: { showMissedScheduleNotification: (title, message) => notices.push({ title, message }) } },
    () => '12:30 PM',
    () => assert.fail('Native notification bridge should be used'),
    class FixedDate extends Date { static now() { return now; } }
  );

  for (const [kind, item] of [
    ['alarm', { id: 'alarm-1', label: 'Medicine', time: new Date(now - 190_000), repeat: '1 min', intervalMs: 60_000 }],
    ['task', { id: 'task-1', title: 'Check oven', time: new Date(now - 190_000), repeat: '1 min', intervalMs: 60_000 }]
  ]) {
    const missedAt = item.time.getTime();
    const nextAt = prepare(item, kind);
    assert.equal(nextAt, now - 190_000 + 4 * 60_000);
    assert.equal(item.nextRepeatAt, nextAt);
    assert.equal(item.snoozedUntil, nextAt);
    assert.ok(nextAt > now);
    assert.equal(notices.at(-1).title, kind === 'task' ? 'Missed task' : 'Missed alarm');
    assert.match(notices.at(-1).message, /passed while it was disabled/);
    assert.notEqual(nextAt, missedAt, 'The missed occurrence is skipped without ringing');
  }
});

test('re-enabling before a repeating interval leaves its scheduled occurrence unchanged', () => {
  const prepareSource = extractFunction('prepareScheduledItemAfterEnable');
  const scheduledAt = 1_800_000_060_000;
  const notices = [];
  const prepare = new Function(
    'userSettings', 'window', 'formatAlarmTimeString', 'showPopup', 'Date',
    `${prepareSource}; return prepareScheduledItemAfterEnable;`
  )(
    { appLanguage: 'en' },
    { AndroidVoice: { showMissedScheduleNotification: (...args) => notices.push(args) } },
    () => '12:31 PM', () => {},
    class FixedDate extends Date { static now() { return scheduledAt - 10_000; } }
  );
  const item = { time: new Date(scheduledAt), intervalMs: 60_000, nextRepeatAt: scheduledAt };
  assert.equal(prepare(item, 'alarm'), scheduledAt);
  assert.equal(item.nextRepeatAt, scheduledAt);
  assert.deepEqual(notices, []);
});

test('uploaded alarm audio is read, persisted, restored, and played on Android', () => {
  const mainActivity = fs.readFileSync(path.join(__dirname, '..', 'android', 'app', 'src', 'main', 'java', 'com', 'voiceclock', 'vc', 'MainActivity.java'), 'utf8');
  const alarmService = fs.readFileSync(path.join(__dirname, '..', 'android', 'app', 'src', 'main', 'java', 'com', 'voiceclock', 'vc', 'AlarmService.java'), 'utf8');
  assert.match(source, /reader\.readAsDataURL\(file\)/);
  assert.match(source, /al\.mode === 'upload' \? \(al\.audioData \|\| ''\) : ''/);
  assert.match(mainActivity, /persistAlarmAudio\(alarmId, audioData\)/);
  assert.match(mainActivity, /getExtensionFromMimeType\(mimeType\)/);
  assert.match(mainActivity, /serviceIntent\.putExtra\("uri", sa\.audioUri\)/);
  assert.match(alarmService, /if \(\(uri == null \|\| uri\.trim\(\)\.isEmpty\(\)\) && savedAlarm != null\) uri = savedAlarm\.audioUri/);
  assert.match(alarmService, /mediaPlayer\.setDataSource\(this, Uri\.parse\(uri\)\)/);
  assert.match(alarmService, /mediaPlayer\.start\(\)/);
});

test('release metadata exposes version 1.1.1 and scanner has APK release handling', () => {
  const build = fs.readFileSync(path.join(__dirname, '..', 'android', 'app', 'build.gradle'), 'utf8');
  const manifest = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'update-manifest.json'), 'utf8').replace(/^\uFEFF/, ''));
  assert.match(build, /versionCode 3/);
  assert.match(build, /versionName "1\.1\.1"/);
  assert.equal(manifest.latestVersion, '1.1.1');
  assert.match(manifest.downloadUrl, /releases\/download\/v1\.1\.1\/VoiceClock-v1\.1\.1\.apk$/);
  assert.match(source, /GITHUB_RELEASES_API = 'https:\/\/api\.github\.com\/repos\/Abhimanyu-Singh27\/Voice_Clock\/releases\/latest'/);
  assert.match(source, /a\.name\.toLowerCase\(\)\.endsWith\('\.apk'\)/);
});
