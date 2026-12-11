package studio.catdad.jr.core.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.features.TestFeatures.Alpha
import studio.catdad.jr.core.features.TestFeatures.Base
import studio.catdad.jr.core.features.TestFeatures.Beta
import studio.catdad.jr.core.features.TestFeatures.Middle
import studio.catdad.jr.core.features.TestFeatures.Other
import studio.catdad.jr.core.features.TestFeatures.Top
import studio.catdad.jr.core.features.TestFeatures.key

/** Registry validation (00-shared-platform §5.1, §5.4): every rule throws, with a message that names the problem. */
class FeatureRegistryTest {

    private fun invalid(block: FeatureRegistry.Builder.() -> Unit): String {
        val error = assertThrows(IllegalArgumentException::class.java) { FeatureRegistry.build(block) }
        val message = error.message.orEmpty()
        assertTrue(message, message.startsWith("FeatureRegistry is invalid (00-shared-platform §5.1, §5.4):"))
        return message
    }

    private fun assertContains(message: String, expected: String) {
        assertTrue("expected \"$expected\" in:\n$message", expected in message)
    }

    @Test
    fun `a valid registry keeps registration order and finds keys by id`() {
        val registry = TestFeatures.registry
        assertEquals(listOf("test.base", "test.middle", "test.top", "test.other"), registry.keys.map { it.id })
        assertSame(Middle, registry.find("test.middle"))
        assertNull(registry.find("test.missing"))
        assertTrue(Top in registry)
        assertFalse(key("test.missing") in registry)
        assertEquals(listOf(Base, Middle), registry.keysIn(Alpha))
        assertEquals(listOf(Top, Other), registry.keysIn(Beta))
    }

    @Test
    fun `group order is ascending order then id, whatever the registration order`() {
        val late = FeatureGroup("test.zz", R.string.features_group_words, order = 5)
        val tieB = FeatureGroup("test.tie_b", R.string.features_group_words, order = 50)
        val tieA = FeatureGroup("test.tie_a", R.string.features_group_words, order = 50)
        val first = FeatureRegistry.build {
            feature(key("test.one", tieB))
            feature(key("test.two", tieA))
            feature(key("test.three", late))
        }
        val second = FeatureRegistry.build {
            feature(key("test.three", late))
            feature(key("test.two", tieA))
            feature(key("test.one", tieB))
        }
        val expected = listOf("test.zz", "test.tie_a", "test.tie_b")
        assertEquals(expected, first.groups.map { it.id })
        assertEquals(expected, second.groups.map { it.id })
    }

    @Test
    fun `common groups come before app groups with a higher order`() {
        val fun_ = FeatureGroup("sample.fun", R.string.features_group_words, order = 400)
        val registry = FeatureRegistry.build {
            feature(key("sample.stickers", fun_, requires = setOf(CommonFeatures.Sounds)))
            CommonFeatures.all.forEach(::common)
        }
        assertEquals(
            listOf("common.words", "common.creations", "common.look_and_sound", "sample.fun"),
            registry.groups.map { it.id },
        )
    }

    @Test
    fun `requirements and dependents, direct and transitive`() {
        val registry = TestFeatures.registry
        assertEquals(listOf(Middle), registry.requirementsOf(Top))
        assertEquals(listOf(Base, Middle), registry.allRequirementsOf(Top))
        assertEquals(emptyList<FeatureKey>(), registry.allRequirementsOf(Base))
        assertEquals(listOf(Middle), registry.dependentsOf(Base))
        assertEquals(listOf(Middle, Top), registry.allDependentsOf(Base))
        assertEquals(emptyList<FeatureKey>(), registry.allDependentsOf(Other))
    }

    @Test
    fun `requirements are evaluated before the keys that need them, whatever the registration order`() {
        val registry = FeatureRegistry.build {
            feature(Top)
            feature(Middle)
            feature(Base)
        }
        val order = registry.evaluationOrder.map { it.id }
        assertEquals(listOf("test.base", "test.middle", "test.top"), order)
    }

    @Test
    fun `questions about a key that is not registered throw`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            TestFeatures.registry.requirementsOf(key("test.missing"))
        }
        assertContains(error.message.orEmpty(), "\"test.missing\" is not registered")
    }

    @Test
    fun `duplicate ids are refused`() {
        val message = invalid {
            feature(Base)
            feature(key("test.base", Beta))
        }
        assertContains(message, "duplicate id \"test.base\" (registered 2 times)")
    }

    @Test
    fun `the same common flag twice is refused`() {
        val message = invalid {
            common(CommonFeatures.Sounds)
            common(CommonFeatures.Sounds, little = false, growing = false, bigKid = false)
        }
        assertContains(message, "duplicate id \"common.sounds\"")
    }

    @Test
    fun `ids must match the pattern`() {
        val bad = listOf("sounds", "Sounds.on", "a..b", "a.", ".a", "1a.b", "a.B", "a-b.c", "a.b c", "a._b", "")
        for (id in bad) {
            val message = invalid { feature(key(id)) }
            assertContains(message, "\"$id\": an id is lower-case dot-separated segments")
        }
        // Valid shapes.
        FeatureRegistry.build {
            feature(key("a.b"))
            feature(key("sketch.layers"))
            feature(key("a1.b_2.c3"))
        }
    }

    @Test
    fun `ids are at most 64 characters`() {
        val ok = "a." + "b".repeat(FeatureIds.MAX_LENGTH - 2)
        FeatureRegistry.build { feature(key(ok)) }
        val tooLong = ok + "c"
        assertContains(invalid { feature(key(tooLong)) }, "an id has at most 64 characters")
    }

    @Test
    fun `every named preset needs a default`() {
        val message = invalid {
            feature(key("test.partial", defaults = mapOf(AgePreset.LITTLE to true)))
        }
        assertContains(message, "\"test.partial\" has no default for GROWING, BIG_KID")
    }

    @Test
    fun `CUSTOM never has a default`() {
        val message = invalid {
            feature(key("test.custom", defaults = presetDefaults(true, true, true) + (AgePreset.CUSTOM to true)))
        }
        assertContains(message, "\"test.custom\" has a default for CUSTOM; CUSTOM has no defaults")
    }

    @Test
    fun `every requirement must be registered`() {
        val message = invalid { feature(Middle) }
        assertContains(message, "\"test.middle\" requires \"test.base\", which is not registered")
    }

    @Test
    fun `requirements are matched by id, so an overridden common flag satisfies the canonical key`() {
        val registry = FeatureRegistry.build {
            common(CommonFeatures.Sounds, little = false, growing = true, bigKid = true)
            common(CommonFeatures.SpokenLabels)
        }
        assertEquals(listOf("common.sounds"), registry.requirementsOf(CommonFeatures.SpokenLabels).map { it.id })
        assertEquals(false, registry.defaultOf(CommonFeatures.Sounds, AgePreset.LITTLE))
    }

    @Test
    fun `requirement cycles are refused`() {
        // Identity is the id, so a cycle can be built from stand-ins.
        val a = key("test.a", requires = setOf(key("test.b")))
        val b = key("test.b", requires = setOf(key("test.c")))
        val c = key("test.c", requires = setOf(a))
        val message = invalid {
            feature(a)
            feature(b)
            feature(c)
        }
        assertContains(message, "requirement cycle: test.a -> test.b -> test.c -> test.a")
    }

    @Test
    fun `a key that requires itself is a cycle`() {
        val self = key("test.self", requires = setOf(key("test.self")))
        assertContains(invalid { feature(self) }, "requirement cycle: test.self -> test.self")
    }

    @Test
    fun `the common namespace is reserved`() {
        assertContains(
            invalid { feature(key("common.mine")) },
            "\"common.mine\": the common. namespace is reserved for CommonFeatures",
        )
        assertContains(
            invalid { feature(CommonFeatures.Sounds) },
            "\"common.sounds\": the common. namespace is reserved for CommonFeatures",
        )
        assertContains(
            invalid { common(key("test.not_common")) },
            "\"test.not_common\" is not a common flag",
        )
    }

    @Test
    fun `a common flag is used as defined`() {
        val changed = CommonFeatures.Labels.copy(group = Alpha)
        assertContains(invalid { common(changed) }, "\"common.labels\" differs from its definition in CommonFeatures")
        val otherDefaults = CommonFeatures.Labels.copy(defaults = presetDefaults(true, true, true))
        assertContains(invalid { common(otherDefaults) }, "\"common.labels\" differs")
        // Only through the overriding form may the defaults change.
        val registry = FeatureRegistry.build { common(CommonFeatures.Labels, little = true, growing = true, bigKid = true) }
        assertEquals(presetDefaults(true, true, true), registry.keys.single().defaults)
    }

    @Test
    fun `groups are validated`() {
        val badId = FeatureGroup("Fun", R.string.features_group_words, order = 1)
        assertContains(invalid { feature(key("test.a", badId)) }, "group \"Fun\": a group id follows the same rules")

        val one = FeatureGroup("test.g", R.string.features_group_words, order = 1)
        val two = FeatureGroup("test.g", R.string.features_group_words, order = 2)
        val message = invalid {
            feature(key("test.a", one))
            feature(key("test.b", two))
        }
        assertContains(message, "group \"test.g\" is defined differently by different keys")

        val fakeCommon = FeatureGroup("common.fake", R.string.features_group_words, order = 1)
        assertContains(
            invalid { feature(key("test.a", fakeCommon)) },
            "group \"common.fake\": the common. namespace is reserved for CommonFeatureGroups",
        )

        val untitled = FeatureGroup("test.untitled", 0, order = 1)
        assertContains(invalid { feature(key("test.a", untitled)) }, "group \"test.untitled\" has no title string resource")
    }

    @Test
    fun `title and description are required`() {
        val message = invalid { feature(key("test.a").copy(title = 0, description = 0)) }
        assertContains(message, "\"test.a\" has no title string resource")
        assertContains(message, "\"test.a\" has no description string resource")
    }

    @Test
    fun `at most MAX_KEYS keys`() {
        FeatureRegistry.build { repeat(FeatureRegistry.MAX_KEYS) { feature(key("test.k$it")) } }
        val message = invalid { repeat(FeatureRegistry.MAX_KEYS + 1) { feature(key("test.k$it")) } }
        assertContains(message, "257 keys registered; at most 256 are allowed")
    }

    @Test
    fun `every problem is listed in one message`() {
        val message = invalid {
            feature(key("Bad"))
            feature(Middle)
            feature(key("test.partial", defaults = emptyMap()))
        }
        assertContains(message, "\"Bad\": an id is lower-case")
        assertContains(message, "\"test.middle\" requires \"test.base\"")
        assertContains(message, "\"test.partial\" has no default for LITTLE, GROWING, BIG_KID")
        assertEquals(4, message.lines().size) // header + three problems
    }

    @Test
    fun `keys are equal by id`() {
        val copy = CommonFeatures.Sounds.copy(defaults = presetDefaults(false, false, false))
        assertEquals(CommonFeatures.Sounds, copy)
        assertEquals(CommonFeatures.Sounds.hashCode(), copy.hashCode())
        assertEquals("feature:common.sounds", copy.testTag)
    }
}
