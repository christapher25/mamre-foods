package com.mamre.billing.data.export

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mamre.billing.domain.export.XlsxCell
import com.mamre.billing.domain.export.XlsxSheet
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// The Excel file of the export: the records as a person reads them. Names instead of ids, dollars instead of cents, the phone's own
// time. The complete data (every table, with its ids) is in the zip file next to it. Passwords and account details are in no sheet.

/**
 * What a column holds, so it becomes a real Excel number or date and can be added up, sorted and filtered. WORD is a stored code
 * such as quality_complaint, shown as Quality complaint. MICRO is a quantity in millionths of the unit it is bought in.
 */
private enum class Kind { TEXT, WORD, MONEY, COUNT, DAY, MOMENT, MICRO }

private class SheetQuery(val name: String, val columns: List<Pair<String, Kind>>, val sql: String)

// Balance = opening + bills that are not void - credits for returns - payments: the rule of ledgerBalance (Doc 1 s6.3).
private const val BALANCE =
    "c.opening_balance_cents" +
        " + COALESCE((SELECT SUM(i.total_cents) FROM invoices i WHERE i.customer_id = c.id AND i.status <> 'void'), 0)" +
        " - COALESCE((SELECT SUM(p.amount_cents) FROM payments p WHERE p.customer_id = c.id), 0)" +
        " - COALESCE((SELECT SUM(r.credit_cents) FROM return_records r WHERE r.customer_id = c.id), 0)"

// A void bill counts as 0 in Total and Amount, so adding up the column gives the real sales; its old total has a column of its own.
private val SHEETS = listOf(
    SheetQuery(
        "Bills",
        listOf(
            "Bill no" to Kind.TEXT, "Date" to Kind.MOMENT, "Customer" to Kind.TEXT, "Location" to Kind.TEXT, "Total" to Kind.MONEY,
            "Status" to Kind.WORD, "Voided amount" to Kind.MONEY, "Void reason" to Kind.TEXT, "Salesman" to Kind.TEXT,
        ),
        "SELECT number, issued_at, customer_name, customer_location, CASE status WHEN 'void' THEN 0 ELSE total_cents END, status, " +
            "CASE status WHEN 'void' THEN total_cents END, void_reason, salesman_name FROM invoices ORDER BY issued_at, number",
    ),
    SheetQuery(
        "Bill items",
        listOf(
            "Bill no" to Kind.TEXT, "Date" to Kind.MOMENT, "Customer" to Kind.TEXT, "Product" to Kind.TEXT, "Packets" to Kind.COUNT,
            "Per packet" to Kind.COUNT, "Price per packet" to Kind.MONEY, "Amount" to Kind.MONEY, "Bill status" to Kind.WORD,
        ),
        "SELECT i.number, i.issued_at, i.customer_name, t.product_name, t.qty_packets, t.chapathis_per_packet, t.unit_price_cents, CASE i.status WHEN 'void' THEN 0 ELSE t.line_total_cents END, i.status " +
            "FROM invoice_items t JOIN invoices i ON i.id = t.invoice_id ORDER BY i.issued_at, i.number, t.rowid",
    ),
    SheetQuery(
        "Payments",
        listOf(
            "Receipt no" to Kind.TEXT, "Date" to Kind.MOMENT, "Customer" to Kind.TEXT, "Location" to Kind.TEXT, "Amount" to Kind.MONEY,
            "Method" to Kind.WORD, "Bill no" to Kind.TEXT, "Note" to Kind.TEXT, "Salesman" to Kind.TEXT,
        ),
        "SELECT p.receipt_number, p.paid_at, COALESCE(c.name, i.customer_name, ''), COALESCE(c.location, i.customer_location, ''), p.amount_cents, p.method, i.number, p.note, p.salesman_name " +
            "FROM payments p LEFT JOIN customers c ON c.id = p.customer_id LEFT JOIN invoices i ON i.id = p.invoice_id ORDER BY p.paid_at, p.receipt_number",
    ),
    SheetQuery(
        "Customers",
        listOf(
            "Customer" to Kind.TEXT, "Location" to Kind.TEXT, "Type" to Kind.TEXT, "Phone" to Kind.TEXT, "Address" to Kind.TEXT,
            "Pays by" to Kind.WORD, "Opening balance" to Kind.MONEY, "Balance due" to Kind.MONEY, "Active" to Kind.TEXT, "Notes" to Kind.TEXT,
        ),
        "SELECT c.name, c.location, t.name, c.phone, c.address, c.payment_mode, c.opening_balance_cents, $BALANCE, " +
            "CASE c.is_active WHEN 1 THEN 'yes' ELSE 'no' END, c.notes FROM customers c JOIN customer_types t ON t.id = c.type_id ORDER BY c.name_key, c.location_key",
    ),
    SheetQuery(
        "Returns",
        listOf(
            "Date" to Kind.MOMENT, "Customer" to Kind.TEXT, "Location" to Kind.TEXT, "Product" to Kind.TEXT, "Packets" to Kind.COUNT,
            "Reason" to Kind.WORD, "Settled by" to Kind.WORD, "Credit" to Kind.MONEY, "Bill no" to Kind.TEXT, "Note" to Kind.TEXT,
        ),
        "SELECT r.occurred_at, c.name, c.location, p.name, r.qty_packets, r.reason, r.resolution, r.credit_cents, i.number, r.note " +
            "FROM return_records r JOIN customers c ON c.id = r.customer_id JOIN products p ON p.id = r.product_id LEFT JOIN invoices i ON i.id = r.invoice_id ORDER BY r.occurred_at, r.rowid",
    ),
    SheetQuery(
        "Purchases",
        listOf(
            "Date" to Kind.DAY, "Material" to Kind.TEXT, "Quantity" to Kind.MICRO, "Unit" to Kind.TEXT, "Paid" to Kind.MONEY,
            "Note" to Kind.TEXT, "Reversal reason" to Kind.TEXT,
        ),
        "SELECT u.purchased_on, m.name, u.qty_milli * 1000 / m.base_per_purchase_unit, m.purchase_unit, u.total_paid_cents, u.note, u.reason " +
            "FROM material_purchases u JOIN materials m ON m.id = u.material_id ORDER BY u.purchased_on, u.rowid",
    ),
    SheetQuery(
        "Expenses",
        listOf("Date" to Kind.DAY, "Category" to Kind.TEXT, "Amount" to Kind.MONEY, "Description" to Kind.TEXT, "Reversal reason" to Kind.TEXT),
        "SELECT e.expense_date, k.name, e.amount_cents, e.description, e.reason FROM expenses e JOIN expense_categories k ON k.id = e.category_id ORDER BY e.expense_date, e.rowid",
    ),
    SheetQuery(
        "Production damage",
        listOf("Date" to Kind.DAY, "Product" to Kind.TEXT, "Chapathis" to Kind.COUNT, "Note" to Kind.TEXT),
        "SELECT d.damaged_on, p.name, d.chapathis, d.note FROM production_damage d JOIN products p ON p.id = d.product_id ORDER BY d.damaged_on, d.rowid",
    ),
    SheetQuery(
        "Prices",
        listOf("Product" to Kind.TEXT, "For" to Kind.TEXT, "Price per packet" to Kind.MONEY, "Effective from" to Kind.DAY, "Note" to Kind.TEXT),
        "SELECT p.name, t.name, d.unit_price_cents, d.effective_from, '' FROM price_defaults d JOIN products p ON p.id = d.product_id JOIN customer_types t ON t.id = d.customer_type_id " +
            "UNION ALL SELECT p.name, TRIM(c.name || ' ' || c.location), o.unit_price_cents, o.effective_from, CASE o.is_active WHEN 1 THEN o.note ELSE TRIM('switched off ' || o.note) END " +
            "FROM price_overrides o JOIN products p ON p.id = o.product_id JOIN customers c ON c.id = o.customer_id ORDER BY 1, 2, 4",
    ),
)

/** The tabs of the Excel file, in order. */
val EXCEL_SHEET_NAMES: List<String> = SHEETS.map { it.name }

/** Reads the sheets. Call it inside the transaction of the export, so the Excel file and the data files describe the same moment. */
internal fun readExcelSheets(sqlite: SupportSQLiteDatabase, zone: ZoneId): List<XlsxSheet> = SHEETS.map { sheet ->
    sqlite.query(sheet.sql).use { cursor ->
        val rows = ArrayList<List<XlsxCell>>()
        while (cursor.moveToNext()) rows.add(sheet.columns.mapIndexed { i, (_, kind) -> excelCell(cursor, i, kind, zone) })
        XlsxSheet(sheet.name, sheet.columns.map { it.first }, rows)
    }
}

private fun excelCell(cursor: Cursor, i: Int, kind: Kind, zone: ZoneId): XlsxCell = when {
    cursor.isNull(i) -> XlsxCell.Empty
    else -> when (kind) {
        Kind.TEXT -> XlsxCell.Text(cursor.getString(i))
        Kind.WORD -> XlsxCell.Text(cursor.getString(i).replace('_', ' ').replaceFirstChar { it.uppercaseChar() })
        Kind.MONEY -> XlsxCell.Money(cursor.getLong(i))
        Kind.COUNT -> XlsxCell.Count(cursor.getLong(i))
        Kind.DAY -> XlsxCell.Day(LocalDate.parse(cursor.getString(i)))
        Kind.MOMENT -> XlsxCell.Moment(Instant.ofEpochMilli(cursor.getLong(i)).atZone(zone).toLocalDateTime())
        Kind.MICRO -> XlsxCell.Quantity(BigDecimal.valueOf(cursor.getLong(i), 6).stripTrailingZeros())
    }
}
