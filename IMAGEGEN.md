# OmegaBot 1.0.7 — 生图 (image generation)

Problem (real phone, 1.0.6): asking "画一只猫" got instructions instead of an image — the model list exposed to
the agent was empty by default, Agnes image models were not recognised as generators, and the only path was a
4-step shell dance with `minis-model-use`.

## What changed (commit f53f091, CI mock fix d4190b6)
- **MediaGenModality** (data/model/MediaGenModality.kt): generator detection by model id/name
  (token list: image / imagen / dall·e / flux / stable diffusion / nano banana / sdxl …; vision/-vl/ocr/embedding excluded; video tokens → 生视频), not only by declared
  modalities. Model rows get Chinese badges 生图 / 生视频 / 识图 ….
- **resolvedModelUseEntries** includes every *enabled* provider's models + detected media generators, so an
  added Agnes key is usable without visiting 模型组.
- **OpenAIProvider.generateImage — Agnes format** (`isAgnesImageModel()`: base URL contains agnes-ai or id starts
  agnes-image): `size` always sent (tier `1K` default, optional `ratio`), `return_base64: true`, no top-level
  `response_format` (Agnes rejects it), image-to-image via `extra_body.image`. Base64 is always requested because
  Agnes' URL output lives on storage.googleapis.com (blocked in mainland China).
- **Native tool `image_generate`** (tools/ImageGenerateTool.kt): picks the saved 生图模型 pref, else the best added
  image generator (e.g. agnes-image-2.1-flash); runs through ModelUseOffloadHandler (same decode + session
  attachments dir) and returns markdown the reply embeds verbatim. No image model → `NO_IMAGE_MODEL` message with a
  [去配置](minis://settings/providers) link, rendered as **OmegaImageModelNotice** card (去配置 button).
- System prompt: "IMAGE GENERATION: … call image_generate" + the real image model ids of this device.
- CI: `ci_image_demo` (debug only, OmegaImageGenDemo.kt) — a local mock of Agnes `/v1/images/generations`
  answering b64 → the *real* OpenAIProvider.generateImage → decoded PNG appended to a 生图演示 chat → gallery
  shot g-chat-image + logcat `OmegaImageCI PASS …` (checks path, body keys return_base64/size, no response_format).
  Fix in d4190b6: the mock read the request with a char reader while Content-Length counts bytes (Chinese prompt
  = multi-byte) → it waited forever; now reads bytes.

## Needs a real phone
- A real Agnes key (apihub.agnes-ai.com) with agnes-image-2.1-flash: quota, latency, 1K/2K sizes, ratio.
- Network: base64 path avoids storage.googleapis.com; confirm the API host itself is reachable on the user's network.
- Video models (agnes-video-*) are only badged 生视频; no video tool yet.
