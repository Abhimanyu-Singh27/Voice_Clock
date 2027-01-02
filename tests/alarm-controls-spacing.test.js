const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

test('alarm and task cards have a separate scrolling area above the add button', () => {
  const css = fs.readFileSync(path.join(__dirname, '../www/style.css'), 'utf8');
  assert.match(css, /#alarmListView:not\(\.hidden\),\s*#taskListView:not\(\.hidden\)\s*\{[^}]*display:\s*flex/);
  assert.match(css, /#alarmsList,\s*#tasksList\s*\{[^}]*overflow-y:\s*auto/);
  assert.match(css, /\.fab-wrapper\s*\{[^}]*position:\s*static;[^}]*padding:/);
});

test('ringing screen retains the original swipe controls for overnight tests', () => {
  const base = path.join(__dirname, '../android/app/src/main');
  const layout = fs.readFileSync(path.join(base, 'res/layout/activity_alarm.xml'), 'utf8');
  const activity = fs.readFileSync(path.join(base, 'java/com/voiceclock/vc/AlarmActivity.java'), 'utf8');
  const main = fs.readFileSync(path.join(base, 'java/com/voiceclock/vc/MainActivity.java'), 'utf8');
  assert.match(layout, /btnCenterAlarm/);
  assert.doesNotMatch(layout, /btnSnoozeText|btnDismissText/);
  assert.match(activity, /android\.R\.id\.content\)\.setOnTouchListener/);
  assert.match(activity, /if \(x < 0\) performSnooze\(\)/);
  assert.match(activity, /else performDismiss\(\)/);
  assert.match(main, /id\.startsWith\(OvernightAlarmTest\.PREFIX\)/);
});
