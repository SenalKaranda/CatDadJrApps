package studio.catdad.jr.core.testing

import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.jar.JarFile

/**
 * The class-file reader of the compiled-class guards. Its source is `build-logic/classguard` (pure JVM, shared with
 * the build logic, whose `catdad.security` runs the diagnostics check on every app variant); this module compiles
 * that folder too.
 */
typealias ClassFile = studio.catdad.jr.classguard.ClassFile

/** Finds the compiled classes of a module from one of its classes, in the build's class folder or jar. */
object CompiledClasses {

    /**
     * Every class under [packagePath] (internal form, e.g. `studio/catdad/jr/launcher`; by default [anchor]'s package)
     * that sits next to [anchor]'s class file: in the same class folder or jar, so the module's own compiled classes.
     * Fails if there is none (a [packagePath] outside the module would otherwise check nothing and pass).
     */
    fun of(anchor: Class<*>, packagePath: String = anchor.name.substringBeforeLast('.', "").replace('.', '/')): List<ClassFile> {
        val binaryPath = anchor.name.replace('.', '/') + ".class"
        val url = anchor.getResource("/$binaryPath") ?: error("no compiled ${anchor.name}")
        val pairs = when (url.protocol) {
            "file" -> {
                val classFile = File(url.toURI())
                val root = generateSequence(classFile.parentFile) { it.parentFile }.drop(binaryPath.count { it == '/' }).first()
                val dir = if (packagePath.isEmpty()) root else File(root, packagePath)
                dir.walkTopDown().filter { it.isFile && it.extension == "class" }
                    .map { it.relativeTo(root).invariantSeparatorsPath.removeSuffix(".class") to it.readBytes() }.toList()
            }
            "jar" -> {
                // jar:file:/…/classes.jar!/studio/…/Anchor.class: the jar is a local file, read as one.
                JarFile(File(URI(url.path.substringBefore("!/")))).use { file ->
                    val prefix = if (packagePath.isEmpty()) "" else "$packagePath/"
                    file.entries().asSequence().filter { it.name.startsWith(prefix) && it.name.endsWith(".class") }
                        .map { it.name.removeSuffix(".class") to file.getInputStream(it).use(InputStream::readBytes) }.toList()
                }
            }
            else -> error("unexpected class location: $url")
        }
        check(pairs.isNotEmpty()) { "no compiled classes under '$packagePath' next to ${anchor.name}" }
        return pairs.map { (name, bytes) -> ClassFile.parse(name, bytes) }
    }
}
