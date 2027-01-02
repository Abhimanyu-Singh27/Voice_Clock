const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const { JSDOM } = require('jsdom');

test('GitHub release headings and paragraphs keep their Markdown roles in the update card', () => {
  const source = fs.readFileSync(path.join(__dirname, '../www/script.js'), 'utf8');
  const start = source.indexOf('  function cleanReleaseNoteText(');
  const end = source.indexOf('  async function checkRemoteUpdateManifest()', start);
  assert.ok(start >= 0 && end > start);

  const dom = new JSDOM('<!doctype html><body><div id="notes"></div></body>', {
    runScripts: 'outside-only'
  });
  const w = dom.window;
  try {
    w.eval(source.slice(start, end) + '\nwindow.parseNotes = parseGitHubReleaseNotes; window.renderNotes = renderReleaseNotes;');
    const notes = w.parseNotes([
      '## What’s new',
      '',
      '- Improved alarm delivery.',
      '- Added an activity log.',
      '',
      '## Install or update',
      '',
      'Download the APK and confirm Android’s install prompt.'
    ].join('\n'), 'Release v1.1.3');

    const container = w.document.getElementById('notes');
    w.renderNotes(container, notes);
    assert.deepEqual([...container.querySelectorAll('.changelog-section-heading')].map(node => node.textContent), [
      'What’s new', 'Install or update'
    ]);
    assert.deepEqual([...container.querySelectorAll('.changelog-bullets li')].map(node => node.textContent), [
      'Improved alarm delivery.', 'Added an activity log.'
    ]);
    assert.equal(container.querySelectorAll('.changelog-paragraph').length, 1);
    assert.match(container.querySelector('.changelog-paragraph').textContent, /Download the APK/);
  } finally {
    w.close();
  }
});
