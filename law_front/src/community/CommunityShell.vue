<template>
  <div class="community" :class="{ 'large-text': largeText, 'staff-area': staffMode, 'senior-area': seniorMode }">
    <a href="#community-main" class="skip">跳到正文</a>
    <header ref="masthead" tabindex="-1" class="site-masthead">
      <div v-if="seniorMode" class="senior-masthead">
        <RouterLink class="senior-brand" to="/senior"><span aria-hidden="true" class="senior-mark">听</span>长辈版</RouterLink>
        <button class="leave-senior" type="button" @click="changeInterface">切换到标准版</button>
      </div>
      <div v-else class="site-bar">
        <RouterLink to="/" class="site-brand">
          <span>社区公告栏</span>
        </RouterLink>
        <nav v-if="!staffMode" class="site-navigation" aria-label="居民导航">
          <RouterLink to="/" :class="{ 'in-section': route.name === 'NoticeDetail' }">公告首页</RouterLink>
          <RouterLink to="/me/family-follows">转告家人</RouterLink>
          <RouterLink to="/me/help">求助消息</RouterLink>
        </nav>
        <div class="site-tools">
          <button v-if="!staffMode" class="enter-senior" type="button" @click="changeInterface">进入长辈版</button>
          <button class="size-switch" type="button" :aria-pressed="largeText" @click="toggleSize">
            {{ largeText ? '还原字号' : '放大文字' }}
          </button>
          <RouterLink v-if="!staffMode" class="site-account" to="/account">我的</RouterLink>
          <RouterLink v-else to="/">返回公告栏</RouterLink>
        </div>
      </div>
    </header>
    <main id="community-main" class="community-main" tabindex="-1"><RouterView /></main>
    <footer class="site-footer">
      <RouterLink v-if="seniorMode" :to="{ name: 'ResidentHelp', query: { senior: '1' } }">我的求助与回复</RouterLink>
      <RouterLink v-else-if="!staffMode" to="/staff">工作人员入口</RouterLink>
      <button type="button" @click="returnToTop">回到顶部 <span aria-hidden="true">↑</span></button>
    </footer>
  </div>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { remember, stored } from './communityApi'
import { interfaceKey, interfaceTarget } from '../router/residentInterface.mjs'
import './community.css'
import './site-shell.css'

const route = useRoute()
const router = useRouter()
const seniorService = computed(() => route.query.senior === '1' && ['ResidentHelp', 'ResidentAccount'].includes(route.name))
const seniorMode = computed(() => route.meta.senior === true || seniorService.value)
const masthead = ref(null)
const largeText = ref(stored('community-large-text') === '1')
const staffMode = computed(() => route.path.startsWith('/staff'))

async function changeInterface() {
  const standardQuery = Object.fromEntries(Object.entries(route.query).filter(([key]) => key !== 'senior'))
  const destination = seniorService.value ? { path: route.path, query: standardQuery, hash: route.hash } : interfaceTarget(route)
  remember(interfaceKey, seniorMode.value ? 'standard' : 'senior')
  await router.push(destination)
  await nextTick()
  document.getElementById('community-main')?.focus({ preventScroll: true })
}
function toggleSize() {
  largeText.value = !largeText.value
  remember('community-large-text', largeText.value ? '1' : '0')
}
function returnToTop() {
  masthead.value?.focus({ preventScroll: true })
  window.scrollTo({ top: 0, behavior: 'instant' })
}
</script>
