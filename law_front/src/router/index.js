import { createRouter, createWebHistory } from 'vue-router'
import { request, stored } from '../community/communityApi'
import { interfaceKey, prefersSeniorHome } from './residentInterface.mjs'
import { createStaffGuard } from './staffAccess.mjs'

const community = { community: true }
const staff = { ...community, staff: true }
const senior = { ...community, senior: true }
const routes = [
  { path: '/senior', name: 'SeniorHome', component: () => import('../community/SeniorHome.vue'), meta: senior },
  { path: '/senior/notices/:id(\\d+)', name: 'SeniorNotice', component: () => import('../community/SeniorNotice.vue'), meta: senior },
  { path: '/me/help', name: 'ResidentHelp', component: () => import('../community/ResidentHelp.vue'), meta: community },
  { path: '/me/family-follows', component: () => import('../community/FamilyFollows.vue'), meta: community },
  { path: '/account', name: 'ResidentAccount', component: () => import('../community/AccountCenter.vue'), meta: community },
  { path: '/staff/users', component: () => import('../community/AccountUsers.vue'), meta: staff },
  { path: '/me/questions', component: () => import('../community/QuestionHistory.vue'), meta: community },
  { path: '/staff/qa-history', component: () => import('../community/QuestionHistory.vue'), meta: staff },
  { path: '/', name: 'NoticeList', component: () => import('../community/NoticeList.vue'), meta: community },
  { path: '/notices/:id', name: 'NoticeDetail', component: () => import('../community/NoticeDetail.vue'), meta: community },
  { path: '/staff/login', name: 'StaffLogin', component: () => import('../community/StaffLogin.vue'), meta: community },
  { path: '/staff', name: 'StaffDesk', component: () => import('../community/StaffDesk.vue'), meta: staff },
  { path: '/staff/questions', name: 'StaffQuestions', component: () => import('../community/StaffQuestions.vue'), meta: staff },
  { path: '/login', redirect: '/account' },
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: (_to, _from, saved) => saved || { top: 0 }
})

router.beforeEach(to => prefersSeniorHome(to, stored(interfaceKey)) ? { name: 'SeniorHome', replace: true } : true)

router.beforeEach(createStaffGuard({
  getToken: () => stored('access_token'),
  getProfile: accessToken => request('/api/auth/profile', { accessToken })
}))

export default router
