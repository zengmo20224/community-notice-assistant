import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { randomBytes, scryptSync } from 'node:crypto'
import { closeSync, copyFileSync, existsSync, openSync, readFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { join } from 'node:path'
import { DatabaseSync } from 'node:sqlite'
import { setTimeout as delay } from 'node:timers/promises'

export async function call(base, path, body, token, expected = 200) {
  const headers = { Accept: 'application/json' }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (token) headers.Authorization = 'Bearer ' + token
  const method = body === undefined ? 'GET' : 'POST'
  const response = await fetch(base + path, {
    method, headers, body: JSON.stringify(body), signal: AbortSignal.timeout(12_000),
  })
  const payload = await response.json()
  assert.equal(response.status, expected, method + ' ' + path + ': ' + (payload.message || ''))
  if (expected < 400) assert.ok(payload.success, path + ' 未返回社区服务结果')
  return payload.data
}

export function healthFixture(resources) {
  return JSON.parse(readFileSync(join(resources, 'demo/health.json'), 'utf8'))
}

function writeFixture(path, resources, passwords, historicalError, privateReplyProof) {
  const fixture = healthFixture(resources)
  if (historicalError) {
    const time = fixture.points.find(point => point.citations[0].paragraph === 3)
    time.text = "12月8日上午体检，最晚上午11点到场登记。"
  }
  const now = new Date().toISOString()
  const db = new DatabaseSync(path)
  try {
    db.exec(readFileSync(join(resources, 'db/schema.sql'), 'utf8').replace(/^\uFEFF/, ''))
    const user = db.prepare('INSERT INTO users(id,username,email,password_hash,is_active,role,created_at) VALUES(?,?,?,?,1,?,?)')
    for (const [index, [name, password]] of Object.entries(passwords).entries()) {
      const salt = randomBytes(8).toString('hex')
      const key = scryptSync(password, salt, 64, { N: 32768, r: 8, p: 1, maxmem: 128 * 1024 ** 2 })
      const hash = 'scrypt:32768:8:1$' + salt + '$' + key.toString('hex')
      user.run(index + 1, name, name + '@journey.invalid', hash, index === 0 ? 'admin' : 'user', now)
    }
    if (Object.hasOwn(passwords,'senior')) {
      db.exec('INSERT INTO community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) VALUES(8,1,1,1,1,0)')
      const earlier = new Date(Date.now()-9*86400000).toISOString()
      db.prepare("INSERT INTO community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at,approved_by) VALUES(8,1,'服务窗口长期安排','便民','服务窗口设在一楼。','','','[]',?,1)").run(earlier)
    }
    db.exec('INSERT INTO community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) VALUES(6,1,3,2,2,0)')
    db.prepare("INSERT INTO community_notice_versions(notice_id,version,title,category,audience,topic,body,summary,explanation,rules,published_at,approved_by) VALUES(6,2,?,'健康服务','长者','健康体检',?,'','',?,?,1)")
      .run(fixture.title, fixture.body, '[]', now)
    db.prepare("INSERT INTO community_senior_briefs(notice_id,version,status,attempt,points,approved_by) VALUES(6,2,'approved',?,?,1)")
      .run(randomBytes(16).toString('hex'), JSON.stringify(fixture.points))
    if (privateReplyProof) {
      const resident = Object.keys(passwords).indexOf('senior') + 1
      assert.ok(resident > 0)
      db.exec(readFileSync(join(resources, 'db/help-schema.sql'), 'utf8'))
      db.exec("UPDATE community_notice_versions SET title='【联调对照】另一场体检', category='健康服务', body='另一场体检的测试通知。' WHERE notice_id=8")
      db.exec('INSERT INTO community_exam_events(notice_id) VALUES(6),(8)')
      db.prepare('INSERT INTO community_exam_registrations(notice_id,resident_id,registered_at) VALUES(6,?,?)')
        .run(resident, now)
    }
  } finally {
    db.close()
  }
}

function loopbackPort() {
  return new Promise((resolve, reject) => {
    const server = createServer()
    server.on('error', reject)
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address()
      server.close(error => error ? reject(error) : resolve(port))
    })
  })
}

async function waitForHealth(base, process) {
  const deadline = Date.now() + 55_000
  while (Date.now() < deadline && process.exitCode === null && process.signalCode === null) {
    try {
      const health = await call(base, '/api/health')
      if (health.backend === 'spring-boot' && health.database === 'MySQL') return
    } catch (error) {
      if (error.message !== 'fetch failed' && error.name !== 'TimeoutError') throw error
    }
    await delay(350)
  }
  throw new Error('隔离芋道实例未就绪，请检查 Java、数据库连接和 JAR 版本。')
}

export async function withIsolatedApp({ workspace, jar, resources, passwords, db, signal, historicalError = false, liveBriefAudit = false, askProof = false, privateReplyProof = false }, run) {
  const source = join(workspace, 'fixture.sqlite3')
  writeFixture(source, resources, passwords, historicalError, privateReplyProof)
  const app = join(workspace, 'community.jar')
  copyFileSync(jar, app)
  const port = await loopbackPort()
  signal.throwIfAborted()
  const base = 'http://127.0.0.1:' + port
  const clean = Object.fromEntries(Object.entries(process.env).filter(([name]) =>
    !/^(COMMUNITY_|TENCENT|DEEPSEEK|SPRING_|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|_JAVA_OPTIONS)/i.test(name)))
  const env = {
    ...clean, ...db, ...((liveBriefAudit || askProof) ? {DEEPSEEK_API_KEY:process.env.DEEPSEEK_API_KEY, DEEPSEEK_MODEL:process.env.DEEPSEEK_MODEL || 'deepseek-flash'} : {}), COMMUNITY_PORT: String(port), COMMUNITY_BIND: '127.0.0.1', COMMUNITY_UTC_OFFSET: '8',
    COMMUNITY_IMPORT_FROM: source, COMMUNITY_AUDIO_DATABASE: join(workspace, 'audio.sqlite3'),
  }
  const candidate = process.env.JAVA_HOME && join(process.env.JAVA_HOME, 'bin/java.exe')
  const java = candidate && existsSync(candidate) ? candidate : 'java.exe'
  const logPath = join(workspace, 'spring.log')
  const log = openSync(logPath, 'w')
  const appProcess = spawn(java, ['-Dfile.encoding=UTF-8', '-jar', app], {
    cwd: workspace, env, stdio: ['ignore', log, log], windowsHide: true,
  })
  closeSync(log)
  const stop = () => appProcess.kill()
  signal.addEventListener('abort', stop, { once: true })
  let launchError
  const stopped = new Promise(resolve => {
    appProcess.once('error', error => { launchError = error; resolve() })
    appProcess.once('close', resolve)
  })
  try {
    await Promise.race([waitForHealth(base, appProcess), stopped.then(() => {
      throw launchError || new Error('隔离芋道实例已退出。')
    })])
    const modelReceipts = () => readFileSync(logPath,'utf8').split(/\r?\n/).flatMap(line => {
      const receipt = /community_model status=(\w+) requested_model=([\w.-]+).*?elapsed_ms=(\d+) tokens=([\d-]+)/.exec(line)
      return receipt ? [{status:receipt[1],model:receipt[2],elapsedMs:Number(receipt[3]),tokens:Number(receipt[4]) || null}] : []
    })
    const result = await run(base, {modelReceipts})
    if (liveBriefAudit || askProof) result.modelReceipts = modelReceipts()
    signal.throwIfAborted()
    return result
  } catch (error) {
    const tail = readFileSync(logPath, 'utf8').trimEnd().split(/\r?\n/).slice(-25).join('\n')
    console.error([db.COMMUNITY_DB_PASSWORD, ...Object.values(passwords), process.env.DEEPSEEK_API_KEY]
      .filter(Boolean).reduce((value, secret) => value.replaceAll(secret, '[已遮蔽]'), tail))
    throw error
  } finally {
    signal.removeEventListener('abort', stop)
    stop()
    await stopped
  }
}
