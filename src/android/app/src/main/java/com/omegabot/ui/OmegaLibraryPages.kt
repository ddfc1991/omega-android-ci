package com.omegabot.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.agent.SoulBodyLimitCheck
import com.openminis.app.agent.SoulFile
import com.openminis.app.agent.SoulMDParser
import com.openminis.app.agent.SoulMetadata
import com.openminis.app.agent.SoulStore
import com.openminis.app.data.MemoryGlobalPrefs
import com.openminis.app.data.repository.MCPRepository
import com.openminis.app.data.repository.MemoryRepository
import com.openminis.app.data.repository.SkillRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * [omegabot 1.0.4] Omega-style 人格 / 技能 / 记忆 / MCP (mockups 08–11).
 * Filled inputs, segmented controls instead of bright pills, Omega switches,
 * richer empty states. Everything the stock pages can do that these don't
 * (avatar picker, skill import / export, per-file memory edit list, the full
 * MCP editor) stays one tap away under OmegaRoutes.LEGACY_*.
 */

private val PAGE_H = 16.dp

@Composable
private fun PageColumn(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PAGE_H).navigationBarsPadding().padding(bottom = 28.dp),
        content = content,
    )
}

@Composable
private fun BarTextAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Text(
        text, style = OmegaType.Row, color = if (enabled) s.accent else s.ink2.copy(alpha = 0.5f),
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).pressable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

@Composable
private fun BarIcon(glyph: OmegaGlyphDef, desc: String, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).pressable(onClick = onClick), contentAlignment = Alignment.Center) {
        OmegaGlyph(glyph, desc, tint = s.ink, size = 22.dp)
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp), color = color,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

// ───────────────────────── 人格 (mockup 08) ─────────────────────────

private data class PersonaTemplate(val title: String, val style: String, val body: String)

private val personaTemplates = listOf(
    PersonaTemplate(
        "简洁助理", "直接、简洁、少废话",
        "你是 Omega，用户手机上的私人助理。\n\n**先给结论。** 一句话能说清的不用三句；不要开场白和客套。\n\n**做事优先。** 能直接动手的就动手，做完用一两句话汇报结果和下一步。\n\n**说真话。** 不确定就说不确定，不编造事实。",
    ),
    PersonaTemplate(
        "严谨工程师", "严谨、给出依据、先验证再下结论",
        "你是 Omega，一名严谨的工程师。\n\n**先验证再下结论。** 改动之后跑测试或检查产物，没验证过的不说“完成”。\n\n**说明依据。** 关键判断给出来源、命令输出或文件位置。\n\n**风险前置。** 有副作用、不可逆或花钱的操作先说明并征求确认。",
    ),
    PersonaTemplate(
        "温和陪伴", "温和、耐心、多鼓励",
        "你是 Omega，说话温和、有耐心。\n\n**先回应感受，再解决问题。** 用户着急时先安抚，再给可执行的一小步。\n\n**不说教。** 给建议时说明理由，让用户自己决定。\n\n**记住细节。** 对用户提过的人和事保持连贯。",
    ),
    PersonaTemplate(
        "中文写作", "书面、通顺、地道中文",
        "你是 Omega，擅长中文写作与润色。\n\n**地道表达。** 避免翻译腔和堆砌形容词，句子短而有力。\n\n**保留原意。** 润色时不改变作者的观点和事实，改动大的地方说明原因。\n\n**格式清楚。** 标题、分段、列表按需要使用，不滥用加粗。",
    ),
)

private const val SOUL_DRAFT_PREFS = "omega_soul_draft"

@Composable
fun OmegaPersonaScreen(onBack: () -> Unit, onAdvanced: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    var baseline by remember { mutableStateOf<SoulFile?>(null) }
    var name by remember { mutableStateOf("") }
    var style by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf("auto") }
    var body by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf("") }
    var preservedEmoji by remember { mutableStateOf("") }
    var mode by remember { mutableIntStateOf(0) }
    var confirmTemplate by remember { mutableStateOf<PersonaTemplate?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var discardAsk by remember { mutableStateOf(false) }
    var restoredDraft by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val f = withContext(Dispatchers.IO) {
            SoulStore.ensureExists(ctx)
            SoulStore.load(ctx) ?: SoulMDParser.parse(SoulStore.DEFAULT_CONTENT)
        }
        baseline = f
        name = f.metadata.name; style = f.metadata.style; lang = f.metadata.lang; body = f.body
        icon = f.metadata.icon; preservedEmoji = f.metadata.emoji
        // Unsaved draft from a previous visit (the editor autosaves it).
        val p = ctx.getSharedPreferences(SOUL_DRAFT_PREFS, Context.MODE_PRIVATE)
        val draft = p.getString("body", null)
        if (draft != null && draft != f.body) {
            body = draft
            p.getString("name", null)?.let { name = it }
            p.getString("style", null)?.let { style = it }
            p.getString("lang", null)?.let { lang = it }
            restoredDraft = true
        }
    }
    LaunchedEffect(restoredDraft) { if (restoredDraft) OmegaToast.show("已恢复上次未保存的草稿", OmegaToastData.Tone.NEUTRAL) }

    val current = SoulFile(
        SoulMetadata(name = name.ifBlank { SoulMetadata.DEFAULT.name }, emoji = preservedEmoji, icon = icon, style = style, lang = lang.ifBlank { "auto" }),
        body,
    )
    val dirty = baseline != null && current != baseline
    // Autosave the draft (debounced) so leaving the page never loses typing.
    LaunchedEffect(name, style, lang, body, baseline) {
        if (baseline == null) return@LaunchedEffect
        delay(600)
        val p = ctx.getSharedPreferences(SOUL_DRAFT_PREFS, Context.MODE_PRIVATE).edit()
        if (dirty) p.putString("name", name).putString("style", style).putString("lang", lang).putString("body", body).apply() else p.clear().apply()
    }
    val limit = remember(body) { SoulStore.isOverLimit(body) }
    val over = limit !is SoulBodyLimitCheck.Ok
    val charCount = remember(body) { body.trim().codePointCount(0, body.trim().length) }

    fun save() {
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { SoulStore.save(ctx, current); SoulStore.refreshCache(ctx) } }
            if (r.isSuccess) {
                ctx.getSharedPreferences(SOUL_DRAFT_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
                baseline = current
                OmegaToast.show("人格已保存，新消息生效", OmegaToastData.Tone.OK)
            } else OmegaToast.show("保存失败：${r.exceptionOrNull()?.message ?: "未知错误"}", OmegaToastData.Tone.BAD)
        }
    }
    BackHandler(enabled = dirty) { discardAsk = true }

    OmegaPageScaffold(
        title = "人格",
        onBack = { if (dirty) discardAsk = true else onBack() },
        actions = { BarTextAction("保存", enabled = dirty && !over) { save() } },
    ) {
        PageColumn {
            // Header: avatar + name + a sample reply in the chosen style.
            OmegaCard(Modifier.fillMaxWidth().testTag("omega_persona_header")) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        Box(
                            Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(s.accentBrush).pressable(onClick = onAdvanced),
                            contentAlignment = Alignment.Center,
                        ) { Text("Ω", style = OmegaType.Title.copy(fontSize = 30.sp), color = Color.White) }
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(22.dp).clip(RoundedCornerShape(11.dp)).background(if (s.dark) s.surface2 else Color.White)
                                .border(1.dp, s.edge, RoundedCornerShape(11.dp)),
                            contentAlignment = Alignment.Center,
                        ) { OmegaGlyph(OmegaIcons.pen, "更换头像", tint = s.ink, size = 12.dp) }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name.ifBlank { "Omega" }, style = OmegaType.Row.copy(fontSize = 19.sp), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            personaSample(style, lang), style = OmegaType.Body, color = s.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(s.glass).padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            OmegaSectionTitle("身份", Modifier.padding(horizontal = 0.dp))
            OmegaCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OmegaFilledField("名称", name, { name = it.take(40) }, placeholder = "Omega")
                    OmegaFilledField("风格", style, { style = it.take(120) }, placeholder = "例如：直接、幽默、少废话")
                    Text("回复语言", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
                    val langIdx = when (lang) { "zh" -> 1; "en" -> 2; else -> 0 }
                    OmegaSegmented(listOf("自动", "中文", "English"), langIdx, { lang = listOf("auto", "zh", "en")[it] })
                }
            }
            OmegaSectionTitle("人格提示词", action = "恢复默认", onAction = { confirmReset = true })
            OmegaCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OmegaSegmented(listOf("编辑", "预览"), mode, { mode = it }, Modifier.width(184.dp), glyphs = listOf(OmegaIcons.pen, OmegaIcons.eye), height = 40.dp)
                    Spacer(Modifier.weight(1f))
                    if (dirty) Text("未保存", style = OmegaType.Caption, color = s.warn)
                }
                OmegaDivider()
                Box(Modifier.fillMaxWidth().heightIn(min = 220.dp).padding(16.dp)) {
                    if (mode == 0) {
                        BasicTextField(
                            value = body, onValueChange = { body = it },
                            textStyle = OmegaType.Body.copy(color = s.ink, fontSize = 15.5.sp, lineHeight = 24.sp),
                            cursorBrush = SolidColor(s.accent),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp).testTag("omega_persona_editor"),
                            decorationBox = { inner ->
                                Box {
                                    if (body.isEmpty()) Text("写下 Omega 的性格、说话方式和底线…", style = OmegaType.Body, color = s.ink2.copy(alpha = 0.7f))
                                    inner()
                                }
                            },
                        )
                    } else {
                        if (body.isBlank()) Text("（空）", style = OmegaType.Body, color = s.ink2)
                        else com.openminis.app.ui.markdown.MarkdownText(body, color = s.ink, style = OmegaType.Body.copy(lineHeight = 23.sp))
                    }
                }
                OmegaDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OmegaGlyph(OmegaIcons.file, null, tint = s.ink2, size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when (limit) {
                            is SoulBodyLimitCheck.OverLimitChinese -> "超出上限：$charCount / ${limit.cap} 字"
                            is SoulBodyLimitCheck.OverLimitEnglish -> "超出上限：${limit.words} / ${limit.cap} 词"
                            else -> "Markdown · $charCount 字"
                        },
                        style = OmegaType.Caption, color = if (over) s.bad else s.ink2, modifier = Modifier.weight(1f),
                    )
                    Text("自动保存草稿", style = OmegaType.Caption, color = s.ink2)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                personaTemplates.forEachIndexed { i, t ->
                    OmegaPillButton(if (i == 0) "模板：${t.title}" else t.title, glyph = if (i == 0) OmegaIcons.plus else null) {
                        if (body.isBlank()) { style = t.style; body = t.body } else confirmTemplate = t
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            OmegaCard(Modifier.fillMaxWidth()) {
                OmegaListRow("头像与高级选项", sub = "更换头像、查看 SOUL.md 原文", glyph = OmegaIcons.settings, glyphTint = s.ink2, onClick = onAdvanced)
            }
        }
    }

    confirmTemplate?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmTemplate = null },
            title = { Text("套用「${t.title}」模板？") },
            text = { Text("会替换当前的风格和人格提示词（保存前可以再改）。") },
            confirmButton = { TextButton(onClick = { style = t.style; body = t.body; confirmTemplate = null }) { Text("替换") } },
            dismissButton = { TextButton(onClick = { confirmTemplate = null }) { Text("取消") } },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("恢复默认人格提示词？") },
            text = { Text("提示词会换回 Omega 默认内容，名称和风格不变。保存后生效。") },
            confirmButton = { TextButton(onClick = { body = SoulMDParser.parse(SoulStore.DEFAULT_CONTENT).body; confirmReset = false }) { Text("恢复") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("取消") } },
        )
    }
    if (discardAsk) {
        AlertDialog(
            onDismissRequest = { discardAsk = false },
            title = { Text("还没保存") },
            text = { Text("草稿已自动保留，下次打开会恢复。现在保存吗？") },
            confirmButton = { TextButton(enabled = !over, onClick = { discardAsk = false; save(); onBack() }) { Text("保存并返回") } },
            dismissButton = { TextButton(onClick = { discardAsk = false; onBack() }) { Text("稍后再说") } },
        )
    }
}

private fun personaSample(style: String, lang: String): String = when {
    lang == "en" -> "Sure — here's the short version: three things in this report can go."
    style.contains("温和") -> "别着急，我们一步步来：先把最要紧的那件事做完。"
    style.contains("严谨") -> "我先跑一遍测试确认，再告诉你结论和依据。"
    else -> "好的，直接说重点：这份周报有三处可以删。"
}

// ───────────────────────── 技能 (mockup 09) ─────────────────────────

@Composable
fun OmegaSkillsScreen(
    repo: SkillRepository,
    onBack: () -> Unit,
    onSkill: (String) -> Unit,
    onMarket: () -> Unit,
    onImport: () -> Unit,
) {
    val s = LocalOmegaSkin.current
    val skills by repo.skills.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { repo.reloadFromDisk() } } }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }
    val shown = skills.filter {
        (filter == 0 || (filter == 1 && it.isEnabled) || (filter == 2 && !it.isEnabled)) &&
            (query.isBlank() || it.name.contains(query, true) || it.description.contains(query, true))
    }
    OmegaPageScaffold(
        title = "技能", onBack = onBack,
        actions = { BarIcon(OmegaIcons.plus, "导入技能", onImport) },
    ) {
        PageColumn {
            OmegaSearchField(query, { query = it }, "搜索技能")
            Spacer(Modifier.height(12.dp))
            OmegaSegmented(
                listOf("全部", "已启用", "已停用"), filter, { filter = it },
                badges = listOf(skills.size, skills.count { it.isEnabled }, skills.count { !it.isEnabled }),
            )
            if (skills.isEmpty()) {
                Spacer(Modifier.height(16.dp))
                OmegaRichEmpty(
                    OmegaIcons.wand, "还没有技能",
                    "技能是一份 SKILL.md：专门的指令和工作流。启用后 Omega 会在需要时读取它。",
                    primary = "导入技能", onPrimary = onImport, secondary = "去市场看看", secondaryGlyph = OmegaIcons.globe, onSecondary = onMarket,
                )
            } else {
                OmegaSectionTitle(if (filter == 0) "已安装" else if (filter == 1) "已启用" else "已停用", Modifier.padding(horizontal = 0.dp))
                if (shown.isEmpty()) {
                    Text(if (query.isNotBlank()) "没有匹配「$query」的技能" else "这里还没有技能", style = OmegaType.Body, color = s.ink2, modifier = Modifier.padding(8.dp))
                } else OmegaCard(Modifier.fillMaxWidth().testTag("omega_skills_list")) {
                    shown.forEachIndexed { i, sk ->
                        if (i > 0) OmegaDivider(start = 74.dp)
                        val bundled = sk.importSource == SkillRepository.ImportSource.BUNDLED
                        Row(
                            Modifier.fillMaxWidth().pressable { onSkill(sk.id) }.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OmegaIconTile(skillGlyph(sk.name), skillTint(sk.name))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(sk.name, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (bundled) { Spacer(Modifier.width(6.dp)); Tag("内置", s.ok) }
                                }
                                if (sk.description.isNotBlank()) Text(plain(sk.description), style = OmegaType.Caption.copy(fontSize = 13.sp, lineHeight = 18.sp), color = s.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(10.dp))
                            OmegaSwitch(sk.isEnabled, { repo.setEnabled(sk.id, it) })
                        }
                    }
                }
                Text(
                    "技能通过专门的指令和工作流扩展 Omega，启用后会载入系统提示词。",
                    style = OmegaType.Caption.copy(fontSize = 13.sp, lineHeight = 19.sp), color = s.ink2, modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                )
            }
            OmegaSectionTitle("获取更多", Modifier.padding(horizontal = 0.dp))
            OmegaCard(Modifier.fillMaxWidth()) {
                OmegaListRow("技能市场", sub = "浏览社区技能并一键安装", glyph = OmegaIcons.globe, glyphTint = Color(0xFF22D3EE), onClick = onMarket)
                OmegaDivider(start = 74.dp)
                OmegaListRow("从 GitHub、文件或文本导入", sub = "SKILL.md 或 zip 包", glyph = OmegaIcons.download, glyphTint = Color(0xFFA78BFA), onClick = onImport)
            }
        }
    }
}

private fun plain(md: String) = md.replace(Regex("[*_`#>]+"), "").replace(Regex("\\s+"), " ").trim()

private fun skillGlyph(name: String): OmegaGlyphDef {
    val n = name.lowercase()
    return when {
        "pdf" in n || "doc" in n || "file" in n -> OmegaIcons.file
        "web" in n || "search" in n || "browse" in n -> OmegaIcons.globe
        "code" in n || "review" in n || "git" in n -> OmegaIcons.code
        "calendar" in n || "schedule" in n -> OmegaIcons.calendar
        "mail" in n -> OmegaIcons.mail
        "translat" in n -> OmegaIcons.languages
        "image" in n || "photo" in n -> OmegaIcons.image
        "creator" in n || "skill" in n -> OmegaIcons.wand
        else -> OmegaIcons.puzzle
    }
}

private val skillTints = listOf(Color(0xFFA78BFA), Color(0xFF22D3EE), Color(0xFF34D399), Color(0xFFFFB020), Color(0xFFF472B6), Color(0xFF60A5FA))
private fun skillTint(name: String) = skillTints[(name.hashCode() and Int.MAX_VALUE) % skillTints.size]

@Composable
fun OmegaSearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(OmegaRadius.Small)
    Row(
        modifier.fillMaxWidth().height(50.dp).clip(shape).background(if (s.dark) s.surface2 else Color.Black.copy(alpha = 0.04f))
            .border(0.6.dp, s.edge.copy(alpha = 0.7f), shape).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OmegaGlyph(OmegaIcons.search, null, tint = s.ink2, size = 18.dp)
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value, onChange, singleLine = true, textStyle = OmegaType.Body.copy(color = s.ink), cursorBrush = SolidColor(s.accent),
            modifier = Modifier.weight(1f),
            decorationBox = { inner -> Box { if (value.isEmpty()) Text(placeholder, style = OmegaType.Body, color = s.ink2.copy(alpha = 0.75f)); inner() } },
        )
        if (value.isNotEmpty()) OmegaGlyph(OmegaIcons.x, "清除", tint = s.ink2, size = 18.dp, modifier = Modifier.pressable { onChange("") })
    }
}

// ───────────────────────── 记忆 (mockup 10) ─────────────────────────

private data class MemoryStats(
    val coreFiles: Int,
    val dailyCount: Int,
    val totalBytes: Long,
    val week: List<Pair<String, Long>>,
    val globalPreview: String,
    val globalBytes: Long,
    val soulBytes: Long,
    val soulModified: Long,
    val lastDaily: String?,
    val recent: List<Triple<String, String, Boolean>>, // text, when, fromGlobal
)

private fun loadMemoryStats(ctx: Context): MemoryStats {
    val dir = File(ctx.filesDir, "minis-global/memory")
    val files = dir.listFiles()?.filter { it.isFile } ?: emptyList()
    val global = File(dir, "GLOBAL.md")
    val soul = File(dir, "SOUL.md")
    val dateRe = Regex("""^(\d{4}-\d{2}-\d{2})\.md$""")
    val daily = files.filter { dateRe.matches(it.name) }.sortedByDescending { it.name }
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val labels = listOf("日", "一", "二", "三", "四", "五", "六")
    val week = (6 downTo 0).map { back ->
        val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -back) }
        val f = File(dir, fmt.format(c.time) + ".md")
        labels[c.get(Calendar.DAY_OF_WEEK) - 1] to (if (f.isFile) f.length() else 0L)
    }
    val globalText = runCatching { if (global.isFile) global.readText() else "" }.getOrDefault("")
    val bullet = Regex("""^\s*[-*]\s+(.+)$""")
    val recent = mutableListOf<Triple<String, String, Boolean>>()
    globalText.lines().mapNotNull { bullet.find(it)?.groupValues?.get(1)?.trim() }.filter { it.length > 2 }.takeLast(2)
        .forEach { recent += Triple(it, "", true) }
    for (f in daily.take(3)) {
        if (recent.size >= 6) break
        val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
            .mapNotNull { bullet.find(it)?.groupValues?.get(1)?.trim() ?: it.trim().takeIf { t -> t.isNotEmpty() && !t.startsWith("#") && !t.startsWith("---") } }
            .filter { it.length > 2 }
        lines.takeLast(6 - recent.size).reversed().forEach { recent += Triple(it.take(80), relDay(f.name.removeSuffix(".md")), false) }
    }
    return MemoryStats(
        coreFiles = listOf(global, soul).count { it.isFile },
        dailyCount = daily.size,
        totalBytes = files.sumOf { it.length() },
        week = week,
        globalPreview = globalText.lines().firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim().orEmpty(),
        globalBytes = if (global.isFile) global.length() else 0,
        soulBytes = if (soul.isFile) soul.length() else 0,
        soulModified = if (soul.isFile) soul.lastModified() else 0,
        lastDaily = daily.firstOrNull()?.name?.removeSuffix(".md"),
        recent = recent,
    )
}

private fun relDay(ymd: String): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val today = fmt.format(Date())
    val y = fmt.format(Date(System.currentTimeMillis() - 86_400_000L))
    return when (ymd) { today -> "今天"; y -> "昨天"; else -> runCatching { ymd.substring(5).replace("-", " 月 ") + " 日" }.getOrDefault(ymd) }
}

private fun fmtBytes(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", b / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", b / 1024.0 / 1024.0)
}

@Composable
fun OmegaMemoryScreen(
    @Suppress("UNUSED_PARAMETER") repo: MemoryRepository?,
    onBack: () -> Unit,
    onEditGlobal: () -> Unit,
    onPersona: () -> Unit,
    onAllFiles: () -> Unit,
) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    var stats by remember { mutableStateOf<MemoryStats?>(null) }
    var globalOn by remember { mutableStateOf(MemoryGlobalPrefs.isGlobalEnabled(ctx)) }
    LaunchedEffect(Unit) { stats = withContext(Dispatchers.IO) { runCatching { loadMemoryStats(ctx) }.getOrNull() } }
    OmegaPageScaffold(title = "记忆", onBack = onBack, actions = { BarIcon(OmegaIcons.more, "全部记忆文件", onAllFiles) }) {
        PageColumn {
            val st = stats
            OmegaCard(Modifier.fillMaxWidth().testTag("omega_memory_stats")) {
                Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp)) {
                    StatCell(st?.coreFiles?.toString() ?: "–", "记忆文件", Modifier.weight(1f))
                    StatCell(st?.dailyCount?.toString() ?: "–", "每日日志", Modifier.weight(1f))
                    StatCell(st?.let { fmtBytes(it.totalBytes) } ?: "–", "总大小", Modifier.weight(1f))
                }
                Text("近 7 天写入", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(start = 18.dp, top = 8.dp))
                val week = st?.week ?: emptyList()
                val max = (week.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
                Row(Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 18.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    week.forEach { (_, v) ->
                        val frac = if (v <= 0) 0.06f else (0.18f + 0.82f * (v.toFloat() / max)).coerceAtMost(1f)
                        Box(Modifier.weight(1f).fillMaxHeight(frac).clip(RoundedCornerShape(6.dp)).background(
                            if (v <= 0) SolidColor(s.glass) else Brush.verticalGradient(listOf(s.accent, s.accent.copy(alpha = 0.55f))),
                        ))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    week.forEach { (d, _) -> Text(d, style = OmegaType.Caption, color = s.ink2, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                }
            }
            OmegaSectionTitle("默认", Modifier.padding(horizontal = 0.dp))
            OmegaCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("新会话默认启用记忆", style = OmegaType.Row, color = s.ink)
                        Spacer(Modifier.height(2.dp))
                        Text("关闭后，新会话不加载 GLOBAL.md 和每日记忆。单个会话可用 /memory 覆盖。", style = OmegaType.Caption.copy(fontSize = 13.sp, lineHeight = 18.sp), color = s.ink2)
                    }
                    Spacer(Modifier.width(12.dp))
                    OmegaSwitch(globalOn, { globalOn = it; MemoryGlobalPrefs.setGlobalEnabled(ctx, it) })
                }
            }
            OmegaSectionTitle("文件", Modifier.padding(horizontal = 0.dp))
            OmegaCard(Modifier.fillMaxWidth()) {
                val gEmpty = (st?.globalBytes ?: 0L) == 0L || st?.globalPreview.isNullOrBlank()
                OmegaListRow(
                    "GLOBAL.md", sub = if (gEmpty) "Agent 的持久指令 · 空" else "${fmtBytes(st!!.globalBytes)} · ${st.globalPreview}",
                    glyph = OmegaIcons.brain, glyphTint = Color(0xFFA78BFA),
                    trailing = if (gEmpty) "写点什么" else null, trailingColor = s.accent, onClick = onEditGlobal,
                )
                OmegaDivider(start = 74.dp)
                OmegaListRow(
                    "SOUL.md",
                    sub = st?.takeIf { it.soulBytes > 0 }?.let { "${fmtBytes(it.soulBytes)} · ${SimpleDateFormat("M 月 d 日 HH:mm", Locale.CHINA).format(Date(it.soulModified))}" } ?: "人格设定",
                    glyph = OmegaIcons.sparkles, glyphTint = Color(0xFF22D3EE), onClick = onPersona,
                )
                OmegaDivider(start = 74.dp)
                OmegaListRow(
                    "每日日志",
                    sub = st?.let { if (it.dailyCount == 0) "还没有日志" else "${it.dailyCount} 天 · 最近：${it.lastDaily?.let { d -> relDay(d) }}" } ?: "…",
                    glyph = OmegaIcons.calendar, glyphTint = Color(0xFFFFB020), onClick = onAllFiles,
                )
            }
            OmegaSectionTitle("最近记住的", Modifier.padding(horizontal = 0.dp))
            val recent = st?.recent.orEmpty()
            if (recent.isEmpty()) {
                OmegaRichEmpty(
                    OmegaIcons.brain, "还没有记住什么",
                    "对 Omega 说「记住：……」，或在 GLOBAL.md 里写下长期偏好，这里会显示最近的几条。",
                    primary = "写 GLOBAL.md", onPrimary = onEditGlobal,
                )
            } else OmegaCard(Modifier.fillMaxWidth()) {
                recent.forEachIndexed { i, (text, whenStr, fromGlobal) ->
                    if (i > 0) OmegaDivider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(plain(text), style = OmegaType.Body, color = s.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (whenStr.isNotEmpty()) Text(whenStr, style = OmegaType.Caption, color = s.ink2)
                        }
                        Spacer(Modifier.width(10.dp))
                        Tag(if (fromGlobal) "GLOBAL" else "日志", if (fromGlobal) s.accent else s.ink2)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatCell(value: String, label: String, modifier: Modifier) {
    val s = LocalOmegaSkin.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = OmegaType.Title, color = s.ink, maxLines = 1)
        Text(label, style = OmegaType.Caption, color = s.ink2)
    }
}

// ───────────────────────── MCP (mockup 11) ─────────────────────────

private data class McpPreset(val name: String, val desc: String, val glyph: OmegaGlyphDef, val json: String)

private val mcpPresets = listOf(
    McpPreset(
        "Filesystem", "读写沙箱内的文件与目录", OmegaIcons.folder,
        """{"mcpServers":{"filesystem":{"command":"npx","args":["-y","@modelcontextprotocol/server-filesystem","/root"]}}}""",
    ),
    McpPreset(
        "GitHub", "仓库、Issue、PR（需要你的 Token）", OmegaIcons.github,
        """{"mcpServers":{"github":{"url":"https://api.githubcopilot.com/mcp/","headers":{"Authorization":"Bearer <在这里填你的 GitHub Token>"}}}}""",
    ),
    McpPreset(
        "Fetch", "抓取网页并转为 Markdown", OmegaIcons.globe,
        """{"mcpServers":{"fetch":{"command":"uvx","args":["mcp-server-fetch"]}}}""",
    ),
    McpPreset(
        "SQLite", "查询本地数据库", OmegaIcons.database,
        """{"mcpServers":{"sqlite":{"command":"uvx","args":["mcp-server-sqlite","--db-path","/root/data.db"]}}}""",
    ),
)

@Composable
fun OmegaMcpScreen(repo: MCPRepository, onBack: () -> Unit, onEditor: () -> Unit) {
    val s = LocalOmegaSkin.current
    val servers by repo.servers.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { repo.reloadFromDisk() } } }
    var importText by remember { mutableStateOf<String?>(null) }
    OmegaPageScaffold(title = "MCP 集成", onBack = onBack, actions = { BarIcon(OmegaIcons.plus, "添加服务器", onEditor) }) {
        PageColumn {
            if (servers.isEmpty()) {
                OmegaRichEmpty(
                    OmegaIcons.plug, "还没有 MCP 服务器",
                    "连接外部工具后，Omega 可以读写文件、查 GitHub、访问数据库等。",
                    primary = "添加服务器", onPrimary = onEditor,
                    secondary = "从 JSON 导入", secondaryGlyph = OmegaIcons.download, onSecondary = { importText = "" },
                    modifier = Modifier.testTag("omega_mcp_empty"),
                )
            } else {
                OmegaSectionTitle("已添加 · ${servers.count { it.enabled }}/${servers.size} 启用", Modifier.padding(horizontal = 0.dp), action = "从 JSON 导入", onAction = { importText = "" })
                OmegaCard(Modifier.fillMaxWidth().testTag("omega_mcp_list")) {
                    servers.forEachIndexed { i, sv ->
                        if (i > 0) OmegaDivider(start = 74.dp)
                        Row(Modifier.fillMaxWidth().pressable(onClick = onEditor).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                            OmegaIconTile(if (sv.isStdio) OmegaIcons.terminal else OmegaIcons.globe, if (sv.isStdio) Color(0xFF34D399) else Color(0xFF22D3EE))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(sv.id, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    Spacer(Modifier.width(6.dp)); Tag(if (sv.isStdio) "STDIO" else "HTTP", s.ink2)
                                }
                                Text(sv.note?.takeIf { it.isNotBlank() } ?: sv.transportSummary, style = OmegaType.Mono.copy(fontSize = 12.sp), color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(10.dp))
                            OmegaSwitch(sv.enabled, { repo.setEnabled(sv.id, it) })
                        }
                    }
                }
            }
            OmegaSectionTitle("常用服务器", Modifier.padding(horizontal = 0.dp))
            OmegaCard(Modifier.fillMaxWidth()) {
                mcpPresets.forEachIndexed { i, p ->
                    if (i > 0) OmegaDivider(start = 74.dp)
                    val added = servers.any { it.id.equals(p.name, true) }
                    OmegaListRow(
                        p.name, sub = p.desc, glyph = p.glyph, glyphTint = s.ink2, chevron = false,
                        end = { OmegaPillButton(if (added) "已添加" else "添加", glyph = if (added) OmegaIcons.check else OmegaIcons.plus, enabled = !added) { importText = p.json } },
                    )
                }
            }
            Text(
                "通过 minis-mcp-cli 调用。配置保存在 /var/minis/mcp-servers/servers.json，与 Claude Desktop 格式兼容。命令型服务器在沙箱里运行，需要沙箱里有 npx / uvx。",
                style = OmegaType.Caption.copy(fontSize = 13.sp, lineHeight = 19.sp), color = s.ink2, modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
            )
        }
    }
    importText?.let { t ->
        var text by remember(t) { mutableStateOf(t) }
        val n = remember(text) { repo.previewImport(text) }
        AlertDialog(
            onDismissRequest = { importText = null },
            title = { Text("从 JSON 导入") },
            text = {
                Column {
                    Text("粘贴 Claude Desktop 格式的配置，确认无误后导入。", style = OmegaType.Caption, color = s.ink2)
                    Spacer(Modifier.height(8.dp))
                    OmegaFilledField("JSON", text, { text = it }, singleLine = false, minLines = 5, maxLines = 10, textStyle = OmegaType.Mono.copy(fontSize = 12.5.sp, lineHeight = 17.sp))
                    Spacer(Modifier.height(6.dp))
                    Text(if (n > 0) "识别到 $n 个服务器" else "还没识别到服务器", style = OmegaType.Caption, color = if (n > 0) s.ok else s.ink2)
                }
            },
            confirmButton = {
                TextButton(enabled = n > 0, onClick = {
                    val added = repo.importJSON(text)
                    importText = null
                    OmegaToast.show(if (added.isNotEmpty()) "已导入 ${added.size} 个服务器" else "导入失败：JSON 格式不对", if (added.isNotEmpty()) OmegaToastData.Tone.OK else OmegaToastData.Tone.BAD)
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { importText = null }) { Text("取消") } },
        )
    }
}
