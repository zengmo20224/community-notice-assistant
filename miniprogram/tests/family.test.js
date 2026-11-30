const { test } = require('node:test')
const assert = require('node:assert/strict')

test('家庭关注使用选择的事项和楼栋，并随当前版本确认转告', async () => {
  const app = {}
  const calls = []
  const entry = { noticeId: 7, building: '3号楼', revision: 'current-revision', status: 'pending',
    current: { rows: [] }, upcoming: [], serviceStatuses: [] }
  const path = '/api/me/family-follows'
  let saved = null
  let page
  global.getApp = () => app
  global.Page = config => {
    page = {
      ...config,
      data: structuredClone(config.data),
      setData(changes) { Object.assign(this.data, changes) },
    }
  }
  global.wx = {
    request(options) {
      const pathName = new URL(options.url).pathname
      calls.push({ path: pathName, method: options.method, auth: options.header?.Authorization, data: options.data })
      let data
      if (pathName === '/api/auth/login') data = { access_token: 'mock-signed-token' }
      if (pathName === '/api/notices') data = [{ id: 7, title: '资格复核' }]
      if (pathName === '/api/notices/7') data = { change_snapshot: { sources: [{ fields: [{ building: '3号楼' }] }] } }
      if (pathName === '/api/notices/7/service-status') data = { buildings: [] }
      if (pathName === path && options.method === 'POST') data = saved = entry
      if (pathName === path && options.method === 'GET') data = saved ? [saved] : []
      if (pathName === path + '/relay') data = { ...entry, status: 'relayed' }
      assert.notEqual(data, undefined)
      queueMicrotask(() => options.success({ statusCode: 200, data: { success: true, data } }))
      return { abort() {} }
    },
  }
  try {
    require('../pages/family/index')
    page.onLoad({ id: '7' })
    await page.login({ detail: { value: { username: 'resident', password: 'a local test password' } } })
    assert.equal(page.data.signedIn, true)
    assert.equal(page.data.noticeIndex, 1)
    assert.deepEqual(page.data.buildings, ['选择楼栋', '3号楼'])
    page.changeBuilding({ detail: { value: '1' } })
    await page.follow()
    assert.equal(page.data.entries[0].label, '待转告')
    await page.relay({ currentTarget: { dataset: { index: 0 } } })
    assert.equal(page.data.entries[0].label, '已转告')
    assert.deepEqual(calls.find(call => call.path === path + '/relay'), {
      path: path + '/relay', method: 'POST', auth: 'Bearer mock-signed-token',
      data: { noticeId: 7, building: '3号楼', revision: 'current-revision' },
    })
    assert.ok(calls.filter(call => call.path.startsWith(path)).every(call => call.auth === 'Bearer mock-signed-token'))
  } finally {
    delete global.wx
    delete global.Page
    delete global.getApp
  }
})
