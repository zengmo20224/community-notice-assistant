const assert = require('node:assert/strict')
const { test } = require('node:test')
const { compareSnapshots, rememberSnapshot } = require('../lib/changes')

const base = { id: 12, version: 1, title: '办证通知', kind: 'base', effective_from: [], fields: [] }
const correction = {
  id: 16, version: 2, title: '地点更正', kind: 'structured', effective_from: ['2026-12-10'],
  has_immediate_rules: false, fields: [{ field: 'place', building: '4号楼', effective_from: '2026-12-10' }],
}
function snapshot(sources, as_of = '2026-12-08', sources_signature = 'scope') {
  return { base_id: 12, base_version: sources[0].version, as_of, sources_signature, sources }
}

test('首次查看区分将来生效和文字更正，无个人变化断言', () => {
  const text = { ...correction, id: 17, kind: 'text', effective_from: [], fields: [] }
  const result = compareSnapshots(null, snapshot([base, correction, text]))
  assert.equal(result.state, 'first')
  assert.deepEqual(result.items.map(entry => [entry.id, entry.timing]), [[16, 'future'], [17, 'text']])
  assert.equal(result.items[0].scope, '4号楼 · 办理地点')
  assert.equal(result.items[0].date, '2026-12-10')
})

test('相同签名也能识别今起进入适用期，原来已公开的来源不会标成新发布', () => {
  const result = compareSnapshots(snapshot([base, correction]), snapshot([base, correction], '2026-12-10'))
  assert.equal(result.state, 'changed')
  assert.deepEqual(result.items.map(entry => [entry.id, entry.timing]), [[16, 'effective']])
})

test('版本更新、撤下以及签名变化均需核对，已撤下来源不展示失效入口', () => {
  const result = compareSnapshots(snapshot([base, correction]), snapshot([{ ...base, version: 2 }],
    '2026-12-09', 'new-scope'))
  assert.equal(result.review, true)
  assert.deepEqual(result.items, [])
  assert.equal(compareSnapshots(snapshot([base]), snapshot([base], '2026-12-09', 'changed')).review, true)
})

test('保留同次打开的比较基准并容忍存储不可用', () => {
  let stored
  const fake = { getStorageSync: () => stored, setStorageSync: (_, value) => { stored = value } }
  const earlier = snapshot([base])
  const later = snapshot([base, correction], '2026-12-09', 'later')
  assert.equal(rememberSnapshot(fake, earlier).state, 'first')
  assert.equal(rememberSnapshot(fake, later, earlier).state, 'changed')
  assert.equal(rememberSnapshot(fake, later).state, 'same')
  assert.equal(rememberSnapshot({ getStorageSync() { throw Error() } }, later).state, 'first')
  assert.equal(rememberSnapshot(fake, null).state, 'unavailable')
})

test('主公告的办理规则跨日适用时保持原公告出处，快照只保留版本标记', () => {
  const initial = { ...base, effective_from: ['2026-12-10'],
    fields: [{ field: 'action', building: '', effective_from: '2026-12-10' }] }
  let stored
  let key
  const fake = { getStorageSync: () => stored, setStorageSync: (name, value) => { key = name; stored = value } }
  rememberSnapshot(fake, snapshot([initial]))
  assert.ok(key.includes(encodeURIComponent(require('../config').apiBaseUrl.replace(/\/$/, ''))))
  assert.deepEqual(JSON.parse(stored).sources, [{ id: 12, version: 1 }])
  const result = rememberSnapshot(fake, snapshot([initial], '2026-12-10'))
  assert.equal(result.state, 'changed')
  assert.deepEqual(result.items.map(entry => [entry.kind, entry.timing, entry.scope]), [['base', 'effective', '办理事项']])
})
