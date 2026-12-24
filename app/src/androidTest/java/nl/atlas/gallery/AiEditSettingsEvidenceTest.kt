package nl.atlas.gallery

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import nl.atlas.gallery.featureaiedit.settings.AiEditSettingsScreen
import nl.atlas.gallery.featureaiedit.settings.KeyCheck
import nl.atlas.gallery.featureaiedit.settings.KeyCheckOutcome
import nl.atlas.gallery.featureaiedit.settings.KeyCheckRule
import nl.atlas.gallery.featureaiedit.settings.KeyStatus
import nl.atlas.gallery.featureaiedit.settings.LocalKeyCheck
import nl.atlas.gallery.featureaiedit.settings.LocalProviderRegistry
import nl.atlas.gallery.featureaiedit.settings.ProviderAuthType
import nl.atlas.gallery.featureaiedit.settings.ProviderCredentialVault
import nl.atlas.gallery.featureaiedit.settings.ProviderKind
import nl.atlas.gallery.featureaiedit.settings.ProviderProfile
import nl.atlas.gallery.featureaiedit.settings.ProviderRegistry
import nl.atlas.gallery.featureaiedit.settings.ProviderRuntime
import nl.atlas.gallery.featureaiedit.settings.ProviderSettingsStore
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasSystemBarIcons
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * AIE-19 (#430) brief rev 2 states, light and dark, at 1080x2340: the real Settings row and
 * AI Edit sub-screens, on isolated synthetic preferences and an isolated vault directory.
 * The key check is a fake: no test reaches a network service, and every key is synthetic.
 * "add-main" shows what this build offers (Custom only until #192/#429 merge); the other
 * shots use a registry with every preset so the hosted flow is visible.
 */
@RunWith(AndroidJUnit4::class)
class AiEditSettingsEvidenceTest {
    private val compose = createComposeRule()
    // A deterministic IME is installed before Compose starts: cold LatinIME startup must not
    // race with the fake key check or the screenshots of the Save button above the keyboard.
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private class FakeKeyCheck : KeyCheck {
        val queued = ArrayDeque<KeyCheckOutcome>()
        @Volatile var gate: CountDownLatch? = null
        val calls = AtomicInteger()
        val falNoCheckCalls = AtomicInteger()
        val returned = AtomicInteger()
        // #1472: what the last check received, compared in memory only (never printed).
        @Volatile var lastSecret: String? = null
        @Volatile var lastRule: KeyCheckRule? = null
        override fun check(profile: ProviderProfile, secret: String?, rule: KeyCheckRule?): KeyCheckOutcome {
            if (rule == null) {
                if (profile.kind == ProviderKind.FAL) falNoCheckCalls.incrementAndGet()
                return KeyCheckOutcome.NO_CHECK
            }
            calls.incrementAndGet()
            lastSecret = secret
            lastRule = rule
            gate?.await(30, TimeUnit.SECONDS)
            return (synchronized(queued) { queued.removeFirstOrNull() } ?: KeyCheckOutcome.WORKS)
                .also { returned.incrementAndGet() }
        }
    }

    private val everyKind = ProviderRegistry(ProviderKind.entries.associateWith {
        ProviderRuntime.AtlasJobRunner
    })

    @Test fun lightTheme() = journey(dark = false)
    @Test fun darkTheme() = journey(dark = true)
    @Test fun changeKeyLight() = changeKeyJourney(dark = false)
    @Test fun changeKeyDark() = changeKeyJourney(dark = true)

    /**
     * #1472 Change key (brief rev 1, design PASS on the issue): replace a saved key in place.
     * Synthetic keys only; each assertion compares vault contents in memory, never prints them.
     */
    private fun changeKeyJourney(dark: Boolean) {
        val t = if (dark) "dark" else "light"
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "aie1472-preview-" + UUID.randomUUID()
        val vaultDir = File(app.cacheDir, "aie1472-vault-" + UUID.randomUUID())
        val synthetic: Context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences(prefsName, mode)
            override fun getNoBackupFilesDir(): File = vaultDir.also { it.mkdirs() }
        }
        val store = ProviderSettingsStore(synthetic)
        val vault = ProviderCredentialVault(synthetic)
        val fake = FakeKeyCheck()
        val gemini = ProviderProfile("gemini-1", "Google Gemini",
            ProviderRegistry.GEMINI_PRESET.baseUrl!!, ProviderAuthType.CUSTOM_HEADER,
            "x-goog-api-key", ProviderKind.GEMINI, "gemini-3-pro-image", KeyStatus.WORKS)
        val fal = ProviderProfile("fal-1", "fal.ai", ProviderRegistry.FAL_PRESET.baseUrl!!,
            ProviderAuthType.KEY_SCHEME, "Authorization", ProviderKind.FAL, null, KeyStatus.NO_CHECK)
        val open = ProviderProfile("open-1", "Open server", "https://open.example/v1/",
            ProviderAuthType.NONE, keyStatus = KeyStatus.WORKS)
        try {
            store.save(fal); store.save(gemini); store.save(open)
            store.setDefault(fal.id)
            vault.put(gemini.id, "synthetic-old-gemini-key")
            vault.put(fal.id, "synthetic-old-fal-key")
            synthetic.getSharedPreferences("x", Context.MODE_PRIVATE).edit().putString("profiles",
                org.json.JSONArray(synthetic.getSharedPreferences("x", Context.MODE_PRIVATE)
                    .getString("profiles", "[]")).put(org.json.JSONObject()
                    .put("id", "later-1").put("name", "Later service")
                    .put("baseUrl", "https://later.example/").put("authType", "BEARER")
                    .put("kind", "SOME_LATER_KIND")).toString()).commit()
            fun profile(id: String) = store.profiles().single { it.id == id }
            fun assertGeminiOld() {
                assertEquals("synthetic-old-gemini-key", vault.get(gemini.id))
                assertEquals(gemini, profile(gemini.id))
            }
            fun assertOthersUnchanged() {
                assertEquals(listOf(fal.id, gemini.id, open.id), store.profiles().map { it.id })
                assertEquals(fal.id, store.defaultProviderId())
                assertEquals(open, profile(open.id))
                assertEquals(1, store.unavailableProfiles().size)
            }
            compose.setContent {
                CompositionLocalProvider(LocalContext provides synthetic,
                    LocalProviderRegistry provides everyKind, LocalKeyCheck provides fake) {
                    AtlasSystemBarIcons(dark)
                    AtlasGalleryTheme(dark = dark) {
                        Surface(Modifier.fillMaxSize(), color = DeepBg,
                            contentColor = MaterialTheme.colorScheme.onBackground) {
                            AiEditSettingsScreen(onClose = {}, store = store, vault = vault)
                        }
                    }
                }
            }

            // Saved service: Change key sits under "Key saved ••••".
            waitFor("aie-service-row-" + gemini.id).performClick()
            waitFor("aie-change-key").assertIsDisplayed()
            shot("aie-1472-service-$t")

            // Blank secure field, service named above it; nothing is read back from the vault.
            compose.onNodeWithTag("aie-change-key").performClick()
            waitFor("aie-change-key-form")
            compose.onNodeWithTag("atlas-header-title").assertTextContains("Change key")
            compose.onNodeWithTag("aie-change-key-service").assertTextContains("Google Gemini")
            compose.onNode(hasContentDescription("Key for Google Gemini"), useUnmergedTree = true)
                .assertExists()
            compose.onNodeWithText("synthetic-old-gemini-key").assertDoesNotExist()
            shot("aie-1472-change-key-form-$t")

            // Keyboard open: Save stays above it.
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-new-gemini-key", KeyboardAfter.Shown)
            assertSaveAboveKeyboard(t)
            shot("aie-1472-change-key-ime-$t")

            // Invalid (inner space): refused locally, never checked, nothing written.
            val before = fake.calls.get()
            compose.onNodeWithTag("aie-key-field").performTextClearance()
            compose.typeText(hasTestTag("aie-key-field"), "synthetic bad-key")
            compose.tap(hasTestTag("aie-save"))
            compose.awaitThat("invalid key message", 10_000) {
                compose.exists(hasText("This key was not accepted"), useUnmergedTree = true)
            }
            assertEquals(before, fake.calls.get())
            assertGeminiOld()

            // Rejected by the (fake) check: the candidate and the preset's own rule were checked;
            // the old key and its "works" status stay.
            synchronized(fake.queued) { fake.queued.addLast(KeyCheckOutcome.REJECTED) }
            compose.onNodeWithTag("aie-key-field").performTextClearance()
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-rejected-key")
            compose.tap(hasTestTag("aie-save"))
            compose.awaitThat("rejected check", 10_000) { fake.calls.get() == before + 1 }
            compose.awaitThat("rejected key message", 10_000) {
                compose.exists(hasText("This key was not accepted"), useUnmergedTree = true)
            }
            assertTrue(fake.lastSecret == "synthetic-rejected-key")
            assertEquals(ProviderRegistry.GEMINI_PRESET.keyCheck, fake.lastRule)
            assertGeminiOld()
            shot("aie-1472-change-key-rejected-$t")

            // Cancel (Back) before Save: same service, old key and status.
            compose.onNodeWithTag("aie-back").performClick()
            waitFor("aie-key-saved")
            compose.onNodeWithTag("atlas-header-title").assertTextContains("Google Gemini")
            compose.onNodeWithText("Key works").assertExists()
            assertGeminiOld()
            assertOthersUnchanged()
            shot("aie-1472-change-key-cancelled-$t")

            // Checking: Save shows progress and is disabled (a second tap does nothing).
            compose.onNodeWithTag("aie-change-key").performClick()
            waitFor("aie-change-key-form")
            val gate = CountDownLatch(1)
            fake.gate = gate
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-new-gemini-key")
            compose.tap(hasTestTag("aie-save"))
            waitFor("aie-checking")
            compose.onNodeWithTag("aie-save").assertIsNotEnabled()
            shot("aie-1472-change-key-checking-$t")
            val during = fake.calls.get()
            gate.countDown()
            fake.gate = null
            waitFor("aie-key-saved")
            compose.onNodeWithText("Key works").assertExists()
            assertEquals(during, fake.calls.get())
            assertTrue(vault.get(gemini.id) == "synthetic-new-gemini-key")
            assertEquals(gemini, profile(gemini.id)) // id, name, auth, model, status WORKS
            assertOthersUnchanged()

            // Back during the check cancels it: nothing is written, the current key stays.
            val held = CountDownLatch(1)
            fake.gate = held
            compose.onNodeWithTag("aie-change-key").performClick()
            waitFor("aie-change-key-form")
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-abandoned-key")
            compose.tap(hasTestTag("aie-save"))
            waitFor("aie-checking")
            compose.onNodeWithTag("aie-back").performClick()
            waitFor("aie-key-saved")
            held.countDown()
            fake.gate = null
            compose.awaitThat("abandoned check returned", 10_000) {
                fake.returned.get() == fake.calls.get()
            }
            compose.waitForIdle()
            assertTrue(vault.get(gemini.id) == "synthetic-new-gemini-key")
            assertEquals(gemini, profile(gemini.id))
            compose.onNodeWithTag("aie-key-saved").assertExists()

            // Back during the commit waits for it: the page stays until the write ends, so no
            // other page can change or remove the service mid-replacement.
            val reached = CountDownLatch(1)
            val release = CountDownLatch(1)
            val commits = AtomicInteger()
            store.commitEditor = { editor ->
                if (commits.getAndIncrement() == 1) { // the final status write
                    reached.countDown()
                    release.await(30, TimeUnit.SECONDS)
                }
                editor.commit()
            }
            compose.onNodeWithTag("aie-change-key").performClick()
            waitFor("aie-change-key-form")
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-commit-key")
            compose.tap(hasTestTag("aie-save"))
            // Pump Compose while waiting: the check result resumes on the test-driven main clock.
            compose.awaitThat("final status commit reached", 10_000) { reached.count == 0L }
            compose.onNodeWithTag("aie-back").performClick()
            compose.onNodeWithTag("aie-change-key-form").assertExists()
            compose.onNodeWithTag("aie-change-key").assertDoesNotExist()
            release.countDown()
            waitFor("aie-key-saved")
            compose.onNodeWithText("Key works").assertExists()
            assertTrue(vault.get(gemini.id) == "synthetic-commit-key")
            assertEquals(gemini, profile(gemini.id))
            assertOthersUnchanged()

            // The final status write fails after reaching the in-memory map (as the platform's
            // commit() can): the page says so, and leaving and reopening shows "Not checked yet",
            // never the unsaved "Key works".
            val writes = AtomicInteger()
            store.commitEditor = { editor ->
                if (writes.getAndIncrement() == 1) { editor.apply(); false } else editor.commit()
            }
            compose.onNodeWithTag("aie-change-key").performClick()
            waitFor("aie-change-key-form")
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-unsaved-status-key")
            compose.tap(hasTestTag("aie-save"))
            waitFor("aie-key-saved")
            compose.onNodeWithText("Key changed, but its check result couldn't be saved. Not checked yet.")
                .assertExists()
            assertTrue(vault.get(gemini.id) == "synthetic-unsaved-status-key")
            assertEquals(gemini.copy(keyStatus = KeyStatus.UNCHECKED), profile(gemini.id))
            compose.onNodeWithTag("aie-back").performClick()
            waitFor("aie-service-row-" + gemini.id)
            compose.onNodeWithTag("aie-service-row-" + gemini.id)
                .assertTextContains("Not checked yet", substring = true)
            compose.onNodeWithTag("aie-service-row-" + gemini.id).performClick()
            waitFor("aie-key-saved")
            compose.onNodeWithText("Not checked yet", substring = true).assertExists()
            compose.onNodeWithText("Key works").assertDoesNotExist()
            store.commitEditor = { it.commit() }

            // Offline at Save: the new key is kept, "Not checked yet", never the old "works".
            synchronized(fake.queued) { fake.queued.addLast(KeyCheckOutcome.NO_CONNECTION) }
            compose.onNodeWithTag("aie-change-key").performClick()
            waitFor("aie-change-key-form")
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-offline-key")
            compose.tap(hasTestTag("aie-save"))
            waitFor("aie-key-saved")
            compose.onNodeWithText("Couldn't check. No connection.").assertExists()
            assertTrue(vault.get(gemini.id) == "synthetic-offline-key")
            assertEquals(gemini.copy(keyStatus = KeyStatus.UNCHECKED), profile(gemini.id))
            shot("aie-1472-change-key-offline-$t")
            compose.onNodeWithTag("aie-back").performClick()
            waitFor("aie-services")
            compose.onNodeWithText("Not checked yet").assertExists()

            // fal has no key check: replaced and "Saved. Checked on your first edit.".
            val falCalls = fake.calls.get()
            compose.onNodeWithTag("aie-service-row-" + fal.id).performClick()
            waitFor("aie-change-key").performClick()
            waitFor("aie-change-key-form")
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-new-fal-key")
            compose.tap(hasTestTag("aie-save"))
            waitFor("aie-key-saved")
            compose.onNodeWithText("Saved. Checked on your first edit.").assertExists()
            compose.onNodeWithText("Default service").performScrollTo().assertExists()
            assertEquals(falCalls, fake.calls.get())
            assertTrue(vault.get(fal.id) == "synthetic-new-fal-key")
            assertEquals(fal, profile(fal.id))
            assertOthersUnchanged()
            shot("aie-1472-change-key-fal-$t")

            // No key, or a kind this build cannot use: no Change key.
            compose.onNodeWithTag("aie-back").performClick()
            waitFor("aie-service-row-" + open.id).performClick()
            waitFor("aie-key-saved")
            compose.onNodeWithText("No key needed").assertExists()
            compose.onNodeWithTag("aie-change-key").assertDoesNotExist()
            compose.onNodeWithTag("aie-back").performClick()
            waitFor("aie-unavailable-later-1").performScrollTo().performClick()
            waitFor("aie-remove")
            compose.onNodeWithTag("aie-change-key").assertDoesNotExist()
        } finally {
            app.deleteSharedPreferences(prefsName)
            vaultDir.deleteRecursively()
        }
    }

    private fun journey(dark: Boolean) {
        val t = if (dark) "dark" else "light"
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "aie19-preview-" + UUID.randomUUID()
        val vaultDir = File(app.cacheDir, "aie19-vault-" + UUID.randomUUID())
        val synthetic: Context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences(prefsName, mode)
            override fun getNoBackupFilesDir(): File = vaultDir.also { it.mkdirs() }
        }
        val store = ProviderSettingsStore(synthetic)
        val vault = ProviderCredentialVault(synthetic)
        val fake = FakeKeyCheck()
        var registry by mutableStateOf(ProviderRegistry.DEFAULT)
        try {
            compose.setContent {
                CompositionLocalProvider(LocalContext provides synthetic,
                    LocalProviderRegistry provides registry, LocalKeyCheck provides fake) {
                    AtlasSystemBarIcons(dark)
                    AtlasGalleryTheme(dark = dark) {
                        Surface(Modifier.fillMaxSize(), color = DeepBg,
                            contentColor = MaterialTheme.colorScheme.onBackground) {
                            AtlasSettingsScreen(
                                scanPhase = null, onPauseScan = null, onResumeScan = null,
                                visualIndexOn = null, showPhotoDetails = false, versionName = "synthetic",
                                onVisualIndex = {}, onPeopleNumbers = {}, onPhotoDetails = {},
                                onImportV4 = {}, onLinkV4 = {}, onDiagnostics = {}
                            )
                        }
                    }
                }
            }
            val row = compose.onNodeWithTag("atlas-settings-ai-edit-open").performScrollTo()
            row.assertTextContains("Not set up")
            shot("aie-19-settings-row-$t")

            // 1a: empty, first use. No consent dialog pops up; the mock row is gone.
            row.performClick()
            waitFor("aie-services-empty")
            compose.onNodeWithText("Synthetic mock").assertDoesNotExist()
            compose.onNodeWithTag("aie-keep-location").assertIsOff()
            shot("aie-19-empty-$t")

            // 2: what this build offers, then every preset in fixed order.
            compose.onNodeWithTag("aie-add-service").performClick()
            waitFor("aie-preset-ATLAS_PROTOCOL")
            // #431: this build runs both hosted services, so main offers them too.
            compose.onNodeWithTag("aie-preset-GEMINI").assertExists()
            compose.onNodeWithTag("aie-preset-FAL").assertExists()
            shot("aie-19-add-main-$t")
            registry = everyKind
            waitFor("aie-preset-GEMINI")
            shot("aie-19-add-$t")

            // 3: key screen with the keyboard open; Save must sit above the keyboard.
            compose.onNodeWithTag("aie-preset-GEMINI").performClick()
            waitFor("aie-key-field")
            compose.onNode(hasContentDescription("Key for Google Gemini"), useUnmergedTree = true)
                .assertExists()
            compose.onNodeWithTag("aie-privacy-line")
                .assertTextContains("your instruction", substring = true)
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-wrong-key", KeyboardAfter.Shown)
            assertSaveAboveKeyboard(t)
            shot("aie-19-key-ime-$t")

            // Rejected: message under the field, field keeps its content, nothing saved.
            synchronized(fake.queued) { fake.queued.addLast(KeyCheckOutcome.REJECTED) }
            compose.tap(hasTestTag("aie-save"))
            compose.awaitThat("rejected key message", 10_000) {
                compose.exists(hasText("This key was not accepted"), useUnmergedTree = true)
            }
            assertTrue(store.profiles().isEmpty())
            shot("aie-19-key-rejected-$t")

            // Checking: spinner on Save while the (fake) check runs; then "Key works".
            val gate = CountDownLatch(1)
            fake.gate = gate
            compose.onNodeWithTag("aie-key-field").performTextClearance()
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-gemini-key")
            compose.tap(hasTestTag("aie-save"))
            waitFor("aie-checking")
            shot("aie-19-checking-$t")
            gate.countDown()
            fake.gate = null
            waitFor("aie-services")
            val gemini = store.profiles().single()
            assertEquals(ProviderKind.GEMINI, gemini.kind)
            assertEquals("synthetic-gemini-key", vault.get(gemini.id))
            assertEquals(gemini.id, store.defaultProviderId())

            // fal has no documented check: saved as "Checked on your first edit".
            // A service stored by a later build shows disabled, with Remove only.
            synthetic.getSharedPreferences("x", Context.MODE_PRIVATE).edit().putString("profiles",
                org.json.JSONArray(synthetic.getSharedPreferences("x", Context.MODE_PRIVATE)
                    .getString("profiles", "[]")).put(org.json.JSONObject()
                    .put("id", "later-1").put("name", "Later service")
                    .put("baseUrl", "https://later.example/").put("authType", "BEARER")
                    .put("kind", "SOME_LATER_KIND")).toString()).commit()
            compose.onNodeWithTag("aie-add-service").performScrollTo().performClick()
            compose.onNodeWithTag("aie-preset-FAL").performClick()
            // The fixed IME still opens on real time. Do not tap a moving/clipped Save
            // while the dialog resizes; require the named keyboard state and whole bounds.
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-fal-key", KeyboardAfter.Shown)
            compose.assertAboveKeyboard(hasTestTag("aie-save"))
            try {
                compose.tap(hasTestTag("aie-save")) {
                    compose.exists(hasTestTag("aie-services"), useUnmergedTree = true)
                }
            } catch (failure: AssertionError) {
                // Only synthetic milestones, not field or vault contents. A call without
                // storage distinguishes delivery from a later persistence/navigation failure.
                val falStored = store.profiles().any { it.kind == ProviderKind.FAL }
                throw AssertionError("fal Save: fake no-check calls=${fake.falNoCheckCalls.get()}, " +
                    "profile stored=$falStored; ${failure.message}", failure)
            }
            assertEquals(1, fake.falNoCheckCalls.get())
            val falProfile = store.profiles().single { it.kind == ProviderKind.FAL }
            assertEquals("synthetic-fal-key", vault.get(falProfile.id))
            assertEquals(gemini.id, store.defaultProviderId())
            waitFor("aie-unavailable-later-1")
            compose.onNodeWithText("Saved. Checked on your first edit.").assertExists()
            compose.onNodeWithText("Key works").assertExists()
            compose.onNodeWithTag("aie-default-badge", useUnmergedTree = true).assertExists()
            shot("aie-19-services-$t")

            // Saved but unverified: no connection at Save keeps the key, "Not checked yet".
            synchronized(fake.queued) { fake.queued.addLast(KeyCheckOutcome.NO_CONNECTION) }
            compose.onNodeWithTag("aie-add-service").performScrollTo().performClick()
            compose.onNodeWithTag("aie-preset-ATLAS_PROTOCOL").performClick()
            compose.typeText(hasTestTag("aie-custom-name"), "Home server")
            compose.typeText(hasTestTag("aie-custom-url"), "https://editor.example/v1/")
            compose.typeText(hasTestTag("aie-key-field"), "synthetic-home-key")
            compose.tap(hasTestTag("aie-save")) // pinned under the form, not in the scroll
            waitFor("aie-key-saved")
            compose.onNodeWithText("Couldn't check. No connection.").assertExists()
            compose.onNodeWithText("Key saved ••••").assertExists()
            compose.onNodeWithText("synthetic-home-key").assertDoesNotExist()
            shot("aie-19-unverified-$t")
            compose.onNodeWithTag("aie-back").performClick()
            waitFor("aie-services")
            compose.onNodeWithText("Not checked yet").assertExists()

            // Remove the default: confirm, key deleted, the next service becomes default.
            compose.onNodeWithTag("aie-service-row-" + gemini.id).performClick()
            compose.onNodeWithTag("aie-remove").performScrollTo().performClick()
            waitFor("aie-remove-confirm")
            shot("aie-19-remove-confirm-$t")
            compose.onNodeWithTag("aie-remove-confirm").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("Google Gemini removed. fal.ai is now the default."))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertNull(vault.get(gemini.id))
            assertEquals("fal.ai", store.defaultProvider()?.name)
            shot("aie-19-remove-default-$t")

            // Many services: the list scrolls, default first, Add service last.
            for (n in 1..7) store.save(ProviderProfile("many-$n", "Server $n",
                "https://server$n.example/v1/", ProviderAuthType.NONE))
            compose.onNodeWithTag("aie-back").performClick()
            row.performScrollTo().assertTextContains("fal.ai").performClick()
            waitFor("aie-service-row-many-7")
            compose.onNodeWithTag("aie-add-service").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("atlas-header-title").assertIsDisplayed()
            shot("aie-19-many-$t")
        } finally {
            app.deleteSharedPreferences(prefsName)
            vaultDir.deleteRecursively()
        }
    }

    private fun waitFor(tag: String): SemanticsNodeInteraction {
        compose.awaitThat("UI node $tag", 10_000) {
            compose.exists(hasTestTag(tag), useUnmergedTree = true)
        }
        return compose.onNodeWithTag(tag)
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        saveUiEvidence("$name.png")
    }

    /**
     * Report, don't fail, when the CI image has no soft keyboard. When one is shown, Save
     * must be fully above it (wireframe 3: Save stays visible and tappable while typing).
     */
    private fun assertSaveAboveKeyboard(theme: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        var ime: Rect? = null
        val shown = runCatching {
            compose.waitUntil(5_000) {
                ime = automation.windows.firstOrNull {
                    it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                }?.let { window -> Rect().also { window.getBoundsInScreen(it) } }
                ime?.let { it.height() > 0 } == true
            }
        }.isSuccess
        compose.waitForIdle()
        val save = compose.onNodeWithTag("aie-save").assertIsDisplayed()
            .fetchSemanticsNode().boundsInWindow
        Log.i("ATLAS_EVIDENCE", "aie-19 key screen ime visible=$shown ime=$ime " +
            "saveBottomPx=${save.bottom} theme=$theme")
        if (shown) assertTrue("Save (bottom ${save.bottom}) is under the keyboard (top ${ime!!.top})",
            save.bottom <= ime!!.top)
    }
}
