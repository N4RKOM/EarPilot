package com.n4r.earpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLocalesTest {
    @Test
    fun `stored tags map to languages and anything else follows the system`() {
        assertEquals(AppLanguage.RUSSIAN, AppLocales.languageForTag("ru"))
        assertEquals(AppLanguage.ENGLISH, AppLocales.languageForTag("en"))
        assertEquals(AppLanguage.SYSTEM, AppLocales.languageForTag(""))
        // A language the app has no translation for, e.g. set in system settings.
        assertEquals(AppLanguage.SYSTEM, AppLocales.languageForTag("de"))
    }
}
