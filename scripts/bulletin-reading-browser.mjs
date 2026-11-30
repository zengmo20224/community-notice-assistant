import assert from 'node:assert/strict'
import { chromium } from 'playwright'

const origin = process.env.COMMUNITY_WEB_URL || 'http://127.0.0.1:8767'
const browser = await chromium.launch({ channel: 'msedge' })
try {
  const page = await browser.newPage({ locale: 'zh-CN' })
  const renderErrors = []
  const listeningRequests = []
  page.on('request', request => {
    if (/\/api\/(?:me\/)?listening\/|\/senior-brief(?:\?|$)|\/voice\/synthesize/.test(request.url())) {
      listeningRequests.push(new URL(request.url()).pathname)
    }
  })
  async function checkStandardView() {
    assert.equal(await page.locator('.bulletin-summary, .bulletin-listen, #verified-notice-playback, .article-original-player').count(), 0)
    assert.equal(await page.getByRole('heading', { name: /^(通知摘要|适老简版)$/ }).count(), 0)
    assert.equal(await page.getByText(/^(去听通知|听通知原文|展开完整摘要|查看摘要)$/).count(), 0)
  }
  page.on('pageerror', error => renderErrors.push(error.message))
  page.on('console', message => {
    if (message.type() === 'error' && /TypeError|render function|unmount/i.test(message.text())) {
      renderErrors.push(message.text())
    }
  })
  for (const width of [320, 390, 768, 1360]) {
    await page.setViewportSize({ width, height: 844 })
    await page.goto(origin)
    const navigation = page.getByRole('navigation', { name: '居民导航' })
    const family = navigation.getByRole('link', { name: '转告家人', exact: true })
    await family.waitFor({ timeout: 4000 })
    const items = page.locator('main a[href^="/notices/"]:not([href*="#"])')
    await items.first().waitFor()
    const first = await items.first().boundingBox()
    assert.ok(first && first.y + first.height <= 844, '首条公告标题应在首屏看全')
    if (width >= 768 && await items.count() > 1) {
      const second = await items.nth(1).boundingBox()
      assert.ok(second && second.y + second.height <= 844, '桌面首屏应能比较两条公告')
    }
    await checkStandardView()
    const exams = items.filter({ hasText: /体检/ })
    const exam = await exams.count() ? exams.first() : items.first()
    const title = await exam.innerText()
    await exam.click()
    await page.getByRole('heading', { name: title, exact: true }).waitFor()
    await page.locator('.paragraphs li[id]').first().waitFor()
    await checkStandardView()
    await page.getByRole('link', { name: '问这件事', exact: true }).click()
    await page.waitForFunction(() => document.activeElement?.id === 'question-heading')

    await family.click()
    await page.getByRole('heading', { name: '家庭关注', exact: true }).waitFor()
    await page.getByRole('button', { name: '放大文字' }).click()
    await page.reload()
    await page.locator('.community.large-text').waitFor()
    const fits = await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)
    assert.ok(fits, width + 'px 放大文字后不应出现横向滚动')
    await page.getByRole('button', { name: '还原字号' }).click()
    await page.getByRole('contentinfo').getByRole('link', { name: '工作人员入口' }).click()
    await page.getByRole('heading', { name: '工作人员登录' }).waitFor()
  }
  assert.deepEqual(renderErrors, [], '标准版页面应正常切换')
  assert.deepEqual(listeningRequests, [], '阅读标准版公告不应加载语音和适老简版')
  console.log('标准版列表、原文直读、文字提问、家庭关注和字号记忆通过四种宽度验证')
} finally {
  await browser.close()
}
