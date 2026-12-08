package app.hearth.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.hearth.ui.theme.Ink
import app.hearth.ui.theme.LocalHearthStyle
import androidx.compose.ui.composed

/** Fridge-magnet colours, the same set (and the same choice per id) as the web app. */
enum class Magnet(val strong: Color, val soft: Color) {
    Butter(Color(0xFFF7C948), Color(0xFFFDEBA8)),
    Tomato(Color(0xFFEE6A4C), Color(0xFFFBD3C8)),
    Radish(Color(0xFFF49AC1), Color(0xFFFCD9E8)),
    Orange(Color(0xFFF59B4C), Color(0xFFFDE0C2)),
    Lilac(Color(0xFFC3A3EE), Color(0xFFEBDFFB)),
    Peach(Color(0xFFFFB894), Color(0xFFFFE3D4)),
    ;

    companion object {
        /** A stable colour for something, from its id or name (FNV-1a plus a final mix, as on the web). */
        fun of(key: String): Magnet {
            var h = 0x811c9dc5.toInt()
            for (c in key) h = (h xor c.code) * 0x01000193
            h = h xor (h ushr 15); h *= 0x2c1b3c6d; h = h xor (h ushr 12)
            return entries[((h.toLong() and 0xffffffffL) % entries.size).toInt()]
        }
    }
}

/**
 * A thick ink outline with a hard offset shadow, like a sticker. The theme
 * decides the outline and shadow (Ledger: a thin line and no shadow).
 */
fun Modifier.sticker(
    color: Color,
    shape: Shape = RoundedCornerShape(16.dp),
    shadow: Color? = null,
    offset: Dp = 4.dp,
): Modifier = composed {
    val style = LocalHearthStyle.current
    val shadowColor = if (!style.playful) Color.Transparent else shadow ?: style.shadow
    drawBehind {
        if (shadowColor.alpha > 0f) {
            val o = offset.toPx()
            translate(o, o) { drawOutline(shape.createOutline(size, layoutDirection, this), shadowColor) }
        }
    }
        .border(style.outlineWidth.dp, style.outline, shape)
        .clip(shape)
        .background(color)
}

/** A sticky note held on with a strip of tape. */
@Composable
fun StickyNote(
    color: Color,
    modifier: Modifier = Modifier,
    tilt: Float = -1f,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val playful = LocalHearthStyle.current.playful
    Box(modifier.rotate(if (playful) tilt else 0f).padding(top = 9.dp)) {
        Column(
            Modifier.fillMaxWidth()
                .sticker(color, RoundedCornerShape(if (playful) 4.dp else 10.dp), Ink.copy(alpha = 0.16f), 4.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(18.dp, 20.dp, 18.dp, 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
        if (playful) {
            Box(
                Modifier.align(Alignment.TopCenter).offset(y = (-9).dp).rotate(-3f).size(70.dp, 20.dp)
                    .background(Color.White.copy(alpha = 0.6f))
                    .border(1.dp, Ink.copy(alpha = 0.15f)),
            )
        }
    }
}

/** The main action on a screen, as a sticker button. */
@Composable
fun StickerButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Row(
        modifier.sticker(color, RoundedCornerShape(14.dp), offset = 3.dp).clickable(onClick = onClick).padding(18.dp, 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val fg = if (color == MaterialTheme.colorScheme.primary) Color.White else Ink
        icon?.let { Icon(it, null, tint = fg) }
        Text(text, color = fg, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

/** A tag in its magnet colour; filled with ink when selected. */
@Composable
fun MagnetChip(text: String, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(50)
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) Color.White else Ink,
        modifier = Modifier.clip(shape)
            .background(if (selected) Ink else Magnet.of(text).soft)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(12.dp, 5.dp),
    )
}

/** A round initial for a person or recipe. */
@Composable
fun Avatar(name: String, key: String, size: Dp = 40.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Magnet.of(key).strong).border(2.dp, Ink, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = Ink)
    }
}

@Composable
fun Doodle(@DrawableRes res: Int, size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(res), null, modifier.size(size))
}

/** What an empty screen shows: a doodle, a heading and a nudge. */
@Composable
fun PlayfulEmpty(@DrawableRes doodle: Int, title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Doodle(doodle, 120.dp, Modifier.rotate(-6f))
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(
            body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}
