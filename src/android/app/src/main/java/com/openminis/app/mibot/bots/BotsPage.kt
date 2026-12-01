package com.openminis.app.mibot.bots

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.openminis.app.MinisApp
import com.openminis.app.data.model.SubAgentDefinition
import com.openminis.app.data.model.SubAgentLimits
import com.openminis.app.mibot.design.ChipKind
import com.openminis.app.mibot.design.MibotButton
import com.openminis.app.mibot.design.MibotCard
import com.openminis.app.mibot.design.MibotFootnote
import com.openminis.app.mibot.design.MibotPageTitle
import com.openminis.app.mibot.design.MibotRow
import com.openminis.app.mibot.design.MibotSectionHeader
import com.openminis.app.mibot.design.MibotTokens
import com.openminis.app.mibot.design.StatusChip
import com.openminis.app.mibot.design.t
import com.openminis.app.mibot.design.tc
import com.openminis.app.ui.glass.LocalGlassBottomInset
import org.json.JSONObject
import java.io.File

private val avatarColors = listOf(MibotTokens.Brick, MibotTokens.Sky, MibotTokens.Green, MibotTokens.Purple, MibotTokens.Amber, MibotTokens.Teal)

private fun avatarFile(ctx: Context, id: String) = File(ctx.filesDir, "mibot/avatars/$id.png")

@Composable
private fun BotAvatar(ctx: Context, def: SubAgentDefinition, index: Int) {
    val file = avatarFile(ctx, def.id)
    val bmp = remember(def.id, file.lastModified()) {
        if (file.exists()) runCatching {
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
        }.getOrNull() else null
    }
    if (bmp != null) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(Color(0xFF181A20)),
            contentAlignment = Alignment.Center,
        ) {
            Image(bmp, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    } else {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            SingleCharacterGlyph(singleCharacterAt(index), size = 30.dp)
        }
    }
}

/**
 * [fork/mibot-v2] Bots tab. A Bot is a saved, named agent profile — the same
 * thing the main agent delegates to as a sub-agent (subagent_task `agent`),
 * so the old Settings › Sub agents page and this tab are one list now.
 * Temporary sub-agent runs show inside the chat that started them.
 */
@Composable
fun BotsPage(onOpen: (String) -> Unit, onNew: () -> Unit, onAgentSettings: () -> Unit, onPlugins: () -> Unit = {}, showTitle: Boolean = true) {
    val ctx = LocalContext.current
    val repo = remember { (ctx.applicationContext as MinisApp).providerRepository }
    var gen by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { gen++ } }
    val roster = remember(gen) { repo.subAgents }
    val bottom = LocalGlassBottomInset.current

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val msg = PersonaCards.import(ctx, uri)
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            gen++
        }
    }

    // [omegabot 1.0.4] HQ grouped lists (HqKit): one section per group, no nested cards,
    // no English subtitles; persona-card import details folded under 高级.
    val omegaSkin = com.omegabot.ui.LocalOmegaSkin.current
    LazyColumn(Modifier.fillMaxSize().background(com.omegabot.ui.hqCanvas(omegaSkin)), contentPadding = PaddingValues(top = 6.dp, bottom = bottom + 24.dp)) {
        if (showTitle) item { com.omegabot.ui.HqLargeHeader("伙伴") }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                com.omegabot.ui.HqButton("新建伙伴", modifier = Modifier.weight(1f), onClick = onNew)
                com.omegabot.ui.HqButton("导入人设卡", modifier = Modifier.weight(1f), kind = com.omegabot.ui.HqButtonKind.SECONDARY, onClick = {
                    importer.launch(arrayOf("application/json", "image/png", "text/plain", "application/octet-stream"))
                })
            }
        }
        item {
            com.omegabot.ui.HqSection("我的伙伴 · ${roster.size}")
            com.omegabot.ui.HqGroup {
                roster.forEachIndexed { i, def ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.size(16.dp))
                        BotAvatar(ctx, def, i)
                        Box(Modifier.weight(1f)) {
                            com.omegabot.ui.HqRow(
                                title = def.displayName(ctx),
                                sub = def.displayDescription(ctx),
                                value = if (def.isBuiltIn) "内置" else null,
                                divider = i < roster.size - 1,
                                onClick = { onOpen(def.id) },
                            )
                        }
                    }
                }
            }
        }
        item {
            com.omegabot.ui.HqSection("分工")
            com.omegabot.ui.HqGroup {
                com.omegabot.ui.HqRow("委派设置", "主 AI 能不能把活分给伙伴、按什么顺序、同时几个", icon = com.omegabot.ui.icons.Lx.Tune, tint = com.omegabot.ui.HqTint.Slate, onClick = onAgentSettings)
                com.omegabot.ui.HqRow("插件", "给伙伴和 Omega 加新能力", icon = com.omegabot.ui.icons.Lx.Extension, tint = com.omegabot.ui.HqTint.Plum, divider = false, onClick = onPlugins)
            }
        }
        item {
            com.omegabot.ui.HqAdvanced {
                Text(
                    "主 AI 可以临时开一个帮手，也可以直接叫这里保存的伙伴；临时帮手的过程显示在对应对话里。人设卡支持 Character Card V2/V3（JSON 或藏在 PNG 里），请只导入你有权使用的角色和头像。",
                    style = com.omegabot.ui.HqType.Sub, color = omegaSkin.ink2,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * [fork/mibot-v2] Character Card V2/V3 import (JSON, or PNG with a `chara` /
 * `ccv3` tEXt chunk). The card becomes a Bot: persona text goes into the
 * Bot's instructions, the PNG becomes its avatar, and the original card is
 * kept next to it (filesDir/mibot/personas) for later export.
 */
object PersonaCards {
    fun import(ctx: Context, uri: Uri): String = runCatching {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("cannot read file")
        val isPng = bytes.size > 8 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
        val jsonText = if (isPng) pngCard(bytes) ?: error(tc(ctx, "PNG 里没有人设卡数据", "No card data in this PNG")) else String(bytes, Charsets.UTF_8)
        val root = JSONObject(jsonText)
        val d = root.optJSONObject("data") ?: root
        val name = d.optString("name").ifBlank { error("card has no name") }
        val repo = (ctx.applicationContext as MinisApp).providerRepository
        val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "persona_" + (System.currentTimeMillis() % 100000) }
        val wire = generateSequence(slug) { it + "_" }.first { cand -> repo.subAgents.none { it.name.equals(cand, true) } }.take(SubAgentLimits.NAME_MAX_LENGTH)
        val extras = d.optJSONObject("extensions")?.optJSONObject("mibot")
        val instructions = buildString {
            append("You are role-playing the persona \"").append(name).append("\". Stay in character.\n")
            fun sec(label: String, key: String) { d.optString(key).takeIf { it.isNotBlank() }?.let { append("\n## ").append(label).append("\n").append(it).append("\n") } }
            sec("System", "system_prompt")
            sec("Description", "description")
            sec("Personality", "personality")
            sec("Scenario", "scenario")
            sec("Example dialogue", "mes_example")
            sec("Opening line", "first_mes")
            extras?.optString("speech_habits")?.takeIf { it.isNotBlank() }?.let { append("\n## Speech habits\n").append(it).append("\n") }
        }
        val desc = (d.optString("creator_notes").ifBlank { d.optString("description") }).replace('\n', ' ').take(SubAgentLimits.DESCRIPTION_MAX_LENGTH)
            .ifBlank { "Persona: $name" }
        val def = SubAgentDefinition(
            name = wire,
            description = "[$name] $desc".take(SubAgentLimits.DESCRIPTION_MAX_LENGTH),
            instructions = instructions.take(SubAgentLimits.INSTRUCTIONS_MAX_LENGTH),
            sortOrder = repo.subAgents.size,
        )
        repo.upsertSubAgent(def)
        File(ctx.filesDir, "mibot/personas").apply { mkdirs() }.resolve("${def.id}.json").writeText(jsonText)
        if (isPng) avatarFile(ctx, def.id).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        tc(ctx, "已导入「$name」", "Imported \"$name\"")
    }.getOrElse { tc(ctx, "导入失败：", "Import failed: ") + (it.message ?: it.javaClass.simpleName) }

    /** Reads a `ccv3` (preferred) or `chara` tEXt chunk; values are base64 JSON. */
    private fun pngCard(b: ByteArray): String? {
        var pos = 8
        var chara: String? = null
        var ccv3: String? = null
        while (pos + 12 <= b.size) {
            val len = ((b[pos].toInt() and 0xFF) shl 24) or ((b[pos + 1].toInt() and 0xFF) shl 16) or
                ((b[pos + 2].toInt() and 0xFF) shl 8) or (b[pos + 3].toInt() and 0xFF)
            val type = String(b, pos + 4, 4, Charsets.ISO_8859_1)
            val start = pos + 8
            if (len < 0 || start + len > b.size) break
            if (type == "tEXt") {
                val chunk = b.copyOfRange(start, start + len)
                val nul = chunk.indexOf(0.toByte())
                if (nul > 0) {
                    val key = String(chunk, 0, nul, Charsets.ISO_8859_1)
                    val value = String(chunk, nul + 1, chunk.size - nul - 1, Charsets.ISO_8859_1)
                    val decoded = runCatching { String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()
                    if (key.equals("ccv3", true)) ccv3 = decoded
                    if (key.equals("chara", true)) chara = decoded
                }
            }
            if (type == "IEND") break
            pos = start + len + 4
        }
        return ccv3 ?: chara
    }
}
