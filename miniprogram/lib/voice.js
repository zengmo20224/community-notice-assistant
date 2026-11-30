const { initialVad, validPcm, detectFrame, wavBuffer, FRAME_SIZE, SILENCE_MS } = require('./voice-autoend')
let recordingNumber = 0
const recordingOptions = {
  duration: 30000, numberOfChannels: 1, sampleRate: 16000, format: 'mp3', encodeBitRate: 48000,
}

class Recorder {
  constructor(manager, remove, api) {
    this.manager = manager
    this.remove = remove
    this.api = api
    this.frameSupported = false
    try {
      if (typeof manager.onFrameRecorded === 'function') {
        manager.onFrameRecorded(frame => this.observeFrame(frame))
        this.frameSupported = true
      }
    } catch { /* Older recorder implementations may not support frames. */ }
    manager.onStart(() => {
      const job = this.job
      if (!job) return
      job.started = true
      if (job.stopping) manager.stop()
      else job.state('recording')
    })
    manager.onStop(({ tempFilePath }) => {
      const job = this.job
      this.job = null
      clearTimeout(this.frameTimer)
      if (job) job.state('idle')
      if (job && !job.discard && tempFilePath) {
        if (job.pcm && !job.manualStop && !job.vad.heard) {
          remove(tempFilePath)
          job.error('刚才没听清，请再说一次，或直接打字。')
        } else if (job.pcm) this.convertPcm(job, tempFilePath)
        else job.file(tempFilePath)
      }
      else {
        if (tempFilePath) remove(tempFilePath)
        job?.discarded?.()
      }
    })
    manager.onError(() => {
      const job = this.job
      this.job = null
      clearTimeout(this.frameTimer)
      if (!job) return
      job.state('idle')
      if (job.discard) job.discarded?.()
      else job.error('录音失败。请检查微信的麦克风权限，或直接打字提问。')
    })
    if (manager.onInterruptionBegin) manager.onInterruptionBegin(() => this.finish(true))
  }

  observeFrame({ frameBuffer, isLastFrame } = {}) {
    const job = this.job
    if (!job?.pcm || !job.started || job.stopping || isLastFrame) return
    if (!validPcm(frameBuffer)) {
      this.degradeFrames()
      return
    }
    const vad = detectFrame(job.vad, frameBuffer)
    this.job = { ...job, vad, frameReady: true }
    if (!job.frameReady) job.autoEndAvailable?.(true)
    clearTimeout(this.frameTimer)
    this.frameTimer = setTimeout(() => this.degradeFrames(), 1400)
    if (vad.heard && vad.silenceMs >= SILENCE_MS) this.finish(false, undefined, true)
  }

  degradeFrames() {
    clearTimeout(this.frameTimer)
    const job = this.job
    if (!job?.pcm || job.stopping) return
    this.job = { ...job, frameReady: false, vad: initialVad() }
    if (job.frameReady) job.autoEndAvailable?.(false)
  }

  pcmFileSystem() {
    if (!this.frameSupported || !this.api?.env?.USER_DATA_PATH || !this.api.getFileSystemManager) return null
    try {
      const fs = this.api.getFileSystemManager()
      return typeof fs.readFileSync === 'function' && typeof fs.writeFileSync === 'function' ? fs : null
    } catch { return null }
  }

  convertPcm(job, rawPath) {
    const path = this.api.env.USER_DATA_PATH + '/community-recording-' + Date.now() + '-' + (++recordingNumber) + '.wav'
    let wrote = false
    try {
      const wav = wavBuffer(job.pcm.readFileSync(rawPath))
      wrote = true
      job.pcm.writeFileSync(path, wav)
    } catch (error) {
      if (wrote) this.remove(path)
      job.error(error.message?.includes('没听清') ? error.message : '录音无法读取，请重新录音或直接打字。')
      return
    } finally {
      this.remove(rawPath)
    }
    job.file(path)
  }

  start(job) {
    if (this.job) return false
    const pcm = job.autoEnd ? this.pcmFileSystem() : null
    this.job = { ...job, started: false, discarded: job.discard, discard: false, stopping: false,
      pcm, vad: initialVad(), frameReady: false }
    job.autoEndAvailable?.(false)
    job.state('starting')
    try {
      this.manager.start(pcm ? { ...recordingOptions, format: 'PCM', frameSize: FRAME_SIZE } : { ...recordingOptions })
    } catch {
      this.job = null
      job.state('idle')
      job.error('录音无法启动。请直接打字或稍后重试。')
    }
    return true
  }

  finish(discard, owner, automatic = false) {
    const job = this.job
    if (!job || (owner !== undefined && job.owner !== owner)) return
    this.job = { ...job, discard: discard || job.discard, stopping: true, manualStop: job.manualStop || (!discard && !automatic && !job.stopping) }
    if (job.stopping) return
    clearTimeout(this.frameTimer)
    job.state('stopping')
    if (job.started) this.manager.stop()
  }
}

function createMemoryAudio(api) {
  const context = api.createWebAudioContext()
  let closed = false
  let cancelDecode, source, ended, started
  return {
    onPlay(callback) { started = callback },
    onEnded(callback) { ended = callback },
    async play() {
      const audio = api.base64ToArrayBuffer(this.src)
      const buffer = await new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('音频解码超时')), 5000)
        cancelDecode = () => {
          clearTimeout(timer)
          resolve()
        }
        const decoded = buffer => {
          clearTimeout(timer)
          resolve(buffer)
        }
        const failed = () => {
          clearTimeout(timer)
          reject(new Error('音频解码失败'))
        }
        try {
          context.decodeAudioData(audio, decoded, failed)?.then?.(decoded, failed)
        } catch {
          failed()
        }
      })
      if (closed) return
      if (context.state === 'suspended') await context.resume()
      if (closed) return
      source = context.createBufferSource()
      source.buffer = buffer
      source.onended = ended
      source.connect(context.destination)
      source.start(0)
      started?.()
    },
    destroy() {
      closed = true
      cancelDecode?.()
      if (source) {
        source.onended = null
        try { source.stop(0) } catch {}
        try { source.disconnect?.() } catch {}
      }
      try { context.close()?.catch?.(() => {}) } catch {}
    },
  }
}

class Player {
  constructor(options) {
    this.options = options
  }

  stop() {
    const session = this.session
    this.session = null
    if (session) {
      session.cancel?.()
      this.release(session)
    }
    this.options.state('idle')
  }

  release(session) {
    const { audio, path } = session
    Object.assign(session, { audio: null, path: null })
    if (audio) audio.destroy()
    if (path) this.options.remove(path)
  }

  async play() {
    this.stop()
    const session = {}
    this.session = session
    await this.part(session, 0)
  }

  async readPart(session, part) {
    const { audio_base64: base64, next_part: next } = await this.options.fetch(
      part, abort => { session.cancel = abort }
    )
    if (this.session !== session) return
    session.cancel = null
    if (!base64 || (next !== null && next !== part + 1)) throw new Error('无效的语音片段')
    return { base64, next }
  }

  async prepare(session) {
    const clips = []
    let next = 0
    while (next !== null) {
      const clip = await this.readPart(session, next)
      if (!clip) return
      clips.push(clip)
      next = clip.next
    }
    session.clips = clips
  }

  async tryMemory(session, base64, next) {
    const { memoryAudio } = this.options
    if (!memoryAudio) return false
    try {
      const context = memoryAudio()
      this.attach(session, context, base64, next)
      await context.play()
      return true
    } catch {
      if (this.session !== session) return true
      this.release(session)
      return false
    }
  }

  attach(session, context, src, next) {
    session.audio = context
    context.onPlay?.(() => {
      if (this.session !== session || session.audio !== context) return
      this.options.state('playing')
      if (session.started) return
      session.started = true
      this.options.started?.()
    })
    context.onEnded(() => {
      if (this.session !== session || session.audio !== context) return
      this.release(session)
      if (next === null) {
        this.stop()
        this.options.completed?.()
      } else this.part(session, next)
    })
    context.onError?.(() => {
      if (this.session !== session || session.audio !== context) return
      this.stop()
      this.options.state('error', '语音播放失败，您仍可阅读答复。')
    })
    context.src = src
  }

  async part(session, part) {
    const { write, remove, audio, state } = this.options
    try {
      state('loading')
      if (this.options.prefetch && part === 0) await this.prepare(session)
      if (this.session !== session) return
      const clip = session.clips?.[part] || await this.readPart(session, part)
      if (!clip || this.session !== session) return
      const { base64, next } = clip
      if (this.options.memoryAudio && (await this.tryMemory(session, base64, next) || this.session !== session)) return
      const path = await write(base64)
      if (this.session !== session) {
        remove(path)
        return
      }
      session.path = path
      const context = audio()
      this.attach(session, context, path, next)
      context.play()
    } catch (error) {
      if (this.session !== session) return
      this.stop()
      state('error', error.message || '语音播放失败。')
    }
  }
}

let recorder

function sharedRecorder(api, remove) {
  if (!recorder) recorder = new Recorder(api.getRecorderManager(), remove, api)
  return recorder
}

module.exports = { Recorder, Player, createMemoryAudio, sharedRecorder }
