package com.apkup.prefs

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class TinkSecurePrefsBackendTest {

    companion object {
        private const val MIGRATION_MARKER_KEY = "__legacy_kryptoprefs_migrated_v1"
        private const val LEGACY_PREFS_NAME = "ApkUp"
        private const val LEGACY_HYBRID_PREFS_NAME = "ApkUp-hybrid"

        private val EXPECTED_SECRET_KEYS = setOf(
            "githubToken",
            "gitlabToken",
            "codebergToken",
            "playAuthData",
            "apkMirrorCustomApiUser",
            "apkMirrorCustomApiKey"
        )

        @JvmStatic
        @BeforeClass
        fun registerTinkAead() {
            AeadConfig.register()
        }
    }

    private fun newRealTinkAead(): Aead {
        val handle = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        return handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    private fun expectedStorageKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(StandardCharsets.UTF_8))
        return "enc_" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun encryptLegacyAesGcm(
        key: SecretKeySpec,
        iv: ByteArray,
        plaintext: String
    ): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val payload = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, payload, 0, iv.size)
        System.arraycopy(ciphertext, 0, payload, iv.size, ciphertext.size)
        return Base64.getEncoder().encodeToString(payload)
    }

    // --- Zero-Plaintext Fallback (aead == null) ---

    @Test
    fun `aead null keeps all six secret keys in volatile RAM only and strips enc and plain entries from disk`() {
        assertEquals(EXPECTED_SECRET_KEYS, TinkSecurePrefsBackend.SECRET_KEYS)

        val sharedPrefs = FakeSharedPreferences()
        val backend = TinkSecurePrefsBackend(sharedPrefs, aead = null)

        for (secretKey in EXPECTED_SECRET_KEYS) {
            val encKey = expectedStorageKey(secretKey)
            val plainKey = "plain_$secretKey"
            // Seed stale disk entries to verify putString purges both enc_ and plain_
            sharedPrefs.edit()
                .putString(encKey, "stale-enc-$secretKey")
                .putString(plainKey, "stale-plain-$secretKey")
                .apply()

            val secretValue = "secret-val-for-$secretKey"
            backend.putString(secretKey, secretValue)

            // Readable in-process from volatileSecretFallback
            assertTrue("Expected contains($secretKey) == true in RAM", backend.contains(secretKey))
            assertEquals(secretValue, backend.getString(secretKey, null))

            // Neither enc_ nor plain_ nor plaintext value may exist on disk
            assertFalse("Expected $encKey removed from disk", sharedPrefs.contains(encKey))
            assertFalse("Expected $plainKey removed from disk", sharedPrefs.contains(plainKey))
            assertFalse(
                "Secret plaintext must never appear on disk",
                sharedPrefs.all.values.any { it == secretValue }
            )
        }

        // A fresh backend instance (simulating process restart without RAM) sees no secrets
        val restartedBackend = TinkSecurePrefsBackend(sharedPrefs, aead = null)
        for (secretKey in EXPECTED_SECRET_KEYS) {
            assertFalse("Restarted backend must not contain $secretKey", restartedBackend.contains(secretKey))
            assertEquals("fallback-default", restartedBackend.getString(secretKey, "fallback-default"))
        }

        // remove and clear purge volatileSecretFallback in the live backend
        backend.remove("githubToken")
        assertFalse(backend.contains("githubToken"))
        assertNull(backend.getString("githubToken", null))

        backend.clear()
        for (secretKey in EXPECTED_SECRET_KEYS) {
            assertFalse(backend.contains(secretKey))
            assertNull(backend.getString(secretKey, null))
        }
    }

    @Test
    fun `aead null stores non-secret keys under plain prefix and supports getString contains and remove`() {
        val sharedPrefs = FakeSharedPreferences()
        val backend = TinkSecurePrefsBackend(sharedPrefs, aead = null)

        backend.putString("theme", "amoled")

        assertEquals("amoled", sharedPrefs.getString("plain_theme", null))
        assertFalse(sharedPrefs.contains(expectedStorageKey("theme")))
        assertTrue(backend.contains("theme"))
        assertEquals("amoled", backend.getString("theme", null))

        // Fresh instance reads persisted plain_ value
        val reopened = TinkSecurePrefsBackend(sharedPrefs, aead = null)
        assertTrue(reopened.contains("theme"))
        assertEquals("amoled", reopened.getString("theme", null))

        reopened.remove("theme")
        assertFalse(reopened.contains("theme"))
        assertFalse(sharedPrefs.contains("plain_theme"))
        assertEquals("system", reopened.getString("theme", "system"))
    }

    // --- Real Tink AEAD: Round-Trip, AAD Binding & Self-Healing ---

    @Test
    fun `real Tink AEAD encrypts under enc key and rejects cross-key ciphertext substitution via AAD with self-healing`() {
        val sharedPrefs = FakeSharedPreferences()
        val aead = newRealTinkAead()
        val backend = TinkSecurePrefsBackend(sharedPrefs, aead)

        backend.putString("sourceKey", "top-secret-payload")

        val sourceEncKey = expectedStorageKey("sourceKey")
        val targetEncKey = expectedStorageKey("targetKey")
        val rawCiphertext = sharedPrefs.getString(sourceEncKey, null)
        assertNotNull(rawCiphertext)
        assertNotEquals("top-secret-payload", rawCiphertext)
        assertFalse(rawCiphertext!!.contains("top-secret-payload"))

        // Copy valid ciphertext from sourceKey to targetKey (cross-key substitution attack)
        sharedPrefs.edit().putString(targetEncKey, rawCiphertext).apply()
        assertTrue(sharedPrefs.contains(targetEncKey))

        val reader = TinkSecurePrefsBackend(sharedPrefs, aead)
        // Decryption under targetKey must fail due to AAD mismatch, self-heal by deleting targetEncKey, and return defValue
        assertEquals("aad-fallback", reader.getString("targetKey", "aad-fallback"))
        assertFalse("Corrupted target enc_ key must be deleted on AAD failure", sharedPrefs.contains(targetEncKey))
        assertFalse(reader.contains("targetKey"))

        // Original key remains valid and readable
        assertEquals("top-secret-payload", reader.getString("sourceKey", null))
        assertTrue(reader.contains("sourceKey"))
    }

    @Test
    fun `self-heals corrupted Base64 entry by removing enc key and returning defValue`() {
        val sharedPrefs = FakeSharedPreferences()
        val aead = newRealTinkAead()
        val encKey = expectedStorageKey("corruptB64")
        sharedPrefs.edit().putString(encKey, "!!!not-valid-base64!!!").apply()

        val backend = TinkSecurePrefsBackend(sharedPrefs, aead)
        assertEquals("default-b64", backend.getString("corruptB64", "default-b64"))
        assertFalse("Corrupted Base64 enc_ key must be removed", sharedPrefs.contains(encKey))
        assertFalse(backend.contains("corruptB64"))
    }

    @Test
    fun `self-heals tampered ciphertext bytes by removing enc key and returning defValue`() {
        val sharedPrefs = FakeSharedPreferences()
        val aead = newRealTinkAead()
        val backend = TinkSecurePrefsBackend(sharedPrefs, aead)

        backend.putString("tamperMe", "authentic-value")
        val encKey = expectedStorageKey("tamperMe")
        val originalEncoded = sharedPrefs.getString(encKey, null)!!
        val bytes = Base64.getDecoder().decode(originalEncoded)
        // Flip last byte (inside AES-GCM authentication tag)
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
        val tamperedEncoded = Base64.getEncoder().encodeToString(bytes)
        sharedPrefs.edit().putString(encKey, tamperedEncoded).apply()

        // Reading even on the same backend instance detects rawEncoded mismatch against decodedCache,
        // fails Tink AEAD authentication, removes encKey, and returns defValue.
        assertEquals("default-tampered", backend.getString("tamperMe", "default-tampered"))
        assertFalse("Tampered enc_ key must be deleted", sharedPrefs.contains(encKey))
        assertFalse(backend.contains("tamperMe"))
    }

    // --- putString(key, null) & Typed Accessors ---

    @Test
    fun `putString with null delegates to remove for both Tink AEAD and aead null paths`() {
        val sharedPrefsAead = FakeSharedPreferences()
        val aeadBackend = TinkSecurePrefsBackend(sharedPrefsAead, newRealTinkAead())
        aeadBackend.putString("nullableKey", "present")
        assertTrue(aeadBackend.contains("nullableKey"))

        aeadBackend.putString("nullableKey", null)
        assertFalse(aeadBackend.contains("nullableKey"))
        assertFalse(sharedPrefsAead.contains(expectedStorageKey("nullableKey")))
        assertEquals("gone", aeadBackend.getString("nullableKey", "gone"))

        val sharedPrefsNull = FakeSharedPreferences()
        val nullAeadBackend = TinkSecurePrefsBackend(sharedPrefsNull, aead = null)
        nullAeadBackend.putString("githubToken", "tok_ram")
        nullAeadBackend.putString("theme", "dark")
        assertTrue(nullAeadBackend.contains("githubToken"))
        assertTrue(nullAeadBackend.contains("theme"))

        nullAeadBackend.putString("githubToken", null)
        nullAeadBackend.putString("theme", null)
        assertFalse(nullAeadBackend.contains("githubToken"))
        assertFalse(nullAeadBackend.contains("theme"))
        assertNull(nullAeadBackend.getString("githubToken", null))
        assertNull(nullAeadBackend.getString("theme", null))
        assertFalse(sharedPrefsNull.contains("plain_theme"))
    }

    @Test
    fun `typed accessors round-trip values with real Tink AEAD and fall back on missing or invalid strings`() {
        val sharedPrefs = FakeSharedPreferences()
        val aead = newRealTinkAead()
        val writer = TinkSecurePrefsBackend(sharedPrefs, aead)

        writer.putBoolean("flagTrue", true)
        writer.putBoolean("flagFalse", false)
        writer.putInt("intPos", 42)
        writer.putInt("intNeg", -1337)
        writer.putLong("longBig", 9_876_543_210L)

        // Invalid string representations for typed getters
        writer.putString("badBool", "yes")
        writer.putString("badInt", "not-an-int")
        writer.putString("badLong", "12.34")

        val reader = TinkSecurePrefsBackend(sharedPrefs, aead)

        // Valid round-trips (cold decrypt via real Tink AEAD)
        assertTrue(reader.getBoolean("flagTrue", false))
        assertFalse(reader.getBoolean("flagFalse", true))
        assertEquals(42, reader.getInt("intPos", 0))
        assertEquals(-1337, reader.getInt("intNeg", 0))
        assertEquals(9_876_543_210L, reader.getLong("longBig", 0L))

        // Missing keys return defValue
        assertTrue(reader.getBoolean("missingBool", true))
        assertFalse(reader.getBoolean("missingBool", false))
        assertEquals(77, reader.getInt("missingInt", 77))
        assertEquals(88L, reader.getLong("missingLong", 88L))

        // Invalid formats return defValue
        assertTrue(reader.getBoolean("badBool", true))
        assertFalse(reader.getBoolean("badBool", false))
        assertEquals(99, reader.getInt("badInt", 99))
        assertEquals(123456L, reader.getLong("badLong", 123456L))
    }

    // --- Legacy Migration (migrateLegacyKryptoPrefsIfNeeded) ---

    @Test
    fun `migrateLegacyKryptoPrefsIfNeeded migrates known keys protects existing values sets onboarding wipes legacy and is idempotent`() {
        val context = FakeContextWrapper()
        val targetPrefs = FakeSharedPreferences()
        val backend = TinkSecurePrefsBackend(targetPrefs, newRealTinkAead())

        // Pre-populate an existing value that must NOT be overwritten by legacy migration
        backend.putString("theme", "amoled-existing")

        val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, 0)
        legacyPrefs.edit()
            .putString("theme", "legacy-dark")
            .putBoolean("showSystemApps", true)
            .putInt("backgroundCheckIntervalHours", 12)
            .putString("githubToken", "ghp_legacy_token")
            .putString("unknownLegacyKey", "should-not-be-migrated")
            .apply()

        val legacyHybridPrefs = context.getSharedPreferences(LEGACY_HYBRID_PREFS_NAME, 0)
        legacyHybridPrefs.edit().putString("residual", "hybrid-data").apply()

        TinkSecurePrefsBackend.migrateLegacyKryptoPrefsIfNeeded(context, targetPrefs, backend)

        // Known legacy keys migrated into encrypted backend
        assertTrue(backend.getBoolean("showSystemApps", false))
        assertEquals(12, backend.getInt("backgroundCheckIntervalHours", 0))
        assertEquals("ghp_legacy_token", backend.getString("githubToken", null))

        // Existing backend value protected
        assertEquals("amoled-existing", backend.getString("theme", null))

        // Unknown key ignored
        assertFalse(backend.contains("unknownLegacyKey"))

        // Onboarding flag automatically set for upgraded users
        assertTrue(backend.getBoolean("hasCompletedOnboarding", false))

        // Legacy prefs cleared and deleted
        assertTrue(legacyPrefs.all.isEmpty())
        assertTrue(legacyHybridPrefs.all.isEmpty())
        assertTrue(context.deletedPrefsNames.contains(LEGACY_PREFS_NAME))
        assertTrue(context.deletedPrefsNames.contains(LEGACY_HYBRID_PREFS_NAME))

        // Migration marker recorded
        assertTrue(targetPrefs.getBoolean(MIGRATION_MARKER_KEY, false))

        // Idempotency: re-seeding legacy prefs and re-running migration must be a no-op
        legacyPrefs.edit().putString("gitlabToken", "glpat_after_marker").apply()
        TinkSecurePrefsBackend.migrateLegacyKryptoPrefsIfNeeded(context, targetPrefs, backend)

        assertFalse(backend.contains("gitlabToken"))
        assertEquals("glpat_after_marker", legacyPrefs.getString("gitlabToken", null))
    }

    @Test
    fun `migrateLegacyKryptoPrefsIfNeeded does not set onboarding when no keys migrated or onboarding already exists`() {
        // Case 1: Empty legacy prefs -> migratedAny == false -> hasCompletedOnboarding remains unset
        val emptyContext = FakeContextWrapper()
        val emptyTargetPrefs = FakeSharedPreferences()
        val emptyBackend = TinkSecurePrefsBackend(emptyTargetPrefs, newRealTinkAead())

        TinkSecurePrefsBackend.migrateLegacyKryptoPrefsIfNeeded(emptyContext, emptyTargetPrefs, emptyBackend)
        assertFalse(emptyBackend.contains("hasCompletedOnboarding"))
        assertTrue(emptyTargetPrefs.getBoolean(MIGRATION_MARKER_KEY, false))

        // Case 2: hasCompletedOnboarding explicitly false -> must not be overwritten
        val context = FakeContextWrapper()
        val targetPrefs = FakeSharedPreferences()
        val backend = TinkSecurePrefsBackend(targetPrefs, newRealTinkAead())
        backend.putBoolean("hasCompletedOnboarding", false)

        context.getSharedPreferences(LEGACY_PREFS_NAME, 0)
            .edit()
            .putString("theme", "dark")
            .apply()

        TinkSecurePrefsBackend.migrateLegacyKryptoPrefsIfNeeded(context, targetPrefs, backend)
        assertEquals("dark", backend.getString("theme", null))
        assertFalse(backend.getBoolean("hasCompletedOnboarding", true))
    }

    // --- Legacy AES-GCM Decryption (decryptLegacyAesGcm) ---

    @Test
    fun `decryptLegacyAesGcm decrypts valid payloads and rejects short invalid Base64 tampered tag and wrong key`() {
        val keyBytes = ByteArray(32) { i -> (i + 1).toByte() }
        val wrongKeyBytes = ByteArray(32) { i -> (0xFF - i).toByte() }
        val validKey = SecretKeySpec(keyBytes, "AES")
        val wrongKey = SecretKeySpec(wrongKeyBytes, "AES")
        val iv = ByteArray(12) { i -> (0xA0 + i).toByte() }

        // Valid payload (including UTF-8 characters)
        val expectedPlaintext = "legacy-secret-ÄÖÜ-🚀"
        val validPayload = encryptLegacyAesGcm(validKey, iv, expectedPlaintext)
        assertEquals(expectedPlaintext, TinkSecurePrefsBackend.decryptLegacyAesGcm(validKey, validPayload))

        // Empty plaintext is still valid (12-byte IV + 16-byte GCM tag = 28 bytes > 12)
        val emptyPayload = encryptLegacyAesGcm(validKey, iv, "")
        assertEquals("", TinkSecurePrefsBackend.decryptLegacyAesGcm(validKey, emptyPayload))

        // Short payloads (0, 11, and exactly 12 bytes) must return null
        assertNull(TinkSecurePrefsBackend.decryptLegacyAesGcm(validKey, Base64.getEncoder().encodeToString(ByteArray(0))))
        assertNull(TinkSecurePrefsBackend.decryptLegacyAesGcm(validKey, Base64.getEncoder().encodeToString(ByteArray(11))))
        assertNull(TinkSecurePrefsBackend.decryptLegacyAesGcm(validKey, Base64.getEncoder().encodeToString(ByteArray(12))))

        // Invalid Base64 must return null
        assertNull(TinkSecurePrefsBackend.decryptLegacyAesGcm(validKey, "not@valid#base64!"))

        // Tampered GCM authentication tag must return null
        val tamperedBytes = Base64.getDecoder().decode(validPayload)
        tamperedBytes[tamperedBytes.lastIndex] = (tamperedBytes[tamperedBytes.lastIndex].toInt() xor 0x01).toByte()
        val tamperedPayload = Base64.getEncoder().encodeToString(tamperedBytes)
        assertNull(TinkSecurePrefsBackend.decryptLegacyAesGcm(validKey, tamperedPayload))

        // Wrong AES-256 key must return null
        assertNull(TinkSecurePrefsBackend.decryptLegacyAesGcm(wrongKey, validPayload))
    }

    // --- Test Fakes ---

    private class FakeContextWrapper : ContextWrapper(null) {
        private val prefsByName = mutableMapOf<String, FakeSharedPreferences>()
        val deletedPrefsNames = mutableSetOf<String>()

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            prefsByName.getOrPut(name) { FakeSharedPreferences() }

        override fun deleteSharedPreferences(name: String): Boolean {
            deletedPrefsNames.add(name)
            prefsByName[name]?.edit()?.clear()?.apply()
            return true
        }
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            data[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) {
                    removals.remove(key)
                    pending[key] = value
                }
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) {
                    removals.remove(key)
                    pending[key] = values
                }
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) {
                    removals.remove(key)
                    pending[key] = value
                }
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) {
                    removals.remove(key)
                    pending[key] = value
                }
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) {
                    removals.remove(key)
                    pending[key] = value
                }
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) {
                    removals.remove(key)
                    pending[key] = value
                }
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) {
                    pending.remove(key)
                    removals.add(key)
                }
            }
            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                pending.clear()
                removals.clear()
            }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                pending.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}
