import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { seniorFollowupToken, seniorQuestionPayload, seniorSourceLocation, originalPlaybackAvailable, readingParagraphs } from '../src/community/seniorNoticeState.mjs'

test('short brief reads as one passage; longer passages break between intact reviewed points', () => {
  assert.deepEqual(readingParagraphs([{text:'带身份证。'}, {text:'请走东门。'}]), ['带身份证。请走东门。'])
  const first = '长'.repeat(180)
  const second = '文'.repeat(90)
  assert.deepEqual(readingParagraphs([{text:first}, {text:second}]), [first, second])
})

test('question sends only the chosen building/date and the exact source version', () => {
  const notice = { version: 2, sources_signature: 'sig' }
  assert.deepEqual(seniorQuestionPayload(notice, '要带什么？', '3号楼', '2026-11-24'), {
    question: '要带什么？', version: 2, sources_signature: 'sig', building: '3号楼', target_date: '2026-11-24'
  })
  assert.deepEqual(seniorQuestionPayload(notice, '几点去？', '', ''), {
    question: '几点去？', version: 2, sources_signature: 'sig'
  })
})

test('explicit follow-up stays within the same notice, source version, identity and chosen scope', () => {
  const scope = { account: 'resident', noticeId: 7, version: 2, sources_signature: 'sig', building: '3号楼', date: '' }
  const token = { ...scope, pending: true, token: 'next' }
  assert.equal(seniorFollowupToken(token, scope), 'next')
  assert.equal(seniorFollowupToken({ ...token, pending: false }, scope), '')
  const changes = { account: null, noticeId: 8, version: 3, sources_signature: 'changed', building: '', date: '2026-11-24' }
  for (const [name, value] of Object.entries(changes)) {
    assert.equal(seniorFollowupToken(token, { ...scope, [name]: value }), '')
  }
  assert.equal(seniorQuestionPayload(scope, '那孩子呢？', scope.building, scope.date, 'next').followup_token, 'next')
})

test('source links retain the evidence version and location on the senior route', () => {
  assert.deepEqual(seniorSourceLocation({ notice_id: 82, version: 3, paragraph: 8 }), {
    path: '/senior/notices/82', query: { view: 'source', version: 3, paragraph: 8 }
  })
})

test('fallback can only read an uncorrected, checked notice', () => {
  const notice = { corrections: [] }
  assert.equal(originalPlaybackAvailable(notice, true, false, false), false)
  assert.equal(originalPlaybackAvailable(notice, true, false, false, true), true)
  assert.equal(originalPlaybackAvailable(notice, false, false, false), false)
  assert.equal(originalPlaybackAvailable(notice, true, true, false), false)
  assert.equal(originalPlaybackAvailable(notice, true, false, true), false)
  assert.equal(originalPlaybackAvailable({ corrections: [{ id: 2 }] }, true, false, false), false)
})

const page = await readFile(new URL('../src/community/SeniorNotice.vue', import.meta.url), 'utf8')

test('quick questions and typed questions share scoped pending follow-up handling', () => {
  assert.match(page, /@click="ask\(item.question\)"/)
  assert.match(page, /@submit.prevent="ask\(question\)"/)
  assert.match(page, /async function ask\(value\)[\s\S]*?const token = seniorFollowupToken\(followup.value, scope\)/)
  assert.match(page, /@click="continueQuestion">继续追问<\/button>/)
})

test('account changes replace the dictation scope and clear account-owned question state', () => {
  const checkIdentity = page.split('function checkIdentity() {')[1].split('\n}')[0]
  for (const reset of ['identityGeneration.value += 1', 'previousSourceQuestion = undefined',
    "question.value = ''", "building.value = ''", "date.value = ''", 'clearAnswer()']) {
    assert.ok(checkIdentity.includes(reset), reset)
  }
  assert.match(page, /:key="noticeKey \+ ':' \+ identityGeneration"/)
  assert.match(page, /generation === identityGeneration\.value && account === stored\('access_token'\)/)
})

test('changing senior views stops active audio and removes the answer playback control from other views', () => {
  assert.match(page, /watch\(view,[\s\S]*?dispatchEvent\(new CustomEvent\(playbackStartEvent\)\)/)
  assert.match(page, /<VerifiedSpeech v-if="view === 'ask' && answer.speech_token"/)
})
