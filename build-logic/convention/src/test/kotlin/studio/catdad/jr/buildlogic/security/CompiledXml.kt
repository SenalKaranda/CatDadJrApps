package studio.catdad.jr.buildlogic.security

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A hand encoder for Android's compiled ("binary") XML, for tests that need a file aapt2 would never write: the
 * raw string and the typed value of every attribute are given separately (WP-C07 re-review). It also writes the
 * smallest resource table and APK that point at such a file.
 */
internal object CompiledXml {

    const val ANDROID = SecurityPolicy.ANDROID_NS

    // TypedValue.TYPE_* of android-37.1 (javap -constants android.util.TypedValue).
    const val TYPE_NULL = 0x00
    const val TYPE_REFERENCE = 0x01
    const val TYPE_STRING = 0x03
    const val TYPE_INT_DEC = 0x10
    const val TYPE_INT_HEX = 0x11
    const val TYPE_INT_BOOLEAN = 0x12

    /**
     * One attribute as the file stores it. [raw] is the raw string (null: none). [type] is the type of the typed
     * value: for [TYPE_STRING] it is the string [typed] (null: no string), for every other type the number [data].
     */
    class Attr(val namespace: String?, val name: String, val resourceId: Int?, val raw: String?, val type: Int, val typed: String?, val data: Int)

    class Element(val name: String, val attributes: List<Attr> = emptyList(), val children: List<Element> = emptyList(), val namespace: String? = null)

    /** A string attribute. aapt2 writes the string as both readings; [raw] makes it another one, or none. */
    fun string(name: String, value: String?, id: Int? = null, ns: String? = ANDROID, raw: String? = value): Attr =
        Attr(ns, name, id, raw, TYPE_STRING, value, 0)

    /** An attribute of another type. aapt2 writes no raw string for it; [raw] adds one. */
    fun typed(name: String, type: Int, data: Int, id: Int? = null, ns: String? = ANDROID, raw: String? = null): Attr =
        Attr(ns, name, id, raw, type, null, data)

    fun element(name: String, vararg attributes: Attr, children: List<Element> = emptyList()): Element =
        Element(name, attributes.toList(), children)

    /** A text XML tree as aapt2 compiles a file without known attributes: every value a string; [change] may forge one. */
    fun fromText(node: XmlNode, change: (XmlNode, XmlAttr) -> Attr? = { _, _ -> null }): Element = Element(
        node.name,
        node.attributes.map { change(node, it) ?: string(it.name, it.value, ns = it.namespace) },
        node.children.map { fromText(it, change) },
        node.namespace,
    )

    private class Chunks {
        private val out = ByteArrayOutputStream()
        fun u8(v: Int) = apply { out.write(v and 0xff) }
        fun u16(v: Int) = apply { u8(v); u8(v ushr 8) }
        fun u32(v: Int) = apply { u16(v); u16(v ushr 16) }
        fun bytes(b: ByteArray) = apply { out.write(b) }
        fun size() = out.size()
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun chunk(type: Int, headerSize: Int, header: ByteArray, body: ByteArray): ByteArray =
        Chunks().u16(type).u16(headerSize).u32(8 + header.size + body.size).bytes(header).bytes(body).toByteArray()

    /** A UTF-16 string pool. */
    private fun pool(strings: List<String>): ByteArray {
        val data = Chunks()
        val offsets = Chunks()
        for (s in strings) {
            offsets.u32(data.size())
            data.u16(s.length)
            s.forEach { data.u16(it.code) }
            data.u16(0)
        }
        while (data.size() % 4 != 0) data.u8(0)
        val header = Chunks().u32(strings.size).u32(0).u32(0).u32(28 + strings.size * 4).u32(0).toByteArray()
        return chunk(0x0001, 28, header, offsets.bytes(data.toByteArray()).toByteArray())
    }

    private fun walk(node: Element): List<Element> = listOf(node) + node.children.flatMap(::walk)

    /**
     * The file. As in aapt2's output, the names of attributes with a resource id come first in the string pool (the
     * resource map is indexed like the pool); every other string follows, each once.
     */
    fun encode(root: Element): ByteArray {
        val all = walk(root)
        val mapped = all.flatMap { it.attributes }.filter { it.resourceId != null }.map { it.name to it.resourceId!! }.distinct()
        val plain = ArrayList<String>()
        fun idx(s: String?): Int = if (s == null) -1 else mapped.size + (plain.indexOf(s).takeIf { it >= 0 } ?: plain.size.also { plain += s })
        fun nameIdx(a: Attr): Int = if (a.resourceId != null) mapped.indexOf(a.name to a.resourceId) else idx(a.name)
        val namespaces = all.flatMap { n -> listOf(n.namespace) + n.attributes.map { it.namespace } }.filterNotNull().distinct()
        val body = Chunks()
        fun namespaceChunk(type: Int, index: Int, uri: String) =
            chunk(type, 16, Chunks().u32(1).u32(-1).u32(idx("ns$index")).u32(idx(uri)).toByteArray(), ByteArray(0))
        namespaces.forEachIndexed { i, ns -> body.bytes(namespaceChunk(0x0100, i, ns)) }
        fun write(node: Element) {
            val ext = Chunks().u32(idx(node.namespace)).u32(idx(node.name)).u16(20).u16(20).u16(node.attributes.size).u16(0).u16(0).u16(0)
            for (a in node.attributes) {
                val data = if (a.type == TYPE_STRING) idx(a.typed) else a.data
                ext.u32(idx(a.namespace)).u32(nameIdx(a)).u32(idx(a.raw)).u16(8).u8(0).u8(a.type).u32(data)
            }
            body.bytes(chunk(0x0102, 16, Chunks().u32(1).u32(-1).toByteArray(), ext.toByteArray()))
            node.children.forEach(::write)
            body.bytes(chunk(0x0103, 16, Chunks().u32(1).u32(-1).toByteArray(), Chunks().u32(idx(node.namespace)).u32(idx(node.name)).toByteArray()))
        }
        write(root)
        namespaces.forEachIndexed { i, ns -> body.bytes(namespaceChunk(0x0101, i, ns)) }
        val map = Chunks().apply { mapped.forEach { u32(it.second) } }.toByteArray()
        val content = pool(mapped.map { it.first } + plain) + chunk(0x0180, 8, ByteArray(0), map) + body.toByteArray()
        return chunk(0x0003, 8, ByteArray(0), content)
    }

    /** A resource table with package 0x7f, type 1 = `xml`, entry 0 (`@0x7f010000`) = the file [path]. */
    fun resourceTable(path: String): ByteArray {
        val global = pool(listOf(path))
        val typeStrings = pool(listOf("xml"))
        val keyStrings = pool(listOf("rules"))
        val config = Chunks().u32(64).bytes(ByteArray(60)).toByteArray()
        val header = Chunks().u8(1).u8(0).u16(0).u32(1).u32(84 + 4).bytes(config).toByteArray()
        val entries = Chunks().u32(0) // offset of entry 0
            .u16(8).u16(0).u32(0) // ResTable_entry
            .u16(8).u8(0).u8(TYPE_STRING).u32(0) // Res_value: string 0 of the global pool
        val type = chunk(0x0201, 84, header, entries.toByteArray())
        val packageHeader = Chunks().u32(0x7f).bytes(ByteArray(256)).u32(288).u32(0).u32(288 + typeStrings.size).u32(0).u32(0).toByteArray()
        val pkg = chunk(0x0200, 288, packageHeader, typeStrings + keyStrings + type)
        val tableBody = global + pkg
        return Chunks().u16(0x0002).u16(12).u32(12 + tableBody.size).u32(1).bytes(tableBody).toByteArray()
    }

    /** A zip named `app.apk` in [dir] with [entries]. */
    fun apk(dir: File, entries: Map<String, ByteArray>): File = File(dir, "app.apk").apply {
        ZipOutputStream(outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}
