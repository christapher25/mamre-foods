package com.mamre.billing.print

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A3: the Owner's handheld (Noryox F1S, service net.nyx.printerservice), and no print may ever close the app. */
@RunWith(RobolectricTestRunner::class)
class NyxPrintTest {
    private val doc = PrintDocument(listOf("A BILL"))

    private class Store(var value: String? = null) : PrinterMethodStore {
        override suspend fun saved() = value
        override suspend fun save(name: String) { value = name }
    }

    private class Driver(override val name: String, private val answer: () -> PrintResult) : PrinterDriver {
        var calls = 0
        override fun isAvailable() = true
        override suspend fun print(doc: PrintDocument): PrintResult { calls++; return answer() }
    }

    // ------------------------------------------------------------------ the printer's answers

    @Test fun aGoodPrintFeedsThePaperOnceAndIsSent() {
        var feeds = 0
        assertEquals(PrintResult.Sent, runNyxPrint(status = { 0 }, print = { 0 }, feed = { feeds++; 0 }))
        assertEquals(1, feeds)
    }

    @Test fun paperOutBeforeThePrintSendsNothingAndSaysWhatToDo() {
        var prints = 0
        val result = runNyxPrint(status = { -1203 }, print = { prints++; 0 }, feed = { 0 })
        assertEquals(PrintResult.Failed("The printer is out of paper. Put in a new roll.", needsPerson = true), result)
        assertEquals(0, prints)
    }

    @Test fun aRefusedPrintIsNeverCalledSent() {
        var feeds = 0
        val result = runNyxPrint(status = { 0 }, print = { -1201 }, feed = { feeds++; 0 })
        assertEquals(PrintResult.Failed("The printer cover is open. Close it.", needsPerson = true), result)
        assertEquals(0, feeds)
        assertEquals(PrintResult.Failed("Printer error -1005"), runNyxPrint(status = { 0 }, print = { -1005 }, feed = { 0 }))
    }

    @Test fun aStateThisAppDoesNotKnowDoesNotStopThePrint() {
        assertEquals(PrintResult.Sent, runNyxPrint(status = { -1099 }, print = { 0 }, feed = { 0 }))
    }

    // ------------------------------------------------------------------ the chain

    @Test fun paperOutEndsTheChainWithTheReasonAndNoDialogOpens() = runTest {
        val out = Driver("nyx") { PrintResult.Failed("The printer is out of paper. Put in a new roll.", needsPerson = true) }
        val dialog = Driver("android") { PrintResult.Sent }
        for (saved in listOf(null, "nyx")) {
            val result = PrinterChain(listOf(out, dialog), Store(saved)).print(doc)
            assertEquals("The printer is out of paper. Put in a new roll.", (result as PrintResult.Failed).reason)
        }
        assertEquals(0, dialog.calls)
        assertEquals(2, out.calls)
    }

    @Test fun aDriverThatThrowsAnythingIsAFailedPrintAndNotACrash() = runTest {
        val broken = Driver("broken") { throw IllegalStateException("Can print only from an activity") }
        assertEquals(PrintResult.Failed(PRINTER_NOT_READY), PrinterChain(listOf(broken), Store()).print(doc))
        val next = Driver("next") { PrintResult.Sent }
        assertEquals(PrintResult.Sent, PrinterChain(listOf(broken, next), Store()).print(doc))
    }

    @Test fun theChainTellsWhichDriverFailedAndWhy() = runTest {
        val problems = mutableListOf<String>()
        val nyx = Driver("nyx") { PrintResult.Failed("Printer error -1005") }
        PrinterChain(listOf(nyx, Driver("android") { PrintResult.Sent }), Store()) { problems += it }.print(doc)
        assertEquals(listOf("nyx: Printer error -1005"), problems)
    }

    @Test fun theSystemDialogWithNoScreenInFrontFailsInsteadOfThrowing() = runTest {
        val driver = AndroidPrintDriver(RuntimeEnvironment.getApplication()) { null }
        assertTrue(driver.print(doc) is PrintResult.Failed)
    }

    // ------------------------------------------------------------------ the picture and the paper

    @Test fun thePictureIsExactlyAsWideAsThePaperAndTheColumnsFillIt() {
        for (paper in PaperWidth.entries) {
            assertEquals(paper.dots, columnDots(paper) * RECEIPT_WIDTH)
            val bitmap = receiptBitmap(listOf("A", "B", "C"), paper)
            assertEquals(paper.dots, bitmap.width)
            assertEquals(3 * lineDots(paper), bitmap.height)
        }
    }

    @Test fun theHeaderIsEverythingBeforeTheFirstRule() {
        assertEquals(2, headerLineCount(listOf("NAME", "Phone", "-".repeat(32), "Bill No:  1", "-".repeat(32))))
        assertEquals(0, headerLineCount(listOf("no rule here")))
    }

    @Test fun thePaperIs80mmUnlessTheSettingSays58() {
        assertEquals(PaperWidth.MM_80, PaperWidth.of(null))
        assertEquals(PaperWidth.MM_80, PaperWidth.of("damaged"))
        assertEquals(PaperWidth.MM_58, PaperWidth.of("384"))
        assertEquals(PaperWidth.MM_58, PaperWidth.MM_80.other())
    }

    @Test fun onlyKnownCodesBlameThePerson() {
        assertNull(nyxProblem(0))
        assertNull(nyxProblem(-1005))
        assertFalse(nyxProblem(-1209).isNullOrBlank())
    }

    @Test fun theReportNamesTheServiceAndTheReleaseCanSeeIt() {
        assertTrue(isPrinterPackage("net.nyx.printerservice"))
        val manifest = listOf(java.io.File("src/main/AndroidManifest.xml"), java.io.File("app/src/main/AndroidManifest.xml")).first { it.exists() }
        assertTrue(manifest.readText().contains("""<package android:name="net.nyx.printerservice" />"""))
    }
}
