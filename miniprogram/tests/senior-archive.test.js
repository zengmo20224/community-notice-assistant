const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const { test } = require('node:test')

test('长辈找通知时整行可点播，已更正事项单独打开更正，不显示发文元数据', () => {
  const template = readFileSync(join(__dirname, '../pages/notices/index.wxml'), 'utf8')
  const senior = template.match(/<navigator wx:if="{{seniorList}}"[\s\S]*?<\/navigator>/)?.[0]
  assert.ok(senior)
  assert.match(senior, /&listen=1/)
  assert.match(senior, /&correction=/)
  assert.match(senior, /item\.title/)
  assert.match(senior, /aria-label=/)
  assert.doesNotMatch(senior, /item\.(issuer|date|category|summary)/)
})

test('从问社区选旧通知时，保留提问意图，标题与进入的页面一致', () => {
  const template = readFileSync(join(__dirname, '../pages/notices/index.wxml'), 'utf8')
  let definition
  global.Page = value => { definition = value }
  const backgrounds = []
  global.wx = { setNavigationBarColor: ({ backgroundColor }) => backgrounds.push(backgroundColor) }
  try {
    require('../pages/notices/index')
    const page = { setData(values) { Object.assign(this, values) }, load() {} }
    definition.onLoad.call(page, { senior: '1', ask: '1' })
    assert.equal(page.askList, true)
    definition.onLoad.call(page, {})
    assert.deepEqual(backgrounds, ['#FAF8F2', '#F7F8F5'])
  } finally {
    delete global.Page
    delete global.wx
  }
  assert.match(template, /想问哪一条/)
  assert.match(template, /askList[^}]*'&ask=1'/)
})
