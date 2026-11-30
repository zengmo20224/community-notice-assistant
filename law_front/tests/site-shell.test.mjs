import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const shell = readFileSync(new URL('../src/community/CommunityShell.vue', import.meta.url), 'utf8')
const routes = readFileSync(new URL('../src/router/index.js', import.meta.url), 'utf8')

test('resident navigation exposes the notice board, saved family items and help inbox on all viewport sizes', () => {
  assert.match(shell, /<nav[^>]+aria-label="居民导航"/)
  for (const path of ['/', '/me/family-follows', '/me/help']) {
    assert.ok(shell.includes('to="' + path + '"'))
    assert.ok(routes.includes("path: '" + path + "'"))
  }
})

test('large print and both keyboard jump targets remain available in the shared shell', () => {
  assert.match(shell, /:aria-pressed="largeText"/)
  assert.match(shell, /href="#community-main"/)
  assert.match(shell, /id="community-main"[^>]*tabindex="-1"/)
  assert.match(shell, /ref="masthead"[^>]*tabindex="-1"/)
})

