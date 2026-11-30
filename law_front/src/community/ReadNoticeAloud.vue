<template>
  <button class="primary resident-listen-action" type="button" @click="toggle">
    <svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <path d="M4 9h4l5-4v14l-5-4H4zM16 9c1.5 1.6 1.5 4.4 0 6m2.7-8.5c3 3 3 8 0 11"/>
    </svg>
    {{ speaking ? '停止朗读' : '听通知原文' }}
  </button>
  <p v-if="status" class="callout playback-status" role="status">{{ status }}</p>
</template>

<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { playbackStartEvent } from './listeningHistory.mjs'

const props = defineProps({ notice: { type: Object, required: true } })
const emit = defineEmits(['completed'])
const speaking = ref(false)
const status = ref('')
const owner = {}
let active

function stop() {
  if (!active) return
  active = undefined
  window.speechSynthesis.cancel()
  speaking.value = false
}

function toggle() {
  if (speaking.value) {
    stop()
    return
  }
  if (document.hidden) return
  const synth = window.speechSynthesis
  const voices = synth?.getVoices().filter(voice => voice.localService && /^zh(?:[-_]|$)/i.test(voice.lang)) ?? []
  const voice = voices.find(voice => /^zh[-_]CN$/i.test(voice.lang)) ?? voices[0]
  if (!voice || !window.SpeechSynthesisUtterance) {
    status.value = '当前设备没有可用的离线中文朗读语音，请查看下方文字。'
    return
  }

  const corrected = props.notice.corrections?.length ? '这条通知有补充更正，请查看页面中的更正链接。' : ''
  const text = [props.notice.title, corrected, ...props.notice.paragraphs.map(paragraph => paragraph.text)].filter(Boolean)
  const parts = text.flatMap(part => part.match(/[^。！？；\n]+[。！？；\n]*/gu) ?? [])
  const queue = parts.flatMap(part => part.match(/[\s\S]{1,160}/gu) ?? [])
  if (!queue.length) return
  window.dispatchEvent(new CustomEvent(playbackStartEvent, { detail: owner }))
  const session = { utterance: null }
  active = session
  speaking.value = true
  status.value = ''

  function speak(index) {
    if (active !== session) return
    if (index === queue.length) {
      active = undefined
      speaking.value = false
      emit('completed')
      return
    }
    const utterance = new window.SpeechSynthesisUtterance(queue[index])
    session.utterance = utterance
    utterance.voice = voice
    utterance.lang = voice.lang
    utterance.rate = 0.9
    utterance.onend = () => speak(index + 1)
    utterance.onerror = () => {
      if (active !== session) return
      stop()
      status.value = '朗读暂时无法播放，请查看下方文字。'
    }
    synth.speak(utterance)
  }

  speak(0)
}

function stopOther(event) {
  if (event.detail !== owner) stop()
}

function stopWhenHidden() {
  if (document.hidden) stop()
}

onMounted(() => {
  window.addEventListener(playbackStartEvent, stopOther)
  document.addEventListener('visibilitychange', stopWhenHidden)
})
onUnmounted(() => {
  window.removeEventListener(playbackStartEvent, stopOther)
  document.removeEventListener('visibilitychange', stopWhenHidden)
  stop()
})
</script>
