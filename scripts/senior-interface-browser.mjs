import assert from 'node:assert/strict'
import { chromium } from 'playwright'

const origin = process.env.COMMUNITY_WEB_URL || 'http://127.0.0.1:8767'
const browser = await chromium.launch({ channel: 'msedge' })
try {
  const page = await browser.newPage({ locale: 'zh-CN' })
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  for (const width of [320, 390, 768, 1360]) {
    await page.setViewportSize({ width, height: 844 })
    await page.goto(origin)
    await page.getByRole('button', { name: '进入长辈版' }).click()
    await page.getByRole('button', { name: '听通知', exact: true }).waitFor()
    assert.equal(new URL(page.url()).pathname, '/senior')
    assert.equal(await page.getByRole('searchbox').count(), 0)
    for (const element of [page.getByRole('button', { name: '听通知', exact: true }), page.getByRole('link', { name: '问社区', exact: true })]) {
      const box = await element.boundingBox()
      assert.ok(box && box.height >= 48 && box.y + box.height <= 844, '核心动作应在首屏，且方便触碰')
    }
    await page.goto(origin + '/')
    await page.locator('.senior-area').waitFor()
    await page.getByText('找其他通知', { exact: true }).click()
    const exam = page.locator('.senior-archive').getByRole('link', { name: /体检/ }).first()
    const noticePath = await exam.getAttribute('href')
    await exam.click()
    await page.getByRole('heading', { name: /体检/ }).first().waitFor()
    await page.getByRole('link', { name: '问这件事', exact: true }).first().click()
    await page.getByRole('button', { name: '要带什么', exact: true }).waitFor()
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), '问答页不应横向溢出')
    await page.getByRole('link', { name: '找人帮忙', exact: true }).first().click()
    await page.getByRole('link', { name: '登录社区账号', exact: true }).click()
    await page.locator('.senior-area').getByRole('heading', { name: '我的账号' }).waitFor()
    await page.goto(origin + noticePath)
    await page.getByRole('button', { name: '切换到标准版' }).click()
    await page.waitForURL(origin + noticePath.replace('/senior', ''))
    await page.getByRole('link', { name: '公告首页' }).click()
    await page.getByRole('searchbox').waitFor()
    await page.reload()
    await page.getByRole('searchbox').waitFor()
  }
  assert.deepEqual(errors, [])
  console.log('四种宽度通过：独立长辈首页、收听和追问入口、查找体检通知、求助与登录、同通知切换及偏好记忆')
} finally {
  await browser.close()
}
