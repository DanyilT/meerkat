package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.reports.Imported
import com.danyt.meerkat.core.reports.MAX_REPORT_BYTES
import com.danyt.meerkat.core.reports.MAX_REPORT_NAME
import com.danyt.meerkat.core.reports.MAX_REPORT_ROWS
import com.danyt.meerkat.core.reports.MAX_REPORT_TEXT
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportFormat
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.SavedReport
import com.danyt.meerkat.core.reports.canComeBack
import com.danyt.meerkat.core.reports.contentHash
import com.danyt.meerkat.core.reports.exportable
import com.danyt.meerkat.core.reports.formatReportDate
import com.danyt.meerkat.core.reports.import
import com.danyt.meerkat.core.reports.keep
import com.danyt.meerkat.core.reports.reportFile
import com.danyt.meerkat.core.reports.terminalReport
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
        "report delete number ...",
        "report export number ... csv",
        "report export",
        "report import",
    ),
    about = R.string.shell_report_about,
    aliases = listOf("reports"),
) {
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
            "show" -> read(pick(reports, rest)).toText().trimEnd().lines().forEach { call.line(it) }
            "open" -> call.show(AppPlace.Report(pick(reports, rest).id))
            // Without a text they only show what is there. An empty one, as "", takes it away.
            "rename" -> {
                val report = pick(reports, rest)
                val name = rest.drop(1).joinToString(" ").trim().within(MAX_REPORT_NAME)
                if (rest.size > 1) call.describe(report.copy(name = name)) else call.say(report.displayTitle)
            }
            "note" -> {
                val report = pick(reports, rest)
                val note = rest.drop(1).joinToString(" ").trim().within(MAX_REPORT_TEXT)
                if (rest.size > 1) {
                    call.describe(report.copy(description = note))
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

    private suspend fun ShellCall.list(reports: List<SavedReport>) {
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
        val saved = orSay { store.save(report) }
        say(text(R.string.shell_report_saved, saved.displayTitle))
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

    private suspend fun read(report: SavedReport): Report =
        store.read(report.id) ?: throw ShellException(R.string.report_missing)

    /** Keeps the title and the note that [report] has now. */
    private suspend fun ShellCall.describe(report: SavedReport) {
        orSay { store.describe(report.id, report.name, report.description) }
        say(text(R.string.shell_report_saved, report.displayTitle))
    }

    private suspend fun <T> orSay(block: suspend () -> T): T = try {
        block()
    } catch (_: IOException) {
        throw ShellException(R.string.report_save_failed_message)
    }

    private suspend fun ShellCall.delete(reports: List<SavedReport>, words: List<String>) {
        if (words.singleOrNull()?.lowercase() == ALL) {
            val count = reports.size
            if (count == 0) throw ShellException(R.string.shell_report_none)
            line(resources.getQuantityString(R.plurals.reports_delete_all_message, count, count))
            if (agrees(text(R.string.reports_delete_all_title))) store.deleteAll()
            return
        }
        val chosen = pickAll(reports, words)
        // By their names, as a number is easily mistaken for another.
        val question = if (chosen.size == 1) {
            text(R.string.shell_delete, chosen.single().displayTitle)
        } else {
            chosen.forEach { line("  " + it.displayTitle) }
            text(R.string.reports_delete_several, chosen.size)
        }
        if (agrees(question)) store.delete(chosen.map { it.id })
    }

    /** Writes reports to a file: saved ones by their numbers, or else what the last command printed. */
    private suspend fun ShellCall.export(reports: List<SavedReport>, words: List<String>): Int {
        fun formatOf(word: String) = ReportFormat.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
        val formats = words.mapNotNull(::formatOf)
        val numbers = words.filter { formatOf(it) == null }
        if (formats.size > 1) throw misused(R.string.shell_too_many, words.last())
        val chosen = when {
            numbers.isEmpty() -> listOf(reportOfOutput().withinLimits().exportable())
            numbers.singleOrNull()?.lowercase() == ALL ->
                reports.ifEmpty { throw ShellException(R.string.shell_report_none) }.map(store::exportable)
            else -> pickAll(reports, numbers).map(store::exportable)
        }
        val format = formats.firstOrNull() ?: ReportFormat.Text
        val file = reportFile(chosen, format)
        when (desk.saveFile(file.name, file.type, file.write)) {
            null -> {
                say(text(R.string.shell_report_not_exported))
                return ShellStatus.FAILED
            }
            false -> throw ShellException(R.string.report_export_failed)
            true -> {
                val hashes = chosen.map { it.hash }
                val again = chosen.size == 1 && hashes.single() in store.hashes.value.exported
                store.markExported(hashes)
                say(text(if (again) R.string.report_export_duplicate else R.string.report_export_note))
                if (format == ReportFormat.Json && !canComeBack(chosen)) say(text(R.string.reports_export_json_large))
            }
        }
        return ShellStatus.OK
    }

    /** Takes reports back in that were exported as JSON: from a file, or from what is piped in. */
    private suspend fun ShellCall.import(): Int {
        val piped = input?.readText(MAX_REPORT_BYTES)
        val result = when {
            piped == null -> try {
                desk.readFile { file -> store.import(file) }
            } catch (_: IOException) {
                Imported.Failure.Unreadable
            }
            piped.isShort -> Imported.Failure.Unreadable
            else -> store.import(piped.text.encodeToByteArray().inputStream())
        }
        // The same fingerprint almost certainly means the same report, but the user decides.
        if (result is Imported.Copy) {
            say(text(R.string.report_duplicate_import_message, result.report.title))
            if (!agrees(text(R.string.reports_import) + "?")) return ShellStatus.FAILED
            return tell(store.keep(result.report))
        }
        return tell(result)
    }

    /** Says what came of an import. Null when no file was chosen. */
    private suspend fun ShellCall.tell(result: Imported?): Int = when (result) {
        null, is Imported.Copy -> {
            say(text(R.string.shell_report_not_imported))
            ShellStatus.FAILED
        }
        is Imported.Failure -> throw ShellException(result.text)
        is Imported.One -> {
            say(text(R.string.shell_report_saved, result.report.displayTitle))
            ShellStatus.OK
        }
        is Imported.Several -> {
            result.lines(resources).forEach { say(it) }
            if (result.saved > 0) ShellStatus.OK else ShellStatus.FAILED
        }
    }

    /** The reports with these numbers, each of them once. */
    private fun pickAll(reports: List<SavedReport>, numbers: List<String>): List<SavedReport> =
        if (numbers.isEmpty()) listOf(pick(reports, numbers)) else numbers.map { pick(reports, listOf(it)) }.distinct()

    private fun pick(reports: List<SavedReport>, words: List<String>): SavedReport {
        val number = words.firstOrNull() ?: throw misused(R.string.shell_report_which)
        return number.toIntOrNull()?.let { reports.getOrNull(it - 1) }
            ?: throw ShellException(R.string.shell_report_not_there, number)
    }

    /** This text, unless it has more than [most] characters. Then the command ends. */
    private fun String.within(most: Int): String =
        if (length <= most) this else throw ShellException(R.string.report_edit_too_long, length, most)

    override fun suggest(words: List<String>, known: KnownNames): List<String> = when {
        words.size == 1 -> listOf("save", "show", "open", "rename", "note", "delete", "export", "import")
        words[1] == "export" -> ReportFormat.entries.map { it.name.lowercase() } + ALL
        else -> emptyList()
    }

    private companion object {
        const val ALL = "all"

        /** What does something with the last output. */
        val KeepingLast = setOf("save", "export")
    }
}
