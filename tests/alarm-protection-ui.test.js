const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

test('activity log page omits the next alarm protection section', () => {
  const root = path.join(__dirname, '..');
  const html = fs.readFileSync(path.join(root, 'www/index.html'), 'utf8');
  const activityScript = fs.readFileSync(path.join(root, 'www/script.js'), 'utf8');
  const activityJava = fs.readFileSync(path.join(root, 'android/app/src/main/java/com/voiceclock/vc/MainActivity.java'), 'utf8');
  assert.doesNotMatch(html, /cpuProtectionStatus|cpuProtectionBtn|Next alarm protection/);
  assert.match(html, /id="reviewAlarmPermissionsBtn"/);
  assert.match(activityScript, /AndroidVoice\.reviewAlarmPermissions\(\)/);
  assert.match(activityJava, /public void reviewAlarmPermissions\(\)/);
  assert.match(activityJava, /ACTION_REQUEST_SCHEDULE_EXACT_ALARM/);
  assert.match(activityJava, /ACTION_APP_NOTIFICATION_SETTINGS/);
});
