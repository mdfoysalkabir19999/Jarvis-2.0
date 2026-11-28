package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.data.auth.authStateFlow
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiRepository
import com.example.data.repository.OpenJarvisRepository
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BriefsScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.ModesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.viewmodel.BriefsViewModel
import com.example.ui.viewmodel.ChatViewModel
import com.example.ui.viewmodel.ModesViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

const val ROUTE_CHAT = "chat"
const val ROUTE_MODES = "modes"
const val ROUTE_BRIEFS = "briefs"
const val ROUTE_SETTINGS = "settings"

private data class NavDestinationItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val topLevelDestinations = listOf(
    NavDestinationItem(
        route = ROUTE_CHAT,
        labelRes = R.string.nav_assistant,
        selectedIcon = Icons.Rounded.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome,
        testTag = "nav_assistant"
    ),
    NavDestinationItem(
        route = ROUTE_MODES,
        labelRes = R.string.nav_modes,
        selectedIcon = Icons.Rounded.Tune,
        unselectedIcon = Icons.Outlined.Tune,
        testTag = "nav_modes"
    ),
    NavDestinationItem(
        route = ROUTE_BRIEFS,
        labelRes = R.string.nav_briefs,
        selectedIcon = Icons.Rounded.Checklist,
        unselectedIcon = Icons.Outlined.Checklist,
        testTag = "nav_briefs"
    ),
    NavDestinationItem(
        route = ROUTE_SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings"
    )
)

@Composable
fun AppRoot() {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedWorkspace(currentUserId = user.uid)
        }
    }
}

@Composable
private fun AuthenticatedWorkspace(currentUserId: String) {
    val chatViewModel: ChatViewModel = viewModel(
        key = "chat_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val dbId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(dbId)
                ChatViewModel(
                    repository = OpenJarvisRepository(db),
                    aiRepository = AiRepository(),
                    preferencesRepository = UserPreferencesRepository(app),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val modesViewModel: ModesViewModel = viewModel(
        key = "modes_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val dbId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(dbId)
                ModesViewModel(
                    repository = OpenJarvisRepository(db),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val briefsViewModel: BriefsViewModel = viewModel(
        key = "briefs_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val dbId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(dbId)
                BriefsViewModel(
                    repository = OpenJarvisRepository(db),
                    aiRepository = AiRepository(),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val settingsViewModel: SettingsViewModel = viewModel(
        key = "settings_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                SettingsViewModel(UserPreferencesRepository(app))
            }
        }
    )

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_CHAT

    fun navigateToTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        if (useNavRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    topLevelDestinations.forEach { dest ->
                        val selected = currentRoute == dest.route
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateToTab(dest.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = stringResource(dest.labelRes)
                                )
                            },
                            label = { Text(stringResource(dest.labelRes)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.testTag(dest.testTag)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .imePadding()
                ) {
                    WorkspaceNavHost(
                        navController = navController,
                        chatViewModel = chatViewModel,
                        modesViewModel = modesViewModel,
                        briefsViewModel = briefsViewModel,
                        settingsViewModel = settingsViewModel,
                        onNavigateToChat = { navigateToTab(ROUTE_CHAT) }
                    )
                }
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        topLevelDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .imePadding()
                ) {
                    WorkspaceNavHost(
                        navController = navController,
                        chatViewModel = chatViewModel,
                        modesViewModel = modesViewModel,
                        briefsViewModel = briefsViewModel,
                        settingsViewModel = settingsViewModel,
                        onNavigateToChat = { navigateToTab(ROUTE_CHAT) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceNavHost(
    navController: androidx.navigation.NavHostController,
    chatViewModel: ChatViewModel,
    modesViewModel: ModesViewModel,
    briefsViewModel: BriefsViewModel,
    settingsViewModel: SettingsViewModel,
    onNavigateToChat: () -> Unit
) {
    NavHost(
        navController = navController,
        startDestination = ROUTE_CHAT,
        modifier = Modifier.fillMaxSize()
    ) {
        composable(ROUTE_CHAT) {
            ChatScreen(viewModel = chatViewModel)
        }
        composable(ROUTE_MODES) {
            ModesScreen(
                viewModel = modesViewModel,
                onLaunchMode = { name, systemPrompt ->
                    chatViewModel.startNewChat(modeName = name, systemPrompt = systemPrompt)
                    onNavigateToChat()
                }
            )
        }
        composable(ROUTE_BRIEFS) {
            BriefsScreen(viewModel = briefsViewModel)
        }
        composable(ROUTE_SETTINGS) {
            SettingsScreen(
                viewModel = settingsViewModel,
                onSignedOut = {}
            )
        }
    }
}
