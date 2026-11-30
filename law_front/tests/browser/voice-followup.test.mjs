import assert from 'node:assert/strict'
import test from 'node:test'
import { existsSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium, expect } from '../../../scripts/node_modules/@playwright/test/index.mjs'
import { createServer } from 'vite'

test('one click records the follow-up; only explicitly clear recognition submits and reads aloud', async t => {
  const root = fileURLToPath(new URL('../../', import.meta.url))
  const server = await createServer({ root, configFile: join(root, 'vite.config.js'), logLevel: 'error',
    server: { host: '127.0.0.1', port: 0 } })
  await server.listen()
  const edge = join(process.env['ProgramFiles(x86)'] || '', 'Microsoft/Edge/Application/msedge.exe')
  const browser = await chromium.launch({ executablePath: process.env.BROWSER_PATH || (existsSync(edge) ? edge : undefined),
    args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'] })
  t.after(async () => { await browser.close(); await server.close() })
  const context = await browser.newContext({ permissions: ['microphone'], viewport: { width: 390, height: 844 } })
  await context.addInitScript(() => {
    // Deterministic simulated volume pattern: speech, then sustained silence. The
    // browser still uses its virtual microphone and actual MediaRecorder pipeline.
    const frames = new WeakMap()
    AnalyserNode.prototype.getFloatTimeDomainData = function (array) {
      const count = (frames.get(this) || 0) + 1
      frames.set(this, count)
      array.fill(count <= 7 ? 0.1 : 0)
    }
    window.spoken = []
    Object.defineProperty(window, 'SpeechSynthesisUtterance', {
      value: class { constructor(text) { this.text = text } },
    })
    Object.defineProperty(window, 'speechSynthesis', { value: {
      getVoices: () => [{ lang: 'zh-CN', localService: true }],
      speak(line) { window.spoken.push(line.text); line.onstart() },
      cancel() {},
    } })
  })
  const notice = {
    id: 17, version: 2, title: '测试通知', issuer: '测试社区',
    paragraphs: [{ number: 1, text: '请带身份证。' }],
    sources_signature: 'e'.repeat(64), corrections: [],
  }
  const questions = []
  let uploads = 0
  let clear = false
  const speechToken = Buffer.from(JSON.stringify({
    exp: Math.floor(Date.now() / 1000) + 600,
  })).toString('base64url') + '.fixture'
  await context.route('**/api/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    let data = {}
    if (path === '/api/notices/17') data = notice
    if (path.endsWith('/senior-brief')) data = { ...notice, status: 'approved', speech_token: speechToken }
    if (path.endsWith('/listening/queue')) data = []
    if (path.endsWith('/arrangements')) data = { buildings: [], rows: [], sources_signature: notice.sources_signature }
    if (path.endsWith('/questions')) {
      questions.push(req.postDataJSON())
      data = { status: 'answered', answer: '请带身份证。', speech_token: speechToken,
        followup_token: 'pending-' + questions.length, sources_signature: notice.sources_signature, version: notice.version }
    }
    if (path.endsWith('/voice/synthesize')) data = { device_text: '服务端核验朗读文字。' }
    if (path.endsWith('/voice/transcribe')) {
      const body = new Response(req.postDataBuffer(), { headers: { 'content-type': req.headers()['content-type'] } })
      const audio = (await body.formData()).get('audio')
      assert.ok(audio.size > 216)
      uploads++
      data = { text: '还要带照片吗', ...(clear ? { auto_submit: true } : {}) }
    }
    return route.fulfill({ json: { success: true, data } })
  })
  const page = await context.newPage()
  await page.goto('http://127.0.0.1:' + server.httpServer.address().port + '/senior/notices/17?view=ask')
  await page.getByRole('button', { name: '要带什么', exact: true }).click()
  await expect.poll(() => questions.length).toBe(1)
  await expect.poll(() => page.evaluate(() => window.spoken.length)).toBe(1)
  await page.getByRole('button', { name: '继续追问', exact: true }).click()
  await expect(page.getByRole('button', { name: '说完，转成文字' })).toBeVisible()
  // Automatically finishes on pause, but old text-only responses are never sent.
  await expect(page.getByRole('textbox', { name: '你的问题' })).toHaveValue('还要带照片吗', { timeout: 12000 })
  assert.equal(uploads, 1)
  assert.equal(questions.length, 1)
  await expect(page.getByRole('textbox', { name: '你的问题' })).not.toBeFocused()
  await expect(page.locator('#senior-voice-review')).toBeFocused()
  for (const control of [
    page.getByRole('textbox', { name: '你的问题' }),
    page.getByRole('button', { name: '确认并提问', exact: true }),
    page.getByRole('button', { name: '说错了，重说', exact: true }),
  ]) {
    await expect(control).toBeInViewport({ ratio: 1 })
  }
  await page.getByRole('button', { name: '说错了，重说', exact: true }).click()
  await expect(page.getByRole('button', { name: '说完，转成文字' })).toBeVisible()
  await expect(page.getByRole('textbox', { name: '你的问题' })).toHaveValue('还要带照片吗', { timeout: 12000 })
  assert.equal(uploads, 2)
  assert.equal(questions.length, 1)
  await page.getByRole('textbox', { name: '你的问题' }).fill('还要带什么材料？')
  await page.getByRole('button', { name: '确认并提问', exact: true }).click()
  await expect.poll(() => questions.length).toBe(2)
  assert.equal(questions[1].followup_token, 'pending-1')
  assert.equal(questions[1].question, '还要带什么材料？')
  await expect.poll(() => page.evaluate(() => window.spoken.length)).toBe(2)
  clear = true
  await page.getByRole('button', { name: '继续追问', exact: true }).click()
  await expect(page.getByRole('button', { name: '说完，转成文字' })).toBeVisible()
  await expect.poll(() => questions.length, { timeout: 12000 }).toBe(3)
  assert.equal(uploads, 3)
  assert.equal(questions[2].question, '还要带照片吗')
  assert.equal(questions[2].followup_token, 'pending-2')
  await expect.poll(() => page.evaluate(() => window.spoken.length)).toBe(3)
  // Native permission failure leaves the typing route ready without uploading.
  await page.evaluate(() => {
    navigator.mediaDevices.getUserMedia = () => Promise.reject(new DOMException('Permission denied', 'NotAllowedError'))
  })
  await page.getByRole('button', { name: '继续追问', exact: true }).click()
  await expect(page.getByText('无法打开麦克风，请检查浏览器的麦克风权限。您可以打字或选快捷问题。')).toBeVisible()
  await expect(page.getByRole('textbox', { name: '你的问题' })).toBeVisible()
  assert.equal(uploads, 3)
  assert.equal(questions.length, 3)
})
