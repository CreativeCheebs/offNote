import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { appendJob, validJournalDate } from './request.js';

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
