/* Browser acceptance adapter for the official wcc render tree and real Page modules.
 * Only the host controls, recorder and permissions are substituted. API calls use the running community service.
 */
const registered = new Map()
const scope = new URLSearchParams(location.search)
const entry = 'pages/detail/index'
let page
let count = 0
let recording
window.taps = []
window.Page = definition => { page = { ...definition, data: structuredClone(definition.data) } }
window.moduleSources['config'] = 'module.exports = {apiBaseUrl: location.origin}'
function loadModule(name) {
  if (registered.has(name)) return registered.get(name)
  const module = { exports: {} }
  const localRequire = relative => {
    const path = new URL(relative, 'https://local/' + name).pathname.slice(1)
    return loadModule(path)
  }
  Function('require', 'module', 'exports', window.moduleSources[name])(localRequire, module, module.exports)
  registered.set(name, module.exports)
  return module.exports
}
function call(options, upload) {
  const controller = new AbortController()
  const url = new URL(options.url)
  let body
  if (upload) {
    body = new FormData()
    Object.entries(options.formData).forEach(([key, value]) => body.append(key, value))
    const frame = new Uint8Array(288)
    frame.set([255, 243, 136, 196])
    if (window.localRecorderAudio) {
      const clip = Uint8Array.from(atob(window.localRecorderAudio.shift()), ch => ch.charCodeAt(0))
      body.append('audio', new Blob([clip], {type: 'audio/wav'}), 'prerecorded.wav')
    } else body.append('audio', new Blob([frame], {type: 'audio/mpeg'}), 'fixture.mp3')
  } else if (options.method === 'POST') {
    body = JSON.stringify(options.data)
  } else {
    Object.entries(options.data || {}).forEach(([key, val]) => url.searchParams.set(key, val))
  }
  fetch(url, {method: upload ? 'POST' : options.method || 'GET', body,
    headers: {...options.header, ...(!upload && body ? {'Content-Type': 'application/json'} : {})}, signal: controller.signal})
    .then(async res => options.success({statusCode: res.status, data: await res.json()})).catch(options.fail)
  return {abort: () => controller.abort()}
}
window.wx = {
  request: options => call(options, false), uploadFile: options => call(options, true),
  getStorageSync: key => JSON.parse(sessionStorage.getItem('wx:' + key) || 'null'),
  setStorageSync: (key,val) => sessionStorage.setItem('wx:' + key, JSON.stringify(val)),
  ...(window.localSpeechHost ? {createWebAudioContext: () => new AudioContext(),
    base64ToArrayBuffer: value => Uint8Array.from(atob(value), ch => ch.charCodeAt(0)).buffer} : {}),
  requirePrivacyAuthorize: opts => opts.success(), authorize: opts => opts.success(),
  navigateTo: ({url}) => { location.href = toDemoUrl(url) },
  getFileSystemManager: () => ({unlink() {}}),
  getRecorderManager() {
    if (!recording) {
      const events = {}
      recording = {onStart: fn => events.start=fn, onStop: fn => events.stop=fn, onError() {},
        start: () => queueMicrotask(() => events.start()),
        stop: () => queueMicrotask(() => events.stop({tempFilePath: '/fixture.mp3'}))}
    }
    return recording
  },
  pageScrollTo: ({selector}) => document.querySelector(selector)?.scrollIntoView(),
  nextTick: fn => queueMicrotask(fn)
}
if (scope.get('authorized') === '1') wx.setStorageSync('community.voice.notice.v1', true)
const tags = {page:'main', view:'div', button:'button', text:'span', textarea:'textarea', input:'input',
  navigator:'a', label:'label', checkbox:'input', 'checkbox-group':'div', picker:'div'}
function toDemoUrl(url) {
  const separator = url.indexOf('?')
  const path = separator < 0 ? url : url.slice(0, separator)
  const heading = window.localMiniPages?.[path]
  if (heading) return '/__journey/' + heading + (separator < 0 ? '' : url.slice(separator))
  return url.startsWith('/pages/detail/index?') ? '/acceptance?' + url.split('?')[1] : '/'
}
function element(node) {
  if (typeof node !== 'object') return document.createTextNode(String(node))
  const type = (node.tag || '').replace(/^wx-/, '')
  const el = type === 'virtual' ? document.createDocumentFragment() : document.createElement(tags[type] || 'div')
  if (type === 'checkbox') el.type='checkbox'
  if (type === 'textarea') el.addEventListener('click', () =>
    window.taps.push({step: ++count, label: '点入问题输入框'}))
  for (const [key,val] of Object.entries(node.attr || {})) {
    if (key.startsWith('bind')) {
      const kind = key.slice(4)
      el.setAttribute('data-'+kind, val)
      el.addEventListener(({tap:'click',input:'input',change:'change'})[kind] || kind, e => {
        if (kind === 'tap' || (kind === 'change' && type === 'checkbox-group')) {
          window.taps.push({step: ++count, label: el.textContent.trim().replace(/\s+/g,' ')})
        }
        const value = type === 'checkbox-group' ? (e.target.checked ? [e.target.value] : []) : e.target.value
        page[val]({currentTarget: {dataset: {...el.dataset}}, detail: {value}})
      })
    } else if (type === 'navigator' && key === 'url') el.href = toDemoUrl(val)
    else if (key === 'disabled' || key === 'checked') el[key] = Boolean(val)
    else if (key === 'value') el.value = val
    else if (key === 'focus' && val) queueMicrotask(() => el.focus({preventScroll: true}))
    else if (val !== undefined) el.setAttribute(key, val)
  }
  for (const child of node.children || []) el.append(element(child))
  return el
}
const render = $gwx(entry+'.wxml')
loadModule(entry)
page.setData = function(values, callback) {
  const active = document.activeElement
  const editing = active?.tagName === 'TEXTAREA' && active.id
  const caret = editing ? [active.selectionStart, active.selectionEnd] : null
  Object.assign(this.data, values)
  // A host blur updates focus state without removing the button being clicked.
  if (Object.keys(values).length === 1 && 'questionFocused' in values) {
    if (values.questionFocused) document.getElementById('question-text')?.focus({preventScroll:true})
    if (callback) callback()
    return
  }
  document.getElementById('host').replaceChildren(element(render(this.data)))
  const nextField = editing && document.getElementById(editing)
  if (nextField) {
    nextField.focus({preventScroll: true})
    nextField.setSelectionRange(...caret)
  }
  if (callback) callback()
}
page.onLoad?.(Object.fromEntries(scope))
page.onShow?.()
