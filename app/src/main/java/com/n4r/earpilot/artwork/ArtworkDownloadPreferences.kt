package com.n4r.earpilot.artwork

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Whether the remote realme artwork service may be contacted; off until the user opts in (onboarding or Settings). */
@Singleton
class ArtworkDownloadPreferences @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(preferences.getBoolean(KEY_ENABLED, false))
    val enabled = _enabled.asStateFlow()

    private val _promptAnswered = MutableStateFlow(preferences.getBoolean(KEY_PROMPT_ANSWERED, false))

    /** Whether the headset images screen was already shown and answered, so it is not shown again. */
    val promptAnswered = _promptAnswered.asStateFlow()

    fun markPromptAnswered() {
        preferences.edit { putBoolean(KEY_PROMPT_ANSWERED, true) }
        _promptAnswered.value = true
    }

    fun setEnabled(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_ENABLED, enabled) }
        _enabled.value = enabled
    }

    private companion object {
        const val PREFERENCES_NAME = "artwork_download_preferences"
        const val KEY_ENABLED = "remote_artwork_enabled"
        const val KEY_PROMPT_ANSWERED = "artwork_prompt_answered"
    }
}
