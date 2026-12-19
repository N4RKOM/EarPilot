package com.n4r.earpilot

import kotlinx.coroutines.flow.MutableStateFlow
import android.content.Context
import android.app.Activity
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import com.n4r.earpilot.companion.HeadsetCompanionService
import com.n4r.earpilot.repository.DiagnosticPreferences
import com.n4r.earpilot.ui.RlmeApp
import com.n4r.earpilot.ui.UiPreferences
import com.n4r.earpilot.ui.theme.RlmeTheme
import timber.log.Timber
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

@AndroidEntryPoint
@Suppress("OVERRIDE_DEPRECATION")
class MainActivity : ComponentActivity() {
    @Inject lateinit var diagnosticPreferences: DiagnosticPreferences

    private var associationRequestInFlight = false
        set(value) {
            field = value
            AssociationPrompt.inFlight.value = value
        }
    private var associationRequestAddress: String? = null
    private var associationWatchJob: Job? = null
    private val associationLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        associationRequestInFlight = false
        if (result.resultCode == Activity.RESULT_OK) {
            ensureCompanionAssociation()
            HeadsetCompanionService.start(this)
        } else {
            rememberAssociationDeclined()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocales.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        UiPreferences.initialize(this)
        // A recreated activity has already handled the intent that started it.
        if (savedInstanceState == null) AppShortcuts.handle(intent?.action)
        setContent {
            val preferences = UiPreferences.state.collectAsStateWithLifecycle().value
            RlmeTheme(dynamicColor = preferences.dynamicColor) { RlmeApp() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        AppShortcuts.handle(intent.action)
    }

    override fun onStart() {
        super.onStart()
        associationWatchJob?.cancel()
        associationWatchJob = lifecycleScope.launch {
            diagnosticPreferences.rememberedDeviceAddresses
                .filterNotNull()
                .collect {
                    ensureCompanionAssociation()
                }
        }
    }

    override fun onStop() {
        associationWatchJob?.cancel()
        associationWatchJob = null
        super.onStop()
    }

    private fun ensureCompanionAssociation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || associationRequestInFlight) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)) return
        val address = diagnosticPreferences.rememberedDeviceAddress ?: return
        val manager = getSystemService(CompanionDeviceManager::class.java)
        if (manager.hasAssociation(address)) {
            manager.observeRememberedHeadset(address)
            return
        }
        // Do not show the system pairing prompt on every app start after a refusal.
        if (diagnosticPreferences.isCompanionAssociationDeclined(address)) return

        associationRequestInFlight = true
        associationRequestAddress = address
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(address).build())
            .setSingleDevice(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.associate(request, mainExecutor, object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) {
                    launchAssociation(intentSender)
                }

                override fun onAssociationCreated(associationInfo: AssociationInfo) {
                    associationRequestInFlight = false
                    associationRequestAddress = null
                    manager.observeAssociation(associationInfo)
                    HeadsetCompanionService.start(this@MainActivity)
                }

                override fun onFailure(error: CharSequence?) {
                    associationFailed(error)
                }
            })
        } else {
            @Suppress("DEPRECATION")
            manager.associate(request, object : CompanionDeviceManager.Callback() {
                override fun onDeviceFound(intentSender: IntentSender) {
                    launchAssociation(intentSender)
                }

                override fun onFailure(error: CharSequence?) {
                    associationFailed(error)
                }
            }, Handler(Looper.getMainLooper()))
        }
    }

    private fun CompanionDeviceManager.hasAssociation(address: String): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            myAssociations.any {
                it.deviceMacAddress?.toString()?.equals(address, ignoreCase = true) == true
            }
        } else {
            @Suppress("DEPRECATION")
            associations.any { it.equals(address, ignoreCase = true) }
        }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun CompanionDeviceManager.observeRememberedHeadset(address: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                myAssociations.firstOrNull {
                    it.deviceMacAddress?.toString()?.equals(address, ignoreCase = true) == true
                }?.let { observeAssociation(it) }
            } else {
                @Suppress("DEPRECATION")
                startObservingDevicePresence(address)
            }
        }.onFailure {
            Timber.tag("CompanionAssociation").d(it, "Headset presence observation is already active or unavailable")
        }
    }

    private fun CompanionDeviceManager.observeAssociation(associationInfo: AssociationInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
        startObservingDevicePresence(
            ObservingDevicePresenceRequest.Builder()
                .setAssociationId(associationInfo.id)
                .build(),
        )
    }

    private fun launchAssociation(intentSender: IntentSender) {
        runCatching {
            associationLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
        }.onFailure(::associationFailed)
    }

    private fun associationFailed(error: Any?) {
        associationRequestInFlight = false
        rememberAssociationDeclined()
        Timber.tag("CompanionAssociation").w("Companion association failed: %s", error)
    }

    private fun rememberAssociationDeclined() {
        associationRequestAddress?.let(diagnosticPreferences::saveCompanionAssociationDeclined)
        associationRequestAddress = null
    }
}

/**
 * Whether Android's "allow access to the headset" prompt is open. The app's own questions
 * wait for it, so the two never appear on top of each other.
 */
internal object AssociationPrompt {
    val inFlight = MutableStateFlow(false)
}
