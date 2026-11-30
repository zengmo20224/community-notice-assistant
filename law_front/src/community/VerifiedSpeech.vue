<template>
  <div class="verified-speech">
    <button type="button" class="secondary" :aria-pressed="busy || externalBusy" @click="toggle">
      <slot :busy="busy || externalBusy">{{ busy ? '停止朗读' : label }}</slot>
    </button>
    <slot name="status" :busy="busy" :status="status">
      <p v-if="status" class="muted" role="status">{{ status }}</p>
    </slot>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { request } from './communityApi'
import { playbackStartEvent } from './listeningHistory.mjs'
import { offlineChinesePlayback } from './seniorHomeListening.mjs'

const props = defineProps({
  noticeId: Number,
  token: String,
  requestPart: Function,
  prefetch: Boolean,
  allowDeviceFallback: Boolean,
  beforePlay: Function,
  externalBusy: Boolean,
  label: { type: String, required: true },
})
const emit = defineEmits(['started', 'completed', 'failed', 'stopped'])
const busy = ref(false)
const status = ref('')
const owner = {}
let active

function release(session) {
  clearTimeout(session.deviceDeadline)
  session.stopDevice?.()
  session.stopDevice = null
  if (!session.player) return
  session.player.pause()
  session.player.removeAttribute('src')
  session.player.load()
  URL.revokeObjectURL(session.url)
  session.player = null
}

function stop(notify = true) {
  if (!active) return
  const session = active
  active = null
  session.controller.abort()
  release(session)
  busy.value = false
  status.value = ''
  if (notify) emit('stopped')
}

function stopOther(event) {
  if (event.detail !== owner) stop()
}

async function readPart(session, part) {
  const result = props.requestPart ? await props.requestPart(part, session.controller.signal) :
      await request('/api/notices/' + props.noticeId + '/voice/synthesize', {
      method: 'POST', data: { speech_token: session.token, part,
        ...(props.allowDeviceFallback && part === 0 ? { allow_device_fallback: true } : {}),
      }, signal: session.controller.signal,
    })
  if (props.allowDeviceFallback && part === 0 &&
      typeof result?.device_text === 'string' && result.device_text.trim()) {
    const deviceToken = props.requestPart ? result.deviceToken : session.token
    return { next: null, deviceText: result.device_text, deviceToken }
  }
  const next = result?.next_part
  if (result?.content_type !== 'audio/mpeg' || !result.audio_base64 ||
      (next !== null && next !== part + 1)) {
    throw new Error('语音片段不可用，请查看文字。')
  }
  return { next, binary: atob(result.audio_base64) }
}

async function prepare(session) {
  const clips = []
  let part = 0
  while (part !== null && active === session) {
    const clip = await readPart(session, part)
    clips.push(clip)
    part = clip.next
  }
  session.clips = clips
}

function failPlayback(session, failure) {
  if (active !== session) return
  stop(false)
  status.value = failure.name === 'NotAllowedError'
    ? '浏览器阻止了朗读，请允许播放音频后重试。'
    : failure.message || '暂时无法朗读，请查看文字。'
  emit('failed', failure)
}

function deviceTimeLeft(token) {
  try {
    const envelope = token.split('.')[0].replace(/-/g, '+').replace(/_/g, '/')
    const expires = JSON.parse(atob(envelope)).exp
    return Number.isSafeInteger(expires) ? expires * 1000 - Date.now() : 0
  } catch {
    return 0
  }
}

function playOnDevice(session, text, token) {
  const expired = () => Object.assign(new Error('朗读凭证已失效，请刷新通知或重新提问。'), { status: 409 })
  // The server verifies the signature and content. This deadline stops local playback when that token expires.
  const remaining = deviceTimeLeft(token)
  if (remaining <= 0) throw expired()
  session.deviceDeadline = setTimeout(() => failPlayback(session, expired()), remaining)
  session.stopDevice = offlineChinesePlayback(window, text, {
    start() {
      if (active !== session) return
      status.value = '正在使用设备朗读…'
      session.started = true
      emit('started')
    },
    complete() {
      if (active !== session) return
      stop(false)
      if (session.started) emit('completed')
    },
    error(failure) { failPlayback(session, failure) },
  })
}

async function playPart(session, part) {
  try {
    if (props.prefetch && part === 0) await prepare(session)
    if (active !== session) return
    const { next, binary, deviceText, deviceToken } = session.clips?.[part] || await readPart(session, part)
    if (active !== session) return
    if (deviceText) return playOnDevice(session, deviceText, deviceToken)
    session.url = URL.createObjectURL(new Blob([Uint8Array.from(binary, letter => letter.charCodeAt(0))],
      { type: 'audio/mpeg' }))
    const player = new Audio(session.url)
    session.player = player
    player.addEventListener('playing', () => {
      if (active !== session || session.player !== player) return
      status.value = '正在朗读…'
      if (session.started) return
      session.started = true
      emit('started')
    }, { once: true })
    player.addEventListener('ended', () => {
      if (active !== session) return
      release(session)
      if (next === null) {
        stop(false)
        if (session.started) emit('completed')
      }
      else playPart(session, next)
    }, { once: true })
    player.addEventListener('error', () => {
      if (active !== session) return
      stop(false)
      status.value = '无法播放语音片段，请查看文字。'
      emit('failed', new Error(status.value))
    }, { once: true })
    await player.play()
  } catch (failure) {
    failPlayback(session, failure)
  }
}

function toggle() {
  if (props.externalBusy) {
    emit('stopped')
    return
  }
  if (active) {
    stop()
    return
  }
  play()
}

async function play() {
  if (active || document.hidden) return
  window.dispatchEvent(new CustomEvent(playbackStartEvent, { detail: owner }))
  const session = { controller: new AbortController(), player: null, url: null, token: props.token }
  active = session
  busy.value = true
  status.value = '正在加载朗读…'
  try {
    const allowed = props.beforePlay ? await props.beforePlay(session.controller.signal) : true
    if (active !== session) return
    if (allowed === false) stop()
    else await playPart(session, 0)
  } catch (failure) {
    if (active !== session) return
    stop(false)
    status.value = failure.message || '暂时无法朗读，请查看文字。'
    emit('failed', failure)
  }
}
defineExpose({ play, stop })

function stopWhenHidden() {
  if (document.hidden) stop()
}

watch(() => [props.noticeId, props.token], () => stop(), { flush: 'sync' })
onMounted(() => {
  window.addEventListener(playbackStartEvent, stopOther)
  document.addEventListener('visibilitychange', stopWhenHidden)
  window.addEventListener('pagehide', stop)
})
onUnmounted(() => {
  window.removeEventListener(playbackStartEvent, stopOther)
  document.removeEventListener('visibilitychange', stopWhenHidden)
  window.removeEventListener('pagehide', stop)
  stop()
})
</script>

<style scoped>
.verified-speech p { margin: .5em 0 0; }
</style>
