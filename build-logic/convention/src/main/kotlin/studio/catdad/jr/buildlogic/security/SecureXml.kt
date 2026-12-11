package studio.catdad.jr.buildlogic.security

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.ErrorHandler
import org.xml.sax.SAXParseException
import java.io.InputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Hardened XML parsing for the files the checks read. Merged manifests contain text from third-party
 * libraries, so the parser refuses DOCTYPEs and external entities (no XXE, no entity expansion).
 */
internal object SecureXml {

    fun parse(input: InputStream): Document {
        // newDefaultInstance(): always the JDK parser, never one found on the build classpath.
        val factory = DocumentBuilderFactory.newDefaultInstance()
        factory.isNamespaceAware = true
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        val builder = factory.newDocumentBuilder()
        builder.setErrorHandler(object : ErrorHandler {
            override fun warning(exception: SAXParseException) = Unit
            override fun error(exception: SAXParseException): Unit = throw exception
            override fun fatalError(exception: SAXParseException): Unit = throw exception
        })
        return builder.parse(input)
    }
}

internal fun Element.childElements(): List<Element> {
    val result = ArrayList<Element>()
    var node = firstChild
    while (node != null) {
        if (node is Element) result += node
        node = node.nextSibling
    }
    return result
}

internal fun Element.childElements(tag: String): List<Element> = childElements().filter { it.tagName == tag }

/** Value of an `android:` attribute, or null when the attribute is absent. */
internal fun Element.androidAttr(name: String): String? =
    getAttributeNodeNS(SecurityPolicy.ANDROID_NS, name)?.value

/** Value of an un-namespaced attribute, or null when the attribute is absent. */
internal fun Element.plainAttr(name: String): String? = getAttributeNode(name)?.value
