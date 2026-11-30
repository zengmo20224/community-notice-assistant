import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const read = path => readFileSync(new URL('../src/' + path, import.meta.url), 'utf8')
const css = name => read('community/' + name + '.css')

test('the app loads one semantic palette for every route', () => {
  assert.match(read('main.js'), /import ['"]\.\/community\/palette\.css['"]/)
  const palette = css('palette')
  const colors = {
    'page-background': '#f7f8f5',
    'senior-background': '#faf8f2',
    surface: '#ffffff',
    'text-color': '#203344',
    'action-color': '#205f78',
    'reminder-background': '#fff1d6',
    'reminder-text': '#754514',
    'correction-color': '#963f32'
  }
  for (const [name, color] of Object.entries(colors)) {
    assert.match(palette, new RegExp('--' + name + ': ' + color + ';', 'i'))
  }
  assert.match(css('community'), /--blue: var\(--action-color\)/)
  assert.match(css('site-shell'), /--paper: var\(--senior-background\)/)
  assert.doesNotMatch(css('article-refinement'), /--(?:ink|paper|blue):/)
  assert.doesNotMatch(css('staff-design'), /--(?:ink|paper|blue):/)
})

test('notice correction, unread reminder and primary action use their own semantic colors', () => {
  assert.match(css('bulletin-list'), /\.bulletin-mark\.correction-tag[^}]+var\(--correction-color\)/)
  assert.match(css('community'), /\.unread-tag[^}]+var\(--reminder-text\)/)
  assert.match(css('community'), /\.error[^}]+var\(--correction-color\)/)
  assert.match(css('senior-notice'), /\.senior-notice-primary[^}]+var\(--notice-blue\)/)
})
