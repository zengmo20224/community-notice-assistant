<template>
  <fieldset class="rules" :disabled="disabled">
    <legend>按楼栋录入办理安排</legend>
    <p class="muted">{{ correction ? '仅录入本次更正的字段。新值须能在所选原文段落中逐字找到。' : '把原文中的时间、地点、材料或例外分条录入，并标明来源段落。' }}</p>
    <div v-for="(rule, index) in modelValue" :key="index" class="rule-card">
      <div class="inline-heading"><h3>安排 {{ index + 1 }}</h3><button type="button" class="text-button" @click="remove(index)">删除这条安排</button></div>
      <div class="two-columns">
        <label>楼栋<input :value="rule.building" required maxlength="80" placeholder="例如 3号楼" @input="change(index, 'building', $event.target.value)"></label>
        <label>字段
          <select aria-label="字段" :value="rule.field" required @change="change(index, 'field', $event.target.value)">
            <option v-for="(label, field) in fieldNames" :key="field" :value="field">{{ label }}</option>
          </select>
        </label>
      </div>
      <p v-if="correction && priorValue(rule)" class="muted">原安排为 {{ priorValue(rule) }}</p>
      <label>{{ correction ? '更正后的内容' : '安排内容' }}<input :value="rule.value" required maxlength="500" @input="change(index, 'value', $event.target.value)"></label>
      <div class="two-columns">
        <label>原文依据
          <select aria-label="原文依据" :value="rule.paragraph" required @change="change(index, 'paragraph', Number($event.target.value))">
            <option value="">选择段落</option>
            <option v-for="(paragraph, p) in paragraphs" :key="p" :value="p + 1">第 {{ p + 1 }} 段 · {{ paragraph.slice(0, 38) }}</option>
          </select>
        </label>
        <label>生效日期{{ correction ? '' : '（可选）' }}<input :value="rule.effective_from" type="date" :required="correction" @input="change(index, 'effective_from', $event.target.value)"></label>
      </div>
      <p v-if="rule.paragraph && paragraphs[rule.paragraph - 1]" class="rule-source">{{ paragraphs[rule.paragraph - 1] }}</p>
    </div>
    <button type="button" class="secondary" @click="add">＋ 添加办理安排</button>
  </fieldset>
</template>

<script setup>
import { fieldNames } from './communityApi'

const props = defineProps({
  modelValue: { type: Array, required: true }, paragraphs: { type: Array, required: true },
  previousRules: { type: Array, default: () => [] }, correction: Boolean, disabled: Boolean
})
const emit = defineEmits(['update:modelValue'])

function change(index, key, value) {
  emit('update:modelValue', props.modelValue.map((rule, current) => current === index ? { ...rule, [key]: value } : rule))
}
function add() {
  emit('update:modelValue', [...props.modelValue, { building: '', field: 'time', value: '', paragraph: '', effective_from: '' }])
}
function remove(index) {
  emit('update:modelValue', props.modelValue.filter((_rule, current) => current !== index))
}
function priorValue(rule) {
  return props.previousRules.find(item => item.building === rule.building.trim() && item.field === rule.field)?.value
}
</script>

