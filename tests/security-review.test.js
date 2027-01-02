const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

test('incoming public-topic reminders require approval even for saved contacts', () => {
  const source = require('node:fs').readFileSync('www/script.js', 'utf8');
  const start = source.indexOf('  function handleIncomingPubSubMessage(msg)');
  const end = source.indexOf('  function startFamilyRealtimeSync()', start);
  assert.ok(start >= 0 && end > start);
  const context = {
    userSettings: { appLanguage: 'en' },
    receivedReminders: [], notificationsList: [],
    saveReceivedReminders() {}, saveNotifications() {}, showPopup() {},
    recordAppActivity() {},
    renderReceivedReminders() {}, renderNotifications() {}, updateReminderBadges() {},
    isVcIdTrusted() { return true; },
    window: { AndroidVoice: { scheduleAlarm() { throw new Error('Unexpected automatic scheduling'); } } }
  };
  vm.runInNewContext(source.slice(start, end), context);
  context.handleIncomingPubSubMessage({
    type: 'reminder_request', reminderId: 'REM123', senderVcId: 'VC-TEST',
    title: 'Reminder', timeIso: '2030-01-01T07:30:00Z'
  });
  assert.equal(context.receivedReminders.length, 1);
  assert.equal(context.receivedReminders[0].status, 'pending');
  context.handleIncomingPubSubMessage({
    type: 'reminder_request', reminderId: 'REM124', title: 'Invalid',
    timeIso: '2030-01-01T07:30:00Z', repeatDays: ['<script>']
  });
  assert.equal(context.receivedReminders.length, 1);
});
const { JSDOM } = require('jsdom');
const root = path.join(__dirname, '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');

test('release components and WebView restrict external access', () => {
  const manifest = read('android/app/src/main/AndroidManifest.xml');
  const activity = read('android/app/src/main/java/com/voiceclock/vc/MainActivity.java');
  const html = read('www/index.html');
  assert.match(manifest, /android:name="\.AlarmActivity"\s+android:exported="false"/);
  assert.match(manifest, /android:name="\.BootReceiver"[\s\S]*?android:exported="false"/);
  assert.doesNotMatch(manifest, /USE_EXACT_ALARM/);
  assert.match(activity, /setAllowFileAccess\(false\)/);
  assert.match(activity, /request\.deny\(\)/);
  assert.match(html, /script-src 'self'/);
  assert.match(html, /frame-src 'none'/);
  assert.doesNotMatch(html, /<script>|\sonclick=/);
  assert.doesNotMatch(read('www/script.js'), /onclick="window\./);
});

test('alarm and task labels are rendered as text', () => {
  const dom = new JSDOM(read('www/index.html'), {
    url: 'https://localhost', runScripts: 'outside-only', pretendToBeVisual: true
  });
  const w = dom.window;
  try {
    const label = '<img src=x onerror=alert(1)>';
    const time = new Date(Date.now() + 3600000).toISOString();
    w.localStorage.setItem('alarms', JSON.stringify([{ id: 'AL1', label, time, enabled: true }]));
    w.localStorage.setItem('tasks', JSON.stringify([{ id: 'TSK1', title: label, time, enabled: true }]));
    w.fetch = () => new Promise(() => {});
    w.AudioContext = class { constructor() { this.state = 'running'; } };
    const source = read('www/script.js').split('// Ensure execution whether loaded synchronously or asynchronously')[0];
    w.eval(source + '\ninitVoiceClockApp();');
    for (const id of ['alarmsList', 'tasksList']) {
      const list = w.document.getElementById(id);
      assert.equal(list.querySelector('img'), null);
      assert.match(list.textContent, /<img src=x onerror=alert\(1\)>/);
    }
  } finally { w.close(); }
});
