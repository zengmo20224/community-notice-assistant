import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

const article = readFileSync(new URL('../src/community/NoticeDetail.vue', import.meta.url), 'utf8')
const guide = readFileSync(new URL('../src/community/CurrentGuide.vue', import.meta.url), 'utf8')
const changes = readFileSync(new URL('../src/community/NoticeChanges.vue', import.meta.url), 'utf8')

test('reading is continuous and evidence remains reachable without repeating the answer', () => {
  const senior = readFileSync(new URL('../src/community/SeniorNotice.vue', import.meta.url), 'utf8')
  const brief = readFileSync(new URL('../src/community/ResidentSeniorBrief.vue', import.meta.url), 'utf8')
  assert.match(article, /<strong v-if="highlighted === paragraph.number"/)
  assert.match(senior, /<strong v-if="Number\(route.query.paragraph\) === item.number"/)
  assert.doesNotMatch(senior, /<blockquote>{{ item.text }}/)
  assert.match(brief, /class="brief-prose"/)
  assert.match(brief, /seniorSourceLocation\(citation\)/)
})

test('the standard article renders original paragraphs without fetching a listening brief or offering a summary', () => {
  assert.doesNotMatch(article, /ResidentSeniorBrief|ReadNoticeAloud|<Teleport|notice\.(?:summary|explanation)|通俗解读|通知摘要/)
  assert.doesNotMatch(guide, /VerifiedSpeech/)
  assert.match(article, /<h2 id="reading-heading" ref="readingHeading" tabindex="-1">通知原文<\/h2>/)
  assert.match(article, /<ol class="paragraphs article-source" aria-label="通知原文段落">\s*<li v-for="paragraph in notice\.paragraphs"/)
  assert.ok(article.indexOf('id="reading-heading"') < article.indexOf('id="arrangements-heading"'))
})

test('published service changes show their current text and evidence before the original', () => {
  assert.match(article, /<CurrentGuide v-if="notice.corrections\?\.length \|\| notice.has_service_status"/)
  assert.ok(article.indexOf('<CurrentGuide') < article.indexOf('id="reading-heading"'))
  assert.match(guide, /guide\.lifecycle\?\.message && guide\.lifecycle\.message !== guide\.message/)
  assert.match(guide, /v-if="state\.citation" :href="link\(state\.citation\)"/)
})

test('only the result of a submitted question offers optional playback', () => {
  assert.equal(article.match(/<VerifiedSpeech /g)?.length, 1)
  assert.match(article, /v-if="answer" id="notice-question-answer"[\s\S]*?<VerifiedSpeech v-if="answer.speech_token"/)
  assert.match(article, /label="听这条答复"/)
})

test('the old listening link opens the original text once it is available', () => {
  assert.match(article, /watch\(\[readingHeading, \(\) => route\.hash\]/)
  assert.match(article, /hash === '#notice-listening-action' && document\.activeElement === document\.body\) heading\?\.focus\(\)/)
})

test('a notice only shows a comparison after an earlier read', () => {
  assert.match(changes, /v-if="comparison.status === 'changed' \|\| comparison.status === 'unchanged'"/)
  assert.doesNotMatch(changes, /comparison.status === 'first'/)
})

test('the question jump focuses the question heading and preserves the reading and citation paths', () => {
  assert.match(article, /href="#question-heading" @click\.prevent="openQuestion"/)
  assert.match(article, /id="question-heading" ref="questionHeading" tabindex="-1"/)
  assert.match(article, /questionHeading\.value\?\.focus\(\)/)
  assert.match(article, /if \(sourceLink\.value\) await openSource\(\)/)
  assert.match(article, /await nextTick\(\)\s+const target = document\.getElementById\(citationKey/)
})
