<template>
  <div class="staff-workspace staff-login">
    <section class="panel" aria-labelledby="staff-login-heading">
      <header class="staff-login-heading"><h1 id="staff-login-heading">工作人员登录</h1></header>
      <p v-if="accessMessage" class="callout" role="status">
        {{ accessMessage }}
        <RouterLink v-if="canRetry" to="/staff">重新核验</RouterLink>
      </p>
      <form class="form-stack" @submit.prevent="login">
        <label>账号<input v-model.trim="username" name="username" autocomplete="username" required></label>
        <label>密码<input v-model="password" name="password" type="password" autocomplete="current-password" required></label>
        <p v-if="error" class="callout error" role="alert">{{ error }}</p>
        <button class="primary" type="submit" :disabled="busy">{{ busy ? '正在登录…' : '登录' }}</button>
      </form>
      <RouterLink to="/account">居民登录与注册</RouterLink>
    </section>
  </div>
</template>

<script setup>
import './staff-design.css'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { remember, request } from './communityApi'

const router = useRouter()
const route = useRoute()
const accessMessages = new Map([
  ['role', '请使用社区工作人员账号登录。'],
  ['expired', '登录已失效，请重新登录。'],
  ['changed', '核验期间账号发生了变化，请重新核验身份。'],
  ['unavailable', '暂时无法核验工作人员身份，请稍后重试。']
])
const accessMessage = computed(() => accessMessages.get(route.query.reason))
const canRetry = computed(() => ['changed', 'unavailable'].includes(route.query.reason))
const username = ref('')
const password = ref('')
const error = ref('')
const busy = ref(false)

async function login() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const result = await request('/api/auth/login', {
      method: 'POST', data: { username: username.value, password: password.value }
    })
    if (result.user?.role !== 'admin') {
      error.value = '此账号没有工作人员权限。'
      return
    }
    remember('access_token', result.access_token)
    remember('refresh_token', result.refresh_token)
    remember('user', JSON.stringify(result.user))
    await router.replace('/staff')
  } catch (failure) {
    error.value = failure.status ? failure.message : '暂时无法连接服务，请稍后重试。'
  } finally {
    busy.value = false
  }
}
</script>
