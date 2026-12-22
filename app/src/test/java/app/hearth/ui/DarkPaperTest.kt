package app.hearth.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.hearth.ui.common.Magnet
import app.hearth.ui.common.StickyNote
import app.hearth.ui.theme.HearthTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pastel notes stay pastel in dark mode; what's written on them must stay dark enough to read. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-night-xxhdpi")
class DarkPaperTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun `text on pastel notes is dark in dark mode`() {
        val seen = mutableListOf<Pair<Color, Color>>()
        compose.setContent {
            HearthTheme {
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    for (paper in listOf(Color(0xFFD6EEDC), Magnet.Butter.soft, MaterialTheme.colorScheme.tertiaryContainer)) {
                        StickyNote(paper) {
                            seen += paper to LocalContentColor.current
                            seen += paper to MaterialTheme.colorScheme.onSurfaceVariant
                            Text("0", style = MaterialTheme.typography.displaySmall)
                            Text("paw points to spend", style = MaterialTheme.typography.titleSmall)
                            Text("• Pick an everyday dinner: 3", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/dark-paper.png")
        assertTrue("the test must run in dark mode", seen.isNotEmpty())
        for ((paper, text) in seen) {
            val (hi, lo) = listOf(paper.luminance(), text.luminance()).sortedDescending()
            val contrast = (hi + 0.05f) / (lo + 0.05f)
            assertTrue("contrast $contrast of $text on $paper", contrast >= 4.5f)
        }
    }

    @Test fun `a device that is on can be read in dark mode`() {
        val lamp = app.hearth.data.Device(id = "1", name = "Sofa lamp", icon = "💡", text = "On", on = true, action = "toggle")
        compose.setContent {
            HearthTheme {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    app.hearth.ui.home.DeviceTile(lamp, false, 160.dp, {}, {}, {})
                    app.hearth.ui.home.DeviceTile(lamp.copy(name = "Kettle", icon = "🔌", text = "Off", on = false), false, 160.dp, {}, {}, {})
                    app.hearth.ui.home.DeviceTile(lamp.copy(name = "Heating", icon = "🌡️", text = "20.5 °C", action = null, target = 21.0), false, 160.dp, {}, {}, {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/dark-devices.png")
        for (text in listOf("Sofa lamp", "On", "Heating", "21 °C")) {
            val laid = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(laid)
            val ink = laid.first().layoutInput.style.color
            assertTrue("$text is $ink on yellow", ink.luminance() < 0.15f)
        }
    }
}
