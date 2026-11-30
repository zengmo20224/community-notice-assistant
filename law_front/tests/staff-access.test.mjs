import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createStaffGuard } from '../src/router/staffAccess.mjs'

const staffRoutes = ['/staff', '/staff/questions', '/staff/users', '/staff/qa-history']

function fixture({ token = 'session', profile = async () => ({ role: 'admin' }) } = {}) {
  const calls = []
  const component = { template: '<div />' }
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component },
      { path: '/staff/login', name: 'StaffLogin', component },
      ...staffRoutes.map(path => ({ path, component, meta: { staff: true } }))
    ]
  })
  router.beforeEach(createStaffGuard({
    getToken: () => token,
    getProfile: accessToken => {
      calls.push(accessToken)
      return profile(accessToken)
    }
  }))
  return { router, calls, getToken: () => token, replaceToken: value => { token = value } }
}

test('only the server-confirmed staff role can enter each protected page', async () => {
  const admin = fixture()
  const resident = fixture({ profile: async () => ({ role: 'user' }) })
  for (const path of staffRoutes) {
    await admin.router.push(path)
    assert.equal(admin.router.currentRoute.value.path, path)
    await resident.router.push(path)
    assert.equal(resident.router.currentRoute.value.name, 'StaffLogin')
    assert.equal(resident.router.currentRoute.value.query.reason, 'role')
  }
  assert.deepEqual(admin.calls, staffRoutes.map(() => 'session'))
  assert.equal(resident.getToken(), 'session')
})

test('visitors go to staff login without sending a profile request', async () => {
  const { router, calls } = fixture({ token: '' })
  await router.push('/staff/users')
  assert.equal(router.currentRoute.value.name, 'StaffLogin')
  assert.deepEqual(calls, [])
})

test('invalid sessions, forbidden requests, service errors and malformed profiles fail closed', async () => {
  const cases = [
    [Object.assign(new Error(), { status: 401 }), 'expired'],
    [Object.assign(new Error(), { status: 403 }), 'role'],
    [Object.assign(new Error(), { status: 503 }), 'unavailable'],
    [new TypeError('Failed to fetch'), 'unavailable'],
    [undefined, 'unavailable']
  ]
  for (const [error, reason] of cases) {
    const { router, getToken } = fixture({ profile: async () => { if (error) throw error } })
    await router.push('/staff/qa-history')
    assert.equal(router.currentRoute.value.name, 'StaffLogin')
    assert.equal(router.currentRoute.value.query.reason, reason)
    assert.equal(getToken(), 'session')
  }
})

test('a staff profile response is discarded if the account changes during verification', async () => {
  let finish
  let requested
  const requestStarted = new Promise(resolve => { requested = resolve })
  const { router, replaceToken } = fixture({ profile: () => new Promise(resolve => {
    finish = resolve
    requested()
  }) })
  const pendingNavigation = router.push('/staff')
  await requestStarted
  replaceToken('resident-session')
  finish({ role: 'admin' })
  await pendingNavigation
  assert.equal(router.currentRoute.value.name, 'StaffLogin')
  assert.equal(router.currentRoute.value.query.reason, 'changed')
})
