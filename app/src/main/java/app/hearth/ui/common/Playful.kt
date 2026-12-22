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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.hearth.ui.theme.HearthLight
import app.hearth.ui.theme.Ink
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.luminance
import app.hearth.ui.theme.LocalHearthStyle
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.cos
import kotlin.math.sin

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

/** A magnet colour as the theme wants it: bright, or pastel in Strawberry. */
@Composable
fun magnetFill(m: Magnet): Color = if (LocalHearthStyle.current.flowers) m.soft else m.strong

/**
 * A thick ink outline with a hard offset shadow, like a sticker. The theme
 * decides the outline and shadow (Ledger: a thin line and no shadow). On the
 * fridge door only buttons ([pressable]) look like that; the rest is paper.
 */
fun Modifier.sticker(
    color: Color,
    shape: Shape? = null,
    shadow: Color? = null,
    offset: Dp = 4.dp,
    pressable: Boolean = false,
): Modifier = composed {
    val style = LocalHearthStyle.current
    if (style.magnets && !pressable) {
        val paper = shape ?: RoundedCornerShape(6.dp)
        return@composed this.shadow(4.dp, paper, clip = false).clip(paper).background(color)
    }
    val shape = shape ?: RoundedCornerShape(16.dp)
    val shadowColor = if (!style.playful || style.flowers) Color.Transparent else shadow ?: style.shadow
    val base = drawBehind {
        if (shadowColor.alpha > 0f) {
            val o = offset.toPx()
            translate(o, o) { drawOutline(shape.createOutline(size, layoutDirection, this), shadowColor) }
        }
    }
    if (style.flowers) {
        base.clip(shape).background(color)
            .drawWithContent {
                drawContent()
                // A little bunch of flowers peeking in from the corner, and a stitched edge.
                if (size.width > 120.dp.toPx() && size.height > 60.dp.toPx()) {
                    val r = 11.dp.toPx()
                    flower(Offset(size.width - r * 1.1f, size.height - r * 1.2f), r, Color(0xFFF7B6CC))
                    flower(Offset(size.width - r * 2.9f, size.height - r * 0.4f), r * 0.65f, Color(0xFFE3D5F5))
                }
                drawOutline(
                    shape.createOutline(size, layoutDirection, this), style.outline,
                    style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))),
                )
            }
    } else {
        base.border(style.outlineWidth.dp, style.outline, shape).clip(shape).background(color)
    }
}

/** A five-petal flower with a butter-yellow middle. */
fun DrawScope.flower(center: Offset, radius: Float, petals: Color) {
    for (i in 0 until 5) {
        val a = Math.toRadians(-90.0 + 72 * i)
        drawCircle(petals, radius * 0.5f, center + Offset((cos(a) * radius * 0.55f).toFloat(), (sin(a) * radius * 0.55f).toFloat()))
    }
    drawCircle(Color(0xFFFFE08A), radius * 0.32f, center)
}

/** A round fridge magnet, lit from the top left. */
private fun DrawScope.fridgeMagnet() {
    val r = size.minDimension / 2
    drawCircle(Color.Black.copy(alpha = 0.22f), r, center + Offset(0f, r * 0.22f))
    drawCircle(
        Brush.radialGradient(
            0f to Color(0xFFFF9D86), 0.45f to Color(0xFFD9492B), 1f to Color(0xFFA93218),
            center = Offset(size.width * 0.36f, size.height * 0.3f), radius = r * 1.4f,
        ),
        r,
    )
}

/** A sticky note, held by a magnet (or a flower, in Strawberry). */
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
                .sticker(color, RoundedCornerShape(if (LocalHearthStyle.current.flowers) 22.dp else if (playful) 4.dp else 10.dp), Ink.copy(alpha = 0.16f), 4.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(18.dp, 20.dp, 18.dp, 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) { OnPaper(color) { content() } }
        val flowers = LocalHearthStyle.current.flowers
        if (flowers) {
            Box(Modifier.align(Alignment.TopCenter).offset(y = (-6).dp).size(26.dp).drawBehind { flower(center, size.minDimension / 2, Color(0xFFF7B6CC)) })
        } else if (playful) {
            Box(Modifier.align(Alignment.TopCenter).offset(y = (-10).dp).size(22.dp).drawBehind { fridgeMagnet() })
        }
    }
}

/**
 * Content on a coloured background, in colours that can be read on it. A
 * pastel note stays pastel in dark mode, so its text switches to the light
 * palette's dark ink; on dark paper the theme's own colours are kept.
 */
@Composable
fun OnPaper(background: Color, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val lightPaper = background.alpha > 0.5f && background.luminance() > 0.45f
    val darkTheme = scheme.onSurface.luminance() > 0.5f
    if (lightPaper && darkTheme) {
        MaterialTheme(colorScheme = HearthLight.copy(onSurface = Ink, onBackground = Ink)) {
            CompositionLocalProvider(LocalContentColor provides Ink, content = content)
        }
    } else {
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content)
    }
}

/** Ink or the theme's text colour, whichever can be read on [background]. */
@Composable
fun readableOn(background: Color): Color =
    if (background.alpha > 0.5f && background.luminance() > 0.45f) Ink else MaterialTheme.colorScheme.onSurface

/** The main action on a screen, as a sticker button. */
@Composable
fun StickerButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Row(
        modifier.sticker(color, RoundedCornerShape(14.dp), offset = 3.dp, pressable = true).clickable(onClick = onClick).padding(18.dp, 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val fg = if (color == MaterialTheme.colorScheme.primary) MaterialTheme.colorScheme.onPrimary else Ink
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
        Modifier.size(size).clip(CircleShape).background(magnetFill(Magnet.of(key))).border(2.dp, Ink, CircleShape),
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
