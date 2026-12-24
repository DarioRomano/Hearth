package app.hearth.ui.cats

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.hearth.R
import app.hearth.ui.common.Magnet
import app.hearth.ui.theme.Ink
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.random.Random

/** Poses the cats have pictures for (CatFrames.kt), and how long each frame shows. */
enum class Pose(val key: String, val frameMs: Long) {
    Walk("walk", 150), Run("run", 80), Sit("sit", 0), Eat("eat", 320), Loaf("loaf", 0), Sleep("sleep", 1400), Bongo("bongo", 140),
}

private fun frames(cat: String, pose: Pose): IntArray =
    catFrames["${cat}_${pose.key}"] ?: catFrames["${cat}_sit"]!!

/** One cat, animated for poses with several frames. */
@Composable
fun CatImage(cat: String, pose: Pose, width: Dp, modifier: Modifier = Modifier, facingLeft: Boolean = false, outfit: String? = null) {
    val ids = frames(cat, pose)
    // The outfit is a layer of its own over each frame (CatFrames.kt).
    val dressed = outfit?.takeIf { it.isNotBlank() }?.let { outfitFrames["${cat}_${pose.key}_$it"] ?: outfitFrames["${cat}_sit_$it"] }
    // Every frame is read before the first one shows, so none is read mid-stride.
    val pictures = ids.map { ImageBitmap.imageResource(it) }
    val layers = dressed?.map { ImageBitmap.imageResource(it) }
    var frame by remember { mutableStateOf(0) }
    LaunchedEffect(pose, cat) {
        frame = 0
        if (ids.size > 1) while (true) {
            delay(pose.frameMs)
            frame = (frame + 1) % ids.size
        }
    }
    Box(modifier.width(width).graphicsLayer { scaleX = if (facingLeft) -1f else 1f }) {
        Image(
            bitmap = pictures[frame % pictures.size],
            contentDescription = if (cat == "haku") "Haku" else "Milo",
            filterQuality = FilterQuality.Medium,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.width(width),
        )
        if (layers != null && layers.size == pictures.size) {
            Image(
                bitmap = layers[frame % layers.size],
                contentDescription = null,
                filterQuality = FilterQuality.Medium,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.width(width),
            )
        }
    }
}

/** A toy from the cats' shop. */
@Composable
fun ToyImage(toy: String, width: Dp, modifier: Modifier = Modifier) {
    val id = toyPictures[toy] ?: return
    Image(
        bitmap = ImageBitmap.imageResource(id),
        contentDescription = null,
        filterQuality = FilterQuality.Medium,
        contentScale = ContentScale.FillWidth,
        modifier = modifier.width(width),
    )
}

private class CatState(x: Float, pose: Pose) {
    val x = Animatable(x)
    var pose by mutableStateOf(pose)
    var facingLeft by mutableStateOf(false)
    var bubble by mutableStateOf<String?>(null)
    var hearts by mutableStateOf(false)
    var busy = false

    suspend fun goTo(target: Float, pose: Pose, dpPerSecond: Float) {
        facingLeft = target < x.value
        this.pose = pose
        bubble = null
        val ms = (abs(target - x.value) / dpPerSecond * 1000).toInt().coerceAtLeast(250)
        x.animateTo(target, tween(ms, easing = LinearEasing))
    }
}

/**
 * Haku and Milo along the bottom of the screen. Haku loafs, naps and raids
 * Milo's bowl; Milo dashes about, chases Haku and curls up next to him.
 * Tap Haku to bongo him, tap Milo for a cuddle.
 */
@Composable
fun Pets(onPet: (String) -> Unit, toys: Set<String>, modifier: Modifier = Modifier, wardrobe: Map<String, app.hearth.data.Worn>? = null) {
    val context = LocalContext.current
    val still = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        // The right side is where screens keep their main button; the cats stay clear of it.
        val width = maxWidth.value * 0.62f
        val size = 76f
        val bowlX = 12f
        val home = width * 0.55f
        val haku = remember { CatState(home, Pose.Loaf) }
        val milo = remember { CatState(home - size + 6, Pose.Sleep) }
        val scope = rememberCoroutineScope()

        if (!still) {
            LaunchedEffect(Unit) {
                delay(5000)
                while (true) {
                    if (!haku.busy) {
                        val r = Random.nextFloat()
                        if (r < 0.3f) {
                            haku.busy = true
                            haku.goTo(bowlX + 30, Pose.Walk, 30f)
                            haku.pose = Pose.Eat
                            haku.bubble = listOf("nom.", "*definitely his own bowl*", "nom nom.").random()
                            if (!milo.busy) {
                                milo.busy = true
                                milo.goTo(bowlX + 30 + size, Pose.Run, 160f)
                                milo.pose = Pose.Sit
                                milo.bubble = "hey! that's mine!"
                                delay(4500)
                                milo.busy = false
                            } else delay(5000)
                            haku.goTo(home, Pose.Walk, 30f)
                            haku.pose = Pose.Loaf
                            haku.busy = false
                        } else {
                            haku.pose = if (Random.nextBoolean()) Pose.Sleep else Pose.Loaf
                        }
                    }
                    delay(Random.nextLong(20_000, 45_000))
                }
            }
            LaunchedEffect(Unit) {
                delay(3000)
                while (true) {
                    if (!milo.busy) {
                        milo.busy = true
                        val r = Random.nextFloat()
                        when {
                            r < 0.45f -> {
                                milo.goTo(Random.nextFloat() * (width - size), if (Random.nextFloat() < 0.6f) Pose.Run else Pose.Walk, 150f)
                                milo.pose = Pose.Sit
                            }
                            r < 0.65f && !haku.busy -> coroutineScope {
                                haku.busy = true
                                val target = if (haku.x.value > width / 2) 4f else width - size - 4f
                                launch { haku.goTo(target, Pose.Run, 150f); haku.pose = Pose.Sit; haku.bubble = "...fine." }
                                milo.goTo(target + if (target < haku.x.value) size * 0.9f else -size * 0.9f, Pose.Run, 170f)
                                milo.pose = Pose.Sit
                                milo.bubble = "tag!"
                                delay(3500)
                                launch { haku.goTo(home, Pose.Walk, 40f); haku.pose = Pose.Loaf }
                                milo.goTo(home - size + 6, Pose.Walk, 60f)
                                milo.pose = Pose.Loaf
                                milo.bubble = "cuddle time"
                                haku.busy = false
                            }
                            else -> {
                                milo.goTo(haku.x.value - size + 6, Pose.Walk, 60f)
                                milo.pose = Pose.Sleep
                                delay(Random.nextLong(10_000, 20_000))
                            }
                        }
                        milo.busy = false
                    }
                    delay(Random.nextLong(5_000, 12_000))
                }
            }
        }

        Bowl(Modifier.align(Alignment.BottomStart).offset(x = bowlX.dp))
        for ((name, cat) in listOf("milo" to milo, "haku" to haku)) {
            Box(
                Modifier.align(Alignment.BottomStart).offset(x = cat.x.value.dp)
                    .semantics { contentDescription = if (name == "haku") "Bongo Haku" else "Cuddle Milo" }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        onPet(name)
                        scope.launch {
                            if (name == "haku") {
                                val before = cat.pose
                                cat.pose = Pose.Bongo
                                cat.bubble = listOf("prrt.", "...more.", "*slow blink*", "bong bong", "acceptable.").random()
                                delay(2600)
                                if (!cat.busy) cat.pose = if (before == Pose.Bongo) Pose.Loaf else before
                            } else {
                                cat.hearts = true
                                cat.bubble = listOf("purrrrr!", "again! again!", "mrrp ♥", "*headbutt*").random()
                                delay(2400)
                                cat.hearts = false
                            }
                        }
                    },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    cat.bubble?.let { Bubble(it) }
                    if (cat.hearts) Text("♥ ♥ ♥", color = Magnet.Radish.strong, fontWeight = FontWeight.Bold)
                    CatImage(name, cat.pose, size.dp, facingLeft = cat.facingLeft, outfit = wardrobe?.get(name)?.outfit)
                }
            }
        }
    }
}

@Composable
private fun Bubble(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = Ink,
        modifier = Modifier.padding(bottom = 2.dp)
            .background(Color.White, RoundedCornerShape(10.dp))
            .border(1.5.dp, Ink, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun Bowl(modifier: Modifier) {
    Box(
        modifier.size(40.dp, 14.dp).background(Magnet.Lilac.strong, RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp))
            .border(1.5.dp, Ink, RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp)),
        contentAlignment = Alignment.Center,
    ) { Text("MILO", style = MaterialTheme.typography.labelSmall, color = Ink, modifier = Modifier.scale(0.8f)) }
}
