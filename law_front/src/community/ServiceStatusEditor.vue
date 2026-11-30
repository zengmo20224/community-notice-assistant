<template>
  <section id="service-status-review" class="form-stack" aria-labelledby="service-status-heading">
    <h3 id="service-status-heading">办理状态核准</h3>
    <p v-if="error" class="callout error" role="alert">{{ error }}</p>
    <p v-if="message" class="callout" role="status">{{ message }}</p>
    <p v-if="busy && !documents.length" role="status">正在读取正式通知…</p>
    <button v-if="!busy && !documents.length" type="button" class="secondary" @click="load">重新读取公开版本</button>

    <form v-if="documents.length" class="form-stack" @submit.prevent="preview">
      <fieldset class="form-stack" :disabled="busy">
        <label>公开通知版本
          <select v-model.number="form.source_notice_id">
            <option v-for="doc in documents" :key="doc.id" :value="doc.id">{{ doc.title }} · 第 {{ doc.version }} 版</option>
          </select>
        </label>
        <label>原文段落
          <select v-model.number="form.paragraph" required>
            <option :value="0" disabled>请选择原文段落</option>
            <option v-for="part in source?.paragraphs || []" :key="part.number" :value="part.number">
              第 {{ part.number }} 段 · {{ part.text.slice(0, 65) }}
            </option>
          </select>
        </label>
        <p v-if="paragraph" class="callout">{{ paragraph.text }}</p>
        <p class="muted">核准引用使用完整原文段落。段落须写明适用楼栋、事项、状态和日期。</p>
        <div class="two-columns">
          <label>办理事项<input v-model.trim="form.item" maxlength="100" required></label>
          <label>适用楼栋<input v-model.trim="form.building" maxlength="40" placeholder="例如 3号楼" required></label>
        </div>
        <div class="two-columns">
          <label>办理状态
            <select v-model="form.status">
              <option v-for="(label, key) in statuses" :key="key" :value="key">{{ label }}</option>
            </select>
          </label>
          <label>生效日期<input v-model="form.effective_from" type="date" required></label>
          <label>有效期末日（选填）<input v-model="form.effective_to" :min="form.effective_from" type="date"></label>
          <label v-if="form.status === 'rescheduled'">改到哪一天<input v-model="form.rescheduled_to" type="date" required></label>
        </div>
        <div class="form-actions">
          <button class="secondary" type="submit">预演居民将看到的状态</button>
        </div>
      </fieldset>
    </form>

    <div v-if="rehearsal" class="form-stack callout" aria-labelledby="service-status-preview">
      <h3 id="service-status-preview">发布预演</h3>
      <p><strong>发布前</strong> {{ rehearsal.before.message }}</p>
      <p><strong>发布后</strong> {{ rehearsal.after.message }}</p>
      <p v-if="rehearsal.after.status === 'conflict'">请核实同一天的记录。冲突期间，居民将收到联系社区核实的提示。</p>
      <p v-if="rehearsal.proposed.citation">依据《{{ rehearsal.proposed.citation.title }}》第 {{ rehearsal.proposed.citation.paragraph }} 段</p>
      <label class="check-label"><input v-model="confirmed" type="checkbox" :disabled="busy">已核对公开原文、适用范围和生效日期</label>
      <div class="form-actions">
        <button class="primary" type="button" :disabled="busy || !confirmed" @click="publish">核准并发布办理状态</button>
      </div>
    </div>

    <div v-if="records.length" class="form-stack">
      <h3>状态发布记录</h3>
      <ul class="staff-list">
        <li v-for="event in records" :key="event.id" class="form-stack">
          <p><strong>{{ event.building }} · {{ event.item }} · {{ statuses[event.status] }}</strong>
            <span class="muted"> {{ event.effective_from }} 生效<span v-if="event.effective_to">，至 {{ event.effective_to }}</span><span v-if="event.rescheduled_to">，新日期 {{ event.rescheduled_to }}</span></span></p>
          <p v-if="event.withdrawn" class="muted">已撤回</p>
          <p v-else-if="!event.citation" class="muted">依据已失效</p>
          <div v-if="!event.withdrawn" class="form-actions">
            <button v-if="withdrawing !== event.id" class="text-button" type="button" :disabled="busy" @click="withdrawing = event.id">撤回这条状态</button>
            <template v-else>
              <button class="danger" type="button" :disabled="busy" @click="withdraw(event.id)">确认撤回</button>
              <button class="secondary" type="button" :disabled="busy" @click="withdrawing = 0">返回</button>
            </template>
          </div>
        </li>
      </ul>
    </div>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { request } from './communityApi'

const props = defineProps({ noticeId: { type: Number, required: true } })
const statuses = { normal: '正常办理', paused: '暂停办理', rescheduled: '改期', resumed: '恢复办理', cancelled: '取消' }
const documents = ref([])
const records = ref([])
const error = ref('')
const message = ref('')
const busy = ref(false)
const rehearsal = ref(null)
const confirmed = ref(false)
const withdrawing = ref(0)
const form = reactive({
  source_notice_id: 0, paragraph: 0, item: '', building: '',
  status: 'normal', effective_from: '', effective_to: '', rescheduled_to: ''
})
const path = computed(() => '/api/staff/notices/' + props.noticeId + '/service-status')
const source = computed(() => documents.value.find(doc => doc.id === form.source_notice_id))
const paragraph = computed(() => source.value?.paragraphs.find(part => part.number === form.paragraph))

watch(() => form.source_notice_id, () => { form.paragraph = 0 }, { flush: 'sync' })
watch(() => form.status, status => {
  if (status !== 'rescheduled') form.rescheduled_to = ''
})
watch(form, resetRehearsal, { flush: 'sync' })

function resetRehearsal() {
  rehearsal.value = null
  confirmed.value = false
}

async function act(action) {
  busy.value = true
  error.value = ''
  message.value = ''
  try {
    await action()
  } catch (failure) {
    error.value = failure.message
    if (failure.status === 409) resetRehearsal()
  } finally {
    busy.value = false
  }
}

async function refresh() {
  const data = await request(path.value, { staff: true })
  documents.value = data.documents
  records.value = [...data.records].reverse()
  if (!source.value) form.source_notice_id = documents.value.find(doc => doc.id === props.noticeId)?.id || documents.value[0]?.id || 0
}

function load() {
  return act(refresh)
}

function payload() {
  return { ...form, source_version: source.value.version }
}

function post(suffix, data) {
  return request(path.value + suffix, { staff: true, method: 'POST', data })
}

function preview() {
  resetRehearsal()
  return act(async () => { rehearsal.value = await post('/preview', payload()) })
}

function publish() {
  return act(async () => {
    await post('/publish', { ...payload(), preview_token: rehearsal.value.preview_token })
    resetRehearsal()
    message.value = '办理状态已发布。'
    await refresh()
  })
}

function withdraw(id) {
  return act(async () => {
    await post('/' + id + '/withdraw')
    withdrawing.value = 0
    resetRehearsal()
    message.value = '此办理状态已撤回。'
    await refresh()
  })
}

onMounted(load)
</script>
