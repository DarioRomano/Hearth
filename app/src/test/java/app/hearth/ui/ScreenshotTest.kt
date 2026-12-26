package app.hearth.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import app.hearth.HearthApp
import app.hearth.ui.theme.HearthTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the real app against a running Hearth server filled with demo data
 * and saves a screenshot of each main screen to app/build/screenshots.
 * Skipped unless HEARTH_TEST_URL is set (see ServerIntegrationTest).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = RobolectricDeviceQualifiers.Pixel7)
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val url = System.getenv("HEARTH_TEST_URL").orEmpty()

    private fun waitFor(text: String, substring: Boolean = false) = compose.waitUntil(15_000) {
        compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun shot(name: String) {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    private fun tab(label: String) = compose.onNode(hasText(label) and isSelectable()).performClick()

    private fun back() = compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun mainScreens() {
        assumeTrue("HEARTH_TEST_URL not set", url.isNotBlank())
        val app = RuntimeEnvironment.getApplication() as HearthApp
        compose.setContent { HearthTheme { HearthRoot(app) } }
        waitFor("Sign in")
        shot("01-sign-in")

        runBlocking { app.container.auth.signIn(url, "alex@example.com", "password123") }
        waitFor("Weekly shop")
        shot("02-lists")
        compose.onNode(hasText("Weekly shop")).performClick()
        waitFor("To buy")
        shot("03-shopping-list")
        back()

        tab("Recipes")
        waitFor("Banana pancakes")
        shot("04-recipes")
        compose.onNode(hasTestTag("recipe-list")).performScrollToNode(hasText("Spaghetti aglio e olio"))
        compose.onNode(hasText("Spaghetti aglio e olio")).performClick()
        waitFor("Method")
        shot("05-recipe")
        back()

        tab("Lists")
        waitFor("Weekly shop")
        compose.onNode(hasText("Ran out") and !isSelectable()).performClick()
        waitFor("toilet paper")
        shot("06-ran-out")
        back()

        compose.onNode(hasText("Spending")).performClick()
        waitFor("Got more expensive")
        shot("06-spending")
        back()

        tab("Meal plan")
        waitFor("days planned", substring = true)
        shot("06-plan")
        compose.onNode(hasTestTag("plan")).performScrollToNode(hasText("Tuesday"))
        waitFor("Spaghetti carbonara")
        shot("06-plan-days")

        tab("Calendar")
        waitFor("Coming up")
        waitFor("Bins out", substring = true)
        shot("07-calendar")

        tab("Home")
        waitFor("Household")
        shot("07-home")
        compose.onNode(hasText("Notes") and !isSelectable()).performClick()
        waitFor("Meal plan")
        shot("07-notes")

        tab("Home")
        compose.onNode(hasText("Haku & Milo") and !isSelectable()).performClick()
        waitFor("paw points to spend", substring = true)
        shot("08-cats")
        compose.onNode(hasTestTag("cats")).performScrollToNode(hasText("Ball of yarn"))
        waitFor("Ball of yarn")
        shot("08-cats-shop")
        compose.onNode(hasTestTag("cats")).performScrollToIndex(0)
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Household")).performClick()
        waitFor("Lou")
        shot("09-household")
        back()

        // The other themes.
        for (theme in listOf("ledger", "strawberry")) {
            runBlocking { app.container.auth.setLook(app.container.auth.user.value!!.id, theme = theme) }
            tab("Lists")
            waitFor("Weekly shop")
            shot("10-$theme-lists")
            tab("Home")
            compose.onNode(hasText("Haku & Milo") and !isSelectable()).performClick()
            waitFor("paw points to spend", substring = true)
            shot("11-$theme-cats")
        }
        runBlocking { app.container.auth.setLook(app.container.auth.user.value!!.id, theme = "fridge") }
    }
    /** The week's shopping, checked and put on a list. Needs dinners from the book still to come this week. */
    @Test
    fun shopForTheWeek() {
        assumeTrue("HEARTH_TEST_URL not set", url.isNotBlank())
        val app = RuntimeEnvironment.getApplication() as HearthApp
        compose.setContent { HearthTheme { HearthRoot(app) } }
        waitFor("Sign in")
        runBlocking { app.container.auth.signIn(url, "alex@example.com", "password123") }
        waitFor("Weekly shop")
        tab("Meal plan")
        waitFor("days planned", substring = true)
        compose.onNode(hasTestTag("plan")).performScrollToNode(hasText("Shop for the week"))
        compose.onNode(hasText("Shop for the week")).performClick()
        waitFor("Who's eating")
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/12-week-shop.png")
        compose.onNode(hasTestTag("week-shop")).performScrollToNode(hasText("You have this at home"))
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/12-week-shop-home.png")
        compose.onNode(hasText("Add ", substring = true) and hasText("things", substring = true)).performClick()
        waitFor("The week's shopping is on", substring = true)
    }
}
