const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const root = path.join(__dirname, '..');
const read = name => fs.readFileSync(path.join(root, 'www', name), 'utf8');

test('Activity log uses compact rows, app confirmation, and per-row deletion', async () => {
  const dom = new JSDOM(read('index.html'), {
    url: 'https://localhost', runScripts: 'outside-only', pretendToBeVisual: true
  });
  const w = dom.window;
  try {
    let reviewCalls = 0;
    w.fetch = () => new Promise(() => {});
    w.AudioContext = class { constructor() { this.state = 'running'; } };
    w.confirm = () => { throw new Error('Browser confirmation should not be used'); };
    w.AndroidVoice = {
      getAlarmHealthJson: () => JSON.stringify({
        exact: true, notifications: true, fullScreen: true, batteryExempt: false,
        events: [
          { event: 'delivered', time: 2000, id: 'AL1', expected: 1000 },
          { event: 'cpu_protection_started', time: 3000, id: 'AL1' }
        ]
      }),
      reviewAlarmPermissions: () => { reviewCalls++; }
    };
    w.localStorage.setItem('vc_activity_log', JSON.stringify([
      { id: 'ACT1', title: 'Alarm added', detail: 'Wake up', time: 4000 }
    ]));
    const style = w.document.createElement('style');
    style.textContent = read('style.css');
    w.document.head.appendChild(style);
    const source = read('script.js').split('// Ensure execution whether loaded synchronously or asynchronously')[0];
    w.eval(source + String.fromCharCode(10) + 'initVoiceClockApp();');

    w.document.getElementById('settingAlarmHealthBtn').click();
    assert.doesNotMatch(w.document.getElementById('alarmHealthView').textContent, /Exact alarms|Notifications|Full screen|Battery exemption/);
    w.document.getElementById('reviewAlarmPermissionsBtn').click();
    assert.equal(reviewCalls, 1);
    const rows = [...w.document.querySelectorAll('#alarmHealthEvents .activity-log-row')];
    assert.equal(rows.length, 3);
    assert.ok(rows.every(row => row.classList.length === 1 && row.classList.contains('activity-log-row')));
    assert.match(w.document.getElementById('alarmHealthEvents').textContent, /CPU protection started/);
    assert.match(w.document.getElementById('alarmHealthEvents').textContent, /Alarm added/);

    rows[0].querySelector('.activity-log-delete').click();
    assert.deepEqual(JSON.parse(w.localStorage.getItem('vc_activity_log')), []);
    assert.equal(w.document.querySelectorAll('#alarmHealthEvents .activity-log-row').length, 2);

    w.document.querySelector('#alarmHealthEvents .activity-log-delete').click();
    assert.equal(JSON.parse(w.localStorage.getItem('vc_hidden_alarm_health_events')).length, 1);
    assert.equal(w.document.querySelectorAll('#alarmHealthEvents .activity-log-row').length, 1);

    w.document.getElementById('clearActivityLogBtn').click();
    const confirmDialog = w.document.querySelector('.app-confirm-backdrop');
    assert.ok(confirmDialog);
    assert.match(confirmDialog.textContent, /Delete all activity logs\?/);
    confirmDialog.querySelector('.app-confirm-accept').click();
    await Promise.resolve();
    assert.deepEqual(JSON.parse(w.localStorage.getItem('vc_activity_log')), []);
    assert.equal(JSON.parse(w.localStorage.getItem('vc_hidden_alarm_health_events')).length, 2);
    assert.match(w.document.getElementById('alarmHealthEvents').textContent, /No activity recorded yet/);
    assert.equal(w.document.querySelectorAll('#alarmHealthEvents .activity-log-delete').length, 0);
  } finally {
    w.close();
  }
});
