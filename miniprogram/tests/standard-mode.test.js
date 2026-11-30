const assert = require('node:assert/strict')
const { test } = require('node:test')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
let definition
global.Page = page => { definition = page }
require('../pages/notices/index')
const list = definition
require('../pages/detail/index')
const detail = definition
const read = path => readFileSync(join(__dirname, '..', path), 'utf8')
test('标准首页标题直接进入所选公告原文，家庭关注与全部公告可切换', () => {
  const template = read('pages/notices/index.wxml')
  assert.match(template, /家庭关注/)
  assert.match(template, /全部通知/)
  assert.match(template, /standard=1/)
  assert.doesNotMatch(template, /item\.summary|听通知/)
  assert.match(template, /item\.issuer/)
  assert.match(template, /item\.version/)
})
test('标准详情自动展开原文而不发起适老简版请求', async () => {
  global.wx = { getStorageSync() { return null } }
  const page = {...detail, data: {...detail.data}, setData(data, done){ this.data = {...this.data, ...data}; done?.() }}
  const calls = []
  page.get = async (path) => {
    if (path === '') return {id:12, version:3, sources_signature:'scope', paragraphs:[{number:1,text:'原文'}],rules:[],corrections:[]}
    throw Error(path)
  }
  for (const method of ['loadPeriod','loadTextFaq','loadClarifications','loadBrief','loadGuide']) page[method] = async () => calls.push(method)
  await page.onLoad({id:'12',standard:'1'})
  assert.equal(page.data.standardMode,true)
  assert.equal(page.data.sourceOpen,true)
  assert.ok(!calls.includes('loadBrief'))
  assert.ok(calls.includes('loadClarifications'))
})
test('家庭关注保留匹配公告及其更正，不混入不匹配公告', () => {
  global.wx = {getStorageSync() { return '' }, setStorageSync() {}}
  const page = {...list, data: {...list.data, tab:'matched', preferences:{seniorHealth:true}}, setData(values){this.data={...this.data,...values}}}
  page.rows = [{id:1, audience:'长者', topic:'健康体检'}, {id:2, parent_notice_id:1}, {id:3, audience:'全部', topic:'其他'}]
  page.renderRows()
  assert.deepEqual([...page.data.featured,...page.data.other].map(row=>row.id).sort(), [1,2])
  page.changeTab({currentTarget:{dataset:{tab:'all'}}})
  assert.deepEqual([...page.data.featured,...page.data.other].map(row=>row.id).sort(), [1,2,3])
})
test('标准详情跨公告引文继续采用标准模式，长辈旧链接不变', () => {
  const urls=[]
  global.wx = {navigateTo({url}){urls.push(url)}}
  const page = {...detail, data:{notice:{id:12}, standardMode:true}}
  const event = {currentTarget:{dataset:{id:13,version:2,paragraph:1}}}
  page.openCitation(event)
  page.data.standardMode=false
  page.openCitation(event)
  assert.deepEqual(urls, ['/pages/detail/index?id=13&version=2&paragraph=1&standard=1','/pages/detail/index?id=13&version=2&paragraph=1'])
})
test('标准版按日期排序而长辈列表保留办理事项优先', () => {
  global.wx = {getStorageSync() { return '' }}
  const rows = [
    {id:1, title:'旧办理事项', category:'便民服务', published_at:'2026-11-01'},
    {id:2, title:'新通知', category:'公告', published_at:'2026-11-03'},
    {id:3, title:'较新通知', category:'公告', published_at:'2026-11-02'}
  ]
  const page = {...list, rows, data:{...list.data},setData(values){this.data={...this.data,...values}}}
  page.renderRows()
  assert.deepEqual([...page.data.featured,...page.data.other].map(row=>row.id),[2,3,1])
  page.data.seniorList=true
  page.renderRows()
  assert.deepEqual([...page.data.featured,...page.data.other].map(row=>row.id),[1,2,3])
})
test('标准列表首屏有公告导航、账户入口在列表后且不显示缺失的发布方', () => {
  const template = read('pages/notices/index.wxml')
  assert.ok(template.indexOf('家庭关注') < template.indexOf('wx:for="{{other}}"'))
  assert.ok(template.indexOf('家庭转告记录') > template.indexOf('wx:for="{{other}}"'))
  assert.doesNotMatch(template, /发布单位未注明|查阅公告原文、办理更正与社区回复/)
})
