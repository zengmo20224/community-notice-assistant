<template>
  <div class="staff-workspace">
    <StaffHeader title="居民账号管理" />
    <section class="panel form-stack" aria-labelledby="accounts-heading">
      <div class="inline-heading">
        <h2 id="accounts-heading">账号列表</h2>
        <button class="secondary" type="button" :disabled="busy" @click="load()">刷新</button>
      </div>
      <p v-if="error" class="callout error" role="alert">
        {{ error }} <RouterLink v-if="needsLogin" to="/staff/login">重新登录</RouterLink>
      </p>
      <p v-if="message" class="callout" role="status">{{ message }}</p>
      <p v-if="busy" class="muted" role="status">正在处理…</p>
      <p v-else-if="!users.length && !error">暂无账号。</p>
      <ul v-if="users.length" class="account-list">
        <li v-for="user in users" :key="user.id" class="inline-heading">
          <div>
            <strong>{{ user.full_name || user.username }}</strong>
            <p class="muted">{{ user.username }} · {{ user.email }}</p>
            <span class="tag">{{ user.role === 'admin' ? '工作人员' : user.is_active ? '居民 · 启用' : '居民 · 停用' }}</span>
          </div>
          <button v-if="user.role !== 'admin'" type="button" class="secondary" :disabled="busy"
            @click="changeStatus(user)">{{ user.is_active ? '停用' : '启用' }}</button>
        </li>
      </ul>
      <button v-if="hasMore" type="button" class="secondary" :disabled="busy" @click="load(page + 1)">加载更多</button>
    </section>
  </div>
</template>

<script setup>
import StaffHeader from './StaffHeader.vue'
import { onMounted, ref } from 'vue'
import { request } from './communityApi'

const pageSize = 30
const page = ref(1)
const users = ref([])
const hasMore = ref(false)
const busy = ref(false)
const error = ref('')
const message = ref('')
const needsLogin = ref(false)

onMounted(() => load())

async function operation(callback) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  needsLogin.value = false
  try {
    await callback()
  } catch (failure) {
    needsLogin.value = failure.status === 401
    error.value = failure.message
  } finally {
    busy.value = false
  }
}

function load(requested = 1) {
  return operation(async () => {
    const data = await request('/api/staff/users/page?pageNo=' + requested + '&pageSize=' + pageSize, { staff: true })
    users.value = requested > 1 ? [...users.value, ...data.list] : data.list
    page.value = requested
    hasMore.value = requested * pageSize < data.total
  })
}

function changeStatus(user) {
  const active = !user.is_active
  if (!active && !window.confirm('停用此居民账号后，该居民将无法登录。继续停用？')) return
  return operation(async () => {
    const data = await request('/api/staff/users/' + user.id + '/status', {
      staff: true, method: 'PATCH', data: { is_active: active }
    })
    users.value = users.value.map(item => item.id === data.id ? data : item)
    message.value = active ? '账号已启用。' : '账号已停用。'
  })
}
</script>


<style scoped>
.account-list {
  list-style: none;
  padding: 0;
  margin: 0;
}

.account-list li {
  padding-block: 0.8rem;
  border-block-start: 1px solid var(--border);
}

.account-list p {
  overflow-wrap: anywhere;
  margin-block: 0.3rem;
}
</style>