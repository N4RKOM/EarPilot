package com.n4r.earpilot

import com.n4r.earpilot.ui.Page
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Launcher shortcuts declared in res/xml/shortcuts.xml. */
internal object AppShortcuts {
    const val ACTION_FIND_EARBUDS = "com.n4r.earpilot.action.FIND_EARBUDS"
    const val ACTION_SET_ANC = "com.n4r.earpilot.action.SET_ANC"
    const val ACTION_SCENARIOS = "com.n4r.earpilot.action.SCENARIOS"

    /** [com.n4r.earpilot.protocol.AncMode] name. */
    const val EXTRA_ANC_MODE = "anc_mode"

    private val pageRequest = MutableStateFlow<Page?>(null)

    /** A page the UI should open once; cleared with [consumePage]. */
    val requestedPage: StateFlow<Page?> = pageRequest.asStateFlow()

    fun handle(action: String?) {
        when (action) {
            ACTION_FIND_EARBUDS -> pageRequest.value = Page.FIND_EARBUDS
            ACTION_SCENARIOS -> pageRequest.value = Page.SCENARIOS
        }
    }

    fun consumePage() {
        pageRequest.value = null
    }
}
