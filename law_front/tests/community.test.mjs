import { test } from 'node:test'
import assert from 'node:assert/strict'
import { isUnread, readMap, filterNotices, citationKey, displayDate } from '../src/community/noticeState.mjs'
import { citationOptions, clarificationKey, clarificationRequest, mergeCandidates, redactQuestion } from '../src/community/clarificationState.mjs'

test('a later version is unread even after the previous release was opened', () => {
  assert.equal(isUnread({ id: 7, version: 2 }, { 7: 1 }), true)
  assert.equal(isUnread({ id: 7, version: 1 }, { 7: 1 }), false)
  assert.equal(isUnread({ id: 8, version: 1 }, { 7: 1 }), true)
})

test('stored read data can be missing or malformed', () => {
  for (const value of [null, 'bad', 'null', '[]']) assert.deepEqual(readMap(value), {})
  assert.deepEqual(readMap('{"7":2}'), { 7: 2 })
})

test('search and unread can combine', () => {
  const a = { id: 1, version: 1, title: '停水公告', category: '物业' }
  const b = { id: 2, version: 2, title: '服务中心', category: '便民服务' }
  assert.deepEqual(filterNotices([a,b], { unread: true, search: ' 便民 ', read: { 1: 1 } }), [b])
  assert.deepEqual(filterNotices([a,b], { unread: false, search: '', read: {} }), [a,b])
  assert.deepEqual(filterNotices([a,b], { unread: true, search: ' 停水 ', read: { 1: 1 } }), [])
})

test('citations from different publication versions have distinct destinations', () => {
  assert.equal(citationKey(5, 2, 1), 'notice-5-2-paragraph-1')
  assert.notEqual(citationKey(5, 2, 1), citationKey(5, 3, 1))
})

test('clarification submission contains the confirmed preview and notice scope', () => {
  const request = clarificationRequest(
    { version: 2, sources_signature: 'notice-scope' },
    { question: ' 家人能否代办？ ', building: '', target_date: '', request_id: 'request-1' }
  )
  assert.deepEqual(request, {
    question: '家人能否代办？', version: 2, sources_signature: 'notice-scope',
    request_id: 'request-1', confirmed_redacted: true
  })
})

test('clarification destinations cannot collide with notice paragraphs', () => {
  assert.equal(clarificationKey(5, 2), 'notice-5-clarification-2')
  assert.notEqual(clarificationKey(5, 2), citationKey(5, 2, 1))
})

test('preview masks common contact information before review', () => {
  assert.equal(
    redactQuestion('联系人：张三，电话13812345678，邮箱 test@example.com。可以代办吗？'),
    '联系人：[已隐藏]，电话[已隐藏]，邮箱 [已隐藏]。可以代办吗？'
  )
  assert.equal(redactQuestion('我叫张三，住在3号楼308室。可以代办吗？'), '我叫[已隐藏]，住在[已隐藏]。可以代办吗？')
  assert.equal(redactQuestion('手机号码：138 1234 5678'), '手机号码：[已隐藏]')
  assert.doesNotMatch(redactQuestion('电话１３８１２３４５６７８'), /１３８/)
  assert.equal(redactQuestion('3号楼，11月22日办理？'), '3号楼，11月22日办理？')
})

test('only unresolved requests for the same notice version and scope are merge candidates', () => {
  const current = { id: 1, notice_id: 20, version: 3, sources_signature: 'v3', building: '2号楼', status: 'draft' }
  const rows = [
    current, { ...current, id: 2, status: 'pending' },
    { ...current, id: 3, notice_id: 19 }, { ...current, id: 4, version: 2 },
    { ...current, id: 5, building: '3号楼' }, { ...current, id: 6, target_date: '2026-11-23' },
    { ...current, id: 7, sources_signature: 'earlier' }, { ...current, id: 8, status: 'published' }
  ]
  assert.deepEqual(mergeCandidates(rows, current).map(row => row.id), [2])
})

test('staff can cite fixed text and applicable structured clauses in their original paragraphs', () => {
  const original = {
    id: 5, version: 2, title: '公告', rules: [{ paragraph: 1 }],
    paragraphs: [{ number: 1, text: '上午开放' }, { number: 2, text: '家人可以代办' }]
  }
  const correction = { id: 6, version: 1, parent_notice_id: 5, paragraphs: [{ number: 1, text: '改为下午开放' }] }
  const scopedRule = { citation: { notice_id: 6, version: 1, paragraph: 1, title: '更正' }, value: '下午开放' }
  assert.deepEqual(citationOptions([original, correction], []).map(({ text }) => text), ['家人可以代办'])
  assert.deepEqual(citationOptions([original, correction], [scopedRule]).map(({ text }) => text), ['家人可以代办', '下午开放'])
})

test('web publication metadata uses the community timezone around midnight', () => {
  assert.match(displayDate('2026-11-20T15:59:59.999999+00:00'), /2026年11月20日/)
  assert.match(displayDate('2026-11-20T16:00:00.000000+00:00'), /2026年11月21日/)
  assert.match(displayDate('2026-11-20 23:30:00'), /2026年11月20日/)
  assert.equal(displayDate('2026-11-20'), '2026-11-20')
  assert.equal(displayDate(null), '')
})
