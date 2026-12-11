package studio.catdad.jr.core.features

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/**
 * Edits and applies take effect in call order (WP-C03 review M2), on the real multi-threaded IO dispatcher: a
 * switch flipped just before the parent leaves is in the applied snapshot, and two edits of one feature never
 * swap. Each round issues interleaved set / applyPreset / applyPendingChanges calls without waiting for any of
 * them, and compares the store with the same calls applied one by one to [FeatureSettings].
 */
@RunWith(RobolectricTestRunner::class)
class FeatureFlagsStoreOrderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val registry = TestFeatures.registry

    @Test
    fun `interleaved edits and applies on a multi-threaded dispatcher take effect in call order`() = runBlocking {
        repeat(ROUNDS) { round ->
            val job = SupervisorJob()
            val file = File(folder.root, "round$round/datastore/features.pb")
            val store = FeatureFlagsStore.create(registry, CoroutineScope(job), Dispatchers.IO) { file }
            try {
                store.applied.first { it.isLoaded }
                val random = Random(round)
                var expected = FeatureSettings.Default
                var expectedApplied = expected.resolve(registry)
                val calls = ArrayList<Job>(CALLS)
                repeat(CALLS) {
                    // UNDISPATCHED: each call starts here, in this order, as a click handler would start it.
                    when (random.nextInt(5)) {
                        0, 1, 2 -> {
                            val key = registry.keys.random(random)
                            val enabled = random.nextBoolean()
                            expected = expected.withFeature(registry, key, enabled)
                            calls += launch(start = CoroutineStart.UNDISPATCHED) { store.set(key, enabled) }
                        }
                        3 -> {
                            expectedApplied = expected.resolve(registry)
                            calls += launch(start = CoroutineStart.UNDISPATCHED) { store.applyPendingChanges() }
                        }
                        else -> {
                            val preset = AgePreset.named.random(random)
                            expected = expected.withPreset(registry, preset)
                            calls += launch(start = CoroutineStart.UNDISPATCHED) { store.applyPreset(preset) }
                        }
                    }
                }
                calls.joinAll()
                assertEquals("round $round: the parent's state", expected.resolve(registry), store.state.value)
                assertEquals("round $round: the applied (kid-facing) snapshot", expectedApplied, store.applied.value)
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    private companion object {
        const val ROUNDS = 20
        const val CALLS = 120
    }
}
