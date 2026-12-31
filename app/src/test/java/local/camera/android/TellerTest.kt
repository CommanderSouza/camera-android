package local.camera.android

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import local.camera.core.Page
import local.camera.core.Paint
import local.camera.scan.Scans
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TellerTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(context, ComponentActivity::class.java))
        }
    }).around(compose)

    private val teller = Teller(CoroutineScope(Dispatchers.Main))
    private var gone = 0
    private var undone = 0

    /** What was started runs first, and then the clock. */
    private fun pass(time: Long) {
        shadowOf(Looper.getMainLooper()).idle()
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(time)
        shadowOf(Looper.getMainLooper()).idle()
        Snapshot.sendApplyNotifications()
        // It fades
        compose.mainClock.advanceTimeBy(500)
    }

    private fun remove() {
        compose.mainClock.autoAdvance = false
        compose.setContent { SnackbarHost(teller.snack) }
        compose.runOnUiThread { teller.say("Page removed", "pages", "Undo", { gone++ }) { undone++ } }
        pass(1000)
        compose.onNodeWithText("Undo").assertExists()
    }

    @Test
    fun aNoteWithAButtonGoesByItself() {
        remove()
        pass(7000)
        compose.onNodeWithText("Undo").assertExists()
        pass(5000)
        compose.onNodeWithText("Page removed").assertDoesNotExist()
        assertEquals(1 to 0, gone to undone)
    }

    @Test
    fun itGoesWithThePlaceItIsAbout() {
        remove()
        compose.runOnUiThread { teller.at("pages") }
        pass(1000)
        compose.onNodeWithText("Undo").assertExists()
        compose.runOnUiThread { teller.at("translate") }
        pass(1000)
        compose.onNodeWithText("Page removed").assertDoesNotExist()
        assertEquals(1 to 0, gone to undone)
    }

    @Test
    fun itsButtonWorksOnce() {
        remove()
        compose.onNodeWithText("Undo").performSemanticsAction(SemanticsActions.OnClick)
        pass(1000)
        compose.onNodeWithText("Page removed").assertDoesNotExist()
        assertEquals(0 to 1, gone to undone)
    }

    @Test
    fun theNextNoteTakesItsPlace() {
        remove()
        compose.runOnUiThread { teller.say("Saved", "pages") }
        pass(1000)
        compose.onNodeWithText("Page removed").assertDoesNotExist()
        compose.onNodeWithText("Saved").assertExists()
        assertEquals(1 to 0, gone to undone)
    }

    /** The files of a removed page stay as long as it can be brought back, and no longer. */
    @Test
    fun aRemovedPageLeavesNothing() {
        val folder = File(context.filesDir, "scan").apply { mkdirs() }
        val pages = listOf("a", "b").map { Page(it, Scans.WHOLE, 0, Paint.Color, gray = false, found = true) }
        fun files() = folder.list().orEmpty().filter { it != "pages.txt" }.sorted()
        for (page in pages) for (name in listOf("photo.jpg", "${page.look}.jpg")) File(folder, "${page.id}.$name").writeText("x")
        File(folder, "pages.txt").writeText(pages.joinToString("\n") { it.line })
        val scans = Scans.of(context)
        assertEquals(pages, scans.pages.value)
        scans.remove(pages[0])
        assertEquals(4, files().size)
        scans.back(pages[0], 0)
        // Too late, as it is there again
        scans.forget(pages[0])
        Thread.sleep(300)
        assertEquals(4, files().size)
        assertEquals(pages, scans.pages.value)
        scans.remove(pages[0])
        scans.forget(pages[0])
        wait { files().size == 2 }
        assertEquals(listOf("b", "b"), files().map { it.substringBefore('.') })
        scans.clear()
        wait { files().isEmpty() && File(folder, "pages.txt").readText().isEmpty() }
    }

    private fun wait(until: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!until()) {
            check(System.currentTimeMillis() < end) { "Never came" }
            Thread.sleep(20)
        }
    }
}
