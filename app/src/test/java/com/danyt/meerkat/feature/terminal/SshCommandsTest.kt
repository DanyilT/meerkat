package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.core.shell.AppPlace
import com.danyt.meerkat.core.ssh.JschLibrary
import com.danyt.meerkat.core.ssh.KnownServer
import com.danyt.meerkat.core.ssh.SshBook
import com.danyt.meerkat.core.ssh.SshHost
import com.danyt.meerkat.core.ssh.SshKeyKind
import com.danyt.meerkat.core.ssh.SshSessions
import com.danyt.meerkat.core.ssh.SshStore
import com.danyt.meerkat.core.storage.ChosenFile
import com.danyt.meerkat.core.storage.OwnerNeededException
import com.danyt.meerkat.core.storage.SecretStore
import com.danyt.meerkat.core.storage.Sealer
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The parts of "ssh" and "ssh-keygen" that need no server. */
class SshCommandsTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Whether Android would want to see the owner first. */
    private var locked = false
    private val guarded = object : Sealer {
        override fun seal(plain: ByteArray) = if (locked) throw OwnerNeededException() else plain
        override fun open(sealed: ByteArray) = sealed
    }
    private val store by lazy {
        val secrets = SecretStore(File(folder.root, "secrets"), guarded, renewKey = {})
        SshStore(File(folder.root, "book"), NoSealer(), secrets)
    }
    private val library = JschLibrary()
    private var hasLock = true
    private val keygen by lazy { SshKeygenCommand(store, library) { hasLock } }

    // Never asked for a session in these tests.
    private val ssh by lazy { SshCommand(store, SshSessions({ error("No server here") }, {})) }
    private val desk by lazy { TestDesk(folder.root) }
    private val book: SshBook get() = store.book.value!!

    private fun keygen(vararg args: String, input: String? = null) =
        runBlocking { desk.run(keygen, *args, input = input) }

    private fun ssh(vararg args: String) = runBlocking { desk.run(ssh, *args) }

    @Test
    fun `a key is made, shown, renamed, and deleted`() {
        val made = keygen("-C", "Phone")
        assertEquals("Phone  Ed25519", made.first())
        val line = made.last()
        assertTrue(line, line.startsWith("ssh-ed25519 AAAA") && line.endsWith(" Phone"))
        assertEquals(listOf(line), keygen("-y", "phone"))
        assertTrue(keygen("-y", "phone", "--command").single().startsWith("mkdir -p ~/.ssh"))
        assertEquals("  " + book.keys.single().fingerprint, keygen("-l")[2])
        keygen("-c", "Phone", "-C", "Old phone")
        assertEquals("Old phone", book.keys.single().name)
        assertTrue(keygen("-y", "Phone").single().startsWith("There is no key called “Phone”."))
        desk.answers += listOf("n", "y")
        keygen("--delete", "Old phone")
        assertEquals(1, book.keys.size)
        keygen("--delete", "Old phone")
        assertEquals(0, book.keys.size)
        assertEquals(listOf("“dsa” does not fit here. It can be: ed25519, rsa."), keygen("-t", "dsa"))
    }

    @Test
    fun `a key needs a screen lock, and the owner`() {
        hasLock = false
        assertTrue(keygen().single().startsWith("Keys are protected by your screen lock"))
        hasLock = true
        locked = true
        desk.isOwner = false
        assertEquals(listOf("Not stored, because you did not confirm that it is you."), keygen("-C", "Phone"))
        assertEquals(0, book.keys.size)
    }

    @Test
    fun `a key comes from a file, with its passphrase`() {
        val key = library.createKey(SshKeyKind.Ed25519)
        assertEquals(listOf("No file was chosen."), keygen("-i"))
        desk.chosen = ChosenFile("id_ed25519", key.privateKey.clone())
        assertEquals("id_ed25519  Ed25519", keygen("-i").first())
        assertTrue("it is wiped", desk.chosen!!.bytes!!.all { it == 0.toByte() })
        desk.chosen = ChosenFile("id_ed25519", key.privateKey.clone())
        assertEquals("the same one is only there once", "id_ed25519  Ed25519", keygen("-i", "-C", "Other").first())
        assertEquals(1, book.keys.size)
        assertTrue(keygen("-i", input = "nonsense").first().startsWith("This is not a private key"))
    }

    @Test
    fun `a locked key asks for its passphrase`() {
        val program = File("/usr/bin/ssh-keygen")
        assumeTrue("needs ssh-keygen", program.canExecute())
        val file = File(folder.root, "locked")
        ProcessBuilder(program.path, "-q", "-t", "ed25519", "-N", "secret", "-f", file.path).start().waitFor()
        val locked = file.readText()
        desk.answers += listOf("wrong", "secret")
        val opened = keygen("-i", "-C", "Locked", input = locked)
        assertEquals("Locked  Ed25519", opened.first { it.startsWith("Locked") })
        assertEquals(listOf("Passphrase: (hidden)", "Passphrase: (hidden)"), desk.asked)
        desk.answers += listOf("1", "2", "3")
        assertEquals("Not imported.", keygen("-i", input = locked).last())
        assertTrue("three tries, and no more", desk.answers.isEmpty())
        desk.answers += null
        assertEquals("Not imported.", keygen("-i", input = locked).last())
    }

    @Test
    fun `a server is forgotten`(): Unit = runBlocking {
        val public = java.util.Base64.getEncoder().encodeToString(library.createKey(SshKeyKind.Ed25519).publicKey)
        store.trust(KnownServer("nas.lan", 22, public, since = 1))
        store.trust(KnownServer("nas.lan", 2222, public, since = 1))
        assertTrue("nas.lan:2222  Ed25519" in keygen("-l"))
        assertEquals("“nas.lan:2222” removed.", keygen("-R", "[nas.lan]:2222").first())
        assertEquals(1, book.servers.size)
        keygen("-R", "NAS.lan")
        assertEquals(0, book.servers.size)
        assertEquals(listOf("No server called “nas.lan” is known."), keygen("-R", "nas.lan"))
    }

    @Test
    fun `stored servers are listed, changed in the form, and deleted`(): Unit = runBlocking {
        assertTrue(ssh().single().startsWith("No servers are stored."))
        store.saveHost(SshHost("a", name = "NAS", host = "nas.lan", user = "me"))
        store.saveHost(SshHost("b", host = "10.0.0.1", user = "admin", port = 2222))
        assertEquals(listOf("NAS                  me@nas.lan", "admin@10.0.0.1:2222"), ssh())
        ssh("--edit", "nas")
        assertEquals(AppPlace.SshHost("a"), desk.opened)
        assertEquals("a name is needed", listOf("Which host? Give a name or an address."), ssh("--delete"))
        assertEquals(listOf("No server called “x” is stored."), ssh("--delete", "x"))
        desk.answers += listOf("no", "yes")
        ssh("--delete", "10.0.0.1")
        assertEquals(2, book.hosts.size)
        ssh("--delete", "10.0.0.1")
        assertEquals(listOf("NAS"), book.hosts.map { it.name })
        assertEquals(listOf("There is no session with “nas”."), ssh("--close", "nas"))
    }

    @Test
    fun `a name that can mean several is not guessed at`(): Unit = runBlocking {
        keygen("-C", "Phone")
        keygen("-C", "phone")
        assertTrue(keygen("-y", "Phone").single().startsWith("Several keys are called “Phone”."))
        val second = book.keys[1]
        assertEquals("by its fingerprint", listOf(second.line), keygen("-y", second.fingerprint))
        store.saveHost(SshHost("a", name = "nas", host = "10.0.0.5", user = "admin"))
        store.saveHost(SshHost("b", host = "nas", user = "root"))
        store.saveHost(SshHost("c", host = "10.0.0.5", user = "root"))
        ssh("--edit", "NAS")
        assertEquals("the name comes first", AppPlace.SshHost("a"), desk.opened)
        ssh("--edit", "root@nas")
        assertEquals(AppPlace.SshHost("b"), desk.opened)
        assertTrue(ssh("--edit", "10.0.0.5").single().startsWith("“10.0.0.5” can mean several."))
    }

    @Test
    fun `storing asks before it changes a server that is there`(): Unit = runBlocking {
        store.saveHost(SshHost("a", name = "Router", host = "10.0.0.1", user = "admin"))
        store.saveHost(SshHost("b", host = "10.0.0.7", user = "admin"))
        desk.answers += listOf("n", "n")
        val other = ssh("--save", "router", "root@10.0.0.2")
        assertEquals("Nothing was changed, and no session was opened.", other.last())
        assertEquals("“Router” is another server so far: admin@10.0.0.1", other.first())
        assertTrue("there is no password to forget", other.none { "password" in it })
        val renamed = ssh("--save", "Backup", "admin@10.0.0.1")
        assertTrue(renamed.first(), renamed.first().startsWith("This server is already saved as “Router”."))
        assertEquals(listOf("Router" to "10.0.0.1", "" to "10.0.0.7"), book.hosts.map { it.name to it.host })
        val unnamed = ssh("--save", " ", "admin@10.0.0.7").last()
        assertEquals("an empty name is none", "--save needs a value after it.", unnamed)
    }
}
