<template>
  <button v-if="sameVersion" type="button" class="text-button" @click="$emit('locate', citation.paragraph)">{{ label }}</button>
  <RouterLink v-else :to="{ name: 'NoticeDetail', params: { id: citation.notice_id }, query: { version: citation.version, paragraph: citation.paragraph } }">{{ label }}</RouterLink>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({ citation: { type: Object, required: true }, currentId: Number, version: Number })
defineEmits(['locate'])
const sameVersion = computed(() => props.citation.notice_id === props.currentId && props.citation.version === props.version)
const label = computed(() => (props.citation.title || '通知原文') + ' · 第 ' + props.citation.paragraph + ' 段')
</script>
