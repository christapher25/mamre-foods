package com.mamre.billing.domain.export

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Excel writer: every part is well formed XML, numbers are exact, and no text can become a formula or break the file. */
class XlsxTest {
    private fun parts(vararg cells: XlsxCell): Map<String, String> {
        val sheet = XlsxSheet("Bills", cells.indices.map { "H$it" }, listOf(cells.toList()))
        return ZipInputStream(xlsxBytes(listOf(sheet)).inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to String(zip.readBytes(), Charsets.UTF_8) }
        }
    }

    private fun sheet(vararg cells: XlsxCell) = parts(*cells).getValue("xl/worksheets/sheet1.xml")

    @Test fun everyPartIsWellFormedXml() {
        val parts = parts(XlsxCell.Text("a<b> & \"c\" \u0007 \uD83D\uDE00 \uD83D"), XlsxCell.Empty)
        assertEquals(6, parts.size)
        for (xml in parts.values) DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
    }

    @Test fun moneyIsExactAndSigned() {
        val xml = sheet(XlsxCell.Money(1_999_999_999_99), XlsxCell.Money(-5), XlsxCell.Money(0))
        for (v in listOf("<v>1999999999.99</v>", "<v>-0.05</v>", "<v>0.00</v>")) assertTrue(v, xml.contains(v))
    }

    @Test fun datesAreTheSerialNumbersExcelUses() {
        val xml = sheet(XlsxCell.Day(LocalDate.of(2026, 12, 22)), XlsxCell.Moment(LocalDateTime.of(2026, 12, 22, 12, 0)), XlsxCell.Quantity(BigDecimal("12.5")))
        for (v in listOf("<v>46378</v>", "<v>46378.5000000000</v>", "<v>12.5</v>")) assertTrue(v, xml.contains(v))
    }

    @Test fun textThatLooksLikeAFormulaStaysText() {
        val xml = sheet(XlsxCell.Text("=1+1"))
        assertTrue(xml.contains("t=\"inlineStr\"") && xml.contains(">=1+1<"))
        assertFalse(xml.contains("<f"))
    }

    @Test fun columnNamesGoPastZ() = assertEquals(listOf("A", "Z", "AA", "AZ", "BA"), listOf(0, 25, 26, 51, 52).map(::columnName))
}
