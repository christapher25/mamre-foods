package com.mamre.billing.data.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.mamre.billing.domain.export.xlsxBytes
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Getting the export out of the phone (Doc 2 s5.3, s6): one Excel file to read and one zip with the complete data are written to cacheDir/exports and handed to the Android share
// sheet as content:// addresses from androidx.core's FileProvider. There is no storage permission, no INTERNET and no new
// dependency; the Owner chooses where the files go.

/** What the Owner reads before sharing (Doc 2 s6): the files have no password. */
const val EXPORT_WARNING =
    "These files have no password. They hold your customer names, phone numbers and addresses, your prices, bills and payments, " +
        "and anyone who gets them can read all of it. Share them only with people you trust. Passwords are never included."

/** Writes an export into cacheDir/exports. Old files are deleted first, so the folder only ever holds the last export. */
class ExportWriter(private val cacheDir: File) {
    /** Two files: mamre-<day>.xlsx for people, mamre-data-<day>.zip with every CSV file and the manifest. */
    fun write(bundle: ExportBundle): List<File> {
        val dir = File(cacheDir, DIR)
        dir.deleteRecursively()
        check(dir.mkdirs() || dir.isDirectory) { "cannot create the export folder" }
        val excel = File(dir, "mamre-${bundle.day}.xlsx").also { it.writeBytes(xlsxBytes(bundle.sheets)) }
        val data = File(dir, "mamre-data-${bundle.day}.zip")
        ZipOutputStream(data.outputStream().buffered()).use { zip ->
            for (file in bundle.files) {
                zip.putNextEntry(ZipEntry(file.name))
                zip.write(file.text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return listOf(excel, data)
    }

    companion object {
        /** The folder under the cache directory; file_paths.xml shares exactly this folder. */
        const val DIR = "exports"
    }
}

object ExportShare {
    /** The provider authority, declared in the manifest as ${applicationId}.exports. */
    fun authority(context: Context): String = context.packageName + ".exports"

    /** One share of all the files: ACTION_SEND_MULTIPLE, read access granted for each address. */
    fun intent(
        context: Context,
        files: List<File>,
        uriFor: (File) -> Uri = { FileProvider.getUriForFile(context, authority(context), it) },
    ): Intent {
        require(files.isNotEmpty()) { "nothing to share" }
        val uris = ArrayList(files.map(uriFor))
        return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*" // an Excel file and a zip
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "Billing data export")
            // The clip carries the grant to every address, not only the first.
            clipData = uris.drop(1).fold(ClipData.newRawUri("export", uris.first())) { clip, uri -> clip.apply { addItem(ClipData.Item(uri)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
