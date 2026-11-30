const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const source = fs.readFileSync(path.join(__dirname, '../pages/home/index.wxml'), 'utf8')

test('首页无待听通知时仍有显眼且区分意图的听旧通知和问社区入口', async () => {
  let definition
  const api = require('../lib/api'), listening = require('../lib/listening')
  const request = api.request, queue = listening.getQueue
  global.Page = page => { definition = page }
  global.wx = { getStorageSync: () => '' }
  api.request = async () => [
    {id:3,version:1,title:'社区活动'},
    {id:6,version:2,title:'长者免费体检通知',audience:'长者',topic:'健康体检'},
  ]
  listening.getQueue = async () => []
  try {
    require('../pages/home/index')
    const page = {...definition,data:structuredClone(definition.data),setData(values){Object.assign(this.data,values)}}
    await page.load()
    assert.equal(page.data.featured, null)
    assert.equal(page.data.healthNotice, undefined)
    assert.match(source, /听以前的通知/)
    assert.match(source, /问社区/)
    assert.match(source, /url="\/pages\/notices\/index\?senior=1">听以前的通知/)
    assert.match(source, /url="\/pages\/community\/index">问社区<\/navigator>/)
    assert.match(source, /wx:if="\{\{featured \|\| error\}\}" class="resident-link archive-link"/)
    assert.doesNotMatch(source, /healthNotice/)
  } finally {
    api.request = request; listening.getQueue = queue
    delete global.Page; delete global.wx
  }
})

test('简版默认折叠，仍能展开全部文字、依据和账户操作', () => {
  assert.match(source, /bindtap="toggleReading"/)
  assert.match(source, /wx:if="\{\{readingOpen\}\}"/)
  assert.match(source, /bindtap="togglePreviewSources"/)
  assert.match(source, /\/pages\/account\/index\?back=1/)
  assert.match(source, /找其他通知/)
  assert.match(source, /通知已有更正/)
})

test('当前通知始终先显示收听按钮，再显示可直接进入提问的按钮', () => {
  const [, actions] = source.match(/<view class="senior-primary">([\s\S]+?)<\/view>/)
  assert.match(actions, /<button class="big-action voice-action" bindtap="listen">[^<]*'停止播放' : '听通知'/)
  assert.match(actions, /<\/button>\s*<navigator class="ask-action big-action" url="\/pages\/detail\/index\?id=\{\{featured.id\}\}&ask=1">问社区<\/navigator>/)
  assert.doesNotMatch(actions, /nextNotice/)
  assert.match(source, /<view class="small-actions">\s*<button[^>]*bindtap="nextNotice"/)
})
