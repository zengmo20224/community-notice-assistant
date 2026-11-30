const assert = require('node:assert/strict')
const { test } = require('node:test')

let definition
global.Page = page => { definition = page }
require('../pages/questions/index')

test('我的问答记录按本人账户加载，打开时仅携带记录编号，换号后丢弃旧响应', async () => {
  const pending = [], navigations = []
  let token = 'first'
  global.getApp = () => ({ familyAccessToken: token })
  global.wx = {
    request(options) { pending.push(options); return { abort() {} } },
    navigateTo({ url }) { navigations.push(url) },
  }
  const page = {
    ...definition, data: { ...definition.data },
    setData(values) { this.data = { ...this.data, ...values } },
  }
  const firstLoad = page.onShow()
  assert.equal(pending[0].header.Authorization, 'Bearer first')
  page.onHide()
  token = 'second'
  const secondLoad = page.onShow()
  assert.equal(pending[1].header.Authorization, 'Bearer second')
  const row = { id: 91, notice_id: 6, clarification_status: 'withdrawn', clarification: { answer: '原正式答复' } }
  const respond = (index, rows) => pending[index].success({ statusCode: 200, data: { success: true, data: rows } })
  const current = { ...row, id: 92, answer: '您女儿符合条件就能代领。', clarification_status: 'active',
    clarification: { answer: '符合条件才能代领' } }
  respond(1, [row, current, { ...current, id: 93, answer: current.clarification.answer }])
  await secondLoad
  respond(0, [{ ...row, id: 90 }])
  await firstLoad
  assert.equal(page.data.rows[0].id, 91)
  assert.match(page.data.rows[0].statusText, /已撤回/)
  page.openRecord({ currentTarget: { dataset: { index: 0 } } })
  assert.match(page.data.rows[1].statusText, /仍有效/)
  assert.equal(page.data.rows[1].separateAnswer, current.answer)
  assert.equal(page.data.rows[2].separateAnswer, '')
  page.openRecord({ currentTarget: { dataset: { index: 1 } } })
  assert.deepEqual(navigations, [
    '/pages/detail/index?id=6&questionRecord=91',
    '/pages/detail/index?id=6&questionRecord=92',
  ])
  page.onHide()
  assert.deepEqual(page.data.rows, [])
})
