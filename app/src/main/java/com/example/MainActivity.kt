package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.auth.attemptAutoSignIn
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.SavedVehicleRepository
import com.example.data.VehicleAiRepository
import com.example.firebase.configureAppCheck
import com.example.ui.components.AccountMenuDialog
import com.example.ui.components.ManualVehicleSearchSheet
import com.example.ui.components.SimilarVehicleDetailSheet
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.SavedGarageScreen
import com.example.ui.screens.SavedVehicleDetailScreen
import com.example.ui.screens.ScanScreen
import com.example.ui.theme.VehiclueTheme
import com.example.viewmodel.VehiclueViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private object VehiclueRoutes {
    const val SCAN = "scan"
    const val GARAGE = "garage"
    const val GARAGE_DETAIL = "garage_detail/{vehicleId}"
    fun garageDetail(vehicleId: String) = "garage_detail/$vehicleId"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before rendering UI or creating ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            VehiclueTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    VehiclueAppNavigation()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
    }
}

@Composable
fun VehiclueAppNavigation(auth: FirebaseAuth = Firebase.auth) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    LaunchedEffect(Unit) {
        if (auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {},
                onUnauthenticated = {},
                scope = scope
            )
        }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            VehiclueMainShell(
                currentUserId = user.uid,
                userEmail = user.email,
                onSignOut = {
                    signOut(credentialManager, scope)
                }
            )
        }
    }
}

@Composable
private fun VehiclueMainShell(
    currentUserId: String,
    userEmail: String?,
    onSignOut: () -> Unit
) {
    val viewModel: VehiclueViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                VehiclueViewModel(
                    aiRepository = VehicleAiRepository(),
                    savedRepository = SavedVehicleRepository(db),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val scanState by viewModel.scanState.collectAsStateWithLifecycle()
    val savedVehiclesState by viewModel.filteredSavedVehicles.collectAsStateWithLifecycle()
    val similarLookupState by viewModel.similarLookupState.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val garageFilter by viewModel.garageFilter.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showAccountDialog by remember { mutableStateOf(false) }
    var showManualSearchSheet by remember { mutableStateOf(false) }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToastMessage()
        }
    }

    if (showAccountDialog) {
        AccountMenuDialog(
            userEmail = userEmail,
            onSignOut = {
                showAccountDialog = false
                onSignOut()
            },
            onDismiss = { showAccountDialog = false }
        )
    }

    ManualVehicleSearchSheet(
        visible = showManualSearchSheet,
        onDismiss = { showManualSearchSheet = false },
        onSubmitSearch = { year, make, model ->
            showManualSearchSheet = false
            viewModel.searchVehicleManually(year, make, model)
            if (currentRoute != VehiclueRoutes.SCAN) {
                navController.navigate(VehiclueRoutes.SCAN) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }
    )

    SimilarVehicleDetailSheet(
        state = similarLookupState,
        isSaving = isSaving,
        onSaveVehicle = { detected -> viewModel.saveDetectedVehicle(detected) },
        onInspectAnotherSimilar = { sim -> viewModel.inspectSimilarVehicle(sim) },
        onDismiss = { viewModel.dismissSimilarLookup() }
    )

    val showTopLevelNav = currentRoute == VehiclueRoutes.SCAN || currentRoute == VehiclueRoutes.GARAGE

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (showTopLevelNav && !useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        val scanSelected = currentRoute == VehiclueRoutes.SCAN
                        NavigationBarItem(
                            selected = scanSelected,
                            onClick = {
                                navController.navigate(VehiclueRoutes.SCAN) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (scanSelected) Icons.Filled.CenterFocusStrong else Icons.Outlined.CenterFocusStrong,
                                    contentDescription = stringResource(R.string.nav_scan)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_scan)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.testTag("nav_tab_scan")
                        )

                        val garageSelected = currentRoute == VehiclueRoutes.GARAGE
                        NavigationBarItem(
                            selected = garageSelected,
                            onClick = {
                                navController.navigate(VehiclueRoutes.GARAGE) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (garageSelected) Icons.Filled.Bookmarks else Icons.Outlined.Bookmarks,
                                    contentDescription = stringResource(R.string.nav_saved)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_saved)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.testTag("nav_tab_garage")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelNav && useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        val scanSelected = currentRoute == VehiclueRoutes.SCAN
                        NavigationRailItem(
                            selected = scanSelected,
                            onClick = {
                                navController.navigate(VehiclueRoutes.SCAN) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (scanSelected) Icons.Filled.CenterFocusStrong else Icons.Outlined.CenterFocusStrong,
                                    contentDescription = stringResource(R.string.nav_scan)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_scan)) },
                            modifier = Modifier.testTag("nav_rail_scan")
                        )

                        val garageSelected = currentRoute == VehiclueRoutes.GARAGE
                        NavigationRailItem(
                            selected = garageSelected,
                            onClick = {
                                navController.navigate(VehiclueRoutes.GARAGE) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (garageSelected) Icons.Filled.Bookmarks else Icons.Outlined.Bookmarks,
                                    contentDescription = stringResource(R.string.nav_saved)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_saved)) },
                            modifier = Modifier.testTag("nav_rail_garage")
                        )
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = VehiclueRoutes.SCAN,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(VehiclueRoutes.SCAN) {
                        ScanScreen(
                            scanState = scanState,
                            userEmail = userEmail,
                            isSaving = isSaving,
                            isVehicleSaved = { v -> viewModel.isVehicleSaved(v) },
                            onBitmapCaptured = { bmp -> viewModel.scanVehicleBitmap(bmp) },
                            onSelectDetectedVehicle = { idx -> viewModel.selectDetectedVehicle(idx) },
                            onSaveVehicle = { vehicle, note -> viewModel.saveDetectedVehicle(vehicle, note) },
                            onInspectSimilarVehicle = { sim -> viewModel.inspectSimilarVehicle(sim) },
                            onOpenManualSearch = { showManualSearchSheet = true },
                            onResetScan = { viewModel.resetScan() },
                            onAccountClick = { showAccountDialog = true }
                        )
                    }

                    composable(VehiclueRoutes.GARAGE) {
                        SavedGarageScreen(
                            vehiclesState = savedVehiclesState,
                            searchQuery = searchQuery,
                            garageFilter = garageFilter,
                            userEmail = userEmail,
                            onSearchQueryChange = { q -> viewModel.setSearchQuery(q) },
                            onFilterChange = { f -> viewModel.setGarageFilter(f) },
                            onVehicleClick = { vehicle ->
                                navController.navigate(VehiclueRoutes.garageDetail(vehicle.id))
                            },
                            onToggleStarred = { vehicle -> viewModel.toggleStarred(vehicle) },
                            onDeleteVehicle = { vehicle -> viewModel.deleteSavedVehicle(vehicle.id) },
                            onNavigateToScan = {
                                navController.navigate(VehiclueRoutes.SCAN) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            onOpenManualSearch = { showManualSearchSheet = true },
                            onAccountClick = { showAccountDialog = true }
                        )
                    }

                    composable(
                        route = VehiclueRoutes.GARAGE_DETAIL,
                        arguments = listOf(navArgument("vehicleId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val vehicleId = backStackEntry.arguments?.getString("vehicleId").orEmpty()
                        val vehicle = viewModel.getSavedVehicleById(vehicleId)
                        SavedVehicleDetailScreen(
                            vehicle = vehicle,
                            onBack = { navController.popBackStack() },
                            onToggleStarred = { v -> viewModel.toggleStarred(v) },
                            onUpdateNote = { id, note -> viewModel.updateVehicleNote(id, note) },
                            onDelete = { v -> viewModel.deleteSavedVehicle(v.id) },
                            onInspectSimilar = { sim -> viewModel.inspectSimilarVehicle(sim) }
                        )
                    }
                }
            }
        }
    }
}
