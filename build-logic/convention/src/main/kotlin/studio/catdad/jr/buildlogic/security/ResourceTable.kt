package studio.catdad.jr.buildlogic.security

import studio.catdad.jr.buildlogic.security.BinaryXml.fail
import studio.catdad.jr.buildlogic.security.BinaryXml.u16
import studio.catdad.jr.buildlogic.security.BinaryXml.u32
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A bounded reader for the compiled resource table (`resources.arsc`) of an APK, just enough to resolve a
 * file resource such as `android:dataExtractionRules="@0x7f..."` to the file(s) it names in every
 * configuration (WP-C01 re-review N5). It fails closed: anything it does not understand (a value that is
 * not a file path, a complex entry, a malformed chunk, two packages with one id) is an error, never a guess.
 */
internal object ResourceTable {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200
    private const val RES_TABLE_TYPE_TYPE = 0x0201
    private const val FLAG_COMPLEX = 0x0001
    private const val FLAG_COMPACT = 0x0008
    private const val TYPE_FLAG_SPARSE = 0x01
    private const val TYPE_FLAG_OFFSET16 = 0x02
    private const val TYPE_STRING = 0x03
    private const val NO_ENTRY_32 = -1
    private const val NO_ENTRY_16 = 0xffff

    /** A resource of type `xml` whose value (in one configuration) is the file at [path] in the package. */
    data class FileValue(val typeName: String, val path: String)

    /**
     * Every value [resourceId] has across all configurations. Throws [BinaryXml.MalformedBinaryXmlException]
     * when the table is malformed or a value is not a plain file path.
     */
    fun values(arsc: ByteArray, resourceId: Int): List<FileValue> {
        val buffer = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        fail(arsc.size >= 12, "resource table is too short")
        fail(u16(buffer, 0) == RES_TABLE_TYPE, "not a resource table")
        val headerSize = u16(buffer, 2)
        val total = u32(buffer, 4)
        fail(total in 12..arsc.size && headerSize in 12..total, "bad resource table header")

        val packageId = resourceId ushr 24
        val typeId = (resourceId ushr 16) and 0xff
        val entryId = resourceId and 0xffff
        var globalStrings: List<String>? = null
        var packageSeen = false
        val found = ArrayList<FileValue>()
        var offset = headerSize
        while (offset < total) {
            val size = chunk(buffer, offset, total)
            when (u16(buffer, offset)) {
                RES_STRING_POOL_TYPE -> {
                    fail(globalStrings == null, "more than one global string pool")
                    globalStrings = BinaryXml.stringPool(buffer, offset, u16(buffer, offset + 2), size)
                }
                RES_TABLE_PACKAGE_TYPE -> {
                    val strings = globalStrings ?: throw BinaryXml.MalformedBinaryXmlException("package before the string pool")
                    if (u32(buffer, offset + 8) == packageId) {
                        fail(!packageSeen, "two packages with id 0x%02x".format(packageId))
                        packageSeen = true
                        found += packageValues(buffer, offset, size, typeId, entryId, strings)
                    }
                }
                else -> Unit
            }
            offset += size
        }
        return found
    }

    private fun packageValues(buffer: ByteBuffer, start: Int, size: Int, typeId: Int, entryId: Int, strings: List<String>): List<FileValue> {
        val headerSize = u16(buffer, start + 2)
        fail(headerSize >= 284, "bad package header")
        val typeStringsOffset = u32(buffer, start + 268)
        val typeIdOffset = if (headerSize >= 288) u32(buffer, start + 284) else 0
        fail(typeStringsOffset in headerSize until size, "bad type string offset")
        val typeStringsAt = start + typeStringsOffset
        val typeNames = BinaryXml.stringPool(buffer, typeStringsAt, u16(buffer, typeStringsAt + 2), chunk(buffer, typeStringsAt, start + size))
        val typeName = typeNames.getOrNull(typeId - 1 - typeIdOffset)
            ?: throw BinaryXml.MalformedBinaryXmlException("resource type 0x%02x is not in the table".format(typeId))

        val values = ArrayList<FileValue>()
        val end = start + size
        var offset = start + headerSize
        while (offset < end) {
            val chunkSize = chunk(buffer, offset, end)
            if (u16(buffer, offset) == RES_TABLE_TYPE_TYPE && (buffer.get(offset + 8).toInt() and 0xff) == typeId) {
                entryValue(buffer, offset, chunkSize, entryId, strings)?.let { values += FileValue(typeName, it) }
            }
            offset += chunkSize
        }
        return values
    }

    /** The file path of [entryId] in one type chunk (one configuration), or null when it has no entry there. */
    private fun entryValue(buffer: ByteBuffer, chunk: Int, size: Int, entryId: Int, strings: List<String>): String? {
        val headerSize = u16(buffer, chunk + 2)
        fail(headerSize >= 20, "bad type chunk header")
        val flags = buffer.get(chunk + 9).toInt() and 0xff
        val entryCount = u32(buffer, chunk + 12)
        val entriesStart = u32(buffer, chunk + 16)
        fail(entryCount in 0..0xffff && entriesStart in headerSize..size, "bad type chunk")
        val offsets = chunk + headerSize
        val entryOffset: Int = when {
            flags and TYPE_FLAG_SPARSE != 0 -> {
                fail(offsets + entryCount * 4 <= chunk + entriesStart, "sparse entries overflow")
                (0 until entryCount).firstOrNull { u16(buffer, offsets + it * 4) == entryId }
                    ?.let { u16(buffer, offsets + it * 4 + 2) * 4 } ?: return null
            }
            flags and TYPE_FLAG_OFFSET16 != 0 -> {
                fail(offsets + entryCount * 2 <= chunk + entriesStart, "entry offsets overflow")
                if (entryId >= entryCount) return null
                val raw = u16(buffer, offsets + entryId * 2)
                if (raw == NO_ENTRY_16) return null
                raw * 4
            }
            else -> {
                fail(offsets.toLong() + entryCount.toLong() * 4 <= chunk + entriesStart, "entry offsets overflow")
                if (entryId >= entryCount) return null
                val raw = u32(buffer, offsets + entryId * 4)
                if (raw == NO_ENTRY_32) return null
                raw
            }
        }
        val entry = chunk + entriesStart + entryOffset
        fail(entryOffset >= 0 && entry.toLong() + 8 <= chunk + size, "entry out of bounds")
        val entryFlags = u16(buffer, entry + 2)
        val (dataType, data) = if (entryFlags and FLAG_COMPACT != 0) {
            (entryFlags ushr 8) to u32(buffer, entry + 4)
        } else {
            fail(entryFlags and FLAG_COMPLEX == 0, "the resource is a complex (bag) value, not a file")
            val entrySize = u16(buffer, entry)
            val value = entry + entrySize
            fail(entrySize >= 8 && value.toLong() + 8 <= chunk + size, "value out of bounds")
            (buffer.get(value + 3).toInt() and 0xff) to u32(buffer, value + 4)
        }
        fail(dataType == TYPE_STRING, "the resource value has type 0x%02x, not a file path".format(dataType))
        return strings.getOrNull(data) ?: throw BinaryXml.MalformedBinaryXmlException("value string $data out of range")
    }

    /** Validates the chunk at [offset] and returns its size. */
    private fun chunk(buffer: ByteBuffer, offset: Int, end: Int): Int {
        fail(offset + 8 <= end, "truncated chunk at $offset")
        val headerSize = u16(buffer, offset + 2)
        val size = u32(buffer, offset + 4)
        fail(size >= 8 && headerSize in 8..size && offset.toLong() + size <= end, "bad chunk size at $offset")
        return size
    }

    /**
     * Writes a decoded compiled XML file back as XML text, for auditors that read text XML. Namespaced
     * elements or attributes are refused: the platform's backup-rules reader ignores namespaces on names, so
     * `<x:include>` would be an include for the device but an unknown element for a text parser.
     */
    fun toXmlText(node: XmlNode): String = StringBuilder().apply { write(node, this) }.toString()

    private fun write(node: XmlNode, out: StringBuilder) {
        fail(node.namespace == null, "element <${node.display()}> has a namespace")
        // A name with a quote or a space could forge attributes in the text; only plain XML names pass.
        fail(PLAIN_NAME.matches(node.name), "element name \"${node.name}\" is not a plain XML name")
        out.append('<').append(node.name)
        for (attribute in node.attributes) {
            fail(attribute.namespace == null, "attribute ${attribute.display()} of <${node.name}> has a namespace")
            fail(attribute.conflict == null, "attribute ${attribute.display()} of <${node.name}> ${attribute.conflict}")
            fail(PLAIN_NAME.matches(attribute.name), "attribute name \"${attribute.name}\" is not a plain XML name")
            out.append(' ').append(attribute.name).append("=\"").append(escape(attribute.value)).append('"')
        }
        out.append('>')
        node.children.forEach { write(it, out) }
        out.append("</").append(node.name).append('>')
    }

    private val PLAIN_NAME = Regex("[A-Za-z_][A-Za-z0-9._-]*")

    private fun escape(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\n' -> append("&#10;")
                '\r' -> append("&#13;")
                '\t' -> append("&#9;")
                else -> append(c)
            }
        }
    }
}
