export const speechRate = 16000
export const maxSpeechSamples = speechRate * 30
export const maxRecordingBytes = 2_250_000

export function dictationScope(notice) {
  const id = String(notice?.id ?? '')
  const version = String(notice?.version ?? '')
  const signature = notice?.sources_signature
  if (!/^[1-9]\d{0,18}$/.test(id) || !/^[1-9]\d{0,18}$/.test(version) ||
      typeof signature !== 'string' || !/^[a-f0-9]{64}$/.test(signature)) return null
  return { id, version, signature }
}

export function encodeSpeech(samples, Mp3Encoder) {
  if (samples.length < speechRate / 4 || samples.length > maxSpeechSamples) {
    throw new Error('录音时间不合适，请重新说一遍。也可以打字或选快捷问题。')
  }
  const encoder = new Mp3Encoder(1, speechRate, 48)
  const frame = new Int16Array(576)
  const parts = []
  for (let offset = 0; offset < samples.length; offset += frame.length) {
    const length = Math.min(frame.length, samples.length - offset)
    for (let index = 0; index < length; index++) {
      const value = Math.max(-1, Math.min(1, samples[offset + index]))
      frame[index] = value * (value < 0 ? 32768 : 32767)
    }
    parts.push(encoder.encodeBuffer(frame.subarray(0, length)))
  }
  parts.push(encoder.flush())
  return new Blob(parts, { type: 'audio/mpeg' })
}

export async function decodeRecording(audio, OfflineContext) {
  const decoder = new OfflineContext(1, 1, speechRate)
  const decoded = await decoder.decodeAudioData(await audio.arrayBuffer())
  // Limit the decoded duration, including the final chunk emitted by MediaRecorder.
  const length = Math.min(decoded.length, maxSpeechSamples)
  if (decoded.numberOfChannels === 1) return decoded.getChannelData(0).subarray(0, length)
  const mixer = new OfflineContext(1, length, speechRate)
  const source = mixer.createBufferSource()
  source.buffer = decoded
  source.connect(mixer.destination)
  source.start()
  return (await mixer.startRendering()).getChannelData(0)
}

export async function transcribeRecording(fetchAudio, scope, audio, signal) {
  if (!audio.size || audio.size > maxRecordingBytes || audio.type !== 'audio/mpeg') {
    throw new Error('录音文件无法识别，请重新录制。也可以打字或选快捷问题。')
  }
  const body = new FormData()
  body.append('audio', audio, 'recording.mp3')
  body.append('version', scope.version)
  body.append('sources_signature', scope.signature)
  const response = await fetchAudio('/api/notices/' + scope.id + '/voice/transcribe', {
    method: 'POST', body, signal, cache: 'no-store',
  })
  if ([404, 409, 410].includes(response.status)) {
    throw Object.assign(new Error('通知有更新，请刷新后重新录音。'), { status: response.status })
  }
  if (response.status === 422) throw new Error('没听清这段录音。请再说一遍，也可以打字或选快捷问题。')
  const result = await response.json().catch(() => null)
  if (!response.ok || result?.success !== true) {
    throw new Error('语音识别暂不可用。您可以打字或选快捷问题。')
  }
  const text = typeof result.data?.text === 'string' ? result.data.text.trim() : ''
  if (!text) throw new Error('没听清这段录音。请再说一遍，也可以打字或选快捷问题。')
  if (text.length > 500) throw new Error('这段话太长，请只说一个简短的问题。也可以打字或选快捷问题。')
  return { text, auto_submit: result.data?.auto_submit === true }
}

// A pause detector is for stopping the microphone, not for assessing ASR accuracy.
export function recordingPause(state, rms, elapsedMs) {
  const audible = Number.isFinite(rms) && rms >= 0.025
  const speechMs = state.speechMs + (audible ? elapsedMs : 0)
  const silenceMs = audible || speechMs < 300 ? 0 : state.silenceMs + elapsedMs
  return { speechMs, silenceMs, done: speechMs >= 300 && silenceMs >= 1500 }
}

export function voiceFollowupDisposition(result, followup) {
  const text = typeof result?.text === 'string' ? result.text.trim() : ''
  // Confidence is a backend assertion, never inferred from punctuation.
  return followup && result?.auto_submit === true && text.length >= 4 && text.length <= 500 ? 'submit' : 'confirm'
}

export function ambiguousVoiceBuilding(question, chosen = '') {
  const pattern = /[0-9零〇一二两三四五六七八九十百]+\s*(?:号\s*)?[楼栋]/g
  const mentions = [...new Set(question.normalize('NFKC').match(pattern) || [])]
  return mentions.length > 1 || Boolean(chosen && mentions.length && !mentions.includes(chosen))
}
