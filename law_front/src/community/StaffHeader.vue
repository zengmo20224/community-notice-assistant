<template>
  <header class="staff-masthead">
    <div class="staff-masthead-title">
      <h1>{{ title }}</h1>
      <slot />
    </div>
    <nav class="staff-navigation" aria-label="工作台导航">
      <RouterLink to="/staff">通知发布</RouterLink>
      <RouterLink to="/staff/questions">居民疑问</RouterLink>
      <RouterLink to="/staff/users">账号管理</RouterLink>
      <RouterLink to="/staff/qa-history">问答记录</RouterLink>
    </nav>
  </header>
</template>

<script setup>
import './staff-design.css'

defineProps({ title: { type: String, required: true } })
</script>
