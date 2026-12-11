package studio.catdad.jr.buildlogic.security

import org.w3c.dom.Element
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.xml.XMLConstants

/**
 * One attribute of an [XmlNode]. [namespace] is the namespace URI (null for none) and [name] the local
 * name. [resourceId] is set for attributes of a compiled (binary) manifest: it is what the platform
 * actually uses to identify the attribute, whatever namespace and name the string pool says.
 *
 * [type] is the type of the value in a compiled file (`Res_value.dataType`, e.g. [TYPE_INT_DEC]; null in a
 * text file), for the few values that mean something else as a string than as a number.
 *
 * [conflict] is set when the attribute of a compiled file has two readings (a raw string and a typed value
 * that the platform's two readers would not read as the same thing; [BinaryXml.parseKeepingConflicts]). It
 * says why. [value] is then one of the two and must not be relied on: whoever reads the tree reports it.
 */
internal class XmlAttr(
    val namespace: String?,
    val name: String,
    val value: String,
    val resourceId: Int? = null,
    val type: Int? = null,
    val conflict: String? = null,
) {
    fun display(): String = (namespace?.let { "{$it}" } ?: "") + name +
        (resourceId?.let { "(0x%08x)".format(it) } ?: "")

    companion object {
        /** `TypedValue.TYPE_INT_DEC`: a plain decimal integer. */
        const val TYPE_INT_DEC = 0x10
    }
}

/** An XML element, independent of where it came from (a text manifest, or a compiled one in an APK/AAB). */
internal class XmlNode(
    val namespace: String?,
    val name: String,
    val attributes: List<XmlAttr>,
    val children: List<XmlNode>,
) {
    fun display(): String = (namespace?.let { "{$it}" } ?: "") + name

    /** Every element of this subtree, this one first. */
    fun walk(): Sequence<XmlNode> = sequence {
        yield(this@XmlNode)
        for (child in children) yieldAll(child.walk())
    }
}

internal object XmlTrees {

    /**
     * Converts a namespace-aware DOM element. Namespace declarations (`xmlns:*`) are not attributes of the
     * document's content and are left out; every other attribute keeps its namespace URI and local name.
     */
    fun fromDom(element: Element): XmlNode {
        val attributes = ArrayList<XmlAttr>()
        val all = element.attributes
        for (index in 0 until all.length) {
            val attribute = all.item(index)
            if (attribute.namespaceURI == XMLConstants.XMLNS_ATTRIBUTE_NS_URI) continue
            val local = attribute.localName ?: attribute.nodeName
            attributes += XmlAttr(attribute.namespaceURI, local, attribute.nodeValue)
        }
        return XmlNode(
            namespace = element.namespaceURI,
            name = element.localName ?: element.tagName,
            attributes = attributes,
            children = element.childElements().map(::fromDom),
        )
    }
}

/**
 * Decoder for Android's compiled ("binary") XML, the format of `AndroidManifest.xml` inside an APK.
 *
 * Written here on purpose instead of parsing `aapt2 dump xmltree`: that text output does not escape line
 * breaks in string values, so a crafted `android:label` can forge elements and attributes in the dump
 * (checked with aapt2 36.0.0). This decoder reads the same structures the platform reads, keeps the
 * resource id of every attribute and refuses anything malformed. Every read is bounds-checked; it never
 * allocates more than the input size.
 */
internal object BinaryXml {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_CDATA_TYPE = 0x0104
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
    private const val UTF8_FLAG = 0x100
    private const val NO_INDEX = -1

    private const val TYPE_NULL = 0x00
    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = XmlAttr.TYPE_INT_DEC
    private const val TYPE_INT_BOOLEAN = 0x12

    /** How much of a string from the file a message quotes. */
    private const val MAX_QUOTED = 100

    /** Hard cap on nesting; a manifest is a few levels deep. */
    private const val MAX_DEPTH = 64

    class MalformedBinaryXmlException(message: String) : Exception(message)

    private class Building(val namespace: String?, val name: String, val attributes: List<XmlAttr>) {
        val children = ArrayList<XmlNode>()
        fun build() = XmlNode(namespace, name, attributes, children)
    }

    /**
     * Reads a compiled XML file. Whoever calls this may rely on every value: besides anything malformed, an
     * attribute with two readings ([XmlAttr.conflict]) fails here.
     */
    fun parse(bytes: ByteArray): XmlNode {
        val root = parseKeepingConflicts(bytes)
        for (node in root.walk()) {
            for (attribute in node.attributes) {
                val conflict = attribute.conflict ?: continue
                fail(false, "attribute ${quoted(attribute.display())} of element ${quoted(node.name)} $conflict")
            }
        }
        return root
    }

    /**
     * [parse], except that an attribute with two readings does not fail: it carries its [XmlAttr.conflict],
     * and the caller must report every one. Only for the manifest audit, which names the element and the
     * rule ([ManifestParser.parseCompiled]), and for the readers of a single attribute in [PackageAuditor].
     */
    fun parseKeepingConflicts(bytes: ByteArray): XmlNode {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fail(bytes.size >= 8, "file is too short")
        fail(u16(buffer, 0) == RES_XML_TYPE, "not a compiled XML file")
        val headerSize = u16(buffer, 2)
        val total = u32(buffer, 4)
        fail(total in 8..bytes.size && headerSize in 8..total, "bad XML header")

        var strings: List<String> = emptyList()
        var resourceIds = IntArray(0)
        val stack = ArrayList<Building>()
        var root: XmlNode? = null
        var poolSeen = false
        var mapSeen = false
        var nodeSeen = false
        var offset = headerSize
        while (offset < total) {
            fail(offset + 8 <= total, "truncated chunk at $offset")
            val type = u16(buffer, offset)
            val chunkHeader = u16(buffer, offset + 2)
            val size = u32(buffer, offset + 4)
            fail(size >= 8 && chunkHeader in 8..size && offset.toLong() + size <= total, "bad chunk size at $offset")
            // The platform reads one string pool and one resource map, before the first node (WP-C01 re-review
            // N3); a later or second one would make this decoder and the platform see different names.
            if (type == RES_STRING_POOL_TYPE || type == RES_XML_RESOURCE_MAP_TYPE) {
                fail(!nodeSeen, "string pool or resource map after the first node")
                fail(if (type == RES_STRING_POOL_TYPE) !poolSeen else !mapSeen, "more than one string pool or resource map")
            }
            if (type in RES_XML_START_NAMESPACE_TYPE..RES_XML_CDATA_TYPE) nodeSeen = true
            when (type) {
                RES_STRING_POOL_TYPE -> {
                    strings = stringPool(buffer, offset, chunkHeader, size)
                    poolSeen = true
                }
                RES_XML_RESOURCE_MAP_TYPE -> {
                    resourceIds = IntArray((size - chunkHeader) / 4) { u32(buffer, offset + chunkHeader + it * 4) }
                    mapSeen = true
                }
                RES_XML_START_ELEMENT_TYPE -> {
                    fail(root == null, "more than one root element")
                    fail(stack.size < MAX_DEPTH, "elements nested too deeply")
                    val ext = offset + chunkHeader
                    fail(ext + 20 <= offset + size, "truncated element")
                    val ns = string(strings, u32(buffer, ext))
                    val name = string(strings, u32(buffer, ext + 4)) ?: throw MalformedBinaryXmlException("element without a name")
                    val attributeStart = u16(buffer, ext + 8)
                    val attributeSize = u16(buffer, ext + 10)
                    val attributeCount = u16(buffer, ext + 12)
                    fail(attributeSize >= 20 || attributeCount == 0, "bad attribute size")
                    fail(ext.toLong() + attributeStart + attributeCount.toLong() * attributeSize <= offset + size, "attributes overflow the element")
                    val attributes = (0 until attributeCount).map { index ->
                        val at = ext + attributeStart + index * attributeSize
                        val attributeNs = string(strings, u32(buffer, at))
                        val nameIndex = u32(buffer, at + 4)
                        val attributeName = string(strings, nameIndex) ?: throw MalformedBinaryXmlException("attribute without a name")
                        val raw = string(strings, u32(buffer, at + 8))
                        val dataType = buffer.get(at + 15).toInt() and 0xff
                        val data = u32(buffer, at + 16)
                        val id = if (nameIndex in resourceIds.indices) resourceIds[nameIndex].takeIf { it != 0 } else null
                        XmlAttr(attributeNs, attributeName, value(dataType, data, raw, strings), id, dataType, conflict(dataType, data, raw, strings))
                    }
                    stack += Building(ns, name, attributes)
                }
                RES_XML_END_ELEMENT_TYPE -> {
                    fail(stack.isNotEmpty(), "end element without a start")
                    val done = stack.removeAt(stack.lastIndex).build()
                    if (stack.isEmpty()) root = done else stack.last().children += done
                }
                RES_XML_START_NAMESPACE_TYPE, RES_XML_END_NAMESPACE_TYPE, RES_XML_CDATA_TYPE -> Unit
                else -> Unit // Unknown chunks carry no elements; the platform skips them too.
            }
            offset += size
        }
        fail(stack.isEmpty(), "unclosed element")
        return root ?: throw MalformedBinaryXmlException("no root element")
    }

    /** The typed value as the platform's TypedArray would see it, in the text form the auditors expect. */
    private fun value(dataType: Int, data: Int, raw: String?, strings: List<String>): String = when (dataType) {
        TYPE_STRING -> string(strings, data) ?: raw.orEmpty()
        TYPE_INT_BOOLEAN -> if (data != 0) "true" else "false"
        TYPE_REFERENCE -> "@0x%08x".format(data)
        TYPE_INT_DEC -> data.toString()
        TYPE_NULL -> raw.orEmpty()
        else -> "0x%08x".format(data)
    }

    /**
     * Why the raw string and the typed value of an attribute are two readings, or null when they are one
     * (WP-C07 re-review, LOW 1).
     *
     * The platform has two readers. `TypedArray` takes the typed value: most of the manifest is read that way
     * (permissions, `exported`, the attributes of `<application>`). `XmlBlock.Parser.getAttributeValue` takes
     * the raw string and, only without one, the typed value as text, which for a string is null
     * (`TypedValue.coerceToString`): the `<action>` and `<category>` of an intent, the `package` and `split` of
     * `<manifest>`, the installer's first look at `<uses-sdk>` and the backup rules are read that way (read
     * with `javap` from the Android 17 classes that Robolectric ships).
     *
     * aapt2 writes a string attribute with the same string as both (after resolving escapes; an empty string
     * too), and gives no other type a raw string (measured with the aapt2 of AGP 9.5.3 on the APKs and
     * converted AABs of this build, and again by `PackageCheckFunctionalTest`; `--keep-raw-values` would,
     * and the build refuses aapt2 parameters). So anything else was written by something else, and lets the
     * two readers, and so the device and this audit, see different values: a raw `android.intent.action.MAIN`
     * under a typed `…TTS_SERVICE`, or a raw "false" beside a typed null, which `TypedArray` reads as "not set".
     */
    private fun conflict(dataType: Int, data: Int, raw: String?, strings: List<String>): String? {
        if (dataType != TYPE_STRING) {
            return raw?.let { "has the raw value ${quoted(it)} beside a typed value that is not a string (type 0x" + "%02x".format(dataType) + ")" }
        }
        val typed = string(strings, data)
        return when {
            typed == null -> "is typed as a string but names none"
            raw == null -> "has the typed value ${quoted(typed)} but no raw value"
            raw != typed -> "has the raw value ${quoted(raw)} but the typed value ${quoted(typed)}"
            else -> null
        }
    }

    /** [text] in quotes for a message: only printable ASCII as it is, at most [MAX_QUOTED] characters. */
    private fun quoted(text: String): String = buildString {
        append('"')
        for (char in text.take(MAX_QUOTED)) {
            if (char.code in 0x20..0x7e && char != '"' && char != '\\') append(char) else append("\\u").append("%04x".format(char.code))
        }
        if (text.length > MAX_QUOTED) append("...")
        append('"')
    }

    internal fun stringPool(buffer: ByteBuffer, offset: Int, headerSize: Int, size: Int): List<String> {
        fail(headerSize >= 28, "bad string pool header")
        val count = u32(buffer, offset + 8)
        val flags = u32(buffer, offset + 16)
        val stringsStart = u32(buffer, offset + 20)
        fail(count >= 0 && headerSize.toLong() + count.toLong() * 4 <= size, "bad string count")
        fail(stringsStart in 0..size, "bad string data offset")
        val utf8 = flags and UTF8_FLAG != 0
        val end = offset + size
        return (0 until count).map { index ->
            val start = offset + stringsStart + u32(buffer, offset + headerSize + index * 4)
            fail(start in (offset + stringsStart) until end, "string $index out of bounds")
            if (utf8) utf8String(buffer, start, end) else utf16String(buffer, start, end)
        }
    }

    private fun utf8String(buffer: ByteBuffer, start: Int, end: Int): String {
        var at = start
        fun length(): Int {
            fail(at < end, "truncated string")
            val first = buffer.get(at++).toInt() and 0xff
            if (first and 0x80 == 0) return first
            fail(at < end, "truncated string")
            return ((first and 0x7f) shl 8) or (buffer.get(at++).toInt() and 0xff)
        }
        length() // UTF-16 length, unused
        val byteLength = length()
        fail(at.toLong() + byteLength <= end, "truncated string")
        val bytes = ByteArray(byteLength)
        buffer.get(at, bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun utf16String(buffer: ByteBuffer, start: Int, end: Int): String {
        var at = start
        fail(at + 2 <= end, "truncated string")
        var length = u16(buffer, at)
        at += 2
        if (length and 0x8000 != 0) {
            fail(at + 2 <= end, "truncated string")
            length = ((length and 0x7fff) shl 16) or u16(buffer, at)
            at += 2
        }
        fail(at.toLong() + length.toLong() * 2 <= end, "truncated string")
        val chars = CharArray(length) { buffer.getChar(at + it * 2) }
        return String(chars)
    }

    private fun string(strings: List<String>, index: Int): String? =
        if (index == NO_INDEX) null else strings.getOrNull(index) ?: throw MalformedBinaryXmlException("string index $index out of range")

    internal fun u16(buffer: ByteBuffer, at: Int): Int {
        fail(at >= 0 && at + 2 <= buffer.limit(), "read past the end")
        return buffer.getShort(at).toInt() and 0xffff
    }

    internal fun u32(buffer: ByteBuffer, at: Int): Int {
        fail(at >= 0 && at + 4 <= buffer.limit(), "read past the end")
        return buffer.getInt(at)
    }

    internal fun fail(condition: Boolean, message: String) {
        if (!condition) throw MalformedBinaryXmlException("Malformed compiled XML: $message")
    }
}
