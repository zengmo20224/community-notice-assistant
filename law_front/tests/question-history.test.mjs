import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { parse } from '@vue/compiler-sfc'
import { clarificationLocation } from '../src/community/clarificationState.mjs'

test('a recorded supplement links to the exact notice version and clarification', () => {
  assert.deepEqual(clarificationLocation({ id: 31, notice_id: 9, version: 4 }), {
    name: 'NoticeDetail', params: { id: 9 }, query: { version: 4, clarification: 31 },
  })
})

test('question history displays the original supplement separately from announcement background', () => {
  const source = readFileSync(new URL('../src/community/QuestionHistory.vue', import.meta.url), 'utf8')
  const { descriptor } = parse(source)
  const markup = descriptor.template.content
  assert.match(markup, /正式补充说明原文/)
  assert.match(markup, /item\.clarification\.answer/)
  assert.match(markup, /clarificationLocation\(item\.clarification\)/)
  assert.match(markup, /原通知背景/)
  assert.match(markup, /item\.background_citations/)
  assert.match(markup, /v-else[^>]*>[\s\S]*?当时的答复[\s\S]*?<details v-for="ref in item\.citations"/)
})
test('only a server-confirmed withdrawal receives a withdrawal label', async () => {
  const { clarificationHistoryStatus, publicClarificationError } = await import('../src/community/clarificationState.mjs')
  assert.match(clarificationHistoryStatus('withdrawn'), /已撤回/)
  assert.match(clarificationHistoryStatus('active'), /仍有效/)
  assert.match(clarificationHistoryStatus('unavailable'), /当前无法核实/)
  assert.match(clarificationHistoryStatus(), /当前无法核实/)
  assert.doesNotMatch(publicClarificationError(404), /已撤回|已撤下/)
  assert.match(publicClarificationError(409), /版本已有更新/)
  assert.match(publicClarificationError(403), /权限/)
  assert.match(publicClarificationError(), /稍后重试/)
})

test('history keeps effectivity visible when a resident collapses the previous answer', () => {
  const source = readFileSync(new URL('../src/community/QuestionHistory.vue', import.meta.url), 'utf8')
  const markup = parse(source).descriptor.template.content
  assert.match(markup, /history-formal-status[^>]*>[^<]*<\/p>\s*<template[^>]*>\s*<h3>当时的答复<\/h3>\s*<p>{{ item.answer }}<\/p>\s*<\/template>\s*<details open>/)
  assert.doesNotMatch(markup, /<\/h2>\s*<p>{{ item.answer }}/)
})
