const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const source = path => readFileSync(join(__dirname, '..', path), 'utf8')
test('居民首页、列表和通知详情的微信原生标题栏与纸色内容连续', () => {
  for (const [screen, background] of [['home', '#FAF8F2'], ['notices', '#F7F8F5'], ['detail', '#FAF8F2']]) {
    const config=JSON.parse(source('pages/'+screen+'/index.json'))
    assert.equal(config.navigationBarBackgroundColor, background)
    assert.equal(config.navigationBarTextStyle,'black')
  }
  const { setReadingPalette } = require('../lib/reading-palette')
  const calls = []
  const backgrounds = []
  const native = {
    setNavigationBarColor: options => calls.push(options),
    setBackgroundColor: options => backgrounds.push(options),
  }
  setReadingPalette(native, false)
  setReadingPalette(native, true)
  assert.deepEqual(calls, [
    { foregroundColor: '#000000', backgroundColor: '#F7F8F5' },
    { foregroundColor: '#000000', backgroundColor: '#FAF8F2' },
  ])
  assert.deepEqual(backgrounds, ['#F7F8F5', '#FAF8F2'].map(backgroundColor => ({
    backgroundColor, backgroundColorTop: backgroundColor, backgroundColorBottom: backgroundColor,
  })))
})
test('微信公告采用网页的公告标题、搜索、下划线分类和日期层级', () => {
  const template = source('pages/notices/index.wxml')
  assert.match(template, /搜索社区通知/)
  assert.match(template, /notice-date/)
  assert.match(template, /bulletin-tab-active/)
  assert.match(template, /notice-card-title/)
  assert.match(template, /未读/)
})
test('长辈首页采用与网页相同的暖色卡面和当前通知标识', () => {
  const shared = source('app.wxss')
  for (const [role, color] of Object.entries({
    paper: '#F7F8F5', 'senior-paper': '#FAF8F2', surface: '#FFFFFF',
    ink: '#203344', primary: '#205F78', 'warning-bg': '#FFF1D6',
    warning: '#754514', danger: '#963F32',
  })) {
    assert.ok(shared.includes(`--${role}: ${color};`), role)
  }
  assert.match(source('pages/home/index.wxss'), /\.senior-home\s*\{[^}]*background:\s*var\(--senior-paper\)/)
  assert.match(source('pages/home/index.wxss'), /\.voice-action\s*\{[^}]*background:\s*var\(--primary\)/)
  assert.match(shared, /\.error\s*\{[^}]*color:\s*var\(--danger\)/)
  assert.match(source('pages/home/index.wxml'), /当前通知/)
})
test('标准公告筛选可叠加未读与搜索，读过的更正和新版本分别识别', () => {
  const { rememberNoticeRead } = require('../lib/bulletin-read')
  const storage = new Map()
  global.wx = {getStorageSync:key=>storage.get(key), setStorageSync:(key,value)=>storage.set(key,value)}
  let definition
  global.Page = value=>{ definition=value }
  require('../pages/notices/index')
  const rows = [
    {id:1, version:1,title:'电梯维修通知'},
    {id:2, version:1,title:'电梯维修更正',parent_notice_id:1},
    {id:3, version:2,title:'健康体检通知'}
  ]
  rememberNoticeRead(wx,rows[1])
  rememberNoticeRead(wx,{id:3,version:1})
  const page = {...definition,rows,data:{...definition.data},setData(values){this.data={...this.data,...values}}}
  page.renderRows()
  assert.equal(page.data.other.find(item=>item.id===2).unread,false)
  assert.equal(page.data.other.find(item=>item.id===3).unread,true)
  page.changeSearch({detail:{value:'电梯'}})
  assert.deepEqual(page.data.other.map(row=>row.id),[2,1])
  page.changeUnread({detail:{value:['unread']}})
  assert.deepEqual(page.data.other.map(row=>row.id),[1])
  page.changeSearch({detail:{value:''}})
  assert.deepEqual(page.data.other.map(row=>row.id),[3,1])
  delete global.Page
  delete global.wx
})
test('长辈首页仅在还有未听事项时显示下一条', async () => {
  const api=require('../lib/api'), listening=require('../lib/listening')
  const originalRequest=api.request, originalQueue=listening.getQueue
  global.wx={getStorageSync(){return ''}}
  let definition
  global.Page=value=>{definition=value}
  const notice={id:1,version:1,title:'通知'}
  let queue = [{item_id:'one', notice_id:1,version:1,speech_mode:'normal'}]
  api.request=async path=>path==='/api/notices' ? [notice,{id:2,version:1,title:'另一条'}] : {version:1}
  listening.getQueue=async()=>queue
  try {
    require('../pages/home/index')
    const page={...definition,data:{...definition.data},setData(values){this.data={...this.data,...values}},previewBrief(){}}
    await page.load()
    assert.equal(page.data.hasNext,false)
    queue=[...queue,{item_id:'two',notice_id:2,version:1,speech_mode:'normal'}]
    await page.load()
    assert.equal(page.data.hasNext,true)
    await page.nextNotice()
    assert.equal(page.data.featured.id,2)
    assert.equal(page.data.hasNext,false)
  } finally {
    api.request=originalRequest
    listening.getQueue=originalQueue
    delete global.wx
    delete global.Page
  }
})
test('首次进入更新版办理安排不误提示上次播报纠错，两端问社区入口一致', () => {
  const mini = source('pages/home/index.wxml')
  const web = source('../law_front/src/community/SeniorHome.vue')
  for (const template of [mini,web]) {
    assert.match(template, /speech_mode === 'current_arrangement' \? '当前办理安排'/)
    assert.match(template, /speech_mode === 'changes' \? '这条通知有更新'/)
    assert.match(template, /speech_mode === 'brief_recall' \? '上次播报纠错'/)
    assert.match(template,/问社区/)
  }
})
