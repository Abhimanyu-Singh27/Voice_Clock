const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

const root = path.join(__dirname, '..');
const styles = fs.readFileSync(path.join(root, 'www', 'style.css'), 'utf8');
const source = fs.readFileSync(path.join(root, 'www', 'script.js'), 'utf8');

test('advanced alarm form text uses the clock orange while casual controls keep their own style', () => {
  assert.match(styles, /#alarmFormFields\[data-alarm-mode="advanced"\][\s\S]*?#ffa500/);
  assert.match(styles, /#alarmEditView\[data-alarm-mode="advanced"\][\s\S]*?#ffa500/);
  assert.match(source, /card\.dataset\.alarmMode\s*=\s*isCasualAlarmRecord\(al\)\s*\?\s*'casual'\s*:\s*'advanced'/);
});

test('alarm history shows the scheduled time and next repeat or snooze time', () => {
  const start = source.indexOf('function renderAlarms()');
  const end = source.indexOf('function openEditAlarm(', start);
  assert.notEqual(start, -1);
  assert.notEqual(end, -1);
  const render = source.slice(start, end);
  assert.match(render, /formatAlarmTimeString\(al\.time\)/);
  assert.match(render, /al\.snoozedUntil\s*>\s*Date\.now\(\)/);
  assert.match(render, /al\.nextRepeatAt\s*>\s*Date\.now\(\)/);
  assert.match(render, /class="snooze-badge"/);
  assert.match(render, /alarmsList\.appendChild\(card\)/);
});
