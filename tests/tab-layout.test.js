const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'www', 'index.html'), 'utf8');
const script = fs.readFileSync(path.join(root, 'www', 'script.js'), 'utf8');
const mainActivity = fs.readFileSync(path.join(root, 'android', 'app', 'src', 'main', 'java', 'com', 'voiceclock', 'vc', 'MainActivity.java'), 'utf8');
const manifest = fs.readFileSync(path.join(root, 'android', 'app', 'src', 'main', 'AndroidManifest.xml'), 'utf8');

test('bottom navigation places Stopwatch where Voice was and F&F in the former Stopwatch slot', () => {
  const navStart = html.indexOf('<nav class="bottom-nav">');
  const navEnd = html.indexOf('</nav>', navStart);
  assert.notEqual(navStart, -1);
  assert.notEqual(navEnd, -1);
  const nav = html.slice(navStart, navEnd);
  const tabIds = [...nav.matchAll(/data-tab="([^"]+)"/g)].map(match => match[1]);
  assert.deepEqual(tabIds, ['alarmTab', 'taskTab', 'logTab', 'familyTab']);
  assert.match(nav, /data-tab="logTab"[\s\S]*?id="tabLabelStopwatch">Stopwatch/);
  assert.match(nav, /data-tab="familyTab"[\s\S]*?id="tabLabelFamily">F&amp;F/);
  assert.doesNotMatch(nav, /data-tab="voiceTab"/);
});

test('Family and Friends reminders open from the F&F tab and are removed from Settings', () => {
  assert.match(html, /<section class="tab-content" id="familyTab">[\s\S]*?id="openFamilyFeatureBtn"/);
  assert.doesNotMatch(html, /id="settingRemindFamilyBtn"/);
  assert.match(script, /\$\('openFamilyFeatureBtn'\)\?\.addEventListener\('click', openFamilyFeature\)/);
  assert.match(script, /function openFamilyFeature\(\)[\s\S]*?startFamilyRealtimeSync\(\)/);
  assert.match(script, /else if \(tabId === 'familyTab'\)\s*\{\s*openFamilyFeature\(\)/);
  assert.match(script, /const badge = \$\('familyTabStatusBadge'\)/);
});

test('voice tab and microphone controls are removed from the app UI', () => {
  assert.doesNotMatch(html, /id="settingVoiceControlsBtn"/);
  assert.doesNotMatch(html, /<section class="tab-content" id="voiceTab">/);
  assert.doesNotMatch(html, /id="voiceCmdBtn"|id="voiceOverlay"/);
  assert.doesNotMatch(mainActivity, /postDelayed\(\(\) -> startVoiceService\(true\)/);
  assert.doesNotMatch(mainActivity, /startVoiceService\(/);
  assert.doesNotMatch(manifest, /RECORD_AUDIO|VoiceAssistantService/);
});
