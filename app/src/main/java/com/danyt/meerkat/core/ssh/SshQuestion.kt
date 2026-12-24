package com.danyt.meerkat.core.ssh

import kotlinx.coroutines.CompletableDeferred

/** Something the user has to decide or type while a session logs in. The session waits for the [answer]. */
sealed class SshQuestion<T> {
    private val reply = CompletableDeferred<T>()

    /** Answers the question. Only the first answer counts. */
    fun answer(value: T) {
        reply.complete(value)
    }

    internal suspend fun await(): T = reply.await()

    /** Android's permission for devices on the local network is missing. The answer is whether it is there now. */
    class LocalAccess : SshQuestion<Boolean>()

    /**
     * Passwords and keys are only for the device's owner. The answer is whether they have confirmed that it is them,
     * which is Android's to check.
     */
    class Owner(val purpose: Purpose) : SshQuestion<Boolean>() {
        enum class Purpose { UseKey, UsePassword, SavePassword }
    }

    /**
     * Whether [server] is the right one. [before] is what the same address has shown up to now, or null for a server
     * that was never confirmed.
     */
    class Server(val server: KnownServer, val before: KnownServer?) : SshQuestion<Boolean>()

    /**
     * The password. A null answer gives up.
     *
     * @property refused the server did not let the user in with the last one.
     * @property askedMore the server has asked for more than the password, such as a code. If it refused, only the
     *   server knows which of them was wrong.
     * @property keyRefused the server did not take the key that was to be used.
     * @property canSave whether there is a place to keep it.
     */
    class Password(val refused: Boolean, val askedMore: Boolean, val keyRefused: Boolean, val canSave: Boolean) :
        SshQuestion<TypedPassword?>()

    /**
     * Questions of the server's own, such as for a code. The answers have the same order; null gives up.
     *
     * @property again the server has asked the same before, so it did not take the last answers.
     */
    class Fields(val title: String, val text: String, val questions: List<ShellQuestion>, val again: Boolean) :
        SshQuestion<List<String>?>()
}

/** @property save whether to keep it, if it is the right one. */
class TypedPassword(val password: String, val save: Boolean)
