import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { compileScript, parse } from '@vue/compiler-sfc'
import { createRenderer, h, nextTick, onUnmounted } from 'vue'
import { consumeHelpQuestion, prepareHelp } from '../src/community/residentHelp.mjs'

function loadComponent() {
  const source = readFileSync(new URL('../src/community/ResidentHelp.vue', import.meta.url), 'utf8')
  const { descriptor } = parse(source)
  const { content } = compileScript(descriptor, { id: 'resident-help-session', inlineTemplate: true })
  const module = content.replace(/from ['"]vue['"]/g, 'from ' + JSON.stringify(import.meta.resolve('vue')))
    .replace(/import .* from '(vue-router|\.\/communityApi|\.\/residentHelp\.mjs|\.\/VerifiedSpeech\.vue)'/g, '')
  const bindings = 'const { useRoute, request, stored, accountChanged, consumeHelpQuestion, VerifiedSpeech } = globalThis.residentHelpTest'
  return import('data:text/javascript;base64,' + Buffer.from(bindings + '\n' + module).toString('base64'))
}

function mount(component) {
  const node = (type, text = '') => ({ type, text, children: [], props: {} })
  const remove = child => {
    const list = child.parent?.children
    if (list) list.splice(list.indexOf(child), 1)
  }
  const renderer = createRenderer({
    createElement: node, createText: text => node('#text', text), createComment: () => node('#comment'),
    patchProp: (child, key, previous, value) => { child.props[key] = value },
    insertStaticContent: (text, parent, anchor) => {
      const child = node('#text', text)
      insert(child, parent, anchor)
      return [child, child]
    },
    setText: (child, text) => { child.text = text },
    setElementText: (child, text) => { child.text = text; child.children = [] },
    parentNode: child => child.parent, nextSibling: child => child.parent?.children[child.parent.children.indexOf(child) + 1],
    remove, insert,
  })
  function insert(child, parent, anchor) {
    remove(child)
    const index = anchor ? parent.children.indexOf(anchor) : parent.children.length
    parent.children.splice(index, 0, child)
    child.parent = parent
  }
  const tree = node('root')
  const app = renderer.createApp(component)
  app.component('RouterLink', { render() { return h('a', this.$slots.default?.()) } })
  app.mount(tree)
  return { tree, app }
}

const textOf = node => node.text + node.children.map(textOf).join('')
function find(node, type, label) {
  if (node.type === type && (label === undefined || textOf(node) === label)) return node
  for (const child of node.children) {
    const match = find(child, type, label)
    if (match) return match
  }
}
const flush = async () => { await new Promise(setImmediate); await nextTick() }

test('changing the browser account removes expanded private replies, stops audio and rejects stale results', async t => {
  const requests = []
  const browser = new EventTarget()
  const document = new EventTarget()
  let token = 'elder'
  let playing = false
  let stops = 0
  globalThis.window = browser
  globalThis.document = document
  globalThis.residentHelpTest = {
    useRoute: () => ({ query: {} }),
    accountChanged: 'community-account-changed',
    stored: () => token,
    consumeHelpQuestion: () => '',
    request: (path, options) => new Promise(resolve => requests.push({ path, ...options, token: options.accessToken, resolve })),
    VerifiedSpeech: {
      props: ['label', 'requestPart'],
      setup(props) {
        onUnmounted(() => { if (playing) { playing = false; stops += 1 } })
        return () => h('button', { onClick() { playing = true } }, props.label)
      },
    },
  }
  let app
  t.after(() => {
    app?.unmount()
    delete globalThis.window
    delete globalThis.document
    delete globalThis.residentHelpTest
  })
  const { default: component } = await loadComponent()
  const mounted = mount(component)
  const { tree } = mounted
  app = mounted.app
  const elder = {
    id: 'elder-help', direction: 'sent', recipient: 'staff', state: 'claimed',
    purpose: 'exam_registration', notice_title: '体检报名', notice_id: 6, reply: '已查到您的体检报名。',
  }
  requests[0].resolve([elder])
  await flush()
  const details = find(tree, 'details')
  details.props.open = true
  assert.match(textOf(details), /已查到您的体检报名/)
  find(tree, 'button', '听社区回复').props.onClick()
  find(tree, 'button', '刷新消息').props.onClick()
  assert.equal(requests.at(-1).token, 'elder')
  const delayed = requests.at(-1)
  token = 'family'
  const event = new Event('storage')
  Object.defineProperty(event, 'key', { value: 'access_token' })
  browser.dispatchEvent(event)
  await flush()
  assert.equal(delayed.signal.aborted, true)
  assert.equal(playing, false)
  assert.equal(stops, 1)
  assert.equal(find(tree, 'details'), undefined)
  assert.doesNotMatch(textOf(tree), /已查到您的体检报名/)
  const family = requests.at(-1)
  assert.equal(family.token, 'family')
  family.resolve([{ id: 'family-help', direction: 'received', recipient: 'family', notice_title: '家属自己的求助', notice_id: 7 }])
  delayed.resolve([elder])
  await flush()
  assert.match(textOf(tree), /家属自己的求助/)
  assert.doesNotMatch(textOf(tree), /体检报名/)

  token = 'another'
  browser.dispatchEvent(new Event('focus'))
  await flush()
  assert.equal(requests.at(-1).token, 'another')
  assert.doesNotMatch(textOf(tree), /家属自己的求助/)

  token = null
  browser.dispatchEvent(new Event('community-account-changed'))
  await flush()
  assert.match(textOf(tree), /登录社区账号/)
  assert.doesNotMatch(textOf(tree), /家属自己的求助/)
})

test('a staged question is only consumed by the account that entered it', () => {
  prepareHelp(6, '老人的问题', 'elder')
  assert.equal(consumeHelpQuestion('6', 'family'), '')
  prepareHelp(6, '家属的问题', 'family')
  assert.equal(consumeHelpQuestion('7', 'family'), '')
  assert.equal(consumeHelpQuestion('6', 'family'), '家属的问题')
})
