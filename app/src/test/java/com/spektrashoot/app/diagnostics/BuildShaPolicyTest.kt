package com.spektrashoot.app.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildShaPolicyTest {
    @Test
    fun `accepts full and abbreviated hexadecimal revisions`() {
        assertEquals("0123456789abcdef0123456789abcdef01234567", BuildShaPolicy.sanitize("0123456789abcdef0123456789abcdef01234567"))
        assertEquals("abcdef0", BuildShaPolicy.sanitize("abcdef0"))
    }

    @Test
    fun `omits malformed and absent revisions`() {
        assertEquals("unknown", BuildShaPolicy.sanitize(null))
        assertEquals("unknown", BuildShaPolicy.sanitize("unknown"))
        assertEquals("unknown", BuildShaPolicy.sanitize("0123456\n"))
        assertEquals("unknown", BuildShaPolicy.sanitize("$(leak)"))
    }
}
