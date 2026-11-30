<template>
  <div class="resident-records resident-account" :class="{ 'resident-account-signed-out': !profile }">
    <RouterLink :to="route.query.senior === '1' ? '/senior' : '/'" class="back-link">← 返回公告栏</RouterLink>
    <header class="resident-page-head">
      <div>
        <h1 id="account-heading">我的账号</h1>
        <p v-if="profile">{{ profile.full_name || profile.username }}，您好。</p>
        <p v-else>登录后可查看自己的求助、问答记录和家庭关注。</p>
      </div>
      <button v-if="profile" type="button" class="secondary" @click="logout">退出登录</button>
    </header>
    <section class="form-stack resident-account-content" aria-labelledby="account-heading">
      <p v-if="message" class="callout" role="status">{{ message }}</p>
      <p v-if="error" class="callout error" role="alert">{{ error }}</p>

      <template v-if="profile">
        <nav class="resident-account-services" aria-label="账号服务">
          <RouterLink :to="returnToHelp || '/me/help'">我的求助与答复</RouterLink>
          <RouterLink to="/me/questions">我的问答记录</RouterLink>
          <RouterLink to="/me/family-follows">家庭关注</RouterLink>
          <RouterLink v-if="profile.role === 'admin'" to="/staff">工作人员入口</RouterLink>
        </nav>
        <form class="panel form-stack resident-account-form" @submit.prevent="changePassword">
          <h2>修改密码</h2>
          <label>当前密码<input v-model="currentPassword" type="password" autocomplete="current-password" required maxlength="128"></label>
          <label>新密码（至少 12 字）<input v-model="newPassword" type="password" autocomplete="new-password" required minlength="12" maxlength="128"></label>
          <label>确认新密码<input v-model="confirmPassword" type="password" autocomplete="new-password" required minlength="12" maxlength="128"></label>
          <button class="primary" type="submit" :disabled="busy">保存新密码</button>
        </form>
      </template>

      <template v-else>
        <form class="panel form-stack resident-account-form" @submit.prevent="authenticate">
          <h2>{{ registering ? '注册居民账号' : '居民登录' }}</h2>
          <label>{{ registering ? '账号' : '账号或邮箱' }}
            <input v-model.trim="username" autocomplete="username" required :maxlength="registering ? 80 : 120" :minlength="registering ? 3 : undefined">
          </label>
          <label v-if="registering">邮箱<input v-model.trim="email" type="email" autocomplete="email" required maxlength="120"></label>
          <label v-if="registering">姓名（选填）<input v-model.trim="fullName" autocomplete="name" maxlength="100"></label>
          <label>{{ registering ? '密码（至少 12 字）' : '密码' }}
            <input v-model="password" type="password" :autocomplete="registering ? 'new-password' : 'current-password'"
              :minlength="registering ? 12 : 1" maxlength="128" required>
          </label>
          <button type="submit" class="primary" :disabled="busy">
            {{ busy ? '请稍候…' : registering ? '注册' : '登录' }}
          </button>
        </form>
        <div class="resident-account-links">
          <button type="button" class="text-button" :disabled="busy" @click="switchForm">
            {{ registering ? '已有账号，去登录' : '新用户，注册账号' }}
          </button>
          <RouterLink to="/staff/login">工作人员登录</RouterLink>
        </div>
      </template>
    </section>
  </div>
</template>

<script setup>
import './family-design.css'
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { clearAccount, remember, request, stored } from './communityApi'

const route = useRoute()
const router = useRouter()
const returnToHelp = computed(() => {
  const target = typeof route.query.help === 'string' ? route.query.help : ''
  const query = route.query.senior === '1' ? { senior: '1' } : {}
  if (target === 'inbox') return { name: 'ResidentHelp', query }
  return /^\d{1,12}$/.test(target) ? { name: 'ResidentHelp', query: { ...query, notice: target } } : null
})

const profile = ref(null)
const registering = ref(false)
const busy = ref(false)
const error = ref('')
const message = ref('')
const username = ref('')
const email = ref('')
const fullName = ref('')
const password = ref('')
const currentPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')

onMounted(async () => {
  if (!stored('access_token')) return
  try {
    profile.value = await request('/api/account/profile', { staff: true })
  } catch (failure) {
    if (failure.status === 401) logout()
    error.value = failure.message
  }
})

function switchForm() {
  registering.value = !registering.value
  password.value = ''
  message.value = ''
  error.value = ''
}

function logout() {
  clearAccount()
  profile.value = null
  password.value = ''
  currentPassword.value = ''
  newPassword.value = ''
  confirmPassword.value = ''
}

async function operation(callback) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  try {
    await callback()
  } catch (failure) {
    if (failure.status === 401 && profile.value) logout()
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

function authenticate() {
  return operation(async () => {
    const data = { username: username.value, password: password.value }
    if (registering.value) {
      await request('/api/auth/register', {
        method: 'POST', data: { ...data, email: email.value, full_name: fullName.value }
      })
      registering.value = false
      password.value = ''
      message.value = '注册成功，请登录。'
      return
    }
    const result = await request('/api/auth/login', { method: 'POST', data })
    remember('access_token', result.access_token)
    remember('refresh_token', result.refresh_token)
    remember('user', JSON.stringify(result.user))
    profile.value = result.user
    password.value = ''
    if (returnToHelp.value) await router.push(returnToHelp.value)
  })
}

function changePassword() {
  return operation(async () => {
    if (newPassword.value !== confirmPassword.value) throw new Error('两次输入的新密码不一致。')
    await request('/api/account/password', {
      method: 'POST', staff: true, data: { current_password: currentPassword.value, new_password: newPassword.value }
    })
    logout()
    message.value = '密码已更新，请使用新密码登录。'
  })
}
</script>
