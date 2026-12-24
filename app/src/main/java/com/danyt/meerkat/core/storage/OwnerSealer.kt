package com.danyt.meerkat.core.storage

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.SecretKey

/** The device's owner has to confirm first, with a fingerprint, their face, or the screen lock. */
class OwnerNeededException(cause: Throwable? = null) : GeneralSecurityException("The owner has to confirm", cause)

/**
 * There is no key, or not any more. Android destroys it when the screen lock is removed, and everything it protected
 * is gone then.
 */
class KeyLostException(cause: Throwable? = null) : GeneralSecurityException("The key is gone", cause)

/**
 * Runs [block], which needs the device's owner. When that is all that is missing, [confirm] finds out whether they are
 * there, and [block] is tried again. Null when they did not confirm. When not even confirming several times is enough,
 * the last [OwnerNeededException] is passed on.
 */
suspend fun <T : Any> asOwner(confirm: suspend () -> Boolean, block: suspend () -> T): T? {
    repeat(OWNER_TRIES) {
        try {
            return block()
        } catch (_: OwnerNeededException) {
            if (!confirm()) return null
        }
    }
    return block()
}

/** A face that unlocks the screen may still not be enough for a key. The next try then takes the screen lock. */
private const val OWNER_TRIES = 3

/**
 * A [Sealer] for secrets such as passwords and private keys.
 *
 * Its key never leaves the Android Keystore, like that of [keystoreKey], and beyond that Android lets the app use it
 * only for the first [OWNER_SECONDS] seconds after the owner has unlocked the device or confirmed in the app that it is
 * them. Before that every call throws an [OwnerNeededException]. So a device that lies around unlocked does not give
 * the secrets away.
 *
 * Without a key, both calls throw a [KeyLostException]. They never make a new one by themselves: whoever keeps the
 * secrets has to know that the old ones are lost. [renewKey] does, and is also how to begin.
 */
class OwnerSealer(private val alias: String) : Sealer {

    override fun seal(plain: ByteArray): ByteArray = asOwner { it.seal(plain) }

    override fun open(sealed: ByteArray): ByteArray = asOwner { it.open(sealed) }

    /**
     * Makes a new key in place of the old one. Throws a [GeneralSecurityException] when that does not work, such as
     * without a screen lock.
     */
    fun renewKey() {
        keyStore().deleteEntry(alias)
        createKey()
    }

    private inline fun asOwner(block: (Sealer) -> ByteArray): ByteArray = try {
        block(AesGcmSealer { key() ?: throw KeyLostException() })
    } catch (error: UserNotAuthenticatedException) {
        throw OwnerNeededException(error)
    } catch (error: KeyPermanentlyInvalidatedException) {
        throw KeyLostException(error)
    } catch (error: UnrecoverableKeyException) {
        // With a cause it is only trouble in Android's key service, which passes. The key is still there.
        throw if (error.cause == null) KeyLostException(error) else error
    }

    private fun keyStore() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun key() = keyStore().getKey(alias, null) as? SecretKey

    private fun createKey() {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ways = KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
            spec.setUserAuthenticationParameters(OWNER_SECONDS, ways)
        } else {
            @Suppress("DEPRECATION") // The only way before Android 11.
            spec.setUserAuthenticationValidityDurationSeconds(OWNER_SECONDS)
        }
        createKeystoreKey(spec.build())
    }

    private companion object {
        /** Long enough for a slow device to use the key right after the owner confirmed, and not much longer. */
        const val OWNER_SECONDS = 10
    }
}
