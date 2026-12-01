package com.omegabot.voice

/**
 * [omega-voice] The models this module can run. Every URL is a k2-fsa/sherpa-onnx
 * GitHub release asset; every size and SHA-256 was taken from the actual asset
 * (2026-11-29) and cross-checked against the release's checksum.txt where one
 * exists. Nothing here is bundled in the APK.
 *
 * Archives are .tar.bz2 with one top-level directory; [ModelSpec.keep] lists the
 * files we extract (relative to that directory). Everything else (test wavs,
 * fp32 duplicates, export scripts) is skipped to save disk.
 */
enum class ModelKind { VAD, ASR, TTS, KWS, VOCODER }

data class ModelSpec(
    val id: String,
    val kind: ModelKind,
    val title: String,
    val subtitle: String,
    val url: String,
    val sha256: String,
    val bytes: Long,
    /** true = .tar.bz2 archive, false = a single file saved as [keep].first(). */
    val archive: Boolean,
    val keep: List<String>,
    val license: String,
    val licenseUrl: String,
    /** Other catalog ids that must also be installed for this one to run. */
    val requires: List<String> = emptyList(),
)

object ModelCatalog {
    private const val GH = "https://github.com/k2-fsa/sherpa-onnx/releases/download"

    val VAD_SILERO = ModelSpec(
        id = "silero-vad",
        kind = ModelKind.VAD,
        title = "Silero VAD",
        subtitle = "判断你什么时候在说话",
        url = "$GH/asr-models/silero_vad.onnx",
        sha256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
        bytes = 643_854,
        archive = false,
        keep = listOf("silero_vad.onnx"),
        license = "MIT",
        licenseUrl = "https://github.com/snakers4/silero-vad/blob/master/LICENSE",
    )

    /** Default ASR: best Mandarin accuracy, punctuation + ITN built in. Non-streaming; see DESIGN.md §3.2. */
    val ASR_SENSEVOICE = ModelSpec(
        id = "sensevoice-int8-2024-07-17",
        kind = ModelKind.ASR,
        title = "SenseVoice Small（推荐）",
        subtitle = "中文准确率最高，自带标点",
        url = "$GH/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
        sha256 = "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e",
        bytes = 163_002_883,
        archive = true,
        keep = listOf("model.int8.onnx", "tokens.txt", "LICENSE", "README.md"),
        license = "FunASR Model License 1.1（需署名，保留模型名）",
        licenseUrl = "https://github.com/modelscope/FunASR/blob/main/MODEL_LICENSE",
    )

    /** Light ASR: true streaming, 21 MB, lower accuracy, no punctuation. */
    val ASR_STREAMING_CTC = ModelSpec(
        id = "zipformer-ctc-zh-small-int8-2025-04-01",
        kind = ModelKind.ASR,
        title = "流式 Zipformer 小模型",
        subtitle = "边说边出字，体积最小",
        url = "$GH/asr-models/sherpa-onnx-streaming-zipformer-small-ctc-zh-int8-2025-04-01.tar.bz2",
        sha256 = "b3b309f7ce4a737195fcc6963ea19b0653a7d3401580af5ae0d3e284cbb71f0b",
        bytes = 21_264_113,
        archive = true,
        keep = listOf("model.int8.onnx", "tokens.txt", "bbpe.model"),
        license = "Apache-2.0（k2-fsa/icefall；包内未附许可文件，发布前核对）",
        licenseUrl = "https://github.com/k2-fsa/icefall/blob/master/LICENSE",
    )

    /**
     * Natural option: Apache-2.0, 55 Chinese female voices, 24 kHz. Measured RTF 0.80-0.89 with 2 threads on a
     * Neoverse-V2 host (sherpa-onnx 2.0.3), i.e. ~9x slower than Matcha — too slow as a default on mid-range phones.
     */
    val TTS_KOKORO = ModelSpec(
        id = "kokoro-int8-multi-lang-v1_1",
        kind = ModelKind.TTS,
        title = "Kokoro 中文女声",
        subtitle = "更自然、可选音色，合成较慢",
        url = "$GH/tts-models/kokoro-int8-multi-lang-v1_1.tar.bz2",
        sha256 = "259c9c8bc906d6078e4e0570421885dabb68b539c2f970fcbb890a58eeaf3e9c",
        bytes = 147_052_523,
        archive = true,
        keep = listOf(
            "model.int8.onnx", "voices.bin", "tokens.txt",
            "lexicon-us-en.txt", "lexicon-zh.txt",
            "phone-zh.fst", "date-zh.fst", "number-zh.fst", "LICENSE", "README.md",
        ),
        license = "Apache-2.0",
        licenseUrl = "https://huggingface.co/hexgrad/Kokoro-82M-v1.1-zh",
    )

    /**
     * Optional TTS (non-commercial only): one Chinese female voice, measured RTF 0.08-0.10 (2 threads, Neoverse-V2 host), 22.05 kHz.
     * English words are out of lexicon and skipped. The Baker training data is licensed for non-commercial use only.
     */
    val TTS_MATCHA_BAKER = ModelSpec(
        id = "matcha-icefall-zh-baker",
        kind = ModelKind.TTS,
        title = "Matcha 标贝女声（仅限非商用）",
        subtitle = "合成最快，只读中文；训练数据仅限非商业用途",
        url = "$GH/tts-models/matcha-icefall-zh-baker.tar.bz2",
        sha256 = "ae70096b19c6e283ea351a26b8a718ce6427c8bde8c1da22eb46a5478d39a69b",
        bytes = 75_455_267,
        archive = true,
        keep = listOf("model-steps-3.onnx", "tokens.txt", "lexicon.txt", "phone.fst", "date.fst", "number.fst", "README.md"),
        license = "模型 Apache-2.0；训练数据（标贝）仅限非商业用途",
        licenseUrl = "https://en.data-baker.com/datasets/freeDatasets/",
        requires = listOf("vocos-22khz-univ"),
    )

    /**
     * Default TTS. MeloTTS zh_en (MyShell.ai, MIT) as a sherpa-onnx VITS model: one Chinese female voice that also
     * reads English words inside Chinese sentences. 44.1 kHz. Measured on the host — see DESIGN.md §3.4.
     */
    val TTS_MELO_ZH_EN = ModelSpec(
        id = "vits-melo-tts-zh_en",
        kind = ModelKind.TTS,
        title = "MeloTTS 中英女声（推荐）",
        subtitle = "自然、能读中文里的英文词，可商用",
        url = "$GH/tts-models/vits-melo-tts-zh_en.tar.bz2",
        sha256 = "e58351ed7149f290a54534538badd4077cdbe6fddc964b24d0bee870415d1514",
        bytes = 167_006_755,
        archive = true,
        keep = listOf(
            "model.onnx", "lexicon.txt", "tokens.txt", "date.fst", "phone.fst", "number.fst", "new_heteronym.fst",
            "dict/jieba.dict.utf8", "dict/hmm_model.utf8", "dict/idf.utf8", "dict/stop_words.utf8", "dict/user.dict.utf8",
            "dict/pos_dict/char_state_tab.utf8", "dict/pos_dict/prob_emit.utf8", "dict/pos_dict/prob_start.utf8", "dict/pos_dict/prob_trans.utf8",
            "LICENSE", "README.md",
        ),
        license = "MIT（MyShell.ai MeloTTS）",
        licenseUrl = "https://github.com/myshell-ai/MeloTTS/blob/main/LICENSE",
    )

    val VOCODER_VOCOS_22K = ModelSpec(
        id = "vocos-22khz-univ",
        kind = ModelKind.VOCODER,
        title = "Vocos 声码器",
        subtitle = "Matcha 发声需要",
        url = "$GH/vocoder-models/vocos-22khz-univ.onnx",
        sha256 = "0574a135aa1db2de6e181050db2ec528496cacd4a4701fc5d7faf9f9804c0081",
        bytes = 53_884_024,
        archive = false,
        keep = listOf("vocos-22khz-univ.onnx"),
        license = "MIT（Vocos）",
        licenseUrl = "https://github.com/gemelo-ai/vocos/blob/main/LICENSE",
    )

    /** Wake word: zh + en keyword spotter, 3M params; we keep only the chunk-16 int8 files. */
    val KWS_ZH_EN = ModelSpec(
        id = "kws-zipformer-zh-en-3M-2025-12-20",
        kind = ModelKind.KWS,
        title = "唤醒词模型",
        subtitle = "支持中文和英文唤醒词",
        url = "$GH/kws-models/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20.tar.bz2",
        sha256 = "68447f4fbc67e70eee3a93961f36e81e98f47aef73ce7e7ca00885c6cd3616a6",
        bytes = 32_885_699,
        archive = true,
        keep = listOf(
            "encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-13-avg-2-chunk-16-left-64.onnx",
            "joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
            "tokens.txt", "en.phone",
        ),
        license = "Apache-2.0（k2-fsa；包内未附许可文件，发布前核对）",
        licenseUrl = "https://github.com/k2-fsa/sherpa-onnx",
    )

    val all: List<ModelSpec> = listOf(
        VAD_SILERO, ASR_SENSEVOICE, ASR_STREAMING_CTC, TTS_MELO_ZH_EN, TTS_KOKORO, TTS_MATCHA_BAKER, VOCODER_VOCOS_22K, KWS_ZH_EN,
    )

    fun byId(id: String): ModelSpec? = all.firstOrNull { it.id == id }

    /** Models the conversation needs for the given settings, dependencies included. */
    fun requiredFor(s: VoiceSettings, includeWake: Boolean = s.wakeEnabled): List<ModelSpec> {
        val base = mutableListOf(VAD_SILERO)
        byId(s.asrModelId)?.let { base += it } ?: run { base += ASR_SENSEVOICE }
        byId(s.ttsModelId)?.let { base += it } ?: run { base += TTS_MELO_ZH_EN }
        if (includeWake) base += KWS_ZH_EN
        val withDeps = base.flatMap { spec -> listOf(spec) + spec.requires.mapNotNull { byId(it) } }
        return withDeps.distinctBy { it.id }
    }

    /** Kokoro v1.1-zh: sid 3..57 = zf_001..zf_099 (female), 58..102 = male. */
    const val KOKORO_DEFAULT_SPEAKER = 3
    val KOKORO_FEMALE_ZH = 3..57
}
