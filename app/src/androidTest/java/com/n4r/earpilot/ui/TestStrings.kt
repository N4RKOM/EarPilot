package com.n4r.earpilot.ui

import androidx.annotation.StringRes
import androidx.test.platform.app.InstrumentationRegistry

/** The text the app shows in the device's current language, so tests do not depend on the emulator locale. */
internal fun appString(@StringRes id: Int): String =
    InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
