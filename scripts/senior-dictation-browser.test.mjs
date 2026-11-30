import assert from 'node:assert/strict'
import test from 'node:test'
import { writeFile } from 'node:fs/promises'
import { existsSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium, expect } from '@playwright/test'
import { createServer, preview } from '../law_front/node_modules/vite/dist/node/index.js'

const root = fileURLToPath(new URL('../law_front/', import.meta.url))
const noticePath = '/api/notices/17'
const notice = {
  id: 17, version: 2, title: '合成语音测试通知', issuer: '测试社区',
  paragraphs: [{ number: 1, text: '请在服务大厅办理。' }],
  sources_signature: 'e'.repeat(64), corrections: [],
}
const recognition = '在哪里办理？'
const speechToken = seconds => Buffer.from(JSON.stringify({ exp: Math.floor(Date.now() / 1000) + seconds })).toString('base64url') + '.fixture'

test('senior notice records browser test audio, fills editable text and recovers to quick questions', async t => {
  const config = { root, configFile: join(root, 'vite.config.js'), logLevel: 'error' }
  const host = { host: '127.0.0.1', port: 0 }
  const server = process.env.RAGLEX_TEST_BUILT_WEB
    ? await preview({ ...config, preview: host })
    : await createServer({ ...config, server: host })
  if (server.listen) await server.listen()
  t.after(() => server.close())
  const edge = join(process.env['ProgramFiles(x86)'] || '', 'Microsoft/Edge/Application/msedge.exe')
  const browser = await chromium.launch({
    executablePath: process.env.BROWSER_PATH || (existsSync(edge) ? edge : undefined),
    args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'],
  })
  t.after(() => browser.close())
  const context = await browser.newContext({ permissions: ['microphone'] })
  await context.addInitScript(() => {
    window.localSpoken = []
    window.localSpeechStops = 0
    Object.defineProperty(window, 'SpeechSynthesisUtterance', {
      value: class { constructor(text) { this.text = text } },
    })
    Object.defineProperty(window, 'speechSynthesis', { value: {
      getVoices: () => [{ lang: 'zh-CN', localService: true }],
      speak(line) {
        window.localSpoken.push(line)
        line.onstart()
      },
      cancel() { window.localSpeechStops++ },
    } })
  })
  const uploads = []
  const questions = []
  const briefToken = speechToken(600)
  const correctionToken = speechToken(601)
  let correctionQueued = false
  const briefStarts = []
  const briefCompletions = []
  let answerToken = speechToken(300)
  let voiceStatus = 200
  let delayVoice = null
  await context.route('**/api/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    let data = {}
    if (path === noticePath) data = notice
    if (path === noticePath + '/senior-brief') data = { ...notice, status: 'approved', speech_token: briefToken }
    if (path.endsWith('/listening/queue')) data = correctionQueued ? [{
      notice_id: notice.id, item_id: 'correction-item', speech_mode: 'correction',
      title: '测试更正', token: 'correction-receipt-token',
    }] : []
    if (path === '/api/listening/speech') {
      assert.equal(req.postDataJSON().token, 'correction-receipt-token')
      data = { speech_token: correctionToken, speech_text: '更正预览文字。' }
    }
    if (path.endsWith('/listening/brief-start')) {
      briefStarts.push(req.postDataJSON())
      data = { item: { item_id: 'brief-item', token: 'brief-receipt-token' } }
    }
    if (path.endsWith('/listening/complete')) {
      briefCompletions.push(req.postDataJSON())
    }
    if (path === noticePath + '/arrangements') data = { buildings: [], rows: [], sources_signature: notice.sources_signature }
    if (path === noticePath + '/questions') {
      questions.push(req.postDataJSON())
      data = { status: 'answered', answer: '在测试服务大厅办理。', speech_token: answerToken, sources_signature: notice.sources_signature, version: notice.version }
    }
    if (path === noticePath + '/voice/synthesize') {
      const body = req.postDataJSON()
      assert.ok([answerToken, briefToken, correctionToken].includes(body.speech_token))
      assert.equal(body.allow_device_fallback, true)
      data = { device_text: body.speech_token === correctionToken ? '服务端更正已核验。' : '服务端核验朗读文字。' }
    }
    if (path === noticePath + '/voice/transcribe') {
      const body = new Response(req.postDataBuffer(), { headers: { 'content-type': req.headers()['content-type'] } })
      uploads.push(await body.formData())
      if (delayVoice) await delayVoice
      return route.fulfill({ status: voiceStatus, json: {
        success: voiceStatus === 200, data: { text: recognition },
      } })
    }
    await route.fulfill({ json: { success: true, data } })
  })

  const page = await context.newPage()
  await page.goto('http://127.0.0.1:' + server.httpServer.address().port + '/senior/notices/17?view=ask')
  const start = page.getByRole('button', { name: '用语音输入' })
  const finish = page.getByRole('button', { name: '说完，转成文字' })
  const input = page.getByRole('textbox', { name: '你的问题' })
  const recordClip = async () => {
    await start.click()
    await finish.waitFor()
    // The virtual Chromium microphone must emit at least a quarter second of audio.
    await page.waitForTimeout(800)
    await finish.click()
  }

  await start.click()
  await finish.waitFor()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.getByText('已取消语音输入。')).toBeVisible()
  assert.equal(uploads.length, 0)

  await start.click()
  await finish.waitFor()
  await page.evaluate(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, value: true })
    document.dispatchEvent(new Event('visibilitychange'))
    delete document.hidden
  })
  await expect(page.getByText('离开页面后已取消语音输入。')).toBeVisible()
  assert.equal(uploads.length, 0)

  await page.evaluate(() => {
    window.testAudioEvents = []
    window.addEventListener('community-playback-start', event => window.testAudioEvents.push(event.detail))
  })
  await start.click()
  await finish.waitFor()
  assert.equal(await page.evaluate(() => window.testAudioEvents.length), 1)
  await page.evaluate(() => window.dispatchEvent(new CustomEvent('community-playback-start', { detail: 'another-player' })))
  await expect(page.getByText('已取消录音，正在播放朗读。')).toBeVisible()
  assert.equal(uploads.length, 0)

  await start.click()
  await finish.waitFor()
  await page.evaluate(() => {
    localStorage.setItem('access_token', 'synthetic-account-change')
    window.dispatchEvent(new Event('community-account-changed'))
  })
  await expect(finish).toHaveCount(0)
  assert.equal(uploads.length, 0)

  await recordClip()
  await expect(input).toHaveValue(recognition)
  assert.equal(questions.length, 0)
  assert.equal(uploads.length, 1)
  const audio = uploads[0].get('audio')
  assert.equal(uploads[0].get('version'), String(notice.version))
  assert.equal(uploads[0].get('sources_signature'), notice.sources_signature)
  assert.equal(audio.name, 'recording.mp3')
  assert.equal(audio.type, 'audio/mpeg')
  assert.ok(audio.size > 216 && audio.size < 2_250_000)
  if (process.env.RAGLEX_BROWSER_AUDIO_PROOF) {
    await writeFile(process.env.RAGLEX_BROWSER_AUDIO_PROOF, Buffer.from(await audio.arrayBuffer()))
  }

  voiceStatus = 503
  await recordClip()
  await expect(page.getByText('语音识别暂不可用。您可以打字或选快捷问题。')).toBeVisible()
  await expect(input).toHaveValue(recognition)
  await page.getByRole('button', { name: '去哪里', exact: true }).click()
  await expect(page.getByText('在测试服务大厅办理。')).toBeVisible()
  assert.deepEqual(questions, [{
    question: '办理地点在哪里？', version: notice.version, sources_signature: notice.sources_signature,
  }])

  const listen = page.getByRole('button', { name: '听这条答复' })
  await listen.click()
  await expect(page.getByText('正在使用设备朗读…')).toBeVisible()
  assert.deepEqual(await page.evaluate(() => window.localSpoken.map(line => line.text)), ['服务端核验朗读文字。'])
  await page.evaluate(() => window.localSpoken.at(-1).onend())
  await expect(listen).toBeVisible()
  await listen.click()
  await expect(page.getByText('正在使用设备朗读…')).toBeVisible()
  await start.click()
  await finish.waitFor()
  await expect(listen).toBeVisible()
  assert.equal(await page.evaluate(() => window.localSpeechStops), 1)
  await page.getByRole('button', { name: '取消', exact: true }).click()

  answerToken = speechToken(3)
  await page.getByRole('button', { name: '去哪里', exact: true }).click()
  await listen.click()
  await expect(page.getByText('正在使用设备朗读…')).toBeVisible()
  await expect(page.getByText('朗读凭证已失效，请刷新通知或重新提问。')).toBeVisible()
  assert.equal(await page.evaluate(() => window.localSpeechStops), 2)

  voiceStatus = 200
  let resolveVoice
  delayVoice = new Promise(resolve => { resolveVoice = resolve })
  await input.fill('保留我正在编辑的问题')
  const request = page.waitForRequest('**/voice/transcribe')
  await recordClip()
  await request
  // Update the account before the recognition reply, without waiting for an account-change event.
  await page.evaluate(() => localStorage.setItem('access_token', 'another-synthetic-account'))
  resolveVoice()
  await expect(start).toBeEnabled()
  await expect(input).toHaveValue('保留我正在编辑的问题')
  delayVoice = null
  await page.evaluate(() => window.dispatchEvent(new Event('community-account-changed')))

  voiceStatus = 409
  await recordClip()
  await expect(page.getByRole('button', { name: '查看最新通知' })).toBeVisible()
  await expect(input).toHaveCount(0)
  await page.getByRole('button', { name: '查看最新通知' }).click()
  await page.getByRole('link', { name: '听通知' }).click()
  await page.getByRole('button', { name: '听适老简版' }).click()
  await expect(page.getByText('正在使用设备朗读…')).toBeVisible()
  await expect.poll(() => briefStarts.length).toBe(1)
  assert.equal(briefStarts[0].speech_token, briefToken)
  assert.equal(briefCompletions.length, 0)
  await page.evaluate(() => window.localSpoken.at(-1).onend())
  await expect.poll(() => briefCompletions.length).toBe(1)
  assert.equal(briefCompletions[0].item_id, 'brief-item')
  correctionQueued = true
  await page.getByRole('button', { name: '听适老简版' }).click()
  await expect(page.getByText('正在使用设备朗读…')).toBeVisible()
  assert.equal(await page.evaluate(() => window.localSpoken.at(-1).text), '服务端更正已核验。')
  assert.equal(briefCompletions.length, 1)
  await page.evaluate(() => window.localSpoken.at(-1).onend())
  await expect.poll(() => briefCompletions.length).toBe(2)
  assert.equal(briefCompletions[1].item_id, 'correction-item')
})
