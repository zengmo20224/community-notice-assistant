<template>
  <section class="help-center" @click.capture="checkInteraction" @keydown.capture="checkInteraction">
    <header class="help-heading">
    <RouterLink :to="backToNotice" class="back-link">{{ noticeId ? '← 返回公告' : '← 返回公告栏' }}</RouterLink>
    <h1>{{ noticeId ? '请人帮我看看' : '我的求助与答复' }}</h1>
    </header>
    <div class="panel form-stack help-content">
    <p v-if="error" class="callout error" role="alert">{{ error }}</p>
    <p v-if="message" class="callout" role="status">{{ message }}</p>

    <template v-if="!signedIn">
      <p>登录社区账号后可以发送求助或查看消息。</p>
      <RouterLink :to="{ path: '/account', query: { ...seniorQuery, help: noticeId || 'inbox' } }">登录社区账号</RouterLink>
    </template>
    <template v-else-if="noticeId">
      <RouterLink :to="{ name: 'ResidentHelp', query: seniorQuery }">查看我的求助与答复</RouterLink>
      <form v-if="options" class="form-stack" @submit.prevent="submit">
        <h2>{{ options.title }}</h2>
        <fieldset class="form-stack" :disabled="busy">
          <legend>这次发给谁？</legend>
          <label v-if="options.family.id && !sent.family">
            <input v-model="recipient" type="radio" value="family" @change="callback = false; attach = false" />
            常用联系人 · {{ options.family.name }}
          </label>
          <p v-else-if="!options.family.id" class="muted">当前没有已确认的常用联系人。</p>
          <p v-if="sent.family">已发给常用联系人。如果仍需要社区协助，可以再发给社区工作人员。</p>
          <label v-if="!sent.staff">
            <input v-model="recipient" type="radio" value="staff" @change="attach = false" /> 社区工作人员
          </label>
          <p v-else>已发给社区工作人员。</p>
          <label v-if="options.examRegistrationAvailable && !sent.exam_registration">
            <input v-model="recipient" type="radio" value="exam_registration" @change="callback = false; attach = false" />
            请社区核实体检报名
          </label>
          <label v-if="options.noticeRuleAvailable && !sent.notice_rule">
            <input v-model="recipient" type="radio" value="notice_rule" @change="ruleConfirmed = false; callback = false; attach = false" />
            请社区核实办理规则
          </label>
        </fieldset>
        <template v-if="recipient === 'notice_rule'">
          <p>请填写其他居民也可能遇到的办理问题。工作人员可合并同规则求助，并通过站内消息回复您。</p>
          <label>通用办理问题
            <textarea v-model.trim="question" rows="3" maxlength="500" required :disabled="busy" @input="ruleConfirmed = false"></textarea>
          </label>
          <label><input v-model="ruleConfirmed" type="checkbox" :disabled="busy" /> 我确认这是通用办理规则，且没有个人信息</label>
          <button class="primary" type="submit" :disabled="busy || !ruleConfirmed || !question">确认发送</button>
        </template>
        <template v-else-if="recipient === 'exam_registration'">
          <p>会附上这条公告，并发送「我报名成功了吗？」。社区工作人员核实后，答复只发给您本人。</p>
          <button class="primary" type="submit" :disabled="busy">确认发送</button>
        </template>
        <template v-else-if="recipient">
          <p>会附上这条公告。</p>
          <label><input v-model="attach" type="checkbox" :disabled="busy" /> 附上我的问题</label>
          <label v-if="attach">我的问题
            <textarea v-model.trim="question" rows="3" maxlength="500" required :disabled="busy"
              placeholder="请勿填写身份证号、门牌等个人信息"></textarea>
          </label>
          <label v-if="recipient === 'staff' && options.callbackAvailable">
            <input v-model="callback" type="checkbox" :disabled="busy" /> 允许接单工作人员查看我的资料电话并回电
          </label>
          <p v-else-if="recipient === 'staff'" class="muted">您可以直接发送，等待站内答复。如需回电，可在小程序的个人资料中添加电话。</p>
          <button class="primary" type="submit" :disabled="busy">确认发送</button>
        </template>
      </form>
      <button v-if="error" class="secondary" :disabled="busy" @click="load">刷新接收人</button>
    </template>
    <template v-else>
      <button class="secondary" :disabled="busy" @click="load">刷新消息</button>
      <p v-if="loaded && !rows.length" class="muted">暂时没有求助或答复。</p>
      <article v-for="row in rows" :key="row.id" class="callout form-stack">
        <h2>{{ row.notice_title }}</h2>
        <p v-if="row.direction === 'received'">家人请求你帮忙看看{{ row.read_at ? '' : ' · 未读' }}</p>
        <p v-else-if="row.recipient === 'family'">发给{{ row.family_name }} · {{ row.read_at ? '家属已读' : '家属未读' }}</p>
        <p v-else>发给社区 · {{ labels[row.state] }}{{ unread(row) ? ' · 有新答复' : '' }}</p>
        <p v-if="row.question" class="clarification-copy">{{ row.question }}</p>
        <p v-if="row.contacted_at">社区已记录回电联系。</p>
        <template v-if="ownStaffReply(row)">
          <details v-if="row.purpose === 'exam_registration'">
            <summary>查看文字回复</summary>
            <p class="clarification-copy">{{ row.reply }}</p>
          </details>
          <p v-else class="clarification-copy"><strong>社区答复</strong> {{ row.reply }}</p>
        </template>
        <button v-if="unread(row)" class="secondary" :disabled="busy" @click="markRead(row.id)">标为已读</button>
        <template v-if="ownStaffReply(row)">
          <p v-if="row.heard_at">已听完社区回复</p>
          <p class="muted">点击朗读后，朗读文字会交给腾讯云转成语音。</p>
          <VerifiedSpeech label="听社区回复" :request-part="replySpeech(row.id)" @completed="markHeard(row)" />
        </template>
        <RouterLink :to="'/notices/' + row.notice_id">查看相关公告</RouterLink>
      </article>
    </template>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { accountChanged, request, stored } from './communityApi'
import { consumeHelpQuestion, newHelpId } from './residentHelp.mjs'
import VerifiedSpeech from './VerifiedSpeech.vue'

const route = useRoute()
const base = '/api/me/help'
const labels = { pending: '待工作人员受理', claimed: '工作人员处理中', completed: '社区已办结' }
const noticeId = computed(() => /^\d{1,12}$/.test(String(route.query.notice ?? '')) ? String(route.query.notice) : '')
const seniorQuery = computed(() => route.query.senior === '1' ? { senior: '1' } : {})
const backToNotice = computed(() => noticeId.value
  ? (seniorQuery.value.senior ? '/senior/notices/' : '/notices/') + noticeId.value
  : seniorQuery.value.senior ? '/senior' : '/')
const signedIn = ref(false)
const rows = ref([])
const options = ref(null)
const busy = ref(false)
const loaded = ref(false)
const error = ref('')
const message = ref('')
const recipient = ref('')
const attach = ref(false)
const question = ref('')
const callback = ref(false)
const ruleConfirmed = ref(false)
const sent = ref({ family: false, staff: false })
let attempt
let owner

function isCurrent(view) {
  if (view !== owner || !view) return false
  if (stored('access_token') === view.token) return true
  syncIdentity()
  return false
}

function privateRequest(path = '', settings = {}, view = owner) {
  if (!isCurrent(view) || !view.token) return Promise.reject(new Error('请重新登录后打开消息。'))
  const signal = settings.signal && typeof AbortSignal.any === 'function'
    ? AbortSignal.any([settings.signal, view.controller.signal])
    : settings.signal || view.controller.signal
  return request(base + path, { ...settings, accessToken: view.token, signal })
}

async function run(operation) {
  const view = owner
  if (!isCurrent(view) || !signedIn.value || busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  try {
    await operation(() => isCurrent(view))
  } catch (failure) {
    if (!isCurrent(view)) return
    if (failure.status === 401) {
      resetView(view.token)
      signedIn.value = false
    }
    error.value = failure.message
  } finally {
    if (isCurrent(view)) busy.value = false
  }
}

async function loadData(current) {
  const id = noticeId.value
  const data = await privateRequest(id ? '/options/' + id : '')
  if (!current()) return
  if (id) {
    if (options.value?.family?.id !== data.family?.id && recipient.value === 'family') recipient.value = ''
    if (!data.examRegistrationAvailable && recipient.value === 'exam_registration') recipient.value = ''
    if (!data.noticeRuleAvailable && recipient.value === 'notice_rule') recipient.value = ''
    options.value = data
  } else {
    rows.value = data
  }
  loaded.value = true
}

function load() { return run(loadData) }

function submit() {
  return run(async current => {
    const choice = recipient.value
    const exam = choice === 'exam_registration'
    const rule = choice === 'notice_rule'
    const target = exam || rule ? 'staff' : choice
    const family = options.value?.family
    if (!options.value || (target !== 'staff' && (target !== 'family' || !family?.id))) {
      throw new Error('请选择本次求助接收人')
    }
    if (exam && !options.value.examRegistrationAvailable) throw new Error('当前公告暂不提供报名核实')
    if (rule && (!options.value.noticeRuleAvailable || !ruleConfirmed.value)) throw new Error('请先核对通用问题并勾选确认')
    if (!exam && (attach.value || rule) && !question.value.trim()) throw new Error('请填写要一起发送的问题')
    const data = {
      recipient: target, question: exam ? '我报名成功了吗？' : (attach.value || rule ? question.value.trim() : ''),
      callback: !exam && !rule && target === 'staff' && callback.value,
      ...(target === 'family' ? { familyId: family?.id } : {}),
      ...(exam ? { purpose: 'exam_registration' } : {}),
      ...(rule ? { purpose: 'notice_rule' } : {}),
    }
    const signature = JSON.stringify(data)
    if (attempt?.signature !== signature) attempt = { signature, id: newHelpId() }
    await privateRequest('/' + noticeId.value, { method: 'POST', data: { ...data, id: attempt.id } })
    if (!current()) return
    message.value = '已发送给' + (target === 'family' ? family.name : '社区工作人员') + '。'
    sent.value = { ...sent.value, [choice]: true }
    recipient.value = ''
    callback.value = false
    attach.value = false
    ruleConfirmed.value = false
    attempt = null
  })
}

function ownStaffReply(row) { return row.recipient === 'staff' && row.direction === 'sent' && Boolean(row.reply) }

function unread(row) { return !row.read_at && (row.direction === 'received' || ownStaffReply(row)) }

function markRead(id) {
  return run(async current => {
    await privateRequest('/' + id + '/read', { method: 'POST' })
    if (current()) await loadData(current)
  })
}

function replySpeech(id) {
  const view = owner
  return (part, signal) => privateRequest('/' + id + '/speech?part=' + part, { method: 'POST', signal }, view)
}

async function markHeard(row) {
  const view = owner
  if (row.purpose !== 'exam_registration' || !isCurrent(view) || !rows.value.some(item => item.id === row.id)) return
  try {
    await privateRequest('/' + row.id + '/heard', { method: 'POST', data: {} }, view)
    if (isCurrent(view)) await load()
  } catch {
    if (isCurrent(view)) message.value = '已播放完毕，暂未同步收听状态。'
  }
}

function resetView(token) {
  owner?.controller.abort()
  owner = { token, controller: new AbortController() }
  busy.value = false
  loaded.value = false
  rows.value = []
  options.value = null
  message.value = ''
  error.value = ''
  recipient.value = ''
  attach.value = false
  callback.value = false
  ruleConfirmed.value = false
  sent.value = { family: false, staff: false }
  signedIn.value = Boolean(token)
  question.value = ''
  attempt = null
}

function syncIdentity() {
  const token = stored('access_token')
  if (owner?.token === token) return
  resetView(token)
  consumeHelpQuestion(noticeId.value, token)
  if (signedIn.value) load()
}

function checkInteraction(event) {
  if (isCurrent(owner)) return
  event.preventDefault()
  event.stopPropagation()
}

function storageChanged(event) {
  if (event.key === 'access_token' || event.key === null) syncIdentity()
}

watch(noticeId, id => {
  const token = stored('access_token')
  const sameAccount = !owner || owner.token === token
  resetView(token)
  const draft = consumeHelpQuestion(id, token, purpose => {
    if (token && sameAccount && purpose === 'notice_rule') recipient.value = 'notice_rule'
  })
  if (token && sameAccount) question.value = draft.slice(0, 500)
  if (signedIn.value) load()
}, { immediate: true })

onMounted(() => {
  window.addEventListener('storage', storageChanged)
  window.addEventListener(accountChanged, syncIdentity)
  window.addEventListener('focus', syncIdentity)
  document.addEventListener('visibilitychange', syncIdentity)
  syncIdentity()
})

onBeforeUnmount(() => {
  window.removeEventListener('storage', storageChanged)
  window.removeEventListener(accountChanged, syncIdentity)
  window.removeEventListener('focus', syncIdentity)
  document.removeEventListener('visibilitychange', syncIdentity)
  const view = owner
  owner = undefined
  view?.controller.abort()
})
</script>
