const SAMPLE_RATE = 16000
const MAX_BYTES = SAMPLE_RATE * 2 * 30
const FRAME_SIZE = 3
const SPEECH_MS = 300
const SILENCE_MS = 1200

function pcmView(buffer) {
  try {
    return ArrayBuffer.isView(buffer) ? new DataView(buffer.buffer, buffer.byteOffset, buffer.byteLength) : new DataView(buffer)
  } catch { return null }
}

function validPcm(buffer) {
  const view = pcmView(buffer)
  return Boolean(view && view.byteLength > 0 && view.byteLength <= MAX_BYTES && view.byteLength % 2 === 0)
}

function initialVad() {
  return { speechMs: 0, gapMs: 0, heard: false, silenceMs: 0, floor: 35, calibration: [] }
}

function frameRms(buffer) {
  const data = pcmView(buffer)
  const samples = data.byteLength / 2
  let squares = 0, sum = 0
  for (let i = 0; i < data.byteLength; i += 2) {
    const value = data.getInt16(i, true)
    squares += value ** 2
    sum += value
  }
  return Math.sqrt(Math.max(0, squares / samples - (sum / samples) ** 2))
}

function detectFrame(previous, buffer) {
  if (!validPcm(buffer)) return { ...previous, speechMs: 0, gapMs: 0, silenceMs: 0 }
  const ms = buffer.byteLength / 2 / SAMPLE_RATE * 1000
  const rms = frameRms(buffer)
  // Observe the opening moderate-volume background. Distinct loud speech is
  // eligible immediately; a stable sound cannot itself qualify on calibration.
  let { floor, calibration } = previous
  if (calibration.length < 3 && rms < 1200 && previous.speechMs === 0 && !previous.heard) {
    calibration = [...calibration, rms]
    floor = Math.max(35, Math.min(...calibration))
    return { ...previous, calibration, floor }
  }
  const voiced = rms >= Math.max(150, floor * 1.7 + 45)
  const gapMs = voiced ? 0 : previous.gapMs + ms
  const speechMs = voiced ? previous.speechMs + ms : gapMs > 350 ? 0 : previous.speechMs
  const heard = previous.heard || speechMs >= SPEECH_MS
  const silenceMs = heard && !voiced ? previous.silenceMs + ms : 0
  return { speechMs, gapMs, heard, silenceMs, floor, calibration }
}

function hasAudio(buffer) {
  const data = pcmView(buffer)
  let audible = 0
  for (let i = 0; i < data.byteLength; i += 2) {
    if (Math.abs(data.getInt16(i, true)) >= 64 && ++audible >= 160) return true
  }
  return false
}

function wavBuffer(pcm) {
  // Manual stop and uncertain clips remain available to ASR. Locally reject
  // only digital/near silence, using the same minimum as the server.
  if (!validPcm(pcm) || !hasAudio(pcm)) throw new Error('刚才没听清，请再说一次，或直接打字。')
  const wav = new ArrayBuffer(44 + pcm.byteLength)
  const header = new DataView(wav)
  header.setUint32(0, 0x52494646) // RIFF
  header.setUint32(4, wav.byteLength - 8, true)
  header.setUint32(8, 0x57415645) // WAVE
  header.setUint32(12, 0x666d7420) // fmt
  header.setUint32(16, 16, true)
  header.setUint16(20, 1, true)
  header.setUint16(22, 1, true)
  header.setUint32(24, SAMPLE_RATE, true)
  header.setUint32(28, SAMPLE_RATE * 2, true)
  header.setUint16(32, 2, true)
  header.setUint16(34, 16, true)
  header.setUint32(36, 0x64617461) // data
  header.setUint32(40, pcm.byteLength, true)
  const view = pcmView(pcm)
  new Uint8Array(wav, 44).set(new Uint8Array(view.buffer, view.byteOffset, view.byteLength))
  return wav
}

module.exports = { initialVad, validPcm, detectFrame, wavBuffer, FRAME_SIZE, SILENCE_MS }
