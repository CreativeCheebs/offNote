import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { appendJob, validJournalDate } from './request.js';
import { noteBlock } from './note-block.js';

test('timestamped notes become native bullets, keeping hashtags and multiline content', () => {
  assert.deepEqual(noteBlock('- 14:05:09 #idea first\n  second\n    indented'), {
    flavour: 'affine:list', type: 'bulleted', text: '14:05:09 #idea first\nsecond\n  indented',
  });
  for (const text of ['legacy note', '2026-09-13 14:05:09\nold note', '- ordinary bullet']) {
    assert.deepEqual(noteBlock(text), { flavour: 'affine:paragraph', type: 'text', text });
  }
});

test('journal date is a real, strictly formatted calendar date', () => {
  for (const date of ['2024-02-29', '2026-09-13']) assert.equal(validJournalDate(date), true);
  for (const date of ['2026-02-29', '2026-13-01', '2026-9-13', '', null, 123]) {
    assert.equal(validJournalDate(date), false);
  }
});

test('saved journal date survives delayed delivery and omission preserves old behavior', () => {
  const conn = { journal: true, date: '2026-09-14' };
  assert.equal(appendJob(conn, ['note'], '2026-09-13').date, '2026-09-13');
  assert.equal(appendJob(conn, ['note']).date, '2026-09-14');
  assert.equal(appendJob({ journal: true }, ['note']).date, undefined);
});
