<template>
  <details ref="panel" class="panel family-follow" @toggle="open">
    <summary>关注此事项，转告家人</summary>
    <p>按楼栋关注正式安排，回来查看待转告事项。</p>
    <RouterLink v-if="!signedIn" to="/account">登录居民账号后关注</RouterLink>
    <form v-else class="form-stack" @submit.prevent="follow">
      <label>关注楼栋
        <input v-model.trim="building" :list="'family-buildings-' + noticeId" maxlength="12" placeholder="例如 3 号楼" required />
        <datalist :id="'family-buildings-' + noticeId">
          <option v-for="name in choices" :key="name" :value="name" />
        </datalist>
      </label>
      <button class="primary" type="submit" :disabled="busy || !building">关注此事项</button>
      <RouterLink class="resident-link" to="/me/family-follows">查看家庭关注</RouterLink>
    </form>
    <p v-if="message" role="status" class="callout">{{ message }}</p>
  </details>
</template>

<script setup>
import './family-design.css'
import { computed, ref } from 'vue'
import { useFamilyAccount } from './useFamilyAccount'
import { request } from './communityApi'

const props = defineProps({
  noticeId: { type: Number, required: true },
  buildings: { type: Array, required: true }
})
const panel = ref(null)
const signedIn = ref(false)
const building = ref('')
const lifecycleBuildings = ref([])
const choices = computed(() => [...new Set([...props.buildings, ...lifecycleBuildings.value])])
const busy = ref(false)
const message = ref('')
const path = '/api/me/family-follows'

const account = useFamilyAccount(view => {
  signedIn.value = Boolean(view.accessToken)
  building.value = ''
  lifecycleBuildings.value = []
  message.value = ''
  busy.value = false
  if (panel.value?.open && signedIn.value) open()
})

async function open() {
  const view = account.snapshot()
  if (!view?.accessToken || !panel.value?.open || !signedIn.value || busy.value) return
  busy.value = true
  message.value = ''
  try {
    const status = await request('/api/notices/' + props.noticeId + '/service-status', { signal: view.controller.signal })
    if (!account.current(view)) return
    lifecycleBuildings.value = status.buildings || []
  } catch (failure) {
    if (account.current(view)) message.value = failure.message
  } finally {
    if (account.current(view)) busy.value = false
  }
}

async function follow() {
  const view = account.snapshot()
  if (!view?.accessToken || !signedIn.value || busy.value || !building.value) return
  const match = building.value.normalize('NFKC').match(/^([1-9]\d{0,3})(?:\s*号\s*楼)?$/)
  if (!match) { message.value = '请填写楼号，例如 3 号楼。'; return }
  busy.value = true
  message.value = ''
  try {
    const entry = await request(path, { accessToken: view.accessToken, signal: view.controller.signal, method: 'POST', data: { noticeId: props.noticeId, building: match[1] + '号楼' } })
    if (!account.current(view)) return
    message.value = '已关注 ' + entry.building + '，可在家庭关注中查看转告记录。'
  } catch (failure) {
    if (!account.current(view)) return
    if (failure.status === 401) signedIn.value = false
    message.value = failure.message
  } finally {
    if (account.current(view)) busy.value = false
  }
}
</script>
