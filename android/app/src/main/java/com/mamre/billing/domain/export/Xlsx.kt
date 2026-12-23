package com.mamre.billing.domain.export

import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// A small Excel (.xlsx) writer: a zip of XML files (ECMA-376), written with the standard library, so no dependency is added. It
// writes values only. Text is always written as text, so a name that starts with "=" can never run as a formula.

sealed interface XlsxCell {
    data object Empty : XlsxCell

    data class Text(val value: String) : XlsxCell

    /** Whole cents, shown as dollars. Written as an exact decimal, never through a floating point number. */
    data class Money(val cents: Long) : XlsxCell

    data class Count(val value: Long) : XlsxCell

    data class Quantity(val value: BigDecimal) : XlsxCell

    data class Day(val value: LocalDate) : XlsxCell

    data class Moment(val value: LocalDateTime) : XlsxCell
}

/** One sheet: its tab name (31 characters at most), the bold header row and the rows. */
data class XlsxSheet(val name: String, val header: List<String>, val rows: List<List<XlsxCell>>)

fun xlsxBytes(sheets: List<XlsxSheet>): ByteArray {
    require(sheets.isNotEmpty()) { "a workbook needs a sheet" }
    require(sheets.map { it.name.lowercase() }.toSet().size == sheets.size) { "two sheets have the same name" }
    require(sheets.all { it.name.length in 1..31 && it.name.none { c -> c in "[]:*?/\\" } }) { "a sheet name Excel refuses" }
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        fun part(path: String, xml: String) {
            zip.putNextEntry(ZipEntry(path))
            zip.write((XML_HEAD + xml).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        part("[Content_Types].xml", contentTypes(sheets.size))
        part("_rels/.rels", "<Relationships xmlns=\"$REL_PACKAGE\"><Relationship Id=\"rId1\" Type=\"$REL_DOC/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")
        part("xl/workbook.xml", workbook(sheets))
        part("xl/_rels/workbook.xml.rels", workbookRels(sheets.size))
        part("xl/styles.xml", STYLES)
        sheets.forEachIndexed { i, sheet -> part("xl/worksheets/sheet${i + 1}.xml", worksheet(sheet)) }
    }
    return out.toByteArray()
}

private const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val REL_DOC = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val REL_PACKAGE = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val SHEET_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml"

private const val MAX_CELL_TEXT = 32_767 // Excel's own limit

// The cell styles, by their place in cellXfs below.
private const val STYLE_HEADER = 1
private const val STYLE_MONEY = 2
private const val STYLE_DAY = 3
private const val STYLE_MOMENT = 4

private const val STYLES =
    "<styleSheet xmlns=\"$MAIN\"><numFmts count=\"3\">" +
        "<numFmt numFmtId=\"164\" formatCode=\"&quot;$&quot;#,##0.00;[Red]\\-&quot;$&quot;#,##0.00\"/>" +
        "<numFmt numFmtId=\"165\" formatCode=\"d\\ mmm\\ yyyy\"/>" +
        "<numFmt numFmtId=\"166\" formatCode=\"d\\ mmm\\ yyyy\\ h:mm\\ AM/PM\"/></numFmts>" +
        "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
        "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" +
        "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF1E6D8\"/></patternFill></fill></fills>" +
        "<borders count=\"1\"><border/></borders><cellStyleXfs count=\"1\"><xf/></cellStyleXfs><cellXfs count=\"5\"><xf/>" +
        "<xf fontId=\"1\" fillId=\"2\" applyFont=\"1\" applyFill=\"1\"/>" +
        "<xf numFmtId=\"164\" applyNumberFormat=\"1\"/><xf numFmtId=\"165\" applyNumberFormat=\"1\"/>" +
        "<xf numFmtId=\"166\" applyNumberFormat=\"1\"/></cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"

private fun contentTypes(sheets: Int): String = buildString {
    append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
    append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
    append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
    append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"$SHEET_TYPE.sheet.main+xml\"/>")
    append("<Override PartName=\"/xl/styles.xml\" ContentType=\"$SHEET_TYPE.styles+xml\"/>")
    for (i in 1..sheets) append("<Override PartName=\"/xl/worksheets/sheet$i.xml\" ContentType=\"$SHEET_TYPE.worksheet+xml\"/>")
    append("</Types>")
}

private fun workbook(sheets: List<XlsxSheet>): String = buildString {
    append("<workbook xmlns=\"$MAIN\" xmlns:r=\"$REL_DOC\"><sheets>")
    sheets.forEachIndexed { i, s -> append("<sheet name=\"${escape(s.name)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>") }
    append("</sheets></workbook>")
}

private fun workbookRels(sheets: Int): String = buildString {
    append("<Relationships xmlns=\"$REL_PACKAGE\">")
    for (i in 1..sheets) append("<Relationship Id=\"rId$i\" Type=\"$REL_DOC/worksheet\" Target=\"worksheets/sheet$i.xml\"/>")
    append("<Relationship Id=\"rId${sheets + 1}\" Type=\"$REL_DOC/styles\" Target=\"styles.xml\"/></Relationships>")
}

/** The header row is frozen and has the filter buttons; every column is as wide as its longest value, within reason. */
private fun worksheet(sheet: XlsxSheet): String = buildString {
    append("<worksheet xmlns=\"$MAIN\"><sheetViews><sheetView workbookViewId=\"0\">")
    append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews><cols>")
    sheet.header.forEachIndexed { c, title ->
        val longest = maxOf(title.length + 3, sheet.rows.maxOfOrNull { width(it[c]) } ?: 0)
        append("<col min=\"${c + 1}\" max=\"${c + 1}\" width=\"${longest.coerceIn(8, 45) + 2}\" customWidth=\"1\"/>")
    }
    append("</cols><sheetData><row r=\"1\">")
    sheet.header.forEachIndexed { c, title -> append(textCell(columnName(c) + "1", title, STYLE_HEADER)) }
    append("</row>")
    sheet.rows.forEachIndexed { r, row ->
        require(row.size == sheet.header.size) { "a row of ${sheet.name} has ${row.size} cells, not ${sheet.header.size}" }
        append("<row r=\"${r + 2}\">")
        row.forEachIndexed { c, cell -> append(cellXml(columnName(c) + (r + 2), cell)) }
        append("</row>")
    }
    append("</sheetData><autoFilter ref=\"A1:${columnName(sheet.header.lastIndex)}${sheet.rows.size + 1}\"/></worksheet>")
}

private fun cellXml(ref: String, cell: XlsxCell): String = when (cell) {
    XlsxCell.Empty -> ""
    is XlsxCell.Text -> if (cell.value.isEmpty()) "" else textCell(ref, cell.value, 0)
    is XlsxCell.Money -> number(ref, BigDecimal.valueOf(cell.cents, 2).toPlainString(), STYLE_MONEY)
    is XlsxCell.Count -> number(ref, cell.value.toString(), 0)
    is XlsxCell.Quantity -> number(ref, cell.value.toPlainString(), 0)
    is XlsxCell.Day -> number(ref, daySerial(cell.value).toString(), STYLE_DAY)
    is XlsxCell.Moment -> number(ref, momentSerial(cell.value), STYLE_MOMENT)
}

private fun number(ref: String, value: String, style: Int) = "<c r=\"$ref\" s=\"$style\"><v>$value</v></c>"

private fun textCell(ref: String, value: String, style: Int) =
    "<c r=\"$ref\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${escape(value.take(MAX_CELL_TEXT))}</t></is></c>"

private fun width(cell: XlsxCell): Int = when (cell) {
    XlsxCell.Empty -> 0
    is XlsxCell.Text -> cell.value.lineSequence().maxOf { it.length }
    is XlsxCell.Money, is XlsxCell.Day -> 11
    is XlsxCell.Count -> cell.value.toString().length
    is XlsxCell.Quantity -> cell.value.toPlainString().length + 1
    is XlsxCell.Moment -> 20
}

/** Excel counts days from 30 Dec 1899 (its own 1900 mistake included), so this is right for every date from March 1900. */
private val EXCEL_DAY_ZERO: LocalDate = LocalDate.of(1899, 12, 30)

private fun daySerial(day: LocalDate): Long = ChronoUnit.DAYS.between(EXCEL_DAY_ZERO, day)

private fun momentSerial(at: LocalDateTime): String =
    BigDecimal(at.toLocalTime().toSecondOfDay()).divide(BigDecimal(86_400), 10, java.math.RoundingMode.HALF_UP)
        .add(BigDecimal(daySerial(at.toLocalDate()))).toPlainString()

/** 0 is A, 25 is Z, 26 is AA. */
internal fun columnName(index: Int): String {
    var n = index
    var name = ""
    do {
        name = ('A' + n % 26) + name
        n = n / 26 - 1
    } while (n >= 0)
    return name
}

/** XML text. A character XML 1.0 does not allow (a control character, half of an emoji) becomes a question mark. */
private fun escape(text: String): String = buildString {
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c == '"' -> append("&quot;")
            c == '\r' -> Unit
            c == '\n' || c == '\t' -> append(c)
            c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> append(c).append(text[++i])
            c < ' ' || c.isSurrogate() || c == '\uFFFE' || c == '\uFFFF' -> append('?')
            else -> append(c)
        }
        i++
    }
}
