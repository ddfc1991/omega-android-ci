#!/usr/bin/env python3
"""Omega DSH catalog check: every plugin in the DSH mobile plugin catalog (dsh-mobile-plugin-catalog,
the list Omega marks 「移动目录收录」) is installed, booted and judged by Omega's shipped DSH host
scripts (assets/omega/dsh/{setup.sh,omega-dsh.mjs}) on the real DeepSeek Harness.

  dsh_catalog.py <omega-dsh.mjs> <dsh-root> <out-dir> [index ...]

Each plugin gets its own DSH profile (OMEGA_DSH_PROFILE=c<NN>) so one plugin cannot mask another.
`--consent` is passed: it stands for the person tapping 「允许并安装」 when the plugin needs build
scripts / a version exemption; the table says which plugins needed it.
Writes <out-dir>/dsh-catalog.json and dsh-catalog.md. Exit 1 when a plugin named in OMEGA_DSH_MUST
(comma-separated "owner/name" substrings) does not work, or fewer than OMEGA_DSH_MIN plugins work.
"""
import json, os, re, subprocess, sys, time, urllib.request, concurrent.futures as cf

MJS, ROOT, OUT = sys.argv[1:4]
ONLY = {int(x) for x in sys.argv[4:]}
os.makedirs(OUT, exist_ok=True)
REG = os.environ.get('OMEGA_DSH_REGISTRY', 'https://registry.npmmirror.com')
PAR = int(os.environ.get('OMEGA_DSH_PAR', '3'))

def get(u, t=30):
    return urllib.request.urlopen(urllib.request.Request(u, headers={'User-Agent': 'omega-ci'}), timeout=t).read().decode()

cat = None
for u in ['https://cdn.jsdelivr.net/npm/dsh-mobile-plugin-catalog/plugins.json',
          'https://unpkg.com/dsh-mobile-plugin-catalog/plugins.json']:
    try: cat = json.loads(get(u)); break
    except Exception as e: print('catalog', u, e)
if not cat: print('no catalog'); sys.exit(0)
plugins = cat['plugins']

def npm_name(p, spec):
    if p.get('npm'): return p['npm']
    m = re.match(r'github:([^/#]+)/([^#]+)(?:#path:(/.*))?$', spec)
    if not m: return None
    sub = (m.group(3) or '').strip('/')
    owner, repo = m.group(1), m.group(2)
    try:  # renamed repos (github.com redirects; raw.githubusercontent.com does not)
        final = urllib.request.urlopen(urllib.request.Request(f'https://github.com/{owner}/{repo}', method='HEAD', headers={'User-Agent': 'omega-ci'}), timeout=20).geturl()
        mm = re.match(r'https://github.com/([^/]+)/([^/?#]+)', final)
        if mm: owner, repo = mm.group(1), mm.group(2)
    except Exception: pass
    for br in ('HEAD', 'main', 'master'):
        try:
            j = json.loads(get(f"https://raw.githubusercontent.com/{owner}/{repo}/{br}/{sub + '/' if sub else ''}package.json"))
            return None if j.get('private') else j.get('name')
        except Exception: pass
    return None

def omega(args, prof, timeout):
    env = dict(os.environ, OMEGA_DSH_ROOT=ROOT, OMEGA_DSH_PROFILE=prof)
    r = subprocess.run(['node', MJS] + args, env=env, capture_output=True, text=True, timeout=timeout, cwd=ROOT)
    line = [l for l in r.stdout.splitlines() if l.startswith('OMEGA_DSH ')]
    return (json.loads(line[-1][10:]) if line else {'ok': False, 'error': f'no result (rc={r.returncode}) ' + r.stderr.strip()[-400:]}), r.stderr

def one(ip):
    i, p = ip
    spec = p['install'].split(' add ', 1)[1].strip()
    name = f"{p['owner']}/{p['name']}"
    prof = f'c{i:02d}'
    t0 = time.time()
    row = {'i': i, 'plugin': name, 'spec': spec, 'category': p.get('category')}
    try:
        nn = npm_name(p, spec)
        args = ['add', spec, '--consent', '--registry', REG] + (['--npm-name', nn] if nn else [])
        add, err = omega(args, prof, 1200)
        row['add'] = add
        if add.get('ok'):
            pr, perr = omega(['probe', '--timeout', '150000'], prof, 200)
            row['probe_ok'] = pr.get('ok')
            mine = [x for x in pr.get('plugins', []) if x.get('pkg') == add.get('pkg')]
            row['result'] = mine[0] if mine else None
            row['works'] = bool(mine and mine[0].get('ok'))
            row['cause'] = None if row['works'] else (pr.get('error') or (mine[0].get('error') if mine else 'DSH 插件管理器未列出该插件'))
            row['log'] = [l for l in perr.splitlines() if l.strip()][-25:]
        else:
            row['works'] = False
            row['cause'] = ('需要授权：' + '; '.join(c['text'] for c in add.get('consent', []))) if add.get('consent') else ('安装失败：' + str(add.get('error')))
            row['log'] = [l for l in err.splitlines() if l.strip()][-25:]
    except Exception as e:
        row['works'] = False; row['cause'] = f'runner: {e}'
    row['consent'] = [a.get('text') for a in (row.get('add') or {}).get('applied', [])]
    row['notes'] = (row.get('add') or {}).get('notes', [])
    row['secs'] = round(time.time() - t0)
    print(json.dumps({k: row.get(k) for k in ('i', 'plugin', 'works', 'cause', 'consent', 'notes', 'secs')}, ensure_ascii=False), flush=True)
    return row

todo = [(i, p) for i, p in enumerate(plugins) if not ONLY or i in ONLY]
with cf.ThreadPoolExecutor(PAR) as ex:
    rows = sorted(ex.map(one, todo), key=lambda r: r['i'])
json.dump({'catalog_updated': cat.get('updated'), 'count': len(plugins), 'rows': rows}, open(os.path.join(OUT, 'dsh-catalog.json'), 'w'), ensure_ascii=False, indent=1)
with open(os.path.join(OUT, 'dsh-catalog.md'), 'w') as f:
    f.write(f"| # | 插件 | 可用 | 原因 / 说明 |\n|---|---|---|---|\n")
    for r in rows:
        note = r['cause'] or '; '.join((r.get('notes') or []) + (['授权：' + '；'.join(r['consent'])] if r.get('consent') else [])) or ''
        f.write(f"| {r['i']} | {r['plugin']} | {'✅' if r['works'] else '❌'} | {str(note).replace('|', '/')[:300]} |\n")
ok = sum(1 for r in rows if r['works'])
print(f'DSH catalog: {ok}/{len(rows)} work')
must = [m.strip() for m in os.environ.get('OMEGA_DSH_MUST', '').split(',') if m.strip()]
bad = [m for m in must if not any(m in r['plugin'] and r['works'] for r in rows)]
need = int(os.environ.get('OMEGA_DSH_MIN', '0'))
if bad: print('MUST-WORK plugins failing: ' + ', '.join(bad))
if ok < need: print(f'only {ok} plugins work, need >= {need}')
sys.exit(1 if bad or ok < need else 0)
