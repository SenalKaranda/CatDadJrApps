package studio.catdad.jr.core.canvas.memory

import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.Immutable
import studio.catdad.jr.core.canvas.document.CanvasOrientation
import studio.catdad.jr.core.canvas.document.CanvasSize

/** The two memory tiers of 01 §6.3. */
enum class MemoryTier {
    /** 4 GB of RAM or more, not a low-RAM device. */
    Normal,

    /** Less than 4 GB of RAM, or a low-RAM device (`ActivityManager.isLowRamDevice`). */
    Low,
}

/**
 * What [CanvasMemoryBudget.probe] reads from the device (01 §6.3): `ActivityManager.MemoryInfo.totalMem`,
 * `isLowRamDevice` and `memoryClass`. Tests build one directly.
 *
 * @property totalMemBytes the memory the kernel can use (`MemoryInfo.totalMem`); 0 or less when unknown.
 * @property memoryClassMb the app's Java heap limit in MB (`ActivityManager.memoryClass`); recorded, not used by the
 *   tier rule (tile pixels are native memory, not Java heap).
 */
@Immutable
data class DeviceMemory(
    val totalMemBytes: Long,
    val isLowRamDevice: Boolean,
    val memoryClassMb: Int,
) {
    companion object {
        /** What to assume when the device cannot be read: the low tier. */
        val Unknown: DeviceMemory = DeviceMemory(totalMemBytes = 0L, isLowRamDevice = true, memoryClassMb = 0)

        /** Reads the device through [ActivityManager]; [Unknown] when that fails. */
        fun read(context: Context): DeviceMemory {
            val manager = context.getSystemService(ActivityManager::class.java) ?: return Unknown
            return try {
                val info = ActivityManager.MemoryInfo()
                manager.getMemoryInfo(info)
                DeviceMemory(info.totalMem, manager.isLowRamDevice, manager.memoryClass)
            } catch (_: RuntimeException) {
                // A binder failure while the system server restarts: assume the smaller budget.
                Unknown
            }
        }
    }
}

/**
 * The canvas memory budget (01 §6.3, §6.11): the device's [tier] decides the document's long side, the user-layer cap
 * and the undo caps.
 *
 * | Tier | Long side | User layers | Undo in RAM | Undo spilled to disk |
 * |---|---|---|---|---|
 * | [MemoryTier.Normal] | 2048 | 5 | 64 MiB | 192 MiB |
 * | [MemoryTier.Low] | 1600 | 3 | 32 MiB | 96 MiB |
 *
 * Both tiers keep 50 undo steps (01 §6.7). The caps are enforced where they apply: a document larger than [longSide]
 * is refused ([studio.catdad.jr.core.canvas.document.CanvasDocument.create]), and the layer stack refuses a user layer
 * past [maxUserLayers]. The undo caps are WP-S04's to enforce.
 *
 * **The 4 GB line.** `totalMem` is the memory the kernel can use, less than the RAM a device is sold with (firmware and
 * GPU carve-outs): a "4 GB" phone reports about 3.6–3.9 GiB. So the normal tier starts at [NORMAL_TIER_MIN_TOTAL_MEM]
 * (3.5 GiB) of `totalMem`, which a 4 GB device reaches and a 3 GB one (about 2.7–2.9 GiB) does not. A device that
 * reports nothing usable gets the low tier.
 */
@Immutable
class CanvasMemoryBudget private constructor(val tier: MemoryTier) {

    /** The long side of a new document, in pixels. */
    val longSide: Int = if (tier == MemoryTier.Normal) NORMAL_LONG_SIDE else LOW_LONG_SIDE

    /** The most user layers a document may have. */
    val maxUserLayers: Int = if (tier == MemoryTier.Normal) 5 else 3

    /** Undo snapshots kept in memory before older ones spill to disk (WP-S04). */
    val undoRamCapBytes: Long = if (tier == MemoryTier.Normal) 64 * MIB else 32 * MIB

    /** Undo snapshots spilled to `cacheDir` before the oldest are evicted (WP-S04). */
    val undoDiskCapBytes: Long = if (tier == MemoryTier.Normal) 192 * MIB else 96 * MIB

    /** Undo steps kept (01 §6.7, D5), on both tiers. */
    val undoSteps: Int = UNDO_STEPS

    /** The size of a new document in [orientation]: 4:3 with [longSide] on the long side. */
    fun canvasSize(orientation: CanvasOrientation): CanvasSize = checkNotNull(CanvasSize.of(orientation, longSide))

    /** True when a document of [size] fits this budget (its long side is at most [longSide]). */
    fun allows(size: CanvasSize): Boolean = size.longSide <= longSide

    /** Free tiles worth keeping in a [studio.catdad.jr.core.canvas.tiles.TilePool]: one full layer (48, or 35 on Low). */
    val tilePoolCapacity: Int get() = canvasSize(CanvasOrientation.Landscape).tileCount

    override fun toString(): String = "CanvasMemoryBudget($tier)"

    companion object {
        /** `totalMem` from which a device is on the normal tier: 3.5 GiB (see the class documentation). */
        const val NORMAL_TIER_MIN_TOTAL_MEM: Long = 3_758_096_384L

        private const val MIB = 1024L * 1024L
        private const val NORMAL_LONG_SIDE = 2048
        private const val LOW_LONG_SIDE = 1600
        private const val UNDO_STEPS = 50

        /** The budget of the normal tier. */
        val Normal: CanvasMemoryBudget = CanvasMemoryBudget(MemoryTier.Normal)

        /** The budget of the low tier. */
        val Low: CanvasMemoryBudget = CanvasMemoryBudget(MemoryTier.Low)

        /** The budget of [tier]. */
        fun forTier(tier: MemoryTier): CanvasMemoryBudget = if (tier == MemoryTier.Normal) Normal else Low

        /** Reads the device and answers its budget (run at editor start, 01 §6.3). */
        fun probe(context: Context): CanvasMemoryBudget = probe(DeviceMemory.read(context))

        /** The budget for [device]: the tier rule of 01 §6.3, with the inputs injected. */
        fun probe(device: DeviceMemory): CanvasMemoryBudget = forTier(tierOf(device))

        /** Low when the device says it is a low-RAM device, or `totalMem` is under [NORMAL_TIER_MIN_TOTAL_MEM]. */
        fun tierOf(device: DeviceMemory): MemoryTier =
            if (device.isLowRamDevice || device.totalMemBytes < NORMAL_TIER_MIN_TOTAL_MEM) MemoryTier.Low else MemoryTier.Normal
    }
}
