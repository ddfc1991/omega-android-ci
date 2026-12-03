// Omega DSH host — drives the REAL DeepSeek Harness (@deepseek-ai/dsh, MIT) installed in the
// Omega Linux sandbox. Nothing here re-implements DSH: plugins are installed with DSH's own
// plugin manager (`dsh plugin --profile omega add <spec>`), booted by DSH's own profile boot
// (`runProfile`), and judged by DSH's own loader fibers and plugin manager.
//
//   node omega-dsh.mjs add <spec> [--consent] [--registry <url>]   install one plugin into the profile
//   node omega-dsh.mjs remove <package>                           remove it from the profile
//   node omega-dsh.mjs probe [--timeout <ms>]                     boot once, print status, exit
//   node omega-dsh.mjs serve [--port <n>]                         boot the web profile and stay up
//
// Environment: OMEGA_DSH_ROOT (dir holding node_modules/@deepseek-ai/dsh), HOME (DSH home is
// $HOME/.dsh), OMEGA_DSH_PROFILE (default "omega").
// Output: one `OMEGA_DSH {json}` line per op (add / remove / probe). `serve` speaks NDJSON
// JSON-RPC 2.0 on stdout (notifications `hello`, `status`, `web`; requests `ping`, `status`,
// `tools.list`, `tools.execute`, `shutdown`);
// everything else DSH prints is plain log text.
import fs from 'node:fs'
import path from 'node:path'
import readline from 'node:readline'
import { spawn } from 'node:child_process'
import { pathToFileURL } from 'node:url'
import { createRequire } from 'node:module'
import { randomUUID } from 'node:crypto'

const ROOT = process.env.OMEGA_DSH_ROOT || path.dirname(new URL(import.meta.url).pathname)
const PROFILE = process.env.OMEGA_DSH_PROFILE || 'omega'
const DSH_PKG = path.join(ROOT, 'node_modules/@deepseek-ai/dsh')
const DSH_BIN = path.join(DSH_PKG, 'lib/bin.js')
const HOME = process.env.HOME || '/root'
const PROFILE_DIR = path.join(process.env.DSH_HOME || path.join(HOME, '.dsh'), 'profiles', PROFILE)
// DSH's plugin manager spawns `pnpm`; setup.sh links the native pnpm as <root>/bin/pnpm.
process.env.PATH = [path.join(ROOT, 'bin'), process.env.PATH].filter(Boolean).join(path.delimiter)
const STATE = ['PENDING', 'LOADING', 'ACTIVE', 'FAILED', 'DISPOSED', 'UNLOADING']

const argv = process.argv.slice(2)
const op = argv[0]
const flag = (n, d = null) => { const i = argv.indexOf(n); return i >= 0 ? (argv[i + 1] ?? true) : d }
const result = (o) => process.stdout.write('OMEGA_DSH ' + JSON.stringify(o) + '\n')
const dshVersion = () => { try { return JSON.parse(fs.readFileSync(path.join(DSH_PKG, 'package.json'), 'utf8')).version } catch { return null } }

function run(args, timeoutMs = 900_000) {
  return new Promise((resolve) => {
    const p = spawn(process.execPath, [DSH_BIN, ...args], { cwd: ROOT, env: process.env, stdio: ['ignore', 'pipe', 'pipe'] })
    let out = ''
    const take = (b) => { const s = b.toString(); out += s; for (const l of s.split('\n')) if (l.trim()) process.stderr.write('[dsh] ' + l + '\n') }
    p.stdout.on('data', take); p.stderr.on('data', take)
    const t = setTimeout(() => { out += `\n[omega] timeout after ${timeoutMs} ms`; p.kill('SIGKILL') }, timeoutMs)
    p.on('close', (code) => { clearTimeout(t); resolve({ code, out }) })
  })
}

function profileDeps() {
  try { return JSON.parse(fs.readFileSync(path.join(PROFILE_DIR, 'package.json'), 'utf8')).dependencies ?? {} } catch { return {} }
}

function forgetDeps(keep) {
  const f = path.join(PROFILE_DIR, 'package.json')
  try {
    const m = JSON.parse(fs.readFileSync(f, 'utf8'))
    const deps = m.dependencies ?? {}
    const extra = Object.keys(deps).filter((k) => !(k in keep))
    if (!extra.length) return
    for (const k of extra) delete deps[k]
    m.dependencies = deps
    fs.writeFileSync(f, JSON.stringify(m, null, 2) + '\n')
  } catch {}
}

/** Required (non-optional) peers of [pkg]'s direct dependencies that nothing in the
 *  profile provides. @deepseek-ai/* come from DSH itself, and React is the one DSH's web client
 *  shares with plugin UIs, so a second copy is never installed into the profile. */
function missingPeers(pkg) {
  const nm = path.join(PROFILE_DIR, 'node_modules')
  const read = (dir) => { try { return JSON.parse(fs.readFileSync(path.join(dir, 'package.json'), 'utf8')) } catch { return null } }
  const top = read(path.join(nm, pkg))
  if (!top) return []
  const want = new Map()
  const topDir = path.join(nm, pkg)
  const visit = (dir, meta) => {
    for (const [name, range] of Object.entries(meta?.peerDependencies ?? {})) {
      if (name.startsWith('@deepseek-ai/') || name === 'react' || name === 'react-dom' || meta.peerDependenciesMeta?.[name]?.optional) continue
      if (fs.existsSync(path.join(nm, name, 'package.json')) || fs.existsSync(path.join(dir, 'node_modules', name, 'package.json'))) continue
      // A sibling the plugin ships itself (bundleDependencies, e.g. dsh-nexttavern's
      // dsh-nexttavern-* packages, which are not on npm) satisfies the peer: Node resolves it
      // from the plugin's own node_modules.
      if (fs.existsSync(path.join(topDir, 'node_modules', name, 'package.json'))) continue
      if (fs.existsSync(path.join(ROOT, 'node_modules', name, 'package.json'))) continue
      if (!want.has(name)) want.set(name, range)
    }
  }
  // The plugin's own peers are what it expects DSH to host (cordis, schemastery, …); only peers
  // of the libraries it depends on are filled in.
  const own = new Set(Object.keys(top.peerDependencies ?? {}))
  for (const dep of Object.keys(top.dependencies ?? {})) {
    const d = [path.join(topDir, 'node_modules', dep), path.join(nm, dep)].find((x) => fs.existsSync(path.join(x, 'package.json')))
    if (d) visit(d, read(d))
  }
  for (const n of own) want.delete(n)
  return [...want].map(([n, r]) => `${n}@${r}`)
}

// ---- install-layout repairs -------------------------------------------------------------------
// Three upstream defects seen in the DSH mobile catalog that stop a plugin from importing at all.
// Both are fixed in the installed copy only (write-to-temp + rename, so pnpm's hard-linked
// content store is never modified), reported in `notes`, and re-applied before every boot because
// a later `pnpm add` may relink the package.
//  1. A plugin whose entry lives in a sub-directory (dsh-routing-suite: main ./injector/lib/index.js)
//     bundles a library that reads its own version with createRequire(import.meta.url)("../package.json").
//     In the source repo that resolves to <sub>/package.json, but the root `files` list does not
//     publish it, so the import throws "Cannot find module '../package.json'". The missing manifest
//     is written from the package root's own name / version / type.
//  2. A plugin built against an older DSH imports a named helper that the bundled DSH moved to
//     another package (DSH 0.2: assertNever left @deepseek-ai/dsh-llm for dsh-util-values). ESM
//     linking fails before any plugin code runs. Only helpers with a fixed, documented contract are
//     provided, as a local function with the old package's exact behaviour.
const MOVED_HELPERS = {
  // @deepseek-ai/dsh-llm 0.1.0-rc.6 lib/index.js (assertNever)
  assertNever: 'function assertNever(value, context) { const rendered = JSON.stringify(value) ?? String(value); throw new Error(`unreachable variant${context ? ` in ${context}` : ""}: ${rendered}`) }',
}
//  3. DSH 0.2.2-rc.5's HostConnectionService registers an rpc.handle() channel with
//     owner.webServer.register(), where owner is the `ctx` the service sees. A plugin reaching the
//     service through `connection.rpc.handle(...)` hands it a Cordis shadow context whose service
//     lookups resolve in dsh-client-connection's own fiber, which injects only `credentials`, so
//     Cordis throws `cannot get property "webServer" without inject` (no 0.2.2-rc.5 built-in calls
//     rpc.handle, so nothing upstream exercises it). Repair, only when the bundled connection
//     service has exactly that shape: the plugin declares webServer in its entry's top-level
//     `inject`, and its rpc.handle(channel, handler) call registers through the service's own
//     register(owner, channel, handler) with the plugin's apply() context as owner, which is what
//     rpc.handle does minus the shadow. Same route, same admission checks, same lifetime.
const CONNECTION_LIB = path.join(ROOT, 'node_modules/@deepseek-ai/dsh-client-connection/lib/index.js')
let connectionShape
function connectionNeedsOwner() {
  if (connectionShape === undefined) {
    let src = ''; try { src = fs.readFileSync(CONNECTION_LIB, 'utf8') } catch {}
    connectionShape = /handle:\s*\(channel,\s*handler\)\s*=>\s*this\.register\(owner,\s*channel,\s*handler\)/.test(src) && /owner\.webServer\.register\(route\)/.test(src)
  }
  return connectionShape
}
const OMEGA_RPC_HANDLE = 'function __omegaRpcHandle(owner, connection, channel, handler, ...rest) { return typeof connection?.register === "function" ? connection.register(owner, channel, handler) : connection.rpc.handle(channel, handler, ...rest) }'
const writeReplacing = (file, text) => { const tmp = file + '.omega-tmp'; fs.writeFileSync(tmp, text); fs.renameSync(tmp, file) }
const runtimeExports = new Map()
async function exportsOf(spec) {
  if (runtimeExports.has(spec)) return runtimeExports.get(spec)
  let names = null
  try { names = new Set(Object.keys(await import(pathToFileURL(requireRoot.resolve(spec)).href))) } catch {}
  runtimeExports.set(spec, names)
  return names
}
function entryFiles(dir, meta) {
  const out = new Set()
  const add = (v) => { if (typeof v === 'string' && /\.(m?js|cjs)$/.test(v)) out.add(path.resolve(dir, v)); else if (v && typeof v === 'object') for (const x of Object.values(v)) add(x) }
  add(meta.main); add(meta.module); add(meta.exports)
  for (const sub of ['lib', 'dist']) { try { for (const f of fs.readdirSync(path.join(dir, sub))) if (/\.m?js$/.test(f)) out.add(path.join(dir, sub, f)) } catch {} }
  return [...out].filter((f) => f.startsWith(dir + path.sep) && fs.existsSync(f))
}
async function repairPackage(pkg) {
  const notes = []
  let dir
  try { dir = fs.realpathSync(path.join(PROFILE_DIR, 'node_modules', pkg)) } catch { return notes }
  let meta; try { meta = JSON.parse(fs.readFileSync(path.join(dir, 'package.json'), 'utf8')) } catch { return notes }
  for (const file of entryFiles(dir, meta)) {
    let src; try { src = fs.readFileSync(file, 'utf8') } catch { continue }
    const rel = path.relative(dir, file)
    // 1. sibling manifest read by a bundled library
    for (const m of src.matchAll(/(?:createRequire\(import\.meta\.url\)|\brequire)\(\s*["']((?:\.\.\/)+package\.json)["']\s*\)/g)) {
      const target = path.resolve(path.dirname(file), m[1])
      if (target === path.join(dir, 'package.json') || !target.startsWith(dir + path.sep) || fs.existsSync(target)) continue
      writeReplacing(target, JSON.stringify({ name: meta.name, version: meta.version, private: true, ...(meta.type ? { type: meta.type } : {}) }, null, 2) + '\n')
      notes.push(`上游打包遗漏：入口 ${rel} 读取 ${path.relative(dir, target)}，但该文件未随包发布，已按包根 package.json 补写`)
    }
    // 2. helpers DSH moved between packages
    let changed = false
    const rewritten = []
    for (const m of [...src.matchAll(/import\s*\{([^}]*)\}\s*from\s*["'](@deepseek-ai\/[^"']+)["'];?/g)]) {
      const names = m[1].split(',').map((s) => s.trim()).filter(Boolean)
      const have = await exportsOf(m[2])
      if (!have) continue
      const missing = names.filter((n) => !have.has(n.split(/\s+as\s+/)[0]))
      const fixable = missing.filter((n) => !/\sas\s/.test(n) && MOVED_HELPERS[n] && !new RegExp(`function\\s+${n}\\b|(?:const|let|var)\\s+${n}\\b`).test(src))
      if (!fixable.length) continue
      const keep = names.filter((n) => !fixable.includes(n))
      src = src.replace(m[0], (keep.length ? `import { ${keep.join(', ')} } from "${m[2]}";` : '') + '\n' + fixable.map((n) => MOVED_HELPERS[n]).join('\n'))
      changed = true
      rewritten.push(`${fixable.join(', ')}（${m[2]}）`)
    }
    if (changed) {
      writeReplacing(file, src)
      notes.push(`兼容补丁：${rel} 从旧版 DSH 导入的 ${rewritten.join('、')} 在 DSH ${dshVersion()} 中已移到别的包，已在插件内补上同名函数（行为与旧版相同）`)
    }
    // 3. connection.rpc.handle() under DSH 0.2.2-rc.5
    if (connectionNeedsOwner() && /\b[A-Za-z_$][\w$]*\.rpc\.handle\(/.test(src) && !src.includes('__omegaRpcHandle')) {
      const im = src.match(/^((?:export\s+)?const\s+inject\s*=\s*\[)([^\]]*)\]/m)
      const am = src.match(/\bfunction\s+apply\s*\(\s*([A-Za-z_$][\w$]*)/)
      const listed = im ? [...im[2].matchAll(/["']([^"']+)["']/g)].map((x) => x[1]) : []
      // host entries only: a top-level inject that names the connection service
      if (im && am && listed.includes('connection')) {
        if (!listed.includes('webServer')) {
          const body = im[2].trim().replace(/,\s*$/, '')
          src = src.replace(im[0], `${im[1]}${body ? body + ', ' : ''}"webServer"]`)
        }
        src = src.replace(/\b([A-Za-z_$][\w$]*)\.rpc\.handle\(/g, `__omegaRpcHandle(${am[1]}, $1, `) + '\n' + OMEGA_RPC_HANDLE + '\n'
        writeReplacing(file, src)
        notes.push(`兼容补丁：在 DSH ${dshVersion()} 中注册 RPC 通道需要 webServer 服务，已为 ${rel} 补充 inject 声明，并让 RPC 通道以插件自身的上下文注册`)
      }
    }
  }
  return notes
}
async function repairProfile() {
  const notes = []
  for (const pkg of Object.keys(profileDeps())) { try { notes.push(...await repairPackage(pkg)) } catch (e) { process.stderr.write(`[omega] repair ${pkg}: ${e?.message || e}\n`) } }
  for (const n of notes) process.stderr.write('[omega] ' + n + '\n')
  return notes
}

/** A plugin may rewrite its own profile manifest while it runs (dsh-nexttavern moves its bundled
 *  libraries to file: dependencies under ~/.dsh/maintenance and adds its skin bundle). DSH then
 *  refuses those bundles on the next boot until `dsh plugin --profile <p> install` realises the
 *  manifest ("cannot resolve profile bundle … run 'dsh plugin --profile … install'"), so do exactly
 *  that whenever a declared dependency is not installed. */
async function syncProfile() {
  const missing = Object.keys(profileDeps()).filter((n) => !fs.existsSync(path.join(PROFILE_DIR, 'node_modules', n, 'package.json')))
  if (!missing.length) return
  process.stderr.write(`[omega] DSH 配置声明了未安装的依赖（${missing.slice(0, 5).join(', ')}${missing.length > 5 ? ' …' : ''}），运行 dsh plugin install\n`)
  const r = await run(['plugin', '--profile', PROFILE, 'install'], 600_000)
  if (r.code !== 0) process.stderr.write('[omega] dsh plugin install 失败：' + r.out.trim().split('\n').slice(-2).join(' ') + '\n')
}

async function ensureProfile() {
  if (fs.existsSync(path.join(PROFILE_DIR, 'package.json'))) return null
  const r = await run(['--profile', PROFILE, '--from-default-profile', 'web', '--dump-config'], 300_000)
  return fs.existsSync(path.join(PROFILE_DIR, 'package.json')) ? null : `创建 DSH 配置 ${PROFILE} 失败：` + r.out.trim().split('\n').slice(-3).join(' ')
}

// ---- registry helpers (npm, via the registry DSH's pnpm uses) ----------------------------------
const requireRoot = createRequire(path.join(ROOT, 'package.json'))
function npmView(args, registry) {
  return new Promise((resolve) => {
    const npmCli = (() => { try { return requireRoot.resolve('npm/bin/npm-cli.js') } catch { return null } })()
    const cmd = npmCli ? process.execPath : 'npm'
    const p = spawn(cmd, [...(npmCli ? [npmCli] : []), 'view', ...args, '--json', `--registry=${registry}`], { cwd: ROOT, env: process.env, stdio: ['ignore', 'pipe', 'ignore'] })
    let out = ''
    p.stdout.on('data', (b) => { out += b })
    const t = setTimeout(() => p.kill('SIGKILL'), 30_000)
    p.on('close', (code) => { clearTimeout(t); try { resolve(code === 0 ? JSON.parse(out) : null) } catch { resolve(null) } })
    p.on('error', () => { clearTimeout(t); resolve(null) })
  })
}
function installedVersion(name) { try { return JSON.parse(fs.readFileSync(path.join(ROOT, 'node_modules', name, 'package.json'), 'utf8')).version } catch { return null } }
/** Does a published version's DSH requirement (engines / @deepseek-ai peers) accept this runtime? */
function acceptsRuntime(meta, semver) {
  const reqs = { ...(meta?.peerDependencies ?? {}) }
  for (const [k, v] of Object.entries(meta?.engines ?? {})) if (k === 'dsh' || k.startsWith('@deepseek-ai/')) reqs[k === 'dsh' ? '@deepseek-ai/dsh' : k] = v
  for (const [name, range] of Object.entries(reqs)) {
    if (!name.startsWith('@deepseek-ai/')) continue
    const have = name === '@deepseek-ai/dsh' ? dshVersion() : installedVersion(name)
    if (!have) continue
    try { if (!semver.satisfies(have, range, { includePrerelease: true })) return false } catch { return false }
  }
  return true
}
/** Newest published version of [name] whose DSH requirement this runtime meets (DSH's own advice on a version rejection). */
async function compatibleVersion(name, registry, exclude) {
  let semver; try { semver = requireRoot('semver') } catch { return null }
  const versions = await npmView([name, 'versions'], registry)
  const list = (Array.isArray(versions) ? versions : versions ? [versions] : []).filter((v) => v !== exclude).sort(semver.rcompare).slice(0, 25)
  for (const v of list) {
    const meta = await npmView([`${name}@${v}`, 'peerDependencies', 'engines'], registry)
    if (meta && acceptsRuntime(meta, semver)) return v
  }
  return null
}

/** npm publication of a GitHub `#path:` sub-package, matched by directory name and by the
 *  package's own repository / homepage / bugs pointing at the same GitHub owner. */
async function movedSubpackage(spec, registry) {
  const m = /^github:([^/#]+)\/[^#]+#path:\/?(.+?)\/?$/.exec(spec)
  if (!m) return null
  const owner = m[1].toLowerCase(), base = m[2].split('/').pop()
  const reg = String(registry).replace(/\/+$/, '')
  try {
    const res = await fetch(`${reg}/-/v1/search?text=${encodeURIComponent(base)}&size=20`, { signal: AbortSignal.timeout(30_000) })
    const names = ((await res.json())?.objects ?? []).map((o) => o?.package?.name).filter((n) => n === base || String(n).endsWith('/' + base))
    for (const n of names) {
      const meta = await (await fetch(`${reg}/${n.replace('/', '%2F')}/latest`, { signal: AbortSignal.timeout(30_000) })).json()
      const urls = [meta?.repository?.url ?? meta?.repository, meta?.homepage, meta?.bugs?.url ?? meta?.bugs].filter(Boolean).map((u) => String(u).toLowerCase())
      if (urls.some((u) => u.includes(`github.com/${owner}/`))) return `${n}@${meta.version}`
    }
  } catch {}
  return null
}

// ---- consent: what DSH / pnpm refuse until the person agrees ------------------------------
function consentNeeds(out) {
  const needs = []
  const ver = /allow-version (\S+) --dsh-version (\S+) --accept-risk/.exec(out)
  if (ver) {
    const req = /requirements (\{.*?\})\. /s.exec(out)?.[1]
    needs.push({ kind: 'version', key: ver[1], dsh: ver[2], text: `${ver[1]} 声明的 DSH 版本要求与 Omega 内置的 DSH ${ver[2]} 不一致${req ? '（' + req.slice(0, 160) + '）' : ''}，可能不稳定` })
  }
  const ign = /Ignored build scripts:\s*([^\n]+)/.exec(out)
  if (ign) for (const k of ign[1].split(',').map((s) => s.trim()).filter(Boolean)) needs.push({ kind: 'build', key: k, text: `依赖 ${k} 需要在安装时运行构建脚本` })
  const git = /allowBuilds:\s*\n([\s\S]*?): true/.exec(out)
  if (git) { const k = git[1].replace(/\s*\n\s*/g, '').trim(); needs.push({ kind: 'build', key: k, text: `GitHub 源码包 ${k.split('@http')[0]} 需要在安装时构建（运行其 prepare 脚本）` }) }
  if (/blockExoticSubdeps is enabled/.test(out)) needs.push({ kind: 'exotic', key: 'blockExoticSubdeps', text: '插件依赖了来自 Git/网址的子依赖，需要放行' })
  return needs
}

function applyConsent(needs) {
  const ws = path.join(PROFILE_DIR, 'pnpm-workspace.yaml')
  let t = fs.existsSync(ws) ? fs.readFileSync(ws, 'utf8') : 'packages:\n  - .\n'
  for (const n of needs) {
    if (n.kind === 'exotic' && !/blockExoticSubdeps/.test(t)) t += '\nblockExoticSubdeps: false\n'
    if (n.kind === 'build') {
      if (!/^allowBuilds:/m.test(t)) t += '\nallowBuilds:\n'
      const line = `  ${JSON.stringify(n.key)}: true\n`
      if (!t.includes(line)) t = t.replace(/^allowBuilds:\n/m, 'allowBuilds:\n' + line)
    }
  }
  fs.writeFileSync(ws, t)
}

/** Why registry package [target] cannot be a DSH plugin (null when it may be one, or when unknown). */
async function notAPlugin(target, registry) {
  const meta = await npmView([target, 'name', 'version', 'stub', 'dsh', 'description'], registry)
  if (!meta || typeof meta !== 'object' || Array.isArray(meta)) return null
  if (meta.dsh && !meta.stub) return null
  const name = meta.name ?? target.replace(/(?<=.)@[^@/]+$/, '')
  let gone = []
  const times = await npmView([name, 'time'], registry)
  const versions = await npmView([name, 'versions'], registry)
  if (times && typeof times === 'object') {
    const have = new Set(Array.isArray(versions) ? versions : versions ? [versions] : [])
    gone = Object.keys(times).filter((k) => k !== 'created' && k !== 'modified' && !have.has(k))
  }
  const what = meta.stub ? '作者的占位版本（"stub": true，只有 README 和 package.json，没有插件代码）' : '不是 DSH 插件（package.json 没有 dsh 清单）'
  return `npm 上的 ${name}@${meta.version} 是${what}，装上也没有任何工具可加载` +
    (gone.length ? `；作者曾发布的 ${gone.join('、')} 已从 npm 撤回` : '') +
    (meta.description ? `。包说明：${String(meta.description).slice(0, 120)}` : '') + '。需要作者发布正式版本后才能安装'
}

async function opAdd() {
  const spec = argv[1]
  if (!spec) return result({ op: 'add', ok: false, error: '缺少安装来源' })
  const registry = flag('--registry', 'https://registry.npmmirror.com')
  const consent = argv.includes('--consent')
  const perr = await ensureProfile(); if (perr) return result({ op: 'add', ok: false, error: perr })
  const before = profileDeps()
  let r, needs = [], applied = [], notes = []
  let target = spec
  // A GitHub source that is also published to npm installs from npm: the published package is
  // already built, so no git `prepare` (a full monorepo install) has to run on the phone.
  const npmName = flag('--npm-name')
  if (typeof npmName === 'string' && /^(github:|git\+|https?:\/\/github)/.test(spec)) {
    const v = await npmView([npmName, 'version'], registry)
    // 0.0.0-* is a staged-publishing placeholder (dsh-purge@0.0.0-stage: no code, a tarball pnpm
    // cannot read) — keep the GitHub source then.
    if (typeof v === 'string' && !/^0\.0\.0-/.test(v)) { target = `${npmName}@${v}`; notes.push(`使用 npm 已发布的 ${target}`) }
    else if (typeof v === 'string') notes.push(`npm 上的 ${npmName}@${v} 只是占位版本，改从 GitHub 源码安装`)
  }
  const swapped = target !== spec
  // A registry package that is not a DSH plugin at all (no `dsh` manifest), e.g. an author's
  // staged-publishing placeholder (dsh-purge@0.0.0-stage: `"stub": true`, only README +
  // package.json, and a tarball whose directory entry has an empty size field that pnpm rejects
  // with ERR_PNPM_TARBALL_SIBLING_FETCH_FAILED). Say so plainly instead of pnpm's tar error.
  if (!/^(github:|git\+|https?:|file:|link:|\.|\/)/.test(target)) {
    const why = await notAPlugin(target, registry)
    if (why) return result({ op: 'add', ok: false, pkg: null, consent: [], applied, notes, error: why, notPlugin: true })
  }
  for (let attempt = 0; attempt < 6; attempt++) {
    // A refused attempt (ignored builds, exotic sub-deps) can leave the package in the profile's
    // dependencies; DSH only selects packages that are new to the manifest after `pnpm add`, so
    // drop what the refused attempt left behind before retrying (exemptions etc. are kept).
    if (attempt > 0) forgetDeps(before)
    r = await run(['plugin', '--profile', PROFILE, 'add', target, `--registry=${registry}`])
    if (r.code === 0) break
    // The npm publication of a GitHub source would not install: fall back to the GitHub source itself.
    if (swapped && target !== spec && !/installation rejected: Plugin/.test(r.out) && !consentNeeds(r.out).length) {
      const why = r.out.trim().split('\n').filter((l) => /ERR_|error|×|╰/.test(l)).slice(-2).join(' ').slice(0, 200)
      notes.push(`npm 上的 ${target} 装不上（${why || '见日志'}），改从 GitHub 源码安装`)
      target = spec; continue
    }
    // Version rejection on a registry package: install the newest version this runtime supports.
    const rej = /installation rejected: Plugin (\S+)@(\S+) is incompatible/.exec(r.out)
    if (rej && !notes.some((n) => n.startsWith('兼容版本'))) {
      const v = await compatibleVersion(rej[1], registry, rej[2])
      if (v) { target = `${rej[1]}@${v}`; notes.push(`兼容版本：${rej[1]}@${rej[2]} 要求更新的 DSH，改装 ${v}`); continue }
    }
    // A monorepo sub-package that moved out of its GitHub repo (pnpm: "not a valid sub-directory")
    // installs from its npm publication when exactly that repo owner published it.
    if (target === spec && /ERR_PNPM_INVALID_PATH/.test(r.out)) {
      const moved = await movedSubpackage(spec, registry)
      if (moved) { target = moved; notes.push(`该子包已不在 GitHub 仓库中，改装 npm 上同一作者发布的 ${moved}`); continue }
    }
    needs = consentNeeds(r.out)
    if (!needs.length || !consent) break
    for (const n of needs) {
      if (n.kind === 'version') await run(['plugin', '--profile', PROFILE, 'allow-version', n.key, '--dsh-version', n.dsh, '--accept-risk'], 120_000)
    }
    applyConsent(needs); applied.push(...needs); needs = []
  }
  const after = profileDeps()
  const added = Object.keys(after).filter((k) => !(k in before))
  const pkg = added[0] ?? Object.keys(after).find((k) => spec === k || spec.startsWith(k + '@')) ?? null
  if (r.code === 0) {
    // DSH profiles turn pnpm's autoInstallPeers off, so a required peer of the plugin or of one of
    // its own dependencies (tongflow → zustand) is never installed and the import fails at boot.
    const peers = pkg ? missingPeers(pkg) : []
    if (peers.length) {
      const keep = profileDeps()
      const pr = await run(['plugin', '--profile', PROFILE, 'add', ...peers, `--registry=${registry}`])
      if (pr.code === 0) notes.push('补装插件依赖库声明的必需依赖：' + peers.join(', '))
      else { forgetDeps(keep); notes.push('未能补装依赖库声明的 ' + peers.join(', ')) }
    }
    if (pkg) notes.push(...await repairPackage(pkg))
    return result({ op: 'add', ok: true, pkg, spec: after[pkg] ?? target, applied, notes })
  }
  const tail = r.out.trim().split('\n').filter((l) => /ERR_|error|Error|rejected|failed|×|╰/.test(l)).slice(-4).join(' ').slice(0, 600)
  result({ op: 'add', ok: false, pkg, consent: needs, applied, notes, error: tail || r.out.trim().split('\n').slice(-3).join(' ').slice(0, 600) })
}

async function opRemove() {
  const pkg = argv[1]
  const r = await run(['plugin', '--profile', PROFILE, 'remove', pkg])
  result({ op: 'remove', ok: r.code === 0, pkg, error: r.code === 0 ? null : r.out.trim().split('\n').slice(-3).join(' ').slice(0, 400) })
}

// ---- user agent presets ------------------------------------------------------------------------
// Plugins built for DSH 0.1 (dsh-ai-novel-writer) install an agent preset as a directory under
// $DSH_HOME/.agent-presets/<id>/ (preset.yml + agent.cordis.yml), which 0.1's dsh-agent-presets
// loaded. DSH 0.2.2-rc.5 has no such loader: presets are `@deepseek-ai/dsh-agent-preset` rows in
// the Cordis composition. Before every boot each installed directory becomes one such row in an
// overlay patch Omega owns (the profile's own files are not edited). Only these 0.1 → 0.2 config
// renames are applied: dsh-persona `text` → `prefix`. Ids that collide with a preset the bundles
// already ship, and files that do not parse, are skipped with a note.
const SHIPPED_PRESETS = new Set(['standard', 'ptc', 'minimal', 'cordis'])
async function userPresetPatch() {
  const root = path.join(process.env.DSH_HOME || path.join(HOME, '.dsh'), '.agent-presets')
  const out = path.join(PROFILE_DIR, 'omega-user-presets.patch.yml')
  let ids = []; try { ids = fs.readdirSync(root, { withFileTypes: true }).filter((d) => d.isDirectory()).map((d) => d.name) } catch {}
  let YAML = null
  try { YAML = await import(pathToFileURL(requireRoot.resolve('yaml')).href) } catch {}
  const rows = [], notes = []
  for (const id of ids.sort()) {
    if (SHIPPED_PRESETS.has(id) || !/^[a-z0-9][a-z0-9._-]*$/i.test(id)) { notes.push(`跳过预设目录 ${id}`); continue }
    try {
      const meta = YAML.parse(fs.readFileSync(path.join(root, id, 'preset.yml'), 'utf8')) ?? {}
      const plugins = YAML.parse(fs.readFileSync(path.join(root, id, 'agent.cordis.yml'), 'utf8'))
      if (!Array.isArray(plugins)) throw new Error('agent.cordis.yml 不是条目列表')
      for (const row of plugins) {
        if (row?.name === '@deepseek-ai/dsh-persona' && row.config && typeof row.config.text === 'string' && row.config.prefix === undefined) {
          const { text, ...rest } = row.config; row.config = { ...rest, prefix: text }
        }
      }
      rows.push({ id: `omega-user-preset-${id}`, name: '@deepseek-ai/dsh-agent-preset', config: { id, ...(meta.name ? { name: String(meta.name) } : {}), ...(meta.description ? { description: String(meta.description) } : {}), order: 50, plugins } })
    } catch (e) { notes.push(`用户预设 ${id} 无法读取：${String(e?.message || e).slice(0, 200)}`) }
  }
  for (const n of notes) process.stderr.write('[omega] ' + n + '\n')
  if (!rows.length) { try { fs.rmSync(out, { force: true }) } catch {} ; return [] }
  // JSON is valid YAML; the loader reads this file like any --patch overlay.
  writeReplacing(out, '# Omega: DSH 0.1 user presets bridged into DSH 0.2 preset rows (regenerated on every boot).\n' + JSON.stringify([{ insert: rows }], null, 2) + '\n')
  return [out]
}

// ---- boot + status --------------------------------------------------------------------------
async function boot(port) {
  const perr = await ensureProfile(); if (perr) throw new Error(perr)
  await syncProfile()
  await repairProfile()
  const { runProfile } = await import(pathToFileURL(path.join(DSH_PKG, 'lib/profile-boot.js')).href)
  let env
  try { env = (await import(pathToFileURL(path.join(ROOT, 'node_modules/@deepseek-ai/dsh-app-boot/lib/index.js')).href)).loadLayeredEnv('dsh') } catch {}
  let patchFiles = []
  try { patchFiles = await userPresetPatch() } catch (e) { process.stderr.write(`[omega] user presets: ${e?.message || e}\n`) }
  const { ctx } = await runProfile({ environment: env, profile: PROFILE, patchFiles, args: ['--no-open', '--host', '127.0.0.1', '--port', String(port)] })
  return ctx
}

async function status(ctx) {
  let pm = null
  for (let i = 0; i < 20 && !pm; i++) { try { pm = ctx.get('pluginManager') } catch {} ; if (!pm) await new Promise((r) => setTimeout(r, 500)) }
  const fibers = new Map()
  for (const e of ctx.loader?.entries?.() ?? []) {
    fibers.set(e.id, {
      id: e.id, name: e.options?.name ?? null,
      state: e.fiber ? (STATE[e.fiber.state] ?? String(e.fiber.state)) : (e.options?.disabled ? 'DISABLED' : 'NONE'),
      error: e.fiber?.error ? String(e.fiber.error?.message || e.fiber.error).slice(0, 400) : null,
    })
  }
  const deps = profileDeps()
  let bundles = []
  try { const b = await pm?.listBundles(); bundles = (b?.bundles ?? b ?? []) } catch (e) { bundles = []; }
  const plugins = bundles.filter((b) => b && b.name in deps).map((b) => {
    const ids = (b.rows ?? []).map((r) => r.entryId).filter(Boolean)
    const rows = [...fibers.values()].filter((f) => ids.some((id) => f.id === id || f.id.startsWith(id + '/') || f.id.startsWith(id + ':')))
    const bad = rows.filter((f) => f.state !== 'ACTIVE' && f.state !== 'DISABLED')
    // A bundle whose every entry is off by default (dsh-nexttavern-amber, an optional skin) loaded
    // correctly; it is reported as such rather than as a failure.
    const allOff = rows.length > 0 && rows.every((f) => f.state === 'DISABLED')
    const err = b.error ? (b.error.message ?? (b.error.code ? b.error.code + (b.error.diagnostic ? '：' + String(b.error.diagnostic).slice(0, 300) : '') : JSON.stringify(b.error))) : null
    return {
      pkg: b.name, enabled: !!b.enabled,
      ok: !err && ids.length > 0 && (rows.some((f) => f.state === 'ACTIVE') || allOff) && bad.length === 0,
      ...(allOff ? { disabledByDefault: true } : {}),
      error: err ?? (ids.length === 0 ? '插件没有可加载的条目' : bad.map((f) => `${f.id}: ${f.state}${f.error ? ' ' + f.error : ''}`).join('; ') || null),
      rows: rows.map((f) => ({ id: f.id, state: f.state, error: f.error })),
    }
  })
  const tools = pluginTools(ctx)
  for (const p of plugins) p.tools = tools.filter((t) => t.pkg === p.pkg).map((t) => t.name)
  return { dsh: dshVersion(), node: process.versions.node, profile: PROFILE, plugins, fibers: fibers.size }
}

// ---- plugin-owned tools ---------------------------------------------------------------------
// DSH's ToolsService does not record which package registered a tool, so `serve` wraps
// register() before boot and attributes each call to the profile package on its call stack.
const toolOwners = new Map() // tool name -> package
async function hookToolOwners() {
  try {
    const m = await import(pathToFileURL(path.join(ROOT, 'node_modules/@deepseek-ai/dsh-tools/lib/index.js')).href)
    const S = m.ToolsService ?? m.default
    if (!S?.prototype?.register || S.prototype.register.__omega) return false
    const orig = S.prototype.register
    const wrapped = function (definition, options) {
      try {
        const deps = profileDeps()
        const hits = [...String(new Error().stack).matchAll(/node_modules\/((?:@[^/]+\/)?[^/]+)\//g)].map((x) => x[1]).filter((n) => n in deps)
        if (hits.length && definition?.name) toolOwners.set(definition.name, hits[hits.length - 1])
      } catch {}
      return orig.call(this, definition, options)
    }
    wrapped.__omega = true
    S.prototype.register = wrapped
    return true
  } catch { return false }
}
function pluginTools(ctx) {
  let defs = []
  try { defs = ctx.tools?.definitions?.() ?? [] } catch {}
  return defs.filter((d) => toolOwners.has(d.name)).map((d) => ({
    name: d.name, pkg: toolOwners.get(d.name), description: String(d.description ?? '').slice(0, 2000),
    parameters: d.parameters ?? d.inputSchema ?? null,
  }))
}
/** Tool output as text. DSH 0.2 renders with render(args, value) and returns content parts;
 *  older DSH rendered render(value) to a string or { text }. */
function renderToolText(def, args, v) {
  const flat = (r) => Array.isArray(r) ? r.filter((x) => x && x.type === 'text').map((x) => x.text).join('\n')
    : typeof r === 'string' ? r : r?.text ?? null
  try { const t = flat(def.output?.render?.(args, v)); if (t != null && t !== 'undefined') return t } catch {}
  try { const t = flat(def.output?.render?.(v)); if (t != null) return t } catch {}
  return typeof v === 'string' ? v : JSON.stringify(v)
}
const toolResultText = (result) => (result?.content ?? []).map((c) => c?.type === 'text' ? c.text : JSON.stringify(c)).join('\n')

/** A tool that exists only inside an agent preset (dsh-ai-novel-writer mounts novel_read /
 *  novel_apply_change in its dedicated preset and keeps them out of the host catalog) runs in a
 *  short-lived DSH session created under that preset with the given working directory, through
 *  DSH's own tool pipeline, so the preset's policy and approval gates apply exactly as in a chat. */
async function execPresetTool(ctx, p) {
  const presets = ctx.get('agentPresets')
  if (!presets) return { ok: false, output: '当前 DSH 未加载智能体预设服务，无法在预设中运行工具' }
  if (!p.cwd || !path.isAbsolute(String(p.cwd))) return { ok: false, output: '在预设中运行工具需要绝对路径的工作目录（cwd）' }
  const cwd = String(p.cwd)
  fs.mkdirSync(cwd, { recursive: true })
  let workspace = null
  try { workspace = await ctx.get('workspaceRegistry')?.create(cwd) } catch {}
  let resolved
  try { resolved = (await presets.resolve(String(p.preset))).id } catch (e) { return { ok: false, output: `找不到智能体预设 ${p.preset}：` + String(e?.message || e).slice(0, 400) } }
  const ac = new AbortController()
  const timeoutMs = Math.min(Number(p.timeoutMs) || 60000, 600000)
  const t = setTimeout(() => ac.abort(), timeoutMs)
  let handle
  try {
    let selection = {}
    try { selection = { ...(ctx.get('agentDefaultModel')?.currentSelection() ?? {}) } } catch {}
    handle = await ctx.agents.create({
      sessionId: `session-omega-${randomUUID()}`,
      agentOptions: selection,
      meta: { cwd, agentPreset: resolved },
      setup: async (agentCtx) => { await presets.mount(agentCtx, resolved) },
    })
    const agent = handle.agent ?? handle
    const callId = p.callId ?? `omega-${Date.now()}`
    const batch = await ctx.tools.execute({ calls: [{ id: callId, name: p.name, arguments: JSON.stringify(p.args ?? {}) }], agent, signal: ac.signal })
    const r = batch.results.find((x) => x.callId === callId)?.result
    const text = String(toolResultText(r) ?? '')
    return { ok: !!r && !r.isError, preset: resolved, cwd, workspaceId: workspace?.id ?? null, output: text.slice(0, 65536), truncated: text.length > 65536 }
  } catch (e) {
    return { ok: false, timeout: ac.signal.aborted, output: (ac.signal.aborted ? '超时：' : '') + String(e?.message || e).slice(0, 2000) }
  } finally {
    clearTimeout(t)
    try { await Promise.race([handle?.dispose?.(), new Promise((r) => setTimeout(r, 3000))]) } catch {}
  }
}

async function execTool(ctx, p) {
  if (p.preset) return execPresetTool(ctx, p)
  const def = (() => { try { return ctx.tools?.get?.(p.name) } catch { return undefined } })()
  if (!def || !toolOwners.has(p.name)) return { ok: false, output: `DSH 中没有插件工具 ${p.name}` }
  const ac = new AbortController()
  const timeoutMs = Math.min(Number(p.timeoutMs) || 60000, 600000)
  const t = setTimeout(() => ac.abort(), timeoutMs)
  const run = { name: p.name, args: p.args ?? {}, arguments: p.args ?? {}, callId: p.callId ?? `omega-${Date.now()}`, signal: ac.signal, deferContext() {}, concludeTurn() {} }
  try {
    const v = await def.execute(p.args ?? {}, run)
    const text = String(renderToolText(def, p.args ?? {}, v) ?? '')
    return { ok: true, output: text.slice(0, 65536), truncated: text.length > 65536 }
  } catch (e) {
    return { ok: false, timeout: ac.signal.aborted, output: (ac.signal.aborted ? '超时：' : '') + String(e?.message || e).slice(0, 2000) }
  } finally { clearTimeout(t) }
}

/** Register (or reuse) a DSH workspace for a directory; plugins address workspaces by id. */
async function ensureWorkspace(ctx, p) {
  try {
    if (!p.path || !path.isAbsolute(String(p.path))) return { ok: false, error: '需要绝对路径' }
    fs.mkdirSync(String(p.path), { recursive: true })
    const w = await ctx.get('workspaceRegistry').create(String(p.path), p.title)
    return { ok: true, id: w.id, path: w.path }
  } catch (e) { return { ok: false, error: String(e?.message || e).slice(0, 600) } }
}

async function opProbe() {
  const t = setTimeout(() => { result({ op: 'probe', ok: false, error: '启动超时' }); process.exit(3) }, Number(flag('--timeout', 120000)))
  await hookToolOwners()
  let ctx
  try { ctx = await boot(0) } catch (e) { clearTimeout(t); result({ op: 'probe', ok: false, error: 'DSH 启动失败：' + String(e?.message || e).slice(0, 600) }); process.exit(2) }
  await new Promise((r) => setTimeout(r, 2500))
  const s = await status(ctx)
  clearTimeout(t)
  result({ op: 'probe', ok: true, ...s })
  setTimeout(() => process.exit(0), 100)
}

async function opServe() {
  const out = (o) => { try { fs.writeSync(1, JSON.stringify(o) + '\n') } catch {} }
  const notify = (method, params) => out({ jsonrpc: '2.0', method, params })
  notify('hello', { dsh: dshVersion(), node: process.versions.node, profile: PROFILE })
  const hooked = await hookToolOwners()
  if (!hooked) process.stderr.write('[omega] 无法识别插件工具归属（dsh-tools 未找到）\n')
  let ctx = null, last = null, bootErr = null
  const ready = boot(Number(flag('--port', 0))).then(async (c) => {
    ctx = c
    await new Promise((r) => setTimeout(r, 2500))
    last = { phase: 'loaded', ...(await status(ctx)) }
    notify('status', last)
  }).catch((e) => { bootErr = String(e?.stack || e); last = { phase: 'failed', error: 'DSH 启动失败：' + String(e?.message || e).slice(0, 600), plugins: [] }; notify('status', last) })
  readline.createInterface({ input: process.stdin }).on('line', async (line) => {
    let m; try { m = JSON.parse(line) } catch { return }
    if (!m || m.id == null) return
    const reply = (result) => out({ jsonrpc: '2.0', id: m.id, result })
    if (m.method === 'ping') return reply({ pong: true })
    if (m.method === 'status') { await ready; if (ctx) last = { phase: 'loaded', ...(await status(ctx)) }; return reply(last) }
    if (m.method === 'tools.list') { await ready; return reply(ctx ? pluginTools(ctx) : []) }
    if (m.method === 'tools.execute') { await ready; return reply(ctx ? await execTool(ctx, m.params ?? {}) : { ok: false, output: last?.error ?? 'DSH 未启动' }) }
    if (m.method === 'workspace.ensure') { await ready; return reply(ctx ? await ensureWorkspace(ctx, m.params ?? {}) : { ok: false, error: last?.error ?? 'DSH 未启动' }) }
    if (m.method === 'shutdown') { reply(true); try { await Promise.race([ctx?.registry?.dispose?.(), new Promise((r) => setTimeout(r, 3000))]) } catch {} ; setTimeout(() => process.exit(0), 50); return }
    out({ jsonrpc: '2.0', id: m.id, error: { code: -32601, message: 'unknown method ' + m.method } })
  }).on('close', () => setTimeout(() => process.exit(0), 100))
}

const ops = { add: opAdd, remove: opRemove, probe: opProbe, serve: opServe }
if (!ops[op]) { result({ ok: false, error: 'usage: omega-dsh.mjs add|remove|probe|serve' }); process.exit(2) }
if (!fs.existsSync(DSH_BIN)) { result({ op, ok: false, error: `DSH 未安装（${DSH_BIN}）` }); process.exit(2) }
await ops[op]()
