package com.mamre.billing.data.local

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Doc 2 I-15, Doc 3 s4 L6, DECISIONS 2026-12-02 (C3). Schema version 1 is frozen. Room's KSP re-exports 1.json on every
 * compile while version = 1, so changing an entity changes the file and the hash, and this test fails.
 */
class SchemaFreezeTest {
    private companion object {
        const val FROZEN_SCHEMA_1_HASH = "cd238238d964ed19f6a6c667768ddca7"
    }

    @Test fun schemaOneIsFrozen() {
        val root = listOf(File("schemas"), File("app/schemas")).first { it.isDirectory }
        val file = File(File(root, MamreDatabase::class.java.name), "1.json")
        val hash = Regex("\"identityHash\"\\s*:\\s*\"([0-9a-f]+)\"").find(file.readText())!!.groupValues[1]
        assertEquals("Schema 1 is frozen. Add version 2 with a tested migration.", FROZEN_SCHEMA_1_HASH, hash)
    }
}
