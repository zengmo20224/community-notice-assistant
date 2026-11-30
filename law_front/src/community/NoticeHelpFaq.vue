<template>
  <section v-if="entries.length || failed" class="panel" aria-labelledby="notice-help-faq">
    <h2 id="notice-help-faq">社区常见问题</h2>
    <p v-if="failed" class="muted">暂时无法读取常见问题。<button class="text-button" @click="load">重试</button></p>
    <article v-for="entry in entries" :key="entry.id" class="public-clarification">
      <h3>{{ entry.question }}</h3>
      <p class="clarification-copy">{{ entry.answer }}</p>
    </article>
  </section>
</template>

<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { request } from './communityApi'
const props = defineProps({ noticeId: { type: Number, required: true } })
const entries = ref([])
const failed = ref(false)
let pending

async function load() {
  pending?.abort()
  const controller = new AbortController()
  pending = controller
  failed.value = false
  try {
    const data = await request('/api/notices/' + props.noticeId + '/help-faq', { signal: controller.signal })
    if (!controller.signal.aborted) entries.value = data
  } catch (failure) {
    if (!controller.signal.aborted && failure.status !== 404) failed.value = true
  }
}
onMounted(load)
onUnmounted(() => pending?.abort())
</script>
