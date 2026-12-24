package com.danyt.meerkat.core.ssh

import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue

/**
 * The computer's own OpenSSH server, started for one test on a free port of 127.0.0.1. It lets in only the keys the
 * test makes, and runs [SHELL], a small script, instead of the user's shell. Tests are skipped where there is none.
 */
internal class LocalSshServer(private val folder: File, vararg settings: String) : AutoCloseable {
    val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
    val user: String = System.getProperty("user.name")
    private val log = File(folder, "log")
    private val pid = File(folder, "pid")
    private val process: Process

    init {
        assumeTrue("No OpenSSH server here", Sshd.canExecute() && Keygen.canExecute())
        val shell = File(folder, "shell.sh").apply { writeText(SHELL) }
        val config = File(folder, "config")
        config.writeText(
            """
            Port $port
            ListenAddress 127.0.0.1
            HostKey ${makeKey("server", "ed25519")}
            HostKey ${makeKey("server_rsa", "rsa")}
            PidFile $pid
            AuthorizedKeysFile ${File(folder, "authorized")}
            StrictModes no
            UsePAM no
            PasswordAuthentication no
            KbdInteractiveAuthentication no
            ForceCommand /bin/sh $shell
            """.trimIndent() + settings.joinToString("", prefix = "\n") { "$it\n" },
        )
        process = ProcessBuilder(Sshd.path, "-D", "-e", "-f", config.path).redirectErrorStream(true)
            .redirectOutput(log).start()
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!log.readText().contains("Server listening")) {
            check(process.isAlive && System.nanoTime() < until) { "sshd did not start: ${log.readText()}" }
            Thread.sleep(20)
        }
    }

    /** Makes a key with ssh-keygen, in the file of that [name]. */
    fun makeKey(name: String, type: String, vararg options: String): File {
        val file = File(folder, name)
        val made = ProcessBuilder(
            Keygen.path, "-q", "-t", type, *options, *(if ("-N" in options) emptyArray() else arrayOf("-N", "")),
            "-f", file.path,
        ).redirectErrorStream(true).start()
        val said = made.inputStream.readBytes().toString(Charsets.UTF_8)
        check(made.waitFor() == 0) { said }
        return file
    }

    /** What ssh-keygen says the fingerprint of a public key is. */
    fun fingerprint(file: File): String =
        ProcessBuilder(Keygen.path, "-lf", "$file.pub").start().inputStream.readBytes().toString(Charsets.UTF_8)
            .split(' ')[1]

    fun letIn(line: String) = File(folder, "authorized").appendText(line + "\n")

    fun connect() = Socket().also { it.connect(InetSocketAddress("127.0.0.1", port), 5_000) }

    /** Ends the server and its connections, each of which is a process of its own. */
    override fun close() {
        if (process.isAlive) ProcessBuilder("pkill", "-P", pid.readText().trim()).start().waitFor()
        process.destroy()
        process.waitFor(5, TimeUnit.SECONDS)
    }

    companion object {
        private val Sshd = File("/usr/sbin/sshd")
        private val Keygen = File("/usr/bin/ssh-keygen")

        /** Answers a few commands, so that a test can tell what arrived. */
        private val SHELL = """
            stty -echo
            echo "ready ${'$'}TERM"
            while IFS= read -r line; do
              case "${'$'}line" in
                size) stty size ;;
                exit*) exit "${'$'}{line#exit }" ;;
                lots)
                  i=0
                  while [ ${'$'}i -lt 20000 ]; do echo "line ${'$'}i of many, many lines"; i=${'$'}((i+1)); done
                  echo done ;;
                die) kill -TERM ${'$'}${'$'} ;;
                "") ;;
                *) echo "you said ${'$'}line" ;;
              esac
            done
        """.trimIndent() + "\n"
    }
}
