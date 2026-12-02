#!/usr/bin/env bash
# Omega sandbox chain on a native arm64 Linux kernel (GitHub ubuntu-24.04-arm), the part the
# x86_64 emulator cannot run (ARM proot under ARM translation crashes in proot's own probe):
#   proot (OpenMinis fork, built for linux-arm64; distro proot only as a labelled fallback)
#   + the bundled Alpine 3.23 aarch64 rootfs (assets/alpine-minirootfs.tar.gz)
#   → shell echo, file write/read, setup.sh (Node 24 + DSH + pnpm), omega-dsh add/probe/serve.
# Usage: sandbox-arm64.sh <src/android dir> <outdir>
set -uo pipefail
SRC="$1"; OUT="$2"; mkdir -p "$OUT"; RES="$OUT/results.txt"; : > "$RES"
fail=0
note() { echo "$*" | tee -a "$RES"; }
bad() { note "FAIL $*"; echo "::error::$*"; fail=1; }

sudo apt-get update -qq >/dev/null 2>&1; sudo apt-get install -y -qq libtalloc-dev build-essential lld >/dev/null 2>&1
git clone --depth 1 https://github.com/OpenMinis/proot.git /tmp/proot >/dev/null 2>&1
# The fork's ashmem extension includes the Android-only uapi header <linux/ashmem.h>; give the
# Linux build the same (tiny, ioctl-numbers-only) header the NDK sysroot carries.
mkdir -p /tmp/inc/linux
cat > /tmp/inc/linux/ashmem.h <<'H'
#ifndef _UAPI_LINUX_ASHMEM_H
#define _UAPI_LINUX_ASHMEM_H
#include <linux/ioctl.h>
#include <linux/types.h>
#define ASHMEM_NAME_LEN 256
#define ASHMEM_NAME_DEF "dev/ashmem"
#define ASHMEM_NOT_PURGED 0
#define ASHMEM_WAS_PURGED 1
#define ASHMEM_IS_UNPINNED 0
#define ASHMEM_IS_PINNED 1
struct ashmem_pin { __u32 offset; __u32 len; };
#define __ASHMEMIOC 0x77
#define ASHMEM_SET_NAME _IOW(__ASHMEMIOC, 1, char[ASHMEM_NAME_LEN])
#define ASHMEM_GET_NAME _IOR(__ASHMEMIOC, 2, char[ASHMEM_NAME_LEN])
#define ASHMEM_SET_SIZE _IOW(__ASHMEMIOC, 3, size_t)
#define ASHMEM_GET_SIZE _IO(__ASHMEMIOC, 4)
#define ASHMEM_SET_PROT_MASK _IOW(__ASHMEMIOC, 5, unsigned long)
#define ASHMEM_GET_PROT_MASK _IO(__ASHMEMIOC, 6)
#define ASHMEM_PIN _IOW(__ASHMEMIOC, 7, struct ashmem_pin)
#define ASHMEM_UNPIN _IOW(__ASHMEMIOC, 8, struct ashmem_pin)
#define ASHMEM_GET_PIN_STATUS _IO(__ASHMEMIOC, 9)
#define ASHMEM_PURGE_ALL_CACHES _IO(__ASHMEMIOC, 10)
#endif
H
# HAS_LOADER_32BIT= : the fork's arch.h asks for a 32-bit (-m32) loader on aarch64, which the
# host gcc cannot build; the Alpine aarch64 rootfs never runs 32-bit code, so build without it.
# The loader links with --rosegment, an LLD option (the app's NDK build uses LLD); GNU ld rejects
# it, so the loader link uses LLD here too (LOADER_LDFLAGS from the environment is appended to).
# (Run 46827258354 failed here: that commit linked the loader with GNU ld.) If lld could not be
# installed, --rosegment is dropped instead and the fallback is reported.
if command -v ld.lld >/dev/null 2>&1; then LLD=-fuse-ld=lld; else LLD=; sed -i 's/,--rosegment//' /tmp/proot/src/GNUmakefile; note "INFO lld not installed: loader linked by GNU ld without --rosegment"; fi
if C_INCLUDE_PATH=/tmp/inc LOADER_LDFLAGS="$LLD" make -C /tmp/proot/src -j4 HAS_LOADER_32BIT= > "$OUT/proot-build.log" 2>&1 && [ -x /tmp/proot/src/proot ]; then
  P=/tmp/proot/src/proot; note "INFO proot: OpenMinis fork $(git -C /tmp/proot rev-parse --short HEAD) built for linux-arm64"
else
  grep -E "error|Error" "$OUT/proot-build.log" | head -20
  bad "OpenMinis proot fork does not build for linux-arm64 (proot-build.log)"; echo "=== results ==="; cat "$RES"; exit 1
fi
export PROOT_TMP_DIR=/tmp/proot-tmp; mkdir -p "$PROOT_TMP_DIR"
R=/tmp/omega-rootfs; rm -rf "$R"; mkdir -p "$R"
tar xzf "$SRC/app/src/main/assets/alpine-minirootfs.tar.gz" -C "$R" 2>/dev/null || { bad "cannot unpack bundled rootfs"; exit 1; }
cp /etc/resolv.conf "$R/etc/resolv.conf"
note "INFO rootfs: Alpine $(cat "$R/etc/alpine-release") $(uname -m)"
# Same proot arguments the app uses (PRootKernel.buildProotCommand), minus the Android-only binds.
run() { "$P" -0 --link2symlink -r "$R" -b /dev -b /proc -b /sys -w /root --fake-netlink /usr/bin/env -i HOME=/root \
  PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin LANG=C.UTF-8 /bin/sh -c "$1"; }

run 'echo omega-shell-$((6*7)); uname -m' > "$OUT/echo.txt" 2>&1
if ! grep -q omega-shell-42 "$OUT/echo.txt"; then
  # the app's SeccompFallbackPolicy retries once without proot's seccomp fast path; do the same
  export PROOT_NO_SECCOMP=1; run 'echo omega-shell-$((6*7)); uname -m' > "$OUT/echo2.txt" 2>&1
  grep -q omega-shell-42 "$OUT/echo2.txt" && note "INFO shell needed PROOT_NO_SECCOMP=1 on this kernel (the app retries the same way)" || unset PROOT_NO_SECCOMP
fi
grep -q omega-shell-42 "$OUT/echo.txt" "$OUT/echo2.txt" 2>/dev/null && note "PASS shell echo under proot" || bad "shell echo: $(head -c 300 "$OUT/echo.txt")"
run 'mkdir -p /root/ci && printf tok-%s 4242 > /root/ci/f.txt'
run 'cat /root/ci/f.txt' | grep -q tok-4242 && note "PASS file write → read under proot" || bad "file round trip under proot"

mkdir -p "$R/root/.omega/dsh"; cp "$SRC"/app/src/main/assets/omega/dsh/* "$R/root/.omega/dsh/"
start=$(date +%s)
run 'sh /root/.omega/dsh/setup.sh /root/.omega/dsh 0.2.2-rc.5 https://registry.npmmirror.com' > "$OUT/setup.txt" 2>&1
grep -q '^SETUP_OK' "$OUT/setup.txt" && note "PASS setup.sh under proot: $(grep '^SETUP_OK' "$OUT/setup.txt") in $(( $(date +%s) - start ))s" \
  || { bad "setup.sh under proot: $(tail -3 "$OUT/setup.txt" | tr '\n' ' ')"; echo "=== results ==="; cat "$RES"; exit 1; }
E='cd /root/.omega/dsh && export OMEGA_DSH_ROOT=/root/.omega/dsh OMEGA_DSH_PROFILE=omega &&'
run "$E node omega-dsh.mjs add @furongjun1999/dsh-memory" > "$OUT/dsh-add.txt" 2>&1
grep '^OMEGA_DSH ' "$OUT/dsh-add.txt" | tail -1 | grep -q '"ok":true' && note "PASS omega-dsh add under proot" || bad "omega-dsh add: $(grep '^OMEGA_DSH' "$OUT/dsh-add.txt" | tail -1 | cut -c1-300)"
run "$E node omega-dsh.mjs probe --timeout 240000" > "$OUT/dsh-probe.txt" 2>&1
if grep '^OMEGA_DSH ' "$OUT/dsh-probe.txt" | tail -1 | cut -c11- | python3 -c 'import json,sys; r=json.load(sys.stdin); sys.exit(0 if any(p["pkg"]=="@furongjun1999/dsh-memory" and p["ok"] for p in r.get("plugins",[])) else 1)'; then
  note "PASS DSH probe under proot: dsh-memory ACTIVE"; else bad "DSH probe under proot: $(grep '^OMEGA_DSH' "$OUT/dsh-probe.txt" | tail -1 | cut -c1-300)"; fi
# serve: JSON-RPC status + tools.list + shutdown (what the app's DshHostManager speaks)
printf '%s\n' '{"jsonrpc":"2.0","id":1,"method":"status"}' '{"jsonrpc":"2.0","id":2,"method":"tools.list"}' > "$R/root/rpc.txt"
printf '%s\n' '{"jsonrpc":"2.0","id":3,"method":"shutdown"}' > "$R/root/rpc2.txt"
run "$E (sleep 1; cat /root/rpc.txt; sleep 200; cat /root/rpc2.txt; sleep 10) | timeout 300 node omega-dsh.mjs serve --port 18790" > "$OUT/dsh-serve.txt" 2>"$OUT/dsh-serve.err"
python3 - "$OUT/dsh-serve.txt" <<'PY' && note "PASS omega-dsh serve: status + tools.list + shutdown ($(cat "$OUT/serve-tools.txt"))" || bad "omega-dsh serve RPC (see dsh-serve.txt)"
import json,sys
msgs=[]
for l in open(sys.argv[1]):
    try: msgs.append(json.loads(l)) if l.startswith("{") else None
    except Exception: pass
by={m.get('id'):m for m in msgs if 'id' in m}
st=by.get(1,{}).get('result') or {}
ok=st.get('phase')=='loaded' and any(p.get('pkg')=='@furongjun1999/dsh-memory' and p.get('ok') for p in st.get('plugins',[]))
tools=by.get(2,{}).get('result')
open(sys.argv[1].rsplit('/',1)[0]+'/serve-tools.txt','w').write('tools: '+', '.join(t['name']+'@'+t['pkg'] for t in (tools or []))[:300] or 'tools: none')
sys.exit(0 if ok and isinstance(tools,list) and by.get(3,{}).get('result') is True else 1)
PY
grep -oE 'http://127\.0\.0\.1:18790/\?token=' "$OUT/dsh-serve.err" "$OUT/dsh-serve.txt" >/dev/null 2>&1 && note "PASS DSH web UI announced on 127.0.0.1:18790" || note "WARN DSH web UI URL not seen in serve output"
echo "=== results ==="; cat "$RES"
exit $fail
