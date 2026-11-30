<template>
  <section class="form-block form-stack" aria-labelledby="listening-policy">
    <h3 id="listening-policy">首页收听分发</h3>
    <p class="muted">设置当前发布版本的收听顺序。适用楼栋按正式通知中的规则判断。</p>
    <p v-if="loading" role="status" class="muted">正在读取分发设置…</p>
    <p v-if="error" role="alert" class="callout error">{{ error }}
      <button v-if="!policy" type="button" class="text-button" @click="load">重试</button>
    </p>
    <form v-if="policy" class="form-stack" @submit.prevent="save">
      <fieldset class="form-stack" :disabled="saving">
        <label class="check-label"><input v-model="policy.priority" type="checkbox"> 提前播报</label>
        <label class="check-label"><input v-model="policy.senior" type="checkbox"> 长辈优先</label>
        <div class="two-columns">
          <label>报名截止日期（选填）<input v-model="policy.registration_until" type="date"></label>
          <label>停止收听日期（选填）<input v-model="policy.expires_on" type="date"></label>
        </div>
        <p class="muted">报名截止日期只作提示。通知在停止收听日期当天仍可收听。普通通知发布满七天后排在近期通知后面。</p>
        <div class="form-actions"><button class="secondary" type="submit">保存分发设置</button></div>
      </fieldset>
    </form>
    <p v-if="message" class="callout" role="status">{{ message }}</p>
  </section>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { request } from './communityApi'

const props = defineProps({ noticeId: { type: Number, required: true } })
const policy = ref(null)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const message = ref('')
const endpoint = '/api/staff/notices/' + props.noticeId + '/listening'

async function load() {
  loading.value = true
  error.value = ''
  try {
    policy.value = await request(endpoint, { staff: true })
  } catch (failure) {
    error.value = failure.message
  } finally {
    loading.value = false
  }
}

async function save() {
  saving.value = true
  error.value = ''
  message.value = ''
  try {
    policy.value = await request(endpoint, { staff: true, method: 'PUT', data: policy.value })
    message.value = '已保存当前版本的收听分发设置。'
  } catch (failure) {
    error.value = failure.message
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

