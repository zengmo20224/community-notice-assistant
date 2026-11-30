<template>
  <section id="senior-brief-review" class="form-block form-stack senior-review" aria-labelledby="senior-brief-heading">
    <div class="inline-heading">
      <h3 id="senior-brief-heading">适老简版核准</h3>
      <button type="button" class="secondary" :disabled="busy" @click="load">刷新状态</button>
    </div>
    <p v-if="resultMessage" class="callout" role="status">{{ resultMessage }}</p>
    <p v-if="error" class="callout error" role="alert">{{ error }}</p>
    <p v-if="!brief && busy" class="muted" role="status">正在读取适老简版…</p>
    <template v-if="brief">
      <div class="review-state" role="status">
        <span class="tag">通稿第 {{ brief.version }} 版</span>
        <strong>{{ reviewState[brief.status] || '待整理' }}</strong>
        <p class="muted">{{ brief.message }}</p>
      </div>
      <section v-if="!editing && brief.preview_text" aria-label="长辈首播预览">
        <h4>{{ brief.status === 'pending_review' ? '核准后，长辈会听到' : '长辈会听到' }}</h4>
        <p v-for="(line, index) in brief.preview_text.split('\n')" :key="index">{{ line }}</p>
      </section>
      <ol v-if="!editing && brief.points?.length" class="paragraphs">
        <li v-for="(point, index) in brief.points" :key="index">
          <p class="review-point">{{ point.text }}</p>
          <blockquote>依据原句：{{ point.quote }}</blockquote>
          <p v-if="point.review_status" class="muted">{{ sourceFallbackMessage(point) || pointReview[point.review_status] }}</p>
          <p v-if="point.proposed_text && point.proposed_text !== point.text" class="muted">
            AI 建议用语：{{ point.proposed_text }}
          </p>
          <ul v-if="point.checks" class="brief-checks" aria-label="AI 核对结果">
            <li v-for="(label, field) in dimensions" :key="field">
              {{ label }} · {{ checkState[point.checks[field]] || '待核对' }}
            </li>
          </ul>
          <details v-for="citation in point.citations" :key="citation.paragraph" class="review-evidence">
            <summary>核对原文第 {{ citation.paragraph }} 段</summary>
            <blockquote>{{ citation.text }}</blockquote>
            <RouterLink :to="{ path: '/notices/' + noticeId, query: { version: brief.version, paragraph: citation.paragraph, source: '1' } }" target="_blank" rel="noopener">在完整通稿中定位第 {{ citation.paragraph }} 段</RouterLink>
          </details>
        </li>
      </ol>
      <div v-if="!editing && brief.status === 'pending_review'" class="form-stack">
        <RouterLink :to="'/notices/' + noticeId" target="_blank" rel="noopener">查看完整正式通稿</RouterLink>
        <label class="check-label">
          <input v-model="verified" type="checkbox" :disabled="busy">
          我已核对完整通稿及引用的段落，确认适用对象、日期、数量、限制和例外完整准确。
        </label>
      </div>
      <div v-if="editing" class="form-stack">
        <p class="muted">每条简版关联一条原句。请保留数字、适用范围、限制、选择和例外，写好后保存草案并核准。</p>
        <div v-for="(row, index) in draft" :key="row.key" class="form-block form-stack">
          <label>原文依据
            <select v-model="row.sourceIndex" :disabled="busy" @change="applySource(row)">
              <option :value="-1" disabled>请选择原文句子</option>
              <option v-for="(sentence, sourceIndex) in brief.source_sentences" :key="sourceIndex" :value="sourceIndex" :disabled="sourceAlreadySelected(draft, row, sourceIndex)">
                第 {{ sentence.paragraph }} 段 · {{ sentence.quote.slice(0, 70) }}
              </option>
            </select>
          </label>
          <p v-if="row.sourceIndex >= 0">{{ brief.source_sentences[row.sourceIndex].quote }}</p>
          <label>适老短句<textarea v-model.trim="row.text" rows="2" :maxlength="Math.max(500, brief.source_sentences[row.sourceIndex]?.quote.length || 0)" :disabled="busy" /></label>
          <button v-if="row.sourceIndex >= 0" type="button" class="text-button" :disabled="busy" @click="applySource(row)">用原文播报</button>
          <button type="button" class="text-button" :disabled="busy" @click="draft.splice(index, 1)">移除此要点</button>
        </div>
        <label class="check-label">
          <input v-model="confirmedWording" type="checkbox" :disabled="busy">
          我已逐条对照原文，确认这次改写保留时间、地点、材料、对象、条件和例外。
        </label>
        <div class="form-actions">
          <button type="button" class="secondary" :disabled="busy || !canAddBriefPoint(draft, brief.source_sentences)" @click="addPoint">添加要点</button>
          <button type="button" class="primary" :disabled="busy || !canSave" @click="save">保存适老草案</button>
          <button type="button" class="secondary" :disabled="busy" @click="editing = false">取消</button>
        </div>
      </div>
      <form v-if="!editing && brief.status === 'approved' && priorApprovals.length" class="form-stack" @submit.prevent="publishCorrection">
        <h4>纠正此前的播报</h4>
        <p class="muted">仅用于可能导致居民办错的内容。调整口吻时，核准新版即可。</p>
        <label>需要纠正的旧播报
          <select v-model="priorAttempt" :disabled="busy" required>
            <option value="" disabled>选择旧播报内容</option>
            <option v-for="previous in priorApprovals" :key="previous.attempt" :value="previous.attempt">
              {{ previous.speech_text.slice(0, 65) }} · {{ previous.attempt.slice(0, 8) }}
            </option>
          </select>
        </label>
        <blockquote v-if="selectedPrior">{{ selectedPrior.speech_text }}</blockquote>
        <label>之前哪里说错了<textarea v-model.trim="whatWasWrong" rows="2" maxlength="240" :disabled="busy" required /></label>
        <label>现在应该怎么做
          <select v-model="currentInstruction" :disabled="busy" required>
            <option :value="-1" disabled>选择已核准的当前做法</option>
            <option v-for="(point, index) in brief.points" :key="index" :value="index">
              原文第 {{ point.citations[0].paragraph }} 段 · {{ point.text }}
            </option>
          </select>
        </label>
        <button type="submit" class="primary" :disabled="busy || !selectedPrior || !whatWasWrong || !selectedInstruction">发布纠错播报</button>
      </form>
      <div v-if="!editing" class="form-actions">
        <button v-if="brief.status === 'pending_review'" type="button" class="primary" :disabled="busy || !verified" @click="change('approve')">核准并公开适老简版</button>
        <button v-if="brief.status === 'approved'" type="button" class="secondary" :disabled="busy" @click="change('retry')">用 DeepSeek 重新生成口语简版</button>
        <button v-else-if="brief.can_retry" type="button" class="secondary" :disabled="busy" @click="change('retry')">重新生成适老简版</button>
        <button v-if="brief.source_sentences?.length" type="button" class="secondary" :disabled="busy" @click="edit">人工整理</button>
      </div>
    </template>
  </section>
</template>

<script>
const reviewDimensions = ['time', 'place', 'materials', 'audience', 'conditions']
const clearResults = new Set(['consistent', 'verified', 'not_applicable'])

export function briefPointLimit(sources) {
  return Math.max(12, sources.length)
}

export function sourceAlreadySelected(rows, currentRow, sourceIndex) {
  return rows.some(row => row !== currentRow && row.sourceIndex === sourceIndex)
}

export function canAddBriefPoint(rows, sources) {
  return rows.length < briefPointLimit(sources) && rows.length < sources.length
}

export function createBriefDraft(points, sources, nextKey) {
  if (points.length) {
    return points.map(point => ({
      key: nextKey(), text: point.text,
      sourceIndex: sources.findIndex(source =>
        source.paragraph === point.citations[0].paragraph && source.quote === point.quote)
    }))
  }
  return sources.flatMap((source, sourceIndex) =>
    source.required ? [{ key: nextKey(), sourceIndex, text: source.quote }] : [])
}

export function validBriefDraft(rows, sources) {
  if (!rows.length || rows.length > briefPointLimit(sources)) return false
  const selected = new Set(rows.map(row => row.sourceIndex))
  return selected.size === rows.length &&
    rows.every(row => {
      const source = sources[row.sourceIndex]
      return source && row.text.trim() && (row.text.length <= 500 || row.text === source.quote)
    }) &&
    sources.every((source, index) => !source.required || selected.has(index))
}

export function sourceFallbackMessage(point) {
  if (point.review_status !== 'source_fallback' ||
      !reviewDimensions.every(dimension => clearResults.has(point.checks?.[dimension]))) return ''
  return 'AI 分项核对均通过或不涉及，系统复核未通过，本句使用原文。'
}
</script>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { request } from './communityApi'

const props = defineProps({ noticeId: { type: Number, required: true } })
const brief = ref(null)
const verified = ref(false)
const confirmedWording = ref(false)
const busy = ref(false)
const error = ref('')
const resultMessage = ref('')
const reviewState = {
  pending: '正在生成适老简版',
  pending_review: '待逐条核准',
  approved: '适老简版已公开'
}
const editing = ref(false)
const draft = ref([])
const dimensions = { time: '时间', place: '地点', materials: '材料', audience: '对象', conditions: '条件与例外' }
const checkState = { consistent: '通过', verified: '通过', not_applicable: '不涉及', uncertain: '有疑点', unavailable: '无法核对' }
const pointReview = { verified: 'AI 已核对，保留口语', source_fallback: '使用原句播报', staff_confirmed: '已人工核对用语' }
const canSave = computed(() => confirmedWording.value && validBriefDraft(draft.value, brief.value.source_sentences))
const priorAttempt = ref('')
const whatWasWrong = ref('')
const currentInstruction = ref(-1)
const priorApprovals = computed(() => brief.value?.prior_approvals || [])
const selectedPrior = computed(() => priorApprovals.value.find(previous => previous.attempt === priorAttempt.value))
const selectedInstruction = computed(() => brief.value?.points?.[currentInstruction.value])
let sequence = 0
let timer
let disposed = false

function endpoint(suffix = '') {
  return '/api/staff/notices/' + props.noticeId + '/senior-brief' + suffix
}

function schedule() {
  clearTimeout(timer)
  if (!disposed && brief.value?.status === 'pending') timer = setTimeout(load, 2000)
}

async function load() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const current = await request(endpoint(), { staff: true })
    if (current.attempt !== brief.value?.attempt) {
      verified.value = false
      editing.value = false
      priorAttempt.value = ''
      whatWasWrong.value = ''
      currentInstruction.value = -1
    }
    brief.value = current
    schedule()
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

function edit() {
  const { points, source_sentences } = brief.value
  draft.value = createBriefDraft(points, source_sentences, () => sequence++)
  if (!draft.value.length) addPoint()
  editing.value = true
  verified.value = false
  confirmedWording.value = false
}

function addPoint() {
  if (!canAddBriefPoint(draft.value, brief.value.source_sentences)) return
  draft.value.push({ key: sequence++, sourceIndex: -1, text: '' })
}

function applySource(row) {
  row.text = brief.value.source_sentences[row.sourceIndex].quote
}

async function save() {
  if (busy.value || !canSave.value) return
  const { version, attempt, source_sentences } = brief.value
  const points = draft.value.map(row => {
    const { paragraph, quote } = source_sentences[row.sourceIndex]
    return { paragraph, quote, text: row.text }
  })
  busy.value = true
  error.value = ''
  try {
    brief.value = await request(endpoint(), { staff: true, method: 'PUT', data: { version, attempt, points, confirm_wording: true } })
    resultMessage.value = '适老草案已保存，请对照引用逐条核对后核准。'
    editing.value = false
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

async function publishCorrection() {
  if (busy.value || !selectedPrior.value || !whatWasWrong.value || !selectedInstruction.value) return
  busy.value = true
  error.value = ''
  resultMessage.value = ''
  try {
    await request(endpoint('/correction'), { staff: true, method: 'POST', data: {
      version: brief.value.version, attempt: brief.value.attempt, prior_attempt: priorAttempt.value,
      what_was_wrong: whatWasWrong.value, current_instruction: selectedInstruction.value.text,
      source_paragraph: selectedInstruction.value.citations[0].paragraph,
    } })
    resultMessage.value = '纠错已发布。听过这版旧播报的居民会优先听到纠错。'
    priorAttempt.value = ''
    whatWasWrong.value = ''
    currentInstruction.value = -1
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

async function change(action) {
  if (busy.value || !brief.value) return
  clearTimeout(timer)
  resultMessage.value = ''
  busy.value = true
  error.value = ''
  try {
    const result = await request(endpoint('/' + action), {
      staff: true,
      method: 'POST',
      data: {
        version: brief.value.version, attempt: brief.value.attempt, verified: verified.value,
        ...(action === 'retry' && brief.value.status === 'approved' ? { regenerate: true } : {}),
      },
    })
    if (action === 'approve') brief.value = result
    verified.value = false
    resultMessage.value = action === 'approve'
      ? '适老简版已核准并公开，居民可以查看。'
      : '已提交重新生成。生成后可在此核准。'
  } catch (failure) {
    error.value = failure.message
    return
  } finally {
    busy.value = false
  }
  if (!disposed && action === 'retry') await load()
}

onMounted(load)
onUnmounted(() => {
  disposed = true
  clearTimeout(timer)
})
</script>

<style scoped>
.brief-checks {
  display: flex;
  flex-wrap: wrap;
  gap: .35rem 1rem;
  padding: 0;
  list-style: none;
}
</style>


