#!/bin/sh
# Omega DSH runtime setup (inside the Omega Alpine sandbox; also run verbatim by CI in an
# Alpine 3.23 aarch64 container). Idempotent.
#   setup.sh <root> <dsh-version> [registry]
# Installs Alpine's nodejs (>= 24.9, Alpine 3.23) + npm + git, then the real DeepSeek Harness
# (@deepseek-ai/dsh, MIT) and pnpm (which DSH's plugin manager runs) into <root>/node_modules. Optional native extras (desktop automation,
# speech, LibreOffice) are skipped with --omit=optional; npm install scripts are not run.
# Progress lines start with "PROGRESS "; the last line is "SETUP_OK <node> <dsh>" or "SETUP_FAIL <reason>".
set -u
ROOT=${1:?root}; VER=${2:?version}; REG=${3:-https://registry.npmmirror.com}
mkdir -p "$ROOT" || { echo "SETUP_FAIL 无法创建 $ROOT"; exit 1; }
cd "$ROOT" || exit 1

node_ok() {
  command -v node >/dev/null 2>&1 || return 1
  node -e 'const [a,b]=process.versions.node.split(".").map(Number);process.exit(a>24||(a===24&&b>=9)?0:1)'
}
if ! node_ok || ! command -v npm >/dev/null 2>&1 || ! command -v git >/dev/null 2>&1; then
  echo "PROGRESS 安装 Node.js / npm / git（Alpine 软件源）…"
  apk add --no-cache nodejs npm git >/dev/null 2>&1 || apk add --no-cache nodejs npm git 2>&1 | tail -n 3
fi
if ! node_ok; then
  have=$(node --version 2>/dev/null || echo none)
  echo "SETUP_FAIL 沙箱的 Node.js 版本是 $have，DSH 需要 ≥ 24.9。请在「设置 → 沙箱」重置沙箱（Omega 自带 Alpine 3.23）后重试"
  exit 1
fi
command -v git >/dev/null 2>&1 || { echo "SETUP_FAIL 没装上 git（apk add git 失败），检查网络后重试"; exit 1; }
# Alpine's nodejs uses the system ICU; its default data (icu-data-en) has no legacy encodings, so
# plugins that decode GBK / Big5 / Shift_JIS (TextDecoder('gbk')) need the full ICU data.
if ! node -e 'new TextDecoder("gbk")' >/dev/null 2>&1; then
  echo "PROGRESS 安装完整 ICU 数据（GBK 等编码）…"
  apk add --no-cache icu-data-full >/dev/null 2>&1 || apk add --no-cache icu-data-full 2>&1 | tail -n 3
  node -e 'new TextDecoder("gbk")' >/dev/null 2>&1 || { echo "SETUP_FAIL 没装上完整 ICU 数据（apk add icu-data-full 失败），检查网络后重试"; exit 1; }
fi

have=$(node -e 'try{console.log(require("./node_modules/@deepseek-ai/dsh/package.json").version)}catch{}' 2>/dev/null)
if [ "$have" != "$VER" ]; then
  echo "PROGRESS 首次使用：下载 DeepSeek Harness $VER（约 60 MB）…"
  [ -f package.json ] || echo '{"name":"omega-dsh-runtime","private":true}' > package.json
  npm install "@deepseek-ai/dsh@$VER" --omit=optional --omit=dev --ignore-scripts --no-audit --no-fund \
      --registry="$REG" --loglevel=error 2>&1 | tail -n 5
  have=$(node -e 'try{console.log(require("./node_modules/@deepseek-ai/dsh/package.json").version)}catch{}' 2>/dev/null)
  [ "$have" = "$VER" ] || { echo "SETUP_FAIL 安装 DeepSeek Harness $VER 失败（npm），检查网络后重试"; exit 1; }
fi
# DSH's plugin manager drives pnpm (`dsh plugin add` → `pnpm add`); it is not part of DSH itself.
# pnpm 12 ships as a native executable; its `pnpm` npm wrapper only links it from an install
# script (which this setup never runs), so the static musl build is installed directly and
# linked as <root>/bin/pnpm (omega-dsh.mjs puts <root>/bin first on PATH).
PNPM_VER=12.21.0
case "$(uname -m)" in aarch64|arm64) PA=arm64 ;; x86_64|amd64) PA=x64 ;; *) PA=$(uname -m) ;; esac
PNPM_PKG="@pnpm/exe.linux-$PA-musl"
mkdir -p bin
pv=$(./bin/pnpm --version 2>/dev/null)
if [ "$pv" != "$PNPM_VER" ]; then
  echo "PROGRESS 安装 DSH 插件管理器需要的 pnpm $PNPM_VER（约 25 MB）…"
  npm install "$PNPM_PKG@$PNPM_VER" --ignore-scripts --no-audit --no-fund --registry="$REG" --loglevel=error 2>&1 | tail -n 5
  ln -sf "$PWD/node_modules/$PNPM_PKG/pnpm" bin/pnpm
  chmod +x "node_modules/$PNPM_PKG/pnpm" 2>/dev/null
  pv=$(./bin/pnpm --version 2>/dev/null)
  [ "$pv" = "$PNPM_VER" ] || { echo "SETUP_FAIL 安装 pnpm $PNPM_VER 失败（$PNPM_PKG），检查网络后重试"; exit 1; }
fi
echo "SETUP_OK $(node --version) $have pnpm-$pv"
