const assert = require('node:assert/strict')
const test = require('node:test')

test('求助草稿只用于原公告且须主动勾选才会发送', async () => {
  const app = { familyAccessToken: 'test-token', pendingResidentHelp: { noticeId: 6, question: '请问办理地点？', account: JSON.stringify(['test-token', null]) } }
  const calls = []
  let examAvailable = true
  global.getApp = () => app
  global.wx = {
    request(options) {
      calls.push(options)
      const data = options.method === 'GET'
        ? { title: '办事公告', family: { id: 42, name: '主要家属' }, callbackAvailable: true, examRegistrationAvailable: examAvailable, noticeRuleAvailable: true }
        : { id: options.data.id }
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
  }
  let definition
  global.Page = value => { definition = value }
  require('../pages/help/help')
  function page() {
    return { ...definition, data: { ...definition.data }, setData(changes) { Object.assign(this.data, changes) } }
  }

  const wrong = page()
  wrong.onLoad({ noticeId: '5' })
  assert.equal(wrong.data.question, '')
  assert.ok(app.pendingResidentHelp)

  const right = page()
  right.onLoad({ noticeId: '6' })
  assert.equal(right.data.question, '请问办理地点？')
  assert.equal(right.data.included, false)
  assert.equal(app.pendingResidentHelp, undefined)
  right.active = true
  await right.load()
  right.choose({ currentTarget: { dataset: { target: 'family' } } })
  await right.send()
  const family = calls.at(-1)
  assert.equal(family.header.Authorization, 'Bearer test-token')
  assert.equal(family.data.recipient, 'family')
  assert.equal(family.data.familyId, 42)
  assert.equal(family.data.question, '')
  assert.equal(right.data.familySent, true)
  assert.equal(calls.filter(call => call.method === 'POST').length, 1)

  right.choose({ currentTarget: { dataset: { target: 'staff' } } })
  right.include({ detail: { value: ['question'] } })
  right.consent({ detail: { value: ['callback'] } })
  await right.send()
  const staff = calls.at(-1)
  assert.equal(staff.data.recipient, 'staff')
  assert.equal(staff.data.question, '请问办理地点？')
  assert.equal(staff.data.callback, true)
  assert.equal(staff.data.familyId, undefined)
  assert.equal(calls.filter(call => call.method === 'POST').length, 2)

  const exam = page()
  exam.onLoad({ noticeId: '6' })
  exam.active = true
  await exam.load()
  exam.choose({ currentTarget: { dataset: { target: 'exam_registration' } } })
  await exam.send()
  assert.equal(calls.at(-1).data.purpose, 'exam_registration')
  assert.equal(calls.at(-1).data.recipient, 'staff')
  assert.equal(calls.at(-1).data.callback, false)

  // A personal-status draft has only family or community directions, and
  // registration uses the private exam purpose rather than generic rules.
  app.pendingResidentHelp = { noticeId: 6, question: '我报名成功了吗？', account: JSON.stringify(['test-token', null]),
    personalStatus: true, registrationStatus: true }
  const personal = page()
  personal.onLoad({ noticeId: '6' })
  assert.equal(personal.data.personalStatus, true)
  personal.active = true
  await personal.load()
  assert.equal(personal.data.communityTarget, 'exam_registration')
  personal.choose({ currentTarget: { dataset: { target: 'notice_rule' } } })
  assert.equal(personal.data.recipient, '')
  personal.choose({ currentTarget: { dataset: { target: 'staff' } } })
  assert.equal(personal.data.recipient, '')
  personal.choose({ currentTarget: { dataset: { target: 'exam_registration' } } })
  await personal.send()
  assert.equal(calls.at(-1).data.purpose, 'exam_registration')

  examAvailable = false
  app.pendingResidentHelp = { noticeId: 6, question: '我报名成功了吗？', account: JSON.stringify(['test-token', null]),
    personalStatus: true, registrationStatus: true }
  const ordinaryCommunity = page()
  ordinaryCommunity.onLoad({ noticeId: '6' })
  ordinaryCommunity.active = true
  await ordinaryCommunity.load()
  assert.equal(ordinaryCommunity.data.communityTarget, 'staff')
  ordinaryCommunity.choose({ currentTarget: { dataset: { target: 'staff' } } })
  ordinaryCommunity.include({ detail: { value: ['question'] } })
  await ordinaryCommunity.send()
  assert.equal(calls.at(-1).data.recipient, 'staff')
  assert.equal(calls.at(-1).data.purpose, undefined)
  assert.equal(calls.at(-1).data.question, '我报名成功了吗？')
  examAvailable = true

  app.pendingResidentHelp = { noticeId: 6, question: '前任账号的问题', account: JSON.stringify(['other-token', null]),
    personalStatus: true, registrationStatus: true }
  const switched = page()
  switched.onLoad({ noticeId: '6' })
  assert.equal(switched.data.question, '')
  assert.equal(switched.data.recipient, '')
  assert.equal(switched.data.personalStatus, false)
  assert.equal(app.pendingResidentHelp, undefined)

  delete app.familyAccessToken
  app.pendingResidentHelp = { noticeId: 6, question: '游客的报名问题', account: JSON.stringify([null, null]),
    personalStatus: true, registrationStatus: true }
  const guest = page()
  guest.onLoad({ noticeId: '6' })
  guest.onShow()
  app.familyAccessToken = 'test-token'
  guest.onShow()
  assert.equal(guest.data.question, '')
  assert.equal(guest.data.personalStatus, false)
  assert.equal(guest.data.registrationStatus, false)
  assert.equal(guest.data.communityTarget, 'staff')
  assert.equal(guest.data.recipient, '')

  app.pendingResidentHelp = { noticeId: 6, question: '家属能不能代领登记表？', recipient: 'notice_rule', account: JSON.stringify(['test-token', null]) }
  const rule = page()
  rule.onLoad({ noticeId: '6' })
  rule.active = true
  await rule.load()
  assert.equal(rule.data.recipient, 'notice_rule')
  const before = calls.length
  await rule.send()
  assert.equal(calls.length, before)
  rule.confirmRule({ detail: { value: ['rule'] } })
  rule.consent({ detail: { value: ['callback'] } })
  await rule.send()
  assert.deepEqual({ ...calls.at(-1).data, id: undefined }, {
    id: undefined, question: '家属能不能代领登记表？', recipient: 'staff', purpose: 'notice_rule', callback: false,
  })
})

test('家属求助记录可以显式进入社区求助，原问题留在内存', () => {
  const app = { familyAccessToken: 'test-token' }
  let destination
  global.getApp = () => app
  global.wx = { navigateTo({ url }) { destination = url } }
  let definition
  global.Page = value => { definition = value }
  require('../pages/inbox/inbox')
  definition.seekStaff.call({ visibleToken: 'test-token', data: { entries: [{
    id: 'family', recipient: 'family', direction: 'sent', notice_id: 6, question: '看一下办理地点。',
  }] } }, { currentTarget: { dataset: { id: 'family' } } })
  assert.equal(destination, '/pages/help/help?noticeId=6')
  assert.deepEqual(app.pendingResidentHelp, { noticeId: 6, question: '看一下办理地点。', recipient: 'staff', account: JSON.stringify(['test-token', null]) })
})

test('长辈首页只提示本人新的社区回复，打开收件箱不会播放', async () => {
  const calls = []
  let examAvailable = true
  global.getApp = () => ({ familyAccessToken: 'test-token' })
  global.wx = {
    request(options) {
      calls.push(options)
      const data = options.url.endsWith('/unread-staff') ? { count: 1 } : [
        { id: 'private', recipient: 'staff', direction: 'sent', reply: '您的登记已确认。' },
        { id: 'old', recipient: 'staff', direction: 'sent', reply: '已读', read_at: 'now' },
        { id: 'family', recipient: 'family', direction: 'received' },
      ]
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
  }
  let definition
  global.Page = value => { definition = value }
  require('../pages/home/index')
  const home = { ...definition, data: { ...definition.data }, setData(changes) { Object.assign(this.data, changes) } }
  await home.refreshReplies()
  assert.equal(home.data.unreadReplies, 1)
  assert.match(calls[0].url, /\/api\/me\/help\/unread-staff$/)
  assert.doesNotMatch(JSON.stringify(home.data), /登记已确认/)

  delete require.cache[require.resolve('../pages/inbox/inbox')]
  require('../pages/inbox/inbox')
  const inbox = { ...definition, data: { ...definition.data }, setData(changes) { Object.assign(this.data, changes) } }
  inbox.active = true
  await inbox.load()
  assert.equal(inbox.data.entries[0].reply, '您的登记已确认。')
  assert.equal(inbox.data.entries[0].unread, true)
  assert.ok(calls.every(call => call.method === 'GET'))
})

test('同设备换号时旧收件箱请求无法覆盖家属账号', async () => {
  const app = { familyAccessToken: 'elder' }
  global.getApp = () => app
  global.wx = { request(options) { calls.push(options); return { abort() {} } } }
  const calls = []
  let examAvailable = true
  let definition
  global.Page = value => { definition = value }
  delete require.cache[require.resolve('../pages/inbox/inbox')]
  require('../pages/inbox/inbox')
  const inbox = { ...definition, data: { ...definition.data }, setData(changes) { Object.assign(this.data, changes) } }
  inbox.onShow()
  inbox.onHide()
  app.familyAccessToken = 'family'
  inbox.onShow()
  assert.equal(calls.length, 2)
  const resolve = (index, data) => calls[index].success({ statusCode: 200, data: { success: true, data } })
  resolve(0, [{ id: 'private', recipient: 'staff', direction: 'sent', reply: '您的登记已确认。' }])
  await new Promise(setImmediate)
  assert.equal(inbox.data.busy, true)
  assert.deepEqual(inbox.data.entries, [])
  resolve(1, [{ id: 'family', recipient: 'family', direction: 'received', reply: '不能显示' }])
  await new Promise(setImmediate)
  assert.equal(inbox.data.entries[0].id, 'family')
  assert.equal(inbox.data.entries[0].reply, '')
  inbox.onHide()
  assert.deepEqual(inbox.data.entries, [])
})

test('本人主动点听且完整播放后才发送收听回执，换号后的结束回调无效', async () => {
  const app = { familyAccessToken: 'elder' }
  const entry = { id: 'exam', recipient: 'staff', direction: 'sent', purpose: 'exam_registration', reply: '已查到报名记录。' }
  const calls = []
  let examAvailable = true
  let audio
  global.getApp = () => app
  global.wx = {
    request(options) {
      const path = new URL(options.url).pathname
      calls.push(path)
      const data = path.endsWith('/speech') ? { audio_base64: 'mp3', next_part: null }
        : path.endsWith('/heard') ? {} : [entry]
      options.success({ statusCode: 200, data: { success: true, data } })
      return { abort() {} }
    },
    base64ToArrayBuffer() { return new ArrayBuffer(1) },
    createWebAudioContext() {
      return {
        state: 'running', destination: {},
        decodeAudioData(_, resolve) { resolve({}) },
        createBufferSource() {
          audio = { connect() {}, start() {}, stop() {}, disconnect() {} }
          return audio
        },
        async close() {},
      }
    },
  }
  let definition
  global.Page = value => { definition = value }
  delete require.cache[require.resolve('../pages/inbox/inbox')]
  require('../pages/inbox/inbox')
  const inbox = { ...definition, active: true, data: { ...definition.data }, setData(changes) { Object.assign(this.data, changes) } }
  const event = { currentTarget: { dataset: { id: 'exam' } } }
  await inbox.load()
  assert.deepEqual(calls, ['/api/me/help'])
  inbox.play(event)
  await new Promise(setImmediate)
  assert.deepEqual(calls, ['/api/me/help', '/api/me/help/exam/speech'])
  audio.onended()
  await new Promise(setImmediate)
  assert.equal(calls.filter(path => path.endsWith('/heard')).length, 1)

  inbox.play(event)
  await new Promise(setImmediate)
  const lateEnd = audio.onended
  inbox.onHide()
  app.familyAccessToken = 'family'
  lateEnd()
  assert.equal(calls.filter(path => path.endsWith('/heard')).length, 1)
  assert.equal(inbox.data.playing, '')
})
