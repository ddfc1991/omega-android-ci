package com.omegabot.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * [omegabot 1.0.7] Card under an `image_generate` call that found no image model:
 * says what to add and where, with a 去配置 button (opens 模型与服务商 through the
 * app's own minis://settings/providers deep link).
 */
@Composable
fun OmegaImageModelNotice(modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    val ctx = LocalContext.current
    Column(
        modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(18.dp)).background(s.surface2)
            .border(0.8.dp, s.edge, RoundedCornerShape(18.dp)).padding(14.dp).testTag("omega_image_model_notice"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(s.accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                OmegaGlyph(OmegaIcons.image, null, tint = s.accent, size = 20.dp)
            }
            Spacer(Modifier.width(10.dp))
            Text("还没有可用的生图模型", style = OmegaType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = s.ink)
        }
        Text(
            "在「我的 › 模型与服务商」添加支持生图的服务商并勾选它的生图模型，例如 Agnes AI 的 agnes-image-2.1-flash，" +
                "或 OpenAI 兼容服务的 gpt-image-1 / dall-e-3 / flux。模型列表里带「生图」标记的就是。",
            style = OmegaType.Body.copy(fontSize = 13.5.sp, lineHeight = 20.sp), color = s.ink2,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            Text(
                "去配置",
                style = OmegaType.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = s.onAccent,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(s.accent)
                    .pressable { openProviders(ctx) }.padding(horizontal = 18.dp, vertical = 9.dp).testTag("omega_image_configure"),
            )
        }
    }
}

fun openProviders(ctx: Context) {
    runCatching {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("minis://settings/providers"))
                .setPackage(ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }
}

/** True for an image_generate tool result that reported no usable image model. */
fun isNoImageModelResult(toolName: String?, content: String?): Boolean =
    toolName == "image_generate" && content?.startsWith("NO_IMAGE_MODEL") == true
