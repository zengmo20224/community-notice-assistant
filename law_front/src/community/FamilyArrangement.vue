<template>
  <div class="form-stack family-arrangement">
    <p v-if="entry.availability === 'withdrawn'" class="callout">原通知已撤下，请转告家人先向社区核实。</p>
    <template v-else>
      <RouterLink class="resident-link" :to="'/notices/' + entry.noticeId">查阅正式通知</RouterLink>
      <div v-if="entry.current.unscoped_text_review" class="callout">有文字更正未标明楼栋，请先核对正式通知。</div>
      <div v-if="entry.current.schedule_restricted" class="callout">办理时间和地点请以正式办理状态为准。</div>
      <div v-if="entry.current.status && entry.current.status !== 'matched'" class="callout">
        当前安排有未确认内容，请对照原文或向社区核实。
      </div>
      <ul v-if="entry.current.rows?.length">
        <li v-for="row in entry.current.rows" :key="row.field">
          {{ fieldNames[row.field] }} {{ display(row, entry.current.schedule_restricted) }} · <CitationLink :citation="row.citation" />
        </li>
      </ul>
      <div v-for="stage in entry.upcoming" :key="stage.date" class="family-arrangement-stage">
        <strong>{{ stage.date }} 起的安排</strong>
        <p v-if="stage.schedule_restricted">办理时间和地点请以正式办理状态为准。</p>
        <p v-if="stage.conflicts?.length">有待核实的安排，请查阅正式通知。</p>
        <ul v-if="stage.rows?.length">
          <li v-for="row in stage.rows" :key="row.field">{{ fieldNames[row.field] }} {{ display(row, stage.schedule_restricted) }} · <CitationLink :citation="row.citation" /></li>
        </ul>
      </div>
      <div v-for="service in entry.serviceStatuses" :key="service.item" class="family-arrangement-stage">
        <strong>{{ service.item }} {{ serviceLabels[service.status] }}</strong>
        <span v-if="service.rescheduled_to"> · 改至 {{ service.rescheduled_to }}</span>
        <span v-if="service.effective_to"> · 适用至 {{ service.effective_to }}</span>
        <CitationLink v-if="service.citation" :citation="service.citation" />
        <ul v-if="service.upcoming?.length">
          <li v-for="next in service.upcoming" :key="next.effective_from">
            {{ next.effective_from }} 起 {{ serviceLabels[next.status] }} {{ next.rescheduled_to || '' }}
            <span v-if="next.effective_to"> · 适用至 {{ next.effective_to }}</span>
            <CitationLink v-if="next.citation" :citation="next.citation" />
          </li>
        </ul>
      </div>
    </template>
  </div>
</template>

<script setup>
import CitationLink from './CitationLink.vue'
import { fieldNames } from './communityApi'
defineProps({ entry: { type: Object, required: true } })

function display(row, restricted) {
  return !restricted && ['materials', 'exception'].includes(row.field) ? row.citation.text : row.value
}

const serviceLabels = {
  normal: '正常办理', paused: '暂缓办理', rescheduled: '改期', resumed: '恢复办理',
  cancelled: '取消办理', unconfirmed: '有待核实', conflict: '状态有冲突，请向社区核实'
}
</script>




