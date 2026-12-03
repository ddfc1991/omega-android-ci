# OmegaBot 1.0.7 — 主题统一（去掉 Minis / Mibot 底色）

User ask (2026-12-03): 「统一ui全部底层mibot和minis的底色都要除去，换成omega的风格」.
Scope: theme / resource / style only. No Kotlin package, class, storage-key or prefs-key renames
(`Theme.Minis` style name, `MinisTheme`, `MibotPalette`, `MibotTokens` … keep their names; only their values change).

## Single source of truth
The Omega skin (`OmegaSkin` in com/omegabot/ui/OmegaSkins.kt; default **OpenBot 夜**, light twin **OpenBot 昼**).
Everything below now derives from it:
- Material scheme: `omegaColorScheme(skin)` (already in 1.0.3+) — now ALSO used for the stock fallback schemes.
- Chat palette: NEW `omegaChatPalette(skin, userBubble, canvas)` (com/omegabot/ui/OmegaThemeUnify.kt) — every one of the
  34 chat roles. Before, `MibotDark/LightChatPalette.copy(...)` only overrode 7–8 roles; the rest (tool capsules, sheet
  header, thinking colour, code/inline code, quote bar, separators, secondary text …) stayed Mibot / iOS-Minis.
- Window / splash: `@color/omega_window_bg` + runtime `window.setBackgroundDrawable(skin canvas)` in MainActivity.

## Token map (before → after)
| Where | Before (Minis / Mibot) | After (Omega) |
|---|---|---|
| Theme.kt stock `LightColorScheme` | Minis teal/iOS: primary #528AD2, containers #B2DFDB/#CCE8E4, bg #F2F2F7, card #FFFFFF, outline #D1D1D6 | `omegaColorScheme(OpenBot 昼)` opaque: primary #7C4DDB, bg #F4F4F6, surface #FFFFFF, surface2 #EAEAED, edge #DADADF |
| Theme.kt stock `DarkColorScheme` | primary #6A94CE, container #1A6B6B, bg #000, card #1C1C1E | `omegaColorScheme(OpenBot 夜)` opaque: primary #C9A8F5, bg #121212, surface #1B1B1C, surface2 #242426, edge #303033 |
| `MibotLightColorScheme` | cinnabar #AE4530, porcelain containers #F1E3DD/#E9E6E1, frosted #C7FFFFFF | `omegaColorScheme(OpenBot 昼)` |
| `MibotDarkColorScheme` | #E07E66, graphite #0E1014 / #1B1D22 / #212328 | `omegaColorScheme(OpenBot 夜)` |
| `MibotPalette` | Accent #AE4530/#E07E66 · Ink #1B1D22/#E8EAEE · Muted #5C606A/#9EA3AD · Porcelain #F3F0EA · Graphite #0E1014 · ok/warn/err #456E53 #87591A #A8404C / #8FBE9D #DDB067 #EC939C | Accent #7C4DDB/#C9A8F5 · Ink #121214/#F5F5F6 · Muted #6C6C72/#9D9DA3 · #F4F4F6 · #121212 · ok/warn/bad #1F9E57 #B7791F #D7372B / #30D158 #FFB020 #FF453A |
| Chat palettes (`Light/DarkChatPalette`, `MibotLight/DarkChatPalette`) | Minis iOS: bg #FFF/#000, link #007AFF/#0A84FF, user bubble grey / #2F3A5C, FAB beige #B7AF96/#504C42; Mibot: bg #F3F0EA/#0E1014, send/link #AE4530/#E07E66, bubble #EAE4DC/#2A2D34, sheet #F7F5F1/#212328, thinking #4F6577/#A9BCCB | `omegaChatPalette(OpenBot 昼/夜)` (getters; old Minis values kept only as private `*Legacy` for reference). Live app: palette from the ACTIVE skin; bubble = 外观 › 聊天颜色; send/link/FAB/blockquote = skin accent; tool/sheet/inline-code = surface/surface2; thinking/secondary = ink2; separators = edge |
| Glass palette (Dusk/Warm) | #0E1014/#1B1D22/#E07E66, purple-ish containers #3A3156…; warm #F3F0EA/#8A5A33/#F1E4D6… | OpenBot 夜/昼 tokens (#121212/#1B1B1C/#242426/#303033/#C9A8F5; #F4F4F6/#FFFFFF/#EAEAED/#DADADF/#7C4DDB) |
| Backdrop AMBIENT (Mibot atmospheric sky + weather) | time-of-day sky #0E1014 … #E3E8EC | `OmegaBackdrop()` (skin canvas + 背景场景); no weather lookup |
| Backdrop PLAIN default / photo-missing fallback | #0E1014 / #F3F0EA / sky | Omega canvas (`omegaCanvasColor(skin)`) |
| Frost card base | #16181D / #FBFAF8, hairline #1B1D22 | #1B1B1C / #FFFFFF, hairline #121214 (skin surface still wins when published) |
| `MibotTokens` identity tones | slate #66778A, brick #A9604F, green #6C8A74, purple #7F7591, amber #A68B5B, taupe #8A7D72 … ok/warn/err #6C8A74/#A68B5B/#A8404C | Omega tones #7C8796 #5B8DEF #F08A2C #2FB67C #9B7BEF #E5484D #30B0C7 #E0A030 #9D9DA3 #E86AA0 #6D7CF5 #8E8E93 · ok/warn/err #2FB67C/#E0A030/#E5484D |
| Sidebar avatar colours / ring | Mibot muted 5 / #1B1D22 | Omega face tones (#6D7CF5 #F08A2C #2FB67C #9B7BEF #30B0C7) / #1B1B1C |
| 背景 › 纯色 swatches | #F3F0EA #EDEAE4 #E6E9EC #0E1014 #16181D #1C1A19 | #F4F4F6 #FFFFFF #EAEAED #121212 #000000 #1B1B1C |
| Helper (sub-agent) accent | #734DED / #A385FF / #8B6CF6 | #7C4DDB / #C9A8F5 / #9B7BEF |
| Sparkle (thinking) | Minis beige #B8B096 / #99998C | #C9A8F5 / #9D9DA3 |
| res `Theme.Minis` window/colorBackground | @android:color/white / black | `@color/omega_window_bg` #F4F4F6 / #121212 + colorAccent #7C4DDB/#C9A8F5, transparent status/nav bars |
| Android 12+ splash | platform default (white/black) | values-v31 / values-night-v31: windowSplashScreenBackground = omega_window_bg |
| Runtime window background / bar style | system night mode | follows the active skin (MainActivity SideEffect) |
| `seed` | Material purple #6750A4 | #7C4DDB |
| Shortcut / alt launcher backgrounds | #EFF2F6 / #2C3034, glyph #1F2933 / #E6E8EB | #F4F4F6 / #242426, glyph #121214 / #F5F5F6 |
| Notifications (24 builders) | no colour (system grey/teal header) | `.setColor(OmegaNotif.ACCENT)` #9B7BEF |
| WebApp (PWA) activity | `MaterialTheme {}` default purple | `MikaTheme` = current Omega skin |

## Kept on purpose
- Identity colours that carry meaning, not brand: provider-type colours (OpenAI green, Anthropic purple …), session
  category colours, file-type colours, ANSI terminal colours, syntax highlighting, semantic status hues in config dialogs.
- Omega skins themselves (incl. 纸白's #C8442F, an Omega skin).
- `Atmosphere`/`AmbientPalette` code stays (only reached by the optional 雾 over a user photo, neutral greys).
- Names: `Theme.Minis`, `MinisTheme`, `MibotPalette`, `MibotTokens`, `MibotLight/DarkChatPalette` — call sites/manifest.

## Verify
CI gallery adds `g-theme-openbot_light-{home,chat,drawer,me,settings}` and `g-theme-openbot-{settings,providers}`
(debug extra `ci_skin=<id>`). Real phone: light + dark skin, cold start splash colour, a notification header colour.
