import assert from 'node:assert/strict'
import test from 'node:test'
import { chromium } from '@playwright/test'
import { createServer } from '../law_front/node_modules/vite/dist/node/index.js'
import { fileURLToPath } from 'node:url'
import { join } from 'node:path'
import { existsSync } from 'node:fs'

const root = fileURLToPath(new URL('../law_front/', import.meta.url))
const familyPath = '/api/me/family-follows'
const entry = token => ({ noticeId: 71, building: '3号楼', revision: 'r1', status: 'pending',
  availability: 'withdrawn', title: token + '的事项' })

test('family records and drafts follow account changes across browser tabs', async t => {
  const server = await createServer({ root, configFile: join(root, 'vite.config.js'),
    server: { host: '127.0.0.1', port: 0 }, logLevel: 'error' })
  await server.listen()
  t.after(() => server.close())
  const edge = join(process.env['ProgramFiles(x86)'] || '', 'Microsoft/Edge/Application/msedge.exe')
  const browser = await chromium.launch({ executablePath: process.env.BROWSER_PATH || (existsSync(edge) ? edge : undefined) })
  t.after(() => browser.close())
  const context = await browser.newContext()
  const base = 'http://127.0.0.1:' + server.httpServer.address().port
  const changes = []
  let finishRelay
  await context.route('**/api/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    const token = (req.headers().authorization || '').replace('Bearer ', '')
    let data = {}
    if (path === familyPath && req.method() === 'GET') data = [entry(token)]
    if (path === familyPath + '/relay') {
      changes.push(token)
      await new Promise(resolve => { finishRelay = resolve })
      data = { ...entry(token), status: 'relayed' }
    }
    if (path === familyPath && req.method() === 'DELETE') changes.push('delete:' + token)
    if (path === familyPath && req.method() === 'POST') {
      changes.push(token)
      data = entry(token)
    }
    if (path.endsWith('/service-status')) data = { buildings: ['3号楼'] }
    if (path === '/api/notices/71') data = { id: 71, version: 1, title: '测试公告', paragraphs: [], corrections: [], sources_signature: 'abc' }
    if (path.endsWith('/arrangements')) data = { sources_signature: 'abc', buildings: [], rows: [] }
    if (path.endsWith('/clarifications')) data = []
    await route.fulfill({ json: { success: true, data } }).catch(() => {})
  })
  const account = await context.newPage()
  await account.goto(base + '/account')
  const setAccount = token => account.evaluate(value => value ? localStorage.setItem('access_token', value) : localStorage.removeItem('access_token'), token)
  await setAccount('familyA')
  const page = await context.newPage()
  await page.goto(base + '/me/family-follows')
  await page.getByText('familyA的事项').waitFor()
  await page.getByRole('button', { name: '已转告家人' }).click()
  await page.waitForFunction(() => document.querySelector('.resident-record button').disabled)
  const detail = await context.newPage()
  await detail.goto(base + '/notices/71')
  await detail.getByText('关注此事项，转告家人', { exact: true }).click()
  await detail.getByLabel('关注楼栋').fill('3')
  await setAccount('familyB')
  await page.getByText('familyB的事项').waitFor({ timeout: 3000 })
  assert.equal(await page.getByText('familyA的事项').count(), 0)
  assert.equal(await detail.getByLabel('关注楼栋').inputValue(), '')
  finishRelay()
  await page.getByRole('button', { name: '已转告家人' }).waitFor()
  await detail.getByLabel('关注楼栋').fill('3')
  await detail.getByRole('button', { name: '关注此事项', exact:true }).click()
  await detail.getByText(/已关注 3号楼/).waitFor()
  assert.deepEqual(changes, ['familyA', 'familyB'])
  // Simulate a stale click in the turn before a storage notification arrives.
  await page.evaluate(() => {
    const remove = [...document.querySelectorAll('button')].find(button => button.textContent.trim() === '取消关注')
    localStorage.setItem('access_token', 'familyC')
    remove.click()
  })
  await page.getByText('familyC的事项').waitFor()
  assert.deepEqual(changes, ['familyA', 'familyB'])
  await page.getByRole('button', { name: '取消关注' }).click()
  await page.getByText('还没有关注', { exact: true }).waitFor()
  assert.deepEqual(changes, ['familyA', 'familyB', 'delete:familyC'])
  await setAccount(null)
  await page.getByRole('link', { name: '登录居民账号' }).waitFor()
  const familyPanel = detail.locator('details.family-follow')
  if (!await familyPanel.evaluate(element => element.open)) await familyPanel.locator('summary').click()
  await detail.getByText('登录居民账号后关注').waitFor()
  assert.equal(await page.getByText('familyB的事项').count(), 0)
  assert.equal(await detail.getByText(/已关注 3号楼/).count(), 0)
})
