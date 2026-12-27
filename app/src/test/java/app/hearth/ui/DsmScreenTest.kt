package app.hearth.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.hearth.HearthApp
import app.hearth.data.remote.DsmAnswer
import app.hearth.ui.auth.AuthViewModel
import app.hearth.ui.auth.DsmSignIn
import app.hearth.ui.theme.HearthTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The steps of signing in with DSM, as the screen shows them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = RobolectricDeviceQualifiers.Pixel7)
class DsmScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication() as HearthApp

    private fun show(askCode: Boolean = false, firstTime: DsmAnswer.FirstTime? = null) = compose.setContent {
        HearthTheme {
            Surface {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    DsmSignIn(AuthViewModel(app.container.auth), "myhome", busy = false, askCode = askCode, firstTime = firstTime)
                }
            }
        }
    }

    private fun field(label: String) = compose.onNode(hasText(label) and hasSetTextAction())
    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/screenshots/$name.png")

    @Test fun signInTab() {
        compose.setContent { HearthTheme { HearthRoot(app) } }
        compose.onNodeWithText("With DSM").performClick()
        compose.onNodeWithText("DSM username").assertExists()
        compose.onNodeWithText("Email").assertDoesNotExist()
        shot("dsm-1-sign-in")
    }

    @Test fun code() {
        show(askCode = true)
        compose.onNodeWithText("Sign in").assertIsNotEnabled()
        field("Verification code").performTextInput("123456")
        compose.onNodeWithText("Sign in").assertIsEnabled()
        shot("dsm-2-code")
    }

    @Test fun firstTime() {
        show(firstTime = DsmAnswer.FirstTime("T", "dario", signupEnabled = true))
        field("Hearth email").assertExists()
        shot("dsm-3-first-time")
        compose.onNodeWithText("No, I'm new").performClick()
        field("Your name").performTextInput("Kim")
        compose.onNodeWithText("Create account").assertIsEnabled()
    }
}
