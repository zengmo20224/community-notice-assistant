<template>
  <div class="form-stack resident-records">
    <RouterLink to="/account" class="back-link">← 返回我的账号</RouterLink>
    <header class="resident-page-head">
      <div>
        <h1>家庭关注</h1>
        <p v-if="needLogin">登录后可以查看家人所在楼栋的安排。</p>
        <p v-else>转告家人后，点「已转告家人」。</p>
      </div>
      <RouterLink v-if="needLogin" class="resident-link" to="/account">登录居民账号</RouterLink>
      <button v-else type="button" class="secondary" :disabled="busy" @click="load">刷新安排</button>
    </header>
    <p v-if="error" class="callout error" role="alert">{{ error }}</p>
    <p v-if="busy && !loaded && !needLogin" class="resident-empty" role="status">正在读取家庭关注…</p>
    <div v-if="loaded && !entries.length" class="resident-empty">
      <h2>还没有关注</h2>
      <p>在通知详情展开「关注此事项，转告家人」，选择要关注的楼栋。</p>
      <RouterLink class="resident-link" to="/">查看社区公告</RouterLink>
    </div>
    <article v-for="entry in entries" :key="entry.noticeId + ':' + entry.building" class="panel form-stack resident-record">
      <header class="resident-record-head">
        <div class="family-record-line">
          <strong>{{ entry.building }}</strong>
          <span class="family-status" :data-status="entry.status">{{ labels[entry.status] }}</span>
        </div>
        <h2>{{ entry.title }}</h2>
      </header>
      <FamilyArrangement :entry="entry" />
      <div class="form-actions resident-record-actions">
        <button v-if="entry.status !== 'relayed'" type="button" class="primary" :disabled="busy" @click="relay(entry)">已转告家人</button>
        <button type="button" class="secondary" :disabled="busy" @click="remove(entry)">取消关注</button>
      </div>
    </article>
  </div>
</template>

<script setup>
import './family-design.css'
import { ref } from 'vue'
import { useFamilyAccount } from './useFamilyAccount'
import { request } from './communityApi'
import FamilyArrangement from './FamilyArrangement.vue'

const path = '/api/me/family-follows'
const labels = { pending: '待转告', relayed: '已转告', relay_again: '安排有变化，待重新转告' }
const entries = ref([])
const loaded = ref(false)
const busy = ref(false)
const error = ref('')
const needLogin = ref(false)

const account = useFamilyAccount(view => {
  entries.value = []
  error.value = ''
  loaded.value = false
  busy.value = false
  needLogin.value = !view.accessToken
  if (view.accessToken) load()
})

async function perform(operation) {
  const view = account.snapshot()
  if (!view?.accessToken || busy.value) return
  busy.value = true
  error.value = ''
  try {
    await operation(view)
  } catch (failure) {
    if (!account.current(view)) return
    if (failure.status === 401) {
      needLogin.value = true
      entries.value = []
      loaded.value = false
    }
    error.value = failure.message
  } finally {
    if (account.current(view)) busy.value = false
  }
}

function options(view) {
  return { accessToken: view.accessToken, signal: view.controller.signal }
}

async function refresh(view) {
  const result = await request(path, options(view))
  if (!account.current(view)) return
  entries.value = result
  loaded.value = true
  needLogin.value = false
}

function load() { return perform(refresh) }

function relay(entry) {
  return perform(async view => {
    if (!entries.value.includes(entry)) return
    try {
      const { noticeId, building, revision } = entry
      const updated = await request(path + '/relay', {
        ...options(view), method: 'POST', data: { noticeId, building, revision }
      })
      if (account.current(view)) entries.value = entries.value.map(item => item === entry ? updated : item)
    } catch (failure) {
      if (account.current(view) && failure.status === 409) await refresh(view)
      throw failure
    }
  })
}

function remove(entry) {
  return perform(async view => {
    if (!entries.value.includes(entry)) return
    const { noticeId, building } = entry
    const query = new URLSearchParams({ noticeId, building })
    await request(path + '?' + query, { ...options(view), method: 'DELETE' })
    if (account.current(view)) entries.value = entries.value.filter(item => item !== entry)
  })
}
</script>
