<template>
  <section :class="{ 'resident-records resident-history': !staff }">
    <RouterLink :to="staff ? '/staff' : '/account'" :class="{ 'back-link': !staff }">← {{ staff ? '工作台' : '我的账户' }}</RouterLink>
    <h1 v-if="staff">居民问答记录</h1>
    <header v-else class="resident-page-head">
      <div>
        <h1>我的问答记录</h1>
        <p>查看自己提过的问题、当时的答复和引用来源。</p>
      </div>
    </header>
    <p v-if="busy" :class="{ 'resident-empty': !staff }" role="status">正在读取问答记录…</p>
    <p v-else-if="error" :class="{ 'resident-empty': !staff }" role="alert">{{ error }} <RouterLink v-if="loginRequired" :to="staff ? '/staff/login' : '/account'">前往登录</RouterLink></p>
    <template v-else>
      <section v-if="staff && frequent.length" class="panel staff-frequent"><h2>居民常问</h2>
        <ul><li v-for="item in frequent" :key="item.notice_id+'-'+item.version+'-'+item.question">{{ item.question }} · {{ item.occurrences }} 次</li></ul>
      </section>
      <div v-if="!records.length && !staff" class="resident-empty">
        <h2>还没有问答记录</h2>
        <p>登录后在公告详情提问，答复会保存在这里。</p>
        <RouterLink class="resident-link" to="/">查看社区公告</RouterLink>
      </div>
      <p v-else-if="!records.length">还没有问答记录。</p>
      <article v-for="item in records" :key="item.id" class="history-card">
        <small>{{ item.title }} · {{ displayDate(item.created_at) }} · 第 {{ item.version }} 版</small>
        <h2>{{ item.question }}</h2>
        <template v-if="item.basis === 'staff_clarification' && item.clarification">
          <p v-if="!staff" class="callout" :id="'history-formal-status-' + item.id" data-testid="history-formal-status">{{ clarificationHistoryStatus(item.clarification_status) }}</p>
          <template v-if="item.answer?.trim() && item.answer.trim() !== item.clarification.answer?.trim()">
            <h3>当时的答复</h3>
            <p>{{ item.answer }}</p>
          </template>
          <details open>
            <summary>当时的正式补充说明原文 · {{ item.clarification.title }}</summary>
            <blockquote>{{ item.clarification.answer }}</blockquote>
            <RouterLink v-if="!staff" :to="{ name: 'NoticeDetail', params: { id: item.notice_id }, query: { questionRecord: item.id } }" :aria-describedby="'history-formal-status-' + item.id">查看正式补充说明</RouterLink>
            <RouterLink v-else :to="clarificationLocation(item.clarification)">查看正式补充说明</RouterLink>
          </details>
          <details v-for="ref in item.background_citations" :key="clarificationCitationKey(ref)">
            <summary>原通知背景 · {{ ref.title }}第 {{ ref.paragraph }} 段</summary>
            <blockquote>{{ ref.text }}</blockquote>
            <RouterLink :to="paragraphLocation(ref)">在原通知中定位</RouterLink>
          </details>
        </template>
        <template v-else>
          <h3>当时的答复</h3>
          <p>{{ item.answer }}</p>
          <details v-for="ref in item.citations" :key="clarificationCitationKey(ref)">
            <summary>当时引用的第 {{ ref.paragraph }} 段</summary>
            <blockquote>{{ ref.text }}</blockquote>
            <RouterLink :to="paragraphLocation(ref)">在公告中定位</RouterLink>
          </details>
        </template>
        <RouterLink :to="'/notices/'+item.notice_id">查看当前公告</RouterLink>
      </article>
    </template>
  </section>
</template>
<script setup>
import StaffHeader from './StaffHeader.vue'
import './family-design.css'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { accountChanged, request, displayDate, stored } from './communityApi'
import { clarificationCitationKey, clarificationHistoryStatus, clarificationLocation } from './clarificationState.mjs'
const route = useRoute()
const staff = computed(() => route.path.startsWith('/staff/'))
const records = ref([]), frequent = ref([]), busy = ref(true), error = ref('')

const loginRequired = ref(false)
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

function paragraphLocation(ref) {
  return { name: 'NoticeDetail', params: { id: ref.notice_id },
    query: { version: ref.version, paragraph: ref.paragraph, source: 1 } }
}

watch([staff, identity], async ([isStaff, token], _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  records.value = []
  frequent.value = []
  busy.value = true
  error.value = ''
  loginRequired.value = false
  try {
    const data = await request(isStaff ? '/api/staff/qa-history' : '/api/me/questions',{ staff:true,signal:controller.signal })
    if (controller.signal.aborted || token !== stored('access_token')) return
    records.value = isStaff ? data.records : data
    frequent.value = isStaff ? data.frequent : []
  } catch (failure) {
    if (!controller.signal.aborted) {
      error.value = failure.message
      loginRequired.value = [401, 403].includes(failure.status)
    }
  }
  finally { if(!controller.signal.aborted) busy.value = false }
},{ immediate:true, flush:'sync' })
</script>
<style scoped>
.history-card { margin: 1rem 0; padding: 1.25rem; border: 1px solid var(--border); border-radius: 12px; background: var(--white) }
.history-card h2 { font-size: 1.2em; margin: .6em 0 }
</style>
