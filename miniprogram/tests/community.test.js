const assert = require('node:assert/strict')
const { test } = require('node:test')
const { matchedNotices, noticeLink, normalizePreferences } = require('../lib/community')

test('家庭情况不影响已选主题，且只精确匹配公开对象和主题', () => {
  const rows = [
    { id: 1, audience: '长者', topic: '健康体检', title: '免费体检' },
    { id: 2, audience: '全体居民', topic: '健康体检', title: '长者免费体检' },
    { id: 3, audience: '长者', topic: '其他', title: '健康体检' },
  ]
  assert.deepEqual(matchedNotices(rows, { household: 'no', seniorHealth: true }), rows.slice(0, 1))
  assert.deepEqual(matchedNotices(rows, { household: 'yes', seniorHealth: false }), [])
  assert.deepEqual(normalizePreferences({ household: 'invalid', seniorHealth: 'yes' }), { household: 'unset', seniorHealth: false })
})

test('引用保留公告、版本及段落定位', () => {
  assert.equal(noticeLink({ notice_id: 12, version: 3, paragraph: 2 }), '/pages/detail/index?id=12&original=1&version=3&paragraph=2')
})

function loadPage(path, implementation) {
  let definition
  global.wx = implementation
  global.Page = value => { definition = value }
  delete require.cache[require.resolve(path)]
  require(path)
  return {
    ...definition, data: structuredClone(definition.data),
    setData(values, done) { this.data = { ...this.data, ...values }; done?.() },
  }
}

function reply(options, data) {
  options.success({ statusCode: 200, data: { success: true, data } })
}

test('免选公告的文字和示例语音连续使用查询上下文，且可定位引用', async () => {
  const requests = [], links = []
  const page = loadPage('../pages/community/index', {
    request(options) {
      requests.push(options.data)
      reply(options, { context_token: 'context-' + requests.length, answer: '社区公开答复', citations: [{ notice_id: 5, version: 2, paragraph: 3 }] })
      return { abort() {} }
    },
    navigateTo({ url }) { links.push(url) },
  })
  page.changeQuestion({ detail: { value: '最近有什么体检安排？' } })
  await page.sendText()
  page.openVoice()
  page.changeVoiceText({ detail: { value: '要带什么？' } })
  assert.equal(requests.length, 1)
  await page.sendVoice()
  assert.deepEqual(requests, [
    { question: '最近有什么体检安排？' }, { question: '要带什么？', context_token: 'context-1' },
  ])
  assert.equal(page.data.turns.length, 2)
  assert.equal(page.data.voiceOpen, false)
  page.openCitation({ currentTarget: { dataset: { reference: page.data.turns[1].citations[0] } } })
  assert.equal(links[0], '/pages/detail/index?id=5&original=1&version=2&paragraph=3')
})

test('首页只为当前核准版本发起合成，取消后忽略迟来的核准响应', async () => {
  const requests = []
  let aborted = 0
  const item = { notice_id: 12, version: 3, item_id: 'notice-12-v3' }
  const tick = () => new Promise(resolve => setImmediate(resolve))
  const page = loadPage('../pages/home/index', {
    request(options) {
      if (options.url.endsWith('/listening/queue')) reply(options, [item])
      else requests.push(options)
      return { abort() { aborted++ } }
    },
  })
  page.setData({ currentItem: item, featured: { id: 12, version: 3 } })
  const first = page.listen()
  await tick()
  reply(requests[0], { status: 'approved', version: 2, speech_token: 'old' })
  await first
  assert.equal(requests.length, 1)
  const second = page.listen()
  await tick()
  await page.listen()
  reply(requests[1], { status: 'approved', version: 3, speech_token: 'cancelled' })
  await second
  assert.equal(aborted, 1)
  assert.equal(requests.length, 2)

  const third = page.listen()
  await tick()
  reply(requests[2], { status: 'approved', version: 3, speech_token: 'current', speech_text: '请带身份证。' })
  await Promise.resolve()
  assert.equal(requests[3].data.speech_token, 'current')
  requests[3].fail()
  await third
  assert.equal(page.data.playState, 'error')
  assert.equal(page.data.speechText, '请带身份证。')
})

test('模拟微信录音需先授权，确认修改过的转写后才提交问答', async () => {
  const handlers = {}, requests = [], removed = []
  let privacy
  const page = loadPage('../pages/community/index', {
    requirePrivacyAuthorize(options) { privacy = options.success },
    authorize(options) { options.success() },
    getRecorderManager: () => ({
      onStart(handler) { handlers.start = handler },
      onStop(handler) { handlers.stop = handler },
      onError(handler) { handlers.error = handler },
      start() { handlers.start() },
      stop() { handlers.stop({ tempFilePath: '/mock-recording.mp3' }) },
    }),
    getFileSystemManager: () => ({ unlink: ({ filePath }) => removed.push(filePath) }),
    uploadFile(options) {
      requests.push(options)
      reply(options, { text: '体检带什么。' })
      return { abort() {} }
    },
    request(options) {
      requests.push(options)
      reply(options, { answer: '请带身份证原件。' })
      return { abort() {} }
    },
  })
  page.openVoice()
  const pending = page.startRecording()
  assert.equal(page.data.recordState, 'authorizing')
  assert.deepEqual(requests, [])
  privacy()
  await pending
  assert.equal(page.data.recordState, 'recording')
  page.stopRecording()
  await Promise.resolve()
  assert.equal(requests.length, 1)
  assert.match(requests[0].url, /\/community-questions\/voice\/transcribe$/)
  assert.equal(requests[0].name, 'audio')
  assert.equal(page.data.voiceText, '体检带什么？')
  assert.deepEqual(removed, ['/mock-recording.mp3'])
  page.changeVoiceText({ detail: { value: '长者体检要带什么？' } })
  await page.sendVoice()
  assert.deepEqual(requests[1].data, { question: '长者体检要带什么？' })
})

test('上下文失效后同一输入可作为新问题重试', async () => {
  const sent = []
  const page = loadPage('../pages/community/index', {
    request(options) {
      sent.push(options.data)
      if (sent.length === 1) options.success({ statusCode: 409, data: { message: '上下文已更新' } })
      else reply(options, { answer: '当前公告答复' })
      return { abort() {} }
    },
  })
  page.contextToken = 'expired'
  page.changeQuestion({ detail: { value: '体检什么时候？' } })
  await page.sendText()
  assert.match(page.data.error, /依据已有变化/)
  await page.sendText()
  assert.deepEqual(sent[1], { question: '体检什么时候？' })
})

test('依据签名随引用跳转，并且更正状态会清除旧简版', async () => {
  const scope = 'a'.repeat(64)
  assert.equal(noticeLink({
    notice_id: 12, version: 3, paragraph: 2, sources_signature: scope,
  }), '/pages/detail/index?id=12&original=1&version=3&paragraph=2&scope=' + scope)
  const page = loadPage('../pages/home/index', {
    request(options) {
      if (options.url.endsWith('/listening/queue')) reply(options, [{notice_id:12,version:3,item_id:'notice-12-v3'}])
      else reply(options, { status: 'correction_present', corrections: [{ id: 13 }], version: 3 })
      return { abort() {} }
    },
  })
  page.setData({ currentItem:{notice_id:12,item_id:'notice-12-v3'}, featured: { id: 12, version: 3, summary: '旧地点' }, previewText: '旧简版' })
  await page.listen()
  assert.equal(page.data.correctionPresent, true)
  assert.equal(page.data.correction.id, 13)
  assert.equal(page.data.previewText, '')
  assert.equal(page.data.speechText, '')
})

test('首页简版保留每条的实际原文编号和依据签名', () => {
  const scope = 'd'.repeat(64)
  const page = loadPage('../pages/home/index', {})
  page.showBrief({ sources_signature: scope, points: [
    { text: '请带身份证。', citations: [{ notice_id: 6, version: 2, paragraph: 5 }] },
    { text: '可由家人陪同。', citations: [{ notice_id: 6, version: 2, paragraph: 6 }] },
  ] })
  assert.deepEqual(page.data.previewPoints.map(point => point.sources), [
    [{ paragraph: 5, url: '/pages/detail/index?id=6&original=1&version=2&paragraph=5&scope=' + scope }],
    [{ paragraph: 6, url: '/pages/detail/index?id=6&original=1&version=2&paragraph=6&scope=' + scope }],
  ])
})
