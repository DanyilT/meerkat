package com.danyt.meerkat.core.ssh

import android.os.Build
import java.security.AlgorithmParametersSpi
import java.security.KeyPairGenerator
import java.security.Provider
import java.security.Security
import java.security.interfaces.ECPublicKey
import java.security.spec.AlgorithmParameterSpec
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.InvalidParameterSpecException

/**
 * Gives Android 7 the one part of its cryptography that JSch misses there: the numbers behind the name of a curve such
 * as "secp256r1". Without it no server with an ECDSA key can be reached. Android 8 and newer have it themselves.
 *
 * Android 7 knows the curves too, it only has no way to ask for them. But every key it makes says which numbers it is
 * made with.
 */
internal class NistCurves : AlgorithmParametersSpi() {
    private var curve: ECParameterSpec? = null

    override fun engineInit(specification: AlgorithmParameterSpec) {
        if (specification !is ECGenParameterSpec) throw InvalidParameterSpecException("Only curves by name")
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(specification) }
        curve = (generator.generateKeyPair().public as ECPublicKey).params
    }

    override fun <T : AlgorithmParameterSpec> engineGetParameterSpec(type: Class<T>): T {
        if (!type.isAssignableFrom(ECParameterSpec::class.java)) throw InvalidParameterSpecException("Not known")
        return requireNotNull(type.cast(curve))
    }

    // For parameters in files, which nobody asks this for.
    override fun engineInit(encoded: ByteArray) = throw UnsupportedOperationException()
    override fun engineInit(encoded: ByteArray, format: String?) = throw UnsupportedOperationException()
    override fun engineGetEncoded(): ByteArray = throw UnsupportedOperationException()
    override fun engineGetEncoded(format: String?): ByteArray = throw UnsupportedOperationException()
    override fun engineToString() = "Curve by name"

    /** Offers it to everything that asks Java for it. It comes last, after what the system has itself. */
    private class CurveProvider : Provider(NAME, 1.0, "Curves by name for Android 7") {
        init {
            putService(
                object : Service(this, "AlgorithmParameters", "EC", NistCurves::class.java.name, null, null) {
                    override fun newInstance(parameter: Any?) = NistCurves()
                },
            )
        }
    }

    companion object {
        private const val NAME = "MeerkatCurves"

        /** Fills the gap where there is one. */
        fun supplyIfMissing() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) Security.addProvider(CurveProvider())
        }
    }
}
