package com.danyt.meerkat.core.ssh

import com.danyt.meerkat.core.storage.AesGcmSealer
import com.danyt.meerkat.core.storage.KeyLostException
import com.danyt.meerkat.core.storage.NoSuchSecretException
import com.danyt.meerkat.core.storage.OwnerNeededException
import com.danyt.meerkat.core.storage.Sealer
import com.danyt.meerkat.core.storage.SecretStore
import com.danyt.meerkat.core.storage.asOwner
import java.io.File
import java.io.IOException
import java.security.ProviderException
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Stands in for a key that Android guards: it can be locked, and thrown away. At first there is none. */
internal class FakeOwnerSealer : Sealer {
    private var inner: Sealer? = null
    var locked = false

    private fun guarded(use: (Sealer) -> ByteArray): ByteArray {
        val sealer = inner ?: throw KeyLostException()
        if (locked) throw OwnerNeededException()
        return use(sealer)
    }

    override fun seal(plain: ByteArray) = guarded { it.seal(plain) }
    override fun open(sealed: ByteArray) = guarded { it.open(sealed) }

    /** What Android does when the screen lock is removed. */
    fun loseKey() {
        inner = null
    }

    fun renewKey() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        inner = AesGcmSealer { key }
    }
}

internal class SshStoreTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val owner = FakeOwnerSealer()

    private fun store() = SshStore(
        file = File(folder.root, "ssh/book"),
        sealer = AesGcmSealer { key },
        secrets = SecretStore(File(folder.root, "ssh/secrets"), owner, owner::renewKey),
    )

    private val pair = JschLibrary().createKey(SshKeyKind.Ed25519)
    private val nas = SshHost("a1", name = "NAS", host = "nas.lan", port = 2222, user = "me", allowOutdated = true)
    private val sshKey = SshKey("k1", "Phone", encodeKey(pair.publicKey), createdAt = 5)

    @Test
    fun `everything comes back after a restart, and nothing is readable on disk`(): Unit = runBlocking {
        val first = store()
        first.saveHost(nas)
        first.saveKey(sshKey, pair.privateKey)
        first.saveHost(nas.copy(keyId = "k1"))
        first.savePassword(nas, "päss word")
        first.trust(KnownServer("nas.lan", 2222, encodeKey(pair.publicKey), since = 7))

        val again = store().load()
        assertEquals(first.book.value, again)
        assertEquals(nas.copy(keyId = "k1", hasPassword = true), again.hosts.single())
        assertEquals("päss word", store().password(nas))
        assertArrayEquals(pair.privateKey, store().privateKey("k1"))
        for (file in folder.root.walk().filter { it.isFile }) {
            val text = file.readText(Charsets.ISO_8859_1)
            for (word in listOf("nas", "word", "OPENSSH", "ssh-ed25519")) assertFalse("$file: $word", word in text)
        }
    }

    @Test
    fun `an edited host keeps its place and its password`(): Unit = runBlocking {
        val store = store()
        store.saveHost(nas)
        store.saveHost(SshHost("b2", host = "b", user = "x"))
        store.savePassword(nas, "p")
        store.saveHost(nas.copy(name = "Files", hasPassword = false))
        assertEquals(listOf("Files", "x@b"), store.load().hosts.map { it.label })
        assertTrue(store.load().hosts.first().hasPassword)
        store.forgetPassword("a1")
        assertFalse(store.load().hosts.first().hasPassword)
        assertThrows<NoSuchSecretException> { store.password(nas) }
        store.deleteHost("a1")
        assertEquals(listOf("b2"), store.load().hosts.map { it.id })
    }

    @Test
    fun `a host typed in once more is the stored one, unless something about it is different`() {
        val book = SshBook(hosts = listOf(SshHost("a0", host = "nas.lan", port = 2222, user = "root"), nas))
        val typed = nas.copy(id = "new", name = "", host = "NAS.lan.", hasPassword = false)
        assertEquals(nas, book.twinOf(typed))
        assertEquals(nas, book.twinOf(typed.copy(name = "NAS")))
        val others = listOf(
            typed.copy(name = "Backup"), typed.copy(host = "nas2.lan"), typed.copy(port = 22), typed.copy(user = "Me"),
            typed.copy(keyId = "k1"), typed.copy(allowOutdated = false),
        )
        others.forEach { assertNull(it.toString(), book.twinOf(it)) }
        // Of several copies, the one that can log in by itself. The form of a stored host is no copy.
        val withPassword = nas.copy(id = "a2", hasPassword = true)
        assertEquals(withPassword, book.copy(hosts = book.hosts + withPassword).twinOf(typed))
        assertNull(book.twinOf(nas.copy(name = "")))
    }

    @Test
    fun `a deleted key leaves its hosts with a password`(): Unit = runBlocking {
        val store = store()
        store.saveKey(sshKey, pair.privateKey)
        store.saveHost(nas.copy(keyId = "k1"))
        store.renameKey("k1", "Old phone")
        assertEquals("Old phone", store.load().keys.single().name)
        store.deleteKey("k1")
        assertEquals(SshBook(hosts = listOf(nas)), store.load())
        assertThrows<NoSuchSecretException> { store.privateKey("k1") }
    }

    @Test
    fun `a secret that is not there says nothing about the others`(): Unit = runBlocking {
        val store = store()
        store.saveHost(nas)
        store.savePassword(nas, "p")
        store.saveKey(sshKey, pair.privateKey)
        val before = store.load()
        assertThrows<NoSuchSecretException> { store.password(nas.copy(id = "gone")) }
        assertEquals(before, store.load())
        assertEquals("p", store.password(nas))
    }

    @Test
    fun `a password does not follow its host to another address or user`(): Unit = runBlocking {
        for (moved in listOf(nas.copy(host = "other.lan"), nas.copy(port = 22), nas.copy(user = "root"))) {
            val store = store()
            store.saveHost(nas)
            store.savePassword(nas, "p")
            store.saveHost(moved.copy(hasPassword = true))
            assertFalse(store.load().hosts.single().hasPassword)
            for (host in listOf(nas, moved)) assertThrows<NoSuchSecretException> { store.password(host) }
            // One for the old address that comes late, from a login that was going on.
            assertFalse(store.savePassword(nas, "late"))
            assertThrows<NoSuchSecretException> { store.password(moved) }
            store.deleteHost("a1")
            assertFalse("Not stored any more", store.savePassword(moved, "late"))
            assertEquals(emptyList<File>(), File(folder.root, "ssh/secrets").listFiles().orEmpty().toList())
        }
    }

    @Test
    fun `what cannot be read for the moment is not overwritten`(): Unit = runBlocking {
        store().saveHost(nas)
        var broken = true
        // The Android Keystore reports its troubles like this.
        val moody = AesGcmSealer { if (broken) throw ProviderException("Not now") else key }
        val secrets = SecretStore(File(folder.root, "ssh/secrets"), owner, owner::renewKey)
        val store = SshStore(File(folder.root, "ssh/book"), moody, secrets)
        assertThrows<IOException> { store.load() }
        assertThrows<IOException> { store.saveHost(SshHost("b2", host = "b", user = "x")) }
        assertNull(store.book.value)
        broken = false
        assertEquals(listOf(nas), store.load().hosts)
    }

    @Test
    fun `without its key every secret is gone, and new ones can be stored`(): Unit = runBlocking {
        val store = store()
        store.saveHost(nas)
        store.savePassword(nas, "p")
        store.saveKey(sshKey, pair.privateKey)
        store.saveHost(nas.copy(keyId = "k1"))
        owner.loseKey()
        assertThrows<KeyLostException> { store.password(nas) }
        assertEquals(SshBook(hosts = listOf(nas)), store.load())

        // Storing is the first to notice. The old ones must not stay as if they could still be used.
        store.saveKey(sshKey, pair.privateKey)
        owner.loseKey()
        store.savePassword(nas, "new")
        assertEquals(SshBook(hosts = listOf(nas.copy(hasPassword = true))), store.load())
        assertEquals("new", store.password(nas))
    }

    @Test
    fun `asks the owner as often as it takes, within reason`(): Unit = runBlocking {
        val store = store()
        store.saveHost(nas)
        store.savePassword(nas, "p")
        owner.locked = true
        var asked = 0
        val third = asOwner({ if (++asked == 3) owner.locked = false; true }) { store.password(nas) }
        assertEquals("p", third)
        owner.locked = true
        assertThrows<OwnerNeededException> { asOwner({ true }) { store.password(nas) } }
        assertNull(asOwner({ false }) { store.password(nas) })
    }

    @Test
    fun `a locked key changes nothing`(): Unit = runBlocking {
        val store = store()
        store.saveHost(nas)
        owner.locked = true
        assertThrows<OwnerNeededException> { store.savePassword(nas, "p") }
        assertEquals(listOf(nas), store.load().hosts)
    }

    @Test
    fun `a server has one key per address, however it is written`(): Unit = runBlocking {
        val store = store()
        val other = encodeKey(JschLibrary().createKey(SshKeyKind.Ed25519).publicKey)
        val first = KnownServer(KnownServer.serverName(" NAS.lan. "), 22, encodeKey(pair.publicKey), 1)
        store.trust(first)
        store.trust(first.copy(port = 2222))
        store.trust(first.copy(publicKey = other, since = 2))
        val servers = store.load().servers
        assertEquals(listOf(2222, 22), servers.map { it.port })
        assertEquals(other, servers.first { it.isAt("nas.LAN", 22) }.publicKey)
        store.forget(servers.first())
        assertEquals(1, store.load().servers.size)
    }

    @Test
    fun `a file that nobody can read any more is put aside`(): Unit = runBlocking {
        val file = File(folder.root, "ssh/book")
        for (text in listOf("short", "long enough to be sealed, but by whom?")) {
            file.parentFile!!.mkdirs()
            file.writeText(text)
            val store = store()
            assertEquals(SshBook(), store.load())
            store.saveHost(nas)
            assertEquals(listOf(nas), store().load().hosts)
            assertEquals(text, File(folder.root, "ssh/book.unreadable").readText())
        }
    }

    @Test
    fun `entries without their most important parts are left out`() {
        val public = encodeKey(pair.publicKey)
        val text = """{"version":1,"hosts":[{"id":"a"},{"id":"b","host":"h","port":99999},7,{"host":"x"}],
            "keys":[{"id":"k","public":"AAAA"},{"id":"l","public":"$public"}],
            "servers":[{"host":"h","public":"$public"},{"host":"h","port":22,"public":"$public"}]}"""
        val book = bookFromJson(text)
        assertEquals(listOf(SshHost("b", host = "h", port = 22)), book.hosts)
        assertEquals(listOf("l"), book.keys.map { it.id })
        assertEquals(1, book.servers.size)
        assertEquals(SshBook(), bookFromJson("{}"))
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            if (error !is T) throw error
            return
        }
        fail("Expected ${T::class.simpleName}")
    }
}
