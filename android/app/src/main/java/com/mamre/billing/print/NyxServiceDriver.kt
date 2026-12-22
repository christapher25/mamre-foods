package com.mamre.billing.print

import android.content.Context
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.nyx.printerservice.print.IPrinterService

/**
 * The built-in printer of the Noryox handhelds (the Owner's F1S), reached through the maker's service net.nyx.printerservice.
 * The receipt goes as one picture as wide as the paper ([receiptBitmap]); every call here waits for the printer's answer.
 */
class NyxServiceDriver(
    context: Context,
    private val paperWidth: suspend () -> PaperWidth,
) : VendorServiceDriver(context) {
    override val name = "nyx"
    override val servicePackage = "net.nyx.printerservice"
    override val serviceAction = "net.nyx.printerservice.IPrinterService"

    override suspend fun send(binder: IBinder, doc: PrintDocument): PrintResult {
        val service = IPrinterService.Stub.asInterface(binder)
        val paper = paperWidth()
        return withContext(Dispatchers.IO) {
            val bitmap = receiptBitmap(doc.lines, paper)
            runNyxPrint(
                status = { service.printerStatus },
                print = { service.printBitmap(bitmap, BLACK_AND_WHITE, ALIGN_LEFT) },
                feed = { service.printEndAutoOut() },
            )
        }
    }

    private companion object {
        const val BLACK_AND_WHITE = 0
        const val ALIGN_LEFT = 0
    }
}

private const val NYX_OK = 0

/** The things a person can fix, by the maker's result code (SdkResult in its SDK); null for any other code. */
fun nyxProblem(code: Int): String? = when (code) {
    -1201 -> "The printer cover is open. Close it."
    -1203 -> "The printer is out of paper. Put in a new roll."
    -1204 -> "The printer is too hot. Wait a few minutes."
    -1206 -> "The printer is busy. Wait a moment."
    -1209 -> "The battery is too low to print. Charge the phone."
    else -> null
}

/**
 * Asks for the state first, so a bill is not half printed when the paper is out. A state this app does not know does not stop
 * the print: only the printer's answer to the print itself decides. A known problem is final: no other way of printing helps.
 */
internal fun runNyxPrint(status: () -> Int, print: () -> Int, feed: () -> Int): PrintResult {
    nyxProblem(status())?.let { return PrintResult.Failed(it, needsPerson = true) }
    val code = print()
    if (code != NYX_OK) {
        val known = nyxProblem(code)
        return PrintResult.Failed(known ?: "Printer error $code", needsPerson = known != null)
    }
    feed()
    return PrintResult.Sent
}
