package studio.catdad.jr.core.testing

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * An in-memory stand-in for the Android Keystore in JVM tests (Robolectric has none): a JCA provider named
 * `AndroidKeyStore` with the two services `:core:parental`'s `AndroidKeyStorePepper` uses, the key store itself and the
 * `HmacSHA256` key generator. With it installed, a test runs the app's **real** composition root (WP-C08: the real
 * `ParentalControls.create`, the real pepper class, PBKDF2 at its real cost) with no test seam in production code.
 *
 * It is nothing like the real thing where it matters (keys are plain bytes in this JVM, exportable, never hardware
 * bound): tests only. `:core:testing` is never on an app's runtime classpath (`dependency.test-code`).
 *
 * - [install] once per test (idempotent; the provider stays for the JVM).
 * - Keys outlive a test, as they outlive a process on a device; a new test starts with no `parental.pb`, which reads as
 *   "no PIN" whatever keys exist. [deleteAllKeys] is "the key is gone": a restore or a device transfer (00 §6.6).
 */
object FakeAndroidKeyStore {
    const val NAME: String = "AndroidKeyStore"

    /** Installs the provider unless one named `AndroidKeyStore` is there already. */
    fun install() {
        synchronized(Security::class.java) {
            if (Security.getProvider(NAME) == null) Security.addProvider(FakeKeyStoreProvider())
        }
    }

    /** Deletes every key, through the key store's own API (whatever class loader the provider came from). */
    fun deleteAllKeys() {
        val store = KeyStore.getInstance(NAME).apply { load(null) }
        store.aliases().toList().forEach(store::deleteEntry)
    }

    /** Whether [alias] names a key. */
    fun hasKey(alias: String): Boolean = KeyStore.getInstance(NAME).apply { load(null) }.containsAlias(alias)
}

/** The provider: its services are looked up by class name, in this class's loader. */
internal class FakeKeyStoreProvider : Provider(FakeAndroidKeyStore.NAME, 1.0, "CatDad Jr test stand-in for the Android Keystore") {
    init {
        put("KeyStore.${FakeAndroidKeyStore.NAME}", FakeKeyStoreSpi::class.java.name)
        put("KeyGenerator.HmacSHA256", FakeHmacKeyGeneratorSpi::class.java.name)
    }
}

/** The keys, by alias. One map per loaded copy of this class; every access goes through the installed provider. */
internal object FakeKeys {
    val byAlias = ConcurrentHashMap<String, ByteArray>()
}

/** `KeyGenerator.getInstance("HmacSHA256", "AndroidKeyStore")`: makes a key and keeps it under the spec's alias. */
internal class FakeHmacKeyGeneratorSpi : KeyGeneratorSpi() {
    private var alias: String? = null
    private var random: SecureRandom = SecureRandom()

    override fun engineInit(random: SecureRandom?) = throw UnsupportedOperationException("a KeyGenParameterSpec is required")

    override fun engineInit(keysize: Int, random: SecureRandom?) = throw UnsupportedOperationException("a KeyGenParameterSpec is required")

    override fun engineInit(params: AlgorithmParameterSpec, random: SecureRandom?) {
        // android.security.keystore.KeyGenParameterSpec, read by reflection: Robolectric loads the platform classes
        // once per sandbox, and this provider may have been installed by another sandbox's copy of this class.
        alias = params.javaClass.getMethod("getKeystoreAlias").invoke(params) as String
        if (random != null) this.random = random
    }

    override fun engineGenerateKey(): SecretKey {
        val name = checkNotNull(alias) { "init(KeyGenParameterSpec) first" }
        val bytes = ByteArray(32).also(random::nextBytes)
        FakeKeys.byAlias[name] = bytes
        return SecretKeySpec(bytes, "HmacSHA256")
    }
}

/** `KeyStore.getInstance("AndroidKeyStore")`: secret keys only, no certificates, nothing stored or loaded. */
internal class FakeKeyStoreSpi : KeyStoreSpi() {
    override fun engineGetKey(alias: String, password: CharArray?): Key? =
        FakeKeys.byAlias[alias]?.let { SecretKeySpec(it, "HmacSHA256") }

    override fun engineContainsAlias(alias: String): Boolean = FakeKeys.byAlias.containsKey(alias)

    override fun engineDeleteEntry(alias: String) {
        FakeKeys.byAlias.remove(alias)
    }

    override fun engineAliases(): Enumeration<String> = Collections.enumeration(FakeKeys.byAlias.keys.toList())

    override fun engineSize(): Int = FakeKeys.byAlias.size

    override fun engineIsKeyEntry(alias: String): Boolean = engineContainsAlias(alias)

    override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit

    override fun engineStore(stream: OutputStream?, password: CharArray?) = throw UnsupportedOperationException()

    override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null

    override fun engineGetCertificate(alias: String): Certificate? = null

    override fun engineGetCreationDate(alias: String): Date? = null

    override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) =
        throw UnsupportedOperationException()

    override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) = throw UnsupportedOperationException()

    override fun engineSetCertificateEntry(alias: String, cert: Certificate) = throw UnsupportedOperationException()

    override fun engineIsCertificateEntry(alias: String): Boolean = false

    override fun engineGetCertificateAlias(cert: Certificate): String? = null
}
