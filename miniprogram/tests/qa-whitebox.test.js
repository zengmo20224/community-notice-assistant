const assert = require('node:assert/strict')
const { test } = require('node:test')
const { redactQuestion, newRequestId, helpAccount } = require('../lib/help')
const { publishedDate, recognizedQuestion, questionData, suggestions, statusMessages } = require('../lib/notices')
const { compareSnapshots, rememberSnapshot, readSnapshot } = require('../lib/changes')
const { historyPresentation, historyError, publicClarificationError } = require('../lib/question-history')
const listening = require('../lib/listening')

// ---------------------------------------------------------------- 日期与识别文字
test('QA 发布日期：带时区的值换算到东八区，跨午夜落到第二天', () => {
  assert.equal(publishedDate('2026-11-27T00:30:00.000+00:00'), '2026-11-27')
  assert.equal(publishedDate('2026-11-26T17:30:00Z'), '2026-11-27', 'UTC 17:30 is already the next day in the community')
  assert.equal(publishedDate('2026-11-26T16:30:00Z'), '2026-11-27')
  assert.equal(publishedDate('2026-11-26T15:59:59Z'), '2026-11-26', 'still the same day before 16:00 UTC')
  assert.equal(publishedDate('2026-11-27T00:30:00.123456+00:00'), '2026-11-27', 'microseconds are truncated')
})

test('QA 发布日期：没有时区的值按字面日期显示，异常输入返回空', () => {
  assert.equal(publishedDate('2026-11-27T08:30:00'), '2026-11-27')
  assert.equal(publishedDate('2026-11-27 08:30'), '2026-11-27')
  assert.equal(publishedDate('2026-11-27'), '2026-11-27')
  assert.equal(publishedDate(''), '')
  for (const value of [null, undefined, 20261127, {}]) assert.equal(publishedDate(value), '')
})

test('QA 语音识别文字：去掉首尾空白，句号换成问号，超长截到 500 字', () => {
  assert.equal(recognizedQuestion('  几点办理。  '), '几点办理？')
  assert.equal(recognizedQuestion('要带什么？'), '要带什么？')
  assert.equal(recognizedQuestion('要带什么'), '要带什么')
  assert.equal(recognizedQuestion('长'.repeat(600) + '。').length, 500)
  const notice = { version: 3, sources_signature: 'sig' }
  assert.deepEqual(questionData(notice, ' 几点办理 ', ' 3号楼 ', '2026-12-08'),
    { question: '几点办理', building: '3号楼', target_date: '2026-12-08', version: 3, sources_signature: 'sig' })
  const clarifications = [{ version: 3, standard_question: '带什么' }, { version: 2, standard_question: '旧版' }, { version: 3 }]
  assert.deepEqual(suggestions(notice, clarifications), [{ version: 3, standard_question: '带什么' }])
})

// ---------------------------------------------------------------- 变化对比
const source = (id, version, kind = 'structured', extra = {}) =>
  ({ id, version, kind, title: '通知' + id, effective_from: [], has_immediate_rules: kind === 'base', fields: [], ...extra })
const snapshot = (asOf, sources, extra = {}) =>
  ({ base_id: 6, base_version: 2, sources_signature: 'sig', as_of: asOf, sources, ...extra })

test('QA 变化对比：无法取得、首次访问、没有变化', () => {
  assert.deepEqual(compareSnapshots(null, null), { state: 'unavailable', items: [], review: false })
  const current = snapshot('2026-11-27', [source(6, 2, 'base'), source(7, 1, 'text')])
  const first = compareSnapshots(null, current)
  assert.equal(first.state, 'first')
  assert.deepEqual(first.items.map(item => [item.id, item.timing]), [[7, 'text']], 'a first visit lists the existing correction')
  assert.equal(first.review, false)
  assert.deepEqual(compareSnapshots(current, current), { state: 'same', items: [], review: false })
})

test('QA 变化对比：新增更正、生效日到达、根公告改版、更正被撤下都会提示', () => {
  const base = snapshot('2026-11-27', [source(6, 2, 'base')])
  const added = snapshot('2026-11-27', [source(6, 2, 'base'), source(7, 1, 'text')], { sources_signature: 'b' })
  const afterAdd = compareSnapshots(base, added)
  assert.equal(afterAdd.state, 'changed')
  assert.deepEqual(afterAdd.items.map(item => item.id), [7])
  assert.equal(afterAdd.review, false)

  const scheduled = [source(6, 2, 'base'), source(7, 1, 'structured', { effective_from: ['2026-11-28'],
    fields: [{ field: 'place', building: '3号楼', effective_from: '2026-11-28' }] })]
  const notYet = compareSnapshots(snapshot('2026-11-27', scheduled, { sources_signature: 'c' }), snapshot('2026-11-27', scheduled, { sources_signature: 'c' }))
  assert.equal(notYet.state, 'same')
  const started = compareSnapshots(snapshot('2026-11-27', scheduled, { sources_signature: 'c' }), snapshot('2026-11-28', scheduled, { sources_signature: 'c' }))
  assert.equal(started.state, 'changed')
  assert.deepEqual(started.items.map(item => [item.id, item.timing, item.date]), [[7, 'effective', '2026-11-28']])
  assert.equal(started.review, false)

  const republished = compareSnapshots(base, snapshot('2026-11-27', [source(6, 3, 'base')], { base_version: 3, sources_signature: 'd' }))
  assert.equal(republished.state, 'changed')
  assert.equal(republished.review, true, 'the original was republished: earlier reading must be checked')
  assert.deepEqual(republished.items, [])

  const removed = compareSnapshots(added, base)
  assert.equal(removed.state, 'changed')
  assert.equal(removed.review, true, 'a correction disappeared')

  const clockWentBack = compareSnapshots(snapshot('2026-11-28', scheduled), snapshot('2026-11-27', scheduled))
  assert.equal(clockWentBack.review, true, 'an earlier "as of" than the last visit cannot be trusted')
})

test('QA 变化对比：本机记录损坏按首次访问处理，存储不可用时阅读不受影响', () => {
  const storage = () => {
    const data = new Map()
    return { data, getStorageSync: key => data.get(key), setStorageSync: (key, value) => data.set(key, value) }
  }
  const good = storage()
  const current = snapshot('2026-11-27', [source(6, 2, 'base')])
  assert.equal(rememberSnapshot(good, current).state, 'first')
  assert.equal(rememberSnapshot(good, current).state, 'same', 'the second visit compares with what was stored')
  assert.equal(readSnapshot(good, 6).base_id, 6)
  assert.equal(readSnapshot(good, 7), null, 'another notice has no record')
  const broken = { getStorageSync: () => '{not json' }
  assert.equal(readSnapshot(broken, 6), null)
  const sealed = { getStorageSync: () => { throw new Error('storage disabled') }, setStorageSync: () => { throw new Error('storage disabled') } }
  assert.equal(rememberSnapshot(sealed, current).state, 'first')
  assert.equal(readSnapshot(sealed, 6), null)
  assert.deepEqual(rememberSnapshot(storage(), { base_id: 6 }).state, 'unavailable', 'an incomplete snapshot is refused')
})

// ---------------------------------------------------------------- 历史记录
test('QA 问答历史：标出补充说明当前是否仍有效，并单列与正式说明不同的原答复', () => {
  const base = { id: 1, question: '带什么', answer: '请带身份证原件。', clarification_status: 'active', clarification: { answer: '请带身份证原件。' } }
  const active = historyPresentation(base)
  assert.match(active.statusText, /仍有效/)
  assert.equal(active.separateAnswer, '', 'the same text is not repeated')
  assert.match(historyPresentation({ ...base, clarification_status: 'withdrawn' }).statusText, /已撤回/)
  assert.match(historyPresentation({ ...base, clarification_status: 'unavailable' }).statusText, /无法核实/)
  assert.match(historyPresentation({ ...base, clarification_status: undefined }).statusText, /无法核实/)
  const different = historyPresentation({ ...base, answer: '可以带复印件。' })
  assert.equal(different.separateAnswer, '可以带复印件。', 'the wording heard at the time is kept apart from the formal text')
  assert.equal(historyError(401), '请登录原提问账户后查看。')
  assert.equal(historyError(404), '当前账户找不到这条问答记录。')
  assert.match(historyError(500), /暂时无法核验/)
  for (const [status, expected] of [[404, /没有可查/], [409, /已有更新/], [403, /没有权限/], [500, /暂时无法读取/]]) {
    assert.match(publicClarificationError(status), expected)
  }
})

// ---------------------------------------------------------------- 收听记录
function fakeDevice() {
  const data = new Map()
  global.wx = { getStorageSync: key => data.get(key), setStorageSync: (key, value) => data.set(key, value) }
  global.getApp = () => ({ familyAccessToken: '' })
  return data
}

test('QA 收听记录：游客的已听记录只存本机，最多保留 1000 个键且不重复', async () => {
  const data = fakeDevice()
  const item = key => ({ receipt_key: key + ':receipt', base_receipt_key: key + ':base', version_receipt_key: '', related_receipt_keys: [key + ':related', null] })
  for (let index = 0; index < 1005; index++) await listening.complete(item('n' + index))
  const stored = data.get('community-listening-receipts-v1')
  assert.equal(stored.length, 1000)
  assert.equal(new Set(stored).size, 1000)
  assert.ok(!stored.includes('n0:receipt') && stored.includes('n1004:receipt'), 'the oldest keys are dropped first')
  assert.deepEqual(await listening.complete({ receipt_key: 'a', related_receipt_keys: 'not-an-array' }), { completed: true })
  assert.ok(!data.get('community-listening-receipts-v1').includes('undefined'), 'empty and missing keys are never stored')
})

test('QA 收听进度：本人收听记录必须带着当前账号的令牌', async () => {
  fakeDevice()
  const own = { private_queue: true, token: 'signed', item_id: 'item' }
  await assert.rejects(listening.start(own, 'speech'), /登录已变更/, 'a guest cannot report progress on an account-owned item')
  await assert.rejects(listening.complete(own, undefined, 'Bearer somebody-else'), /登录已变更/, 'the token must match the account that opened the page')
  global.getApp = () => ({ familyAccessToken: 'abc' })
  await assert.rejects(listening.start(own, 'speech', 'Bearer another'), /登录已变更/)
  assert.equal(listening.isFollowup({ speech_mode: 'changes' }), true)
  assert.equal(listening.isFollowup({ speech_mode: 'brief_recall' }), true)
  assert.equal(listening.isFollowup({ speech_mode: 'current_arrangement' }), false)
  assert.equal(listening.listeningAccount(), 'abc')
  delete global.wx
  delete global.getApp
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
})

test('QA 个人信息脱敏：正常的办理问题不被误伤；全角数字经归一化后同样被识别', () => {
  for (const sample of mustKeep) assert.equal(redactQuestion(sample), sample, sample)
  assert.ok(!/13800138000/.test(redactQuestion('电话１３８００１３８０００')))
})

test('QA 个人信息脱敏：已知盲区（记录现状；改进规则后请更新此用例）', () => {
  const knownGaps = ['座机075512345678', '(0755)12345678', '卡号6222021234567890123', '我叫张', '我叫欧阳修文杰', '我住幸福小区5栋301', '加我微信abc123', '生日1990年1月1日']
  for (const sample of knownGaps) assert.equal(redactQuestion(sample), sample, sample)
})

test('QA 求助草稿：请求编号是标准 UUID，账号指纹包含当前令牌与所选长辈', () => {
  const id = newRequestId()
  assert.match(id, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
  assert.notEqual(newRequestId(), id)
  global.getApp = () => ({ familyAccessToken: 'token-a', actingSeniorId: 9 })
  assert.equal(helpAccount(), JSON.stringify(['token-a', 9]))
  global.getApp = () => ({ familyAccessToken: 'token-a' })
  assert.notEqual(helpAccount(), JSON.stringify(['token-a', 9]), 'switching the selected elder invalidates the draft')
  delete global.getApp
})
