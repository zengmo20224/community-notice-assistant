<template>
  <details class="senior-archive" @toggle="toggled">
    <summary>找其他通知</summary>
    <p v-if="loading" role="status">正在找通知…</p>
    <div v-else-if="error" role="status">{{ error }} <button type="button" @click="load">重试</button></div>
    <ul v-else-if="items.length">
      <li v-for="item in items" :key="item.id">
        <RouterLink :to="{ name: 'SeniorNotice', params: { id: item.id } }">{{ item.title }}</RouterLink>
      </li>
    </ul>
    <p v-else>暂时没有已发布的通知。</p>
  </details>
</template>

<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { request } from './communityApi'

const items = ref([])
const loading = ref(false)
const error = ref('')
let pending

async function load() {
  pending?.abort()
  const controller = new AbortController()
  pending = controller
  loading.value = true
  error.value = ''
  try {
    const data = await request('/api/notices', { signal: controller.signal })
    if (!controller.signal.aborted) items.value = data.items ?? data.notices ?? data
  } catch {
    if (!controller.signal.aborted) error.value = '通知暂时没打开。'
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

function toggled(event) {
  if (event.currentTarget.open) load()
  else pending?.abort()
}
onBeforeUnmount(() => pending?.abort())
</script>

<style scoped>
.senior-archive { margin-block-start: 1.3em; border-block: 1px solid var(--border); }
.senior-archive summary { padding: .65em 0; min-height: 54px; color: var(--blue); font-weight: 650; cursor: pointer; }
.senior-archive ul { list-style: none; margin: 0; }
.senior-archive li { border-block-start: 1px solid var(--border); }
.senior-archive li a { display: flex; align-items: center; min-height: 56px; padding: .55em .2em; overflow-wrap: anywhere; }
.senior-archive p, .senior-archive div { margin-block: .6em; }
.senior-archive button { min-height: 48px; border: 1px solid var(--border); background: var(--white); color: var(--ink); }
</style>

