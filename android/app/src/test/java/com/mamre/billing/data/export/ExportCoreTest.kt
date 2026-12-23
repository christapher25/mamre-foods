package com.mamre.billing.data.export

import com.mamre.billing.data.local.MamreDatabase
import com.mamre.billing.data.local.ReferenceIds
import com.mamre.billing.data.local.SettingKeys
import com.mamre.billing.data.local.TestDatabase
import com.mamre.billing.data.local.World
import com.mamre.billing.domain.export.XlsxCell
import com.mamre.billing.domain.export.xlsxBytes
import com.mamre.billing.domain.model.PaymentMode
import com.mamre.billing.domain.worker.PaymentMethod
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Export core (Doc 2 s5.3, Doc 1 s11.1): one CSV per table plus manifest.txt, read from the real database. The files are parsed
 * back with an independent RFC 4180 reader written here, so the writer is not graded by itself.
 */
@RunWith(RobolectricTestRunner::class)
class ExportCoreTest {
    private val tableFiles = listOf(
        "customers", "customer_types", "products", "prices", "price_overrides", "invoices", "invoice_items", "payments", "returns",
        "materials", "purchases", "expenses", "expense_categories", "production_damage", "opening_stock", "recipe_items", "settings", "change_log", "users",
    )

    /** The table behind each file, for the independent row count. */
    private val sqlTable = mapOf(
        "prices" to "price_defaults", "returns" to "return_records", "purchases" to "material_purchases",
    )

    /** An independent reader for RFC 4180: quoted fields, doubled quotes, commas and line breaks inside quotes, CRLF records. */
    private fun parseCsv(text: String): List<List<String>> {
        val records = mutableListOf<List<String>>()
        var record = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { field.append('"'); i++ }
                quoted && c == '"' -> quoted = false
                quoted -> field.append(c)
                c == '"' -> quoted = true
                c == ',' -> { record.add(field.toString()); field.clear() }
                c == '\r' && i + 1 < text.length && text[i + 1] == '\n' -> {
                    record.add(field.toString()); field.clear(); records.add(record); record = mutableListOf(); i++
                }
                else -> field.append(c)
            }
            i++
        }
        assertFalse("the file ends inside a quoted field", quoted)
        assertTrue("the last record ends with CRLF", field.isEmpty() && record.isEmpty())
        return records
    }

    private fun ExportBundle.csv(name: String) = parseCsv(files.first { it.name == "$name.csv" }.text)

    private fun ExportBundle.rows(name: String): List<Map<String, String>> {
        val all = csv(name)
        return all.drop(1).map { r -> all[0].zip(r).toMap() }
    }

    private fun count(db: MamreDatabase, table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    private suspend fun fullWorld(): World {
        val w = World(TestDatabase.inMemory())
        w.seed()
        w.price(ReferenceIds.TYPE_RESTAURANT, 250, 280)
        w.price(ReferenceIds.TYPE_RETAIL, 260, 290)
        val c = w.customer("Mario's \"Pizza\", Plano", "Irving", ReferenceIds.TYPE_RESTAURANT, PaymentMode.CREDIT, opening = 1_234)
        w.setOverride(c.id, ReferenceIds.PRODUCT_FRESH, 240, LocalDate.of(2026, 9, 1), "regular, big order")
        w.clock.set("2026-10-04T10:00:00Z")
        val bill = w.makeBill(w.draft(c.id, listOf(w.line(qty = 7, unit = 240, list = 240)), paid = 500, method = PaymentMethod.CASH))
        w.makeBill(w.draft(null, listOf(w.line(qty = 2, unit = 270, list = 260)), paid = 540, method = PaymentMethod.CASH)) // a changed price, Retail may
        w.recordPayment(w.payment(c.id, 300, PaymentMethod.ZELLE, note = "line one\nline two, \"quoted\""))
        w.recordReturn(w.returnOf(c.id, 1, credit = true, invoiceId = bill.id))
        val purchase = w.addPurchase(ReferenceIds.MATERIAL_WHEAT, LocalDate.of(2026, 10, 1), 25_000_000L, 4_250, "sack")
        w.reversePurchase(purchase.id, "typed the wrong weight")
        w.addExpense(ReferenceIds.CATEGORY_ELECTRICITY, LocalDate.of(2026, 10, 2), 9_950, "October")
        w.addDamage(ReferenceIds.PRODUCT_FRESH, LocalDate.of(2026, 10, 3), 24, "dropped tray")
        w.setOpeningStock(ReferenceIds.MATERIAL_OIL, YearMonth.of(2026, 10), 12_500L, 3_000)
        w.setRecipe(ReferenceIds.PRODUCT_CHAPATHI, ReferenceIds.MATERIAL_SORBATE, 1_500L)
        w.voidBill(w.makeBill(w.draft(null, listOf(w.line(qty = 1, unit = 260)), paid = 260, method = PaymentMethod.CASH)).id, "wrong item")
        return w
    }

    @Test fun everyTableIsWrittenWithAHeaderRowAndTheManifest() = runBlocking {
        val w = fullWorld()
        val bundle = ExportBuilder(w.db, w.clock).build()
        assertEquals(tableFiles.map { "$it.csv" } + "manifest.txt", bundle.files.map { it.name })
        for (name in tableFiles) {
            val sqlName = sqlTable[name] ?: name
            // users.csv lists its columns on purpose (no hash, salt or lock fields, B8 item i); every other file is the whole table.
            val select = if (name == "users") "id, username, display_name, role, active, created_at" else "*"
            val columns = w.db.openHelper.readableDatabase.query("SELECT $select FROM $sqlName LIMIT 0").use { it.columnNames.toList() }
            assertEquals("header of $name", columns, bundle.csv(name).first())
        }
    }

    @Test fun theManifestRowCountsMatchTheDatabaseAndTheFiles() = runBlocking {
        val w = fullWorld()
        val bundle = ExportBuilder(w.db, w.clock).build()
        val manifest = bundle.files.first { it.name == "manifest.txt" }.text.lines().filter { it.isNotBlank() }
        val kv = manifest.filter { ": " in it }.associate { it.substringBefore(": ") to it.substringAfter(": ") }
        assertEquals("1", kv["data_version"]) // the Room schema version
        assertEquals("2026-10-04T10:00:00Z", kv["exported_at"]) // the injected clock, ISO 8601 UTC
        for (name in tableFiles) {
            val expected = count(w.db, sqlTable[name] ?: name)
            assertEquals("manifest count of $name", expected.toString(), kv["rows.$name"])
            assertEquals("file rows of $name", expected, bundle.csv(name).size - 1)
        }
        assertTrue(count(w.db, "invoices") == 3 && count(w.db, "material_purchases") == 2)
    }

    @Test fun theUsersFileHasNoPasswordHashSaltOrLockFieldsAndNoPasswordIsInAnyFile() = runBlocking {
        val w = fullWorld()
        val users = com.mamre.billing.data.repo.UsersRepository(w.db.userDao())
        com.mamre.billing.domain.usecase.AddSalesman(w.unitOfWork, users, w.changeLog, w.clock)("Ravi Nair", "ravi", "ravi-s3cret-pw", "ravi-s3cret-pw")
        val login = com.mamre.billing.domain.usecase.Login(w.unitOfWork, users, w.settings, w.clock, w.clock)
        repeat(5) { login("ravi", "wrong-guess-9") } // five wrong passwords write fail_count and the lock fields
        val row = users.byUsername("ravi")!!
        assertEquals(5, row.failCount)
        val bundle = ExportBuilder(w.db, w.clock).build()
        assertEquals(listOf("id", "username", "display_name", "role", "active", "created_at"), bundle.csv("users").first())
        assertEquals(count(w.db, "users"), bundle.csv("users").size - 1)
        assertTrue(bundle.rows("users").any { it["username"] == "ravi" && it["role"] == "SALESMAN" && it["display_name"] == "Ravi Nair" })
        for (file in bundle.files) {
            for (needle in listOf(row.passwordHash, row.passwordSalt, "pbkdf2", "password_hash", "password_salt", "fail_count", "locked_until", "lock_boot", "ravi-s3cret-pw", "wrong-guess-9")) {
                assertFalse("${file.name} contains $needle", file.text.contains(needle))
            }
        }
        // No settings row is a secret, and none starts with pin_.
        assertTrue(bundle.rows("settings").none { it.getValue("key").startsWith("pin_") })
        assertTrue(w.settings.all().keys.none { it.startsWith("pin_") })
        // The change log says a password was reset or changed, never what it is.
        assertTrue(bundle.rows("change_log").any { it["what"] == "Salesman account added" })
    }


    @Test fun anyKeyStartingWithPinIsLeftOutSoANewSecretCannotLeakByAccident() = runBlocking {
        val w = fullWorld()
        w.settings.put("pin_future_secret", "s3cret")
        val bundle = ExportBuilder(w.db, w.clock).build()
        assertFalse(bundle.files.any { it.text.contains("s3cret") || it.text.contains("pin_future_secret") })
    }

    @Test fun lastExportAtIsExportedLikeAnyOtherSetting() = runBlocking {
        val w = fullWorld()
        w.clock.set("2026-10-19T15:10:00Z")
        w.recordExport()
        val bundle = ExportBuilder(w.db, w.clock).build()
        assertEquals(19 + 1, bundle.files.size) // the 19 CSV files (users.csv is new, B8 item i) plus the manifest
        assertEquals(tableFiles.map { "$it.csv" } + "manifest.txt", bundle.files.map { it.name })
        val row = bundle.rows("settings").single { it["key"] == SettingKeys.LAST_EXPORT_AT }
        assertEquals(java.time.Instant.parse("2026-10-19T15:10:00Z").toEpochMilli().toString(), row["value"])
        assertTrue(bundle.rows("settings").none { it.getValue("key").startsWith("pin_") })
    }

    @Test fun aCustomerNameWithQuotesAndCommasRoundTripsAndIsQuotedPerRfc4180() = runBlocking {
        val w = fullWorld()
        val bundle = ExportBuilder(w.db, w.clock).build()
        val row = bundle.rows("customers").single()
        assertEquals("Mario's \"Pizza\", Plano", row["name"])
        val text = bundle.files.first { it.name == "customers.csv" }.text
        assertTrue(text.contains("\"Mario's \"\"Pizza\"\", Plano\""))
        assertEquals("line one\nline two, \"quoted\"", bundle.rows("payments").first { it["method"] == "zelle" }["note"])
    }

    @Test fun lineEndsAreCrlfOutsideQuotesAndEveryRecordHasTheSameNumberOfFields() = runBlocking {
        val w = fullWorld()
        val bundle = ExportBuilder(w.db, w.clock).build()
        for (name in tableFiles) {
            val text = bundle.files.first { it.name == "$name.csv" }.text
            assertTrue("$name ends with CRLF", text.endsWith("\r\n"))
            assertEquals("$name has a bare LF outside quotes", 0, bareLineFeedsOutsideQuotes(text))
            val records = bundle.csv(name)
            assertTrue(records.all { it.size == records[0].size })
        }
    }

    private fun bareLineFeedsOutsideQuotes(text: String): Int {
        var quoted = false
        var bare = 0
        for ((i, c) in text.withIndex()) {
            if (c == '"') quoted = !quoted
            if (c == '\n' && !quoted && (i == 0 || text[i - 1] != '\r')) bare++
        }
        return bare
    }

    @Test fun moneyIsCentsQuantitiesAreMilliUnitsAndTimesAreIsoUtc() = runBlocking {
        val w = fullWorld()
        val bundle = ExportBuilder(w.db, w.clock).build()
        val item = bundle.rows("invoice_items").first { it["unit_price_cents"] == "240" }
        assertEquals("240", item["list_price_cents"])
        assertEquals("1680", item["line_total_cents"]) // 7 x 240, an integer
        assertEquals("0", item["price_overridden"]) // flags stay 0 and 1
        val changed = bundle.rows("invoice_items").first { it["unit_price_cents"] == "270" }
        assertEquals("260", changed["list_price_cents"])
        assertEquals("1", changed["price_overridden"])
        assertEquals("540", changed["line_total_cents"])
        val purchase = bundle.rows("purchases").first { it["reverses_id"].isNullOrEmpty() }
        assertEquals("25000000", purchase["qty_milli"])
        assertEquals("4250", purchase["total_paid_cents"])
        assertEquals("2026-10-01", purchase["purchased_on"]) // dates are ISO text
        val reversal = bundle.rows("purchases").first { it["reverses_id"]?.isNotEmpty() == true }
        assertEquals("-25000000", reversal["qty_milli"])
        assertEquals("-4250", reversal["total_paid_cents"])
        assertEquals("12500", bundle.rows("opening_stock").single()["qty_milli"])
        assertEquals("1234", bundle.rows("customers").single()["opening_balance_cents"])
        assertEquals("1500", bundle.rows("recipe_items").first { it["material_id"] == ReferenceIds.MATERIAL_SORBATE }["qty_milli_per_kg_wheat"])
        val invoice = bundle.rows("invoices").first { it["status"] == "void" }
        assertEquals("2026-10-04T10:00:00Z", invoice["issued_at"])
        assertEquals("2026-10-04T10:00:00Z", invoice["voided_at"])
        assertEquals("260", invoice["total_cents"])
        assertEquals("", bundle.rows("invoices").first { it["status"] == "active" }["voided_at"]) // a null is an empty field
        // Nothing in a money or quantity column has a decimal point, an exponent or a currency sign.
        val numeric = Regex("^-?[0-9]+$")
        for (name in tableFiles) for (row in bundle.rows(name)) for ((column, value) in row) {
            if (column.endsWith("_cents") || column.endsWith("_milli") || column.startsWith("qty_") || column.endsWith("_bp")) {
                assertTrue("$name.$column = '$value'", value.isEmpty() || numeric.matches(value))
            }
        }
    }

    @Test fun everyKeyIsAUuid() = runBlocking {
        val w = fullWorld()
        val bundle = ExportBuilder(w.db, w.clock).build()
        val uuid = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        for (name in tableFiles - setOf("settings")) for (row in bundle.rows(name)) assertTrue("$name ${row["id"]}", uuid.matches(row.getValue("id")))
    }

    @Test fun anEmptyDatabaseExportsHeadersOnly() = runBlocking {
        val w = fullWorld()
        val db = w.db.openHelper.writableDatabase
        db.execSQL("PRAGMA foreign_keys = OFF")
        for (t in listOf(
            "payments", "return_records", "invoice_items", "invoices", "price_overrides", "price_defaults", "recipe_items", "production_damage",
            "material_purchases", "opening_stock", "expenses", "expense_categories", "materials", "customers", "products", "customer_types",
            "change_log", "settings", "users",
        )) db.execSQL("DELETE FROM $t")
        val bundle = ExportBuilder(w.db, w.clock).build()
        assertEquals(tableFiles.map { "$it.csv" } + "manifest.txt", bundle.files.map { it.name })
        for (name in tableFiles) {
            val records = bundle.csv(name)
            assertEquals("$name has the header and nothing else", 1, records.size)
            assertTrue(records[0].isNotEmpty() && records[0].all { it.isNotBlank() })
        }
        val manifest = bundle.files.first { it.name == "manifest.txt" }.text
        for (name in tableFiles) assertTrue("rows.$name: 0" in manifest)
    }

    // ------------------------------------------------------------------ the Excel sheets

    private fun ExportBundle.sheet(name: String): List<Map<String, XlsxCell>> =
        sheets.single { it.name == name }.let { s -> s.rows.map { row -> s.header.zip(row).toMap() } }

    @Test fun theExcelSheetsShowTheSameRowsInDollarsWithNamesAndPhoneTime() = runBlocking {
        val w = fullWorld()
        val bundle = ExportBuilder(w.db, w.clock, ZoneId.of("America/Chicago")).build()
        assertEquals(EXCEL_SHEET_NAMES, bundle.sheets.map { it.name })
        assertEquals(LocalDate.of(2026, 10, 4), bundle.day)
        val bills = bundle.sheet("Bills")
        assertEquals(count(w.db, "invoices"), bills.size)
        assertEquals(count(w.db, "invoice_items"), bundle.sheet("Bill items").size)
        assertEquals(count(w.db, "payments"), bundle.sheet("Payments").size)
        assertEquals(count(w.db, "price_defaults") + count(w.db, "price_overrides"), bundle.sheet("Prices").size)
        assertTrue(bills.all { it["Date"] == XlsxCell.Moment(LocalDateTime.of(2026, 10, 4, 5, 0)) }) // 10:00 UTC
        val void = bills.single { it["Status"] == XlsxCell.Text("Void") }
        assertEquals("a void bill adds nothing to the Total column", XlsxCell.Money(0), void["Total"])
        assertEquals(XlsxCell.Money(260), void["Voided amount"])
        val wheat = bundle.sheet("Purchases").first { it["Reversal reason"] == XlsxCell.Text("") }
        assertEquals(XlsxCell.Quantity(BigDecimal("25000000").movePointLeft(6).stripTrailingZeros()), wheat["Quantity"])
        assertEquals(XlsxCell.Text("kg"), wheat["Unit"])
    }

    @Test fun theExcelBalanceIsTheLedgerBalanceOfTheAdminArea() = runBlocking {
        val w = fullWorld()
        val row = ExportBuilder(w.db, w.clock).build().sheet("Customers").single()
        // opening 12.34 + bill 16.80 - paid 5.00 - paid 3.00 - credit for one packet at 2.40; the void bill was a walk-in
        assertEquals(XlsxCell.Money(1_234 + 1_680 - 500 - 300 - 240), row["Balance due"])
    }

    @Test fun noExcelSheetHoldsPasswordData() = runBlocking {
        val w = fullWorld()
        // A real account: the seeded ones hold the placeholder "x", which is in every file.
        val users = com.mamre.billing.data.repo.UsersRepository(w.db.userDao())
        com.mamre.billing.domain.usecase.AddSalesman(w.unitOfWork, users, w.changeLog, w.clock)("Ravi Nair", "ravi", "ravi-s3cret-pw", "ravi-s3cret-pw")
        val row = users.byUsername("ravi")!!
        val bytes = xlsxBytes(ExportBuilder(w.db, w.clock).build().sheets)
        val text = ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map { String(zip.readBytes(), Charsets.UTF_8) }.toList()
        }.joinToString()
        assertTrue("the bills are in the file", text.contains("Bill no") && text.contains("Mamre Fresh Chapathi"))
        for (needle in listOf(row.passwordHash, row.passwordSalt, "pbkdf2", "password", "ravi-s3cret-pw")) {
            assertTrue(needle.length > 5)
            assertFalse("the Excel file contains $needle", text.contains(needle, ignoreCase = true))
        }
    }

    @Test fun exportingChangesNothingInTheDatabase() = runBlocking {
        val w = fullWorld()
        val before = tableFiles.sumOf { count(w.db, sqlTable[it] ?: it) }
        ExportBuilder(w.db, w.clock).build()
        ExportBuilder(w.db, w.clock).build()
        assertEquals(before, tableFiles.sumOf { count(w.db, sqlTable[it] ?: it) })
    }

    @Test fun aChangedPasswordIsAlsoNeverExported() = runBlocking {
        val w = fullWorld()
        // The test never searches for the password itself in numbers; it checks the stored hash and salt (random, long, never a UUID).
        val users = com.mamre.billing.data.repo.UsersRepository(w.db.userDao())
        com.mamre.billing.domain.usecase.AddSalesman(w.unitOfWork, users, w.changeLog, w.clock)("Ravi Nair", "ravi", "first-pw-482", "first-pw-482")
        val id = users.byUsername("ravi")!!.id
        com.mamre.billing.domain.usecase.ChangeOwnPassword(w.unitOfWork, users, w.changeLog, w.clock, w.clock)(id, "first-pw-482", "second-pw-903", "second-pw-903")
        val row = users.get(id)!!
        assertTrue(row.passwordHash.isNotEmpty() && row.passwordSalt.isNotEmpty())
        val bundle = ExportBuilder(w.db, w.clock).build()
        assertTrue(bundle.rows("settings").map { it.getValue("key") }.isNotEmpty())
        for (f in bundle.files) {
            assertFalse("${f.name} holds the password hash", f.text.contains(row.passwordHash))
            assertFalse("${f.name} holds the password salt", f.text.contains(row.passwordSalt))
            assertFalse("${f.name} holds a hash prefix", f.text.contains("pbkdf2-sha256"))
            assertFalse("${f.name} holds a password", f.text.contains("first-pw-482") || f.text.contains("second-pw-903"))
        }
    }
}
