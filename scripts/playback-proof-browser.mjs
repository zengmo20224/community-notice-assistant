import assert from 'node:assert/strict'
import {execFileSync} from 'node:child_process'
import {createHash} from 'node:crypto'
import {existsSync,readFileSync,writeFileSync,copyFileSync} from 'node:fs'
import {join} from 'node:path'
import {expect} from '@playwright/test'
import {openMiniHome} from './check-mini-change.mjs'

export function offlineSpeech(text, workspace) {
  const file = join(workspace, createHash('sha256').update(text).digest('hex'))
  if (!existsSync(file + '.mp3')) {
    writeFileSync(file + '.txt',text)
    execFileSync('powershell.exe',['-NoProfile','-ExecutionPolicy','Bypass','-File',join(import.meta.dirname,'proof-speech.ps1'),
      '-TextFile',file+'.txt','-WaveFile',file+'.wav'],{windowsHide:true})
    execFileSync('ffmpeg.exe',['-nostdin','-loglevel','error','-y','-i',file+'.wav','-c:a','libmp3lame','-b:a','64k',file+'.mp3'],{windowsHide:true})
  }
  return file + '.mp3'
}

export async function listenOnMini(options, token, name, check, afterStarted) {
  const {base,workspace,evidence} = options
  const page = await openMiniHome(options)
  const offered = new Map()
  const history = []
  page.on('response',r=>{ const path=new URL(r.url()).pathname
    if (path.includes('/listening/') || path.includes('/voice/') || path.endsWith('/senior-brief')) history.push(path+' '+r.status()) })
  page.on('pageerror',error=>history.push(error.message))
  let spoken, audioFile, citations = []
  try {
    await page.addInitScript(value => {
      window.localSpeechHost = true
      window.getApp = () => ({familyAccessToken:value})
    },token)
    await page.route(/\/api\/(?:listening\/speech|notices\/6\/senior-brief)(?:\?|$)/,async route => {
      const response = await route.fetch()
      const {data} = await response.json()
      for (const [key,text] of [[data?.speech_token,data?.speech_text],[data?.intro_token,data?.intro_text]]) {
        if (key && text) {
          const points = key === data.intro_token ? data.intro_points : data.points
          const refs = data.citations || (points || []).flatMap(point=>point.citations || [])
          offered.set(key,{text,refs})
        }
      }
      await route.fulfill({response})
    })
    await page.route('**/api/notices/6/voice/synthesize',async route => {
      const supplied = route.request().postDataJSON()
      const clip = offered.get(supplied.speech_token)
      const text = clip?.text
      citations = clip?.refs || []
      if (!text) return route.fulfill({status:409,json:{success:false,message:'找不到本轮服务端出具的播报词'}})
      // The Spring endpoint authenticates evidence before reaching its disabled cloud provider.
      const real = await route.fetch()
      if (real.ok()) return route.fulfill({response:real})
      const failure = await real.json()
      if (real.status()!==503 || !/语音服务尚未配置/.test(failure.message || '')) return route.fulfill({response:real})
      spoken = text
      audioFile = offlineSpeech(text, workspace)
      await route.fulfill({json:{success:true,data:{audio_base64:readFileSync(audioFile).toString('base64'),next_part:null}}})
    })
    await page.goto(base + '/__journey/home')
    await expect(page.locator('.featured-listen')).toContainText('体检')
    const start = Promise.all((name ? ['start'] : ['start','brief-start']).map(action => page.waitForResponse(
      r => r.url().endsWith('/api/me/listening/'+action) && r.request().method()==='POST' && r.ok(),{timeout:18500})))
    await page.getByRole('button',{name:'听通知',exact:true}).click()
    await start
    assert.ok(spoken && audioFile,'服务端出具文案、本机实际解码播放并回传开始')
    check(spoken)
    if (afterStarted) {
      const follow = page.waitForResponse(r=>r.url().endsWith('/api/me/listening/start') && r.request().method()==='POST' && r.ok(),{timeout:90000})
      await afterStarted()
      await follow
      assert.match(spoken,/北门/)
      assert.doesNotMatch(spoken,/东门/)
      await expect(page.getByRole('button',{name:'我有疑问',exact:true})).toBeVisible({timeout:60000})
      assert.equal((await page.evaluate(()=>window.taps)).length,1,'旧播报后自动读更正并停止')
    }
    if (name) {
      copyFileSync(audioFile,join(evidence,name+'.mp3'))
      await page.screenshot({path:join(evidence,name+'.png'),fullPage:true})
    }
    if (name === '3-播错后的纠正') {
      await expect(page.getByRole('button',{name:'我有疑问',exact:true})).toBeVisible({timeout:65000})
    }
    const sources=[...new Set(citations.map(ref=>'通知 '+ref.notice_id+' 第 '+ref.paragraph+' 段（第 '+ref.version+' 版）'))]
    return {text:spoken,sources,taps:(await page.evaluate(()=>window.taps)).length}
  } catch (error) {
    console.error(name || "历史播报",history,await page.locator(".featured-listen").innerText().catch(()=>""))
    throw error
  } finally {await page.close()}
}
