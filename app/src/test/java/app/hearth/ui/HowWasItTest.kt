package app.hearth.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.hearth.ui.recipes.HowWasItBody
import app.hearth.ui.theme.HearthTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What's in the "How was it?" dialog; without its window, where Robolectric never settles on a text field. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = RobolectricDeviceQualifiers.Pixel7, application = android.app.Application::class)
class HowWasItTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun thumbAndNote() {
        var verdict by mutableStateOf("")
        var note by mutableStateOf("")
        compose.setContent { HearthTheme { Surface { HowWasItBody("Cooked! +15 points", verdict, { verdict = it }, note, { note = it }) } } }
        compose.onNode(hasText("Not for me")).performClick()
        assertEquals("down", verdict)
        compose.onNode(hasText("I like it")).performClick()
        assertEquals("up", verdict)
        compose.onNode(hasSetTextAction()).performTextInput("Less salt")
        assertEquals("Less salt", note)
        compose.onRoot().captureRoboImage("build/screenshots/12-how-was-it.png")
        compose.onNode(hasText("I like it")).performClick()
        assertEquals("", verdict) // tapped again: taken back
    }
}
