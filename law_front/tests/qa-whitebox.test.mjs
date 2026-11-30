import assert from 'node:assert/strict'
import { test } from 'node:test'
import { citationKey, displayDate, filterNotices, isUnread, readMap } from '../src/community/noticeState.mjs'
import { matchesFamilyHealth, readFamilySettings } from '../src/community/familySettings.mjs'
import { citationOptions, isUnresolved, mergeCandidates, publicClarificationError,
  clarificationHistoryStatus, redactQuestion } from '../src/community/clarificationState.mjs'
import { compareNoticeSnapshots, readNoticeSnapshot, readingMarker } from '../src/community/noticeChanges.mjs'
import { clarificationReadyForApproval, filterInbox, inboxOverview, inboxStatus } from '../src/community/staffInbox.mjs'

// ---------------------------------------------------------------- 日期与已读
test('QA 日期显示：有时区的值按东八区显示，跨午夜落到正确的日期', () => {
  assert.equal(displayDate('2026-11-27T00:30:00.000+00:00'), '2026年11月27日 08:30')
  assert.equal(displayDate('2026-11-26T17:30:00Z'), '2026年11月27日 01:30', 'UTC 17:30 is already the next day in the community')
  assert.equal(displayDate('2026-11-27 00:30:00+00:00'), '2026年11月27日 08:30', 'a space separator is accepted')
  assert.equal(displayDate('2026-11-27T00:30:00.123456+00:00'), '2026年11月27日 08:30', 'microseconds are truncated')
})

test('QA 日期显示：没有时区的值按社区当地时间理解，纯日期与异常输入原样返回', () => {
  assert.equal(displayDate('2026-11-27T08:30:00'), '2026年11月27日 08:30')
  assert.equal(displayDate('2026-11-27T08:30'), '2026年11月27日 08:30')
  assert.equal(displayDate('2026-12-08'), '2026-12-08')
  assert.equal(displayDate('不是日期'), '不是日期')
  for (const value of [null, undefined, 20261208, {}]) assert.equal(displayDate(value), '')
})

test('QA 已读判断与筛选：版本变化后重新变为未读', () => {
  assert.deepEqual(readMap(null), {})
  assert.deepEqual(readMap('[]'), {})
  assert.deepEqual(readMap('"文本"'), {})
  assert.deepEqual(readMap('{坏的 json'), {})
  assert.deepEqual(readMap('{"7":2}'), { 7: 2 })
  assert.equal(isUnread({ id: 7, version: 2 }, { 7: 1 }), true)
  assert.equal(isUnread({ id: 7, version: 2 }, { 7: 2 }), false)
  assert.equal(isUnread({ id: 8, version: 1 }, { 7: 2 }), true)
  const notices = [
    { id: 1, version: 1, title: '便民卡办理通知', category: '便民服务', summary: '分批办理' },
    { id: 2, version: 3, title: '长者体检通知', category: '健康服务', summary: '' },
    { id: 3, version: 1, title: '停水通知', category: '', summary: undefined },
  ]
  const read = { 1: 1, 2: 2 }
  assert.deepEqual(filterNotices(notices, { unread: false, search: '', read }).map(notice => notice.id), [1, 2, 3])
  assert.deepEqual(filterNotices(notices, { unread: true, search: '', read }).map(notice => notice.id), [2, 3], 'notice 2 changed version')
  assert.deepEqual(filterNotices(notices, { unread: false, search: ' 体检 ', read }).map(notice => notice.id), [2])
  assert.deepEqual(filterNotices(notices, { unread: false, search: '便民服务', read }).map(notice => notice.id), [1], 'category is searched')
  assert.deepEqual(filterNotices(notices, { unread: false, search: '分批', read }).map(notice => notice.id), [1], 'summary is searched')
  assert.deepEqual(filterNotices(notices, { unread: true, search: '体检', read }).map(notice => notice.id), [2], 'unread and search combine')
  assert.equal(citationKey(7, 2, 3), 'notice-7-2-paragraph-3')
})

// ---------------------------------------------------------------- 工作人员收件箱
test('QA 收件箱状态：已发布但不再公开、已失效、已归并的疑问各归各类', () => {
  assert.equal(inboxStatus({ status: 'merged' }), 'merged')
  assert.equal(inboxStatus({ status: 'published', is_public: true }), 'published')
  assert.equal(inboxStatus({ status: 'published', is_public: false }), 'inactive', 'a published clarification whose notice changed')
  assert.equal(inboxStatus({ status: 'pending', eligible: true }), 'pending')
  assert.equal(inboxStatus({ status: 'pending', eligible: false }), 'inactive')
  assert.equal(inboxStatus({ status: 'draft' }), 'draft')
  assert.equal(inboxStatus({ status: 'withdrawn' }), 'inactive')
  assert.equal(inboxStatus({ status: 'something-new' }), 'inactive', 'unknown statuses fail closed')
})

test('QA 收件箱总览：重复行只计一次，合计等于条目数', () => {
  const rows = [
    { id: 1, status: 'pending' }, { id: 2, status: 'draft' }, { id: 3, status: 'merged' },
    { id: 4, status: 'published', is_public: true }, { id: 5, status: 'published', is_public: false },
    { id: 6, status: 'pending', eligible: false }, { id: 1, status: 'pending' },
  ]
  const overview = inboxOverview(rows)
  assert.deepEqual(overview.counts, { all: 6, pending: 1, draft: 1, merged: 1, published: 1, inactive: 2 })
  assert.equal(overview.entries.length, 6)
  assert.deepEqual(filterInbox(overview, 'inactive').map(row => row.id), [5, 6])
  assert.equal(filterInbox(overview, 'all').length, 6)
})

test('QA 重新拟定的澄清：保存干净的草稿后才允许核准', () => {
  // With no row selected the helper reports ready; the publish button is still gated by the other conditions.
  assert.equal(clarificationReadyForApproval(null, false), true)
  assert.equal(clarificationReadyForApproval({ status: 'draft' }, false), true, 'an ordinary draft')
  assert.equal(clarificationReadyForApproval({ reissued_from_id: 9, status: 'draft' }, false), true)
  assert.equal(clarificationReadyForApproval({ reissued_from_id: 9, status: 'draft' }, true), false, 'unsaved edits')
  assert.equal(clarificationReadyForApproval({ reissued_from_id: 9, status: 'pending' }, false), false)
})

// ---------------------------------------------------------------- 通知变化对比
const source = (id, version, extra = {}) => ({ id, version, kind: 'structured', effective_from: [], fields: [], ...extra })

test('QA 通知变化对比：首次、无数据、未变化', () => {
  assert.deepEqual(compareNoticeSnapshots(null, null), { status: 'unavailable', verify: false, entries: [] })
  const current = { base_id: 6, base_version: 2, sources_signature: 'a', as_of: '2026-11-27', sources: [source(6, 2)] }
  assert.deepEqual(compareNoticeSnapshots(null, current), { status: 'first', verify: false, entries: [] })
  assert.deepEqual(compareNoticeSnapshots(readingMarker(current), current), { status: 'unchanged', verify: false, entries: [] })
})

test('QA 通知变化对比：新增、更新、撤下、生效日到达都会提示核对', () => {
  const base = { base_id: 6, base_version: 2, sources_signature: 'a', as_of: '2026-11-27', sources: [source(6, 2)] }
  const added = { ...base, sources_signature: 'b', sources: [source(6, 2), source(7, 1, { kind: 'text' })] }
  const afterAdd = compareNoticeSnapshots(readingMarker(base), added)
  assert.equal(afterAdd.status, 'changed')
  assert.deepEqual(afterAdd.entries.map(entry => entry.type), ['added'])
  assert.equal(afterAdd.verify, false, 'a new correction is announced, the original is not flagged as outdated')

  const republished = { ...base, base_version: 3, sources_signature: 'c', sources: [source(6, 3)] }
  const afterRepublish = compareNoticeSnapshots(readingMarker(base), republished)
  assert.equal(afterRepublish.status, 'changed')
  assert.equal(afterRepublish.verify, true)
  assert.deepEqual(afterRepublish.entries.map(entry => entry.type), ['updated'])

  const removed = { ...base, sources_signature: 'd', sources: [] }
  const afterRemoval = compareNoticeSnapshots(readingMarker({ ...base, sources: [source(6, 2), source(7, 1, { kind: 'text' })] }), removed)
  assert.equal(afterRemoval.status, 'changed')
  assert.equal(afterRemoval.verify, true)
  assert.deepEqual(afterRemoval.entries, [], 'a withdrawn correction has nothing to show but must be reviewed')

  const scheduled = { ...base, sources_signature: 'e', sources: [source(6, 2),
    source(7, 1, { effective_from: ['2026-11-28'], fields: [{ field: 'place', building: '3号楼', effective_from: '2026-11-28' }] })] }
  const before = readingMarker({ ...scheduled, as_of: '2026-11-27' })
  const notYet = compareNoticeSnapshots(before, { ...scheduled, as_of: '2026-11-27' })
  assert.equal(notYet.status, 'unchanged')
  const started = compareNoticeSnapshots(before, { ...scheduled, as_of: '2026-11-28' })
  assert.equal(started.status, 'changed')
  assert.deepEqual(started.entries.map(entry => entry.type), ['effective'], 'the correction takes effect today')
  assert.equal(started.verify, false)
})

test('QA 通知变化对比：本机记录损坏时按首次访问处理', () => {
  for (const bad of [null, '', '{', '[]', '{"base_id":6}', '{"base_id":6,"base_version":2,"sources_signature":"a","as_of":"2026-11-27","sources":[{"id":"6","version":2}]}']) {
    assert.equal(readNoticeSnapshot(bad), null, String(bad))
  }
  assert.equal(readNoticeSnapshot('{"base_id":6,"base_version":2,"sources_signature":"a","as_of":"2026-11-27","sources":[{"id":6,"version":2}]}').base_id, 6)
})

// ---------------------------------------------------------------- 家属设置与澄清辅助
test('QA 家属设置：损坏的存储回落到默认值，只匹配长者健康通知', () => {
  assert.deepEqual(readFamilySettings(null), { household: '', health: false })
  assert.deepEqual(readFamilySettings('{'), { household: '', health: false })
  assert.deepEqual(readFamilySettings('{"household":"other","health":"yes"}'), { household: '', health: false })
  assert.deepEqual(readFamilySettings('{"household":"senior","health":true}'), { household: 'senior', health: true })
  const on = { health: true }
  assert.equal(matchesFamilyHealth({ audience: '长者', topic: '健康体检' }, on), true)
  assert.equal(matchesFamilyHealth({ audience: '长者', topic: '其他' }, on), false)
  assert.equal(matchesFamilyHealth({ audience: '长者', topic: '健康体检' }, { health: false }), false)
})

test('QA 澄清辅助：归并候选必须同公告、同版本、同条件且未处理', () => {
  const destination = { id: 1, status: 'pending', eligible: true, notice_id: 6, version: 2, sources_signature: 's', building: '', target_date: '' }
  const rows = [
    destination,
    { ...destination, id: 2 },
    { ...destination, id: 3, status: 'published' },
    { ...destination, id: 4, eligible: false },
    { ...destination, id: 5, notice_id: 7 },
    { ...destination, id: 6, sources_signature: 't' },
    { ...destination, id: 7, building: '3号楼' },
  ]
  assert.deepEqual(mergeCandidates(rows, destination).map(row => row.id), [2])
  const third = { ...destination, id: 3, status: 'draft' }
  assert.deepEqual(mergeCandidates(rows, third).map(row => row.id), [1, 2], 'a draft can take unresolved rows other than itself')
  assert.deepEqual(mergeCandidates(rows, { ...destination, status: 'merged' }), [])
  assert.equal(isUnresolved({ status: 'draft' }), true)
  assert.equal(isUnresolved({ status: 'merged' }), false)
  assert.equal(isUnresolved(undefined), false)
})

test('QA 澄清辅助：候选依据排除被办理规则引用的段落和带个人信息的段落', () => {
  const documents = [{ id: 6, version: 2, title: '通知', paragraphs: [
    { number: 1, text: '第一段。' }, { number: 2, text: '第二段。' }, { number: 3, text: '联系电话：13800138000' },
  ], rules: [{ paragraph: 2 }] }]
  const options = citationOptions(documents, [{ citation: { notice_id: 7, version: 1, paragraph: 1 }, value: '3号楼改到C厅。' }])
  assert.deepEqual(options.map(option => [option.notice_id, option.paragraph]), [[6, 1], [7, 1]])
  assert.ok(options.every(option => option.key), 'every option carries a stable key')
  assert.equal(clarificationHistoryStatus('withdrawn'), '当前状态：已撤回，请勿按这条历史答复办理。')
  assert.equal(clarificationHistoryStatus('active'), '当前状态：正式补充说明仍有效，请核对适用范围。')
  assert.match(clarificationHistoryStatus('unavailable'), /无法核实/)
  for (const [status, expected] of [[404, /没有可查/], [410, /没有可查/], [409, /已有更新/], [401, /没有权限/], [403, /没有权限/], [500, /暂时无法读取/]]) {
    assert.match(publicClarificationError(status), expected)
  }
})

// ---------------------------------------------------------------- 个人信息脱敏
const mustHide = [
  '我的手机是13800138000', '138 0013 8000 可以吗', '138-0013-8000', '+8613800138000', '8613800138000',
  '身份证440301199001011234', '证件110101900101123', '座机0755-12345678', '0755 12345678',
  '邮箱zhangsan@example.com', '姓名：张三', '微信号：abc123', '住址：幸福小区3栋', '手机号:13900139000',
  '我叫张三，想问体检', '我是李四，想问体检', '本人叫王五', '我住3号楼2单元502室', '12号楼301户',
]
const mustKeep = [
  '体检要带什么材料？', '3号楼几点办理？', '办理时间是什么时候？', '身份证复印件能代替原件吗？', '联系电话是必须填的吗',
  '登记表丢了在哪里补领？', '在社区服务中心一楼大厅办理吗？',
]

test('QA 个人信息脱敏：手机号、证件号、邮箱、带标签的字段、姓名、门牌都会被遮蔽', () => {
  for (const sample of mustHide) {
    assert.notEqual(redactQuestion(sample), sample, sample)
    assert.ok(!/1[3-9]\d{9}|\d{17}[\dX]/.test(redactQuestion(sample)), 'the number itself must be gone: ' + sample)
  }
  assert.equal(redactQuestion('我叫张三，想问体检'), '我叫[已隐藏]，想问体检')
  assert.equal(redactQuestion('姓名：张三'), '姓名：[已隐藏]')
  assert.equal(redactQuestion('已隐藏的姓名：[已隐藏]'), '已隐藏的姓名：[已隐藏]', 'an already redacted label is left alone')
})

test('QA 个人信息脱敏：正常的办理问题不被误伤', () => {
  for (const sample of mustKeep) assert.equal(redactQuestion(sample), sample, sample)
})

test('QA 个人信息脱敏：全角数字与兼容字符经归一化后同样被识别', () => {
  assert.notEqual(redactQuestion('电话１３８００１３８０００'), '电话１３８００１３８０００')
  assert.ok(!/13800138000/.test(redactQuestion('电话１３８００１３８０００')))
})

test('QA 个人信息脱敏：已知盲区（记录现状；改进规则后请更新此用例）', () => {
  const knownGaps = [
    '座机075512345678',             // no separator
    '(0755)12345678',               // parentheses around the area code
    '卡号6222021234567890123',      // 19 digits
    '我叫张',                       // a one-character given name
    '我叫欧阳修文杰',               // five characters
    '我住幸福小区5栋301',           // no 室 or 户
    '加我微信abc123',               // no colon after the label
    '生日1990年1月1日',
  ]
  for (const sample of knownGaps) assert.equal(redactQuestion(sample), sample, sample)
})
