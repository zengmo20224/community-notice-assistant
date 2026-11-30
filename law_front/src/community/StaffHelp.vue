<template>
  <section class="panel help-panel form-stack">
    <header class="inline-heading">
      <h2>站内求助</h2>
      <button type="button" class="secondary" :disabled="busy" @click="run(load)">刷新求助</button>
    </header>
    <p v-if="error" class="callout error" role="alert">{{ error }}</p>
    <p v-if="message" class="callout" role="status">{{ message }}</p>
    <p v-if="loaded && !rows.length" class="muted">暂无发给社区的求助。</p>
    <form v-if="ruleCandidates.length" class="staff-help-merge form-stack" @submit.prevent="mergeRules">
      <fieldset class="form-stack" :disabled="busy">
        <legend>选择同规则求助</legend>
        <p class="muted">核对原问题，选择同一版本公告中询问同一办理规则的 2 至 10 条求助。</p>
        <label v-for="row in ruleCandidates" :key="row.id" class="check-label">
          <input v-model="selectedRules" type="checkbox" :value="row.id"
            :disabled="(selectedRows.length > 0 && !sameRuleNotice(selectedRows[0], row)) ||
              (selectedRows.length >= 10 && !selectedRules.includes(row.id))" />
          {{ row.notice_title }} · 第 {{ row.notice_version }} 版 · {{ row.question }}
        </label>
        <label>归纳后的通用问题
          <input v-model.trim="groupQuestion" maxlength="160" required placeholder="使用通用措辞，去掉个人信息" />
        </label>
      </fieldset>
      <button type="submit" class="primary" :disabled="busy || !groupQuestion || !groupReady">合并所选求助</button>
    </form>
    <article v-for="group in groups" :key="group.id" class="callout form-stack">
      <h3>{{ group.question }}</h3>
      <p>{{ group.notice_title }} · 第 {{ group.notice_version }} 版 · {{ group.member_count }} 位居民</p>
      <form v-if="group.state === 'pending'" class="form-stack" @submit.prevent="replyToGroup(group)">
        <label>给这组居民的站内答复
          <textarea v-model.trim="groupReplies[group.id]" rows="4" maxlength="500" required :disabled="busy"></textarea>
        </label>
        <button type="submit" class="primary" :disabled="busy || !groupReplies[group.id]">一次发送站内答复</button>
      </form>
      <template v-else-if="group.state === 'replied'">
        <p><strong>已发站内答复</strong> {{ group.reply }}</p>
        <p v-if="!group.clarification_id" class="muted">如需让其他居民查到这条规则，请另写正式补充说明，并按公开发布流程审核。</p>
        <button type="button" class="secondary" :disabled="busy" @click="openGroupClarification(group)">
          {{ group.clarification_id ? '查看正式补充说明记录' : '新建正式补充说明' }}
        </button>
      </template>
    </article>
    <details v-for="row in rows" :key="row.id" class="staff-help-request" name="staff-help-requests" @toggle="select(row, $event)">
      <summary><strong>{{ row.notice_title }}</strong> · {{ labels[row.state] }}
        <span v-if="row.purpose === 'exam_registration'"> · 体检报名核实</span>
        <span v-if="row.purpose === 'notice_rule'"> · 办理规则<span v-if="row.group_id"> · 已合并</span></span>
        <span v-if="row.assigned_to_me && row.state === 'claimed'"> · 我在处理</span>
      </summary>
      <div v-if="selectedId === row.id" class="form-stack">
        <RouterLink :to="'/notices/' + row.notice_id" target="_blank" rel="noopener">查看相关公告</RouterLink>
        <p v-if="row.state === 'pending' || row.assigned_to_me">{{ row.question || '居民仅发送了公告。' }}</p>
        <p v-else class="muted">该求助由其他工作人员处理。</p>
        <button v-if="row.state === 'pending' && !row.group_id" type="button" class="primary" :disabled="busy"
          @click="act(row, 'claim', '已受理求助。')">受理</button>
        <p v-if="row.reply"><strong>已发站内答复</strong> {{ row.reply }}</p>
        <p v-if="row.contacted_at">已记录回电联系。</p>
        <template v-if="row.state === 'claimed' && row.assigned_to_me && !row.group_id">
          <template v-if="row.callback_phone">
            <a :href="'tel:' + row.callback_phone">拨打居民授权的电话 {{ row.callback_phone }}</a>
            <button v-if="!row.contacted_at" type="button" class="secondary" :disabled="busy"
              @click="act(row, 'contact', '已记录回电联系。')">确认已联系</button>
          </template>
          <p v-else class="muted">居民选择站内答复。</p>
          <div v-if="row.purpose === 'exam_registration' && !row.reply" class="form-stack">
            <button type="button" class="secondary" :disabled="busy" @click="verifyRegistration(row)">核实体检报名</button>
            <div v-if="examCheck?.id === row.id" class="callout" role="status">
              <strong>给这位居民的站内答复</strong>
              <p>{{ examCheck.reply_preview }}</p>
              <button type="button" class="primary" :disabled="busy"
                @click="sendRegistration(row)">发送私信</button>
            </div>
          </div>
          <form v-else-if="!row.reply" class="form-stack" @submit.prevent="act(row, 'reply', '已发送站内答复。', {body: reply})">
            <label>给这位居民的站内答复
              <textarea v-model.trim="reply" rows="4" maxlength="500" required
                placeholder="请勿写入电话号码、身份证号、姓名或门牌等个人信息"></textarea>
            </label>
            <div v-if="templates.length" class="form-stack">
              <label>常用答复模板
                <select v-model="templateId">
                  <option value="">选择模板</option>
                  <option v-for="entry in templates" :key="entry.id" :value="entry.id">{{ entry.body }}</option>
                </select>
              </label>
              <div class="form-actions">
                <button type="button" class="secondary" :disabled="!templateId || busy" @click="useTemplate">填入答复</button>
                <button type="button" class="text-button" :disabled="!templateId || busy" @click="deleteTemplate">删除模板</button>
              </div>
            </div>
            <div class="form-actions">
              <button type="submit" class="primary" :disabled="!reply || busy">发送私信</button>
              <button type="button" class="secondary" :disabled="!reply || busy" @click="saveTemplate">保存为常用模板</button>
            </div>
          </form>
          <button v-if="row.reply || row.contacted_at" type="button" class="secondary" :disabled="busy"
            @click="act(row, 'complete', '已办结求助。')">办结</button>
        </template>
        <details v-if="row.assigned_to_me && !['exam_registration', 'notice_rule'].includes(row.purpose)" @toggle.stop="openFaq(row, $event)">
          <summary>维护这条公告的公开常见问题</summary>
          <form class="form-stack" @submit.prevent="publishFaq(row)">
            <p class="muted">用通用措辞单独撰写，发布后居民可在公告中查看文字。请去掉个人信息。</p>
            <label>通用问题 <input v-model.trim="question" maxlength="160" required /></label>
            <label>公开答复 <textarea v-model.trim="answer" rows="3" maxlength="500" required /></label>
            <label class="check-label"><input v-model="reviewed" type="checkbox" /> 我已核对公告安排并检查个人信息</label>
            <button class="secondary" type="submit" :disabled="busy || !reviewed">发布到公告第 {{ row.notice_version }} 版</button>
          </form>
          <article v-for="entry in faq" :key="entry.id" class="callout">
            <strong>{{ entry.question }}</strong>
            <p>{{ entry.answer }}</p>
            <button type="button" class="text-button" :disabled="busy" @click="withdrawFaq(row, entry)">撤回公开条目</button>
          </article>
        </details>
      </div>
    </details>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { request } from './communityApi'
import { canGroupHelp, canSelectRuleHelp, sameRuleNotice } from './ruleHelpGroups.mjs'

const emit = defineEmits(['open-clarification'])
const base = '/api/staff/help'
const labels = { pending: '待受理', claimed: '处理中', completed: '已办结' }
const rows = ref([])
const templates = ref([])
const selectedId = ref('')
const templateId = ref('')
const reply = ref('')
const examCheck = ref(null)
const busy = ref(false)
const loaded = ref(false)
const error = ref('')
const message = ref('')
const question = ref('')
const answer = ref('')
const reviewed = ref(false)
const faq = ref([])
const groups = ref([])
const selectedRules = ref([])
const groupQuestion = ref('')
const groupReplies = ref({})
const ruleCandidates = computed(() => rows.value.filter(canSelectRuleHelp))
const selectedRows = computed(() => ruleCandidates.value.filter(row => selectedRules.value.includes(row.id)))
const groupReady = computed(() => canGroupHelp(selectedRows.value))

function staff(path = '', method = 'GET', data) {
  return request(base + path, { staff: true, method, data })
}

async function run(operation) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  try {
    await operation()
  } catch (failure) {
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

async function load() {
  examCheck.value = null
  rows.value = await staff()
  loaded.value = true
  selectedRules.value = selectedRows.value.map(row => row.id)
  groups.value = await staff('/groups')
}

function mergeRules() {
  if (!groupReady.value || !groupQuestion.value) return
  run(async () => {
    const ids = selectedRows.value.map(row => row.id)
    await staff('/groups', 'POST', { ids, question: groupQuestion.value })
    selectedRules.value = []
    groupQuestion.value = ''
    message.value = '已合并所选规则求助，请填写站内答复。'
    await load()
  })
}

function replyToGroup(group) {
  const body = groupReplies.value[group.id]
  if (!body || group.state !== 'pending') return
  run(async () => {
    await staff('/groups/' + group.id + '/reply', 'POST', { body })
    const { [group.id]: sent, ...remaining } = groupReplies.value
    groupReplies.value = remaining
    message.value = '已向这组居民逐一发送站内答复。'
    await load()
  })
}

function openGroupClarification(group) {
  run(async () => {
    if (group.clarification_id) {
      emit('open-clarification', Number(group.clarification_id))
      return
    }
    const item = await staff('/groups/' + group.id + '/clarification', 'POST', {})
    emit('open-clarification', Number(item.id))
    message.value = '已建立正式补充说明记录，请完成公开发布审核。'
    await load()
  })
}

function select(row, event) {
  if (event.target !== event.currentTarget || !event.target.open || selectedId.value === row.id) return
  selectedId.value = row.id
  reply.value = ''
  examCheck.value = null
  question.value = ''
  answer.value = ''
  reviewed.value = false
  faq.value = []
}

function verifyRegistration(row) {
  run(async () => {
    examCheck.value = null
    const result = await staff('/' + row.id + '/verify-registration', 'POST', {})
    if (selectedId.value === row.id) examCheck.value = { ...result, id: row.id }
  })
}

function sendRegistration(row) {
  const check = examCheck.value
  if (check?.id !== row.id || !check.verification_id) return
  run(async () => {
    examCheck.value = null
    await staff('/' + row.id + '/reply-registration', 'POST', { verification_id: check.verification_id })
    message.value = '已发送给求助居民本人。'
    await load()
  })
}

function act(row, action, confirmation, data) {
  run(async () => {
    await staff('/' + row.id + '/' + action, 'POST', data)
    if (action === 'reply') reply.value = ''
    message.value = confirmation
    await load()
  })
}

function useTemplate() {
  reply.value = templates.value.find(entry => entry.id === templateId.value)?.body || ''
}

function saveTemplate() {
  run(async () => {
    templates.value = await staff('/templates', 'POST', { body: reply.value })
    message.value = '已保存常用答复。'
  })
}

function deleteTemplate() {
  run(async () => {
    templates.value = await staff('/templates/' + templateId.value, 'DELETE')
    templateId.value = ''
  })
}

function openFaq(row, event) {
  if (!event.target.open) return
  run(async () => {
    faq.value = await request('/api/notices/' + row.notice_id + '/help-faq')
  })
}

function publishFaq(row) {
  run(async () => {
    faq.value = await staff('/faq/' + row.notice_id, 'POST', {
      version: row.notice_version, signature: row.sources_signature, question: question.value, answer: answer.value,
    })
    question.value = ''
    answer.value = ''
    reviewed.value = false
    message.value = '已发布公开常见问题。'
  })
}

function withdrawFaq(row, entry) {
  if (!window.confirm('撤回后，居民将无法在公告中看到这条常见问题。')) return
  run(async () => {
    faq.value = await staff('/faq/' + row.notice_id + '/' + entry.id, 'DELETE')
    message.value = '已撤回公开条目。'
  })
}

onMounted(() => run(async () => {
  await load()
  templates.value = await staff('/templates')
}))
</script>

<style scoped>
.help-panel { margin: 1rem 0; }
details { border: 1px solid var(--border); border-radius: 10px; padding: .8rem; }
summary { cursor: pointer; }
details > .form-stack { margin-top: .65rem; }
p { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>



