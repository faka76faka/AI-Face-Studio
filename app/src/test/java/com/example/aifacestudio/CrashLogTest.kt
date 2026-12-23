package com.example.aifacestudio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLogTest {
    @Test
    fun crashEntryContainsDiagnosticsWithoutPhotoContent() {
        val entry = CrashLog.formatEntry(
            timestamp = "2026-12-23 12:00:00.000",
            threadName = "main",
            appVersion = "0.9.25",
            device = "Xiaomi Redmi Note 14",
            stackTrace = "java.lang.RuntimeException: Canvas: trying to use a recycled bitmap"
        )

        assertTrue(entry.contains("2026-12-23 12:00:00.000"))
        assertTrue(entry.contains("0.9.25"))
        assertTrue(entry.contains("Xiaomi Redmi Note 14"))
        assertTrue(entry.contains("Thread: main"))
        assertTrue(entry.contains("recycled bitmap"))
        assertFalse(entry.contains("photo.jpg"))
    }
}
