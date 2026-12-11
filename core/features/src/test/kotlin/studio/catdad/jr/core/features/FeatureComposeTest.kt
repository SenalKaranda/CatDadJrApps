package studio.catdad.jr.core.features

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.features.TestFeatures.Base
import studio.catdad.jr.core.features.TestFeatures.Other
import studio.catdad.jr.core.features.TestFeatures.Top
import java.io.File

/** The Compose API: LocalFeatures, ProvideFeatures, FeatureGate, featureTag, and the live-update rule (§5.2 rule 6). */
@RunWith(RobolectricTestRunner::class)
class FeatureComposeTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val registry = TestFeatures.registry
    private val storeScope = CoroutineScope(SupervisorJob())

    @After
    fun closeStore() {
        storeScope.cancel()
    }

    private fun snapshot(preset: AgePreset): FeatureSnapshot = FeatureSettings.of(registry, preset).resolve(registry)

    @Test
    fun `FeatureGate composes nothing while the feature is off`() {
        var topComposed = false
        compose.setContent {
            ProvideFeatures(snapshot(AgePreset.BIG_KID)) { // other on; top off (its requirement middle is off)
                Column {
                    FeatureGate(Top) {
                        topComposed = true
                        Text("Top", Modifier.featureTag(Top))
                    }
                    FeatureGate(Other) { Text("Other", Modifier.featureTag(Other)) }
                }
            }
        }
        compose.onAllNodes(hasTestTag("feature:test.top"), useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithTag("feature:test.other", useUnmergedTree = true).assertCountEquals(1)
        assertFalse(topComposed)
    }

    @Test
    fun `rememberFeatureEnabled and featureTag`() {
        compose.setContent {
            ProvideFeatures(snapshot(AgePreset.GROWING)) {
                Column {
                    Text("top=${rememberFeatureEnabled(Top)}")
                    Text("other=${rememberFeatureEnabled(Other)}", Modifier.featureTag(Other))
                }
            }
        }
        compose.onNodeWithText("top=true").assertExists()
        compose.onNodeWithTag(Other.testTag).assertExists()
        compose.onNodeWithText("other=false").assertExists()
        assertEquals("feature:test.other", Other.testTag)
    }

    @Test
    fun `ProvideFeatures composes nothing until the flags are loaded`() {
        val flags = InMemoryFlags(registry, FeatureSettings.of(registry, AgePreset.GROWING), loaded = false)
        compose.setContent {
            ProvideFeatures(flags, whileLoading = { Text("loading") }) { Text("content") }
        }
        compose.onNodeWithText("loading").assertExists()
        compose.onAllNodesWithTag("content").assertCountEquals(0)
        compose.onAllNodes(androidx.compose.ui.test.hasText("content")).assertCountEquals(0)

        flags.appliedFlow.value = FeatureSettings.of(registry, AgePreset.GROWING).resolve(registry)
        compose.waitForIdle()
        compose.onNodeWithText("content").assertExists()
        compose.onAllNodes(androidx.compose.ui.test.hasText("loading")).assertCountEquals(0)
    }

    @Test
    fun `reading LocalFeatures outside ProvideFeatures fails loudly`() {
        val error = runCatching {
            compose.setContent { Text(LocalFeatures.current.preset.name) }
            compose.waitForIdle()
        }.exceptionOrNull()
        val messages = generateSequence(error) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue("$error", messages.any { "LocalFeatures was read outside ProvideFeatures" in it })
    }

    /**
     * The live-update rule with the real store: a parent edit is persisted at once but the gated button only
     * appears (and later disappears) when applyPendingChanges() runs, without recreating anything.
     */
    @Test
    fun `the gated button appears and disappears on applyPendingChanges, not before`() {
        val file = File(folder.root, "datastore/features.pb")
        val store = FeatureFlagsStore.create(registry, storeScope, Dispatchers.IO) { file }
        runBlocking {
            store.applyPreset(AgePreset.LITTLE) // other off
            store.applyPendingChanges()
        }
        var recreated = 0
        compose.setContent {
            ProvideFeatures(store) {
                androidx.compose.runtime.LaunchedEffect(Unit) { recreated++ }
                FeatureGate(Other) {
                    Button(onClick = {}, modifier = Modifier.featureTag(Other)) { Text("Other") }
                }
            }
        }
        compose.waitUntil(5_000) { store.applied.value.isLoaded }
        compose.waitForIdle()
        compose.onAllNodesWithTag(Other.testTag, useUnmergedTree = true).assertCountEquals(0)

        runBlocking { store.set(Other, true) }
        assertTrue(file.readText().contains("\"test.other\":true")) // persisted at once
        compose.waitForIdle()
        compose.onAllNodesWithTag(Other.testTag, useUnmergedTree = true).assertCountEquals(0) // not applied yet

        runBlocking { store.applyPendingChanges() }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(Other.testTag).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(Other.testTag).assertExists()

        runBlocking { store.set(Other, false) }
        compose.waitForIdle()
        compose.onNodeWithTag(Other.testTag).assertExists() // still the applied value

        runBlocking { store.applyPendingChanges() }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(Other.testTag).fetchSemanticsNodes().isEmpty() }
        assertEquals("the root was never recreated", 1, recreated)
        assertFalse(runBlocking { store.applied.first() }[Other])
    }

    @Test
    fun `the gate follows the cascade`() {
        val flags = InMemoryFlags(registry, FeatureSettings.of(registry, AgePreset.GROWING))
        compose.setContent {
            ProvideFeatures(flags) {
                FeatureGate(Top) { Text("Top", Modifier.featureTag(Top)) }
            }
        }
        compose.onNodeWithTag(Top.testTag).assertExists()
        runBlocking {
            flags.set(Base, false) // top needs middle, which needs base
            flags.applyPendingChanges()
        }
        compose.waitForIdle()
        compose.onAllNodesWithTag(Top.testTag, useUnmergedTree = true).assertCountEquals(0)
    }
}
