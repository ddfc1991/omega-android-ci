# OmegaBot 1.0.10 (versionCode 13)

## Home tiles
- 寒霜 / Omega → chat (unchanged). 设备 → 设备 tab (unchanged).
- **动态** (was 规划) → `omega_feed`: personalised RSS/Atom feed. Planning is no longer on the home
  (tile, ⋯ menu and the 任务 "新计划" card are gone); plans made in chat still show in the 任务 folder and tab.
- **沙箱** → `omega_sandbox_page`: distro selector (Alpine built-in · Debian 13 · Ubuntu 24.04), install /
  progress / reset / delete / 自检 / 测镜像, and a terminal-style shell session in the selected rootfs.

## 动态 (com.omegabot.feed)
- Storage: Room `omega_feed.db` (feed_source, feed_item, feed_interest). Prefs file `omega_feed`.
- Sources: `FeedSources.seeds` (each with fallback URLs), user can add / remove / switch off.
- Tags: keyword vocabulary (`FeedSources.vocab`), Latin keywords matched on word boundaries.
- Ranking: freshness exp(-age/20h) · exp(0.55·tag + 0.35·source) · seen 0.3 · image 1.1; ~12 % exploration
  slots from outside the cocoon; dedupe by normalised title + bigram Jaccard ≥ 0.55; ≤ 2 in a row per source.
- Signals: open +0.3, dwell (≥ 4 s up to +0.45; < 4 s −0.12), like ±0.8, 不感兴趣 −1.0, share +0.6
  (source gets about half). Weights decay 1.5 %/day, clamp [−3, 5]. Chat/memory prior `c:<tag>` re-read every 12 h.
- Summaries: the user's configured model (OmegaLlm) for the top items and on open; RSS description otherwise.
- Background: WorkManager every 3 h, battery-not-low, Wi-Fi only by default.

## Sandbox distros (LinuxDistros)
- 403 root cause: the installer sent a browser-like UA (`Mozilla/5.0 (Linux; Android) HarkMulti`), which
  mirrors.tuna.tsinghua.edu.cn rejects with 403, and the first failing directory listing aborted the whole install.
- Now: non-browser UA, mirrors tried in order (each failure listed as "host：HTTP xxx"), cache file with Range resume,
  sha256 (SHA256SUMS / latest-releases.yaml / proot-distro published hashes), xz/gz by magic, strip of the
  proot-distro top-level dir, first boot: resolv.conf, hosts, apt sources on the first reachable mirror, apt PRoot conf.
- Plugins: `package.json` → `"dsh": { "distro": "alpine" | "debian" | "ubuntu" | "selected" }`. Node stays in the
  built-in Alpine; the plugin runs commands in its distro with `await globalThis.omega.distro.exec(cmd, { timeoutMs })`
  → `{ code, output }` (`omega.distro.info()` → `{ id, name, installed }`). A missing distro is installed on start.
