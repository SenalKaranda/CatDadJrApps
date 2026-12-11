package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import studio.catdad.jr.buildlogic.security.Fixtures.rules
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Where code may sit in the final APK / AAB (owner decision (d), WP-C01 fix pass 3; 00-shared-platform §4). */
class PackageContentsTest {

    private val dex = byteArrayOf(0x64, 0x65, 0x78, 0x0a, 0x30, 0x33, 0x39, 0x00) + ByteArray(32)
    private val libs = PackageContents.DEFAULT_NATIVE_LIBRARIES.toSet()

    /** A minimal ELF with one LOAD segment aligned to [align]. */
    private fun elf(align: Long = 16384, is64: Boolean = true): ByteArray {
        val header = if (is64) 64 else 52
        val phent = if (is64) 56 else 32
        val buffer = ByteBuffer.allocate(header + phent).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(byteArrayOf(0x7f, 0x45, 0x4c, 0x46, if (is64) 2 else 1, 1, 1))
        if (is64) {
            buffer.putLong(32, header.toLong()).putShort(54, phent.toShort()).putShort(56, 1)
            buffer.putInt(header, 1).putLong(header + 48, align)
        } else {
            buffer.putInt(28, header).putShort(42, phent.toShort()).putShort(44, 1)
            buffer.putInt(header, 1).putInt(header + 28, align.toInt())
        }
        return buffer.array()
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun apk(dir: File, extra: Map<String, ByteArray>, name: String = "app.apk"): File = File(dir, name).apply {
        writeBytes(zip(mapOf("classes.dex" to dex, "classes2.dex" to dex, "lib/arm64-v8a/libink.so" to elf(), "lib/armeabi-v7a/libink.so" to elf(is64 = false)) + extra))
    }

    private fun apkRules(dir: File, extra: Map<String, ByteArray>) = PackageContents.auditApk("app.apk", apk(dir, extra), libs)

    @Test
    fun `a clean APK passes`(@TempDir dir: File) {
        val result = apkRules(dir, emptyMap())
        assertEquals(emptyList<String>(), result.rules())
        assertTrue(result.facts.single().startsWith("code: 2 DEX file(s) in DEX slots, 2 native"))
    }

    @Test
    fun `DEX outside the root slots fails, by name or by content`(@TempDir dir: File) {
        for (planted in listOf("assets/payload.dex", "assets/payload.bin", "res/raw/x.png", "classes1.dex", "classes0.dex", "classes02.dex", "lib/arm64-v8a/classes.dex", "META-INF/x.dex")) {
            val result = apkRules(dir, mapOf(planted to dex))
            assertEquals(listOf("package.dex-location"), result.rules(), planted)
            assertTrue(planted in result.violations.single().what)
        }
        for ((planted, bytes) in listOf("assets/a.vdex" to ByteArray(8), "assets/blob" to "vdex027\u0000".toByteArray(), "assets/c" to "cdex001\u0000".toByteArray())) {
            assertEquals(listOf("package.dex-location"), apkRules(dir, mapOf(planted to bytes)).rules(), planted)
        }
        // The platform stops at the first gap: classes9.dex after classes2.dex is not loaded by it, only by someone else.
        val gap = apkRules(dir, mapOf("classes9.dex" to dex))
        assertEquals(listOf("package.dex-location"), gap.rules())
        assertTrue("without a gap: [classes.dex, classes2.dex, classes9.dex]" in gap.violations.single().what, gap.violations.single().what)
        // A DEX slot that holds something else is refused too.
        assertEquals(listOf("package.dex-location"), apkRules(dir, mapOf("classes3.dex" to elf())).rules())
    }

    @Test
    fun `DEX or native code inside an archive inside the package fails`(@TempDir dir: File) {
        val jar = zip(mapOf("classes.dex" to dex))
        val result = apkRules(dir, mapOf("res/raw/plugin.jar" to jar))
        assertEquals(listOf("package.nested-code"), result.rules())
        assertTrue("res/raw/plugin.jar is an archive that holds DEX or ART code (classes.dex)" in result.violations.single().what)
        val deep = zip(mapOf("inner.zip" to zip(mapOf("lib/arm64-v8a/libx.so" to elf()))))
        assertEquals(listOf("package.nested-code"), apkRules(dir, mapOf("assets/data.bin" to deep)).rules())
        assertEquals(emptyList<String>(), apkRules(dir, mapOf("assets/fonts.zip" to zip(mapOf("a.ttf" to ByteArray(4))))).rules())
    }

    @Test
    fun `native libraries must be listed, ELF, 16 KB aligned and under lib slash abi`(@TempDir dir: File) {
        assertEquals(listOf("package.native-library"), apkRules(dir, mapOf("lib/arm64-v8a/libevil.so" to elf())).rules())
        assertEquals(listOf("package.native-library"), apkRules(dir, mapOf("lib/x86_64/libsqliteJni.so" to ByteArray(64))).rules())
        assertEquals(listOf("package.native-alignment"), apkRules(dir, mapOf("lib/x86/libandroidx.graphics.path.so" to elf(4096, is64 = false))).rules())
        for (planted in listOf("assets/libink.so", "assets/blob.bin", "lib/libink.so", "lib/mips/libink.so", "root/lib/arm64-v8a/libink.so")) {
            assertEquals(listOf("package.native-location"), apkRules(dir, mapOf(planted to elf())).rules(), planted)
        }
        assertEquals(listOf("package.native-location"), apkRules(dir, mapOf("lib/arm64-v8a/wrap.sh" to "#!/system/bin/sh".toByteArray())).rules())
        // The list is per module: a module that adds a library may ship it.
        val custom = PackageContents.auditApk("app.apk", apk(dir, mapOf("lib/arm64-v8a/libfoo.so" to elf())), libs + "libfoo.so")
        assertEquals(emptyList<String>(), custom.rules())
        assertNull(PackageContents.elfProblem(elf()))
        assertEquals("truncated ELF header", PackageContents.elfProblem(ByteArray(10)))
    }

    @Test
    fun `AAB modules - dex slots, root, lib and asset packs`(@TempDir dir: File) {
        fun audit(extra: Map<String, ByteArray>): List<String> {
            val aab = File(dir, "app.aab").apply {
                writeBytes(zip(mapOf("base/dex/classes.dex" to dex, "base/lib/arm64-v8a/libsqliteJni.so" to elf(), "feature/dex/classes.dex" to dex) + extra))
            }
            return PackageContents.auditBundle("app.aab", aab, libs, codeModules = setOf("base", "feature")).rules()
        }
        assertEquals(emptyList<String>(), audit(emptyMap()))
        assertEquals(listOf("package.dex-location"), audit(mapOf("base/root/classes9.dex" to dex)))
        assertEquals(listOf("package.dex-location"), audit(mapOf("base/dex/classes1.dex" to dex)))
        assertEquals(listOf("package.dex-location"), audit(mapOf("base/assets/x.dex" to dex)))
        assertEquals(listOf("package.dex-location"), audit(mapOf("pack/dex/classes.dex" to dex)), "asset packs hold no code")
        assertEquals(listOf("package.native-location"), audit(mapOf("pack/lib/arm64-v8a/libink.so" to elf())))
        assertEquals(listOf("package.native-location"), audit(mapOf("base/root/lib/arm64-v8a/libink.so" to elf())))
        assertEquals(listOf("package.native-library"), audit(mapOf("base/lib/arm64-v8a/libevil.so" to elf())))
        assertEquals(listOf("package.nested-code"), audit(mapOf("base/root/x.jar" to zip(mapOf("classes.dex" to dex)))))
    }

    @Test
    fun `F4 the DEX in the package must be exactly the DEX that D8 or R8 wrote`(@TempDir dir: File) {
        val written = File(dir, "dex/minifyReleaseWithR8").apply { mkdirs() }
        File(written, "classes.dex").writeBytes(dex)
        val other = dex.copyOf().also { it[20] = 7 }
        val app = File(dir, "a.apk").apply { writeBytes(zip(mapOf("classes.dex" to dex))) }
        val planted = File(dir, "b.apk").apply { writeBytes(zip(mapOf("classes.dex" to dex, "classes2.dex" to other))) }
        val writtenDex = PackageContents.writtenDex(listOf(File(dir, "dex")))
        assertEquals(emptyList<String>(), PackageContents.compareDex("a.apk", PackageContents.packagedDex(app), writtenDex).rules())
        val mismatch = PackageContents.compareDex("b.apk", PackageContents.packagedDex(planted), writtenDex)
        assertEquals(listOf("package.dex-mismatch"), mismatch.rules())
        assertTrue("holds 2 DEX file(s), but D8 / R8 wrote 1; 1 of them were not written by D8 / R8" in mismatch.violations.single().what)
        // Same count, different bytes: a swapped DEX fails too.
        val swapped = File(dir, "c.apk").apply { writeBytes(zip(mapOf("classes.dex" to other))) }
        assertEquals(listOf("package.dex-mismatch"), PackageContents.compareDex("c.apk", PackageContents.packagedDex(swapped), writtenDex).rules())
        val aab = File(dir, "x.aab").apply { writeBytes(zip(mapOf("base/dex/classes.dex" to dex, "base/root/x" to ByteArray(1)))) }
        assertEquals(writtenDex, PackageContents.packagedDex(aab, "base"))
    }

    @Test
    fun `F4 DEX or native code among the merged Java resources fails`(@TempDir dir: File) {
        fun audit(entries: Map<String, ByteArray>): List<String> {
            val jar = File(dir, "base.jar").apply { writeBytes(zip(entries)) }
            return PackageContents.auditJavaResources("merged Java resources", listOf(jar)).rules()
        }
        assertEquals(emptyList<String>(), audit(mapOf("META-INF/x.kotlin_module" to ByteArray(4), "kotlin/a.kotlin_builtins" to ByteArray(4))))
        assertEquals(listOf("package.java-resource-code"), audit(mapOf("classes2.dex" to dex)))
        assertEquals(listOf("package.java-resource-code"), audit(mapOf("data/blob.bin" to dex)))
        assertEquals(listOf("package.java-resource-code"), audit(mapOf("libjava.so" to elf())))
        assertEquals(listOf("package.java-resource-code"), audit(mapOf("x/plugin.zip" to zip(mapOf("classes.dex" to dex)))))
        val resources = File(dir, "res-dir/sub").apply { mkdirs() }
        File(resources, "code.bin").writeBytes(elf())
        assertEquals(listOf("package.java-resource-code"), PackageContents.auditJavaResources("dir", listOf(File(dir, "res-dir"))).rules())
    }

    @Test
    fun `an unreadable package fails closed`(@TempDir dir: File) {
        val garbage = File(dir, "x.apk").apply { writeBytes(ByteArray(100) { 1 }) }
        assertEquals(listOf("package.unreadable"), PackageContents.auditApk("x.apk", garbage, libs).rules())
    }
}
