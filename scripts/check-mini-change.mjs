import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, readFileSync, readdirSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { chromium, expect } from '@playwright/test'

function readStyle(file, parents = []) {
  if (!existsSync(file)) return ''
  assert.ok(!parents.includes(file), 'WXSS 存在循环导入：' + file)
  return readFileSync(file, 'utf8').replace(/@import\s+["']([^"']+)["']\s*;/g, (_, imported) =>
    readStyle(resolve(dirname(file), imported), [...parents, file]))
}

export async function openMiniHome({ base, workspace, root, browser, pages = { home: 'pages/home/index' } }) {
  assert.match(base, /^http:\/\/127\.0\.0\.1:\d+$/)
  assert.ok(!base.endsWith(':8765'), 'Use the isolated journey server')
  const mini = join(root, 'miniprogram')
  const compiler = process.env.WECHAT_WCC ||
    'E:/微信web开发者工具/code/package.nw/node_modules/wcc-exec/wcc.exe'
  const common = readdirSync(join(mini, 'lib')).filter(name => name.endsWith('.js')).map(name => 'lib/' + name)
  const adapter = readFileSync(join(root, 'scripts/senior-journey-render.js'), 'utf8')
  const page = await browser.newPage({ viewport: { width: 390, height: 844 }, hasTouch: true })
  await page.route('**/*', route => route.request().url().startsWith(base + '/') ? route.continue() : route.abort())
  for (const [name, entry] of Object.entries(pages)) {
    const compiled = join(workspace, 'mini-' + name + '.js')
    execFileSync(compiler, ['-o', compiled, entry + '.wxml'], { cwd: mini, windowsHide: true })
    const modules = Object.fromEntries([...common, entry + '.js'].map(source => [
      source.slice(0, -3), readFileSync(join(mini, source), 'utf8').replace(/^\uFEFF/, ''),
    ]))
    const style = join(mini, entry + '.wxss')
    let css = readStyle(join(mini, 'app.wxss')) + readStyle(style)
    css = css.replace(/([\d.]+)rpx/g, (_, value) => Number(value) * .52 + 'px').replaceAll('page {', 'body {')
    const path = base + '/__journey/' + name
    await page.route(path + '*', route => route.fulfill({
      contentType: 'text/html; charset=utf-8',
      body: '<meta charset="utf-8"><meta name="viewport" content="width=device-width"><style>' + css +
        'span{display:inline-block} body{margin:0}button,input{font:inherit}</style>' +
        '<div id="host"></div><script src="' + name + '-render.js"></script><script src="' + name + '-bundle.js"></script>',
    }))
    await page.route(path + '-render.js', route => route.fulfill({
      contentType: 'application/javascript', body: readFileSync(compiled),
    }))
    await page.route(path + '-bundle.js', route => route.fulfill({
      contentType: 'application/javascript',
      body: 'window.moduleSources=' + JSON.stringify(modules) + ';' +
        adapter.replace("const entry = 'pages/detail/index'", 'const entry = ' + JSON.stringify(entry)),
    }))
  }
  return page
}

export async function checkMiniChange(options) {
  const {base,evidence} = options
  const browser = await chromium.launch({channel:'msedge'})
  try {
    const page = await openMiniHome({...options,browser})
    await page.goto(base + '/__journey/home')
    const panel = page.locator('.featured-listen')
    await expect(panel).toContainText('体检')
    await page.getByRole('button', { name: '听通知', exact: true }).click()
    await page.getByRole('button', { name: '3号楼', exact: true }).click()
    await expect(panel).toContainText('暂停')
    await expect(panel).not.toContainText('北门')
    await expect(panel).not.toContainText('东门')
    await expect(panel.locator('a').filter({ hasText: '原文第' }).first()).toBeVisible()
    await page.screenshot({ path: join(evidence, '老人首页-3号楼暂停.png'), fullPage: true })
  } finally {
    await browser.close()
  }
  console.log('微信 WXML 编译页验证通过：首页点听通知、选3号楼，共2次，显示暂停、可查依据，未显示旧入口。')
}
