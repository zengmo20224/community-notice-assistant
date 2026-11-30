const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const markup = readFileSync(join(__dirname, '../pages/detail/index.wxml'), 'utf8')
let definition
global.Page = value => { definition = value }
require('../pages/detail/index')
function instance(overrides = {}) {
  const scroll = []
  global.wx = { pageScrollTo: ({ selector }) => scroll.push(selector) }
  return { ...definition, visible: true, scroll, data: { ...definition.data, ...overrides },
    setData(values, done) { this.data = { ...this.data, ...values }; done?.() } }
}
test('听通知与问这件事可双向切换，提问入口不会保留展开原文', () => {
  const page = instance({ sourceOpen: true, notice: { id: 1 } })
  page.openQuestions()
  assert.equal(page.data.askEntry, true)
  assert.equal(page.data.sourceOpen, false)
  assert.equal(page.data.questionsOpen, true)
  page.returnToNotice()
  assert.equal(page.data.askEntry, false)
  assert.equal(page.data.questionsOpen, false)
  assert.equal(page.data.sourceOpen, false)
  assert.equal(page.scroll.at(-1), '#announcement')
})
test('长辈详情的下级入口与网页一致：完整安排、找人帮忙、答复原文', () => {
  assert.match(markup, /查看完整办理安排/)
  assert.match(markup, /bindtap="returnToNotice">听通知/)
  assert.match(markup, /核对通知原文/)
  assert.match(markup, /class="senior-detail-toolbar"/)
})
test('回到听通知取消正在查询的答复，不能出现迟到答复', () => {
  const page = instance({ notice: { id: 1 }, askEntry:true, questionsOpen:true, answer: {answer:'旧答复'}, asking:true })
  let aborted = 0
  page.questionJob = { abort() { aborted++ } }
  page.followup = { token: 'old' }
  page.returnToNotice()
  assert.equal(aborted, 1)
  assert.equal(page.questionJob, null)
  assert.equal(page.data.answer, null)
  assert.equal(page.data.asking, false)
  assert.equal(page.followup, null)
})
test('完整办理安排为标准原文下的已核实资料且受状态限制', () => {
  assert.match(markup, /id=\"arrangements\" class=\"rule standard-arrangements\"/)
  assert.match(markup, /standard=1&arrangements=1/)
  assert.match(markup, /guideView\.points/)
  assert.match(markup, /!guideView\.restricted && guideView\.buildings\.length/)
})
test('窄屏长辈详情的二级按钮与网页一致，纵向通栏且大字易按', () => {
  const styles = readFileSync(join(__dirname, '../pages/detail/index.wxss'), 'utf8')
  assert.match(styles, /\.senior-detail \.detail-secondary-actions button\s*\{[^}]*min-height:\s*56px;[^}]*font-size:\s*22px;/)
  assert.match(styles, /@media\s*\(max-width:\s*576px\)\s*\{\s*\.senior-detail \.detail-secondary-actions\s*\{[^}]*grid-template-columns:\s*1fr;/)
  assert.match(styles, /\.senior-detail \.senior-primary\s*\{[^}]*min-height:\s*84px;[^}]*font-size:\s*27px;/)
  assert.match(markup, /class="text-action notice-text-toggle" bindtap="toggleNoticeText"/)
})
