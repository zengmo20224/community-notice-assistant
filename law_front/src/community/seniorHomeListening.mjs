import { initialBrief } from './seniorNoticeState.mjs'

export function nextNotice(queue, passed) {
  return queue.find(item => !passed.has(item.item_id)) || null
}

const canReadBrief = proof => proof.status === 'approved' || proof.speech_mode === 'source_fallback'
const updated = () => Object.assign(new Error('这条通知已更新，请重新读取。'), { status: 409 })

export function listeningService(request, history) {
  async function keepCompletedNotice(item, signal) {
    try {
      const notice = await request('/api/notices/' + item.notice_id, { signal })
      return notice.id === item.notice_id && notice.version === item.version
    } catch (failure) {
      if ([404, 410].includes(failure.status)) return false
      throw failure
    }
  }

  function queue(account, building, signal, replay = false) {
    if (account) {
      const params = new URLSearchParams({ building })
      if (replay) {
        params.set('includeCompleted', 'true')
        params.set('replayFull', 'true')
      }
      return request('/api/me/listening/queue?' + params, { accessToken: account, signal })
    }
    const data = replay ? { building, replayFull: true } : history.queueData(building)
    return request('/api/listening/queue', { method: 'POST', data, signal })
  }

  async function prepare(selected, account, replay, signal) {
    const find = rows => rows.find(item => item.notice_id === selected.notice_id)
    const building = selected.building || ''
    const unread = await queue(account, building, signal)
    let item = find(unread)
    const isReplay = replay && !item
    if (isReplay) item = find(await queue(account, building, signal, true))
    if (!item) throw updated()
    const normal = item.speech_mode === 'normal'
    let proof = normal
      ? await request('/api/notices/' + item.notice_id + '/senior-brief', { signal })
      : await request('/api/listening/speech', { method: 'POST', data: { token: item.token, allow_current_brief: true }, signal })
    if (normal && (proof.id !== item.notice_id || proof.version !== item.version || !canReadBrief(proof)))
      throw updated()
    if (normal) proof = initialBrief(proof)
    return { item, token: proof.speech_token, noticeId: proof.speech_notice_id || item.notice_id, normal: normal || proof.current_brief === true, replay: isReplay }
  }

  async function start(prepared, account, signal) {
    const { item, token, normal, replay } = prepared
    if (replay) return
    if (normal) {
      if (!token) throw updated()
      const data = { notice_id: item.notice_id, building: item.building || '', speech_token: token }
      const path = account ? '/api/me/listening/brief-start' : '/api/listening/brief-start'
      const result = await request(path, { accessToken: account, method: 'POST', data, signal })
      if (!account && !signal?.aborted) history.markStarted(result)
      return
    }
    if (account) {
      const data = { token: item.token, item_id: item.item_id }
      await request('/api/me/listening/start', { accessToken: account, method: 'POST', data, signal })
    } else {
      history.markStarted(item)
    }
  }

  async function complete(prepared, account, signal) {
    const { item, replay } = prepared
    if (replay || signal?.aborted) return
    if (!account) {
      const fresh = await queue(account, item.building || '', signal)
      if (signal?.aborted) return
      const current = fresh.find(entry => entry.notice_id === item.notice_id)
      if (current?.item_id !== item.item_id || current.receipt_key !== item.receipt_key) throw updated()
      history.markCompleted(item)
      return
    }
    const data = { token: item.token, item_id: item.item_id }
    await request('/api/me/listening/complete', { accessToken: account, method: 'POST', data, signal })
  }

  async function readPart(prepared, part, signal) {
    if (!prepared.token) throw new Error('暂时无法播放语音，请看通知。')
    const data = { speech_token: prepared.token, part, ...(part === 0 ? { allow_device_fallback: true } : {}) }
    const result = await request('/api/notices/' + prepared.noticeId + '/voice/synthesize', {
      method: 'POST', data, signal,
    })
    if (part === 0 && typeof result?.device_text === 'string' && result.device_text.trim()) {
      return { ...result, deviceToken: prepared.token }
    }
    return result
  }

  return { queue, prepare, start, complete, readPart, keepCompletedNotice }
}

export function localChineseVoice(browser) {
  if (!browser.SpeechSynthesisUtterance) return undefined
  const voices = browser.speechSynthesis?.getVoices()
    .filter(voice => voice.localService && /^zh(?:[-_]|$)/i.test(voice.lang)) ?? []
  return voices.find(option => /^zh[-_]CN$/i.test(option.lang)) ?? voices[0]
}

export function offlineChinesePlayback(browser, text, events, voice = localChineseVoice(browser)) {
  if (!voice) throw new Error('这台设备暂时无法朗读中文。您可以看通知。')
  const synth = browser.speechSynthesis
  const VoiceLine = browser.SpeechSynthesisUtterance

  const sentences = text.match(/[^。！？；\n]+[。！？；\n]*/gu) ?? []
  const chunks = sentences.flatMap(sentence => sentence.match(/[\s\S]{1,120}/gu) ?? [])
  if (!chunks.length) throw new Error('这条通知暂时没有可朗读的内容。您可以看通知。')
  let running = true
  let started = false
  let line
  let timeout

  function stop() {
    if (!running) return
    running = false
    clearTimeout(timeout)
    synth.cancel()
  }

  function fail() {
    stop()
    events.error(new Error('没有成功播放。请重试，或看通知。'))
  }

  function play(index) {
    const utterance = new VoiceLine(chunks[index])
    line = utterance
    utterance.voice = voice
    utterance.lang = voice.lang
    utterance.rate = 0.9
    const current = () => running && line === utterance
    let began = false
    utterance.onstart = () => {
      if (!current()) return
      began = true
      if (started) return
      started = true
      events.start()
    }
    utterance.onend = () => {
      if (!current()) return
      clearTimeout(timeout)
      if (!began) return fail()
      if (index + 1 < chunks.length) return play(index + 1)
      running = false
      events.complete()
    }
    utterance.onerror = () => { if (current()) fail() }
    if (browser.setTimeout) timeout = browser.setTimeout(fail, 5000 + chunks[index].length * 800)
    try {
      synth.speak(utterance)
    } catch {
      fail()
    }
  }

  play(0)
  return stop
}
