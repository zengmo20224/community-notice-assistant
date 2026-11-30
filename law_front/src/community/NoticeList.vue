<template>
  <div class="bulletin-index">
    <header class="bulletin-heading">
      <h1>社区通知</h1>
      <label class="search-field">
        <span class="sr-only">搜索社区通知</span>
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6"/><path d="m15 15 4 4" stroke-linecap="round"/></svg>
        <input v-model="search" type="search" placeholder="搜索社区通知">
      </label>
    </header>

    <section class="bulletin-family" aria-label="通知分类">
      <div class="bulletin-controls">
        <div class="bulletin-tabs" aria-label="通知分类">
          <button type="button" :aria-pressed="!familyOnly" @click="familyOnly = false">全部通知</button>
          <button ref="familyTab" type="button" :aria-pressed="familyOnly" @click="familyOnly = true">家庭关注</button>
        </div>
        <button ref="settingsButton" type="button" class="bulletin-utility" :aria-expanded="showSettings" aria-controls="family-settings" @click="toggleSettings">
          <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true">
            <path d="M4 7h6m4 0h6M4 17h10m4 0h2"/><circle cx="12" cy="7" r="2"/><circle cx="16" cy="17" r="2"/>
          </svg>
          关注设置
        </button>
      </div>
      <form v-show="showSettings" id="family-settings" class="family-settings form-stack" @submit.prevent="saveSettings">
        <label>家中是否有老人
          <select ref="householdField" v-model="settingsDraft.household">
            <option value="">暂不填写</option>
            <option value="senior">有</option>
            <option value="none">没有</option>
          </select>
        </label>
        <label class="check-label">
          <input v-model="settingsDraft.health" type="checkbox">
          关注长者健康通知
        </label>
        <p class="muted">可单独选择关注主题。设置保存在当前浏览器。</p>
        <div><button type="submit" class="primary">保存关注设置</button></div>
      </form>
      <p v-if="settingsStatus" class="muted" role="status">{{ settingsStatus }}</p>
    </section>

    <p v-if="error" class="callout error" role="status">{{ error }}<span v-if="lastUpdated"> 上次更新 {{ lastUpdated }}。</span></p>
    <section class="bulletin-results" aria-label="通知列表">
      <div class="bulletin-results-bar">
        <p v-if="loaded" class="bulletin-count" role="status">{{ totalLabel }}</p>
        <div class="bulletin-result-tools">
          <label class="bulletin-unread-filter">
            <input v-model="unread" type="checkbox">
            只看未读<span v-if="unread && unreadCount">（{{ unreadCount }}）</span>
          </label>
          <button class="bulletin-utility" type="button" aria-label="刷新通知" :disabled="busy" @click="load(true)">刷新</button>
        </div>
      </div>
      <p v-if="busy && !loaded" class="empty" role="status">正在读取通知…</p>
      <ul v-else-if="shown.length" class="bulletin-list">
        <li v-for="notice in shown" :key="notice.id" class="bulletin-row">
          <div class="bulletin-date">
            <span>{{ notice.category || '社区通知' }}</span>
            <time v-if="notice.published_at" :datetime="notice.published_at">{{ displayDate(notice.published_at) }}</time>
          </div>
          <div class="bulletin-copy">
            <h2>
              <RouterLink class="bulletin-title" :to="{ name: 'NoticeDetail', params: { id: notice.id } }">{{ notice.title }}</RouterLink>
            </h2>
            <div class="bulletin-meta">
              <span v-if="notice.issuer">{{ notice.issuer }}</span>
              <time v-if="notice.effective_at" :datetime="notice.effective_at">生效于 {{ displayDate(notice.effective_at) }}</time>
              <span v-if="notice.parent_notice_id" class="tag bulletin-mark correction-tag">更正</span>
              <span v-if="isUnread(notice, read)" class="tag bulletin-mark unread-tag">未读</span>
            </div>
          </div>
        </li>
      </ul>
      <div v-else-if="loaded && familyOnly && !eligible.length" class="empty">
        <p>{{ settings.health ? '暂时没有匹配的通知。' : '你还没有关注长者健康通知。' }}</p>
        <button v-if="!settings.health" type="button" class="secondary" @click="openSettings">设置关注主题</button>
        <button v-else type="button" class="secondary" @click="familyOnly = false">查看全部通知</button>
      </div>
      <p v-else-if="loaded" class="empty">{{ search.trim() ? '没有找到符合条件的通知。' : unread ? '没有未读通知。' : '暂无已发布的通知。' }}</p>
    </section>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { displayDate, remember, request, stored } from './communityApi'
import { filterNotices, isUnread, readMap } from './noticeState.mjs'
import './bulletin-list.css'

import { familyStorageKey, matchesFamilyHealth, readFamilySettings } from './familySettings.mjs'

const familyOnly = ref(false)
const familyTab = ref(null)
const settingsButton = ref(null)
const householdField = ref(null)
const showSettings = ref(false)
const settings = ref(readFamilySettings(stored(familyStorageKey)))
const settingsDraft = ref({ ...settings.value })
const settingsStatus = ref('')
const notices = ref([])
const busy = ref(false)
const loaded = ref(false)
const error = ref('')
const lastUpdated = ref('')
const unread = ref(false)
const search = ref('')
const read = ref(readMap(stored('community-read-versions')))
const eligible = computed(() => familyOnly.value
  ? notices.value.filter(notice => matchesFamilyHealth(notice, settings.value)) : notices.value)
const shown = computed(() => filterNotices(eligible.value, { unread: unread.value, search: search.value, read: read.value }))
const unreadCount = computed(() => eligible.value.filter(notice => isUnread(notice, read.value)).length)
const totalLabel = computed(() => loaded.value ? (search.value.trim() || unread.value ? '显示 ' + shown.value.length + ' 条通知' : '共 ' + eligible.value.length + ' 条通知') : '按最近发布时间排列')
let timer
let controller

async function openSettings() {
  settingsDraft.value = { ...settings.value }
  settingsStatus.value = ''
  showSettings.value = true
  await nextTick()
  householdField.value?.focus()
}

function toggleSettings() {
  if (!showSettings.value) return openSettings()
  showSettings.value = false
  settingsButton.value?.focus()
}

async function saveSettings() {
  const encoded = JSON.stringify(settingsDraft.value)
  settings.value = readFamilySettings(encoded)
  remember(familyStorageKey, encoded)
  showSettings.value = false
  familyOnly.value = true
  unread.value = false
  search.value = ''
  settingsStatus.value = stored(familyStorageKey) === encoded
    ? '关注设置已保存。' : '关注设置已应用于当前页面。'
  await nextTick()
  familyTab.value?.focus()
}

async function load(force = false) {
  if ((!force && document.hidden) || busy.value) return
  controller = new AbortController()
  busy.value = true
  try {
    const data = await request('/api/notices', { signal: controller.signal })
    notices.value = data.items ?? data.notices ?? data
    lastUpdated.value = new Intl.DateTimeFormat('zh-CN', { timeStyle: 'short' }).format(new Date())
    loaded.value = true
    error.value = ''
  } catch (failure) {
    if (failure.name !== 'AbortError') error.value = '暂时无法更新通知，请稍后重试。'
  } finally {
    busy.value = false
  }
}

function refreshVisible() {
  read.value = readMap(stored('community-read-versions'))
  load()
}

function refreshStorage(event) {
  if (event.key === familyStorageKey || event.key === null) {
    settings.value = readFamilySettings(event.newValue)
  }
  refreshVisible()
}

onMounted(() => {
  load(true)
  timer = setInterval(load, 20000)
  document.addEventListener('visibilitychange', refreshVisible)
  window.addEventListener('focus', refreshVisible)
  window.addEventListener('storage', refreshStorage)
})
onUnmounted(() => {
  clearInterval(timer)
  controller?.abort()
  document.removeEventListener('visibilitychange', refreshVisible)
  window.removeEventListener('focus', refreshVisible)
  window.removeEventListener('storage', refreshStorage)
})
</script>
