const assert = require('node:assert/strict')
const { test } = require('node:test')

let definition
global.Page = page => { definition = page }
require('../pages/detail/index')

const notice = { id: 12, version: 3, sources_signature: 'scope', paragraphs: [{ number: 2, text: '公告原文' }] }
function page(apis = {}) {
  global.wx = { getStorageSync: () => false, ...apis }
  return {
    ...definition, base: '/api/notices/12', visible: true,
    data: { ...definition.data, notice },
    setData(values, done) { this.data = { ...this.data, ...values }; done?.() },
  }
}

test('录音携带公告版本，居民纠正误识别并确认后才查询和朗读', async () => {
  const removed = [], requests = []
  const detail = page({
    getFileSystemManager: () => ({ unlink: ({ filePath }) => removed.push(filePath) }),
    uploadFile(options) {
      requests.push(options)
      options.success({ statusCode: 200, data: JSON.stringify({ success: true, data: { text: '过道名成功了吗。' } }) })
      return { abort() {} }
    },
    request(options) {
      requests.push(options)
      options.success({ statusCode: 200, data: { success: true, data: { version: 3, sources_signature: 'scope', answer: '三本', speech_token: 'tts' } } })
      return { abort() {} }
    },
  })
  const spoken = []
  detail.playAnswer = () => spoken.push(detail.data.answer.answer)
  const voiceJob = detail.begin('voiceJob')
  await detail.transcribe(voiceJob, '/recording.mp3')
  assert.equal(detail.data.question, '过道名成功了吗？')
  assert.equal(detail.data.fromVoice, true)
  assert.equal(requests.length, 1)
  assert.deepEqual(spoken, [])
  detail.changeQuestion({ detail: { value: '我报名成功了吗？' } })
  await detail.ask()
  assert.equal(detail.data.fromVoice, false)
  assert.deepEqual(spoken,['三本'])
  assert.equal(requests[1].data.question,'我报名成功了吗？')
  assert.equal(requests.length, 2)
  assert.equal(requests[0].name, 'audio')
  assert.deepEqual(requests[0].formData, { version: '3', sources_signature: 'scope' })
  assert.deepEqual(removed, ['/recording.mp3'])
  detail.changeQuestion({ detail: { value: '最多能带几本书？' } })
  await detail.ask()
  assert.equal(requests[2].data.question, '最多能带几本书？')
  assert.equal(detail.data.answer.speech_token, 'tts')
})

test('用户在转写时打字会取消上传并保留手工输入', async () => {
  let upload, aborted = 0
  const detail = page({
    getFileSystemManager: () => ({ unlink() {} }),
    uploadFile(options) { upload = options; return { abort() { aborted++ } } },
  })
  const pending = detail.transcribe(detail.begin('voiceJob'), '/recording.mp3')
  detail.changeQuestion({ detail: { value: '本人输入的问题' } })
  upload.success({ statusCode: 200, data: { success: true, data: { text: '迟到的结果' } } })
  await pending
  assert.equal(aborted, 1)
  assert.equal(detail.data.question, '本人输入的问题')
})

test('跨公告出处展开匹配的段落，旧版链接显示版本提示', async () => {
  const scroll = []
  const detail = page({
    pageScrollTo: options => scroll.push(options.selector),
    request(options) {
      const data = options.url.endsWith('/clarifications') ? [] : notice
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
  })
  detail.linkedVersion = 3
  detail.linkedParagraph = 2
  await detail.load()
  assert.equal(detail.data.sourceOpen, true)
  assert.deepEqual(scroll, ['#paragraph-2'])
  detail.linkedVersion = 1
  await detail.load()
  assert.equal(detail.data.sourceOpen, false)
  assert.match(detail.data.sourceMessage, /先前版本/)
  assert.deepEqual(scroll, ['#paragraph-2'])
})

test('首次授权前不打开麦克风，拒绝权限后保持文字入口', async () => {
  let saved = false, privacyChecks = 0, micRequests = 0
  const detail = page({
    getStorageSync: () => saved,
    setStorageSync: (_, value) => { saved = value },
    requirePrivacyAuthorize({ success }) { privacyChecks++; success() },
    authorize({ scope, fail }) { assert.equal(scope, 'scope.record'); micRequests++; fail() },
    openSetting({ success }) { success({ authSetting: { 'scope.record': true } }) },
  })
  detail.startVoice()
  assert.equal(detail.data.showedConsent, true)
  assert.equal(privacyChecks, 0)
  detail.declineVoice()
  assert.equal(saved, false)
  detail.startVoice()
  detail.acceptVoice()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(saved, true)
  assert.equal(privacyChecks, 1)
  assert.equal(micRequests, 1)
  assert.equal(detail.data.voiceState, 'idle')
  assert.equal(detail.data.voiceNeedsSettings, true)
  detail.openSettings()
  assert.equal(detail.data.voiceNeedsSettings, false)
})

test('离开详情页后，授权回调不得启动麦克风或发送录音', async () => {
  let approve, opened = 0
  const detail = page({
    getStorageSync: () => true,
    requirePrivacyAuthorize({ success }) { approve = success },
    authorize() { opened++ },
  })
  detail.startVoice()
  assert.equal(detail.data.voiceState, 'authorizing')
  detail.onUnload()
  approve()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(opened, 0)
  assert.equal(detail.data.voiceState, 'idle')
})

test('选择公开问题保留办理条件，冲突保留候选，公告变更时提示刷新', async () => {
  const requests = []
  const detail = page({
    request(options) {
      if (options.url.endsWith('/clarifications')) {
        options.success({ statusCode: 200, data: { success: true, data: [] } })
        return { abort() {} }
      }
      requests.push(options.data)
      options.success({ statusCode: 200, data: { success: true, data: {
        version: 3, sources_signature: 'scope', status: 'clarification_conflict',
        clarification_candidates: [{ id: 23 }],
      } } })
      return { abort() {} }
    },
  })
  detail.data.clarifications = [{ standard_question: '在哪里办理？', building: '8号楼', target_date: '2026-12-05' }]
  detail.selectQuestion({ currentTarget: { dataset: { index: 0 } } })
  await detail.ask()
  assert.deepEqual(requests[0], { question: '在哪里办理？', building: '8号楼', target_date: '2026-12-05', version: 3, sources_signature: 'scope' })
  assert.match(detail.data.questionMessage, /不同/)
  assert.equal(detail.data.answer.clarification_candidates[0].id, 23)
  detail.showError('questionMessage', { status: 409 })
  assert.equal(detail.data.stale, true)
  await detail.ask()
  assert.equal(requests.length, 1)
})
test('材料直接查询，地点仅在存在不同安排时点选楼栋', async () => {
  const requests = []
  const detail = page({
    request(options) {
      requests.push(options)
      const { intent, building } = options.data
      const guide = intent === 'place' && !building
        ? { status: 'select_building', buildings: ['3号楼', '4号楼'] }
        : { status: 'matched', speech_text: building ? '4号楼到 B 厅办理' : '带本人有效身份证原件' }
      options.success({ statusCode: 200, data: { success: true, data: { version: 3, sources_signature: 'scope', ...guide } } })
      return { abort() {} }
    },
  })
  await detail.chooseGuide({ currentTarget: { dataset: { intent: 'materials' } } })
  assert.match(detail.data.guide.speech_text, /本人有效身份证原件/)
  await detail.chooseGuide({ currentTarget: { dataset: { intent: 'place' } } })
  assert.equal(detail.data.guide.status, 'select_building')
  await detail.chooseGuideBuilding({ currentTarget: { dataset: { building: '4号楼' } } })
  assert.match(detail.data.guide.speech_text, /4号楼到 B 厅/)
  assert.deepEqual(requests.map(request => request.data.building || ''), ['', '', '4号楼'])
})

test('转写楼栋冲突只确认楼栋，居民选中的楼栋用于地点查询', async () => {
  const requests = []
  const detail = page({
    getFileSystemManager: () => ({ unlink() {} }),
    uploadFile(options) {
      options.success({ statusCode: 200, data: { success: true, data: { text: '三号楼在哪里办？' } } })
      return { abort() {} }
    },
    request(options) {
      requests.push(options)
      options.success({ statusCode: 200, data: { success: true, data: {
        version: 3, sources_signature: 'scope', status: 'matched', speech_text: '4号楼到 B 厅办理',
      } } })
      return { abort() {} }
    },
  })
  detail.data.building = '4号楼'
  await detail.transcribe(detail.begin('voiceJob'), '/recording.mp3')
  assert.equal(detail.data.question, '三号楼在哪里办？')
  assert.deepEqual(detail.data.voiceBuildings, ['4号楼', '3号楼'])
  await detail.ask()
  assert.equal(requests.length, 1)
  assert.match(requests[0].url,/voice\/prompt$/)
  await detail.confirmVoiceBuilding({ currentTarget: { dataset: { building: '4号楼' } } })
  assert.match(detail.data.question, /4号楼/)
  assert.equal(requests.length, 1)
  await detail.ask()
  assert.equal(requests[1].data.building, '4号楼')
  assert.match(detail.data.guide.speech_text, /4号楼到 B 厅/)
})

test('原文不足时仅主动提交预览，网络重试使用同一请求编号', async () => {
  const requests = []
  const detail = page({
    request(options) {
      requests.push(options.data)
      if (requests.length === 1) options.fail()
      else options.success({ statusCode: 201, data: { success: true, data: { id: 71 } } })
      return { abort() {} }
    },
  })
  detail.data.canSeekHelp = true
  detail.data.helpQuestion = '我是张三，电话13800138000，请问家人能代办吗？'
  detail.openHelp()
  assert.doesNotMatch(detail.data.helpPreview.question, /张三|13800138000/)
  await detail.submitHelp()
  assert.equal(requests.length, 0)
  detail.confirmHelp({ detail: { value: ['reviewed'] } })
  await detail.submitHelp()
  await detail.submitHelp()
  assert.equal(requests.length, 2)
  assert.deepEqual(requests[0], requests[1])
  assert.equal(requests[1].confirmed_redacted, true)
  assert.equal(detail.data.helpReceipt.id, 71)
})

test('没有可用智能核实仍允许主动提交代办问题，页面不声称原文没有说明', async () => {
  for (const status of ['model_unconfigured', 'model_unavailable', 'invalid_evidence', 'unanswered']) {
    const detail = page({
      request(options) {
        options.success({ statusCode: 200, data: { success: true, data: {
          version: 3, sources_signature: 'scope', status,
        } } })
        return { abort() {} }
      },
    })
    detail.changeQuestion({ detail: { value: '家人能代办吗？' } })
    await detail.ask()
    assert.equal(detail.data.canSeekHelp, true)
    assert.match(detail.data.questionMessage, /无法自动核实/)
    assert.doesNotMatch(detail.data.questionMessage, /没有说明/)
    assert.equal(detail.data.helpPreview, null)
    detail.openHelp()
    assert.equal(detail.data.helpPreview.question, '家人能代办吗？')
  }
})

test('已完成一次查询后，新问题不沿用上次的楼栋和日期', async () => {
  const requests = []
  const detail = page({
    request(options) {
      requests.push(options.data)
      options.success({ statusCode: 200, data: { success: true, data: {
        version: 3, sources_signature: 'scope', status: 'answered',
      } } })
      return { abort() {} }
    },
  })
  detail.changeQuestion({ detail: { value: '家人能代办吗？' } })
  detail.selectBuilding({ currentTarget: { dataset: { building: '4号楼' } } })
  detail.changeDate({ detail: { value: '2026-11-25' } })
  await detail.ask()
  detail.changeQuestion({ detail: { value: '另外想问办理时间' } })
  await detail.ask()
  assert.equal(requests[0].building, '4号楼')
  assert.equal(requests[0].target_date, '2026-11-25')
  assert.equal(requests[1].building, '')
  assert.equal(requests[1].target_date ?? requests[1].date ?? '', '')
})

test('适老简版只显示当前正式核准要点', async () => {
  for (const status of ['pending_review', 'correction_present', 'approved']) {
    const detail = page({
      request(options) {
        assert.match(options.url, /\/senior-brief$/)
        options.success({ statusCode: 200, data: { success: true, data: {
          version: 3, status, points: [{ text: '带本人有效身份证原件', citations: [{ paragraph: 2 }] }],
        } } })
        return { abort() {} }
      },
    })
    await detail.toggleBrief()
    assert.equal(detail.data.brief.points.length, status === 'approved' ? 1 : 0)
  }
})

test('语音提到的楼栋有差异，但已核准材料共通时不需要选楼栋', async () => {
  const requests = []
  const detail = page({
    getFileSystemManager: () => ({ unlink() {} }),
    uploadFile(options) {
      options.success({ statusCode: 200, data: { success: true, data: { text: '三号楼要带什么？' } } })
      return { abort() {} }
    },
    request(options) {
      requests.push(options.data)
      options.success({ statusCode: 200, data: { success: true, data: {
        version: 3, sources_signature: 'scope', status: 'matched', speech_text: '带本人有效身份证原件。',
      } } })
      return { abort() {} }
    },
  })
  detail.data.building = '4号楼'
  detail.data.guide = { status: 'select_building', rows: [{ field: 'materials' }], conflicts: [], buildings: ['3号楼', '4号楼'] }
  await detail.transcribe(detail.begin('voiceJob'), '/recording.mp3')
  assert.equal(detail.data.question, '三号楼要带什么？')
  assert.deepEqual(detail.data.voiceBuildings, [])
  assert.equal(requests.length, 0)
  await detail.ask()
  assert.equal(requests.length, 1)
  assert.equal(requests[0].intent, 'materials')
  assert.equal(requests[0].building, '')
})

test('手输明确任务与语音共用指引，指定日期保留，复杂问题走现有问答', async () => {
  const requests = []
  const detail = page({
    request(options) {
      requests.push(options)
      options.success({ statusCode: 200, data: { success: true, data: {
        version: 3, sources_signature: 'scope', status: 'matched',
      } } })
      return { abort() {} }
    },
  })
  detail.changeQuestion({ detail: { value: '办理需要带什么材料？' } })
  detail.changeDate({ detail: { value: '2026-11-25' } })
  await detail.ask()
  assert.match(requests[0].url, /\/guide$/)
  assert.equal(requests[0].data.intent, 'materials')
  assert.equal(requests[0].data.date, '2026-11-25')
  for (const question of ['代办要带什么？', '不需要带什么材料？', '在哪里办，要带什么？', '取消后还在哪里办？']) {
    detail.changeQuestion({ detail: { value: question } })
    await detail.ask()
    assert.match(requests.at(-1).url, /\/questions$/)
  }
})

test('关闭再展开适老简版重新核对工作人员核准状态', async () => {
  let reads = 0
  const detail = page({
    request(options) {
      reads += 1
      const status = reads === 1 ? 'pending_review' : 'approved'
      options.success({ statusCode: 200, data: { success: true, data: {
        version: 3, sources_signature: 'scope', status, points: [{ text: '办理要点' }],
      } } })
      return { abort() {} }
    },
  })
  await detail.toggleBrief()
  assert.deepEqual(detail.data.brief.points, [])
  await detail.toggleBrief()
  await detail.toggleBrief()
  assert.equal(reads, 2)
  assert.equal(detail.data.brief.points[0].text, '办理要点')
})

test('文字更正需要人工核实时保留居民本次原问题', async () => {
  const detail = page({
    request(options) {
      options.success({ statusCode: 200, data: { success: true, data: {
        version: 3, sources_signature: 'scope', status: 'no_rules',
        correction_review_required: true, message: '请社区核实文字更正。',
      } } })
      return { abort() {} }
    },
  })
  detail.changeQuestion({ detail: { value: '家人能代办吗？' } })
  await detail.ask()
  assert.equal(detail.data.canSeekHelp, true)
  assert.equal(detail.data.questionMessage, '请社区核实文字更正。')
  detail.openHelp()
  assert.equal(detail.data.helpPreview.question, '家人能代办吗？')
})

test('无规则普通公告先显示原文开头，再自动显示核准简版及引文', async () => {
  let returnBrief
  const source = { ...notice, rules: [], corrections: [], paragraphs: [{ number: 1, text: '关于本地公共服务的正式公报内容。' }] }
  const detail = page({
    request(options) {
      if (options.url.endsWith('/senior-brief')) {
        returnBrief = () => options.success({ statusCode: 200, data: { success: true, data: {
          version: 3, sources_signature: 'scope', status: 'approved',
          points: [{ text: '当地公共服务的公报发布了。', citations: [{ paragraph: 1 }] }],
        } } })
      } else {
        const data = options.url.endsWith('/clarifications') ? [] : options.url.endsWith('/guide')
          ? { ...source, status: 'no_rules' } : source
        options.success({ statusCode: 200, data: { success: true, data } })
      }
      return { abort() {} }
    },
  })
  const loading = detail.load()
  await Promise.resolve()
  assert.equal(detail.data.plainNotice, true)
  assert.equal(detail.data.noticeLead, '关于本地公共服务的正式公报内容。')
  assert.equal(detail.data.briefLoading, true)
  returnBrief()
  await loading
  assert.equal(detail.data.briefOpen, true)
  assert.equal(detail.data.brief.points[0].citations[0].paragraph, 1)
  await detail.toggleBrief()
  assert.equal(detail.data.briefOpen, false)
  assert.equal(detail.data.noticeLead, '关于本地公共服务的正式公报内容。')
})

test('有更正或办理规则时保留按需指引，不自动载入简版', async () => {
  for (const source of [{ ...notice, rules: [], corrections: [{ id: 14 }] },
    { ...notice, corrections: [], rules: [{ building: '4号楼' }] }]) {
    const detail = page({
      request(options) {
        assert.doesNotMatch(options.url, /\/senior-brief$/)
        const data = options.url.endsWith('/clarifications') ? [] : source
        options.success({ statusCode: 200, data: { success: true, data } })
        return { abort() {} }
      },
    })
    await detail.load()
    assert.equal(detail.data.plainNotice, false)
    assert.equal(detail.data.briefOpen, false)
  }
})

test('自动读简版时更正改变来源，旧简版要点不会显示', async () => {
  const source = { ...notice, rules: [], corrections: [] }
  const detail = page({
    request(options) {
      const data = options.url.endsWith('/senior-brief')
        ? { version: 3, sources_signature: 'updated', status: 'approved', points: [{ text: '旧简版' }] }
        : options.url.endsWith('/clarifications') ? [] : source
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
  })
  await detail.load()
  assert.equal(detail.data.stale, true)
  assert.equal(detail.data.brief, null)
})

test('长驻详情点击出处前重新核对，撤回或关联版本变化不高亮旧段落', async () => {
  let reply = notice
  let status = 200
  const scroll = []
  const detail = page({
    request(options) {
      options.success({ statusCode: status, data: { success: status === 200, data: reply } })
      return { abort() {} }
    },
    pageScrollTo: ({ selector }) => scroll.push(selector),
  })
  const event = { currentTarget: { dataset: { id: 12, version: 3, paragraph: 2 } } }
  await detail.openCitation(event)
  assert.equal(detail.data.sourceOpen, true)
  assert.equal(scroll.at(-1), '#paragraph-2')
  reply = { ...notice, sources_signature: 'updated-source' }
  await detail.openCitation(event)
  assert.equal(detail.data.sourceOpen, false)
  assert.equal(detail.data.stale, true)
  assert.match(detail.data.sourceMessage, /重新读取/)
  assert.equal(scroll.at(-1), '#source-status')
  status = 404
  await detail.showOriginal()
  assert.match(detail.data.sourceMessage, /重新读取/)
  assert.equal(detail.data.sourceOpen, false)
})

test('打开完整原文先等简版排版完成，刷新后不重复滚动', async () => {
  let brief
  const source = { ...notice, rules: [], corrections: [] }
  const scrolls = []
  const detail = page({
    pageScrollTo: options => scrolls.push(options.selector),
    request(options) {
      if (options.url.endsWith('/senior-brief')) brief = options
      else {
        const data = options.url.endsWith('/clarifications') ? [] : source
        options.success({ statusCode: 200, data: { success: true, data } })
      }
      return { abort() {} }
    },
  })
  detail.linkedOriginal = true
  detail.linkedVersion = 3
  for (const expectedScrolls of [[], ['#original']]) {
    const pending = detail.load()
    await Promise.resolve()
    assert.deepEqual(scrolls, expectedScrolls)
    brief.success({ statusCode: 200, data: { success: true, data: {
      version: 3, sources_signature: 'scope', status: 'approved', points: [{ text: '简版' }],
    } } })
    await pending
    assert.deepEqual(scrolls, ['#original'])
  }
})

test('主公告版本未变但已更正的引用只定位更新提示', async () => {
  const scrolls = []
  const detail = page({
    pageScrollTo: options => scrolls.push(options.selector),
    request(options) {
      const data = options.url.endsWith('/clarifications') ? [] :
        { ...notice, sources_signature: 'b'.repeat(64), corrections: [{ id: 13 }] }
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
  })
  await detail.onLoad({ id: '12', original: '1', version: '3', paragraph: '2', scope: 'a'.repeat(64) })
  assert.equal(detail.data.sourceOnly, true)
  assert.deepEqual(scrolls, ['#source-status'])
  assert.match(detail.data.sourceMessage, /更新或更正/)
  assert.equal(detail.data.linkedPoint, 0)
})

test('发布前已打开的公告可通过新答复准确打开正式补充说明，再回到答复', async () => {
  const paths = [], scrolls = []
  const formal = { notice_id: 12, version: 3, id: 44, answer: '可以请家属代领登记表。' }
  let status = 200
  const detail = page({
    pageScrollTo: options => scrolls.push(options.selector),
    request(options) {
      paths.push(new URL(options.url).pathname)
      options.success({ statusCode: status, data: status === 200 ? { success: true, data: formal } : {} })
      return { abort() {} }
    },
  })
  detail.setData({ notice, answer: { basis: 'staff_clarification', clarification: formal }, clarifications: [] })
  await detail.openClarification()
  assert.deepEqual(paths, ['/api/notices/12/clarifications/44'])
  assert.equal(detail.data.formalClarification.answer, formal.answer)
  assert.equal(scrolls.at(-1), '#formal-clarification')
  detail.showAnswer()
  assert.equal(scrolls.at(-1), '#notice-answer')
  status = 404
  detail.setData({ clarifications: [formal] })
  await detail.openClarification()
  assert.deepEqual(detail.data.clarifications, [])
  assert.equal(detail.data.answer.speech_token, null)
  assert.equal(detail.data.formalClarification, null)
  assert.match(detail.data.formalClarificationError, /当前没有可查的正式说明/)
})

test('原文出处详情独立读取公告并立即定位，无需加载澄清或适老简版', async () => {
  const calls = [], scrolls = []
  const detail = page({
    getStorageSync() {},
    pageScrollTo: options => scrolls.push(options.selector),
    request(options) {
      calls.push(new URL(options.url).pathname)
      options.success({ statusCode: 200, data: { success: true, data: { ...notice, rules: [] } } })
      return { abort() {} }
    },
  })
  await detail.onLoad({ id: '12', original: '1', version: '3', paragraph: '2' })
  assert.equal(detail.data.sourceOnly, true)
  assert.equal(detail.data.sourceOpen, true)
  assert.equal(detail.data.linkedPoint, 2)
  assert.deepEqual(calls, ['/api/notices/12'])
  assert.deepEqual(scrolls, ['#paragraph-2'])
})

test('听不清时由老人选择时间地点材料，楼栋冲突仍需先说明', () => {
  const detail = page()
  const asked = []
  detail.ask = () => asked.push(detail.data.question)
  detail.setData({voiceAttempts:2})
  detail.askQuickQuestion({currentTarget:{dataset:{intent:'materials'}}})
  assert.deepEqual(asked,['请确认需要携带的材料。'])
  assert.equal(detail.data.fromVoice,true)
  assert.equal(detail.data.voiceAttempts,0)
  detail.setData({voiceBuildings:['3号楼','4号楼']})
  detail.askQuickQuestion({currentTarget:{dataset:{intent:'place'}}})
  assert.equal(asked.length,1)
})

test('居民可从通知提问、朗读和核对原文，再追问并带草稿进入私人求助', async () => {
  const app = {}
  const correctedNotice = { ...notice, corrections: [{ id: 13, title: '3号楼地点更正为北门' }] }
  global.getApp = () => app
  const requests = [], scroll = [], links = [], spoken = []
  const detail = page({
    pageScrollTo: ({ selector }) => scroll.push(selector),
    navigateTo: ({ url }) => links.push(url),
    getRecorderManager() { assert.fail('文字追问无需录音') },
    request(options) {
      const path = new URL(options.url).pathname
      const data = {
        '/api/notices/12': correctedNotice,
        '/api/notices/12/questions': options.data?.question === '登记表丢了怎么办？'
          ? { ...notice, status: 'answered', answer: '请在现场登记台免费补领。', speech_token: 'answer-token',
              citations: [{ notice_id: 12, version: 3, paragraph: 2 }] }
          : { ...notice, status: 'unanswered', message: '公告无法确认个人报名结果，请找社区核实。',
              speech_token: 'refusal-token', citations: [] },
      }[path]
      requests.push(path)
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
  })
  detail.playToken = (token, scope) => spoken.push({ token, scope })
  detail.setData({ notice: correctedNotice, plainNotice: false, guideBuildings: ['3号楼', '4号楼'] })
  try {
    detail.openQuestions()
    detail.changeQuestion({ detail: { value: '登记表丢了怎么办？' } })
    await detail.ask()
    assert.equal(scroll.at(-1), '#notice-answer')
    assert.deepEqual(spoken, [{ token: 'answer-token', scope: 'answer' }])
    detail.playAnswer()
    assert.equal(spoken.length, 2)
    await detail.openCitation({ currentTarget: { dataset: { id: 12, version: 3, paragraph: 2 } } })
    assert.equal(scroll.at(-1), '#paragraph-2')
    detail.followUp()
    assert.equal(scroll.at(-1), '#questions')
    assert.equal(detail.data.question, '')
    assert.equal(detail.data.questionFocused, false)
    detail.changeQuestion({ detail: { value: '我报名成功了吗？' } })
    await detail.ask()
    assert.equal(scroll.at(-1), '#notice-answer')
    assert.equal(detail.data.canSeekHelp, true)
    assert.equal(detail.data.questionMessage, detail.data.answer.message)
    assert.deepEqual(detail.data.answer.citations, [])
    detail.playAnswer()
    assert.deepEqual(spoken.at(-1), { token: 'refusal-token', scope: 'answer' })
    detail.requestContact()
    assert.equal(links.at(-1), '/pages/help/help?noticeId=12')
    assert.deepEqual(app.pendingResidentHelp, { noticeId: 12, question: '我报名成功了吗？', account: JSON.stringify([null,null]), personalStatus:false, registrationStatus:false })
    assert.deepEqual(requests, ['/api/notices/12/questions', '/api/notices/12', '/api/notices/12/questions'])
  } finally {
    delete global.getApp
  }
})

test('长驻详情再次查询不复用旧补充说明，打开本人记录重新核验当前效力', async () => {
  const paths = []
  const formal = { notice_id: 12, version: 3, id: 44, answer: '可以请家属代领登记表。', standard_question: '能代领登记表吗？' }
  const snapshot = { id: 91, notice_id: 12, clarification: formal, clarification_status: 'withdrawn',
    background_citations: [{ text: '现场提供登记服务。' }] }
  let active = true
  const detail = page({
    request(options) {
      const path = new URL(options.url).pathname
      paths.push(path)
      const data = path.endsWith('/clarifications') ? (active ? [formal] : [])
        : path === '/api/me/questions/91' ? snapshot
          : active ? { ...notice, answer: formal.answer, clarification: formal, basis: 'staff_clarification', speech_token: 'old' }
            : { ...notice, status: 'unanswered', message: '请向社区核实。' }
      if (path === '/api/me/questions/91') assert.equal(options.header.Authorization, 'Bearer elderly-token')
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
  })
  global.getApp = () => ({ familyAccessToken: 'elderly-token' })
  try {
    detail.setData({ question: formal.standard_question, clarifications: [formal], plainNotice: true })
    await detail.ask()
    assert.equal(detail.data.answer.clarification.id, 44)
    active = false
    await detail.ask()
    assert.equal(detail.data.answer.clarification, undefined)
    assert.equal(detail.data.answer.speech_token, undefined)
    assert.deepEqual(detail.data.clarifications, [])
    assert.equal(paths.filter(path => path.endsWith('/questions')).length, 2)
    detail.historyRecordId = '91'
    await detail.loadHistoryRecord()
    assert.match(detail.data.historyRecord.statusText, /已撤回/)
    assert.equal(detail.data.historyRecord.clarification.answer, formal.answer)
    assert.equal(detail.data.historyRecord.background_citations[0].text, '现场提供登记服务。')
    detail.onHide()
    assert.equal(detail.data.historyRecord, null)
  } finally {
    delete global.getApp
  }
})

test('临时断网使旧正式答复暂停显示与朗读，重试后按实时核验显示', async () => {
  let connected = false
  const formal = { id: 44, notice_id: 12, version: 3, answer: '旧正式答复' }
  const detail = page({
    request(options) {
      if (!connected) options.fail()
      else options.success({ statusCode: 200, data: { success: true, data: formal } })
      return { abort() {} }
    },
  })
  detail.setData({ answer: { answer: formal.answer, clarification: formal, speech_token: 'old' }, clarifications: [formal] })
  await detail.openClarification()
  assert.match(detail.data.formalClarificationError, /稍后重试/)
  assert.doesNotMatch(detail.data.formalClarificationError, /撤回/)
  assert.equal(detail.data.answer.clarificationUnavailable, true)
  assert.equal(detail.data.answer.speech_token, null)
  assert.deepEqual(detail.data.clarifications, [])
  connected = true
  await detail.openClarification()
  assert.equal(detail.data.answer.clarificationUnavailable, false)
  assert.equal(detail.data.formalClarification.answer, formal.answer)
})

test('正式答复原文来回查看后，连续追问只传原话和服务端续问凭据', async () => {
  const app = { familyAccessToken: 'resident-a' }
  global.getApp = () => app
  const questions = ['家属能不能代领登记表', '我女儿能帮我领吗？', '她要带谁的身份证？', '那我体检当天还要去吗？']
  const requests = [], scrolls = []
  let sourceWithdrawn = false
  const detail = page({
    pageScrollTo: ({ selector }) => scrolls.push(selector),
    request(options) {
      const path = new URL(options.url).pathname
      let data
      if (path.endsWith('/questions')) {
        requests.push(options.data)
        const index = requests.length - 1
        assert.equal(options.header.Authorization, 'Bearer ' + app.familyAccessToken)
        const clarification = { id: 44 + index, notice_id: 12, version: 3, answer: '正式说明' + index }
        data = { ...notice, basis: 'staff_clarification', clarification, answer: '本轮简答' + index,
          followup_token: 'token-' + index }
      } else {
        assert.equal(path, '/api/notices/12/clarifications/' + (43 + requests.length))
        if (sourceWithdrawn) {
          options.success({ statusCode: 404, data: {} })
          return { abort() {} }
        }
        data = { id: 43 + requests.length, notice_id: 12, version: 3, answer: '正式说明' + (requests.length - 1) }
      }
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
  })
  try {
    detail.openQuestions()
    for (const [index, question] of questions.entries()) {
      if (index) detail.followUp()
      detail.changeQuestion({ detail: { value: question } })
      await detail.ask()
      const expected = { question, building: '', target_date: '', version: 3, sources_signature: 'scope' }
      assert.deepEqual(requests.at(-1), index ? { ...expected, followup_token: 'token-' + (index - 1) } : expected)
      assert.equal(detail.data.answer.followup_token, undefined)
      assert.equal(detail.data.answer.answer, '本轮简答' + index)
      await detail.openClarification()
      assert.equal(detail.data.formalClarification.answer, '正式说明' + index)
      assert.equal(scrolls.at(-1), '#formal-clarification')
      detail.showAnswer()
      assert.equal(scrolls.at(-1), '#notice-answer')
    }
    detail.followUp()
    app.actingSeniorId = 88
    detail.changeQuestion({ detail: { value: questions[2] } })
    await detail.ask()
    assert.equal(requests.at(-1).followup_token, undefined)
    assert.equal(requests.at(-1).question, questions[2])
    sourceWithdrawn = true
    await detail.openClarification()
    assert.equal(detail.data.answer.clarificationUnavailable, true)
    detail.followUp()
    detail.changeQuestion({ detail: { value: '我也能去吗？' } })
    await detail.ask()
    assert.equal(requests.at(-1).followup_token, undefined)
    detail.followUp()
    app.familyAccessToken = 'resident-b'
    detail.changeQuestion({ detail: { value: questions[2] } })
    await detail.ask()
    assert.equal(requests.at(-1).followup_token, undefined)
  } finally {
    delete global.getApp
  }
})

test('长辈快捷材料后文字追问自动听答复、核对第5段，并由本人选择求助', async () => {
  const app = {}
  global.getApp = () => app
  const scoped = { ...notice, paragraphs: [{ number: 5, text: '登记表遗失请在现场登记台免费补领。' }] }
  const requests = [], spoken = [], scroll = [], links = []
  const detail = page({
    pageScrollTo: ({ selector }) => scroll.push(selector),
    navigateTo: ({ url }) => links.push(url),
    getRecorderManager() { assert.fail('本流程不是录音') },
    request(options) {
      const path = new URL(options.url).pathname
      requests.push({ path, data: options.data })
      let data = scoped
      if (path.endsWith('/guide')) data = { ...scoped, status:'matched', speech_token:'materials', materials:[], rows:[], buildings:[] }
      if (path.endsWith('/questions')) data = options.data.question === '请确认需要携带的材料。'
        ? { ...scoped, status:'answered', answer:'请携带身份证和登记表。', speech_token:'materials', followup_token:'materials-context', citations:[] }
        : options.data.question === '那我的登记表丢了怎么办'
        ? { ...scoped, status: 'answered', answer:'请在现场登记台免费补领。', speech_token:'replacement',
            citations:[{ notice_id:12, version:3, paragraph:5 }], followup_token:'signed-context' }
        : { ...scoped, status:'unanswered', personal_status:true, message:'公告不能核实您的个人报名结果。',
            speech_token:'personal', citations:[] }
      options.success({ statusCode:200, data:{ success:true, data } })
      return { abort() {} }
    },
  })
  detail.playToken = (token, scope) => spoken.push({ token, scope })
  detail.setData({ notice:scoped, askEntry:true, questionsOpen:true })
  try {
    await detail.askQuickQuestion({ currentTarget:{ dataset:{ intent:'materials' } } })
    assert.deepEqual(spoken, [{ token:'materials', scope:'answer' }])
    assert.equal(detail.data.formCompleted,true)
    detail.followUp()
    detail.changeQuestion({ detail:{ value:'那我的登记表丢了怎么办' } })
    await detail.ask()
    assert.equal(requests.at(-1).data.followup_token,'materials-context')
    assert.deepEqual(spoken.at(-1), { token:'replacement', scope:'answer' })
    assert.equal(detail.data.answer.citations[0].paragraph,5)
    await detail.openCitation({ currentTarget:{ dataset:{ id:12, version:3, paragraph:5 } } })
    assert.equal(scroll.at(-1),'#paragraph-5')
    detail.showAnswer()
    assert.equal(scroll.at(-1),'#notice-answer')
    detail.followUp()
    detail.changeQuestion({ detail:{ value:'我报名成功了吗？' } })
    await detail.ask()
    assert.equal(requests.at(-1).data.followup_token,'signed-context')
    assert.deepEqual(spoken.at(-1),{ token:'personal', scope:'answer' })
    assert.equal(detail.data.answer.personal_status,true)
    assert.equal(detail.data.canSeekHelp,true)
    assert.deepEqual(links,[])
    detail.requestContact()
    assert.equal(links.at(-1),'/pages/help/help?noticeId=12')
    assert.deepEqual(app.pendingResidentHelp,{ noticeId:12, question:'我报名成功了吗？', account:JSON.stringify([null,null]), personalStatus:true, registrationStatus:true })
  } finally { delete global.getApp }
})

test('旧指南迟到不播放新指南，重新读取不继承追问朗读状态', async () => {
  const guides = [], spoken = []
  const detail = page({
    getStorageSync() {},
    pageScrollTo() {},
    request(options) {
      const path = new URL(options.url).pathname
      if (path.endsWith('/guide')) { guides.push(options); return { abort() {} } }
      const data = path.endsWith('/clarifications') ? [] : { ...notice, rules:[] }
      options.success({ statusCode:200, data:{ success:true, data } })
      return { abort() {} }
    },
  })
  detail.playToken = (token, scope) => spoken.push({ token, scope })
  detail.followUp()
  detail.changeQuestion({ detail:{ value:'办理地点在哪里？' } })
  const old = detail.ask()
  assert.equal(guides.length,1)
  const latest = detail.loadGuide('time')
  assert.equal(guides.length,2)
  const reply = (index, token) => guides[index].success({ statusCode:200, data:{ success:true,
    data:{ ...notice, status:'matched', speech_token:token, materials:[], rows:[], buildings:[] } } })
  reply(1,'latest')
  await latest
  reply(0,'obsolete')
  await old
  assert.deepEqual(spoken,[])
  assert.equal(detail.data.guide.speech_token,'latest')
  detail.setData({ followupRead:true })
  const pending = detail.load()
  assert.equal(detail.data.followupRead,false)
  await pending
})

test('账号在提问后变化时，不把上一个账号的问题交给当前求助页', async () => {
  const app = { familyAccessToken:'first' }
  global.getApp = () => app
  const detail = page({ navigateTo() {}, request(options) {
    options.success({ statusCode:200, data:{ success:true, data:{ ...notice, status:'unanswered',
      personal_status:true, message:'这份通知无法核实您的个人报名结果。', speech_token:'fixture' } } })
    return { abort() {} }
  } })
  try {
    detail.changeQuestion({ detail:{ value:'我的报名成功了吗？' } })
    await detail.ask()
    app.familyAccessToken = 'second'
    detail.requestContact()
    assert.equal(app.pendingResidentHelp.question,'')
    assert.equal(app.pendingResidentHelp.personalStatus,false)
    assert.equal(app.pendingResidentHelp.account,JSON.stringify(['second',null]))
  } finally { delete global.getApp }
})

test('list click is a one-time request gated by period and content loading', async () => {
  const brief = { ...notice, status:'approved', speech_token:'brief', points:[] }
  const detail = page({})
  let releasePeriod, releaseBrief
  let played=0
  detail.get = async path => path === '' ? {...notice, rules:[], corrections:[]} : path === '/listening-period'
    ? new Promise(resolve => { releasePeriod=resolve }) : path === '/senior-brief' ? new Promise(resolve => {releaseBrief=resolve}) : []
  detail.loadTextFaq = () => {}
  detail.playNotice = () => {played++}
  const pending=detail.onLoad({id:'12',listen:'1'})
  await new Promise(resolve=>setImmediate(resolve))
  assert.equal(played,0)
  releaseBrief(brief)
  await new Promise(resolve=>setImmediate(resolve))
  assert.equal(played,0)
  releasePeriod({ended:false})
  await pending
  assert.equal(played,1)
  const reload=detail.load()
  await new Promise(resolve=>setImmediate(resolve))
  releasePeriod({ended:false}); releaseBrief(brief)
  await reload
  assert.equal(played,1)
})
test('长辈在材料答复中继续追问：一次点击开始录音，可信转写直接查询和朗读', async () => {
  const requests = [], removed = [], spoken = []
  let start, stop, onFrame, wavPath, started = 0, stopped = 0
  const speech = Int16Array.from({length:16000},(_,i)=>i%2 ? 3000 : -3000).buffer
  const voiceFrame = speech.slice(0,3072), silence = new ArrayBuffer(3072)
  const detail = page({
    getStorageSync: () => true,
    requirePrivacyAuthorize: ({success}) => success(),
    authorize: ({success}) => success(),
    env: { USER_DATA_PATH:'/test' },
    getFileSystemManager: () => ({unlink: ({filePath}) => removed.push(filePath),
      readFileSync: () => speech, writeFileSync: (path, data) => {wavPath=path; assert.equal(data.byteLength,32044)},
    }),
    getRecorderManager: () => ({
      onStart(cb) { start = cb }, onStop(cb) { stop = cb }, onError() {}, onFrameRecorded(cb){onFrame=cb},
      start(options) { started++; assert.equal(options.format,'PCM'); start() }, stop() { stopped++; stop({tempFilePath:'/followup.pcm'}) },
    }),
    uploadFile(options) {
      requests.push(options)
      options.success({statusCode:200,data:{success:true,data:{text:'那我的登记表丢了怎么办',auto_submit:true}}})
      return {abort(){}}
    },
    request(options) {
      requests.push(options)
      options.success({statusCode:200,data:{success:true,data:{...notice,answer:'请在现场登记台免费补领。',speech_token:'answer'}}})
      return {abort(){}}
    },
  })
  detail.playAnswer = () => spoken.push(detail.data.answer.answer)
  detail.setData({formCompleted:true,guideIntent:'materials',guide:{speech_token:'materials'}})
  detail.followUp()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(started,1)
  assert.equal(detail.data.voiceState,'recording')
  assert.equal(detail.data.voiceAutoEnd,false)
  for(let i=0;i<20;i++) onFrame({frameBuffer:silence})
  assert.equal(detail.data.voiceAutoEnd,true)
  assert.equal(requests.length,0)
  for(let i=0;i<6;i++) onFrame({frameBuffer:voiceFrame})
  for(let i=0;i<12;i++) onFrame({frameBuffer:silence})
  assert.equal(requests.length,0)
  onFrame({frameBuffer:silence})
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(stopped,1)
  assert.equal(requests.length,2)
  assert.equal(requests[1].data.question,'那我的登记表丢了怎么办')
  assert.equal(requests[1].data.version,3)
  assert.deepEqual(spoken,['请在现场登记台免费补领。'])
  assert.equal(requests[0].filePath,wavPath)
  assert.deepEqual(removed,['/followup.pcm',wavPath])
})

test('追问可信标志缺失或为假，或者涉及隐私或冲突楼栋，保留核对步骤', async () => {
  for (const result of [
    {text:'登记表可以补吗？'},
    {text:'登记表可以补吗？',auto_submit:false},
    {text:'我叫张三，登记表可以补吗？',auto_submit:true},
    {text:'3号楼还是4号楼能办理？',auto_submit:true},
  ]) {
    const scrolls = []
    const detail = page({
      pageScrollTo: ({selector}) => scrolls.push(selector),
      getFileSystemManager: () => ({unlink(){}}),
      uploadFile(options) {options.success({statusCode:200,data:{success:true,data:result}});return {abort(){}}},
      request(options) {if (!options.url.endsWith('/voice/prompt')) assert.fail('不应自动提交待核对的问题'); return {abort(){}}},
    })
    detail.setData({followupRead:true,questionsOpen:true})
    const job = detail.begin('voiceJob')
    job.followup = true
    job.account = require('../lib/help').helpAccount()
    let prompt
    detail.playPrompt = kind => {prompt = kind}
    await detail.transcribe(job,'/review.mp3')
    assert.equal(detail.data.fromVoice,true)
    assert.ok(detail.data.voiceMessage)
    assert.equal(detail.data.voiceState,'idle')
    assert.ok(detail.data.question)
    assert.deepEqual(scrolls, ['#voice-review'])
    assert.equal(detail.data.questionFocused, false)
    if (result.text.includes('4号楼')) assert.equal(prompt,'building')
  }
})
test('长辈追问先遵循首次同意，切换打字取消；标准版不启动录音', () => {
  let privacy = 0
  const detail = page({ getStorageSync: () => false, requirePrivacyAuthorize() { privacy++ } })
  detail.setData({formCompleted:true,guideIntent:'materials',guide:{speech_token:'material'}})
  detail.followUp()
  assert.equal(detail.data.showedConsent,true)
  assert.equal(privacy,0)
  detail.toggleTyping()
  assert.equal(detail.data.showedConsent,false)
  assert.equal(detail.data.typingOpen,true)
  detail.setData({standardMode:true,formCompleted:true})
  detail.followUp()
  assert.equal(detail.data.showedConsent,false)
  assert.equal(detail.data.questionFocused,true)
  assert.equal(privacy,0)
})

test('账号切换后的旧录音结果不得显示或自动提问', async () => {
  const app = {familyAccessToken:'resident-a'}
  global.getApp = () => app
  let upload
  const detail = page({
    getFileSystemManager: () => ({unlink(){}}),
    uploadFile(options) {upload = options; return {abort(){}}},
    request() {assert.fail('不应提交旧录音')},
  })
  try {
    const job = detail.begin('voiceJob')
    job.followup = true
    job.account = require('../lib/help').helpAccount()
    const pending = detail.transcribe(job,'/old-account.mp3')
    app.familyAccessToken = 'resident-b'
    upload.success({statusCode:200,data:{success:true,data:{text:'登记表丢了怎么办？',auto_submit:true}}})
    await pending
    assert.equal(detail.data.question,'')
    assert.equal(detail.data.voiceState,'idle')
    assert.match(detail.data.voiceMessage,/账号已变更/)
  } finally { delete global.getApp }
})


test('too-long recognition is rejected rather than truncated into an editable question', async () => {
  const detail = page({
    getFileSystemManager: () => ({unlink(){}}),
    uploadFile(options) {
      options.success({statusCode:200,data:{success:true,data:{text:'办理材料'.repeat(126),auto_submit:true}}})
      return {abort(){}}
    },
    request() {assert.fail('不得查询这段过长的识别结果')},
  })
  detail.setData({followupRead:true,questionsOpen:true})
  const job = detail.begin('voiceJob')
  job.followup = true
  job.account = require('../lib/help').helpAccount()
  await detail.transcribe(job,'/too-long.mp3')
  assert.equal(detail.data.question,'')
  assert.ok(detail.data.voiceMessage.includes('太长'))
  assert.equal(detail.data.voiceState,'idle')
})

test('retry recognized question clears incorrect words and retains follow-up versus first question mode', () => {
  const detail = page({getStorageSync: () => false})
  for (const followupRead of [true, false]) {
    detail.setData({question:'错的问题',fromVoice:true,voiceBuildings:['3号楼','4号楼'],followupRead,voiceState:'idle'})
    detail.pendingVoiceQuestion = '错的问题'
    detail.retryVoice()
    assert.equal(detail.pendingVoiceQuestion,null)
    assert.equal(detail.data.question,'')
    assert.equal(detail.data.followupRead,followupRead)
    assert.equal(detail.voiceAutoEndRequested,true)
    assert.equal(detail.data.fromVoice,false)
    assert.equal(detail.data.showedConsent,true)
  }
})
