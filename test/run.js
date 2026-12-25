// 真 server + 真 bot 端對端測試 / end-to-end test: node test/run.js [fabric|forge-1.20.1 ...]
const fs = require('fs'), path = require('path')
const { spawn, execFileSync } = require('child_process')
const mineflayer = require('mineflayer')
const mcd = require('minecraft-data')

const root = path.resolve(__dirname, '..')
const cache = process.env.LOAN_CACHE || path.join(root, '.cache')
const targets = JSON.parse(execFileSync('python3', ['-c',
  'import json;from targets import *;print(json.dumps([[l,v,java_for(v),num(v)] for l,v,_ in all_targets()]))'],
{ cwd: path.join(root, 'tools') }))
const want = process.argv.slice(2)
const jobs = +(process.env.LOAN_JOBS || 3)
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))

async function until (what, fn, ms = 15000) {
  for (const end = Date.now() + ms; ;) {
    const v = fn()
    if (v === true) return
    if (Date.now() > end) throw new Error(`timeout: ${what} (last: ${v})`)
    await sleep(50)
  }
}

const jvm = ['-Xmx1G', '-XX:TieredStopAtLevel=1', '-XX:+UseSerialGC']   // quick start matters more than speed here

function startServer (dir, loader, mc, java, n, port) {
  // Forge for 1.16.1 - 1.16.4 itself crashes on Java 8u321 and newer.
  const jdk = path.join(cache, 'jdk', loader === 'forge' && n > 11600 && n < 11605 ? '8u312' : String(java))
  const env = { ...process.env, JAVA_HOME: jdk, PATH: path.join(jdk, 'bin') + ':' + process.env.PATH }
  let cmd, args
  if (loader === 'fabric') [cmd, args] = ['java', [...jvm, '-jar', 'fabric-server.jar', 'nogui']]
  else if (n < 11700 || !fs.existsSync(path.join(dir, 'run.sh'))) [cmd, args] = ['java', [...jvm, '-jar', fs.readdirSync(dir).find(f => /^forge-.*\.jar$/.test(f)) || 'missing-forge.jar', 'nogui']]
  else { fs.writeFileSync(path.join(dir, 'user_jvm_args.txt'), jvm.join('\n') + '\n'); [cmd, args] = ['bash', ['run.sh', 'nogui']] }
  const p = spawn(cmd, args, { cwd: dir, env, detached: true })
  const s = { log: '', exited: false }
  p.stdout.on('data', d => { s.log += d }); p.stderr.on('data', d => { s.log += d })
  running.add(p)
  p.on('exit', () => { s.exited = true; running.delete(p) })
  s.cmd = c => p.stdin.write(c + '\n')
  s.ready = async () => {
    await until('server start', () => {
      if (s.exited) throw new Error('server crashed')
      return /Done \([\d.,]+s\)!/.test(s.log)
    }, 240000)
    await sleep(2000)   // some Forge versions still refuse players right after "Done"
  }
  s.stop = async () => {
    if (s.exited) return
    s.cmd('stop')
    for (let i = 0; i < 600 && !s.exited; i++) await sleep(50)
    if (!s.exited) try { process.kill(-p.pid, 'SIGKILL') } catch {}
  }
  return s
}

// Just enough of mineflayer's interface for 1.7.10, which mineflayer itself does not support.
function rawBot (port) {
  const bot = require('minecraft-protocol').createClient({ host: '127.0.0.1', port, username: 'Bot', version: '1.7.10', auth: 'offline', keepAlive: false })
  bot.on('keep_alive', p => bot.write('keep_alive', { keepAliveId: p.keepAliveId }))
  // Forge 1.7.10 always wants its handshake. The bot claims no mods: clients must not need this one.
  const send = (channel, bytes) => bot.write('custom_payload', { channel, data: Buffer.from(bytes) })
  const ack = phase => send('FML|HS', [255, phase])
  bot.on('custom_payload', ({ channel, data }) => {
    if (channel !== 'FML|HS') return
    const type = data.readInt8(0)
    if (type === 0) {
      send('REGISTER', Buffer.from('FML|HS\0FML\0FML|MP\0FORGE')); send('FML|HS', [1, data[1]]); send('FML|HS', [2, 0])
    } else if (type === 2) ack(2)
    else if (type === 3) ack(3)
    else if (type === -1) ack(data[1] === 2 ? 4 : 5)
  })
  const names = { 1: 'stone', 3: 'dirt', 5: 'planks', 257: 'iron_pickaxe', 258: 'iron_axe' }
  const slots = {}
  const text = c => typeof c === 'string' ? c : (c.text || c.translate || '') + (c.extra || []).map(text).join('')
  const set = (i, item) => { slots[i] = item && item.blockId > 0 ? { name: names[item.blockId], count: item.itemCount } : null }
  bot.experience = { level: 0, progress: 0 }
  bot.inventory = { items: () => Object.values(slots).filter(Boolean) }
  bot.on('login', () => { bot.emit('spawn') })
  bot.on('kick_disconnect', p => bot.emit('kicked', p.reason))
  bot.on('chat', p => bot.emit('message', text(JSON.parse(p.message))))
  // minecraft-data has the names of the two heights swapped for this version.
  let at   // the server only runs player updates when the client reports in every tick
  bot.on('position', p => { at = { x: p.x, stance: p.y - 1.62, y: p.y, z: p.z, yaw: p.yaw, pitch: p.pitch, onGround: true } })
  const timer = setInterval(() => { if (at) bot.write('position_look', at) }, 50)
  bot.on('end', () => clearInterval(timer))
  bot.on('experience', p => { bot.experience = { level: p.level, progress: p.experienceBar } })
  bot.on('window_items', p => { if (p.windowId === 0) p.items.forEach((item, i) => set(i, item)) })
  bot.on('set_slot', p => { if (p.windowId === 0) set(p.slot, p.item) })
  bot.on('spawn_entity', p => { if (p.type === 2) bot.emit('entitySpawn', { name: 'item' }) })
  bot.on('update_health', p => { bot.health = p.health; if (p.health <= 0) bot.write('client_command', { payload: 'perform_respawn' }) })
  bot.chat = message => bot.write('chat', { message })
  bot.quit = () => bot.end()
  return bot
}

async function join (port, version, spoof) {
  const bot = version === '1.7.10' ? rawBot(port) : mineflayer.createBot({ host: '127.0.0.1', port, username: 'Bot', version, auth: 'offline' })
  if (spoof) {
    const write = bot._client.write
    bot._client.write = function (name, params) {
      return write.call(this, name, name === 'set_protocol' ? { ...params, protocolVersion: spoof } : params)
    }
  }
  bot.said = ''
  bot.version = version
  bot.on('message', m => { bot.said += m.toString() + '\n' })
  let err; bot.on('error', e => { err = e }); bot.on('kicked', r => { err = new Error('kicked ' + JSON.stringify(r)) })
  let up = false; bot.once('spawn', () => { up = true })
  await until('bot join', () => { if (err) throw err; return up }, 60000)
  await sleep(500)
  return bot
}

// Total points, added up level by level from the vanilla tables (1.8 changed them).
function points (bot) {
  const need = l => bot.version === '1.7.10' ? (l >= 30 ? 62 + (l - 30) * 7 : l >= 15 ? 17 + (l - 15) * 3 : 17)
    : l >= 30 ? 112 + (l - 30) * 9 : l >= 15 ? 37 + (l - 15) * 5 : 7 + l * 2
  let total = Math.round(bot.experience.progress * need(bot.experience.level))
  for (let l = 0; l < bot.experience.level; l++) total += need(l)
  return total
}

async function play (s, launch, version, port, n, spoof) {
  const old = n < 11300   // before 1.13: other command syntax and item names
  let bot = await join(port, version, spoof)
  const near = (a, b) => Math.abs(a - b) < 0.011
  const health = h => until(`health ${h}`, () => near(bot.health, h) || bot.health)
  const say = async (cmd, expected) => {
    bot.said = ''; bot.chat(cmd)
    await until(`${cmd} -> ${expected}`, () => bot.said.includes(expected) || JSON.stringify(bot.said))
    await sleep(150)
  }
  const count = name => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0)
  const has = (name, c) => until(`${c} ${name}`, () => count(name) === c || count(name))

  const xp = v => { s.cmd(old ? `xp ${v} Bot` : `xp add Bot ${v} points`) }
  const hasXp = v => until(`${v} xp`, () => points(bot) === v || points(bot))

  await health(20)
  await say('/loan', 'Emergency Loan')
  await until('menu lists 4 offers', () => (bot.said.match(/\[Borrow\]/g) || []).length === 4 || bot.said)

  // With XP the item is simply paid for; with too little, only the rest comes off max health.
  xp(120); await hasXp(120)
  await say('/loan borrow dirt', '-100 XP. Total owed: 0'); await health(20); await hasXp(20); await has('dirt', 64)
  await say('/loan borrow dirt', '-20 XP, max health -0.8. Total owed: 0.8'); await health(19.2); await hasXp(0); await has('dirt', 128)
  bot.said = ''; xp(80); await until('repaid message', () => bot.said.includes('Loan repaid')); await hasXp(0)
  s.cmd(old ? `effect Bot ${n < 10800 ? 6 : 'minecraft:instant_health'} 1 5` : 'effect give Bot minecraft:instant_health 1 5'); await health(20)

  await say('/loan borrow pickaxe', 'Total owed: 3'); await health(17); await has('iron_pickaxe', 1)
  await say('/loan borrow axe', 'Total owed: 6'); await health(14); await has('iron_axe', 1)
  await say('/loan borrow wood', 'Total owed: 8'); await health(12); await has(old ? 'planks' : 'oak_planks', 64)
  await say('/loan borrow dirt', 'Total owed: 9'); await health(11); await has('dirt', 192)
  for (const [i, h] of [8, 5, 2].entries()) { await say('/loan borrow pickaxe', `Total owed: ${12 + i * 3}`); await health(h) }
  await say('/loan borrow dirt', 'Not enough'); await health(2); await has('dirt', 192); await has('iron_pickaxe', 4)

  // XP earned while in debt is taken automatically.
  xp(350); await sleep(500); s.cmd(old ? `effect Bot ${n < 10800 ? 6 : 'minecraft:instant_health'} 1 5` : 'effect give Bot minecraft:instant_health 1 5'); await health(5.5); await hasXp(0); await say('/loan', 'Max health owed: 14.5')

  // Dying does not clear the debt.
  let respawned = false; bot.once('respawn', () => { respawned = true })
  if (n < 10800) { s.cmd('op Bot'); await sleep(500); bot.chat('/kill') } else s.cmd('kill Bot')
  await until('respawn', () => respawned)
  await sleep(1500); await health(5.5)
  await say('/loan', 'Max health owed: 14.5')

  // Neither does a server restart.
  bot.quit(); await sleep(500); await s.stop()
  s = launch(); await s.ready()
  try {
    bot = await join(port, version, spoof)
    await health(5.5)
    await say('/loan', 'Max health owed: 14.5')
    await hasXp(0); xp(5000); await hasXp(3550)
    s.cmd(old ? `effect Bot ${n < 10800 ? 6 : 'minecraft:instant_health'} 1 5` : 'effect give Bot minecraft:instant_health 1 5'); await health(20)
    await say('/loan', 'Max health owed: 0 ')

    // A full inventory drops the item instead of eating it.
    s.cmd('clear Bot'); for (let i = 0; i < 36; i++) s.cmd('give Bot minecraft:stone 64'); await has('stone', 2304)
    let drops = 0; const seen = []; bot.on('entitySpawn', e => { seen.push(e.name + '/' + e.displayName); if (/^item([_ ]stack)?$/i.test(e.name || e.displayName)) drops++ })
    await say('/loan borrow pickaxe', '-300 XP. Total owed: 0'); await health(20); await hasXp(3250)
    await until('item dropped', () => drops === 1 || `${drops}, saw ${seen}`)
    bot.quit()
  } finally { await s.stop() }
}

async function playMock (s, launch) {
  const step = async name => {
    s.cmd('loantest ' + name)
    await until('step ' + name, () => {
      const m = s.log.match(new RegExp(`LOANTEST ${name} (.*)`))
      if (m && m[1].trim() !== 'ok') throw new Error(`${name} ${m[1]}`)
      return !!m
    }, 20000)
  }
  await step('one'); await step('two'); await s.stop()
  s = launch(); await s.ready(); await step('three'); await sleep(2000); await step('four')
}

const modVersion = /^VERSION = "(.+)"/m.exec(fs.readFileSync(path.join(root, 'tools/build.py'), 'utf8'))[1]

async function test ([loader, mc, java, n], port) {
  const dir = path.join(cache, 'servers', `${loader}-${mc}`)
  const jar = fs.readdirSync(path.join(root, 'dist')).find(f => f.endsWith(`-${modVersion}+${loader}-${mc}.jar`))
  if (!jar) throw new Error('jar not built')
  let protocol, spoof
  let known = [mc === '1.8' ? '1.8.8' : mc]
  if (n >= 11400) {
    const info = JSON.parse(execFileSync('unzip', ['-p', path.join(cache, 'dl', `server-${mc}.jar`), 'version.json']))
    protocol = info.protocol_version
    known = mcd.supportedVersions.pc.filter(v => mcd(v) && mcd(v).version.version === protocol)
  }
  // A few releases have no data of their own but only differ in the protocol number from the next one.
  if (!known.length && n < 260000) {
    known = [mcd.supportedVersions.pc.find(v => mcd(v) && /^\d+(\.\d+)+$/.test(v) && mcd(v).version.version > protocol)]
    spoof = protocol
  }
  const mock = !known.length || process.env.LOAN_MOCK
  for (const f of ['world', 'config', 'mods', 'logs', 'crash-reports', 'usercache.json']) fs.rmSync(path.join(dir, f), { recursive: true, force: true })
  fs.mkdirSync(path.join(dir, 'mods'))
  fs.copyFileSync(path.join(root, 'dist', jar), path.join(dir, 'mods', jar))
  if (mock) fs.copyFileSync(path.join(cache, 'work', `${loader}-${mc}`, 'harness.jar'), path.join(dir, 'mods', 'harness.jar'))
  fs.writeFileSync(path.join(dir, 'eula.txt'), 'eula=true\n')
  fs.writeFileSync(path.join(dir, 'server.properties'), `online-mode=false\nserver-port=${port}\nserver-ip=127.0.0.1\n` +
    `level-type=${n >= 11900 ? 'minecraft\\:flat' : 'flat'}\ndifficulty=peaceful\nspawn-protection=0\nview-distance=3\nsimulation-distance=3\n` +
    'max-tick-time=-1\nenforce-secure-profile=false\ngenerate-structures=false\nspawn-monsters=false\nspawn-animals=false\nspawn-npcs=false\n')
  const logs = []
  const launch = () => { const s = startServer(dir, loader, mc, java, n, port); logs.push(s); return s }
  const s = launch()
  try {
    await s.ready()
    if (mock) { await playMock(s, launch); return 'PASS (mock player)' }
    await play(s, launch, known.includes(mc) ? mc : known[0], port, n, spoof)
    return 'PASS'
  } catch (e) {
    fs.writeFileSync(path.join(cache, `fail-${loader}-${mc}.log`), logs.map(l => l.log).join('\n=====\n'))
    throw e
  } finally { for (const l of logs) await l.stop() }
}

const running = new Set()
for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => { for (const p of running) try { process.kill(-p.pid, 'SIGKILL') } catch {}; process.exit(130) })
process.on('uncaughtException', e => console.log('bot error:', e.message))
;(async () => {
  const queue = targets.filter(t => !want.length || want.includes(t[0]) || want.includes(`${t[0]}-${t[1]}`))
  let bad = 0
  await Promise.all([...Array(jobs).keys()].map(async i => {
    const port = +(process.env.LOAN_PORT || 25600) + i
    for (let t; (t = queue.shift());) {
      try { console.log(await test(t, port), t[0], t[1]) } catch (e) { bad++; console.log('FAIL', t[0], t[1], String(e.message).slice(0, 400)) }
    }
  }))
  process.exit(bad ? 1 : 0)
})()
