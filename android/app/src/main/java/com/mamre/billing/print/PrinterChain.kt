package com.mamre.billing.print

import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Doc 1 s5.4, AT-11: the one text shown when no printer worked. The bill is already saved. */
const val PRINTER_NOT_READY = "Printer not ready. The bill is saved. Tap Reprint."

/** Message shown after a successful print. */
const val SENT_TO_PRINTER = "Sent to printer"

/** One way of reaching a printer (Doc 4 s5). Each driver gets its Context in its constructor. */
interface PrinterDriver {
    /** Stored in the setting printer_method; never changes once shipped. */
    val name: String

    /** Cheap check: is this way of printing present on this phone at all. */
    fun isAvailable(): Boolean

    /** False for the system print dialog: it is the last resort, never remembered as the detected printer (A1 round 2, fix 2). */
    val rememberable: Boolean get() = true

    suspend fun print(doc: PrintDocument): PrintResult
}

/** The drivers of this build in the order they are tried; the printer and the Printer check screen share this one list. */
class PrinterDrivers(val all: List<PrinterDriver>) {
    /** Which driver failed last since the app opened and why, for the Printer check report. */
    @Volatile var lastProblem: String? = null
}

/** Reads and writes the setting printer_method (settings table, no schema change). */
interface PrinterMethodStore {
    suspend fun saved(): String?

    suspend fun save(name: String)
}

/**
 * Doc 4 s5: tries the drivers in order, remembers the first that works, and uses it first next time. When the remembered one
 * fails the whole chain runs once more and the new winner is saved. When all fail the result is [PRINTER_NOT_READY]; the
 * bill was saved before printing, so nothing is lost. A printer that was found but needs a person (paper out, cover open) ends
 * the chain with that reason: opening the system print dialog then would only confuse.
 */
class PrinterChain(
    private val drivers: List<PrinterDriver>,
    private val store: PrinterMethodStore,
    private val onProblem: (String) -> Unit = {},
) : ReceiptPrinter {
    override suspend fun print(doc: PrintDocument): PrintResult {
        val saved = store.saved()?.let { name -> drivers.firstOrNull { it.name == name } }
        if (saved != null && saved.isAvailable()) {
            val result = attempt(saved, doc)
            if (result == PrintResult.Sent || result.needsPerson()) return result
        }
        for (driver in drivers) {
            if (!driver.isAvailable()) continue
            val result = attempt(driver, doc)
            if (result.needsPerson()) return result
            if (result == PrintResult.Sent) {
                if (driver.rememberable) store.save(driver.name)
                return PrintResult.Sent
            }
        }
        return PrintResult.Failed(PRINTER_NOT_READY)
    }

    private fun PrintResult.needsPerson() = this is PrintResult.Failed && needsPerson

    private suspend fun attempt(driver: PrinterDriver, doc: PrintDocument): PrintResult =
        try {
            driver.print(doc)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            PrintResult.Failed(e.message ?: "Printer error")
        } catch (e: RuntimeException) {
            // A driver bug or a refusal by the phone (a SecurityException is one) must never close the app: the next driver is tried.
            PrintResult.Failed(e.message ?: "Printer error")
        }.also { if (it is PrintResult.Failed) onProblem("${driver.name}: ${it.reason}") }
}
