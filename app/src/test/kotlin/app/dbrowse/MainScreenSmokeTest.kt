package app.dbrowse

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowWebView

/** Headless launch test: the real activity, real Compose UI, fake PackageManager contents. */
@RunWith(RobolectricTestRunner::class)
// Tall screen so every LazyColumn item is composed and visible.
@Config(sdk = [35], qualifiers = "w411dp-h3000dp-xxhdpi")
class MainScreenSmokeTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        ShadowWebView.setCurrentWebViewPackage(null)
    }

    @After fun tearDown() {
        scenario?.close()
    }

    private fun addBrowser(pkg: String, label: String, system: Boolean) {
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            nonLocalizedLabel = label
            flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
        }
        val shadow = shadowOf(app.packageManager)
        shadow.installPackage(PackageInfo().apply {
            packageName = pkg
            versionName = "1.2.3"
            applicationInfo = appInfo
        })
        val resolve = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg
                name = "$pkg.Main"
                applicationInfo = appInfo
            }
            nonLocalizedLabel = label
        }
        for (scheme in listOf("https", "http")) {
            shadow.addResolveInfoForIntent(
                Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE),
                resolve,
            )
        }
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        // The browser scan runs on a background dispatcher; wait for it to finish.
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Looking for browsers…").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun listsBrowsersAndExplainsShizukuIsMissing() {
        addBrowser("app.vanadium.browser", "Vanadium", system = true)
        addBrowser("org.example.userbrowser", "User Browser", system = false)
        launch()

        compose.onNodeWithText("Vanadium").assertExists()
        compose.onNodeWithText("User Browser").assertExists()
        compose.onNodeWithText("Get Shizuku").assertExists()
        // System browsers cannot be removed without Shizuku, but the adb fallback is offered.
        compose.onNodeWithText("Copy adb command").assertExists()
    }

    @Test fun systemBrowserRemoveButtonIsDisabledWithoutShizuku() {
        addBrowser("app.vanadium.browser", "Vanadium", system = true)
        launch()
        compose.onNodeWithText("Remove").assertIsNotEnabled()
    }

    @Test fun userBrowserRemovalAsksForConfirmationThenUsesSystemDialog() {
        addBrowser("org.example.userbrowser", "User Browser", system = false)
        addBrowser("org.example.other", "Other Browser", system = false)
        launch()

        compose.onNodeWithText("User Browser").assertExists()
        // Two Remove buttons exist; the first row is "Other Browser" (sorted by label).
        compose.onAllNodesWithText("Remove")[1].performClick()
        compose.onNodeWithText("Remove User Browser?").assertExists()
        compose.onNodeWithText("Android will ask you to confirm uninstalling this app.").assertExists()

        // Confirm button in the dialog (last "Remove" node).
        val removeNodes = compose.onAllNodesWithText("Remove")
        removeNodes[removeNodes.fetchSemanticsNodes().size - 1].performClick()
        compose.waitForIdle()

        scenario!!.onActivity { activity ->
            val started = shadowOf(activity).nextStartedActivity
            assertNotNull(started)
            assertEquals(Intent.ACTION_DELETE, started.action)
            assertEquals("package:org.example.userbrowser", started.data.toString())
        }
    }

    @Test fun lastBrowserRequiresExplicitAcknowledgement() {
        addBrowser("org.example.only", "Only Browser", system = false)
        launch()

        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("I understand I will have no browser").assertExists()
        // Dialog confirm is disabled until the box is ticked.
        val nodes = compose.onAllNodesWithText("Remove")
        val confirm = nodes[nodes.fetchSemanticsNodes().size - 1]
        confirm.assertIsNotEnabled()
        compose.onNodeWithText("I understand I will have no browser").performClick()
        confirm.assertIsEnabled()
    }

    @Test fun webViewProviderIsShownAsProtectedAndNotRemovable() {
        addBrowser("com.example.webviewbrowser", "WebView Browser", system = true)
        ShadowWebView.setCurrentWebViewPackage(PackageInfo().apply { packageName = "com.example.webviewbrowser" })
        launch()

        compose.onNodeWithText("Protected").assertExists()
        compose.onNodeWithText("Remove").assertDoesNotExist()
    }

    @Test fun privacyDialogOpens() {
        launch()
        compose.onNodeWithText("Privacy").performClick()
        compose.onNodeWithText("Privacy and security").assertExists()
    }

    @Test fun removedTabShowsEmptyState() {
        launch()
        compose.onNodeWithText("Removed").performClick()
        compose.onNodeWithText("Nothing to restore", substring = true).assertExists()
    }
}
