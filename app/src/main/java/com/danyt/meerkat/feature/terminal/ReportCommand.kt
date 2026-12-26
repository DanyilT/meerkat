package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.reports.MAX_REPORT_BYTES
import com.danyt.meerkat.core.reports.MAX_REPORT_NAME
import com.danyt.meerkat.core.reports.MAX_REPORT_ROWS
import com.danyt.meerkat.core.reports.MAX_REPORT_TEXT
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportFormatException
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.contentHash
import com.danyt.meerkat.core.reports.fileName
import com.danyt.meerkat.core.reports.formatReportDate
import com.danyt.meerkat.core.reports.reportFromJson
import com.danyt.meerkat.core.reports.terminalReport
import com.danyt.meerkat.core.reports.toCsv
import com.danyt.meerkat.core.reports.toJson
import com.danyt.meerkat.core.reports.toText
import com.danyt.meerkat.core.reports.withinLimits
import com.danyt.meerkat.core.shell.AppPlace
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellPipe
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments
import com.danyt.meerkat.core.shell.misused
import com.danyt.meerkat.core.shell.readText
import java.io.IOException

/** "report": the saved reports, and what the last command printed as a new one, or as a file. */
class ReportCommand(private val store: ReportStore) : ShellCommand(
    name = "report",
    group = CommandGroup.Device,
    summary = R.string.shell_report,
    usage = listOf(
        "report",
        "report save title",
        "report show number",
        "report open number",
        "report rename number title",
        "report note number text",
        "report delete number",
        "report export number csv",
        "report export",
        "report import",
    ),
    about = R.string.shell_report_about,
    aliases = listOf("reports"),
) {
    /** The kinds of file a report can be exported as. */
    private enum class Format(val word: String, val type: String, val ending: String, val write: (Report) -> String) {
        Text("text", "text/plain", "txt", Report::toText),
        Csv("csv", "text/csv", "csv", Report::toCsv),
        Json("json", "application/json", "json", Report::toJson),
    }

    override suspend fun run(call: ShellCall): Int {
        // First of all, so that a mistake in this line does not cost the user what they want to keep.
        if (call.args.firstOrNull()?.lowercase() in KeepingLast) call.desk.keepLast()
        val words = call.arguments().rest
        store.load()
        val reports = store.reports.value.orEmpty()
        val rest = words.drop(1)
        when (words.firstOrNull()?.lowercase()) {
            null, "list" -> call.list(reports)
            "save" -> call.save(rest.joinToString(" "))
            "show" -> pick(reports, rest).toText().trimEnd().lines().forEach { call.line(it) }
            "open" -> call.show(AppPlace.Report(pick(reports, rest).id))
            // Without a text they only show what is there. An empty one, as "", takes it away.
            "rename" -> {
                val report = pick(reports, rest)
                val name = rest.drop(1).joinToString(" ").trim().within(MAX_REPORT_NAME)
                if (rest.size > 1) call.update(report.copy(name = name)) else call.say(report.displayTitle)
            }
            "note" -> {
                val report = pick(reports, rest)
                val note = rest.drop(1).joinToString(" ").trim().within(MAX_REPORT_TEXT)
                if (rest.size > 1) {
                    call.update(report.copy(description = note))
                } else {
                    call.say(report.description.ifEmpty { call.text(R.string.shell_settings_none) })
                }
            }
            "delete" -> call.delete(reports, rest)
            "export" -> return call.export(reports, rest)
            "import" -> return call.import()
            else -> throw misused(R.string.shell_too_many, words.first())
        }
        return ShellStatus.OK
    }

    private suspend fun ShellCall.list(reports: List<Report>) {
        if (reports.isEmpty()) {
            say(text(R.string.shell_report_none))
            return
        }
        val rows = reports.mapIndexed { index, report ->
            listOf(accent((index + 1).toString()), dim(formatReportDate(report.createdAt)), report.displayTitle)
        }
        table(rows, right = setOf(0))
    }

    private suspend fun ShellCall.save(title: String) {
        val report = reportOfOutput(title.trim().within(MAX_REPORT_NAME))
        if (report.contentHash() in store.hashes.value.saved) {
            say(text(R.string.report_duplicate_save_message))
            if (!agrees(text(R.string.action_save) + "?")) return
        }
        store(report)
        say(text(R.string.shell_report_saved, report.displayTitle))
    }

    /**
     * What the last command, or the one before this in a pipe, has found, as the table that its tool makes of it. When
     * it was only text, its lines are the report.
     */
    private suspend fun ShellCall.reportOfOutput(name: String = ""): Report {
        val piped = input
        val (output, isShort) = piped?.readPlain() ?: desk.lastOutput
        val found = if (piped != null) (piped as? ShellPipe)?.report else desk.lastReport
        if (found == null && output.isBlank()) throw ShellException(R.string.shell_report_nothing)
        // Without one when the user did not want it to be kept.
        val command = if (piped != null) desk.thisLine else desk.lastLine
        val origin = command?.let { text(R.string.shell_report_command) to it }
        if (found != null) return found.copy(name = name, details = found.details + listOfNotNull(origin))
        return terminalReport(
            resources = resources,
            kind = ReportKind.Terminal,
            title = command?.lineSequence()?.first() ?: text(R.string.feature_terminal_title),
            createdAt = System.currentTimeMillis(),
            details = listOfNotNull(text(R.string.report_tool) to text(R.string.feature_terminal_title), origin),
            lines = lastLines(output),
            isShort = isShort,
        ).copy(name = name)
    }

    /** The last lines of [text]: one more than a report can hold, which then says that it is not all. */
    private fun lastLines(text: String): List<String> {
        var from = text.length
        repeat(MAX_REPORT_ROWS + 1) {
            from = text.lastIndexOf('\n', from - 1)
            if (from < 0) return text.lines()
        }
        return text.substring(from + 1).lines()
    }

    private suspend fun store(report: Report) = orSay { store.save(report) }

    private suspend fun ShellCall.update(report: Report) {
        orSay { store.update(report) }
        say(text(R.string.shell_report_saved, report.displayTitle))
    }

    private suspend fun orSay(block: suspend () -> Unit) = try {
        block()
    } catch (_: IOException) {
        throw ShellException(R.string.report_save_failed_message)
    }

    private suspend fun ShellCall.delete(reports: List<Report>, words: List<String>) {
        if (words.singleOrNull()?.lowercase() == ALL) {
            val count = reports.size
            if (count == 0) throw ShellException(R.string.shell_report_none)
            line(resources.getQuantityString(R.plurals.reports_delete_all_message, count, count))
            if (agrees(text(R.string.reports_delete_all_title))) store.deleteAll()
            return
        }
        val report = pick(reports, words)
        if (words.size > 1) throw misused(R.string.shell_too_many, words[1])
        // By its name, as a number is easily mistaken for another.
        if (agrees(text(R.string.shell_delete, report.displayTitle))) store.delete(report.id)
    }

    /** Writes a report to a file: a saved one by its number, or else what the last command printed. */
    private suspend fun ShellCall.export(reports: List<Report>, words: List<String>): Int {
        fun formatOf(word: String) = Format.entries.firstOrNull { it.word.equals(word, ignoreCase = true) }
        val formats = words.mapNotNull(::formatOf)
        val others = words.filter { formatOf(it) == null }
        if (formats.size > 1 || others.size > 1) throw misused(R.string.shell_too_many, words.last())
        val format = formats.firstOrNull() ?: Format.Text
        val report = (if (others.isEmpty()) reportOfOutput() else pick(reports, others)).withinLimits()
        when (desk.saveFile("${report.fileName()}.${format.ending}", format.type, format.write(report))) {
            null -> {
                say(text(R.string.shell_report_not_exported))
                return ShellStatus.FAILED
            }
            false -> throw ShellException(R.string.report_export_failed)
            true -> {
                val hash = report.contentHash()
                val again = hash in store.hashes.value.exported
                store.markExported(hash)
                say(text(if (again) R.string.report_export_duplicate else R.string.report_export_note))
            }
        }
        return ShellStatus.OK
    }

    /** Takes a report back in that was exported as JSON: from a file, or from what is piped in. */
    private suspend fun ShellCall.import(): Int {
        val piped = input?.readText(MAX_REPORT_BYTES)
        val json = when {
            piped != null -> piped.text.takeUnless { piped.isShort }
            else -> {
                val file = desk.chooseFile(MAX_REPORT_BYTES)
                if (file == null) {
                    say(text(R.string.shell_report_not_imported))
                    return ShellStatus.FAILED
                }
                file.bytes?.decodeToString()
            }
        } ?: throw ShellException(R.string.reports_import_unreadable)
        val report = try {
            reportFromJson(json)
        } catch (_: ReportFormatException) {
            throw ShellException(R.string.reports_import_not_report)
        }
        // The same fingerprint almost certainly means the same report, but the user decides.
        if (report.contentHash() in store.hashes.value.saved) {
            say(text(R.string.report_duplicate_import_message, report.title))
            if (!agrees(text(R.string.reports_import) + "?")) return ShellStatus.FAILED
        }
        store(report)
        say(text(R.string.shell_report_saved, report.displayTitle))
        return ShellStatus.OK
    }

    private fun pick(reports: List<Report>, words: List<String>): Report {
        val number = words.firstOrNull() ?: throw misused(R.string.shell_report_which)
        return number.toIntOrNull()?.let { reports.getOrNull(it - 1) }
            ?: throw ShellException(R.string.shell_report_not_there, number)
    }

    /** This text, unless it has more than [most] characters. Then the command ends. */
    private fun String.within(most: Int): String =
        if (length <= most) this else throw ShellException(R.string.report_edit_too_long, length, most)

    override fun suggest(words: List<String>, known: KnownNames): List<String> = when {
        words.size == 1 -> listOf("save", "show", "open", "rename", "note", "delete", "export", "import")
        words[1] == "export" -> Format.entries.map { it.word }
        else -> emptyList()
    }

    private companion object {
        const val ALL = "all"

        /** What does something with the last output. */
        val KeepingLast = setOf("save", "export")
    }
}
