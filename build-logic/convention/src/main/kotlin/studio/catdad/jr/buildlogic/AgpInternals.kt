package studio.catdad.jr.buildlogic

import com.android.build.api.artifact.Artifacts
import org.gradle.api.GradleException
import org.gradle.api.file.FileSystemLocation
import org.gradle.api.provider.Provider

/**
 * The AGP artifacts that packaging reads but the public Artifacts API does not expose (WP-C01 fix pass 4):
 * the DEX that D8 / R8 wrote, and the merged Java resources. The package check compares the APK's DEX with
 * the first and scans the second for code.
 *
 * Looked up by name through AGP's own `Artifacts` implementation, the way AGP's packaging task reads them
 * (`PackageAndroidArtifact.CreationAction`: `InternalMultipleArtifactType.DEX`,
 * `InternalArtifactType.GLOBAL_SYNTHETICS_DEX`, `DESUGAR_LIB_DEX`, `MERGED_JAVA_RES`; checked with AGP 9.5.3).
 * If AGP renames them, configuration stops (fail closed) instead of skipping the comparison.
 */
internal object AgpInternals {

    private const val SCOPE = "com.android.build.gradle.internal.scope"

    /** Every directory D8 / R8 / L8 writes packaged DEX into, for this variant. */
    fun dexDirectories(artifacts: Artifacts): List<Provider<out Any>> = listOf(
        multiple(artifacts, "$SCOPE.InternalMultipleArtifactType\$DEX"),
        single(artifacts, "$SCOPE.InternalArtifactType\$GLOBAL_SYNTHETICS_DEX"),
        single(artifacts, "$SCOPE.InternalArtifactType\$DESUGAR_LIB_DEX"),
    )

    /** The merged Java resources jar that packaging copies to the APK root (after R8, when it shrinks them). */
    fun mergedJavaResources(artifacts: Artifacts): Provider<out Any> = single(artifacts, "$SCOPE.InternalArtifactType\$MERGED_JAVA_RES")

    /**
     * R8's printed configuration, `build/outputs/mapping/<variant>/configuration.txt` (WP-C01-fix2): every rule R8 used.
     * `R8Task.CreationAction` registers it unconditionally as the task's `proguardConfigurationOutput` (AGP 9.5.3), so
     * the provider carries the dependency on `minify<Variant>WithR8`. Empty for a variant without R8.
     */
    fun r8Configuration(artifacts: Artifacts): Provider<out Any> = single(artifacts, "$SCOPE.InternalArtifactType\$R8_MAPPING_CONFIGURATION")

    private fun multiple(artifacts: Artifacts, type: String): Provider<out Any> =
        call(artifacts, "getAll", "com.android.build.api.artifact.Artifact\$Multiple", type)
            .map { list -> (list as List<*>).map { (it as FileSystemLocation).asFile } }

    /** A single artifact; an artifact no task produces for this variant (no desugaring, say) is empty. */
    private fun single(artifacts: Artifacts, type: String): Provider<out Any> =
        call(artifacts, "get", "com.android.build.api.artifact.Artifact\$Single", type)
            .map { listOf((it as FileSystemLocation).asFile) }
            .orElse(emptyList())

    @Suppress("UNCHECKED_CAST")
    private fun call(artifacts: Artifacts, method: String, parameter: String, type: String): Provider<Any> = try {
        val loader = artifacts.javaClass.classLoader
        val instance = Class.forName(type, true, loader).getField("INSTANCE").get(null)
        artifacts.javaClass.getMethod(method, Class.forName(parameter, true, loader)).invoke(artifacts, instance) as Provider<Any>
    } catch (e: ReflectiveOperationException) {
        throw GradleException(
            "CatDad Jr build stopped: the security checks cannot find AGP's ${type.substringAfterLast('.')} artifact " +
                "(${e.javaClass.simpleName}: ${e.message}). Without it the DEX in the APK cannot be compared with what " +
                "D8 / R8 wrote (WP-C01 fix pass 4), or the rules R8 used cannot be audited (WP-C01-fix2). An AGP update " +
                "probably renamed it: update AgpInternals.kt.",
            e,
        )
    }
}
