<template>
  <article class="senior-notice">
    <header class="senior-notice-top">
      <RouterLink to="/senior">← 回首页</RouterLink>
      <RouterLink :to="helpLocation" @click="prepareNoticeHelp">找人帮忙</RouterLink>
    </header>

    <p v-if="loading" class="senior-notice-panel" role="status">正在读取通知…</p>
    <section v-else-if="!notice || stale || evidenceOutdated" class="senior-notice-panel">
      <h1>{{ stateHeading }}</h1>
      <p v-if="error" class="error" role="status">{{ error }}</p>
      <button v-if="!unavailable" type="button" class="senior-notice-primary" @click="refresh">查看最新通知</button>
    </section>

    <template v-else>
      <header class="senior-notice-header">
        <h1>{{ notice.title }}</h1>
        <p>{{ notice.issuer || '社区通知' }} · 第 {{ notice.version }} 版</p>
        <RouterLink v-if="notice.parent_notice_id" :to="seniorNoticePath(notice.parent_notice_id)">查看原通知</RouterLink>
      </header>

      <nav v-show="view !== 'ask'" class="senior-notice-actions" aria-label="通知操作">
        <div id="senior-notice-playback">
          <ReadNoticeAloud v-if="canReadOriginal" :notice="notice" />
          <p v-else-if="!playable" class="senior-notice-playback-message" role="status">{{ playbackMessage }}</p>
        </div>
        <RouterLink class="senior-notice-button" :to="viewLocation('ask')">问这件事</RouterLink>
        <RouterLink class="senior-notice-button senior-notice-quiet" :to="viewLocation('source')">看通知原文</RouterLink>
      </nav>

      <section v-if="correctionsPending && view !== 'ask'" class="senior-notice-panel senior-notice-advisory">
        <h2 class="correction-text">这条通知有补充更正</h2>
        <p>办理前，请先核对最新安排。</p>
        <ul v-if="notice.corrections?.length">
          <li v-for="item in notice.corrections" :key="item.id"><RouterLink :to="seniorNoticePath(item.id)">{{ item.title }}</RouterLink></li>
        </ul>
        <RouterLink :to="standardLocation()">查看最新办理安排</RouterLink>
      </section>

      <section v-show="view === 'ask'" class="senior-notice-panel" aria-labelledby="question-heading">
        <h2 id="question-heading" tabindex="-1">您想问什么？</h2>
        <SeniorDictation v-if="view === 'ask'" :key="noticeKey + ':' + identityGeneration" :notice="notice" ref="dictation"
          :context-key="JSON.stringify([building, date])" :disabled="questionBusy" @recognized="dictationResult" @stale="dictationStale" @fallback="dictationFallback" />
        <p class="senior-notice-privacy">问题可能由 DeepSeek 协助答复（含楼栋、日期及通知段落）。不要填写姓名或电话。</p>
        <div class="senior-notice-quick" aria-label="常见问题">
          <button v-for="item in quickQuestions" :key="item.label" type="button" class="senior-notice-button"
            :disabled="questionBusy" @click="ask(item.question)">{{ item.label }}</button>
        </div>
        <details class="senior-notice-conditions" @toggle="conditionsOpen = $event.target.open"
          :open="conditionsOpen">
          <summary>选择楼栋或日期<span v-if="building || date"> · {{ [building, date].filter(Boolean).join(' · ') }}</span></summary>
          <div class="senior-notice-context">
            <label>楼栋
              <select ref="buildingInput" v-model="building" aria-label="楼栋">
                <option value="">全部楼栋</option>
                <option v-for="item in buildings" :key="item">{{ item }}</option>
              </select>
            </label>
            <label>办理日期（可选）<input v-model="date" type="date"></label>
          </div>
          <p v-if="buildingError" role="status">{{ buildingError }} <button type="button" @click="loadBuildings">重新读取楼栋</button></p>
        </details>
        <p v-if="followup?.pending" role="status">继续问刚才这件事</p>
        <details class="senior-notice-keyboard" :open="keyboardOpen" @toggle="keyboardOpen = $event.target.open">
          <summary>用打字提问</summary>
          <form id="senior-voice-review" tabindex="-1" class="senior-notice-form" @submit.prevent="ask(question)">
          <label>你的问题<textarea ref="questionInput" v-model.trim="question" rows="2" maxlength="500" placeholder="也可以在这里输入问题"></textarea></label>
          <p v-if="voiceReview" role="status">请确认识别的文字是否正确，也可以直接修改。</p>
          <button type="submit" class="senior-notice-primary" :disabled="questionBusy || !question">{{ voiceReview ? '确认并提问' : '发送问题' }}</button>
          <button v-if="voiceReview" type="button" class="secondary" :disabled="questionBusy" @click="retryVoice">说错了，重说</button>
          </form>
        </details>
        <p v-if="questionBusy" role="status">正在查询通知依据…</p>
        <p v-if="submittedQuestion">你问的是「{{ submittedQuestion }}」</p>
        <p v-if="questionStatus" role="status">{{ questionStatus }}</p>
        <p v-if="answer?.correction_review_required">这项安排涉及更正，请先查看最新办理安排。</p>
        <section v-if="answer" id="senior-notice-answer" class="senior-notice-answer" tabindex="-1" aria-live="polite">
          <h3>{{ answer.basis === 'staff_clarification' ? '社区正式补充说明' : '答复' }}</h3>
          <VerifiedSpeech v-if="view === 'ask' && answer.speech_token" :key="answer.speech_token" ref="answerPlayer"
            :notice-id="answer.speech_notice_id || notice.id" :token="answer.speech_token" label="听答复" allow-device-fallback @failed="answerTextOpen = true" />
          <details :key="answer.speech_token || submittedQuestion" :open="!answer.speech_token || answerTextOpen" @toggle="answerTextOpen = $event.target.open">
            <summary>看答复文字</summary>
            <p>{{ answer.answer || answer.message || '现有通知无法确认这个问题。' }}</p>
          <p v-if="answer.answer" class="senior-notice-privacy">适用范围 {{ answer.building || '全部楼栋' }}{{ answerDate ? ' · ' + answerDate : '' }}</p>
          </details>
          <p v-if="answer.clarification"><RouterLink :to="clarificationLocation(answer.clarification)">查看正式补充说明</RouterLink></p>
          <ul v-if="answer.clarification_candidates?.length">
            <li v-for="item in answer.clarification_candidates" :key="item.id"><RouterLink :to="clarificationLocation(item)">{{ item.title }}</RouterLink></li>
          </ul>
          <details v-if="answer.citations?.length">
          <summary>核对通知原文</summary>
          <ul class="senior-notice-evidence" aria-label="原文依据">
            <li v-for="item in answer.citations" :key="clarificationCitationKey(item)">
              <RouterLink :to="answerSource(item)">{{ Number(item.notice_id) === notice.id ? '看原文' : item.title || '看原文' }} · 第 {{ item.paragraph }} 段</RouterLink>
            </li>
          </ul>
          </details>
          <p class="senior-notice-privacy">继续追问会打开麦克风，录音将发送给语音识别服务。听清的问题会直接查询并朗读；听不清时，请先核对文字。请勿说出姓名或电话。</p>
          <button class="senior-notice-button" type="button" :disabled="questionBusy" @click="continueQuestion">继续追问</button>
        </section>
        <RouterLink v-if="questionStatus || answer" class="senior-notice-button senior-notice-quiet" :to="helpLocation" @click="prepareNoticeHelp">请社区帮我核实</RouterLink>
      </section>

      <section v-if="view === 'source'" class="senior-notice-panel" aria-labelledby="senior-source-heading">
        <h2 id="senior-source-heading" tabindex="-1">通知原文</h2>
        <RouterLink v-if="sourceReturn" :to="sourceReturn">返回答复</RouterLink>
        <RouterLink v-else-if="answer || questionStatus" :to="viewLocation('ask')">返回答复</RouterLink>
        <p v-if="sourcePending" role="status">正在核对原文版本…</p>
        <p v-else-if="sourceError" role="status">
          {{ sourceError }} <button type="button" @click="checkSource">重新核对</button>
        </p>
        <ol v-else class="senior-notice-source">
          <li v-for="item in notice.paragraphs" :id="citationKey(notice.id, notice.version, item.number)" :key="item.number"
            :class="{ 'senior-notice-highlight': Number(route.query.paragraph) === Number(item.number) }" tabindex="-1">
            <strong v-if="Number(route.query.paragraph) === item.number">第 {{ item.number }} 段</strong>
            <p>{{ item.text }}</p>
          </li>
        </ol>
      </section>

      <ResidentSeniorBrief v-show="view === 'read'" :key="noticeKey" :notice-id="notice.id" :version="notice.version"
        :sources-signature="notice.sources_signature" :building="building" playback-target="#senior-notice-playback" senior
        @guidance="guided = $event" @playback-ready="checkPlayback" @playback-available="playable = $event"
        @refresh="load" @stale="markStale" @ask="router.push(viewLocation('ask'))" />

      <footer class="senior-notice-footer">
        <RouterLink v-if="view === 'ask'" :to="viewLocation('read')">听通知</RouterLink>
        <RouterLink v-if="view === 'ask'" :to="viewLocation('source')">看通知原文</RouterLink>
        <RouterLink :to="standardLocation()">查看完整办理安排</RouterLink>
        <RouterLink :to="helpLocation" @click="prepareNoticeHelp">找人帮忙</RouterLink>
      </footer>
    </template>
  </article>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { accountChanged, localDate, remember, request, stored } from './communityApi'
import { citationKey, readMap } from './noticeState.mjs'
import { clarificationCitationKey, redactQuestion } from './clarificationState.mjs'
import { prepareHelp } from './residentHelp.mjs'
import { playbackStartEvent } from './listeningHistory.mjs'
import {
  originalPlaybackAvailable, sameQuestionSources, seniorAnswerStatuses, seniorFollowupToken, seniorNoticePath,
  seniorQuestionPayload, seniorSourceLocation,
} from './seniorNoticeState.mjs'
import ResidentSeniorBrief from './ResidentSeniorBrief.vue'
import ReadNoticeAloud from './ReadNoticeAloud.vue'
import VerifiedSpeech from './VerifiedSpeech.vue'
import SeniorDictation from './SeniorDictation.vue'
import { ambiguousVoiceBuilding } from './seniorDictation.mjs'
import './senior-notice.css'

const route = useRoute()
const router = useRouter()
const notice = ref(null)
const loading = ref(true)
const unavailable = ref(false)
const stale = ref(false)
const error = ref('')
const checked = ref(false)
const playbackReady = ref(false)
const playable = ref(false)
const guided = ref(false)
const building = ref('')
const buildings = ref([])
const buildingError = ref('')
const conditionsOpen = ref(false)
const buildingInput = ref(null)
const date = ref('')
const question = ref('')
const questionInput = ref(null)
const dictation = ref(null)
const voiceReview = ref(false)
const reviewFollowup = ref(false)
const keyboardOpen = ref(false)
const submittedQuestion = ref('')
const questionBusy = ref(false)
const questionStatus = ref('')
const answer = ref(null)
const answerPlayer = ref(null)
const answerTextOpen = ref(false)
const followup = ref(null)
const sourcePending = ref(false)
const sourceError = ref('')
const identityGeneration = ref(0)
let noticeController
let buildingsController
let questionController
let sourceController
let previousSourceQuestion
let account = stored('access_token')

const quickQuestions = [
  { label: '几点去', question: '办理时间是什么时候？几点去？' },
  { label: '去哪里', question: '办理地点在哪里？' },
  { label: '要带什么', question: '办理时需要带什么材料？' },
]
const view = computed(() => ['ask', 'source'].includes(route.query.view) ? route.query.view : 'read')
const noticeKey = computed(() => [notice.value?.id, notice.value?.version, notice.value?.sources_signature].join(':'))
const evidenceOutdated = computed(() => notice.value && view.value === 'source' && route.query.version &&
  Number(route.query.version) !== Number(notice.value.version))
const correctionsPending = computed(() => Boolean(guided.value || notice.value?.corrections?.length))
const canReadOriginal = computed(() => notice.value && originalPlaybackAvailable(notice.value, checked.value, playable.value, guided.value, view.value === 'source'))
const playbackMessage = computed(() => {
  if (correctionsPending.value) return '请先查看最新更正和办理安排。'
  return playbackReady.value ? '暂时无法朗读，请查看通知原文。' : '正在准备朗读…'
})
const stateHeading = computed(() => stale.value || evidenceOutdated.value ? '通知或依据已有更新' :
  unavailable.value ? '通知已撤下或无法查看' : '暂时无法读取通知')
const helpId = computed(() => notice.value?.parent_notice_id || notice.value?.id || route.params.id)
const helpLocation = computed(() => ({ name: 'ResidentHelp', query: { notice: helpId.value, senior: '1' } }))
const answerDate = computed(() => answer.value?.clarification ? answer.value.clarification.target_date : answer.value?.target_date)
const sourceReturn = computed(() => /^\d{1,12}$/.test(String(route.query.returnTo || ''))
  ? { path: seniorNoticePath(route.query.returnTo), query: { view: 'ask', returnAnswer: '1' } } : null)
const dictationResult = computed(() => identityCallback(fillQuestion))
const dictationStale = computed(() => identityCallback(markStale))
const dictationFallback = computed(() => identityCallback(() => { keyboardOpen.value = true }))

function identityCallback(callback) {
  const generation = identityGeneration.value
  return value => {
    if (generation === identityGeneration.value && account === stored('access_token')) callback(value)
  }
}

function viewLocation(mode) {
  return { path: seniorNoticePath(route.params.id), query: { view: mode } }
}

function standardLocation(query = {}, id = notice.value.id) {
  return { name: 'NoticeDetail', params: { id }, query: { ...query, senior: '1' },
    hash: query.clarification ? '' : '#arrangements-heading' }
}

function clarificationLocation(item) {
  return standardLocation({ version: item.version, clarification: item.id }, item.notice_id)
}

function answerSource(citation) {
  const destination = seniorSourceLocation(citation)
  if (Number(citation.notice_id) !== Number(notice.value.id)) {
    return { ...destination, query: { ...destination.query, returnTo: notice.value.id } }
  }
  return destination
}

function checkPlayback(available) {
  playbackReady.value = true
  checked.value = available
}

function prepareNoticeHelp() {
  prepareHelp(helpId.value, redactQuestion(submittedQuestion.value), stored('access_token'))
}

function clearAnswer() {
  voiceReview.value = false
  reviewFollowup.value = false
  answerTextOpen.value = false
  questionController?.abort()
  followup.value = null
  questionBusy.value = false
  submittedQuestion.value = ''
  questionStatus.value = ''
  answer.value = null
}

function markStale() {
  clearAnswer()
  stale.value = true
  error.value = '请刷新通知，再核对原文和办理安排。'
}

async function load() {
  noticeController?.abort()
  buildingsController?.abort()
  sourceController?.abort()
  clearAnswer()
  const controller = new AbortController()
  noticeController = controller
  notice.value = null
  loading.value = true
  unavailable.value = false
  stale.value = false
  error.value = ''
  checked.value = false
  playbackReady.value = false
  sourcePending.value = false
  sourceError.value = ''
  guided.value = false
  playable.value = false
  buildings.value = []
  buildingError.value = ''
  try {
    const item = await request('/api/notices/' + encodeURIComponent(route.params.id), { signal: controller.signal })
    if (controller.signal.aborted) return
    notice.value = item
    if (evidenceOutdated.value) return
    const read = readMap(stored('community-read-versions'))
    remember('community-read-versions', JSON.stringify({ ...read, [item.id]: item.version }))
    loadBuildings()
    await restoreQuestion(item, controller.signal)
  } catch (failure) {
    if (controller.signal.aborted) return
    unavailable.value = [404, 410].includes(failure.status)
    error.value = unavailable.value ? '你可以返回长辈版首页查看当前通知。' : '请稍后重新读取。'
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

async function loadBuildings() {
  if (!notice.value || stale.value) return
  buildingsController?.abort()
  const controller = new AbortController()
  buildingsController = controller
  const current = notice.value
  const params = new URLSearchParams({ date: date.value || localDate() })
  buildingError.value = ''
  try {
    const result = await request('/api/notices/' + current.id + '/arrangements?' + params, { signal: controller.signal })
    if (controller.signal.aborted) return
    if (result.sources_signature !== current.sources_signature) {
      markStale()
      return
    }
    buildings.value = result.buildings || []
  } catch (failure) {
    if (controller.signal.aborted) return
    if ([404, 410, 409].includes(failure.status)) markStale()
    else buildingError.value = '暂时无法读取楼栋。'
  }
}

async function verifyClarification(result, current, signal) {
  if (result.basis !== 'staff_clarification') return result
  const item = result.clarification
  if (!item || Number(item.notice_id) !== Number(current.id)) return null
  const path = '/api/notices/' + current.id + '/clarifications/' + item.id
  const verified = await request(path, { signal }).catch(() => null)
  if (!verified) return null
  if (Number(verified.notice_id) !== Number(item.notice_id) || Number(verified.id) !== Number(item.id) ||
      Number(verified.version) !== Number(item.version) || Number(item.version) !== Number(current.version)) {
    return null
  }
  return result
}

function questionScope() {
  return {
    noticeId: notice.value.id, version: notice.value.version, sources_signature: notice.value.sources_signature,
    building: building.value, date: date.value, account: stored('access_token'),
  }
}

async function ask(value) {
  if (!notice.value || stale.value || evidenceOutdated.value || questionBusy.value || !value) return
  const scope = questionScope()
  const token = seniorFollowupToken(followup.value, scope)
  clearAnswer()
  if (redactQuestion(value) !== value) {
    questionStatus.value = seniorAnswerStatuses.redaction_required
    return
  }
  const current = notice.value
  const payload = seniorQuestionPayload(current, value, scope.building, scope.date, token)
  const controller = new AbortController()
  questionController = controller
  submittedQuestion.value = value
  questionBusy.value = true
  try {
    const { followup_token: nextToken, ...result } = await request('/api/notices/' + current.id + '/questions', {
      method: 'POST', signal: controller.signal, data: payload,
    })
    if (controller.signal.aborted || scope.account !== stored('access_token')) return
    if (!sameQuestionSources(result, current)) {
      markStale()
      return
    }
    questionStatus.value = result.speech_token ? '' : result.message || seniorAnswerStatuses[result.status] || ''
    if (['select_building', 'needs_clarification'].includes(result.status) && !result.speech_token) focusConditions()
    if (questionStatus.value && !result.answer && !result.citations?.length && !result.clarification_candidates?.length) return
    const verified = await verifyClarification(result, current, controller.signal)
    if (controller.signal.aborted || scope.account !== stored('access_token')) return
    if (!verified) {
      questionStatus.value = '正式补充说明已无法核实，请重新提问。'
      return
    }
    if (typeof nextToken === 'string' && nextToken) followup.value = { ...scope, token: nextToken, pending: false }
    answer.value = { ...verified, building: payload.building }
    keyboardOpen.value = false
    await nextTick()
    if (!controller.signal.aborted && view.value === 'ask') {
      focusSection('senior-notice-answer')
      answerPlayer.value?.play()
    }
  } catch (failure) {
    if (controller.signal.aborted) return
    if ([404, 410].includes(failure.status)) await load()
    else if (failure.status === 409) markStale()
    else {
      const status = failure.data?.status
      questionStatus.value = seniorAnswerStatuses[status] || '暂时无法核实答复，请重试或找社区帮忙。'
      if (['select_building', 'needs_clarification'].includes(status)) focusConditions()
    }
  } finally {
    if (!controller.signal.aborted) questionBusy.value = false
  }
}

async function fillQuestion(result) {
  const value = result?.text
  const cleaned = typeof value === 'string' ? value.trim().slice(0, 500) : ''
  if (!cleaned || view.value !== 'ask') return
  if (result.disposition === 'submit' && redactQuestion(cleaned) === cleaned && !ambiguousVoiceBuilding(cleaned, building.value)) {
    ask(cleaned)
    return
  }
  voiceReview.value = true
  reviewFollowup.value = result.followup === true
  const generation = identityGeneration.value
  keyboardOpen.value = true
  question.value = cleaned
  await nextTick()
  if (generation === identityGeneration.value && view.value === 'ask') {
    if (reviewFollowup.value) focusSection('senior-voice-review')
    else questionInput.value?.focus()
  }
}

function retryVoice() {
  const continued = reviewFollowup.value
  voiceReview.value = false
  reviewFollowup.value = false
  question.value = ''
  keyboardOpen.value = false
  focusSection('question-heading')
  dictation.value?.start(continued)
}

async function focusConditions() {
  conditionsOpen.value = true
  await nextTick()
  buildingInput.value?.focus()
}

function continueQuestion() {
  const context = followup.value
  clearAnswer()
  if (context) followup.value = { ...context, pending: true }
  question.value = ''
  keyboardOpen.value = false
  focusSection('question-heading')
  dictation.value?.start(true)
}

function focusSection(id) {
  const element = document.getElementById(id)
  element?.focus({ preventScroll: true })
  element?.scrollIntoView({ block: 'center' })
}

async function checkSource() {
  if (!notice.value || evidenceOutdated.value) return
  sourceController?.abort()
  const controller = new AbortController()
  sourceController = controller
  const current = notice.value
  sourcePending.value = true
  sourceError.value = ''
  try {
    const latest = await request('/api/notices/' + current.id, { signal: controller.signal })
    if (controller.signal.aborted) return
    if (!sameQuestionSources(latest, current)) markStale()
  } catch (failure) {
    if (controller.signal.aborted) return
    if ([404, 409, 410].includes(failure.status)) markStale()
    else sourceError.value = '暂时无法核对原文版本。'
  } finally {
    if (!controller.signal.aborted) sourcePending.value = false
  }
}

async function refresh() {
  if (evidenceOutdated.value) await router.replace(viewLocation('source'))
  await load()
}

async function restoreQuestion(item, signal) {
  if (route.query.returnAnswer !== '1') return
  const previous = previousSourceQuestion
  previousSourceQuestion = undefined
  if (!previous || previous.key !== noticeKey.value || previous.account !== stored('access_token')) return
  if (!previous.answer) return
  const verified = await verifyClarification(previous.answer, item, signal)
  if (signal.aborted || previous.account !== stored('access_token')) return
  if (!verified) {
    questionStatus.value = '先前答复已无法核实，请重新提问。'
    return
  }
  building.value = previous.building
  date.value = previous.date
  question.value = previous.question
  submittedQuestion.value = previous.submitted
  answer.value = verified
  followup.value = previous.followup
}

watch(() => route.params.id, (_id, oldId) => {
  if (oldId && notice.value && String(route.query.returnTo) === String(oldId)) {
    previousSourceQuestion = {
      key: noticeKey.value, question: question.value, submitted: submittedQuestion.value,
      building: building.value, date: date.value, answer: answer.value, followup: followup.value,
      account: stored('access_token'),
    }
  } else if (!route.query.returnAnswer) {
    previousSourceQuestion = undefined
  }
  question.value = ''
  building.value = ''
  date.value = ''
  conditionsOpen.value = false
  keyboardOpen.value = false
  load()
}, { immediate: true })
watch([building, date], clearAnswer, { flush: 'sync' })
watch(view, () => {
  window.dispatchEvent(new CustomEvent(playbackStartEvent))
}, { flush: 'sync' })
watch(date, () => {
  if (notice.value && !loading.value) loadBuildings()
})
watch(() => [route.params.id, route.query.view, route.query.version, route.query.paragraph], ([id]) => {
  sourceController?.abort()
  sourcePending.value = false
  sourceError.value = ''
  if (String(notice.value?.id) === id && view.value === 'source' && route.query.version) checkSource()
})
watch([() => route.fullPath, loading, sourcePending], async () => {
  if (loading.value || !notice.value || stale.value || evidenceOutdated.value) return
  await nextTick()
  if (view.value === 'ask') focusSection(answer.value ? 'senior-notice-answer' : 'question-heading')
  if (view.value === 'source' && !sourcePending.value && !sourceError.value) {
    const paragraph = Number(route.query.paragraph)
    const valid = notice.value.paragraphs.some(item => Number(item.number) === paragraph)
    focusSection(valid ? citationKey(notice.value.id, notice.value.version, paragraph) : 'senior-source-heading')
  }
}, { flush: 'post' })

async function recheckAnswer() {
  const prior = answer.value
  const current = notice.value
  if (document.hidden || !prior || !current) return
  const verified = await verifyClarification(prior, current)
  if (verified || prior !== answer.value) return
  answer.value = null
  followup.value = null
  questionStatus.value = '先前答复的正式说明已无法核实，请重新提问。'
}

function checkIdentity() {
  const current = stored('access_token')
  if (account === current) return
  account = current
  identityGeneration.value += 1
  previousSourceQuestion = undefined
  question.value = ''
  building.value = ''
  date.value = ''
  conditionsOpen.value = false
  keyboardOpen.value = false
  clearAnswer()
  window.dispatchEvent(new CustomEvent(playbackStartEvent))
}

function onVisible() {
  if (document.hidden) return
  checkIdentity()
  recheckAnswer()
}

onMounted(() => {
  document.addEventListener('visibilitychange', onVisible)
  window.addEventListener(accountChanged, checkIdentity)
  window.addEventListener('storage', checkIdentity)
})
onUnmounted(() => {
  noticeController?.abort()
  buildingsController?.abort()
  questionController?.abort()
  sourceController?.abort()
  document.removeEventListener('visibilitychange', onVisible)
  window.removeEventListener(accountChanged, checkIdentity)
  window.removeEventListener('storage', checkIdentity)
})
</script>
