package com.danyt.meerkat.feature.terminal

import android.os.Build
import com.danyt.meerkat.R
import com.danyt.meerkat.core.shell.AppPlace
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellArguments
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellOption
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments
import com.danyt.meerkat.core.shell.misused
import com.danyt.meerkat.core.shell.readText
import com.danyt.meerkat.core.ssh.KnownServer
import com.danyt.meerkat.core.ssh.MAX_KEY_BYTES
import com.danyt.meerkat.core.ssh.MAX_SSH_NAME
import com.danyt.meerkat.core.ssh.SSH_PORT
import com.danyt.meerkat.core.ssh.SshBook
import com.danyt.meerkat.core.ssh.SshHost
import com.danyt.meerkat.core.ssh.SshKey
import com.danyt.meerkat.core.ssh.SshKeyException
import com.danyt.meerkat.core.ssh.SshKeyKind
import com.danyt.meerkat.core.ssh.SshKeyPair
import com.danyt.meerkat.core.ssh.SshLibrary
import com.danyt.meerkat.core.ssh.SshPhase
import com.danyt.meerkat.core.ssh.SshSession
import com.danyt.meerkat.core.ssh.SshSessions
import com.danyt.meerkat.core.ssh.SshState
import com.danyt.meerkat.core.ssh.SshStore
import com.danyt.meerkat.core.ssh.TypedServer
import com.danyt.meerkat.core.ssh.addKey
import com.danyt.meerkat.core.ssh.authorizeCommand
import com.danyt.meerkat.core.ssh.parseTypedServer
import com.danyt.meerkat.core.ssh.sshAddress
import com.danyt.meerkat.core.ssh.takeKey
import com.danyt.meerkat.core.text.message
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID

/**
 * "ssh": opens a session in the SSH tool, where it goes on in the background. Without a server, it lists those that are
 * stored and the open sessions.
 */
class SshCommand(private val store: SshStore, private val sessions: SshSessions) : ShellCommand(
    name = "ssh",
    group = CommandGroup.Connections,
    summary = R.string.shell_ssh,
    usage = listOf("ssh", "ssh user@host", "ssh name", "ssh --save name user@host", "ssh --edit name"),
    about = R.string.shell_ssh_about,
    options = listOf(Port, User, Key, Old, Save, Edit, Delete, Close),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        val book = store.read()
        val typed = arguments.rest.joinToString(" ")
        val manages = arguments.has(Close) || arguments.has(Edit) || arguments.has(Delete)
        if (manages && typed.isEmpty()) throw misused(R.string.shell_no_host)
        when {
            arguments.has(Close) -> {
                val session = sessionOf(typed)
                sessions.close(session)
                call.say(call.text(R.string.shell_ssh_closed, session.state.value.host.label))
            }
            arguments.has(Edit) -> call.show(AppPlace.SshHost(book.stored(typed).id))
            arguments.has(Delete) -> {
                val host = book.stored(typed)
                call.say(call.text(R.string.ssh_delete_message))
                if (call.agrees(call.text(R.string.shell_delete, host.label))) storing { store.deleteHost(host.id) }
            }
            typed.isEmpty() -> call.list(book)
            else -> call.connect(typed, arguments, book)
        }
        return ShellStatus.OK
    }

    /** The session with the server that is called [typed]: the one that is open, or else the last one that has ended. */
    private fun sessionOf(typed: String): SshSession {
        val found = called(sessions.all.value, typed) { it.state.value.host }
        if (found.isEmpty()) throw ShellException(R.string.shell_ssh_no_session, typed)
        if (found.distinctBy { it.state.value.host.address }.size > 1) {
            throw ShellException(R.string.shell_ssh_several, typed)
        }
        return found.lastOrNull { it.state.value.isActive } ?: found.last()
    }

    private suspend fun ShellCall.list(book: SshBook) {
        val open = sessions.all.value.map { it.state.value }
        if (book.hosts.isEmpty() && open.isEmpty()) throw misused(R.string.shell_ssh_none)
        val stored = book.hosts.map { host ->
            val session = open.lastOrNull { it.host.id == host.id }
            val address = if (host.name.isBlank()) "" else dim(host.address)
            listOf(host.label, address, session?.let { status(it) }.orEmpty())
        }
        // Those that were typed in without being stored.
        val others = open.filter { state -> book.hosts.none { it.id == state.host.id } }
            .map { listOf(it.host.label, "", status(it)) }
        table(stored + others)
    }

    /** Where a session stands, in a word or two. */
    private fun ShellCall.status(state: SshState): String = when {
        state.phase == SshPhase.Ended -> dim(text(R.string.ssh_status_ended))
        state.question != null -> accent(text(R.string.ssh_status_waiting))
        state.phase == SshPhase.Connecting -> dim(text(R.string.ssh_status_connecting))
        else -> good(text(R.string.shell_ssh_open))
    }

    private suspend fun ShellCall.connect(typed: String, arguments: ShellArguments, book: SshBook) {
        val named = book.hosts.firstOrNull { it.name.equals(typed, ignoreCase = true) }
        if (named == null && arguments.rest.size > 1) throw ShellException(R.string.shell_ssh_no_command)
        val port = arguments.value(Port)?.let(::portOf)
        val user = arguments.value(User)
        val key = arguments.value(Key)?.let { book.key(it) }
        val old = arguments.has(Old)
        val isAsStored = named != null && (port == null || port == named.port) &&
            (user == null || user == named.user) && (key == null || key.id == named.keyId) &&
            (!old || named.allowOutdated)
        val host = when {
            isAsStored -> named
            // The same server, but another port, user, or key than it is stored with.
            named != null -> {
                val server = TypedServer(named.host, named.user, named.port)
                hostOf(server, user, port, key?.id ?: named.keyId, book, old || named.allowOutdated)
            }
            else -> hostOf(parseTypedServer(typed), user, port, key?.id, book, old)
        }.let { host -> arguments.value(Save)?.let { save(host, it, book) } ?: host }
        // The one that is open already, if there is one. After "--save" it can be another server under the same id.
        val open = sessions.all.value.lastOrNull {
            it.state.value.run { isActive && this.host.id == host.id && this.host.address == host.address }
        }
        val session: SshSession = open ?: sessions.open(host)
        say(text(R.string.shell_ssh_opened, host.label))
        desk.open(AppPlace.SshSession(session.id))
    }

    /**
     * The server that was [typed]: a stored one if it is the same, with its key or password, and else a new one.
     *
     * @param allowOutdated whether it may use old encryption, as the user allows it now or has done before.
     */
    private suspend fun ShellCall.hostOf(
        typed: TypedServer,
        user: String?,
        port: Int?,
        keyId: String?,
        book: SshBook,
        allowOutdated: Boolean,
    ): SshHost {
        val wantedPort = port ?: typed.port
        val wantedUser = user ?: typed.user
        book.hosts.firstOrNull {
            it.host.equals(typed.host, ignoreCase = true) && (wantedPort == null || it.port == wantedPort) &&
                (wantedUser == null || it.user == wantedUser) && (keyId == null || it.keyId == keyId) &&
                (!allowOutdated || it.allowOutdated)
        }?.let { return it }
        val name = wantedUser ?: desk.readLine(text(R.string.ssh_user) + ": ")?.trim()
        if (name.isNullOrEmpty()) throw misused(R.string.shell_ssh_no_user)
        return SshHost(
            id = UUID.randomUUID().toString(),
            host = typed.host,
            port = wantedPort ?: SSH_PORT,
            user = name,
            keyId = keyId,
            allowOutdated = allowOutdated,
        )
    }

    /**
     * Stores [host] as [name], and returns it as it is stored. Asks first when that changes a server that is stored
     * already: another one that has this name, or this one under another name.
     */
    private suspend fun ShellCall.save(host: SshHost, name: String, book: SshBook): SshHost {
        val title = name.trim().take(MAX_SSH_NAME)
        if (title.isEmpty()) throw misused(R.string.shell_missing_value, Save.names.first())
        val before = book.hosts.firstOrNull { it.name.equals(title, ignoreCase = true) }
        val known = book.hosts.firstOrNull { it.id == host.id }
        val question = when {
            before != null && before.address != host.address ->
                text(R.string.shell_ssh_replace, before.name, before.address)
            before == null && known != null && known.name.isNotEmpty() ->
                text(R.string.shell_ssh_rename, known.name, title)
            else -> null
        }
        if (question != null) {
            say(question)
            if (before?.hasPassword == true) say(text(R.string.shell_ssh_password))
            if (!agrees(text(R.string.shell_ssh_change))) throw ShellException(R.string.shell_ssh_not_saved)
        }
        val stored = host.copy(id = before?.id ?: host.id, name = title)
        storing { store.saveHost(stored) }
        say(text(R.string.shell_report_saved, stored.label))
        return store.read().hosts.firstOrNull { it.id == stored.id } ?: stored
    }

    override fun suggest(words: List<String>, known: KnownNames) = known.servers + known.hosts

    private companion object {
        val Port = ShellOption("-p", value = "port", about = R.string.shell_ssh_port)
        val User = ShellOption("-l", value = "user", about = R.string.shell_ssh_user)
        val Key = ShellOption("-i", value = "key", about = R.string.shell_ssh_key)
        val Old = ShellOption("--old", about = R.string.shell_ssh_old)
        val Save = ShellOption("--save", value = "name", about = R.string.shell_ssh_save)
        val Edit = ShellOption("--edit", about = R.string.shell_ssh_edit)
        val Delete = ShellOption("--delete", about = R.string.shell_ssh_delete)
        val Close = ShellOption("--close", about = R.string.shell_ssh_close)
    }
}

/**
 * "ssh-keygen": the user's keys, and the servers they have confirmed. The options are those of the program of that
 * name, as far as it has them.
 *
 * @param hasScreenLock whether the device has one. Without it, Android protects no key.
 */
class SshKeygenCommand(
    private val store: SshStore,
    private val library: SshLibrary,
    private val hasScreenLock: () -> Boolean,
) : ShellCommand(
    name = "ssh-keygen",
    group = CommandGroup.Connections,
    summary = R.string.shell_keygen,
    usage = listOf(
        "ssh-keygen",
        "ssh-keygen -t rsa -C name",
        "ssh-keygen -l",
        "ssh-keygen -y name",
        "ssh-keygen -i",
        "ssh-keygen -c name -C new",
        "ssh-keygen -R host",
    ),
    about = R.string.shell_keygen_about,
    options = listOf(Kind, Name, ListAll, Show, AsCommand, Import, Rename, Delete, Forget),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        arguments.atMost(0)
        val book = store.read()
        val name = arguments.value(Name)?.trim()?.take(MAX_SSH_NAME)
        val shown = arguments.value(Show)
        val renamed = arguments.value(Rename)
        val deleted = arguments.value(Delete)
        val forgotten = arguments.value(Forget)
        when {
            arguments.has(ListAll) -> call.list(book)
            shown != null -> book.key(shown).line.let {
                call.line(if (arguments.has(AsCommand)) authorizeCommand(it) else it)
            }
            renamed != null -> {
                if (name.isNullOrEmpty()) throw misused(R.string.shell_missing_value, Name.names.first())
                storing { store.renameKey(book.key(renamed).id, name) }
            }
            deleted != null -> {
                val key = book.key(deleted)
                call.line(key.fingerprint)
                call.say(call.text(R.string.ssh_key_delete_message))
                if (call.agrees(call.text(R.string.shell_delete, key.name))) storing { store.deleteKey(key.id) }
            }
            forgotten != null -> call.forget(forgotten, book)
            else -> call.add(arguments, name, book)
        }
        return ShellStatus.OK
    }

    private suspend fun ShellCall.list(book: SshBook) {
        line(dim(text(R.string.ssh_keys_yours)))
        if (book.keys.isEmpty()) line(text(R.string.ssh_keys_empty))
        book.keys.forEach { key ->
            line("${bold(key.name)}  ${key.kind}")
            line("  " + key.fingerprint)
        }
        line()
        line(dim(text(R.string.ssh_servers)))
        if (book.servers.isEmpty()) line(text(R.string.ssh_servers_empty))
        book.servers.forEach { server ->
            line("${bold(sshAddress("", server.host, server.port))}  ${server.kind}")
            line("  " + server.fingerprint)
        }
    }

    /** Makes a new key, or takes one from a file. */
    private suspend fun ShellCall.add(arguments: ShellArguments, name: String?, book: SshBook) {
        if (!hasScreenLock()) throw ShellException(R.string.ssh_keys_need_lock)
        var title = name
        val pair = if (arguments.has(Import)) {
            val piped = input?.readText(MAX_KEY_BYTES)?.text?.encodeToByteArray()
            val file = if (piped == null) desk.chooseFile(MAX_KEY_BYTES) else null
            if (piped == null && file == null) throw ShellException(R.string.shell_keygen_no_file)
            title = title ?: file?.name
            read(piped ?: file?.bytes ?: throw ShellException(R.string.ssh_key_not_a_key))
        } else {
            val kind = when (val typed = arguments.value(Kind)?.lowercase()) {
                null, "ed25519" -> SshKeyKind.Ed25519
                "rsa" -> SshKeyKind.Rsa
                else -> throw misused(R.string.shell_settings_bad, typed, "ed25519, rsa")
            }
            progress(text(R.string.ssh_key_working))
            stoppable { library.createKey(kind) }.also { progress(null) }
        }
        val key = try {
            store.addKey(title.orEmpty().ifEmpty { Build.MODEL }.take(MAX_SSH_NAME), pair) {
                desk.confirmOwner(text(R.string.ssh_owner_store), text(R.string.ssh_owner_store_about))
            } ?: throw ShellException(R.string.shell_keygen_not_confirmed)
        } catch (_: IOException) {
            throw ShellException(R.string.ssh_store_failed)
        } catch (_: GeneralSecurityException) {
            throw ShellException(R.string.ssh_store_failed)
        }
        // While it was stored, Android turned out to have destroyed the key to all earlier ones.
        if (!store.read().keys.containsAll(book.keys)) say(text(R.string.ssh_secret_lost), ::bad)
        printNew(key)
    }

    private suspend fun ShellCall.printNew(key: SshKey) {
        line("${bold(key.name)}  ${key.kind}")
        line("  " + key.fingerprint)
        line()
        say(text(R.string.shell_keygen_public), ::dim)
        line(key.line)
    }

    /** Reads the private key in [file], which is wiped. Asks for its passphrase when it has one. */
    private suspend fun ShellCall.read(file: ByteArray): SshKeyPair {
        var passphrase = ""
        var asked = 0
        try {
            while (true) {
                try {
                    // A copy, because what is handed over gets wiped.
                    return library.takeKey(file.clone(), passphrase)
                } catch (error: SshKeyException) {
                    val isLocked = error.problem == SshKeyException.Problem.NeedsPassphrase ||
                        error.problem == SshKeyException.Problem.WrongPassphrase
                    say(text(error.problem.message))
                    if (!isLocked || asked++ == PASSPHRASE_TRIES) break
                    passphrase = desk.readLine(text(R.string.ssh_key_passphrase) + ": ", hidden = true) ?: break
                }
            }
        } finally {
            file.fill(0)
        }
        throw ShellException(R.string.shell_keygen_not_imported)
    }

    /** Forgets the key of the server at [typed], such as "192.168.1.10" or "[192.168.1.10]:2222". */
    private suspend fun ShellCall.forget(typed: String, book: SshBook) {
        val server = parseTypedServer(typed)
        val host = KnownServer.serverName(server.host)
        val known = book.servers.filter { it.host == host && (server.port == null || it.port == server.port) }
        if (known.isEmpty()) throw ShellException(R.string.shell_keygen_no_server, typed)
        storing { known.forEach { store.forget(it) } }
        known.forEach { say(text(R.string.shell_removed, sshAddress("", it.host, it.port))) }
        say(text(R.string.ssh_server_forget_message), ::dim)
    }

    private companion object {
        val Kind = ShellOption("-t", value = "type", about = R.string.shell_keygen_type)
        val Name = ShellOption("-C", value = "name", about = R.string.shell_keygen_name)
        val ListAll = ShellOption("-l", about = R.string.shell_keygen_list)
        val Show = ShellOption("-y", value = "name", about = R.string.shell_keygen_show)
        val AsCommand = ShellOption("--command", about = R.string.shell_keygen_command)
        val Import = ShellOption("-i", about = R.string.shell_keygen_import)
        val Rename = ShellOption("-c", value = "name", about = R.string.shell_keygen_rename)
        val Delete = ShellOption("--delete", value = "name", about = R.string.shell_keygen_delete)
        val Forget = ShellOption("-R", value = "host", about = R.string.shell_keygen_forget)
        const val PASSPHRASE_TRIES = 3
    }
}

private suspend fun SshStore.read(): SshBook = try {
    load()
} catch (_: IOException) {
    throw ShellException(R.string.ssh_load_failed)
}

/** Runs [block], which stores something. Ends the command with a message when that does not work. */
private suspend fun storing(block: suspend () -> Unit) = try {
    block()
} catch (_: IOException) {
    throw ShellException(R.string.ssh_store_failed)
}

/**
 * Those of [all] that are called [typed]: by the name of their server, or else by its whole address, or else by the host
 * alone.
 */
private fun <T> called(all: List<T>, typed: String, server: (T) -> SshHost): List<T> {
    val ways = listOf<(SshHost) -> String>({ it.name }, { it.address }, { it.host })
    return ways.firstNotNullOfOrNull { way ->
        all.filter { way(server(it)).equals(typed, ignoreCase = true) }.ifEmpty { null }
    }.orEmpty()
}

/** The stored server that is called [typed]. Ends the command when there is none, or when it can mean several. */
private fun SshBook.stored(typed: String): SshHost {
    val found = called(hosts, typed) { it }
    if (found.size > 1) throw ShellException(R.string.shell_ssh_several, typed)
    return found.firstOrNull() ?: throw ShellException(R.string.shell_ssh_not_stored, typed)
}

/** The key that is called [name], or has it as its fingerprint. Ends the command when there is none, or several. */
private fun SshBook.key(name: String): SshKey {
    keys.firstOrNull { it.fingerprint == name }?.let { return it }
    val called = keys.filter { it.name.equals(name, ignoreCase = true) }
    if (called.size > 1) throw ShellException(R.string.shell_keygen_several, name)
    return called.firstOrNull() ?: throw ShellException(R.string.shell_ssh_no_key, name)
}
