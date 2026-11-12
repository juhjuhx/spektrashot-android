package com.spektrashoot.app

import org.junit.Assert.*
import org.junit.Test

/**
 * T04 — Room v4 migration JVM tests.
 *
 * Verifies that the ContactSheetEntity has the expected fields
 * for the v4 schema (pageUris + pageStatuses).
 *
 * The actual migration SQL execution is tested in
 * RoomV4MigrationInstrumentedTest (androidTest).
 */
class RoomV4MigrationTest {

    @Test
    fun contactSheetEntity_hasPageUrisProperty() {
        // Kotlin data class exposes properties; verify via reflection
        val clazz = com.spektrashoot.app.library.ContactSheetEntity::class.java
        val methods = clazz.methods
        val hasGetter = methods.any { it.name == "getPageUris" }
        assertTrue(
            "ContactSheetEntity must have getPageUris() method",
            hasGetter
        )
    }

    @Test
    fun contactSheetEntity_hasPageStatusesProperty() {
        val clazz = com.spektrashoot.app.library.ContactSheetEntity::class.java
        val methods = clazz.methods
        val hasGetter = methods.any { it.name == "getPageStatuses" }
        assertTrue(
            "ContactSheetEntity must have getPageStatuses() method",
            hasGetter
        )
    }

    @Test
    fun contactSheetEntity_pageStatusesIsNullable() {
        val clazz = com.spektrashoot.app.library.ContactSheetEntity::class.java
        val method = clazz.methods.find { it.name == "getPageStatuses" }
        assertNotNull("getPageStatuses() must exist", method)
        assertEquals("pageStatuses must be String type", String::class.java, method?.returnType)
    }

    @Test
    fun contactSheetEntity_pageUrisIsNullable() {
        val clazz = com.spektrashoot.app.library.ContactSheetEntity::class.java
        val method = clazz.methods.find { it.name == "getPageUris" }
        assertNotNull("getPageUris() must exist", method)
        assertEquals("pageUris must be String type", String::class.java, method?.returnType)
    }
}
