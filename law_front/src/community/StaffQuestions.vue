<template>
  <div class="staff-workspace">
    <StaffHeader title="居民疑问" />
    <section class="inbox-overview" aria-labelledby="inbox-overview-heading">
      <div class="inline-heading">
        <h2 id="inbox-overview-heading">公告澄清队列</h2>
        <div class="form-actions">
          <a href="#staff-help">查看站内求助</a>
          <button type="button" class="secondary" :disabled="busy" @click="reload">刷新列表</button>
        </div>
      </div>
      <div class="inbox-summary" role="group" aria-label="按处理状态筛选">
        <button v-for="item in overviewTabs" :key="item.status" type="button"
          :aria-pressed="filter === item.status" aria-controls="request-results" @click="filter = item.status">
          <span>{{ item.label }}</span>
          <strong aria-hidden="true">{{ loaded ? inbox.counts[item.status] : '—' }}</strong>
          <span v-if="loaded" class="sr-only">{{ inbox.counts[item.status] }} 条</span>
        </button>
      </div>
      <div class="inbox-links">
        <button type="button" class="primary" :disabled="busy || !inbox.counts.pending" @click="openNext">处理第一条待办</button>
        <button type="button" class="text-button" :aria-pressed="filter === 'all'" @click="filter = 'all'">全部<span v-if="loaded"> {{ inbox.counts.all }} 条</span></button>
        <button type="button" class="text-button" :aria-pressed="filter === 'inactive'" @click="filter = 'inactive'">已失效或撤下<span v-if="loaded"> {{ inbox.counts.inactive }} 条</span></button>
      </div>
    </section>
    <div class="staff-grid">
      <aside id="request-results" class="panel staff-sidebar" aria-labelledby="requests-heading">
        <h2 id="requests-heading">疑问列表</h2>
        <p class="muted inbox-result" aria-live="polite">{{ resultLabel }}</p>
        <p v-if="loaded && !shown.length" class="muted">此筛选下没有疑问。</p>
        <ul v-else class="staff-list">
          <li v-for="row in shown" :key="row.id">
            <button type="button" :aria-current="row.id === current?.id ? 'true' : undefined" :disabled="busy" @click="select(row)">
              <strong>{{ row.question }}</strong>
              <small>#{{ row.id }} · {{ rowLabel(row) }}</small>
              <small>{{ row.notice_title }}</small>
            </button>
          </li>
        </ul>
      </aside>
      <section class="panel staff-editor form-stack" aria-labelledby="clarification-editor">
        <h2 id="clarification-editor" ref="editorHeading" tabindex="-1">处理居民疑问<span v-if="current"> #{{ current.id }}</span></h2>
        <p v-if="message" class="callout" role="status">{{ message }}</p>
        <p v-if="error" class="callout error" role="alert">{{ error }}
          <RouterLink v-if="loginExpired" to="/staff/login" target="_blank" rel="noopener">在新标签页重新登录</RouterLink>
        </p>
        <p v-if="busy" class="muted" role="status">正在处理…</p>
        <p v-if="!current && !busy" class="muted">从列表选择一条疑问，查看办事条件和处理进度。</p>
        <template v-if="current">
          <div class="callout">
            <h3>居民提交的脱敏问题</h3>
            <p class="clarification-copy">{{ current.question }}</p>
            <p class="muted">此问题仅在工作人员工作台显示。</p>
            <p>{{ current.notice_title }} · 第 {{ current.version }} 版 · {{ rowLabel(current) }}</p>
            <p class="muted">{{ current.building || '不限楼栋' }} · {{ current.target_date || '不限办理日期' }} · 已归并 {{ current.merged_count || 0 }} 条</p>
            <button v-if="mergedTarget" type="button" class="text-button" :disabled="busy" @click="select(mergedTarget)">查看归并后的疑问 #{{ mergedTarget.id }}</button>
          </div>
          <p v-if="current.reissued_from_id" class="callout">这条说明由已撤回的 #{{ current.reissued_from_id }} 重新拟定。</p>
          <p v-if="current.eligible === false" class="callout" role="status">原通知或相关依据已有更新，不能继续归并或发布这条疑问。</p>
          <p v-if="current.expired && current.status === 'published'" class="callout" role="status">这条澄清已到期，居民无法查看或在问答中引用。</p>
          <p v-else-if="current.expired && canEdit" class="callout" role="status">澄清有效期已过。若要发布，请先更新或清空有效期。</p>
          <form class="staff-editor-section form-stack" @submit.prevent="saveDisposition">
            <fieldset class="form-stack" :disabled="busy">
              <h3>分流与处理记录</h3>
              <p class="muted">采纳依据和处置结果仅供工作人员查看。至少填写一项。</p>
              <label>问题类型
                <select v-model="disposition.category" required>
                  <option value="">选择处理方式</option>
                  <option v-for="(label, key) in dispositionLabels" :key="key" :value="key">{{ label }}</option>
                </select>
              </label>
              <label>采纳依据<textarea v-model.trim="disposition.basis" maxlength="1000" rows="2"></textarea></label>
              <label>处置结果<textarea v-model.trim="disposition.result" maxlength="1000" rows="2"></textarea></label>
              <button type="submit" class="secondary" :disabled="!disposition.category || !(disposition.basis || disposition.result)">保存处理记录</button>
              <div v-if="current.disposition && !dispositionDirty" class="form-actions">
                <RouterLink v-if="current.disposition.category === 'unclear_expression'"
                  :to="{ name: 'StaffDesk', query: { notice: current.notice_id, action: 'explanation' } }">打开通知，修改通俗解读</RouterLink>
                <button v-if="current.disposition.category === 'missing_rule' && canEdit"
                  type="button" class="text-button" @click="focusClarification">编写公开澄清</button>
                <RouterLink v-if="current.disposition.category === 'conflicting_arrangements'"
                  :to="{ name: 'StaffDesk', query: { notice: current.notice_id, action: 'correction' } }">发起局部更正</RouterLink>
              </div>
            </fieldset>
          </form>
          <form v-if="canEdit && candidates.length" class="staff-editor-section form-stack" @submit.prevent="merge">
            <h3>归并同类疑问</h3>
            <p class="muted">请选择针对同一办理条件、可使用同一答复的疑问。</p>
            <label>归并到本条的疑问
              <select v-model="sourceId" required :disabled="busy">
                <option value="">选择疑问</option>
                <option v-for="row in candidates" :key="row.id" :value="row.id">#{{ row.id }} · {{ row.question }}</option>
              </select>
            </label>
            <button type="submit" class="secondary" :disabled="busy || !sourceId">归并同类疑问</button>
          </form>

          <form v-if="canDraftClarification" ref="editor" class="staff-editor-section form-stack" @submit.prevent="saveDraft">
            <fieldset class="form-stack" :disabled="busy">
              <h3>编写公开澄清</h3>
              <p class="muted">标题、标准问题、公开答复及所选原文依据会向居民公开。请检查文案中的个人信息。</p>
              <label>澄清标题<input ref="clarificationTitle" v-model.trim="form.title" required maxlength="160"></label>
              <label>标准问题<textarea v-model.trim="form.standard_question" rows="2" required maxlength="500"></textarea></label>
              <label>公开答复<textarea v-model.trim="form.answer" rows="5" required maxlength="2000" aria-describedby="clarification-date-help"></textarea></label>
              <p id="clarification-date-help" class="muted">涉及日期时请写明年月日，避免使用「今天」「明天」等会随时间变化的说法。</p>
              <label>澄清有效期（可留空）<input v-model="form.expires_on" type="date"></label>
              <div class="form-block form-stack">
                <h4>核对公告原文依据</h4>
                <p v-if="!busy && !options.length" class="muted">当前范围没有可引用的段落。办理安排须有明确的适用楼栋和日期，且公告依据有效。</p>
                <label>原文依据
                  <select v-model="selectedCitation">
                    <option value="">选择公告段落</option>
                    <option v-for="item in availableCitations" :key="item.key" :value="item.key">{{ item.title }} · 第 {{ item.paragraph }} 段 · {{ item.text }}</option>
                  </select>
                </label>
                <button type="button" class="secondary" :disabled="!selectedCitation || form.citations.length >= 12" @click="addCitation">添加依据</button>
                <ul v-if="form.citations.length" class="link-list">
                  <li v-for="item in form.citations" :key="clarificationCitationKey(item)">
                    <CitationLink :citation="item" />
                    <blockquote>{{ item.text }}</blockquote>
                    <button type="button" class="text-button" @click="removeCitation(item)">删除这条依据</button>
                  </li>
                </ul>
              </div>
              <p v-if="current.reissued_from_id && !readyForApproval" class="muted">请先保存重拟草稿，再核对并发布。</p>
              <label class="check-label"><input v-model="approved" type="checkbox" :disabled="!readyForApproval"> 我已核准公开文案与原文依据</label>
              <div class="form-actions">
                <button type="submit" class="secondary">保存澄清草稿</button>
                <button type="button" class="primary" :disabled="!readyForApproval || !approved || !form.citations.length" @click="publish">正式发布澄清</button>
              </div>
            </fieldset>
          </form>
          <div v-else-if="current.title" class="form-stack">
            <h3>{{ current.title }}</h3>
            <p class="clarification-copy">{{ current.standard_question }}</p>
            <p class="clarification-copy">{{ current.answer }}</p>
            <div v-if="current.status === 'published'" class="form-actions">
              <RouterLink v-if="inboxStatus(current) === 'published'" :to="publicLink">打开公开澄清</RouterLink>
              <button type="button" class="danger" :disabled="busy" @click="withdraw">撤下澄清</button>
            </div>
            <div v-if="current.status === 'withdrawn' && (current.reissued_to_id || current.eligible !== false)" class="form-actions">
              <button type="button" class="secondary" :disabled="busy" @click="openReissue">
                {{ current.reissued_to_id ? '查看重拟记录' : '重拟正式补充说明' }}
              </button>
            </div>
          </div>
        </template>
      </section>
    </div>
    <StaffHelp id="staff-help" @open-clarification="openGroupClarification" />
  </div>
</template>

<script setup>
import StaffHeader from './StaffHeader.vue'
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import CitationLink from './CitationLink.vue'
import StaffHelp from './StaffHelp.vue'
import { request } from './communityApi'
import { citationOptions, clarificationCitationKey, isUnresolved, mergeCandidates } from './clarificationState.mjs'
import { clarificationReadyForApproval, filterInbox, inboxOverview, inboxStatus } from './staffInbox.mjs'

const base = '/api/staff/clarification-requests'
const labels = { all: '全部疑问', pending: '待处理', draft: '草稿', published: '已公开', withdrawn: '已撤下', merged: '已归并', inactive: '已失效或撤下' }
const overviewTabs = ['pending', 'draft', 'merged', 'published'].map(status => ({ status, label: labels[status] }))
const rows = ref([])
const loaded = ref(false)
const filter = ref('all')
const inbox = computed(() => inboxOverview(rows.value))
const shown = computed(() => filterInbox(inbox.value, filter.value))
const resultLabel = computed(() => loaded.value ? labels[filter.value] + ' · ' + shown.value.length + ' 条' : '等待加载疑问')
const editorHeading = ref(null)
const current = ref(null)
const form = ref(null)
const dispositionLabels = { unclear_expression: '表达难懂', missing_rule: '缺少规定', conflicting_arrangements: '安排矛盾' }
const emptyDisposition = () => ({ category: '', basis: '', result: '' })
const disposition = ref(emptyDisposition())
const savedDisposition = ref(JSON.stringify(disposition.value))
const clarificationTitle = ref(null)
const options = ref([])
const sourceId = ref('')
const selectedCitation = ref('')
const approved = ref(false)
const editor = ref(null)
const busy = ref(false)
const error = ref('')
const message = ref('')
const loginExpired = ref(false)
const saved = ref('')
const canEdit = computed(() => isUnresolved(current.value) && current.value.eligible !== false)
const canDraftClarification = computed(() => canEdit.value &&
  (!current.value.disposition || current.value.disposition.category === 'missing_rule'))
const dispositionDirty = computed(() => JSON.stringify(disposition.value) !== savedDisposition.value)
const candidates = computed(() => mergeCandidates(rows.value, current.value))
const mergedTarget = computed(() => rows.value.find(row => row.id === current.value?.merged_into_id))
const dirty = computed(() => Boolean(form.value) && JSON.stringify(form.value) !== saved.value)
const readyForApproval = computed(() => clarificationReadyForApproval(current.value, dirty.value))
const availableCitations = computed(() => options.value.filter(item => !form.value.citations.some(citation =>
  clarificationCitationKey(citation) === item.key)))
const publicLink = computed(() => ({
  name: 'NoticeDetail', params: { id: current.value.notice_id },
  query: { version: current.value.version, clarification: current.value.id }
}))

function staff(path = '', options = {}) {
  return request(base + path, { ...options, staff: true })
}

async function operation(callback) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  loginExpired.value = false
  try {
    await callback()
  } catch (failure) {
    loginExpired.value = failure.status === 401
    const errors = {
      401: '登录已过期。重新登录后可返回继续。',
      403: '此账号没有处理居民疑问的权限。',
      409: '疑问、通知依据或发布状态已有更新。请保留编辑文字，再刷新列表核对。'
    }
    error.value = [409, 422].includes(failure.status) && failure.message
      ? [errors[failure.status], failure.message].filter(Boolean).join(' ')
      : errors[failure.status] || (failure.status ? failure.message : '暂时无法连接社区服务，请重试。')
  } finally {
    busy.value = false
  }
}

function loadForm(row) {
  current.value = row
  form.value = row ? {
    title: row.title || '', standard_question: row.standard_question || (row.reissued_from_id ? row.question : ''), answer: row.answer || '',
    expires_on: row.expires_on || '', citations: row.citations || []
  } : null
  saved.value = JSON.stringify(form.value)
  const previous = row?.disposition
  disposition.value = previous ? { category: previous.category, basis: previous.basis, result: previous.result } : emptyDisposition()
  savedDisposition.value = JSON.stringify(disposition.value)
  sourceId.value = ''
  selectedCitation.value = ''
  approved.value = false
  options.value = []
}

async function loadCitations() {
  if (!canEdit.value) return
  const row = current.value
  const path = '/api/notices/' + row.notice_id
  const notice = await request(path)
  if (notice.version !== row.version || notice.sources_signature !== row.sources_signature) {
    throw Object.assign(new Error('原通知或补充更正已更新。'), { status: 409 })
  }
  const root = notice.parent_notice_id ? await request('/api/notices/' + notice.parent_notice_id) : notice
  const corrections = await Promise.all((root.corrections || [])
    .map(item => item.id === notice.id ? notice : request('/api/notices/' + item.id)))
  const params = new URLSearchParams({ building: row.building || '', date: row.target_date || '' })
  const arrangements = row.building && row.target_date ? await request(path + '/arrangements?' + params) : null
  const matched = arrangements?.status === 'matched' && arrangements.sources_signature === row.sources_signature
  options.value = citationOptions([root, ...corrections], matched ? arrangements.rows : [])
}

function allowSwitch() {
  return (!dirty.value && !dispositionDirty.value) || window.confirm('有未保存的处理记录或公开澄清。确定重新读取？')
}

function rowLabel(row) {
  if (inboxStatus(row) !== 'inactive') return labels[row.status]
  if (row.status === 'withdrawn') return labels.withdrawn
  return row.expired ? '已到期' : '已失效'
}

function reload() {
  if (!allowSwitch()) return
  return operation(async () => {
    rows.value = await staff()
    loaded.value = true
    loadForm(rows.value.find(row => row.id === current.value?.id) || null)
    await loadCitations()
  })
}

function select(row, nextFilter) {
  if (row.id === current.value?.id) {
    if (nextFilter) filter.value = nextFilter
    editorHeading.value?.focus()
    return
  }
  if (!allowSwitch()) return
  return operation(async () => {
    if (nextFilter) filter.value = nextFilter
    loadForm(row)
    await nextTick()
    editorHeading.value?.focus()
    await loadCitations()
  })
}

function openNext() {
  const [next] = filterInbox(inbox.value, 'pending')
  if (next) select(next, 'pending')
}

function openGroupClarification(id) {
  if (!allowSwitch()) return
  return operation(async () => {
    rows.value = await staff()
    const row = rows.value.find(record => Number(record.id) === id)
    if (!row) throw new Error('暂时找不到正式补充说明记录，请刷新后重试。')
    filter.value = 'all'
    loadForm(row)
    await nextTick()
    editorHeading.value?.focus()
    editorHeading.value?.scrollIntoView({ block: 'start' })
    await loadCitations()
  })
}

function addCitation() {
  const item = availableCitations.value.find(citation => citation.key === selectedCitation.value)
  if (!item) return
  const { key, ...citation } = item
  form.value = { ...form.value, citations: [...form.value.citations, citation] }
  selectedCitation.value = ''
}

function removeCitation(item) {
  form.value = { ...form.value, citations: form.value.citations.filter(citation => citation !== item) }
}

async function persist() {
  const data = {
    ...form.value,
    citations: form.value.citations.map(({ notice_id, version, paragraph, text }) => ({ notice_id, version, paragraph, text })),
    expected_revision: current.value.revision
  }
  const row = await staff('/' + current.value.id + '/draft', { method: 'PUT', data })
  current.value = row
  saved.value = JSON.stringify(form.value)
  rows.value = rows.value.map(item => item.id === row.id ? row : item)
}

function focusClarification() {
  clarificationTitle.value?.focus()
}

function saveDisposition() {
  return operation(async () => {
    const row = await staff('/' + current.value.id + '/disposition', {
      method: 'PUT',
      data: { ...disposition.value, expected_revision: current.value.revision }
    })
    current.value = row
    savedDisposition.value = JSON.stringify(disposition.value)
    rows.value = rows.value.map(item => item.id === row.id ? row : item)
    message.value = '处理记录已保存。'
  })
}

function saveDraft() {
  return operation(async () => {
    await persist()
    message.value = '澄清草稿已保存。'
  })
}

function publish() {
  if (!readyForApproval.value || !approved.value || !form.value.citations.length || !editor.value.reportValidity()) return
  return operation(async () => {
    if (dirty.value || current.value.status === 'pending') await persist()
    await transition('publish')
    message.value = '澄清已正式发布，居民可以查看原文。'
  })
}

function withdraw() {
  if (!window.confirm('撤下后，居民将无法查看或在问答中引用这条澄清。确定撤下？')) return
  return operation(async () => {
    await transition('withdraw')
    message.value = '澄清已撤下。'
  })
}

function openReissue() {
  if (!allowSwitch()) return
  return operation(async () => {
    const predecessor = current.value
    let row
    if (predecessor.reissued_to_id) {
      rows.value = await staff()
      row = rows.value.find(item => item.id === predecessor.reissued_to_id)
      if (!row) {
        error.value = '暂时找不到重拟记录，请刷新后重试。'
        return
      }
    } else {
      row = await staff('/' + predecessor.id + '/reissue', {
        method: 'POST', data: { expected_revision: predecessor.revision }
      })
      rows.value = [row, ...rows.value.filter(item => item.id !== row.id).map(item =>
        item.id === predecessor.id ? { ...item, reissued_to_id: row.id } : item)]
    }
    filter.value = 'all'
    loadForm(row)
    await nextTick()
    editorHeading.value?.focus()
    editorHeading.value?.scrollIntoView({ block: 'start' })
    await loadCitations()
  })
}

async function transition(action) {
  const row = await staff('/' + current.value.id + '/' + action, {
    method: 'POST', data: { expected_revision: current.value.revision }
  })
  loadForm(row)
  rows.value = rows.value.map(item => item.id === row.id ? row : item)
}

function merge() {
  const source = candidates.value.find(row => row.id === sourceId.value)
  if (!source) return
  return operation(async () => {
    const destination = await staff('/' + current.value.id + '/merge', {
      method: 'POST',
      data: {
        expected_revision: current.value.revision, source_id: source.id, source_expected_revision: source.revision
      }
    })
    current.value = destination
    sourceId.value = ''
    approved.value = false
    rows.value = await staff()
    message.value = '同类疑问已归并。'
  })
}

watch(form, () => { approved.value = false }, { deep: true, flush: 'sync' })
onMounted(reload)
</script>

