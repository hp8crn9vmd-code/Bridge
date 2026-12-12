package com.headswap.desk.update

import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseNotesTest {
    private val body = """
        # Bridge 0.8.0

        <!-- lang:en -->
        ## What's new
        - **Head unit profiles**: settings per car
        - See [INSTALL](INSTALL.md)

        <!-- lang:ar -->
        ## الجديد
        - **ملفات الوحدات**: إعدادات لكل سيارة
    """.trimIndent()

    @Test fun picksTheAppLanguage() {
        assertEquals("Bridge 0.8.0\n\nالجديد\n• ملفات الوحدات: إعدادات لكل سيارة", UpdateLogic.notesFor(body, "ar"))
    }

    @Test fun fallsBackToEnglish() {
        assertEquals("Bridge 0.8.0\n\nWhat's new\n• Head unit profiles: settings per car\n• See INSTALL",
            UpdateLogic.notesFor(body, "ru"))
    }

    @Test fun withoutMarkersTheWholeTextIsShown() {
        assertEquals("Fixes\n• one", UpdateLogic.notesFor("## Fixes\n- one\n", "ar"))
    }

    @Test fun emptyNotes() {
        assertEquals("", UpdateLogic.notesFor("", "en"))
    }
}
