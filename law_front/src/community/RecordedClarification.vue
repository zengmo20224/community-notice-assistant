<script setup>
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { accountChanged, request, stored } from './communityApi'
import { clarificationHistoryStatus, clarificationLocation } from './clarificationState.mjs'

const props = defineProps({ recordId: String, noticeId: String })
const record = ref(null), status = ref(''), busy = ref(false)
const reload = ref(0)

const identity = ref(stored('access_token'))
function syncIdentity() { identity.value = stored('access_token') }
onMounted(() => {
  window.addEventListener(accountChanged, syncIdentity)
  window.addEventListener('storage', syncIdentity)
})
onUnmounted(() => {
  window.removeEventListener(accountChanged, syncIdentity)
  window.removeEventListener('storage', syncIdentity)
})

watch(() => [props.recordId, props.noticeId, identity.value, reload.value], async ([id, noticeId, token], _, onCleanup) => {
  record.value = null
  status.value = ''
  if (!/^\d{1,15}$/.test(id || '')) {
    status.value = '问答记录编号无效。'
    return
  }
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  busy.value = true
  try {
    const item = await request('/api/me/questions/' + id, { staff: true, signal: controller.signal })
    if (controller.signal.aborted || token !== stored('access_token')) return
    if (String(item.notice_id) === noticeId && item.clarification) record.value = item
    else status.value = '此公告没有对应的正式答复记录。'
  } catch (failure) {
    if (controller.signal.aborted) return
    status.value = [401, 403].includes(failure.status) ? '请登录原提问账户后查看。'
      : failure.status === 404 ? '当前账户找不到这条问答记录。' : '暂时无法核验这条问答记录，请稍后重试。'
  } finally {
    if (!controller.signal.aborted) busy.value = false
  }
}, { immediate: true, flush: 'sync' })
</script>

<template>
  <section class="panel" aria-labelledby="recorded-formal-heading">
    <RouterLink to="/me/questions">返回我的问答记录</RouterLink>
    <h2 id="recorded-formal-heading">当时的正式补充说明</h2>
    <p v-if="busy" role="status">正在核对当前效力…</p>
    <p v-else-if="status" class="callout" data-testid="clarification-link-status" role="status">
      {{ status }} <button type="button" class="secondary" @click="reload++">重试</button>
    </p>
    <template v-else-if="record">
      <p class="callout" data-testid="clarification-link-status" role="status">{{ clarificationHistoryStatus(record.clarification_status) }}</p>
      <h3>{{ record.question }}</h3>
      <template v-if="record.answer?.trim() && record.answer.trim() !== record.clarification.answer?.trim()">
        <h4>当时的答复</h4>
        <p>{{ record.answer }}</p>
      </template>
      <h4>正式补充说明原文 · {{ record.clarification.title }}</h4>
      <blockquote>{{ record.clarification.answer }}</blockquote>
      <RouterLink v-if="record.clarification_status === 'active'" :to="clarificationLocation(record.clarification)">查看当前公开说明</RouterLink>
      <details v-if="record.background_citations?.length">
        <summary>原通知背景</summary>
        <blockquote v-for="ref in record.background_citations" :key="ref.notice_id + ':' + ref.paragraph">{{ ref.text }}</blockquote>
      </details>
    </template>
    <RouterLink :to="{ name: 'NoticeDetail', params: { id: noticeId } }">查看当前公告</RouterLink>
  </section>
</template>
