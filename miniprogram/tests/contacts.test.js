const { test } = require('node:test')
const assert = require('node:assert/strict')

const result = (options, data, statusCode = 200) => {
  options.success({ statusCode, data: statusCode < 400 ? { success: true, data } : { success: false, message: data } })
  return { abort() {} }
}

test('微信未绑定时需主动创建，登录完成返回原流程，账号密码也可直接登录', async () => {
  const app = {}
  let page
  let back = 0
  const posted = []
  global.getApp = () => app
  global.getCurrentPages = () => [{}, {}]
  global.Page = options => {
    page = { ...options, data: structuredClone(options.data), setData(fields) { Object.assign(this.data, fields) } }
  }
  global.wx = {
    login(options) { options.success({ code: 'mock-wechat-code' }) },
    navigateBack() { back++ },
    request(options) {
      const path = new URL(options.url).pathname
      posted.push({ path, data: options.data })
      if (path === '/api/auth/wechat-login' && !options.data.create) return result(options, '未绑定', 404)
      return result(options, { access_token: 'resident-access', user: { username: 'test', role: 'user' } })
    },
  }
  try {
    require('../pages/account/index')
    page.onLoad({ back: '1' })
    await page.wechatLogin({ currentTarget: { dataset: {} } })
    assert.equal(app.familyAccessToken, undefined)
    assert.equal(page.data.unbound, true)
    assert.deepEqual(posted[0].data, { code: 'mock-wechat-code', create: false })
    await page.wechatLogin({ currentTarget: { dataset: { create: true } } })
    assert.equal(app.familyAccessToken, 'resident-access')
    assert.equal(back, 1)
    page.logout()
    await page.passwordLogin({ detail: { value: { username: 'resident', password: 'fixture password' } } })
    assert.equal(app.familyAccessToken, 'resident-access')
    assert.equal(posted[2].path, '/api/auth/login')
  } finally {
    delete global.wx
    delete global.Page
    delete global.getApp
    delete global.getCurrentPages
  }
})

test('推荐严格绑定到当前确认的长辈，网络重试复用请求编号', async () => {
  const app = { familyAccessToken: 'test-token', actingSeniorId: 987 }
  let page
  const sent = []
  global.getApp = () => app
  global.Page = options => {
    page = { ...options, data: structuredClone(options.data), setData(fields) { Object.assign(this.data, fields) } }
  }
  global.wx = {
    request(options) {
      let path = new URL(options.url).pathname
      if (path === '/api/me/resident') return result(options, {
        self: { userId: 1, senior: false }, family: [], sent: [],
        elders: [{ userId: 2, name: '王阿姨', building: '3号楼' }, { userId: 3, name: '林叔叔', building: '' }],
      })
      if (path === '/api/notices') return result(options, [{ id: 7, title: '办事通知' }])
      assert.equal(path, '/api/me/listening/recommend')
      assert.equal(options.header.Authorization, 'Bearer test-token')
      sent.push(options.data)
      return sent.length === 1 ? result(options, '请重试', 503) : result(options, {})
    },
  }
  try {
    require('../pages/contacts/index')
    page.onLoad({ noticeId: '7' })
    await page.load()
    assert.equal(page.data.elderIndex, 0)
    assert.equal(app.actingSeniorId, undefined)
    assert.equal(page.data.noticeIndex, 1)
    page.chooseElder({ detail: { value: '2' } })
    assert.equal(app.actingSeniorId, 3)
    await page.recommend()
    await page.recommend()
    assert.equal(sent[0].elder_id, 3)
    assert.equal(sent[0].notice_id, 7)
    assert.match(sent[0].request_id, /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/)
    assert.deepEqual(sent[1], sent[0])
    assert.match(page.data.message, /林叔叔/)
  } finally {
    delete global.wx
    delete global.Page
    delete global.getApp
  }
})
