package org.amicoscript.phase0

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ProblemReportTest {
    @get:Rule val folder = TemporaryFolder()
    private val day = 24 * 60 * 60 * 1000L
    private fun entry(at: Long, model: String? = "parakeet") = LoggedError(at, 27, AppError.Transcription, ErrorCause.Native, model)

    @Test fun `errors survive a restart, in order`() {
        val file = File(folder.root, "errors.log")
        val saved = listOf(entry(1_000), entry(2_000, null))
        saved.forEach(ErrorLog(file) { 3_000 }::note)
        assertEquals(saved, ErrorLog(file) { 3_000 }.recent())
    }

    @Test fun `only the last fifty errors of the last thirty days stay`() {
        val file = File(folder.root, "errors.log")
        val log = ErrorLog(file) { 31 * day }
        log.note(entry(0))
        assertTrue(log.recent().isEmpty())
        repeat(60) { log.note(entry(30 * day + it)) }
        assertEquals((10 until 60).map { 30 * day + it }, log.recent().map { it.at })
        assertEquals(50, file.readLines().size)
    }

    @Test fun `pruning takes old errors off the disk`() {
        val file = File(folder.root, "errors.log")
        ErrorLog(file) { 20 * day }.run { note(entry(0)); note(entry(20 * day)) }
        ErrorLog(file) { 31 * day }.prune()
        assertEquals(listOf(entry(20 * day).encode()), file.readLines())
        ErrorLog(file) { 60 * day }.prune()
        assertFalse(file.exists())
    }

    @Test fun `a damaged file adds no text to a report`() {
        val file = File(folder.root, "errors.log")
        file.writeText("Laura moves the launch\n1000\t27\ttranscription_failed\tLaura\tparakeet\n" +
            "1000\t27\ttranscription_failed\tnative_library\tnotes of Laura.m4a\n")
        assertEquals(listOf(entry(1_000, null)), ErrorLog(file) { 2_000 }.recent())
    }

    @Test fun `noting an error never throws`() {
        ErrorLog(File(folder.root, "missing/errors.log")).note(entry(1_000))
    }

    @Test fun `an exception leaves only its kind`() {
        assertEquals(ErrorCause.Storage, ErrorCause.of(IOException("/private/Laura.m4a")))
        assertEquals(ErrorCause.NoSpace, ErrorCause.of(ModelSpace()))
        assertEquals(ErrorCause.Integrity, ErrorCause.of(InvalidWeights()))
        assertEquals(ErrorCause.Native, ErrorCause.of(UnsatisfiedLinkError("x")))
        assertEquals(ErrorCause.Timeout, ErrorCause.of(ReaderGenerationError(R.string.reader_generation_timeout)))
        assertEquals(ErrorCause.State, ErrorCause.of(IllegalStateException("Laura")))
    }

    @Test fun `ordinary exits are not problems`() {
        assertEquals("low_memory", exitReason(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertNull(exitReason(ApplicationExitInfo.REASON_USER_REQUESTED))
    }

    @Test fun `keys are unique, because saved errors are read back by key`() {
        assertEquals(AppError.entries.size, AppError.entries.map { it.key }.toSet().size)
        assertEquals(ErrorCause.entries.size, ErrorCause.entries.map { it.key }.toSet().size)
    }

    @Test fun `the email lists the newest errors first`() {
        val facts = ReportFacts("0.27-beta (27)", "Google Pixel 8", "16 (API 36)", "parakeet",
            listOf(entry(0), LoggedError(60_000, 27, AppError.Export, ErrorCause.Storage)), listOf(AppExit(120_000, "low_memory")))
        assertEquals("No audio.\n\nApp: 0.27-beta (27)\nPhone: Google Pixel 8\nAndroid: 16 (API 36)\nModel: parakeet\n" +
            "\nRecent errors (UTC):\n1970-01-01 00:01 export_failed, storage_or_network, build 27\n" +
            "1970-01-01 00:00 transcription_failed, native_library, parakeet, build 27\n" +
            "\nUnexpected closures (UTC):\n1970-01-01 00:02 low_memory\n\n----------\nWhat happened:\n", problemBody("What happened:", "No audio.", facts))
    }

    @Test fun `an email without errors says so and stays short with many`() {
        val facts = ReportFacts("v", "p", "a", null, emptyList(), emptyList())
        assertTrue("Model: none\n\nRecent errors (UTC):\nnone\n\nUnexpected closures (UTC):\nnone\n" in problemBody("", "", facts))
        val many = problemBody("", "", facts.copy(errors = List(50) { entry(it * 60_000L) }))
        assertEquals(20, many.lines().count { "transcription_failed" in it })
        assertFalse("00:29 " in many)
    }

    private fun failure() = IllegalStateException("notes of Laura.m4a", IOException("/private/Laura.m4a")).apply {
        stackTrace = arrayOf(StackTraceElement("a.b", "c", "r8-map-id-0f3a", 12), StackTraceElement("java.lang.Thread", "run", "Thread.java", 1012))
        cause!!.stackTrace = Array(500) { StackTraceElement("d", "<init>", "SourceFile", it) }
    }

    @Test fun `a crash keeps the lines of code and never the message`() {
        val file = File(folder.root, "crash.log")
        CrashLog(file) { 1_000 }.save(failure(), 27)
        val crash = CrashLog(file) { 2_000 }.last()!!
        assertEquals(1_000L to 27L, crash.at to crash.build)
        assertEquals(listOf("java.lang.IllegalStateException", "\tat a.b.c(SourceFile:12)", "\tat java.lang.Thread.run(Thread.java:1012)",
            "Caused by: java.io.IOException", "\tat d.<init>(SourceFile:0)"), crash.lines.take(5))
        assertEquals(4 + 20, crash.lines.size)
        assertFalse("Laura" in file.readText())
        assertTrue(problemBody("", "", ReportFacts("v", "p", "a", null, emptyList(), emptyList(), crash))
            .contains("Last crash (UTC):\n1970-01-01 00:00 build 27\njava.lang.IllegalStateException\n\tat a.b.c(SourceFile:12)\n"))
    }

    @Test fun `an old or damaged crash is dropped`() {
        val file = File(folder.root, "crash.log")
        CrashLog(file) { 0 }.save(failure(), 27)
        CrashLog(file) { 29 * day }.run { prune(); assertEquals(27L, last()?.build) }
        CrashLog(file) { 31 * day }.prune()
        assertFalse(file.exists())
        file.writeText("Laura moves the launch")
        assertNull(CrashLog(file).last())
        CrashLog(File(folder.root, "missing/crash.log")).save(failure(), 27)
    }

    @Test fun `the frame styles Android prints are kept when read back`() {
        val file = File(folder.root, "crash.log")
        val frames = listOf("\tat a.b.c(Unknown Source:12)", "\tat a.b.c(r8-map-id-0f3a:12)", "\tat a.b.c(Native Method)", "\tat a.b\$c.<init>(Unknown Source)")
        file.writeText((listOf("1000\t27", "t3.f") + frames + "\tat Laura moves the launch").joinToString("\n"))
        assertEquals(listOf("t3.f") + frames, CrashLog(file) { 2_000 }.last()?.lines)
    }
}
