const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

test('activity log settings page no longer includes the overnight alarm test', () => {
  const html = fs.readFileSync(path.join(__dirname, '../www/index.html'), 'utf8');
  assert.doesNotMatch(html, /overnightTestTime|scheduleOvernightTestBtn|Overnight alarm test/);
  assert.match(html, /id="alarmHealthEvents"/);
});
