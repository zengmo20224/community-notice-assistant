<template>
  <div class="staff-workspace">
    <StaffHeader title="通知发布台">
      <button type="button" class="secondary" @click="logout">退出登录</button>
    </StaffHeader>
    <div class="staff-grid">
      <aside class="panel staff-sidebar" aria-labelledby="managed-heading">
        <div class="inline-heading staff-list-heading">
          <h2 id="managed-heading">通知列表</h2>
          <button type="button" class="primary" :disabled="busy" @click="newDraft">新建通知</button>
        </div>
        <form class="form-stack" @submit.prevent="applyNoticeFilter">
          <label>搜索标题<input v-model.trim="noticeTitle" maxlength="160" type="search"></label>
          <label>通知状态<select v-model="noticeStatus">
            <option value="">全部状态</option>
            <option value="0">草稿</option>
            <option value="1">已发布</option>
            <option value="2">有待发布修改</option>
            <option value="3">已撤回</option>
          </select></label>
          <button class="secondary" type="submit" :disabled="listBusy">筛选</button>
        </form>
        <p v-if="listError" role="alert" class="callout error">{{ listError }} <button type="button" class="text-button" @click="loadList()">重试</button></p>
        <p v-if="listBusy" role="status" class="muted">正在读取通知…</p>
        <p v-else-if="!notices.length" class="muted">暂无通知。</p>
        <ul v-else class="staff-list">
          <li v-for="item in notices" :key="item.id">
            <button type="button" :disabled="busy" :aria-current="item.id === record?.id ? 'true' : undefined" @click="openDraft(item.id, true)">
              <span>{{ item.title }}</span><small>{{ stateLabel(item) }}</small>
            </button>
          </li>
        </ul>
        <div v-if="noticeTotal > noticePageSize" class="form-actions" aria-label="通知分页">
          <button type="button" class="secondary" :disabled="listBusy || noticePage <= 1" @click="loadList(noticePage - 1)">上一页</button>
          <span class="muted">第 {{ noticePage }} 页，共 {{ noticeTotal }} 条</span>
          <button type="button" class="secondary" :disabled="listBusy || noticePage * noticePageSize >= noticeTotal" @click="loadList(noticePage + 1)">下一页</button>
        </div>
      </aside>
      <section class="panel staff-editor" aria-labelledby="editor-heading">
        <div class="inline-heading">
          <h2 id="editor-heading" ref="editorHeading" tabindex="-1">{{ form.parent_notice_id ? '更正通知' : record ? '编辑通知' : '新建通知' }}</h2>
          <span v-if="record" class="tag">{{ stateLabel(record) }}</span>
        </div>
        <nav class="staff-section-links" aria-label="编辑区导航">
          <a href="#notice-original">通知原文</a>
          <a href="#notice-interpretation">摘要与解读</a>
          <a href="#notice-rules">办理安排</a>
          <a href="#notice-publication">发布核对</a>
        </nav>
        <div v-if="record?.published_version && record.status !== 'withdrawn'" class="editor-links staff-published-links" role="group" aria-labelledby="published-actions-label">
          <strong id="published-actions-label">发布后</strong>
          <RouterLink :to="'/notices/' + record.id">打开已发布通知</RouterLink>
          <a href="#senior-brief-review">适老简版核准</a>
          <a href="#service-status-review">办理状态核准</a>
          <a href="#listening-policy">首页收听分发</a>
          <button v-if="!form.parent_notice_id" type="button" class="text-button" :disabled="busy" @click="newCorrection">新建局部更正</button>
        </div>
        <p v-if="message" class="callout" role="status">{{ message }}</p>
        <p v-if="error" class="callout error" role="alert">{{ error }} <RouterLink v-if="loginExpired" to="/staff/login" target="_blank" rel="noopener">在新标签页重新登录</RouterLink></p>
        <form ref="editor" class="form-stack" @submit.prevent="save">
          <fieldset class="form-stack" :disabled="busy">
            <template v-if="form.parent_notice_id">
              <p class="callout">更正对象为《{{ parent?.title || '原通知' }}》，原通知第 {{ form.parent_version }} 版。</p>
              <button v-if="parent?.version && form.parent_version !== parent.version" type="button" class="secondary" @click="form.parent_version = parent.version">改为关联原通知第 {{ parent.version }} 版</button>
            </template>
            <section id="notice-original" class="staff-editor-section form-stack" aria-labelledby="notice-original-heading" tabindex="-1">
              <h3 id="notice-original-heading">通知信息与原文</h3>
              <div class="two-columns staff-title-fields">
                <label>通知标题<input v-model.trim="form.title" required maxlength="120"></label>
                <label>通知分类<input v-model.trim="form.category" maxlength="40" required placeholder="例如 便民服务"></label>
              </div>
              <div class="two-columns">
                <label>发布单位<input v-model.trim="form.issuer" maxlength="160" placeholder="例如 社区居委会"></label>
                <label>生效时间<input v-model="form.effective_at" type="datetime-local" step="1"></label>
              </div>
              <div class="form-block">
                <div class="inline-heading"><h4>录入与核对原文</h4><label class="secondary upload-control">导入 TXT / DOCX<input type="file" accept=".txt,.docx" aria-label="导入 TXT 或 DOCX" @change="importFile"></label></div>
                <p v-if="filename" class="muted">已导入 {{ filename }}，请核对文字、段落和表格。</p>
                <label>通知原文<textarea v-model="form.body" rows="8" required placeholder="粘贴正文，或导入 TXT / DOCX 文件。每个非空行计为一段。"></textarea></label>
                <details v-if="paragraphs.length" class="staff-preview">
                  <summary>预览带段号的原文（{{ paragraphs.length }} 段）</summary>
                  <ol class="paragraphs">
                    <li v-for="(paragraph, index) in paragraphs" :key="index"><strong>第 {{ index + 1 }} 段</strong><p>{{ paragraph }}</p></li>
                  </ol>
                </details>
              </div>
            </section>

            <section id="notice-interpretation" class="staff-editor-section form-stack" aria-labelledby="interpretation-heading" tabindex="-1">
              <div class="inline-heading">
                <h3 id="interpretation-heading">摘要与通俗解读（选填）</h3>
                <div class="form-actions">
                  <button type="button" class="secondary" @click="generate('summarize')">生成三句话摘要</button>
                  <button type="button" class="secondary" @click="generate('interpret')">生成通俗解读</button>
                </div>
              </div>
              <p class="muted">可留空，正式通稿发布后会自动生成待核准的适老简版。如填写，请对照原文核对日期、对象、条件和例外。</p>
              <div v-if="proposal" class="callout form-stack">
                <h4>模型草拟，待核对</h4>
                <p><strong>通俗解读</strong> {{ proposal.explanation }}</p>
                <details v-if="proposal.citations?.length">
                  <summary>查看草拟引用的原文</summary>
                  <ul class="link-list"><li v-for="(citation, index) in proposal.citations" :key="index">第 {{ citation.paragraph }} 段 · {{ citation.text }}</li></ul>
                </details>
                <button type="button" class="secondary" @click="applyProposal">填入编辑区</button>
              </div>
              <label>摘要<textarea v-model="form.summary" rows="3" placeholder="涉及哪些居民、何时何地、什么事？"></textarea></label>
              <label>通俗解读<textarea v-model="form.explanation" rows="5" placeholder="居民需要做什么？要带什么？有哪些例外？"></textarea></label>
            </section>

            <RuleEditor id="notice-rules" tabindex="-1" v-model="form.rules" :paragraphs="paragraphs" :correction="Boolean(form.parent_notice_id)" :previous-rules="parent?.rules" />

            <section id="notice-publication" class="staff-editor-section form-stack" aria-labelledby="publication-heading" tabindex="-1">
              <h3 id="publication-heading">发布核对</h3>
              <section v-if="form.parent_notice_id" class="form-block form-stack" aria-labelledby="impact-heading">
                <div class="inline-heading">
                  <h4 id="impact-heading">发布影响</h4>
                  <button type="button" class="secondary" @click="previewImpact">{{ impact ? '重新预演' : '保存并预演' }}</button>
                </div>
                <p v-if="!impact" class="muted">先预演更正，再核对涉及楼栋及对照楼栋的安排。</p>
                <template v-else>
                  <p v-if="impact.message" class="callout" role="status">{{ impact.message }}</p>
                  <p v-else class="callout" role="status">{{ impact.affected_buildings.length ? '安排有变化的楼栋：' + impact.affected_buildings.join('、') : '这些楼栋在所列日期的安排相同。' }}</p>
                  <details v-for="row in impact.scenarios" :key="row.building + row.target_date" class="staff-preview" :open="row.affected">
                    <summary>{{ row.building || '楼栋待核实' }} · {{ row.target_date }} · {{ row.affected ? '有变化' : '查看核对结果' }}</summary>
                    <p class="muted">当前 {{ impactResolution[row.before_status] }} · 发布后 {{ impactResolution[row.after_status] }}</p>
                    <p v-if="!row.fields.length" class="muted">当天无适用规则。</p>
                    <ul class="link-list">
                      <li v-for="item in row.fields" :key="item.field">
                        <strong>{{ impactField[item.field] }} · {{ impactStatus[item.status] }}</strong>
                        <div v-for="side in impactSides" :key="side.key">
                          {{ side.label }}：
                          <template v-if="item[side.key + '_conflict']">
                            <strong>有冲突</strong>
                            <ul>
                              <li v-for="alternative in item[side.key + '_conflict'].alternatives" :key="citationKey(alternative)">
                                {{ alternative.value }} · <RouterLink v-if="alternative.citation.notice_id !== record?.id || alternative.citation.version === record?.published_version"
                                  :to="sourceLink(alternative)">《{{ alternative.citation.title }}》第 {{ alternative.citation.paragraph }} 段</RouterLink>
                                <span v-else>草稿第 {{ alternative.citation.paragraph }} 段</span>
                                <blockquote>{{ alternative.citation.text }}</blockquote>
                              </li>
                            </ul>
                          </template>
                          <template v-else-if="item[side.key]">
                            {{ item[side.key].value }} · <RouterLink v-if="item[side.key].citation.notice_id !== record?.id || item[side.key].citation.version === record?.published_version"
                              :to="sourceLink(item[side.key])">《{{ item[side.key].citation.title }}》第 {{ item[side.key].citation.paragraph }} 段</RouterLink>
                            <span v-else>草稿第 {{ item[side.key].citation.paragraph }} 段</span>
                            <details><summary>查看原文</summary><blockquote>{{ item[side.key].citation.text }}</blockquote></details>
                          </template>
                          <span v-else>公开规则未明确</span>
                        </div>
                      </li>
                    </ul>
                  </details>
                  <label class="check-label">
                    <input v-model="impactReviewed" type="checkbox">
                    {{ impact.correction_review_required ? '我已核对更正原文及发布后的人工核实提示。' : '我已核对各楼栋和日期的发布影响。' }}
                  </label>
                </template>
              </section>

              <section class="form-block form-stack publication-tags" aria-labelledby="publication-tags-heading">
                <h4 id="publication-tags-heading">发布对象与主题</h4>
                <div class="two-columns">
                  <label><span id="publication-audience-label">适用对象</span>
                    <select v-model="form.audience" aria-labelledby="publication-audience-label">
                      <option value="">未设置</option>
                      <option v-if="form.audience && form.audience !== familyAudience" :value="form.audience">{{ form.audience }}</option>
                      <option :value="familyAudience">{{ familyAudience }}</option>
                    </select>
                  </label>
                  <label><span id="publication-topic-label">主题</span>
                    <select v-model="form.topic" aria-labelledby="publication-topic-label">
                      <option value="">未设置</option>
                      <option v-if="form.topic && form.topic !== familyTopic" :value="form.topic">{{ form.topic }}</option>
                      <option :value="familyTopic">{{ familyTopic }}</option>
                    </select>
                  </label>
                </div>
                <p class="muted">同时标为「长者」和「健康体检」时，通知会进入关注长者健康的家庭列表。所有居民均可在「全部通知」中查看。</p>
              </section>

              <div class="staff-publish-actions form-stack">
                <label class="check-label">
                  <input v-model="approved" type="checkbox"> 我已核对正式通稿及已填写的摘要、通俗解读和办理安排。
                </label>
                <div class="form-actions">
                  <button type="submit" class="secondary">保存草稿</button>
                  <button type="button" class="primary" :disabled="!approved || (form.parent_notice_id && (!impact || !impactReviewed))" @click="publish">发布正式通知</button>
                  <button v-if="record?.published_version && record.status !== 'withdrawn'" type="button" class="danger" @click="withdraw">撤下通知</button>
                </div>
              </div>
            </section>
          </fieldset>
        </form>
        <p v-if="busy" class="muted" role="status">正在处理…</p>
        <p v-if="!record?.published_version && !form.parent_notice_id" class="muted">发布正式通稿后，可逐条核对并核准适老简版。</p>
        <ListeningPolicy
          v-if="record?.published_version && record.status !== 'withdrawn'"
          :key="'listening-policy:' + record.id + ':' + record.published_version"
          :notice-id="record.id"
        />
        <ServiceStatusEditor
          v-if="record?.published_version && record.status !== 'withdrawn'"
          :key="'service-status:' + record.id + ':' + record.published_version"
          :notice-id="record.id"
        />
        <SeniorBriefPanel
          v-if="record?.published_version && record.status !== 'withdrawn'"
          :key="record.id + ':' + record.published_version"
          :notice-id="record.id"
        />
      </section>
    </div>
  </div>
</template>

<script setup>
import StaffHeader from './StaffHeader.vue'
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { clearAccount, request } from './communityApi'
import { familyAudience, familyTopic } from './familySettings.mjs'
import RuleEditor from './RuleEditor.vue'
import SeniorBriefPanel from './SeniorBriefPanel.vue'
import ListeningPolicy from './ListeningPolicy.vue'
import ServiceStatusEditor from './ServiceStatusEditor.vue'

const router = useRouter()
const route = useRoute()
const base = '/api/staff/notices'
const notices = ref([])
const listBusy = ref(false)
const listError = ref('')
const noticeTitle = ref('')
const noticeStatus = ref('')
const noticePage = ref(1)
const noticePageSize = 20
const noticeTotal = ref(0)
const noticeFilter = ref({ title: '', status: '' })
const record = ref(null)
const form = ref(blankForm())
const parent = ref(null)
const filename = ref('')
const editor = ref(null)
const editorHeading = ref(null)
const approved = ref(false)
const busy = ref(false)
const message = ref('')
const error = ref('')
const loginExpired = ref(false)
const proposal = ref(null)
const impact = ref(null)
const impactReviewed = ref(false)
const saved = ref('')
const impactField = { time: '时间', place: '地点', materials: '材料', action: '要做的事', exception: '例外及条件' }
const impactStatus = { changed: '有变化', unchanged: '可沿用', pending: '待核实', conflict: '有冲突' }
const impactResolution = { matched: '有适用安排', conflict: '有冲突', no_rules: '无适用安排', unknown: '未覆盖该楼栋' }
const impactSides = [{ key: 'before', label: '当前' }, { key: 'after', label: '发布后' }]
const paragraphs = computed(() => form.value.body.split(/\r\n|\n|\r/).map(line => line.trim()).filter(Boolean))
const dirty = computed(() => JSON.stringify(form.value) !== saved.value)

function blankForm() {
  return { title: '', category: '', audience: '', topic: '', issuer: '', effective_at: '', body: '', summary: '', explanation: '', source_file_id: null, parent_notice_id: null, parent_version: null, rules: [] }
}

function toForm(item) {
  return Object.fromEntries(Object.entries(blankForm()).map(([key, fallback]) => [key, item[key] ?? fallback]))
}

function stateLabel(item) {
  if (item.status === 'withdrawn') return '已撤下'
  if (item.published_version) return ['draft', 'editing'].includes(item.status) || item.has_draft ? '已发布 · 有草稿' : '已发布'
  return '草稿'
}

function setRecord(item, details = null) {
  record.value = details
  form.value = toForm(item)
  saved.value = JSON.stringify(form.value)
  filename.value = item.filename || ''
  parent.value = null
  approved.value = false
  proposal.value = null
  clearImpact()
}

function clearImpact() {
  impact.value = null
  impactReviewed.value = false
}

function citationKey(row) {
  const { notice_id, version, paragraph } = row.citation
  return `${notice_id}:${version}:${paragraph}:${row.value}`
}

function sourceLink(row) {
  const { notice_id, version, paragraph } = row.citation
  return { path: '/notices/' + notice_id, query: { version, paragraph } }
}

async function staff(path, options = {}) {
  try {
    return await request(path, { ...options, staff: true })
  } catch (failure) {
    if (failure.status === 401) failure.message = '登录已过期。可在新标签页重新登录，再返回此页继续。'
    if (failure.status === 403) failure.message = '此账号没有工作人员权限。'
    if (failure.status === 409 && !failure.message.includes('预演')) failure.message = '通知版本已有变化，当前输入仍保留。请复制需要保留的文字，再打开最新草稿核对。'
    throw failure
  }
}

function applyNoticeFilter() {
  noticeFilter.value = { title: noticeTitle.value, status: noticeStatus.value }
  return loadList(1)
}

async function loadList(page = noticePage.value) {
  listBusy.value = true
  listError.value = ''
  try {
    const params = new URLSearchParams({ pageNo: page, pageSize: noticePageSize })
    if (noticeFilter.value.title) params.set('title', noticeFilter.value.title)
    if (noticeFilter.value.status !== '') params.set('status', noticeFilter.value.status)
    const result = await staff(base + '/page?' + params)
    notices.value = result.list
    noticeTotal.value = result.total
    noticePage.value = page
  } catch (failure) {
    listError.value = failure.message
  } finally {
    listBusy.value = false
  }
}

function allowSwitch() {
  return !dirty.value || window.confirm('当前修改尚未保存。确定离开这份通知？')
}

async function focusMobileEditor() {
  if (!window.matchMedia('(max-width: 850px)').matches) return
  await nextTick()
  editorHeading.value?.focus()
}

function newDraft() {
  if (!allowSwitch()) return
  setRecord({})
  message.value = ''
  error.value = ''
  focusMobileEditor()
}

async function openDraft(id, fromList = false) {
  if (!allowSwitch()) return
  await operation(async () => {
    const item = await staff(base + '/' + id + '/draft')
    setRecord(item, item)
    if (item.parent_notice_id) {
      parent.value = await request('/api/notices/' + item.parent_notice_id).catch(() => null)
    }
    if (fromList) focusMobileEditor()
  })
}

async function operation(callback) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  try {
    await callback()
  } catch (failure) {
    loginExpired.value = failure.status === 401
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

async function importFile(event) {
  const file = event.target.files[0]
  event.target.value = ''
  if (!file || (form.value.body.trim() && !window.confirm('导入的内容会替换编辑区里的原文。继续导入？'))) return
  await operation(async () => {
    const data = await staff('/api/staff/notice-imports', { method: 'POST', file })
    form.value.body = data.body
    form.value.source_file_id = data.source_file_id ?? data.id
    filename.value = data.filename || file.name
    message.value = '文件已解析，请核对原文后保存。'
  })
}

async function persist() {
  clearImpact()
  const current = record.value
  const data = {
    ...form.value,
    summary: form.value.summary.trim(),
    explanation: form.value.explanation.trim(),
    rules: form.value.rules.map(rule => ({ ...rule, building: rule.building.trim(), value: rule.value.trim() })),
    ...(current ? { expected_revision: current.revision } : {})
  }
  const item = await staff(current ? base + '/' + current.id + '/draft' : base, { method: current ? 'PUT' : 'POST', data })
  record.value = item
  saved.value = JSON.stringify(form.value)
  return item
}

function save() {
  return operation(async () => {
    await persist()
    message.value = '草稿已保存。'
    await loadList()
  })
}

const generateMessages = {
  model_unconfigured: '尚未配置智能服务。草稿已保存，可继续手工编写并核准。',
  model_unavailable: '智能服务暂不可用。草稿已保存，可手工编写或稍后重试。',
  invalid_evidence: '草拟的原文依据无法核实。草稿已保存，请对照原文手工编写。',
  context_too_large: '原文超出智能服务可处理的长度。草稿已保存，可手工编写或拆分后重试。'
}

function generate(action) {
  if (!editor.value.reportValidity()) return
  return operation(async () => {
    const item = dirty.value || !record.value || record.value.status === 'published' ? await persist() : record.value
    await loadList()
    let result
    try {
      result = await staff(base + '/' + item.id + '/' + action, { method: 'POST', data: { expected_revision: item.revision } })
    } catch (failure) {
      const explanation = generateMessages[failure.data?.status]
      if (!explanation) throw failure
      message.value = explanation
      return
    }
    if (result.revision != null) record.value = { ...record.value, revision: result.revision }
    if (result.status === 'generated' && action === 'summarize') {
      form.value.summary = result.summary
      saved.value = JSON.stringify(form.value)
      approved.value = false
      message.value = '三句话摘要已写入草稿，请对照原文核对后再发布。'
      return
    }
    if (result.status === 'generated') proposal.value = result
    message.value = generateMessages[result.status] || '通俗解读草拟已生成，请核对后填入编辑区。'
  })
}

function applyProposal() {
  form.value.explanation = proposal.value.explanation
  proposal.value = null
}

function newCorrection() {
  if (!allowSwitch()) return
  return prepareCorrection(record.value.id)
}

function prepareCorrection(id) {
  return operation(async () => {
    const notice = await request('/api/notices/' + id)
    const original = notice.parent_notice_id ? await request('/api/notices/' + notice.parent_notice_id) : notice
    setRecord({ parent_notice_id: original.id, parent_version: original.version, category: original.category, audience: original.audience, topic: original.topic, issuer: original.issuer })
    parent.value = original
    message.value = '请填写更正公告的原文，并录入需更改的楼栋、字段与生效日期。'
  })
}

function previewImpact() {
  if (!editor.value.reportValidity()) return
  return operation(async () => {
    clearImpact()
    const item = dirty.value || !record.value || record.value.status === 'published' ? await persist() : record.value
    impact.value = await staff(base + '/' + item.id + '/impact-preview', {
      method: 'POST', data: { expected_revision: item.revision }
    })
    await loadList()
  })
}

function publish() {
  if (!editor.value.reportValidity()) return
  return operation(async () => {
    if (form.value.parent_notice_id && (!impact.value || !impactReviewed.value || dirty.value)) {
      error.value = '发布前请预演并核对影响。'
      return
    }
    const item = dirty.value || !record.value || record.value.status === 'published' ? await persist() : record.value
    const data = { expected_revision: item.revision }
    if (form.value.parent_notice_id) data.impact_preview_token = impact.value.token
    let result
    try {
      result = await staff(base + '/' + item.id + '/publish', { method: 'POST', data })
    } catch (failure) {
      if (failure.status === 409) clearImpact()
      throw failure
    }
    record.value = { ...item, ...result }
    clearImpact()
    approved.value = false
    message.value = '正式通稿已发布，居民可以在公告栏查看。请在下方查看适老简版的核准状态。'
    await loadList()
  })
}

function withdraw() {
  if (!window.confirm('撤下后，居民无法继续打开这条通知。确定撤下？')) return
  return operation(async () => {
    const result = await staff(base + '/' + record.value.id + '/withdraw', { method: 'POST', data: { expected_revision: record.value.revision } })
    record.value = { ...record.value, ...result }
    message.value = '通知已撤下。'
    await loadList()
  })
}

function logout() {
  if (!allowSwitch()) return
  clearAccount()
  router.replace('/staff/login')
}

watch(form, () => {
  approved.value = false
  clearImpact()
}, { deep: true })
watch(() => record.value?.revision, (revision) => {
  if (impact.value && impact.value.revision !== revision) clearImpact()
})
watch(() => form.value.body, () => { proposal.value = null })
onMounted(() => {
  setRecord({})
  loadList()
  const { notice, action } = route.query
  if (typeof notice !== 'string' || !/^\d{1,12}$/.test(notice)) return
  if (action === 'correction') prepareCorrection(notice)
  if (action === 'explanation') openDraft(notice)
})
</script>
