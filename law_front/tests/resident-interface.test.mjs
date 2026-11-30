import test from 'node:test'
import assert from 'node:assert/strict'
import { interfaceTarget, prefersSeniorHome } from '../src/router/residentInterface.mjs'

test('only the plain homepage follows an explicit senior preference', () => {
  const home = { path: '/', query: {}, hash: '' }
  assert.equal(prefersSeniorHome(home, 'senior'), true)
  for (const value of [null, 'standard', 'invalid']) assert.equal(prefersSeniorHome(home, value), false)
  for (const route of [{ ...home, path: '/staff' }, { ...home, hash: '#main' }, { ...home, query: { notice: '6' } }]) {
    assert.equal(prefersSeniorHome(route, 'senior'), false)
  }
})

test('residents switch views on the same notice and can return from a help request', () => {
  assert.equal(interfaceTarget({ name: 'SeniorHome' }), '/')
  assert.equal(interfaceTarget({ name: 'SeniorNotice', params: { id: '6' } }), '/notices/6')
  assert.equal(interfaceTarget({ name: 'NoticeDetail', params: { id: '6' } }), '/senior/notices/6')
  assert.equal(interfaceTarget({ name: 'NoticeList' }), '/senior')
  assert.deepEqual(interfaceTarget({ name: 'ResidentHelp', path: '/me/help', query: { notice: '6' } }), { path: '/me/help', query: { notice: '6', senior: '1' }, hash: '' })
  assert.deepEqual(interfaceTarget({ name: 'ResidentAccount', path: '/account', query: { help: 'inbox' }, hash: '#login' }), { path: '/account', query: { help: 'inbox', senior: '1' }, hash: '#login' })
})

test('switching away from an archived source never reinterprets it as the current answer', () => {
  assert.equal(interfaceTarget({ name: 'NoticeDetail', params: { id: '6' }, query: { version: '1', paragraph: '4' } }), '/senior')
})


test('a versioned paragraph retains its source and version across both interfaces', () => {
  const id = '6'
  assert.equal(interfaceTarget({ name: 'NoticeDetail', params: { id }, query: { source: '1', version: '2', paragraph: '4' } }),
    '/senior/notices/6?view=source&version=2&paragraph=4')
  assert.equal(interfaceTarget({ name: 'SeniorNotice', params: { id }, query: { view: 'source', version: '2', paragraph: '4' } }),
    '/notices/6?source=1&version=2&paragraph=4')
})
