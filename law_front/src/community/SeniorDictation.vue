<template>
  <div class="senior-dictation">
    <div class="dictation-actions">
      <button type="button" :disabled="disabled || !scope || (phase !== 'idle' && phase !== 'recording')"
              @click="phase === 'recording' ? finish() : start()">{{ phase === 'recording' ? '说完，转成文字' : '用语音输入' }}</button>
      <button v-if="phase !== 'idle'" type="button" class="secondary" @click="cancel('已取消语音输入。')">取消</button>
    </div>
    <small v-if="phase === 'idle' && !status">最多说 30 秒。录音会发送给语音识别服务，请勿说出姓名、电话等个人信息。</small>
    <p role="status" aria-live="polite" aria-atomic="true">{{ status }}</p>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { buildApiUrl } from '../utils/api'
import { accountChanged, stored } from './communityApi'
import { playbackStartEvent } from './listeningHistory.mjs'
import encoderUrl from '../../node_modules/@breezystack/lamejs/dist/lamejs.js?url'
import { decodeRecording, dictationScope, encodeSpeech, maxRecordingBytes, transcribeRecording, recordingPause, voiceFollowupDisposition } from './seniorDictation.mjs'

const props = defineProps({ notice: { type: Object, required: true }, disabled: Boolean, contextKey: String })
const emit = defineEmits(['recognized', 'stale', 'fallback'])
const scope = computed(() => dictationScope(props.notice))
const scopeKey = computed(() => scope.value ? Object.values(scope.value).join(':') : '')
const phase = ref('idle')
const status = ref('')
const fallback = '您可以打字或选快捷问题。'
const audioOwner = Symbol('senior-dictation')
let session

function release(job) {
  clearTimeout(job.timer)
  clearInterval(job.levelTimer)
  job.audioContext?.close().catch(() => {})
  job.audioContext = null
  job.recorder?.stream.getTracks().forEach(track => track.stop())
}

function cancel(message = '') {
  const job = session
  session = null
  phase.value = 'idle'
  status.value = message
  if (message.includes(fallback)) emit('fallback')
  if (!job) return
  job.controller.abort()
  if (job.recorder) {
    job.recorder.ondataavailable = null
    job.recorder.onstop = null
    job.recorder.onerror = null
    if (job.recorder.state !== 'inactive') job.recorder.stop()
  }
  release(job)
}

function checkIdentity() {
  if (session && session.account !== stored('access_token')) cancel()
}

function current(job) {
  checkIdentity()
  return session === job && scopeKey.value === job.scopeKey
}

function stopForPlayback(event) {
  if (session && event.detail !== audioOwner) cancel('已取消录音，正在播放朗读。')
}

function finish() {
  checkIdentity()
  if (!session || phase.value !== 'recording') return
  phase.value = 'processing'
  status.value = '正在把录音转成文字……'
  clearTimeout(session.timer)
  if (session.recorder.state !== 'inactive') session.recorder.stop()
  release(session)
}

async function recognize(job) {
  if (!current(job)) return
  release(job)
  if (phase.value !== 'processing') {
    cancel('麦克风已断开。' + fallback)
    return
  }
  job.timer = setTimeout(() => {
    if (session === job) cancel('语音识别等待超时。' + fallback)
  }, 25000)
  try {
    const input = new Blob(job.chunks, { type: job.recorder.mimeType })
    const samples = await decodeRecording(input, job.OfflineContext)
    if (!current(job)) return
    const { Mp3Encoder } = await import(/* @vite-ignore */ encoderUrl)
    if (!current(job)) return
    const recording = encodeSpeech(samples, Mp3Encoder)
    const result = await transcribeRecording((path, options) => fetch(buildApiUrl(path), options),
      job.scope, recording, job.controller.signal)
    if (!current(job)) return
    const disposition = voiceFollowupDisposition(result, job.followup && job.speechDetected !== false)
    cancel('识别完成。')
    emit('recognized', { ...result, disposition, followup: job.followup })
  } catch (error) {
    if (!current(job)) return
    const stale = [404, 409, 410].includes(error.status)
    cancel(stale || error.message?.includes('快捷问题') ? error.message : '语音识别暂不可用。' + fallback)
    if (stale) emit('stale')
    else if (!status.value.includes(fallback)) emit('fallback')
  }
}

function recordingSupported() {
  return Boolean(navigator.mediaDevices?.getUserMedia && window.MediaRecorder &&
    (window.OfflineAudioContext || window.webkitOfflineAudioContext))
}

// Silence tracking is optional; manual stop always works.
function monitorPause(job, stream) {
  const Context = window.AudioContext || window.webkitAudioContext
  if (!Context) return
  try {
    const context = new Context()
    job.audioContext = context
    const analyser = context.createAnalyser()
    analyser.fftSize = 2048
    context.createMediaStreamSource(stream).connect(analyser)
    const levels = new Float32Array(analyser.fftSize)
    let state = { speechMs: 0, silenceMs: 0 }
    job.levelTimer = setInterval(() => {
      if (!current(job) || phase.value !== 'recording' || context.state !== 'running') return
      analyser.getFloatTimeDomainData(levels)
      let sum = 0
      for (const level of levels) sum += level * level
      state = recordingPause(state, Math.sqrt(sum / levels.length), 100)
      job.speechDetected = state.speechMs >= 300
      if (state.done) finish()
    }, 100)
  } catch {
    // Audio levels unavailable: keep ordinary manual stop.
  }
}

async function start(followup = false) {
  if (phase.value !== 'idle' || props.disabled || !scope.value || document.hidden) return
  const OfflineContext = window.OfflineAudioContext || window.webkitOfflineAudioContext
  if (!recordingSupported()) {
    status.value = '当前网页无法使用麦克风。' + fallback
    emit('fallback')
    return
  }
  const job = { scope: scope.value, scopeKey: scopeKey.value, OfflineContext, account: stored('access_token'),
    controller: new AbortController(), chunks: [], bytes: 0, followup: followup === true }
  session = job
  phase.value = 'starting'
  status.value = '正在打开麦克风，请允许网页录音。'
  window.dispatchEvent(new CustomEvent(playbackStartEvent, { detail: audioOwner }))
  let stream
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1 } })
    if (!current(job)) {
      stream.getTracks().forEach(track => track.stop())
      return
    }
    const recorder = new MediaRecorder(stream)
    job.recorder = recorder
    recorder.ondataavailable = ({ data }) => {
      if (session !== job || !data.size) return
      job.bytes += data.size
      if (job.bytes > maxRecordingBytes) cancel('录音文件过大，请重新录制。' + fallback)
      else job.chunks.push(data)
    }
    recorder.onerror = () => cancel('录音中断，请重新录制。' + fallback)
    recorder.onstop = () => recognize(job)
    recorder.start(250)
    phase.value = 'recording'
    status.value = job.followup ? '正在录音，请说出您的问题。停顿后自动识别，也可以点“说完，转成文字”。' : '正在录音。说完后点“说完，转成文字”。'
    if (job.followup) monitorPause(job, stream)
    job.timer = setTimeout(() => {
      if (job.followup && job.speechDetected === false) cancel('没听清这段录音，请再说一遍。' + fallback)
      else finish()
    }, 30000)
  } catch {
    stream?.getTracks().forEach(track => track.stop())
    if (session === job) cancel('无法打开麦克风，请检查浏览器的麦克风权限。' + fallback)
  }
}

function pauseWhenHidden() {
  if (document.hidden && session) cancel('离开页面后已取消语音输入。')
}

function pauseOnPageHide() {
  if (session) cancel('离开页面后已取消语音输入。')
}

defineExpose({ start, cancel })

watch([scopeKey, () => props.contextKey], () => cancel(), { flush: 'sync' })
watch(() => props.disabled, disabled => { if (disabled && session) cancel() }, { flush: 'sync' })
onMounted(() => {
  if (!recordingSupported()) {
    status.value = '当前网页无法使用麦克风。' + fallback
    emit('fallback')
  }
  document.addEventListener('visibilitychange', pauseWhenHidden)
  window.addEventListener('pagehide', pauseOnPageHide)
  window.addEventListener(playbackStartEvent, stopForPlayback)
  window.addEventListener(accountChanged, checkIdentity)
  window.addEventListener('storage', checkIdentity)
})
onBeforeUnmount(() => {
  cancel()
  document.removeEventListener('visibilitychange', pauseWhenHidden)
  window.removeEventListener('pagehide', pauseOnPageHide)
  window.removeEventListener(playbackStartEvent, stopForPlayback)
  window.removeEventListener(accountChanged, checkIdentity)
  window.removeEventListener('storage', checkIdentity)
})
</script>

<style scoped>
.senior-dictation { display: grid; }
.senior-dictation small, .senior-dictation p:not(:empty) { margin-top: 0.4rem; }
.dictation-actions { display: flex; flex-wrap: wrap; gap: 0.6rem; }
.dictation-actions button { min-height: 48px; }
.senior-dictation p { margin-inline: 0; margin-block-end: 0; }
</style>
