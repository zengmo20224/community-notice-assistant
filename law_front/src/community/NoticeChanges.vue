<template>
  <section v-if="comparison.status === 'changed' || comparison.status === 'unchanged'"
    class="panel notice-changes" :class="{ 'has-changes': comparison.status === 'changed' }"
    aria-labelledby="notice-changes-heading">
    <h2 id="notice-changes-heading">和上次看相比</h2>
    <p v-if="comparison.status === 'unchanged'" class="muted">公开通知、更正和生效日期没有发现变化。</p>
    <template v-else>
      <p v-if="comparison.verify">公开依据有更新，请在出门前重新核对适用安排。</p>
      <p v-else-if="firstField">
        <strong>{{ firstField.building || '全部楼栋' }}的{{ fieldNames[firstField.field] || firstField.field }}有新说明</strong>。
        <span v-if="firstField.effective_from">原文注明 {{ firstField.effective_from }} 起适用{{ futureChange ? '，尚未生效' : '' }}。</span>
        <span v-if="affectedFieldCount > 1">展开可查看全部范围。</span>
      </p>
      <p v-else>有新的公告变化，请先核对适用范围。</p>
      <a class="primary change-action" href="#arrangements-heading">查办理安排 <span aria-hidden="true">↓</span></a>
      <details class="change-evidence">
        <summary>查看变化与原文依据</summary>
        <button v-if="!comparison.entries.length" type="button" class="text-button" @click="$emit('read-source')">查看当前通知原文</button>
        <ul v-else>
          <li v-for="entry in comparison.entries" :key="entry.source.id">
            <h3>{{ changeLabels[entry.type][entry.source.kind === 'base' ? 'base' : 'correction'] }}</h3>
            <p v-for="field in entry.fields" :key="[field.building, field.field, field.effective_from].join(':')">
              {{ field.building || '全部楼栋' }} · {{ fieldNames[field.field] || field.field }}
              <span v-if="field.effective_from"> · {{ field.effective_from }} 起适用</span>
            </p>
            <p v-if="entry.source.kind === 'text'" class="muted">适用范围请以更正原文为准。</p>
            <RouterLink v-if="entry.source.id !== noticeId" :to="sourceLink(entry.source)">{{ entry.source.title }}（原文）</RouterLink>
            <button v-else type="button" class="text-button" @click="$emit('read-source')">查看本通知原文</button>
          </li>
        </ul>
      </details>
    </template>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { fieldNames } from './communityApi'

const props = defineProps({
  noticeId: { type: Number, required: true },
  asOf: { type: String, default: '' },
  comparison: { type: Object, required: true }
})
defineEmits(['read-source'])
const affectedFields = computed(() => props.comparison.entries.flatMap(entry => entry.fields))
const firstField = computed(() => affectedFields.value[0])
const affectedFieldCount = computed(() => affectedFields.value.length)
const futureChange = computed(() => Boolean(firstField.value?.effective_from &&
  props.asOf && firstField.value.effective_from > props.asOf))

const changeLabels = {
  added: { base: '新增通知依据', correction: '新增更正' },
  updated: { base: '原通知版本更新', correction: '更正版本更新' },
  effective: { base: '通知规定开始适用', correction: '更正开始适用' }
}

function sourceLink(source) {
  return { name: 'NoticeDetail', params: { id: source.id }, query: { version: source.version, source: '1' } }
}
</script>
