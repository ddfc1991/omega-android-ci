# OmegaBot 1.0.7 — rebrand Minis / Mibot / Mika → Omega

User ask (2026-12-03): "omegabot很多底层还是minis或者mibot没有统一omega".
Rule used: everything a **person or the model reads** says Omega / OmegaBot; anything that is an **identity other
systems or stored data depend on** keeps its old value (documented below), so the update installs over 1.0.6
without losing the vault, chats, providers, settings, accessibility / notification-listener grants or pairings.
No migration was needed because no storage key, DB name, file or directory was renamed.

Scripts: `rebrand107.py` (brand words inside Kotlin string literals), `rebrand_cli.py` (CLI names in model-facing
text), `rebrand_scan.py` (inventory). Inventory at start: ~2,800 files under src/ matched
minis|mibot|openminis|mika|dl1991 (case-insensitive; iOS tree included — iOS is not built, left alone).

## Renamed (user / model visible)
| Area | Before | After |
|---|---|---|
| Kotlin string literals (app + core), 91 files | "Minis", "Mika", "Mibot", "OpenMinis", "Minis'" | "Omega" / "Omega's" (permission hints, tool errors, OAuth "Return to …" pages, crash report headers, notifications "Omega Alarm", channel name "Omega Alarms & Timers", backup/export labels, terminal banners "[Omega]", clipboard labels "Omega Shell", feedback subject, TTS/STT self-test phrases, helper-agent persona "inside an app called Omega", "[Omega context]", ContextBuilder labels, MCP tool descriptions, ScheduleTask / Teach / guard messages …) |
| HTTP identity | User-Agent `Minis/<ver> (Android …)`, `Mibot-Android`, `Mibot-Mail/1.0`, `Mibot`; OpenRouter `X-Title: Minis App`; MCP OAuth `client_name` "Minis"; MCP clientInfo "Mika", OpenRouter AutoKey key label "Mika" (new keys only) | `OmegaBot/<ver> (Android …)`, `OmegaBot-Android`, `OmegaBot-Mail/1.0`, `OmegaBot`, `X-Title: OmegaBot`, "Omega" |
| Android string resources, 73 files, all locales | "Minis" / "Mika" / "Mibot" in text (e.g. web_mika_visited "Mika has visited this site", about, web takeover) and CLI names | "Omega", omega-* CLI names; "No minis files" → "No Omega files"; "a Omega" → "an Omega" (en) |
| Sandbox CLIs | minis-config, minis-model-use, minis-scheduled, minis-sessions-cli, minis-browser-use, minis-debug (DEV), mibot-mail; script CLIs minis-open, minis-mcp-cli | **omega-config, omega-model-use, omega-scheduled, omega-sessions-cli, omega-browser-use, omega-debug, omega-mail** registered as aliases of the same handler objects (MinisApp: loop over registered handlers; NativeOffloadServer.handlerFor); **omega-open / omega-mcp-cli** = exec wrappers in default_mount/usr/local/bin |
| System prompt / tool help / config descriptions | `minis-model-use list`, `minis-config --help`, `minis-scheduled create …`, MCP "use minis-mcp-cli …", SoulStore instructions | omega-* names (ChatViewModel prompt block, ConfigBridge/Registry/Builtins/collections, offload handlers' usage text, MCPRepository, 我的 › MCP page) |
| Shell prompt / hostname | `root@minis:/var/minis#`, /etc/hostname minis | `root@omega:…`, hostname omega |
| Saved files (new saves only) | Pictures/Minis, Download/Mika | Pictures/Omega, Download/Omega (old files stay where they are) |

Compatibility kept for stored history: `[Minis System Notice]` and `[Minis runtime reminder]` markers written by
earlier builds are still recognised (ContextOffload.LEGACY_SYSTEM_NOTICE_TAG, ChatViewModel.legacyPersonaReminderMarker).

## Left on purpose (and why)
| Kept | Why |
|---|---|
| Kotlin packages `com.openminis.app.*`, `com.mibot.*`, class names (MinisApp, MinisAccessibilityService, MinisNotificationListenerService, Theme.Minis …) | Component names are what Android stores for the user's accessibility-service and notification-listener grants, Shizuku user service, alarms/JobScheduler, widgets and shortcuts; renaming silently revokes those on update. Also JNI symbol names (Java_com_openminis_…) in prebuilt .so and ~2,000 files of churn. applicationId stays com.omegabot.app. |
| Legacy CLI names minis-* / mibot-mail | Still registered: existing skills, user scripts and scheduled tasks call them. |
| `/var/minis/...` paths inside the sandbox, `filesDir/minis-sessions`, `minis-global`, `minis-config-audit.db`, prefs/DataStore keys | Stored in chat history (attachment paths), PRoot bind mounts, path guards (`/var/minis/mounts` read-only guard), backups. A rename would need a data move + rewriting stored messages; risk to chats/vault > benefit. |
| `minis://` and `mibot://openrouter-callback` URI schemes | Deep links already shared/registered (OAuth redirect URI registered with OpenRouter AutoKey). |
| `.minisbak` backup extension | Existing backups on users' drives/servers must still be found by restore. |
| `X-Minis-Token` debug header, AppLogger tag namespace "Minis.*", WebView proxy realm "Minis" | Debug tooling / log filters / must match the nethub entry's realm. |
| ADB identity cert CN "Mika", ChatGPT dynamic client APP_NAME "Mika", MCP server name "mika" + tool ids `mika_run_task` / `mika_answer` / `mika_wait_task` | External identities: paired ADB host, registered OAuth client, MCP clients already configured on the user's computer (external plugin/tool IDs). The MCP server *title* and descriptions now say Omega. |
| SoulStore legacy-name migration ("Mibot" → "Omega") | It is the migration itself. |
| URLs github.com/OpenMinis/…, dl1991/OpenMinis (OAuth client page / about links), wangzan101/Mika | Real upstream URLs; changing them would point at pages that do not exist. |
| Comments, iOS tree, assets/licenses/Mika-NOTICE.txt, assets/mibot/ dir name | Not shipped as UI; licence notice must stay; asset path is code-referenced. |

## Needs real-phone check
- Update over 1.0.6: accessibility service + notification access still enabled, chats/providers/vault intact.
- In a chat: ask Omega to run `omega-model-use list` and `omega-config --help` (aliases) — and an old `minis-*` command still works.
