const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const { test } = require('node:test')
const template = readFileSync(join(__dirname, '../pages/detail/index.wxml'), 'utf8')

test('长辈听答复时隐藏上一轮输入，可展开文字，语音失败后自动显示文字', () => {
  assert.match(template, /questionsOpen && \(standardMode \|\| !answerFocus\)/)
  assert.match(template, /answerTextOpen \|\| !answer\.speech_token/)
  assert.equal((template.match(/bindtap="toggleAnswerText"/g) || []).length, 1)
  assert.match(template, /standardMode \|\| answerSourcesOpen/)
  assert.match(template, /核对通知原文/)
  let page
  global.Page = value => { page = value }
  require('../pages/detail/index')
  const instance = {data:{}, setData(patch){Object.assign(this.data, patch)}}
  page.toggleAnswerText.call(instance)
  assert.equal(instance.data.answerTextOpen, true)
  const ask = {data:{standardMode:false}, setData(patch){Object.assign(this.data, patch)}, cancelHelp(){}, stopAnswer(){}, cancel(){}}
  page.openQuestions.call(ask)
  assert.equal(ask.startOnQuestions, true)
})

