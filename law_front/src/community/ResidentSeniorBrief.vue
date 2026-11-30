<template>
  <section v-if="brief?.status !== 'correction_present' || followup" class="panel reading senior-brief" :aria-labelledby="senior && followup?.speech_mode === 'current_arrangement' ? undefined : 'resident-brief-heading'" :aria-label="senior && followup?.speech_mode === 'current_arrangement' ? '当前办理安排' : undefined">
    <h2 v-if="!senior || followup?.speech_mode !== 'current_arrangement'" id="resident-brief-heading">{{ senior ? '通知文字' : '适老简版' }}</h2>
    <p v-if="error" class="muted" role="status">
      {{ error }}
      <button type="button" class="secondary" @click="stale ? emit('refresh') : load()">重新读取</button>
    </p>
    <p v-else-if="!brief" class="muted" role="status">正在读取适老简版…</p>
    <template v-else>
      <p v-if="!followup && (brief.status !== 'approved' || ['source_extract', 'full_source'].includes(brief.intro_mode))" class="muted" role="status">{{ brief.intro_mode === 'source_extract' ? '原文提取要点，未经社区人工核准。' : brief.message }}</p>
      <p v-if="trackingMessage" class="muted" role="status">{{ trackingMessage }}</p>
      <div v-if="followup" class="form-stack" role="status">
        <strong v-if="senior && followup.speech_mode !== 'current_arrangement'">{{ followupLabels.title }}</strong>
        <p v-if="senior && followup.speech_mode === 'brief_recall'">之前的播报有更正，请听最新说法。</p>
        <p v-if="followup.scope_notice">{{ followup.scope_notice }}</p>
        <component :is="senior ? 'details' : 'div'" :open="senior && (followupTextOpen || (followup.details && !followup.details.speech_token))"
          :key="followup.item_id" @toggle="senior && (followupTextOpen = $event.target.open)">
          <summary v-if="senior">看{{ followupLabels.text }}的文字和依据</summary>
          <p v-if="followup.details?.speech_text">{{ followup.details.speech_text }}</p>
          <p v-else-if="senior && followupTextError" role="status">暂时无法读取{{ followupLabels.text }}文字，请查看最新办理安排。</p>
          <p v-else-if="senior" role="status">正在读取{{ followupLabels.text }}文字…</p>
        <ul v-if="followup.details?.citations?.length" class="link-list">
          <li v-for="citation in followup.details.citations" :key="citation.notice_id + ':' + citation.version + ':' + citation.paragraph">
            <RouterLink :to="senior ? seniorSourceLocation(citation) : { name: 'NoticeDetail', params: { id: citation.notice_id },
              query: { version: citation.version, paragraph: citation.paragraph, source: '1' } }">
              {{ citation.title || '通知原文' }} · 第 {{ citation.paragraph }} 段
            </RouterLink>
          </li>
        </ul>
        </component>
        <Teleport :to="playbackTarget || 'body'" :disabled="!playbackTarget">
          <div data-playable>
            <VerifiedSpeech ref="followupPlayer" :key="followup.item_id" :notice-id="followup.notice_id" :request-part="readFollowup"
               :label="followupLabels.play" :allow-device-fallback="senior" prefetch @started="trackFollowupStart" @stopped="clearFollowupPlayback" @completed="trackFollowupEnd" @failed="showFollowupText" />
          </div>
        </Teleport>
      </div>
      <Teleport v-if="brief.speech_token" :to="playbackTarget || 'body'" :disabled="!playbackTarget">
        <div v-show="!followup" :data-playable="followup ? undefined : ''">
          <VerifiedSpeech
            :notice-id="noticeId" :token="brief.speech_token" :before-play="checkBeforePlay" :allow-device-fallback="senior" prefetch
            :label="brief.intro_mode === 'source_extract' ? '听通知要点' : senior ? '听通知' : '听适老简版'" @failed="textOpen = true"
            @started="trackBriefStart" @completed="trackBriefEnd" />
        </div>
      </Teleport>
      <button v-if="senior && heard && !followup && !stale" class="secondary" type="button" @click="emit('ask')">继续问这条通知</button>
      <a v-else-if="heard && !followup && !stale" class="secondary" href="#question-heading">继续问这条通知</a>
      <component v-if="!followup && brief.points?.length" :is="senior ? 'details' : 'div'" :open="senior && (!brief.speech_token || textOpen)" class="senior-brief-text" @toggle="senior && (textOpen = $event.target.open)">
        <summary v-if="senior">看通知文字</summary>
        <p v-for="(paragraph, index) in readingParagraphs(brief.points)" :key="index" class="brief-prose">{{ paragraph }}</p>
        <details>
          <summary>核对原文</summary>
          <div v-for="(point, index) in brief.points" :key="index">
            <p>{{ point.text }}</p>
            <small v-if="point.review_status === 'source_fallback'">此处按原文朗读</small>
            <RouterLink v-for="citation in point.citations" :key="citation.notice_id + ':' + citation.version + ':' + citation.paragraph"
              :to="senior ? seniorSourceLocation(citation) : { name: 'NoticeDetail', params: { id: citation.notice_id }, query: { source: '1', version: citation.version, paragraph: citation.paragraph } }">
              看原文第 {{ citation.paragraph }} 段
            </RouterLink>
          </div>
        </details>
      </component>
      <ul v-else-if="!followup && brief.corrections?.length" class="link-list">
        <li v-for="correction in brief.corrections" :key="correction.id">
          <RouterLink :to="senior ? seniorNoticePath(correction.id) : '/notices/' + correction.id">{{ correction.title }}</RouterLink>
        </li>
      </ul>
      <button v-if="brief.status !== 'approved' && (brief.points?.length || ['pending', 'pending_review'].includes(brief.status))"
        type="button" class="secondary" @click="load">刷新适老简版</button>
    </template>
  </section>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { remember, request, stored } from './communityApi'
import { listeningHistory, playbackStartEvent } from './listeningHistory.mjs'
import { initialBrief, readingParagraphs, seniorNoticePath, seniorSourceLocation } from './seniorNoticeState.mjs'
import VerifiedSpeech from './VerifiedSpeech.vue'
import { listeningModeLabels } from './detailListening.mjs'
import { listeningService } from './seniorHomeListening.mjs'

const props = defineProps({
  noticeId: { type: Number, required: true },
  version: { type: Number, required: true },
  sourcesSignature: { type: String, required: true },
  building: { type: String, default: '' },
  playbackTarget: { type: String, default: '' },
  senior: Boolean,
})
const emit = defineEmits(['refresh', 'guidance', 'playback-ready', 'playback-available', 'stale', 'ask'])
const brief = ref(null)
const error = ref('')
const stale = ref(false)
const trackingMessage = ref('')
const followup = ref(null)
const followupLabels = computed(() => listeningModeLabels(followup.value?.speech_mode))
watch(
  () => Boolean(followup.value || (brief.value?.speech_token && brief.value.status !== 'correction_present')),
  available => emit('playback-available', available)
)
const followupPlayer = ref(null)
const heard = ref(false)
const textOpen = ref(false)
const followupTextOpen = ref(false)
const followupTextError = ref(false)
const history = listeningHistory(stored, remember)
const service = listeningService(request, history)
let followupPlayback
let active
let started
let currentPlayback
let disposed = false
let playbackGeneration = 0

async function load() {
  active?.abort()
  const controller = new AbortController()
  active = controller
  error.value = ''
  stale.value = false
  let checked = false
  try {
    const result = await request('/api/notices/' + props.noticeId + '/senior-brief', { signal: controller.signal })
    if (controller.signal.aborted) return
    if (result.id !== props.noticeId || result.version !== props.version
        || result.sources_signature !== props.sourcesSignature) {
      stale.value = true
      error.value = '正式通稿已更新，请刷新页面查看最新版本。'
      brief.value = null
      followup.value = null
      emit('stale')
      return
    }
    brief.value = initialBrief(result)
    checked = true
    emit('guidance', result.status==='correction_present')
    await offerFollowup(props.building, account(), controller.signal, false).catch(() => {})
  } catch (failure) {
    if (controller.signal.aborted) return
    stale.value = failure.status === 404
    if (stale.value) {
      brief.value = null
      followup.value = null
      emit('stale')
    }
    error.value = failure.status === 404 ? '这条通知已撤下或已更新。' : '暂时无法读取适老简版。'
  } finally {
    if (!controller.signal.aborted) emit('playback-ready', checked)
  }
}

function account() {
  return stored('access_token')
}

function onVisible() {
  if (!document.hidden) load()
}

function onPlayback() {
  playbackGeneration += 1
  clearFollowupPlayback()
}

function trackBriefStart() {
  const context = currentPlayback
  if (!context || context.account !== account()) return
  started = request(context.account ? '/api/me/listening/brief-start' : '/api/listening/brief-start', {
    staff: Boolean(context.account), method: 'POST',
    data: { notice_id: props.noticeId, building: context.building, speech_token: context.token },
  }).then(result => {
    if (!context.account && result) history.markStarted(result)
    return result
  }).catch(() => {
    if (context === currentPlayback) trackingMessage.value = '本次收听开始记录未保存。'
    return null
  })
}

async function trackBriefEnd() {
  heard.value = true
  const context = currentPlayback
  const result = await started
  if (context && context.account === account()) {
    if (result?.item) await complete(result.item, context.account).catch(failure => {
      if (failure.status !== 409 && context === currentPlayback) trackingMessage.value = '本次收听进度未保存。'
    })
    if (currentPlayback === context && playbackGeneration === context.generation)
      await offerFollowup(context.building, context.account, undefined, true, true).catch(() => {})
  }
}

async function checkBeforePlay(signal) {
  const context = { account: account(), building: props.building, token: brief.value?.speech_token, generation: playbackGeneration }
  if (await offerFollowup(context.building, context.account, signal)) return false
  if (signal?.aborted || disposed || context.account !== account()) return false
  started = null
  trackingMessage.value = ''
  currentPlayback = context
  heard.value = false
  return Boolean(context.token)
}

async function offerFollowup(building, identity, signal, playNow = true, afterPlayback = false) {
  if (document.hidden || disposed || signal?.aborted) return false
  const generation = playbackGeneration
  const queue = identity
    ? await request('/api/me/listening/queue?' + new URLSearchParams({ building }), { staff: true, signal })
    : await request('/api/listening/queue', { method: 'POST', data: history.queueData(building), signal })
  if (document.hidden || disposed || signal?.aborted || identity !== account() ||
      building !== props.building || generation !== playbackGeneration) return false
  if (queue.some(item => Number(item.notice_id) === props.noticeId && (Number(item.version) !== props.version || (building && item.building !== building)))) {
    emit('stale')
    throw new Error('收听条件已更新，请刷新通知。')
  }
  const next = queue.find(item => Number(item.notice_id) === props.noticeId && Number(item.version) === props.version &&
    (afterPlayback ? ['changes', 'brief_recall'] : ['changes', 'brief_recall', 'current_arrangement']).includes(item.speech_mode) && (!building || item.building === building))
  if (!next) {
    followup.value = null
    return false
  }
  if (next.item_id !== followup.value?.item_id) {
    followupTextOpen.value = false
    followupTextError.value = false
  }
  followup.value = { ...next, account: identity, requestedBuilding: building }
  if (!playNow) {
    followupProof(next, signal).catch(() => {
      if (!signal?.aborted && followup.value?.token === next.token) showFollowupText()
    })
    return true
  }
  await nextTick()
  if (playNow && !disposed && !document.hidden && !signal?.aborted && generation === playbackGeneration)
    followupPlayer.value?.play()
  return true
}

function showFollowupText() {
  clearFollowupPlayback()
  followupTextOpen.value = true
  if (!followup.value?.details?.speech_text) followupTextError.value = true
}

async function readFollowup(part, signal) {
  const item = followup.value
  if (!item || item.account !== account() || item.requestedBuilding !== props.building) throw new Error('收听条件已更新，请刷新通知。')
  if (part === 0) {
    const proof = await followupProof(item, signal)
    if (signal.aborted || item.account !== account() || item.token !== followup.value?.token || item.requestedBuilding !== props.building) throw new Error('收听条件已更新，请刷新通知。')
    followupPlayback = { item, account: item.account, token: proof.speech_token, normal: proof.current_brief === true, proof, generation: playbackGeneration, controller: new AbortController() }
  }
  const context = followupPlayback
  if (!context || context.item.token !== item.token || context.generation !== playbackGeneration || !context.token) throw new Error('暂时无法朗读，请查看文字。')
  const proof = context.proof
  const allowDevice = props.senior && part === 0
  const result = await request('/api/notices/' + (proof.speech_notice_id || item.notice_id) + '/voice/synthesize', {
    method: 'POST', data: { speech_token: proof.speech_token, part,
      ...(allowDevice ? { allow_device_fallback: true } : {}),
    }, signal,
  })
  return allowDevice && result?.device_text ? { ...result, deviceToken: proof.speech_token } : result
}

async function followupProof(item, signal) {
  const proof = await request('/api/listening/speech', { method: 'POST', data: { token: item.token, allow_current_brief: true }, signal })
  if (followup.value?.token === item.token) {
    followup.value = { ...followup.value, details: proof }
    followupTextError.value = false
    if (!proof.speech_token) followupTextOpen.value = true
  }
  return proof
}

function complete(item, identity) {
  if (!identity) return history.markCompleted(item)
  return request('/api/me/listening/complete', {
    staff: true, method: 'POST', data: { token: item.token, item_id: item.item_id },
  })
}

function clearFollowupPlayback() {
  followupPlayback?.controller.abort()
  followupPlayback = null
}

function trackFollowupStart() {
  const context = followupPlayback
  if (!context || context.account !== account() || context.generation !== playbackGeneration) return
  context.started = service.start(context, context.account, context.controller.signal).then(() => true).catch(() => false)
}

async function trackFollowupEnd() {
  const context = followupPlayback
  if (!context || context.account !== account() || context.generation !== playbackGeneration || !context.started) return
  try {
    if (!await context.started || followupPlayback !== context || context.account !== account() || context.item.requestedBuilding !== props.building || context.generation !== playbackGeneration) return
    await service.complete(context, context.account, context.controller.signal)
    if (followupPlayback !== context || context.account !== account() || context.generation !== playbackGeneration) return
    heard.value = true
    if (context.item.token === followup.value?.token) followup.value = null
    clearFollowupPlayback()
  } catch {
    trackingMessage.value = '收听进度未保存，请稍后重试。'
  }
}

onMounted(() => {
  load()
  document.addEventListener('visibilitychange', onVisible)
  window.addEventListener(playbackStartEvent, onPlayback)
})
onUnmounted(() => {
  disposed = true
  clearFollowupPlayback()
  active?.abort()
  document.removeEventListener('visibilitychange', onVisible)
  window.removeEventListener(playbackStartEvent, onPlayback)
})
watch(() => props.building, building => {
  followupPlayer.value?.stop()
  clearFollowupPlayback()
  followup.value = null
  offerFollowup(building, account(), undefined, false).catch(() => {})
})
</script>
