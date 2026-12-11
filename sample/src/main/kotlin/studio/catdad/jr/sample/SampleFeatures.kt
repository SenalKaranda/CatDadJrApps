package studio.catdad.jr.sample

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import studio.catdad.jr.core.app.CatDadJrApp
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGroup
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.presetDefaults
import java.io.OutputStream
import java.util.WeakHashMap

/**
 * The proof app's features (WP-C03, WP-C08): every common flag, plus two of its own. `sample.stickers` needs
 * `common.sounds`, so it shows the cascade; `sample.start_again` is off for the youngest, so picking an age band at the
 * first run changes what the kid screen shows.
 */
internal object SampleFeatures {
    val Fun: FeatureGroup = FeatureGroup("sample.fun", R.string.sample_group_fun, order = 400)

    /** Stickers: a button and a double-tap on the canvas. Needs sounds (it plays a sound), so it shows the cascade. */
    val Stickers: FeatureKey = FeatureKey(
        id = "sample.stickers",
        title = R.string.sample_feature_stickers_title,
        description = R.string.sample_feature_stickers_description,
        group = Fun,
        defaults = presetDefaults(little = true, growing = true, bigKid = true),
        requires = setOf(CommonFeatures.Sounds),
    )

    /** "Start again": a button that takes all stickers away. Not for Little. */
    val StartAgain: FeatureKey = FeatureKey(
        id = "sample.start_again",
        title = R.string.sample_feature_start_again_title,
        description = R.string.sample_feature_start_again_description,
        group = Fun,
        defaults = presetDefaults(little = false, growing = true, bigKid = true),
    )

    val registry: FeatureRegistry = FeatureRegistry.build {
        CommonFeatures.all.forEach(::common)
        feature(Stickers)
        feature(StartAgain)
    }
}

/** The proof app's "creations": a number of stickers, kept in memory only (a fake; a real app keeps documents). */
internal class SampleCreations {
    val stickers: MutableStateFlow<Int> = MutableStateFlow(0)
}

/** What the proof app keeps per process besides the shell's composition root ([CatDadJrApp]). */
internal object SampleServices {
    private val creations = WeakHashMap<CatDadJrApp, SampleCreations>()

    /** The creations that belong to [app]: one per composition root, so one per process. */
    fun creations(app: CatDadJrApp): SampleCreations = synchronized(creations) { creations.getOrPut(app) { SampleCreations() } }
}

/** What the proof app shares: a small picture with nothing of the child in it. */
internal object SamplePicture {
    fun writePng(out: OutputStream) {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(0x4A, 0x7B, 0xD0))
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        } finally {
            bitmap.recycle()
        }
    }

    private const val SIZE = 64
}
