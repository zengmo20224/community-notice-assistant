<template>
  <div class="notice-detail notice-article-page">
    <div class="article-top">
      <RouterLink v-if="route.query.senior === '1'" :to="'/senior/notices/' + route.params.id" class="back-link">← 返回长辈版通知</RouterLink>
      <RouterLink v-else to="/" class="back-link">← 返回公告栏</RouterLink>
      <button v-if="notice && !stale && !evidenceOutdated" type="button" class="text-button" @click="copyLink">复制链接</button>
    </div>
    <RecordedClarification v-if="route.query.questionRecord" :key="String(route.query.questionRecord)"
      :notice-id="String(route.params.id)" :record-id="String(route.query.questionRecord)" />
    <p v-if="loading" class="empty" role="status">正在读取通知…</p>
    <div v-else-if="!notice" class="panel">
      <h1>{{ unavailable ? (sourceLink ? '引用的原文已失效' : '通知已撤下或无法查看') : '暂时无法读取通知' }}</h1>
      <p class="error">{{ pageError }}</p>
      <button v-if="!unavailable" class="secondary" type="button" @click="load()">重新读取</button>
    </div>
    <section v-else-if="evidenceOutdated" class="panel" aria-labelledby="outdated-evidence">
      <h1 id="outdated-evidence" ref="evidenceHeading" tabindex="-1">引用的原文版本已更新</h1>
      <p>此链接对应的版本已无法查看。请重新核对当前公告和适用安排。</p>
      <RouterLink :to="{ name: 'NoticeDetail', params: { id: notice.id } }">查看最新通知</RouterLink>
    </section>
    <section v-else-if="stale" class="panel" aria-labelledby="stale-notice">
      <h1 id="stale-notice">公告或相关更正已有更新</h1>
      <p role="status">请刷新到最新版本，再核对原文和办理安排。</p>
      <button type="button" class="primary" @click="load()">刷新到最新版本</button>
    </section>
    <template v-else>
      <article class="article">
        <p v-if="citationOutdated" class="callout" role="status">引用的通知版本已更新，请返回原问题重新查询依据。</p>
        <header class="article-heading">
          <p class="resident-article-category" :class="{ 'correction-text': notice.parent_notice_id }">{{ notice.parent_notice_id ? '更正通知' : (notice.category || '社区通知') }}</p>
          <h1>{{ notice.title }}</h1>
          <div class="article-meta">
            <span v-if="notice.issuer">发布单位 {{ notice.issuer }}</span>
            <time v-if="notice.effective_at" :datetime="notice.effective_at">生效于 {{ displayDate(notice.effective_at) }}</time>
            <time v-if="notice.published_at" :datetime="notice.published_at">发布于 {{ displayDate(notice.published_at) }}</time>
            <span>第 {{ notice.version }} 版</span>
            <span v-if="notice.audience">适用对象 {{ notice.audience }}</span>
          </div>
          <p v-if="copyStatus" class="muted" role="status">{{ copyStatus }}</p>
          <input v-if="copyFallback" :value="shareUrl" readonly aria-label="通知链接" @focus="$event.target.select()">
          <p v-if="notice.parent_notice_id"><RouterLink :to="'/notices/' + notice.parent_notice_id">查看原通知</RouterLink></p>
        </header>

        <nav class="article-related-links" aria-label="通知操作">
          <a href="#question-heading" @click.prevent="openQuestion">问这件事</a>
          <button v-if="notice.has_service_status || notice.corrections?.length || comparison.status === 'changed'" type="button" class="text-button" @click="openSource">跳到原文</button>
          <a v-if="comparison.status !== 'changed'" href="#arrangements-heading">查办理安排</a>
          <RouterLink :to="{ name: 'ResidentHelp', query: { notice: notice.id } }" @click="prepareHelp(notice.id, question, stored('access_token'))">
            请人帮我看看
          </RouterLink>
        </nav>

        <NoticeChanges :notice-id="notice.id" :as-of="notice.change_snapshot?.as_of" :comparison="comparison" @read-source="openSource" />

        <section v-if="notice.corrections?.length" class="callout" aria-labelledby="update-heading">
          <h2 id="update-heading" class="correction-text">这条通知有补充更正</h2>
          <ul class="link-list">
            <li v-for="correction in notice.corrections" :key="correction.id">
              <RouterLink :to="'/notices/' + correction.id">{{ correction.title }}</RouterLink>
              <span class="muted"> · 发布于 {{ displayDate(correction.published_at) }}</span>
            </li>
          </ul>
        </section>

        <CurrentGuide v-if="notice.corrections?.length || notice.has_service_status" :notice="notice" :building="building" :date="date" @building="building=$event" />

        <section class="panel reading" aria-labelledby="reading-heading">
          <h2 id="reading-heading" ref="readingHeading" tabindex="-1">通知原文</h2>
          <ol class="paragraphs article-source" aria-label="通知原文段落">
            <li v-for="paragraph in notice.paragraphs" :id="citationKey(notice.id, notice.version, paragraph.number)" :key="paragraph.number" :class="{highlighted: highlighted === paragraph.number}" tabindex="-1">
              <strong v-if="highlighted === paragraph.number">第 {{ paragraph.number }} 段</strong><p>{{ paragraph.text }}</p>
            </li>
          </ol>
        </section>

        <section class="panel" aria-labelledby="arrangements-heading">
          <h2 id="arrangements-heading" tabindex="-1">查办理安排</h2>
          <p class="muted">选择你所住的楼栋和计划办理的日期。日期用于判断更正何时生效。</p>
          <form class="query-form" @submit.prevent="loadArrangements()">
            <label>楼栋
              <select v-model="building" aria-label="楼栋">
                <option value="">全部楼栋</option>
                <option v-for="option in buildings" :key="option">{{ option }}</option>
              </select>
            </label>
            <label>办理日期<input v-model="date" type="date" required @change="dateSelected = Boolean(date)"></label>
            <button type="submit" class="primary" :disabled="arrangementBusy">{{ arrangementBusy ? '查询中…' : '查询安排' }}</button>
          </form>
          <p v-if="arrangementError" role="status" class="callout error">{{ arrangementError }}</p>
          <div v-if="arrangements" class="arrangement-results" aria-live="polite">
            <p class="muted">所查条件 {{ arrangements.building || '全部楼栋' }} · {{ arrangements.target_date }}</p>
            <p v-if="arrangements.status === 'conflict' || arrangements.conflicts?.length" class="callout">部分安排有冲突，请联系社区工作人员核实。</p>
            <p v-if="!arrangements.rows?.length" class="muted">{{ arrangementMessage }}</p>
            <dl v-else class="arrangement-list">
              <div v-for="row in arrangements.rows" :key="row.building + ':' + row.field">
                <dt>{{ row.building }} · {{ fieldNames[row.field] || row.field }}</dt>
                <dd>{{ row.value }}</dd>
                <dd v-if="row.citation"><CitationLink :citation="row.citation" :current-id="notice.id" :version="notice.version" @locate="locate" /></dd>
              </div>
            </dl>
          </div>
        </section>

        <section class="panel" aria-labelledby="question-heading">
          <h2 id="question-heading" ref="questionHeading" tabindex="-1">问这件事</h2>
          <p class="muted">可以问办理时间、地点、材料或例外情况。为回答问题，您填写的问题、所选楼栋和办理日期，以及通知中的相关段落，可能会发送给 DeepSeek。请勿填写姓名、电话等个人信息。</p>
          <form class="form-stack" @submit.prevent="ask">
            <label>你的问题<textarea ref="questionInput" v-model.trim="question" rows="3" required maxlength="500" placeholder="例如，可以请家人代办吗？"></textarea></label>
            <label class="check-label"><input v-model="dateSelected" type="checkbox" :disabled="!date"> 按所选办理日期 {{ date }} 提问</label>
            <button type="submit" class="primary" :disabled="questionBusy">{{ questionBusy ? '正在查询依据…' : '发送问题' }}</button>
          </form>
          <p v-if="submittedQuestion && (questionStatus || answer)" class="muted">你问的是：{{ submittedQuestion }}</p>
          <p v-if="questionStatus" class="callout" role="status">{{ questionStatus }}</p>
          <div v-if="answer" id="notice-question-answer" class="answer" aria-live="polite" tabindex="-1">
            <h3>{{ answer.clarificationUnavailable ? '先前的答复' : answer.basis === 'staff_clarification' ? '社区正式补充说明' : '答复' }}</h3>
            <p v-if="answer.answer && !answer.clarificationUnavailable" class="muted">所查条件 {{ answer.building || '全部楼栋' }} · {{ answer.clarification ? answer.clarification.target_date || '不限办理日期' : answer.target_date }}</p>
            <p v-if="answer.clarificationUnavailable">先前答复的正式说明当前未能核实。请重新询问，核对当前办理安排。</p>
            <p v-else>{{ answer.answer || answer.message || '现有通知无法确认这个问题。' }}</p>
            <VerifiedSpeech v-if="answer.speech_token" :notice-id="answer.speech_notice_id || notice.id"
              :token="answer.speech_token" label="听这条答复" />
            <p v-if="answer.basis === 'staff_clarification' && answer.clarification">
              <template v-if="!answer.clarificationUnavailable">依据为社区工作人员发布的正式补充说明。</template>
              <RouterLink :to="clarificationLink(answer.clarification)" @click="reopenClarification(answer.clarification)">查看正式补充说明</RouterLink>
            </p>
            <ul v-if="answer.clarification_candidates?.length" class="link-list">
              <li v-for="item in answer.clarification_candidates" :key="item.id">
                <RouterLink :to="clarificationLink(item)" @click="reopenClarification(item)">{{ item.title }}</RouterLink>
              </li>
            </ul>
            <details v-if="answer.citations?.length && !answer.clarificationUnavailable" open>
              <summary>{{ answer.basis === 'staff_clarification' ? '查看公告原文背景' : '查看原文依据' }}</summary>
              <ul class="link-list">
                <li v-for="citation in answer.citations" :key="clarificationCitationKey(citation)">
                  <CitationLink :citation="citation" :current-id="notice.id" :version="notice.version" @locate="locate" />
                  <blockquote>{{ citation.text }}</blockquote>
                </li>
              </ul>
            </details>
          </div>
          <div v-if="answer || seekHelp" class="filter-group" aria-label="答复操作">
            <button type="button" class="secondary" @click="continueQuestion">继续追问</button>
            <RouterLink v-if="seekHelp" class="secondary"
              :to="{ name: 'ResidentHelp', query: { notice: notice.parent_notice_id || notice.id } }"
              @click="prepareHelp(notice.parent_notice_id || notice.id, submittedQuestion, stored('access_token'))">找人帮忙</RouterLink>
            <RouterLink v-if="seekHelp && ruleHelp && submittedQuestion && !stale" class="secondary"
              :to="{ name: 'ResidentHelp', query: { notice: notice.parent_notice_id || notice.id } }"
              @click="prepareHelp(notice.parent_notice_id || notice.id, redactQuestion(submittedQuestion), stored('access_token'), 'notice_rule')">请社区核实办理规则</RouterLink>
          </div>
          <ClarificationRequest
            :notice="notice" :question="question" :building="building" :buildings="buildings" :date="dateSelected ? date : ''"
            :disabled="stale"
            @refresh="load()"
          />
        </section>

        <NoticeHelpFaq :key="notice.id + ':' + notice.sources_signature" :notice-id="Number(notice.id)" />

        <section v-if="clarifications.length || clarificationError || clarificationLinkMessage || route.query.clarification" class="panel" aria-labelledby="clarifications-heading">
          <h2 id="clarifications-heading" tabindex="-1">社区公开澄清</h2>
          <button v-if="answer && route.query.clarification" type="button" class="secondary" @click="backToAnswer">回到答复</button>
          <p v-if="clarificationError" class="callout" role="status">
            {{ clarificationError }}
            <button type="button" class="secondary" @click="loadClarifications()">重试</button>
          </p>
          <p v-else-if="clarificationLinkMessage" class="callout" role="status" data-testid="public-clarification-link-status">
            {{ clarificationLinkMessage }}
            <button type="button" class="secondary" @click="loadClarifications()">重试核对</button>
          </p>
          <div class="paragraphs">
            <article
              v-for="item in clarifications" :id="clarificationKey(notice.id, item.id)" :key="item.id"
              :class="{ highlighted: highlightedClarification === Number(item.id) }" class="public-clarification" tabindex="-1"
            >
              <h3>{{ item.title }}</h3>
              <p class="muted"><time v-if="item.published_at" :datetime="item.published_at">发布于 {{ displayDate(item.published_at) }}</time></p>
              <p v-if="item.building || item.target_date || item.expires_on" class="muted">
                {{ [item.building && '适用楼栋 ' + item.building, item.target_date && '办理日期 ' + item.target_date,
                    item.expires_on && '有效至 ' + item.expires_on].filter(Boolean).join(' · ') }}
              </p>
              <h4>标准问题</h4><p>{{ item.standard_question }}</p>
              <h4>正式补充说明原文</h4><p class="clarification-copy">{{ item.answer }}</p>
              <details v-if="item.citations?.length">
                <summary>查看公告原文背景</summary>
                <ul class="link-list">
                  <li v-for="citation in item.citations" :key="clarificationCitationKey(citation)">
                    <CitationLink :citation="citation" :current-id="notice.id" :version="notice.version" @locate="locate" />
                    <blockquote>{{ citation.text }}</blockquote>
                  </li>
                </ul>
              </details>
            </article>
          </div>
        </section>
        <FamilyFollow v-if="!notice.parent_notice_id" :key="notice.id"
          :notice-id="Number(notice.id)" :buildings="familyBuildings" />
      </article>
    </template>
  </div>
</template>

<script setup>
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { displayDate, fieldNames, localDate, remember, request, stored } from './communityApi'
import RecordedClarification from './RecordedClarification.vue'
import { citationKey, readMap } from './noticeState.mjs'
import CitationLink from './CitationLink.vue'
import ClarificationRequest from './ClarificationRequest.vue'
import CurrentGuide from './CurrentGuide.vue'
import VerifiedSpeech from './VerifiedSpeech.vue'
import NoticeChanges from './NoticeChanges.vue'
import FamilyFollow from './FamilyFollow.vue'
import NoticeHelpFaq from './NoticeHelpFaq.vue'
import { prepareHelp } from './residentHelp.mjs'
import { compareNoticeSnapshots, noticeSnapshotKey, readingMarker, readNoticeSnapshot } from './noticeChanges.mjs'
import { clarificationCitationKey, publicClarificationError, clarificationKey, clarificationLocation as clarificationLink, redactQuestion } from './clarificationState.mjs'
import './resident-design.css'
import './article-refinement.css'

const route = useRoute()
const notice = ref(null)
const loading = ref(true)
const unavailable = ref(false)
const pageError = ref('')
const readingHeading = ref(null)
const questionHeading = ref(null)
const evidenceHeading = ref(null)
const comparison = ref(compareNoticeSnapshots(null, null))
const highlighted = ref(null)
const copyStatus = ref('')
const shareUrl = ref('')
const citationOutdated = computed(() => Boolean(notice.value && route.query.version && Number(route.query.version) !== notice.value.version))
const sourceLink = computed(() => route.query.source === '1')
const evidenceOutdated = computed(() => Boolean(notice.value && sourceLink.value &&
  Number(route.query.version) !== notice.value.version))
const copyFallback = ref(false)
const building = ref('')
const date = ref(localDate())
const dateSelected = ref(false)
const buildings = ref([])
const familyBuildings = computed(() => [...new Set([
  ...buildings.value,
  ...(notice.value?.change_snapshot?.sources || []).flatMap(source => (source.fields || []).map(scope => scope.building)),
].filter(Boolean))])
const arrangements = ref(null)
const arrangementError = ref('')
const arrangementBusy = ref(false)
const question = ref('')
const questionInput = ref(null)
const submittedQuestion = ref('')
const seekHelp = ref(false)
const ruleHelp = ref(false)
const questionStatus = ref('')
const questionBusy = ref(false)
const answer = ref(null)
const stale = ref(false)
const clarifications = ref([])
const clarificationError = ref('')
const clarificationLinkMessage = ref('')
const highlightedClarification = ref(null)
const arrangementMessage = computed(() => {
  const messages = {
    select_building: '这条通知有多个批次，请选择具体楼栋，查看与你有关的安排。',
    unknown: '原文未说明所选楼栋或日期的办理安排。',
    no_rules: '这条通知还没有可查询的办理安排，你可以查看通知原文。',
    conflict: '有冲突的安排暂时无法确认。'
  }
  return arrangements.value?.message || messages[arrangements.value?.status] || '没有查到可显示的办理安排，请查看通知原文。'
})
let navigationController
let arrangementController
let questionController
let clarificationController
let visitBaseline

function cancelRequests() {
  navigationController?.abort()
  arrangementController?.abort()
  questionController?.abort()
  clarificationController?.abort()
}

onUnmounted(cancelRequests)

async function load(clearQuestion = false, fetchArrangements = true) {
  cancelRequests()
  const controller = new AbortController()
  navigationController = controller
  notice.value = null
  loading.value = true
  unavailable.value = false
  pageError.value = ''
  highlighted.value = null
  highlightedClarification.value = null
  clarifications.value = []
  clarificationError.value = ''
  clarificationLinkMessage.value = ''
  copyStatus.value = ''
  copyFallback.value = false
  arrangements.value = null
  buildings.value = []
  arrangementBusy.value = false
  arrangementError.value = ''
  questionBusy.value = false
  questionStatus.value = ''
  submittedQuestion.value = ''
  seekHelp.value = false
  answer.value = null
  stale.value = false
  if (clearQuestion) {
    visitBaseline = undefined
    question.value = ''
    building.value = ''
    date.value = localDate()
    dateSelected.value = false
  }

  try {
    const item = await request('/api/notices/' + route.params.id, { signal: controller.signal })
    if (controller.signal.aborted) return
    notice.value = item
    if (evidenceOutdated.value) return
    updateComparison(item)
    const read = readMap(stored('community-read-versions'))
    remember('community-read-versions', JSON.stringify({ ...read, [item.id]: item.version }))
  } catch (failure) {
    if (controller.signal.aborted) return
    unavailable.value = [404, 410].includes(failure.status)
    pageError.value = unavailable.value ? '你可以返回公告栏查看当前发布的通知。' : failure.message
  } finally {
    if (!controller.signal.aborted) loading.value = false
    if (!controller.signal.aborted && evidenceOutdated.value) {
      await nextTick()
      evidenceHeading.value?.focus()
    }
  }
  if (!controller.signal.aborted && notice.value) {
    if (fetchArrangements) loadArrangements()
    loadClarifications()
    if (sourceLink.value) await openSource()
    if (!controller.signal.aborted) selectLinkedParagraph()
  }
}

function updateComparison(item) {
  const snapshot = item.change_snapshot
  if (!snapshot || item.parent_notice_id || item.id !== snapshot.base_id) {
    comparison.value = compareNoticeSnapshots(null, null)
    return
  }
  const key = noticeSnapshotKey(snapshot.base_id)
  if (visitBaseline === undefined) visitBaseline = readNoticeSnapshot(stored(key))
  comparison.value = compareNoticeSnapshots(visitBaseline, snapshot)
  remember(key, JSON.stringify(readingMarker(snapshot)))
}

async function openSource() {
  await nextTick()
  readingHeading.value?.focus()
}

function openQuestion() {
  questionHeading.value?.focus()
}

async function loadArrangements() {
  arrangementController?.abort()
  const controller = new AbortController()
  arrangementController = controller
  arrangementError.value = ''
  arrangements.value = null
  arrangementBusy.value = true
  const selectedBuilding = building.value
  const params = new URLSearchParams({ date: date.value })
  if (building.value) params.set('building', building.value)
  try {
    const result = await request('/api/notices/' + notice.value.id + '/arrangements?' + params, { signal: controller.signal })
    if (controller.signal.aborted) return
    if (result.sources_signature !== notice.value.sources_signature) {
      stale.value = true
      arrangementError.value = '公告或相关更正已有更新，请刷新后查询。'
      questionController?.abort()
      questionBusy.value = false
      answer.value = null
      return
    }
    arrangements.value = { ...result, building: selectedBuilding }
    buildings.value = result.buildings || []
  } catch (failure) {
    if (controller.signal.aborted) return
    if ([404, 410].includes(failure.status)) load(false, false)
    else arrangementError.value = failure.message
  } finally {
    if (!controller.signal.aborted) arrangementBusy.value = false
  }
}

const answerStatuses = {
  model_unconfigured: '智能问答尚未配置。你仍可查看通知原文和已核准的办理安排。',
  model_unavailable: '智能问答暂时不可用。可稍后重试，或查阅通知原文。',
  invalid_evidence: '暂时无法核实答复依据，请查阅通知原文。',
  conflict: '相关安排有冲突，请联系社区工作人员核实。',
  select_building: '这条通知有多个批次。请先选择具体楼栋，再提问。',
  needs_clarification: '请确认办理日期和楼栋，并按实际情况选择后重新提问。',
  context_too_large: '通知原文过长，智能问答暂时无法处理。你仍可以查看原文。',
  redaction_required: '问题中可能有个人信息，请删除后再发送，或在下方预览脱敏问题。',
  unknown: '原文未说明所选楼栋或日期的办理安排。'
}

async function ask() {
  if (!notice.value || questionBusy.value) return
  submittedQuestion.value = ''
  seekHelp.value = false
  if (redactQuestion(question.value) !== question.value) {
    questionStatus.value = '问题中可能有个人信息，请删除后再发送，或在下方预览脱敏问题。'
    answer.value = null
    return
  }
  const controller = new AbortController()
  questionController = controller
  questionBusy.value = true
  seekHelp.value = false
  ruleHelp.value = false
  questionStatus.value = ''
  answer.value = null
  const current = notice.value
  const selectedBuilding = building.value
  submittedQuestion.value = question.value
  try {
    const result = await request('/api/notices/' + current.id + '/questions', {
      method: 'POST', signal: controller.signal,
      data: {
        question: submittedQuestion.value, version: current.version, sources_signature: current.sources_signature,
        building: building.value || undefined, target_date: dateSelected.value ? date.value : undefined
      }
    })
    if (controller.signal.aborted) return
    if (clarifications.value.length) loadClarifications(false)
    questionStatus.value = result.speech_token ? '' : answerStatuses[result.status] || ''
    if (!questionStatus.value) answer.value = { ...result, building: selectedBuilding }
    ruleHelp.value = !result.personal_status
    seekHelp.value = ['unknown', 'insufficient_evidence', 'unanswered', 'partial', 'conflict', 'clarification_conflict',
      'model_unavailable', 'model_unconfigured', 'invalid_evidence'].includes(result.status) ||
      result.correction_review_required === true
  } catch (failure) {
    if (controller.signal.aborted) return
    if ([404, 410].includes(failure.status)) {
      load()
    } else if (failure.status === 409) {
      stale.value = true
      questionStatus.value = '这条通知或相关更正已有更新。请刷新后再提问。'
    } else {
      questionStatus.value = answerStatuses[failure.data?.status] || failure.message
    }
  } finally {
    if (!controller.signal.aborted) questionBusy.value = false
  }
}

function continueQuestion() {
  question.value = ''
  submittedQuestion.value = ''
  answer.value = null
  questionStatus.value = ''
  seekHelp.value = false
  questionInput.value?.focus()
}

async function loadClarifications(checkLinked = true) {
  clarificationController?.abort()
  const controller = new AbortController()
  clarificationController = controller
  const current = notice.value
  const id = checkLinked ? route.query.clarification : undefined
  clarificationError.value = ''
  clarificationLinkMessage.value = ''
  try {
    const path = '/api/notices/' + current.id + '/clarifications'
    const version = route.query.version
    const result = await request(path, { signal: controller.signal })
    if (controller.signal.aborted) return
    clarifications.value = result.filter(item => Number(item.version) === Number(current.version))
    if (id && checkLinked) {
      const linkedMessage = await verifyClarification(path, id, version, current, controller.signal)
      if (!controller.signal.aborted) {
        if (Number(answer.value?.clarification?.id) === Number(id)) {
          answer.value = linkedMessage ? { ...answer.value, clarificationUnavailable: true, speech_token: null }
            : { ...answer.value, clarificationUnavailable: false }
        }
        locateClarification(id, version, linkedMessage)
      }
    }
  } catch (failure) {
    if (controller.signal.aborted) return
    clarifications.value = []
    clarificationError.value = publicClarificationError(failure.status)
    if (id && Number(answer.value?.clarification?.id) === Number(id)) {
      answer.value = { ...answer.value, clarificationUnavailable: true, speech_token: null }
    }
  }
}

async function verifyClarification(path, id, version, current, signal) {
  if (!/^\d{1,12}$/.test(String(id))) return publicClarificationError(404)
  if (version && Number(version) !== Number(current.version)) return publicClarificationError(409)
  clarifications.value = clarifications.value.filter(item => Number(item.id) !== Number(id))
  try {
    const item = await request(path + '/' + id, { signal })
    if (!signal.aborted && Number(item.notice_id) === Number(current.id) &&
      Number(item.version) === Number(current.version) && Number(item.id) === Number(id)) {
      clarifications.value = [...clarifications.value, item]
      return ''
    }
    return publicClarificationError(409)
  } catch (failure) {
    return publicClarificationError(failure.status)
  }
}

function backToAnswer() {
  const target = document.getElementById('notice-question-answer')
  target?.focus({ preventScroll: true })
  target?.scrollIntoView({ block: 'center' })
}

async function locateClarification(id, version, message) {
  const current = notice.value
  const matchingVersion = !version || Number(version) === Number(notice.value.version)
  const item = matchingVersion && clarifications.value.find(record => Number(record.id) === Number(id))
  highlightedClarification.value = item ? Number(item.id) : null
  clarificationLinkMessage.value = item ? '' : message
  await nextTick()
  if (current !== notice.value) return
  const target = document.getElementById(item ? clarificationKey(current.id, item.id) : 'clarifications-heading')
  target?.focus({ preventScroll: true })
  target?.scrollIntoView({ block: 'center' })
}

function reopenClarification(item) {
  if (Number(route.query.clarification) === item.id && Number(route.query.version) === item.version) loadClarifications()
}

async function locate(paragraph) {
  highlighted.value = Number(paragraph)
  await nextTick()
  const target = document.getElementById(citationKey(notice.value.id, notice.value.version, paragraph))
  target?.focus({ preventScroll: true })
  target?.scrollIntoView({ block: 'center' })
}

function selectLinkedParagraph() {
  const { version, paragraph } = route.query
  if (notice.value && Number(version) === notice.value.version &&
    notice.value.paragraphs.some(item => item.number === Number(paragraph))) locate(paragraph)
}

async function copyLink() {
  shareUrl.value = new URL(route.path, location.origin).href
  try {
    await navigator.clipboard.writeText(shareUrl.value)
    copyStatus.value = '链接已复制。'
  } catch {
    copyFallback.value = true
    copyStatus.value = '可选择下方链接并复制。'
  }
}

watch(() => route.params.id, () => load(true), { immediate: true })
watch([readingHeading, () => route.hash], ([heading, hash]) => {
  if (hash === '#notice-listening-action' && document.activeElement === document.body) heading?.focus()
}, { flush: 'post' })
watch(() => route.query, async (_query, previous) => {
  if (!notice.value) return
  if (evidenceOutdated.value) {
    await nextTick()
    evidenceHeading.value?.focus()
    return
  }
  if (previous.source === '1' && Number(previous.version) !== notice.value.version) {
    load()
    return
  }
  if (sourceLink.value) await openSource()
  selectLinkedParagraph()
  if (notice.value && route.query.clarification) loadClarifications()
})
watch([building, date], () => {
  arrangementController?.abort()
  questionController?.abort()
  arrangements.value = null
  answer.value = null
  seekHelp.value = false
  arrangementError.value = ''
  questionStatus.value = ''
  arrangementBusy.value = false
  questionBusy.value = false
}, { flush: 'sync' })
watch(dateSelected, () => {
  questionController?.abort()
  questionBusy.value = false
  questionStatus.value = ''
  answer.value = null
  seekHelp.value = false
}, { flush: 'sync' })
</script>
