import assert from 'node:assert/strict'
import test from 'node:test'
import { compareNoticeSnapshots, noticeSnapshotKey, readingMarker, readNoticeSnapshot } from '../src/community/noticeChanges.mjs'

const base = { id: 1, version: 1, kind: 'base', title: '通知' }
const correction = { id: 2, version: 1, kind: 'structured', title: '地点更正', fields: [
  { field: 'place', building: '3号楼', effective_from: '2026-11-23' },
  { field: 'time', building: '4号楼', effective_from: '2026-11-24' }
] }
const snapshot = (sources = [base], changes = {}) => ({
  base_id: 1, base_version: 1, sources_signature: 'a', as_of: '2026-11-21', sources, ...changes
})

test('first visit and unchanged snapshots are distinguished', () => {
  assert.equal(compareNoticeSnapshots(null, snapshot()).status, 'first')
  assert.equal(compareNoticeSnapshots(snapshot(), snapshot()).status, 'unchanged')
  assert.equal(readNoticeSnapshot('42'), null)
  assert.equal(readNoticeSnapshot(JSON.stringify(snapshot())).base_id, 1)
  assert.equal(noticeSnapshotKey(1), 'community-notice-snapshot:1')
  assert.equal(readNoticeSnapshot('{'), null)
  assert.deepEqual(readingMarker(snapshot([base, correction])).sources, [
    { id: 1, version: 1 }, { id: 2, version: 1 }
  ])
})

test('new correction points to published scope, and removed corrections are represented generically', () => {
  const before = snapshot()
  const after = snapshot([base, correction], { sources_signature: 'b' })
  assert.deepEqual(compareNoticeSnapshots(before, after), {
    status: 'changed', verify: false, entries: [{ type: 'added', source: correction, fields: correction.fields }]
  })
  assert.deepEqual(compareNoticeSnapshots(after, before), { status: 'changed', verify: true, entries: [] })
})

test('source revisions and unexplained signature changes request verification', () => {
  const newBase = { ...base, version: 2 }
  const result = compareNoticeSnapshots(snapshot(), snapshot([newBase], { base_version: 2, sources_signature: 'b' }))
  assert.equal(result.verify, true)
  assert.deepEqual(result.entries, [{ type: 'updated', source: newBase, fields: [] }])
  assert.equal(compareNoticeSnapshots(snapshot(), snapshot([base], { sources_signature: 'b' })).verify, true)
})

test('a scheduled correction only reports rules that started after the previous visit', () => {
  const before = snapshot([base, correction])
  const after = snapshot([base, correction], { as_of: '2026-11-23' })
  assert.deepEqual(compareNoticeSnapshots(before, after).entries, [
    { type: 'effective', source: correction, fields: [correction.fields[0]] }
  ])
  assert.equal(compareNoticeSnapshots(after, after).status, 'unchanged')
})
