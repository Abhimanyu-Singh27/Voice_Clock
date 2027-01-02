const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

const root = path.join(__dirname, '..');
const read = name => fs.readFileSync(path.join(root, 'www', name), 'utf8');

test('Family notification bell opens saved notifications above the hub and returns to it', () => {
  const dom = new JSDOM(read('index.html'), {
    url: 'https://localhost', runScripts: 'outside-only', pretendToBeVisual: true
  });
  const w = dom.window;
  try {
    w.fetch = () => new Promise(() => {});
    w.AudioContext = class { constructor() { this.state = 'running'; } };
    w.localStorage.setItem('vc_notifications', JSON.stringify([
      { id: 'one', title: 'New reminder', message: 'Call home', time: Date.now(), unread: true }
    ]));
    const style = w.document.createElement('style');
    style.textContent = read('style.css');
    w.document.head.appendChild(style);
    const source = read('script.js').split('// Ensure execution whether loaded synchronously or asynchronously')[0];
    w.eval(source + String.fromCharCode(10) + 'initVoiceClockApp();');
    const get = id => w.document.getElementById(id);
    const hub = get('remindFamilyHubView');
    const view = get('notificationsView');
    const bell = get('btnHubNotifications');
    hub.classList.remove('hidden');
    assert.equal(get('hubNotifBadge').textContent, '1');
    bell.querySelector('path').dispatchEvent(new w.MouseEvent('click', { bubbles: true }));
    assert.equal(view.classList.contains('hidden'), false);
    assert.equal(hub.classList.contains('hidden'), false);
    assert.ok(Number(w.getComputedStyle(view).zIndex) > Number(w.getComputedStyle(hub).zIndex));
    assert.match(get('notificationsList').textContent, /Call home/);
    assert.equal(JSON.parse(w.localStorage.getItem('vc_notifications'))[0].unread, false);
    assert.equal(get('hubNotifBadge').classList.contains('hidden'), true);
    get('closeNotificationsBtn').click();
    assert.equal(view.classList.contains('hidden'), true);
    assert.equal(w.document.activeElement, bell);
    bell.click();
    assert.equal(w.handleHardwareBackPress(), true);
    assert.equal(view.classList.contains('hidden'), true);
  } finally {
    w.close();
  }
});

async function sendReminderWithResponse(response) {
  const dom = new JSDOM(read('index.html'), {
    url: 'https://localhost', runScripts: 'outside-only', pretendToBeVisual: true
  });
  const w = dom.window;
  try {
    w.VOICE_CLOCK_EMAIL_API_URL = 'https://worker.example';
    w.fetch = url => {
      if (String(url).includes('worker.example')) {
        const next = Array.isArray(response) ? (response.shift() || response[response.length - 1]) : response;
        return Promise.resolve(next);
      }
      return Promise.resolve({ ok: true, json: () => Promise.resolve({}) });
    };
    w.AudioContext = class { constructor() { this.state = 'running'; } };
    w.localStorage.setItem('vc_account', JSON.stringify({
      name: 'Test Sender', email: 'sender@example.com', vcId: 'VC-AAAA-BBBB-CCCC-DDDD', verified: true
    }));
    const style = w.document.createElement('style');
    style.textContent = read('style.css');
    w.document.head.appendChild(style);
    const source = read('script.js').split('// Ensure execution whether loaded synchronously or asynchronously')[0];
    w.eval(source + String.fromCharCode(10) + 'initVoiceClockApp();');
    const get = id => w.document.getElementById(id);
    get('openFamilyFeatureBtn').click();
    get('targetVcIdInput').value = 'VC-EEEE-FFFF-GGGG-HHHH';
    get('reminderTitleInput').value = 'Take medicine';
    get('reminderDateTimeInput').value = '2030-01-01T09:00';
    get('btnSendFamilyReminder').click();
    await new Promise(resolve => setTimeout(resolve, 1400));
    return {
      message: [...w.document.querySelectorAll('.toast')].map(toast => toast.textContent).join(' '),
      queued: JSON.parse(w.localStorage.getItem('vc_family_outbox') || '[]').length
    };
  } finally {
    w.close();
  }
}

test('Family reminder send persists failed delivery for automatic retry', async () => {
  const result = await sendReminderWithResponse({ ok: false, status: 503 });
  assert.match(result.message, /saved for delivery/i);
  assert.doesNotMatch(result.message, /sent successfully/i);
  assert.equal(result.queued, 1);
});

test('Family reminder send reports success only for successful HTTP responses', async () => {
  const result = await sendReminderWithResponse({ ok: true, status: 200 });
  assert.match(result.message, /sent successfully/i);
  assert.equal(result.queued, 0);
});

test('Family reminder delivery retries a temporary HTTP failure automatically', async () => {
  const result = await sendReminderWithResponse([
    { ok: false, status: 503 },
    { ok: true, status: 200 }
  ]);
  assert.match(result.message, /sent successfully/i);
  assert.equal(result.queued, 0);
});

test('incoming Family reminder appears as a notification and acceptance schedules its task', async () => {
  const dom = new JSDOM(read('index.html'), {
    url: 'https://localhost', runScripts: 'outside-only', pretendToBeVisual: true
  });
  const w = dom.window;
  try {
    w.VOICE_CLOCK_EMAIL_API_URL = 'https://worker.example';
    w.AudioContext = class { constructor() { this.state = 'running'; } };
    w.localStorage.setItem('vc_account', JSON.stringify({
      name: 'Test Receiver', email: 'receiver@example.com', vcId: 'VC-EEEE-FFFF-GGGG-HHHH', verified: true
    }));
    const message = {
      type: 'reminder_request', reminderId: 'REM123', senderName: 'Test Sender',
      senderVcId: 'VC-AAAA-BBBB-CCCC-DDDD', title: 'Take medicine',
      timeIso: '2030-01-01T09:00:00.000Z', repeat: 'once', repeatDays: [], createdAt: Date.now()
    };
    let publishedResponse;
    w.fetch = (url, options = {}) => {
      if (String(url).includes('/family/poll')) {
        return Promise.resolve({ ok: true, json: () => Promise.resolve({
          success: true, messages: [{ time: Math.floor(Date.now() / 1000), message: JSON.stringify(message) }]
        }) });
      }
      if (String(url).includes('/family/publish')) {
        publishedResponse = JSON.parse(options.body).payload;
        return Promise.resolve({ ok: true, status: 200 });
      }
      return Promise.resolve({ ok: true, json: () => Promise.resolve({}) });
    };
    const style = w.document.createElement('style');
    style.textContent = read('style.css');
    w.document.head.appendChild(style);
    const source = read('script.js').split('// Ensure execution whether loaded synchronously or asynchronously')[0];
    w.eval(source + String.fromCharCode(10) + 'initVoiceClockApp();');
    await new Promise(resolve => setTimeout(resolve, 0));
    assert.match(w.document.getElementById('notificationsList').textContent, /Take medicine/);
    assert.match(w.document.getElementById('receivedRemindersList').textContent, /Take medicine/);
    w.document.querySelector('#receivedRemindersList .accept-btn').click();
    await new Promise(resolve => setTimeout(resolve, 0));
    const received = JSON.parse(w.localStorage.getItem('vc_received_reminders'));
    assert.equal(received[0].status, 'accepted');
    const tasks = JSON.parse(w.localStorage.getItem('tasks'));
    assert.ok(tasks.some(task => task.title.includes('Take medicine')));
    assert.equal(JSON.parse(w.localStorage.getItem('vc_notifications'))[0].type, 'reminder_accepted');
    assert.equal(publishedResponse.type, 'reminder_response');
    assert.equal(publishedResponse.status, 'accepted');
  } finally {
    w.close();
  }
});
