package studio.catdad.jr.buildlogic.security

import java.io.InputStream

internal enum class ModuleKind {
    APPLICATION,
    LIBRARY,

    /** A dynamic-feature module (`com.android.dynamic-feature`): it ships inside the app's AAB. */
    FEATURE,
}

internal enum class ComponentKind(val tag: String) {
    ACTIVITY("activity"),
    ACTIVITY_ALIAS("activity-alias"),
    SERVICE("service"),
    RECEIVER("receiver"),
    PROVIDER("provider"),
}

internal data class IntentFilterInfo(
    val actions: List<String>,
    val categories: List<String>,
    val hasData: Boolean,
) {
    /** Exactly MAIN + LAUNCHER and nothing else: the only filter an entry activity may carry. */
    val isLauncherOnly: Boolean
        get() = actions == listOf(SecurityPolicy.ACTION_MAIN) &&
            categories == listOf(SecurityPolicy.CATEGORY_LAUNCHER) &&
            !hasData
}

internal data class MetaDataInfo(val name: String, val value: String?, val resource: String?)

internal enum class ExportedState {
    EXPORTED,
    NOT_EXPORTED,

    /** No `android:exported` and no intent filter: the platform treats it as not exported. */
    IMPLICIT_NOT_EXPORTED,

    /** No `android:exported` but an intent filter: must be explicit (Android 12+). */
    MISSING_WITH_INTENT_FILTER,

    /** Something other than the literals `true` / `false`, e.g. a `@bool/` reference. */
    NOT_LITERAL,
}

internal data class ComponentInfo(
    val kind: ComponentKind,
    val name: String,
    val exportedAttr: String?,
    val permission: String?,
    val intentFilters: List<IntentFilterInfo>,
    val metaData: List<MetaDataInfo>,
    val intentMatchingFlags: String?,
    val authorities: String?,
    val targetActivity: String?,
) {
    val exportedState: ExportedState
        get() = when (exportedAttr) {
            "true" -> ExportedState.EXPORTED
            "false" -> ExportedState.NOT_EXPORTED
            null -> if (intentFilters.isEmpty()) ExportedState.IMPLICIT_NOT_EXPORTED else ExportedState.MISSING_WITH_INTENT_FILTER
            else -> ExportedState.NOT_LITERAL
        }

    val isEffectivelyPrivate: Boolean
        get() = exportedState == ExportedState.NOT_EXPORTED || exportedState == ExportedState.IMPLICIT_NOT_EXPORTED

    /** An activity whose every intent filter is MAIN/LAUNCHER only. */
    val isLauncherEntry: Boolean
        get() = kind == ComponentKind.ACTIVITY && intentFilters.isNotEmpty() && intentFilters.all { it.isLauncherOnly }

    fun describe(): String = "<${kind.tag}> $name"
}

internal data class DeclaredPermissionInfo(val tag: String, val name: String, val protectionLevel: String?)

/**
 * One entry of a `<queries>` element: package visibility (Android 11+), which other apps this app can see.
 *
 * [entry] is the entry in the one text form that the report prints and that a `catdadSecurity { queries }`
 * allowlist entry names. It says everything the platform reads from the element
 * (`ParsingPackageUtils.parseQueries`):
 *
 * - `package <name>`
 * - `provider <authority>` (one entry for each authority of a `;`-separated list)
 * - `intent action=<action> category=<category> scheme=<scheme> host=<host> mimeType=<type>`: only the parts
 *   that are present, in this order, categories sorted. The platform builds the query from exactly these.
 *
 * [problem] is set when the audit cannot say what the element means to the platform: an element that is not
 * one of the three, an element nested where none belongs (the platform still reads a `<package>` nested in
 * an unknown element), an attribute that the platform does not read there, a missing or unprintable value,
 * or an intent that the platform refuses. Such an entry can never be allowlisted.
 */
internal data class QueryInfo(val entry: String, val problem: String? = null) {
    companion object {
        private val entryForm = Regex(
            """package \S+|provider [^\s;]+|intent( action=\S+)?(?<categories>( category=\S+)*)( scheme=\S+)?( host=\S+)?( mimeType=\S+)?""",
        )

        /**
         * True when [entry] has the text form of an entry that the audit can produce, so that an allowlist
         * entry in any other form (which could never match anything) is refused where it is written.
         */
        fun isEntryForm(entry: String): Boolean {
            val match = entryForm.matchEntire(entry) ?: return false
            if (entry == "intent") return false
            val categories = match.groups["categories"]?.value.orEmpty().trim().split(' ').filter { it.isNotEmpty() }
            return categories == categories.sorted()
        }
    }
}

/**
 * One `<uses-sdk>` element directly below `<manifest>`. [targetSdkVersion] is its `android:targetSdkVersion`,
 * null when it has none (the platform then takes the minimum level as the target). [problem] is set when the
 * audit cannot say which level the platform reads from the element.
 */
internal data class UsesSdkInfo(val targetSdkVersion: String?, val problem: String? = null)

internal data class ManifestModel(
    val packageName: String,
    val usesPermissions: List<String>,
    val declaredPermissions: List<DeclaredPermissionInfo>,
    /** `android:` attributes of `<application>` by local name; null when there is no `<application>`. */
    val applicationAttributes: Map<String, String>?,
    val components: List<ComponentInfo>,
    /** Every entry of every `<queries>` element. */
    val queries: List<QueryInfo>,
    /** `android:` attributes of the root `<manifest>` element (e.g. `sharedUserId`). */
    val manifestAttributes: Map<String, String> = emptyMap(),
    /** `android:name` / `android:targetPackage` of every `<instrumentation>` element. */
    val instrumentation: List<String> = emptyList(),
    /**
     * Elements and attributes in a namespace the audit does not accept (00 §9.6): an element in any
     * namespace, or an attribute outside none / android / tools. The platform matches manifest elements by
     * their local name and attributes by resource id, so these are not decoration.
     */
    val namespaceProblems: List<String> = emptyList(),
    /** True when the model was read from a compiled manifest (APK / AAB) instead of the merged text one. */
    val compiled: Boolean = false,
    /** Every `<uses-sdk>` element directly below `<manifest>` (the merger writes one; a library may have none). */
    val usesSdk: List<UsesSdkInfo> = emptyList(),
) {
    /** `@xml/...` resources that FileProvider entries point at (00 §8.6). */
    val fileProviderPathResources: List<String>
        get() = components
            .filter { it.kind == ComponentKind.PROVIDER && it.name == SecurityPolicy.FILE_PROVIDER }
            .flatMap { provider -> provider.metaData.filter { it.name == SecurityPolicy.FILE_PROVIDER_PATHS_META_DATA } }
            .map { it.resource ?: it.value ?: "" }
}

/**
 * Reads a manifest into a [ManifestModel]: the merged text manifest ([parse]) or a compiled one from an
 * APK or AAB ([parseCompiled]). Pure functions; no Gradle types.
 *
 * Elements are matched on their local name, whatever their namespace, because that is how the platform
 * reads them (`<x:uses-permission>` grants the permission). An attribute counts as `android:` when it is in
 * the android namespace, in aapt2's private android namespace (`.../apk/prv/res/android`), or, in a compiled
 * manifest, when its resource id is a framework attribute id: aapt2 compiles the private namespace to the
 * real attribute ids. Every namespaced element and every attribute outside none / android / tools is also
 * recorded in [ManifestModel.namespaceProblems], which fails the build.
 */
internal object ManifestParser {

    private val usesPermissionTags = setOf("uses-permission", "uses-permission-sdk-23", "uses-permission-sdk-m")
    private val declaredPermissionTags = setOf("permission", "permission-group", "permission-tree")

    fun parse(input: InputStream): ManifestModel = parse(XmlTrees.fromDom(SecureXml.parse(input).documentElement), compiled = false)

    /** Every attribute with two readings ([XmlAttr.conflict]) becomes a problem of the model: [Reader]. */
    fun parseCompiled(bytes: ByteArray): ManifestModel = parse(BinaryXml.parseKeepingConflicts(bytes), compiled = true)

    private class Reader(val compiled: Boolean) {
        val problems = ArrayList<String>()

        /** The effective android attribute name of [attribute], or null when the platform would not see it as one. */
        fun androidName(attribute: XmlAttr): String? {
            val id = attribute.resourceId
            if (compiled && id != null && id ushr 24 == 0x01) {
                val known = SecurityPolicy.frameworkAttributeIds[id]
                if (known != null) return known
            }
            return if (attribute.namespace == SecurityPolicy.ANDROID_NS || attribute.namespace == SecurityPolicy.ANDROID_PRIVATE_NS) {
                attribute.name
            } else {
                null
            }
        }

        /**
         * [distribution]: inside the `<dist:module>` element of a feature module, where bundletool (not the
         * platform) reads elements and attributes in the distribution namespace.
         */
        fun check(node: XmlNode, path: String, depth: Int = 0, distribution: Boolean = false) {
            val here = "$path/${node.display()}"
            val isDistribution = node.namespace == SecurityPolicy.DISTRIBUTION_NS &&
                (distribution || (depth == 1 && node.name == "module"))
            if (node.namespace != null && !isDistribution) {
                problems += "element <${node.name}> is in namespace \"${node.namespace}\" ($here)"
            }
            for (attribute in node.attributes) {
                val ns = attribute.namespace
                val allowed = ns == null || ns == SecurityPolicy.ANDROID_NS || ns == SecurityPolicy.TOOLS_NS ||
                    (isDistribution && ns == SecurityPolicy.DISTRIBUTION_NS)
                if (!allowed) problems += "attribute ${attribute.name} is in namespace \"$ns\" on $here"
                val known = attribute.resourceId?.let { SecurityPolicy.frameworkAttributeIds[it] }
                if (compiled && known != null && known != attribute.name) {
                    problems += "attribute ${attribute.display()} carries the resource id of android:$known on $here"
                }
            }
            if (compiled) checkCompiledAttributes(node, here)
            node.children.forEach { check(it, here, depth + 1, isDistribution) }
        }

        /**
         * The platform finds attributes of a compiled element with a sorted walk over their resource ids and
         * takes the first match; aapt2 writes them that way: ids strictly ascending, then attributes without an
         * id. Anything else (a duplicate, an unsorted id, an android attribute without a framework id, a
         * framework id outside the android namespace) can make the platform and this decoder read different
         * values, so it fails (WP-C01 re-review N3). So does an attribute whose raw string and typed value are
         * two readings ([XmlAttr.conflict]; WP-C07 re-review): the platform reads some attributes one way and
         * some the other, and the audit shows only one.
         */
        private fun checkCompiledAttributes(node: XmlNode, here: String) {
            val names = HashSet<Pair<String?, String>>()
            val ids = HashSet<Int>()
            var lastId = Int.MIN_VALUE
            var idlessSeen = false
            for (attribute in node.attributes) {
                val id = attribute.resourceId
                val label = "attribute ${attribute.display()} on $here"
                attribute.conflict?.let { problems += "$label $it" }
                if (!names.add(attribute.namespace to attribute.name)) problems += "$label appears twice"
                val androidNs = attribute.namespace == SecurityPolicy.ANDROID_NS || attribute.namespace == SecurityPolicy.ANDROID_PRIVATE_NS
                val frameworkId = id != null && id ushr 24 == 0x01
                if (androidNs && !frameworkId) problems += "$label is in the android namespace but has no framework resource id"
                if (frameworkId && !androidNs) problems += "$label has a framework resource id but is not in the android namespace"
                if (id == null) {
                    idlessSeen = true
                    continue
                }
                if (!ids.add(id)) problems += "$label repeats resource id 0x%08x".format(id)
                if (idlessSeen) problems += "$label has a resource id but follows an attribute without one"
                if (Integer.compareUnsigned(id, lastId) <= 0 && lastId != Int.MIN_VALUE) {
                    problems += "$label is out of resource-id order (0x%08x after 0x%08x)".format(id, lastId)
                }
                lastId = id
            }
        }

        fun attrs(node: XmlNode): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            for (attribute in node.attributes) {
                val name = androidName(attribute) ?: continue
                result[name] = normalize(name, attribute.value)
            }
            return result
        }

        fun attr(node: XmlNode, name: String): String? = attrs(node)[name]

        /**
         * Why [element], an element below `<queries>`, is more or less than the audit can judge, or null. It may
         * carry only the android attributes in [attributes], each with a literal value without white space, and
         * [required] among them; and only child elements named in [children]. `tools:` attributes are merge
         * instructions, and attributes outside the android namespace are not read by the platform: both are
         * left alone here (a foreign namespace fails on its own, [check]).
         */
        fun queryProblem(element: XmlNode, attributes: Set<String>, required: String? = null, children: Set<String> = emptySet()): String? {
            val tag = "<${element.name}>"
            for (attribute in element.attributes) {
                // An attribute with two readings: the platform reads the <action> and <category> of an intent
                // raw-first, so the entry that the audit prints from the typed value may not be the query made.
                attribute.conflict?.let { return "$tag carries the attribute ${attribute.display()}, which $it" }
                val id = attribute.resourceId
                // A compiled attribute is what its resource id says. An id that the audit has no name for could
                // be anything the platform reads there, whatever name the string pool gives it.
                if (compiled && id != null && id ushr 24 == 0x01 && id !in SecurityPolicy.frameworkAttributeIds) {
                    return "$tag carries the framework attribute ${attribute.display()}, which the audit does not know"
                }
                val name = androidName(attribute) ?: continue
                if (name !in attributes) return "$tag has android:$name, which the audit does not accept on a <queries> entry"
                val value = attribute.value
                if (value.isEmpty() || value.any { it.isWhitespace() || it.isISOControl() }) {
                    return "android:$name of $tag is empty or contains white space or control characters"
                }
                if (value.startsWith("@") || value.startsWith("?")) {
                    return "android:$name of $tag is a resource reference ($value); the audit needs the literal value"
                }
            }
            if (required != null && attr(element, required) == null) return "$tag has no android:$required"
            element.children.firstOrNull { it.name !in children }?.let { return "$tag contains <${it.name}>" }
            return null
        }

        /** Compiled manifests store flags and enums as numbers; give the audited ones their text form. */
        private fun normalize(name: String, value: String): String {
            if (!compiled) return value
            val number = value.removePrefix("0x").toLongOrNull(if (value.startsWith("0x")) 16 else 10) ?: return value
            return when (name) {
                "intentMatchingFlags" -> if (number == 0x2L) SecurityPolicy.INTENT_MATCHING_ENFORCE else value
                "protectionLevel" -> when (number) {
                    0L -> "normal"
                    1L -> "dangerous"
                    2L -> "signature"
                    3L -> "signatureOrSystem"
                    else -> value
                }
                else -> value
            }
        }
    }

    private fun XmlNode.children(tag: String): List<XmlNode> = children.filter { it.name == tag }

    /** Reads the element tree of a manifest; [compiled]: it comes from a compiled manifest, with resource ids. */
    internal fun parse(root: XmlNode, compiled: Boolean): ManifestModel {
        require(root.name == "manifest") { "Not an Android manifest: root element is <${root.name}>" }
        val reader = Reader(compiled)
        reader.check(root, "")
        val packageName = root.attributes.firstOrNull { it.namespace == null && it.name == "package" }?.value.orEmpty()

        val usesPermissions = root.children
            .filter { it.name in usesPermissionTags }
            .map { reader.attr(it, "name").orEmpty() }

        val declaredPermissions = root.children
            .filter { it.name in declaredPermissionTags }
            .map { DeclaredPermissionInfo(it.name, reader.attr(it, "name").orEmpty(), reader.attr(it, "protectionLevel")) }

        val applications = root.children("application")
        if (applications.size > 1) reader.problems += "the manifest has ${applications.size} <application> elements"
        val application = applications.firstOrNull()
        val applicationAttributes = application?.let(reader::attrs)

        val components = application?.children.orEmpty().mapNotNull { element ->
            val kind = ComponentKind.entries.firstOrNull { it.tag == element.name } ?: return@mapNotNull null
            parseComponent(kind, element, packageName, reader)
        }

        val instrumentation = root.children("instrumentation").map {
            (reader.attr(it, "name") ?: "(no name)") + " -> " + (reader.attr(it, "targetPackage") ?: "(no target)")
        }

        val queries = root.children("queries").flatMap { it.children }.flatMap { parseQuery(it, reader) }
        val usesSdk = root.children("uses-sdk").map { parseUsesSdk(it, reader) }

        return ManifestModel(
            packageName = packageName,
            usesPermissions = usesPermissions,
            declaredPermissions = declaredPermissions,
            applicationAttributes = applicationAttributes,
            components = components,
            queries = queries,
            manifestAttributes = reader.attrs(root),
            instrumentation = instrumentation,
            namespaceProblems = reader.problems.toList(),
            compiled = compiled,
            usesSdk = usesSdk,
        )
    }

    /**
     * One `<uses-sdk>` element, read strictly. The platform takes the target level from the typed value of the
     * attribute that carries the resource id of `android:targetSdkVersion` (`ParsingPackageUtils.parseUsesSdk`
     * of Android 17, read in Robolectric's android-all jar: a `TypedArray`): a string there is a codename, and
     * any other type is taken as a number, whatever it is. So in a compiled manifest the audit accepts only a
     * plain decimal integer under that id, and no framework attribute that it has no name for.
     */
    private fun parseUsesSdk(element: XmlNode, reader: Reader): UsesSdkInfo {
        var target: XmlAttr? = null
        for (attribute in element.attributes) {
            val id = attribute.resourceId
            if (reader.compiled && id != null && id ushr 24 == 0x01 && id !in SecurityPolicy.frameworkAttributeIds) {
                return UsesSdkInfo(null, "it carries the framework attribute ${attribute.display()}, which the audit does not know")
            }
            if (reader.androidName(attribute) == "targetSdkVersion") target = attribute
        }
        val attribute = target ?: return UsesSdkInfo(null)
        attribute.conflict?.let { return UsesSdkInfo(null, "android:targetSdkVersion $it") }
        if (reader.compiled) {
            if (attribute.resourceId != SecurityPolicy.TARGET_SDK_VERSION_ID) {
                return UsesSdkInfo(null, "attribute ${attribute.display()} is named targetSdkVersion but does not carry its resource id")
            }
            if (attribute.type != XmlAttr.TYPE_INT_DEC) {
                return UsesSdkInfo(
                    null,
                    "android:targetSdkVersion is compiled as type 0x" + "%02x".format(attribute.type ?: -1) + ", not as a decimal " +
                        "integer (the platform reads a string there as a codename and any other type as a number)",
                )
            }
        }
        return UsesSdkInfo(attribute.value)
    }

    private fun parseComponent(kind: ComponentKind, element: XmlNode, packageName: String, reader: Reader): ComponentInfo {
        val attributes = reader.attrs(element)
        return ComponentInfo(
            kind = kind,
            name = resolveClassName(packageName, attributes["name"].orEmpty()),
            exportedAttr = attributes["exported"],
            permission = attributes["permission"],
            intentFilters = element.children("intent-filter").map { filter ->
                IntentFilterInfo(
                    actions = filter.children("action").map { reader.attr(it, "name").orEmpty() },
                    categories = filter.children("category").map { reader.attr(it, "name").orEmpty() },
                    hasData = filter.children("data").isNotEmpty(),
                )
            },
            metaData = element.children("meta-data").map {
                MetaDataInfo(reader.attr(it, "name").orEmpty(), reader.attr(it, "value"), reader.attr(it, "resource"))
            },
            intentMatchingFlags = attributes["intentMatchingFlags"],
            authorities = attributes["authorities"],
            targetActivity = attributes["targetActivity"]?.let { resolveClassName(packageName, it) },
        )
    }

    /** Same expansion the platform does: `.Foo` and `Foo` are relative to the manifest package. */
    private fun resolveClassName(packageName: String, raw: String): String = when {
        raw.isEmpty() || packageName.isEmpty() -> raw
        raw.startsWith(".") -> packageName + raw
        '.' !in raw -> "$packageName.$raw"
        else -> raw
    }

    /**
     * The entries of one child of `<queries>`. The platform reads `<queries>` loosely: it walks every start tag
     * below it, at any depth, takes each `<package>`, `<provider>` and `<intent>` it meets and skips the rest
     * (`ParsingPackageUtils.parseQueries` of Android 17, read in Robolectric's android-all jar). The audit
     * reads it strictly instead: only these three elements, directly below `<queries>`, with exactly the
     * attributes and children that make up the query. Everything else is a [QueryInfo.problem].
     */
    private fun parseQuery(element: XmlNode, reader: Reader): List<QueryInfo> = when (element.name) {
        "package" -> {
            val name = reader.attr(element, "name").orEmpty()
            listOf(QueryInfo("package $name", reader.queryProblem(element, attributes = setOf("name"), required = "name")))
        }

        "provider" -> {
            val authorities = reader.attr(element, "authorities").orEmpty()
            val problem = reader.queryProblem(element, attributes = setOf("authorities"), required = "authorities")
            // The platform splits the value on ';' and adds one query for each authority.
            val each = authorities.split(';').filter { it.isNotEmpty() }
            when {
                problem != null -> listOf(QueryInfo("provider $authorities", problem))
                each.isEmpty() -> listOf(QueryInfo("provider $authorities", "<provider> names no authority"))
                else -> each.map { QueryInfo("provider $it") }
            }
        }

        "intent" -> listOf(parseIntentQuery(element, reader))

        else -> listOf(
            QueryInfo(
                "<${element.name}>",
                "<${element.name}> is not a <queries> entry (the platform skips it but reads the <package>, <provider> and <intent> elements inside it)",
            ),
        )
    }

    /**
     * An `<intent>` query. The platform reads it as an intent filter and builds the query from its one action,
     * its categories and its one data scheme, host and MIME type; the other `<data>` attributes (ports, paths)
     * change nothing, so the audit does not accept them.
     */
    private fun parseIntentQuery(element: XmlNode, reader: Reader): QueryInfo {
        val actionElements = element.children("action")
        val categoryElements = element.children("category")
        val dataElements = element.children("data")
        val actions = actionElements.map { reader.attr(it, "name").orEmpty() }
        val categories = categoryElements.map { reader.attr(it, "name").orEmpty() }.sorted()
        fun data(name: String): List<String> = dataElements.mapNotNull { reader.attr(it, name) }.sorted()
        val schemes = data("scheme")
        val hosts = data("host")
        val types = data("mimeType")
        val entry = buildString {
            append("intent")
            actions.forEach { append(" action=").append(it) }
            categories.forEach { append(" category=").append(it) }
            schemes.forEach { append(" scheme=").append(it) }
            hosts.forEach { append(" host=").append(it) }
            types.forEach { append(" mimeType=").append(it) }
        }
        val problem = reader.queryProblem(element, attributes = emptySet(), children = setOf("action", "category", "data"))
            ?: (actionElements + categoryElements).firstNotNullOfOrNull { reader.queryProblem(it, attributes = setOf("name"), required = "name") }
            ?: dataElements.firstNotNullOfOrNull { reader.queryProblem(it, attributes = setOf("scheme", "host", "mimeType")) }
            ?: when {
                actions.size > 1 -> "<intent> has more than one action (the platform refuses the manifest)"
                schemes.size > 1 || hosts.size > 1 || types.size > 1 ->
                    "<intent> has more than one data scheme, host or MIME type (the platform refuses the manifest)"

                actions.isEmpty() && schemes.isEmpty() && types.isEmpty() ->
                    "<intent> has neither an action nor a data scheme or MIME type (the platform refuses the manifest)"

                else -> null
            }
        return QueryInfo(entry, problem)
    }
}
