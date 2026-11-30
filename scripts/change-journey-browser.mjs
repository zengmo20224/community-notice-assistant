import { join } from 'node:path'
import { expect } from '@playwright/test'

const THREE = '3号楼'
const FOUR = '4号楼'
const EAST = '请从东门进入'
const NORTH = '请从北门进入'

async function withPage(browser, base, size, path, run, token) {
  const [width, height] = size
  const context = await browser.newContext({ viewport: { width, height }, locale: 'zh-CN' })
  try {
    await context.route('**/*', route => route.request().url().startsWith(base + '/') ? route.continue() : route.abort())
    if (token) await context.addInitScript(value => localStorage.setItem('access_token', value), token)
    const page = await context.newPage()
    await page.goto(base + path)
    await run(page)
  } finally {
    await context.close()
  }
}

export async function checkManualFollow(browser, base, token, evidence) {
  await withPage(browser, base, [1320, 1000], '/notices/6', async page => {
    await page.getByText('关注此事项，转告家人', { exact: true }).click()
    await page.getByLabel('关注楼栋').fill('３ 号楼')
    await page.getByRole('button', { name: '关注此事项', exact: true }).click()
    await expect(page.getByText('已关注 3号楼')).toBeVisible()
    await page.getByRole('link', { name: '查看家庭关注' }).click()
    const entry = page.getByRole('article').filter({ hasText: THREE })
    await expect(entry).toContainText(EAST)
    await entry.screenshot({ path: join(evidence, '家属-手填楼栋继承原安排.png') })
    await entry.getByRole('button', { name: '取消关注' }).click()
    await expect(page.getByText('还没有关注')).toBeVisible()
  }, token)
}

export async function screenshotFamily(browser, base, token, evidence, phase) {
  await withPage(browser, base, [1320, 1000], '/me/family-follows', async page => {
    const three = page.getByRole('article').filter({ hasText: THREE })
    const four = page.getByRole('article').filter({ hasText: FOUR })
    await expect(three.getByText('安排有变化，待重新转告')).toBeVisible()
    await expect(four.getByText('已转告')).toBeVisible()
    await expect(four.getByText(EAST)).toBeVisible()
    if (phase === '入口更正') {
      await expect(three.getByText(NORTH)).toBeVisible()
    } else {
      await expect(three.getByText(/暂(?:停|缓)办理/).first()).toBeVisible()
      await expect(three.getByText('办理时间和地点请以正式办理状态为准。').first()).toBeVisible()
      await expect(three.getByText('恢复办理').first()).toBeVisible()
      await expect(three.getByText('改期').first()).toBeVisible()
    }
    await page.screenshot({ path: join(evidence, '家属-' + phase + '.png'), fullPage: true })
  }, token)
}

export async function screenshotCheckpoints(browser, base, evidence) {
  await withPage(browser, base, [1120, 1030], '/notices/6', async page => {
    const panel = page.getByRole('region', { name: '当前办理指引' })
    await panel.getByLabel('要查哪一栋？').selectOption(THREE)
    await expect(panel.getByText('地点 · 已更正')).toBeVisible()
    const materials = panel.locator('li').filter({ hasText: '携带材料' })
    await expect(materials).toContainText('身份证原件')
    await expect(materials).toContainText('体检登记表')
    await expect(materials).not.toContainText('已更正')
    await panel.screenshot({ path: join(evidence, '居民-地点更正和材料.png') })
  })
}

export async function screenshotResident(browser, base, evidence, citation) {
  await withPage(browser, base, [1120, 930], '/notices/6', async page => {
    const panel = page.getByRole('region', { name: '当前办理指引' })
    await panel.getByLabel('要查哪一栋？').selectOption(THREE)
    await page.getByLabel('你的问题').fill('3号楼长者体检还能去吗？')
    await page.getByRole('button', { name: '发送问题', exact: true }).click()
    const answer = page.locator('.answer')
    await expect(answer).toContainText('所查条件 3号楼')
    await expect(answer).toContainText('暂停办理')
    const source = answer.getByRole('link', { name: new RegExp('第 ' + citation.paragraph + ' 段') })
    await expect(source).toHaveAttribute('href', new RegExp('/notices/' + citation.notice_id))
    await expect(answer.locator('blockquote')).toContainText('长者体检暂停办理')
    await answer.screenshot({ path: join(evidence, '居民-暂停答复和原文.png') })
    await source.click()
    const paragraph = '#notice-' + citation.notice_id + '-' + citation.version + '-paragraph-' + citation.paragraph
    await expect(page.locator(paragraph)).toContainText(citation.text)
  })
}
