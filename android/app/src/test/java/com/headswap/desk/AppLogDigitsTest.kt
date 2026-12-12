package com.headswap.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.Locale

class AppLogDigitsTest {
    @Test
    fun arabicLocaleNumbersAreWrittenWithAsciiDigits() {
        // What the 2026-12-12 log contained on a phone set to Arabic.
        val line = String.format(Locale.forLanguageTag("ar"), "выход в CarLife %.1f fps, слив %d КиБ/с", 18.7, 1242)
        assertEquals("выход в CarLife 18.7 fps, слив 1242 КиБ/с", AppLog.asciiDigits(line))
    }

    @Test
    fun persianDigitsAndSeparatorsToo() {
        assertEquals("1,234.5 / 0123456789", AppLog.asciiDigits("١٬٢٣٤٫٥ / ۰۱۲۳۴۵۶۷۸۹"))
    }

    @Test
    fun asciiLinesAreReturnedUnchanged() {
        val line = "SESSION METRICS durS=305 avgFps=25.3"
        assertSame(line, AppLog.asciiDigits(line))
        assertEquals("نص عربي بلا أرقام", AppLog.asciiDigits("نص عربي بلا أرقام"))
    }
}
