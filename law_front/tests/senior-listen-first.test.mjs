import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
const read = name => readFile(new URL('../src/community/' + name, import.meta.url), 'utf8')

test('the homepage gives the listening control its own prominent row', async () => {
  const css = await read('senior-home.css')
  assert.match(css, /\.senior-home-actions\s*>\s*\.verified-speech\s*\{[^}]*grid-column:\s*1\s*\/\s*-1/)
})
test('answer audio precedes optional text and citations, with text expanded when audio is absent', async () => {
  const page = await read('SeniorNotice.vue')
  const answer = page.split('id="senior-notice-answer"')[1].split('</section>')[0]
  assert.ok(answer.indexOf('<VerifiedSpeech') < answer.indexOf('answer.answer || answer.message'))
  assert.match(answer, /<details[^>]*:open="!answer.speech_token \|\| answerTextOpen"/)
  assert.match(answer, /@failed="answerTextOpen = true"/)
  assert.match(answer, /<summary>看答复文字<\/summary>/)
  assert.match(answer, /:to="answerSource\(item\)"/)
})
test('the senior brief has an optional text panel but keeps the full fallback and sources', async () => {
  const page = await read('ResidentSeniorBrief.vue')
  assert.match(page, /:is="senior \? 'details' : 'div'"/)
  assert.match(page, /<summary v-if="senior">看通知文字<\/summary>/)
  assert.match(page, /readingParagraphs\(brief.points\)/)
  assert.match(page, /seniorSourceLocation\(citation\)/)
})

test('voice input leaves the keyboard closed by default, then opens for fallback or recognition', async () => {
  const page = await read('SeniorNotice.vue')
  assert.match(page, /const keyboardOpen = ref\(false\)/)
  assert.match(page, /<details[^>]*:open="keyboardOpen"/)
  assert.match(page, /@fallback="dictationFallback"/)
  assert.match(page, /function fillQuestion[\s\S]*?keyboardOpen.value = true/)
  const dictation = await read('SeniorDictation.vue')
  assert.match(dictation, /emit\('fallback'\)/)
})

test('updated notices announce the change and expose text and sources after speech fails', async () => {
  const page = await read('ResidentSeniorBrief.vue')
  assert.match(page, /<strong v-if="senior && followup.speech_mode !== 'current_arrangement'">\{\{ followupLabels.title \}\}<\/strong>/)
  assert.match(page, /<summary v-if="senior">看\{\{ followupLabels.text \}\}的文字和依据<\/summary>/)
  assert.match(page, /:open="senior && \(followupTextOpen \|\| \(followup.details && !followup.details.speech_token\)\)"/)
  assert.match(page, /@failed="showFollowupText"/)
})

test('homepage keeps the same two primary actions on the current notice after playback', async () => {
  const page = await read('SeniorHome.vue')
  const actions = page.split('class="senior-home-actions"')[1].split('<p v-if="message"')[0]
  assert.match(actions, /busy \? '停止播放' : '听通知'/)
  assert.match(actions, /<RouterLink class="senior-home-ask" :to="noticeLink\('ask'\)">[\s\S]*?问社区\s*<\/RouterLink>/)
  assert.ok(actions.indexOf('<VerifiedSpeech') < actions.indexOf('class="senior-home-ask"'))
  assert.doesNotMatch(actions, /finished|skipNotice/)
  assert.match(page, /path: '\/senior\/notices\/' \+ current.value.notice_id/)
})

test('a newly verified answer attempts playback once in the active question view', async () => {
  const page = await read('SeniorNotice.vue')
  assert.match(page, /<VerifiedSpeech[^>]*ref="answerPlayer"[^>]*@failed="answerTextOpen = true"/)
  assert.match(page, /answer.value = \{ \.\.\.verified, building: payload.building \}[\s\S]*?await nextTick\(\)\s*if \(!controller.signal.aborted && view.value === 'ask'\) \{\s*focusSection\('senior-notice-answer'\)\s*answerPlayer.value\?\.play\(\)/)
  assert.doesNotMatch(page.slice(page.indexOf('watch(view,')), /answerPlayer.value\?\.play/)
})
