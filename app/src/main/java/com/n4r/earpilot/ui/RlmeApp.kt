package com.n4r.earpilot.ui

import com.n4r.earpilot.AssociationPrompt
import androidx.compose.runtime.LaunchedEffect
import com.n4r.earpilot.AppShortcuts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.n4r.earpilot.artwork.isArtworkEligibleModel
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.n4r.earpilot.transport.*
import com.n4r.earpilot.viewmodel.MainViewModel
import com.n4r.earpilot.R
import com.n4r.earpilot.companion.HeadsetCompanionService
import com.n4r.earpilot.companion.HeadsetCompanionStore
import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.graphics.drawable.Icon
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch

internal enum class Page(@param:StringRes val titleRes: Int) {
    HEADSET(R.string.page_headset),
    TOUCH(R.string.page_touch_controls),
    CONNECTIONS(R.string.page_connections),
    FEATURES(R.string.page_device_features),
    DEVICE_INFO(R.string.page_device_info),
    BATTERY_HISTORY(R.string.page_battery_history),
    FIND_EARBUDS(R.string.page_find_earbuds),
    EAR_FIT_TEST(R.string.page_ear_fit_test),
    AUDIO_TEST(R.string.page_audio_test),
    PERSONALIZATION(R.string.page_personalization),
    SOUND_PROFILE(R.string.sound_profile),
    ANC_CYCLE(R.string.headset_anc_cycle_title),
    DEVICES(R.string.page_devices),
    SETTINGS(R.string.page_settings),
    SCENARIOS(R.string.page_scenarios),
    BLE(R.string.page_ble_explorer),
    LOGS(R.string.page_diagnostics),
    ABOUT(R.string.page_about),
    LICENSES(R.string.page_licenses),
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
@SuppressLint("InlinedApi")
fun RlmeApp(vm: MainViewModel = hiltViewModel()) {
    val uiPreferences by UiPreferences.state.collectAsStateWithLifecycle()
    val state by vm.connection.collectAsStateWithLifecycle()
    var bluetoothPermissionGranted by remember { mutableStateOf(vm.repository.hasPermissions()) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        bluetoothPermissionGranted = grants.values.all { it } && vm.repository.hasPermissions()
    }
    val fastPairPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    // Onboarding lists the paired headsets, so the transport is prepared as soon as access is granted.
    LaunchedEffect(uiPreferences.onboardingComplete, uiPreferences.onboardingStep, bluetoothPermissionGranted) {
        val started = uiPreferences.onboardingComplete || uiPreferences.onboardingStep >= STEP_BLUETOOTH
        if (started && bluetoothPermissionGranted) vm.initialize()
    }
    val devices by vm.devices.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val artworkPromptAnswered by vm.artworkPromptAnswered.collectAsStateWithLifecycle()
    val headsetName = devices.firstOrNull { it.address.equals(rememberedAddress, ignoreCase = true) }?.name
    val onboardingHeadset = OnboardingHeadset(
        name = headsetName,
        // The pictures are asked about once, and only for models the server can know.
        imagesPending = headsetName != null && isArtworkEligibleModel(headsetName) && !artworkPromptAnswered,
    )
    ObserveBluetoothPermission {
        bluetoothPermissionGranted = vm.repository.hasPermissions()
    }

    when {
        !uiPreferences.onboardingComplete -> OnboardingFlow(
            step = uiPreferences.onboardingStep,
            bluetoothPermissionGranted = bluetoothPermissionGranted,
            backgroundService = uiPreferences.backgroundService,
            onStepChange = UiPreferences::setOnboardingStep,
            onRequestPermission = { permissions.launch(vm.repository.requiredPermissions()) },
            onBackgroundServiceChange = UiPreferences::setBackgroundService,
            onComplete = {
                // A repeat run from Settings keeps the saved headset; only first setup opens the picker.
                if (vm.rememberedDeviceAddress.value == null) DevicePickerRequest.pending.value = true
                UiPreferences.completeOnboarding()
            },
            headsetCardStyle = uiPreferences.headsetCardStyle,
            onHeadsetCardStyleChange = UiPreferences::setHeadsetCardStyle,
            notificationCardStyle = uiPreferences.notificationCardStyle,
            onNotificationCardStyleChange = UiPreferences::setNotificationCardStyle,
            headset = onboardingHeadset,
            headsetContent = { onBack, onSkip ->
                OnboardingHeadsetStep(
                    vm = vm,
                    onBack = onBack,
                    onSkip = onSkip,
                    onRequestFastPairPermissions = {
                        fastPairPermissions.launch(vm.repository.requiredFastPairPermissions())
                    },
                )
            },
            imagesContent = { name, onBack, onFinish ->
                HeadsetImagesSetupScreen(vm, name, step = STEP_IMAGES, onBack = onBack, onFinish = onFinish)
            },
        )
        !bluetoothPermissionGranted -> BluetoothPermissionScreen {
            permissions.launch(vm.repository.requiredPermissions())
        }
        else -> RlmeReadyApp(
            vm = vm,
            state = state,
            onRequestBluetoothPermissions = {
                fastPairPermissions.launch(vm.repository.requiredFastPairPermissions())
            },
        )
    }
}

@Composable
private fun ObserveBluetoothPermission(onResume: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@SuppressLint("InlinedApi")
private fun RlmeReadyApp(
    vm: MainViewModel,
    state: TransportState,
    onRequestBluetoothPermissions: () -> Unit,
) {
    val context = LocalContext.current
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val initialPage = remember {
        if (rememberedAddress == null) Page.DEVICES else Page.HEADSET
    }
    val snackbar = remember { SnackbarHostState() }
    var showNotificationEducation by rememberSaveable { mutableStateOf(false) }
    var showEarFitTest by rememberSaveable { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        HeadsetCompanionStore.markNotificationPrompted(context)
    }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val shortcutPage by AppShortcuts.requestedPage.collectAsStateWithLifecycle()
    LaunchedEffect(shortcutPage) {
        val requested = shortcutPage ?: return@LaunchedEffect
        navController.navigateToPage(requested)
        AppShortcuts.consumePage()
    }
    val page = Page.entries.firstOrNull { it.name == backStackEntry?.destination?.route } ?: initialPage
    // The bottom of the back stack is the home screen: Headset, or Devices until one is set up.
    val isRoot = backStackEntry == null || navController.previousBackStackEntry == null
    val headsetOverviewListState = rememberLazyListState()
    var showHeadsetSwitcher by rememberSaveable { mutableStateOf(false) }

    // No app-wide back handler: NavHost pops pages with the predictive-back animation, and on
    // the home screen the system plays its back-to-home animation.
    fun navigateBack() {
        if (!isRoot) navController.popBackStack()
    }

    RlmeAppEffects(
        vm = vm,
        state = state,
        snackbar = snackbar,
        onNotificationEducationRequired = { showNotificationEducation = true },
    )
    RlmeAppScaffold(
        vm = vm,
        state = state,
        page = page,
        homePage = initialPage,
        isRoot = isRoot,
        snackbar = snackbar,
        navController = navController,
        headsetOverviewListState = headsetOverviewListState,
        onBack = ::navigateBack,
        onOpenHeadsetSwitcher = { showHeadsetSwitcher = true },
        onRequestBluetoothPermissions = onRequestBluetoothPermissions,
        onRequestNotificationAccess = {
            requestNotificationAccess(context) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onOpenEarFitTest = { showEarFitTest = true },
    )
    if (showHeadsetSwitcher) {
        HeadsetSwitcherSheet(
            vm = vm,
            state = state,
            onDismiss = { showHeadsetSwitcher = false },
            onAddHeadset = {
                showHeadsetSwitcher = false
                DevicePickerRequest.pending.value = true
                navController.navigateToPage(Page.DEVICES)
            },
            onManageDevices = {
                showHeadsetSwitcher = false
                navController.navigateToPage(Page.DEVICES)
            },
        )
    }
    if (showEarFitTest) {
        EarFitTestSheet(
            vm = vm,
            connection = state,
            onDismiss = { showEarFitTest = false },
        )
    }
    if (showNotificationEducation) {
        NotificationEducationDialog(
            onDismiss = {
                showNotificationEducation = false
                HeadsetCompanionStore.markNotificationPrompted(context)
            },
            onEnable = {
                showNotificationEducation = false
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
        )
    }
}

@Composable
private fun RlmeAppEffects(
    vm: MainViewModel,
    state: TransportState,
    snackbar: SnackbarHostState,
    onNotificationEducationRequired: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val associationPrompt by AssociationPrompt.inFlight.collectAsStateWithLifecycle()
    LaunchedEffect(resources) {
        vm.messages.collect { snackbar.showSnackbar(resources.getString(it.stringRes)) }
    }
    LaunchedEffect(state, associationPrompt) {
        if (state is TransportState.Ready && UiPreferences.state.value.backgroundService) {
            HeadsetCompanionService.start(context)
            if (
                !associationPrompt &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !HeadsetCompanionStore.notificationPrompted(context)
            ) {
                onNotificationEducationRequired()
            }
        }
    }
}

private fun requestNotificationAccess(
    context: Context,
    onRequestRuntimePermission: () -> Unit,
) {
    if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        onRequestRuntimePermission()
    } else {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RlmeAppScaffold(
    vm: MainViewModel,
    state: TransportState,
    page: Page,
    homePage: Page,
    isRoot: Boolean,
    snackbar: SnackbarHostState,
    navController: NavHostController,
    headsetOverviewListState: LazyListState,
    onBack: () -> Unit,
    onOpenHeadsetSwitcher: () -> Unit,
    onRequestBluetoothPermissions: () -> Unit,
    onRequestNotificationAccess: () -> Unit,
    onOpenEarFitTest: () -> Unit,
) {
    val rememberedHeadset by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    // Every page starts with a flat bar; it tints to surfaceContainer once content scrolls under it.
    val appBarState = remember(page) { TopAppBarState(-Float.MAX_VALUE, 0f, 0f) }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(appBarState)
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            RlmeTopAppBar(
                scrollBehavior = scrollBehavior,
                page = page,
                isRoot = isRoot,
                headsetTitle = headsetTitle(vm),
                headsetConnection = state.takeIf { rememberedHeadset != null },
                ready = state is TransportState.Ready,
                onBack = onBack,
                onRefresh = vm::requestAll,
                onOpenHeadsetSwitcher = onOpenHeadsetSwitcher,
                onOpenSettings = { navController.navigateToPage(Page.SETTINGS) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        BoxWithConstraints(
            Modifier.padding(insets).fillMaxSize().clipToBounds(),
            contentAlignment = Alignment.TopCenter,
        ) {
            // Canonical list-detail layout on expanded widths: the headset overview stays as the
            // list pane and pages open beside it, replacing one another.
            val listDetail = maxWidth >= LIST_DETAIL_MIN_WIDTH && rememberedHeadset != null
            Row(Modifier.fillMaxSize()) {
                if (listDetail) {
                    Box(Modifier.width(LIST_PANE_WIDTH).fillMaxHeight()) {
                        HeadsetOverviewPage(
                            vm = vm,
                            connection = state,
                            listState = headsetOverviewListState,
                            onSelectDevice = { navController.navigateToPage(Page.DEVICES) },
                            onOpenPage = { destination ->
                                if (destination == Page.EAR_FIT_TEST) onOpenEarFitTest()
                                else navController.openDetail(destination)
                            },
                            selectedPage = page,
                        )
                    }
                    Spacer(Modifier.width(PANE_SPACING))
                }
                // The nav host keeps its slot whether or not the list pane is shown, so its
                // back stack survives a fold, unfold or window resize.
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    RlmeNavHost(
                        vm = vm,
                        state = state,
                        startPage = homePage,
                        navController = navController,
                        headsetOverviewListState = headsetOverviewListState,
                        headsetInListPane = listDetail,
                        onRequestBluetoothPermissions = onRequestBluetoothPermissions,
                        onRequestNotificationAccess = onRequestNotificationAccess,
                        onOpenEarFitTest = onOpenEarFitTest,
                    )
                }
            }
        }
    }
}

/**
 * The home screen has no back arrow: on Headset the title switches headsets and the gear
 * opens settings; the Devices home (before any headset is set up) keeps the gear too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RlmeTopAppBar(
    scrollBehavior: TopAppBarScrollBehavior,
    page: Page,
    isRoot: Boolean,
    headsetTitle: String,
    headsetConnection: TransportState?,
    ready: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenHeadsetSwitcher: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    TopAppBar(
        title = {
            if (page == Page.HEADSET) {
                HeadsetSwitcherTitle(headsetTitle, headsetConnection, onOpenHeadsetSwitcher)
            } else {
                Text(stringResource(page.titleRes), style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1)
            }
        },
        navigationIcon = {
            if (!isRoot) {
                IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                    Icon(Symbols.ArrowBack, stringResource(R.string.action_back))
                }
            }
        },
        actions = {
            if (page in headsetPages && ready) {
                IconButton(onClick = onRefresh, shapes = IconButtonDefaults.shapes()) {
                    Icon(Symbols.Refresh, stringResource(R.string.action_refresh_settings))
                }
            }
            if (page == Page.HEADSET || (page == Page.DEVICES && isRoot)) {
                IconButton(onClick = onOpenSettings, shapes = IconButtonDefaults.shapes()) {
                    Icon(Symbols.Settings, stringResource(R.string.nav_settings))
                }
            }
        },
        scrollBehavior = scrollBehavior,
    )
}

@Composable
private fun RlmeNavHost(
    vm: MainViewModel,
    state: TransportState,
    startPage: Page,
    navController: NavHostController,
    headsetOverviewListState: LazyListState,
    headsetInListPane: Boolean,
    onRequestBluetoothPermissions: () -> Unit,
    onRequestNotificationAccess: () -> Unit,
    onOpenEarFitTest: () -> Unit,
) {
    // In list-detail the pane swaps sections side by side, with no depth to show.
    val transitions = if (headsetInListPane) fadeThroughTransitions() else sharedAxisTransitions()
    NavHost(
        navController = navController,
        startDestination = startPage.name,
        modifier = Modifier.fillMaxSize().widthIn(max = 1040.dp),
        enterTransition = { transitions.enter },
        exitTransition = { transitions.exit },
        popEnterTransition = { transitions.popEnter },
        popExitTransition = { transitions.popExit },
    ) {
        composable(Page.DEVICES.name) {
            DevicesPage(
                vm = vm,
                state = state,
                requestPermissions = onRequestBluetoothPermissions,
                onSetupComplete = navController::openHeadsetHome,
                onOpenDevice = navController::openHeadsetHome,
                onOpenPage = { navController.navigateToPage(it) },
            )
        }
        composable(Page.HEADSET.name) {
            if (headsetInListPane) {
                DetailPanePlaceholder()
                return@composable
            }
            HeadsetOverviewPage(
                vm = vm,
                connection = state,
                listState = headsetOverviewListState,
                onSelectDevice = { navController.navigateToPage(Page.DEVICES) },
                onOpenPage = { destination ->
                    if (destination == Page.EAR_FIT_TEST) onOpenEarFitTest()
                    else navController.navigateToPage(destination)
                },
            )
        }
        composable(Page.TOUCH.name) { HeadsetPage(vm, state, HeadsetSection.TOUCH) }
        composable(Page.CONNECTIONS.name) { HeadsetPage(vm, state, HeadsetSection.CONNECTIONS) }
        composable(Page.FEATURES.name) { HeadsetPage(vm, state, HeadsetSection.FEATURES) }
        composable(Page.SOUND_PROFILE.name) { SoundProfilePage(vm) }
        composable(Page.ANC_CYCLE.name) { AncCyclePage(vm) }
        composable(Page.DEVICE_INFO.name) { DeviceInfoPage(vm, state) }
        composable(Page.BATTERY_HISTORY.name) { BatteryHistoryPage(vm) }
        composable(Page.FIND_EARBUDS.name) { FindEarbudsPage(vm, state) }
        composable(Page.EAR_FIT_TEST.name) {
            LaunchedEffect(Unit) {
                navController.popBackStack()
                onOpenEarFitTest()
            }
        }
        composable(Page.AUDIO_TEST.name) { AudioDiagnosticsPage(vm, state) }
        composable(Page.PERSONALIZATION.name) {
            PersonalizationPage(vm, state) { navController.navigateToPage(Page.AUDIO_TEST) }
        }
        composable(Page.SETTINGS.name) {
            SettingsPage(
                vm = vm,
                state = state,
                openBle = {
                    vm.selectMode(TransportMode.BLE_EXPLORER)
                    navController.navigateToPage(Page.BLE)
                },
                openLogs = { navController.navigateToPage(Page.LOGS) },
                openAbout = { navController.navigateToPage(Page.ABOUT) },
                requestNotificationAccess = onRequestNotificationAccess,
            )
        }
        composable(Page.SCENARIOS.name) { ScenariosPage() }
        composable(Page.BLE.name) { BlePage(vm, state) }
        composable(Page.LOGS.name) { LogsPage(vm) }
        composable(Page.ABOUT.name) { AboutPage(vm) { navController.navigateToPage(Page.LICENSES) } }
        composable(Page.LICENSES.name) { LicensesPage() }
    }
}

/** In list-detail, a page picked from the list replaces the open one instead of stacking. */
private fun NavHostController.openDetail(destination: Page) {
    navigate(destination.name) {
        popUpTo(Page.HEADSET.name)
        launchSingleTop = true
    }
}

@Composable
private fun DetailPanePlaceholder() {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Icon(Symbols.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        Text(
            stringResource(R.string.detail_pane_empty_title),
            style = MaterialTheme.typography.titleLargeEmphasized,
        )
        Text(
            stringResource(R.string.detail_pane_empty_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Expanded window class (M3): from here the list and a page sit side by side. */
private val LIST_DETAIL_MIN_WIDTH = 840.dp
private val LIST_PANE_WIDTH = 400.dp
private val PANE_SPACING = 24.dp

private fun NavHostController.navigateToPage(destination: Page) {
    navigate(destination.name) { launchSingleTop = true }
}

/** Returns to the headset screen, making it the home screen if setup started on Devices. */
private fun NavHostController.openHeadsetHome() {
    if (!popBackStack(Page.HEADSET.name, inclusive = false)) {
        navigate(Page.HEADSET.name) {
            popUpTo(graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
}

@Composable
private fun NotificationEducationDialog(
    onDismiss: () -> Unit,
    onEnable: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Symbols.NotificationsActive, null) },
        title = { Text(stringResource(R.string.notification_permission_title)) },
        text = { Text(stringResource(R.string.notification_permission_detail)) },
        confirmButton = {
            Button(onClick = onEnable, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.notification_permission_enable)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.notification_permission_later)) }
        },
    )
}


internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val headsetPages = setOf(
    Page.HEADSET,
    Page.TOUCH,
    Page.CONNECTIONS,
    Page.FEATURES,
    Page.DEVICE_INFO,
    Page.BATTERY_HISTORY,
    Page.FIND_EARBUDS,
    Page.EAR_FIT_TEST,
    Page.PERSONALIZATION,
    Page.SOUND_PROFILE,
    Page.ANC_CYCLE,
)
