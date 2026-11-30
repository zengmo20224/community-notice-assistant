<template>
  <section class="senior-home" aria-labelledby="senior-home-heading">
    <div class="senior-home-intro">
      <h1 id="senior-home-heading">社区通知</h1>
    </div>
    <div v-if="current" class="senior-home-card">
      <p class="senior-home-eyebrow">
        <span class="senior-home-marker" aria-hidden="true"></span>
        {{ current.speech_mode === 'brief_recall' ? '上次播报纠错' : current.speech_mode === 'changes' ? '这条通知有更新' : current.speech_mode === 'current_arrangement' ? '当前办理安排' : '当前通知' }}
      </p>
      <h2>{{ current.title }}</h2>
      <p v-if="current.scope_notice" class="senior-home-scope">{{ current.scope_notice }}</p>
      <div class="senior-home-actions">
        <VerifiedSpeech ref="player" label="听通知" :before-play="prepareAudio" :request-part="readAudio"
          prefetch allow-device-fallback @started="recordStart" @completed="recordFinish"
          @failed="audioFailed" @stopped="stopPlayback">
          <template #default="{ busy }">
            <svg viewBox="0 0 32 32" width="30" height="30" fill="none" stroke="currentColor"
              stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <rect v-if="busy" x="9" y="9" width="14" height="14" rx="2" />
              <path v-else d="M5 12h5l7-6v20l-7-6H5zM21 12a6 6 0 0 1 0 8m3.5-11a10 10 0 0 1 0 14" />
            </svg>
            {{ busy ? '停止播放' : '听通知' }}
          </template>
          <template #status="{ busy, status }">
            <p v-if="busy && status" class="muted" role="status">{{ status }}</p>
          </template>
        </VerifiedSpeech>
        <RouterLink class="senior-home-ask" :to="noticeLink('ask')">
          <svg viewBox="0 0 32 32" width="30" height="30" fill="none" stroke="currentColor"
            stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M27 15a11 11 0 0 1-11 11H8l-3 2 1-6a11 11 0 1 1 21-7Z" />
            <path d="M12.5 12a3.6 3.6 0 1 1 4 4.5v1m0 3h.01" />
          </svg>
          问社区
        </RouterLink>
      </div>
      <p v-if="message" class="senior-home-status" role="status">{{ message }}</p>
      <div class="senior-home-tools">
        <RouterLink :to="noticeLink()">看通知</RouterLink>
        <button v-if="hasNext || finished" type="button" @click="skipNotice">
          {{ hasNext ? '下一条' : '结束' }}
        </button>
      </div>
    </div>
    <div v-else class="senior-home-card senior-home-empty" role="status">
      <p v-if="loading">正在读取通知…</p>
      <template v-else>
        <p>{{ message || '暂时没有更多待听通知。' }}</p>
        <button v-if="message || passed.size" type="button" @click="resetQueue">重新读取</button>
      </template>
    </div>
    <SeniorArchive />
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { accountChanged, remember, request, stored } from './communityApi'
import { listeningHistory } from './listeningHistory.mjs'
import { listeningService, localChineseVoice, nextNotice } from './seniorHomeListening.mjs'
import VerifiedSpeech from './VerifiedSpeech.vue'
import SeniorArchive from './SeniorArchive.vue'
import './senior-home.css'

const service = listeningService(request, listeningHistory(stored, remember))
const account = () => stored('access_token') || ''
const player = ref(null)
const queue = ref([])
const current = ref(null)
const passed = ref(new Set())
const loading = ref(true)
const message = ref('')
const finished = ref(false)
const hasNext = computed(() => queue.value.some(item => item.item_id !== current.value?.item_id &&
  !passed.value.has(item.item_id)))
let queueRequest
let playback
let lastAccount = account()

function noticeLink(view) {
  return { path: '/senior/notices/' + current.value.notice_id, query: view ? { view } : {} }
}

function cancelPlayback() {
  const job = playback
  playback = null
  job?.controller.abort()
  player.value?.stop(false)
}

function stopPlayback() {
  cancelPlayback()
  message.value = ''
  if (!document.hidden) refreshQueue()
}

function choose(item) {
  cancelPlayback()
  current.value = item
  finished.value = false
  message.value = ''
}

async function refreshQueue() {
  queueRequest?.abort()
  const controller = new AbortController()
  const identity = account()
  queueRequest = controller
  loading.value = true
  try {
    const rows = await service.queue(identity, '', controller.signal)
    if (controller.signal.aborted || identity !== account()) return
    queue.value = rows
    if (playback) return
    const shown = current.value
    const selected = rows.find(item => item.notice_id === shown?.notice_id)
    if (finished.value && !selected) {
      const isCurrent = await service.keepCompletedNotice(shown, controller.signal)
      if (isCurrent || controller.signal.aborted || playback || current.value !== shown) return
    }
    const next = selected || nextNotice(rows, passed.value)
    if (next?.item_id !== current.value?.item_id) choose(next)
  } catch {
    if (!controller.signal.aborted) message.value = '暂时无法读取通知。请稍后重试。'
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

function resetQueue() {
  passed.value = new Set()
  queue.value = []
  choose(null)
  refreshQueue()
}

function skipNotice() {
  if (current.value) passed.value = new Set([...passed.value, current.value.item_id])
  choose(null)
  refreshQueue()
}

function valid(job) {
  return playback === job && !job.controller.signal.aborted && job.account === account()
}

async function prepare(signal) {
  if (!current.value) return null
  playback?.controller.abort()
  const controller = new AbortController()
  const job = { controller, account: account(), started: null }
  playback = job
  message.value = ''
  const result = await service.prepare(current.value, job.account, finished.value, controller.signal)
  if (!valid(job) || signal?.aborted) return null
  if (result.item.item_id !== current.value.item_id) finished.value = false
  current.value = result.item
  job.prepared = result
  return job
}

async function prepareAudio(signal) {
  return Boolean(await prepare(signal))
}

function readAudio(part, signal) {
  if (!playback || !valid(playback)) throw new Error('请重新读取通知。')
  return service.readPart(playback.prepared, part, signal)
}

function recordStart() {
  const job = playback
  if (!job || !valid(job)) return
  job.started = service.start(job.prepared, job.account, job.controller.signal).then(() => null, failure => failure)
}

async function recordFinish() {
  const job = playback
  if (!job?.started || !valid(job)) return
  try {
    const startFailure = await job.started
    if (!valid(job)) return
    if (startFailure) throw startFailure
    await service.complete(job.prepared, job.account, job.controller.signal)
    if (!valid(job)) return
    playback = null
    finished.value = true
    message.value = '这条通知已听完。'
  } catch (failure) {
    if (valid(job)) audioFailed(failure, '听完了，收听记录暂时未能保存。')
  }
}

function audioFailed(failure, text = '暂时无法播放。请选择「看通知」。') {
  cancelPlayback()
  if (failure?.status === 409 || failure?.status === 404) {
    message.value = '通知已更新，请重新听这条通知。'
    refreshQueue()
    return
  }
  message.value = text
}

function onAccountChange() {
  if (lastAccount === account()) return
  lastAccount = account()
  resetQueue()
}

function onVisibilityChange() {
  if (document.hidden) cancelPlayback()
  else {
    onAccountChange()
    refreshQueue()
  }
}

onMounted(() => {
  localChineseVoice(window)
  refreshQueue()
  window.addEventListener(accountChanged, onAccountChange)
  window.addEventListener('storage', onAccountChange)
  document.addEventListener('visibilitychange', onVisibilityChange)
})
onUnmounted(() => {
  queueRequest?.abort()
  cancelPlayback()
  window.removeEventListener(accountChanged, onAccountChange)
  window.removeEventListener('storage', onAccountChange)
  document.removeEventListener('visibilitychange', onVisibilityChange)
})
</script>

