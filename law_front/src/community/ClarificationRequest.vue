<template>
  <div class="form-stack question-followup">
    <h3>向社区提交未解问题</h3>
    <p class="muted">如果你的问题仍未解决，可以提交给社区工作人员处理。提交前请检查并删除个人信息。</p>
    <button v-if="!preview && !receipt" type="button" class="secondary" :disabled="!question || disabled" @click="prepare">预览脱敏问题</button>
    <template v-if="receipt">
      <p class="callout" role="status">已提交给社区，回执编号 {{ receipt.id }}。当前等待工作人员处理。</p>
      <button type="button" class="secondary" :disabled="!question || disabled" @click="prepare">预览另一条问题</button>
    </template>
    <form v-if="preview" class="form-stack" @submit.prevent="submit">
      <fieldset class="form-stack" :disabled="busy || disabled">
        <p>请删除预览中的姓名、详细住址、证件号等个人信息，再确认发送。自动隐藏只能识别部分格式。</p>
        <div class="two-columns">
          <label>适用楼栋
            <select v-model="preview.building" @change="previewChanged">
              <option value="">不限楼栋</option>
              <option v-for="option in buildings" :key="option">{{ option }}</option>
            </select>
          </label>
          <label>适用办理日期（留空表示不限）<input v-model="preview.target_date" type="date" @change="previewChanged"></label>
        </div>
        <label>脱敏后的问题<textarea v-model.trim="preview.question" rows="3" maxlength="500" required @input="previewChanged"></textarea></label>
        <label class="check-label"><input v-model="confirmed" type="checkbox"> 我已确认预览中没有个人信息</label>
        <div class="form-actions">
          <button type="submit" class="primary" :disabled="!confirmed || !preview.question">{{ busy ? '正在提交…' : '提交给社区' }}</button>
          <button type="button" class="secondary" @click="preview = null; error = ''">取消预览</button>
        </div>
      </fieldset>
    </form>
    <p v-if="error" role="alert" class="callout error">{{ error }}
      <button v-if="stale" type="button" class="secondary" @click="$emit('refresh')">刷新到最新版本</button>
    </p>
  </div>
</template>

<script setup>
import { onUnmounted, ref } from 'vue'
import { request } from './communityApi'
import { clarificationRequest, redactQuestion } from './clarificationState.mjs'

const props = defineProps({
  notice: { type: Object, required: true },
  question: String,
  building: String,
  buildings: { type: Array, default: () => [] },
  date: String,
  disabled: Boolean
})
defineEmits(['refresh'])
const preview = ref(null)
const confirmed = ref(false)
const receipt = ref(null)
const error = ref('')
const stale = ref(false)
const busy = ref(false)
let controller

function newRequestId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  const digits = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return `${digits.slice(0, 8)}-${digits.slice(8, 12)}-4${digits.slice(13, 16)}-8${digits.slice(17, 20)}-${digits.slice(20)}`
}

function prepare() {
  preview.value = {
    question: redactQuestion(props.question),
    building: props.building,
    target_date: props.date,
    request_id: newRequestId()
  }
  confirmed.value = false
  receipt.value = null
  error.value = ''
}

function previewChanged() {
  confirmed.value = false
  preview.value.request_id = newRequestId()
}

async function submit() {
  if (!preview.value || !confirmed.value || busy.value || props.disabled || stale.value) return
  if (redactQuestion(preview.value.question) !== preview.value.question) {
    preview.value.question = redactQuestion(preview.value.question)
    previewChanged()
    error.value = '预览中仍有可识别的个人信息，已隐藏。请再次核对后提交。'
    return
  }
  controller = new AbortController()
  busy.value = true
  error.value = ''
  try {
    receipt.value = await request('/api/notices/' + props.notice.id + '/clarification-requests', {
      staff: true, method: 'POST', data: clarificationRequest(props.notice, preview.value), signal: controller.signal
    })
    preview.value = null
  } catch (failure) {
    if (controller.signal.aborted) return
    if (failure.status === 401) { error.value = '请先登录居民账号，再提交需要人工跟进的问题。'; return }
    stale.value = [404, 409, 410].includes(failure.status)
    error.value = stale.value
      ? '通知或关联依据已有变化。请刷新并重新核对问题后提交。'
      : failure.status ? failure.message : '暂时无法连接社区服务。已保留预览，可以重试提交。'
  } finally {
    busy.value = false
  }
}

onUnmounted(() => controller?.abort())
</script>
