package com.example.tasama

import android.app.UiModeManager
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.content.ComponentName
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.content.ContextCompat
import com.example.tasama.domain.model.AppSettings
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.tasama.auth.GoogleSignInHelper
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.model.User
import com.example.tasama.domain.model.AppTheme
import com.example.tasama.domain.repository.SettingsRepository
import com.example.tasama.presentation.main.AuthState
import com.example.tasama.presentation.main.MainViewModel
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : AppCompatActivity() {
    
    private val authRepository: AuthRepository by inject()
    private val settingsRepository: SettingsRepository by inject()
    private val mainViewModel: MainViewModel by viewModel()
    private val loginViewModel: com.example.tasama.presentation.login.LoginViewModel by viewModel()
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private var initialChannelId by mutableStateOf<String?>(null)
    private var navigateToTab by mutableStateOf<String?>(null)
    private var notificationListenerAccessGranted by mutableStateOf(false)

    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> mainViewModel.setForeground(true)
            Lifecycle.Event.ON_STOP -> mainViewModel.setForeground(false)
            else -> {}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        android.util.Log.d("TasamaSplash", "MainActivity.onCreate - Started")
        
        var isSettingsLoaded by mutableStateOf(false)
        
        // Block splash screen until settings are loaded
        splashScreen.setKeepOnScreenCondition { !isSettingsLoaded }

        lifecycleScope.launch {
            settingsRepository.settings.collectLatest { settings ->
                setNightMode(settings.theme)
                isSettingsLoaded = true
            }
        }

        // Ensure authState flow is active by subscribing to it
        lifecycleScope.launch {
            mainViewModel.authState.collect { state ->
                android.util.Log.d("TasamaSplash", "MainActivity - observed AuthState: $state")
            }
        }
        val uiMode = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        android.util.Log.d("TasamaTheme", "MainActivity.onCreate - UI Mode: $uiMode (Night: ${android.content.res.Configuration.UI_MODE_NIGHT_YES}, Light: ${android.content.res.Configuration.UI_MODE_NIGHT_NO})")

        super.onCreate(savedInstanceState)
        refreshNotificationListenerAccess()
        com.example.tasama.util.initPlatformUtils(this)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycleObserver)
        requestNotificationPermission()

        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            android.util.Log.d("TasamaFCM", "Current token: $token")
        }

        handleIntent(intent)

        val googleSignInHelper = GoogleSignInHelper(this)

        setContent {
            val scope = rememberCoroutineScope()
            val settings by mainViewModel.settings.collectAsState()

            // Update System Night Mode reactively on Android
            LaunchedEffect(settings.theme) {
                setNightMode(settings.theme)
            }



            LaunchedEffect(Unit) {
                authRepository.userId.collectLatest { uid ->
                    if (uid != null) {
                        try {
                            val token = FirebaseMessaging.getInstance().token.await()
                            authRepository.updateFcmToken(uid, token)
                        } catch (error: Exception) {
                            android.util.Log.e("FCM", "Failed to retrieve/update FCM token", error)
                        }
                    }
                }
            }

            App(
                initialTheme = settings.theme,
                initialChannelId = initialChannelId,
                navigateToTab = navigateToTab,
                onChannelNavigated = { initialChannelId = null },
                onTabNavigated = { navigateToTab = null },
                notificationListenerAccessGranted = notificationListenerAccessGranted,
                onOpenNotificationListenerSettings = {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                },
                onGoogleSignInClick = {
                    println("[GOOGLE] MainActivity onGoogleSignInClick triggered. VM: ${loginViewModel.hashCode()}")
                    if (loginViewModel.uiState.value.isGoogleLoading) {
                        println("[GOOGLE] Already loading, ignoring click")
                        return@App
                    }

                    scope.launch {
                        println("[GOOGLE] Setting loading = true")
                        loginViewModel.setGoogleLoading(true)
                        println("[GOOGLE] current uiState.isGoogleLoading = ${loginViewModel.uiState.value.isGoogleLoading}")
                        
                        println("[GOOGLE] Launching googleSignInHelper.signIn()")
                        try {
                            val idToken = googleSignInHelper.signIn()
                            if (idToken != null) {
                                println("[GOOGLE] Got ID Token, signing into Firebase...")
                                try {
                                    authRepository.signInWithGoogle(idToken)
                                    println("[GOOGLE] Firebase Sign-In Successful")
                                    loginViewModel.setGoogleLoading(false)
                                } catch (e: Exception) {
                                    println("[GOOGLE] Firebase Sign-In Failed: ${e.message}")
                                    loginViewModel.setLoginError("Google Sign-In failed. Please try again.")
                                }
                            } else {
                                println("[GOOGLE] sign-in cancelled or failed (idToken is null)")
                                loginViewModel.setGoogleLoading(false)
                            }
                        } catch (e: Exception) {
                            println("[GOOGLE] Error during sign in process: ${e.message}")
                            val errorMessage = if (e.message?.contains("internet connection", ignoreCase = true) == true) {
                                e.message
                            } else {
                                "Google Sign-In failed. Please try again."
                            }
                            loginViewModel.setLoginError(errorMessage)
                        }
                    }
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshNotificationListenerAccess()
    }

    private fun refreshNotificationListenerAccess() {
        val component = ComponentName(this, com.example.tasama.service.BankNotificationListenerService::class.java)
            .flattenToString()
        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        notificationListenerAccessGranted = enabledListeners.split(':').any { it.equals(component, ignoreCase = true) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun requestNotificationPermission() {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun handleIntent(intent: Intent) {
        intent.getStringExtra("channelId")?.let {
            initialChannelId = it
        }

        val navigateTo = intent.getStringExtra("navigate_to")
        val type = intent.getStringExtra("type")

        if (navigateTo != null) {
            navigateToTab = navigateTo
        } else if (type != null) {
            // Map FCM type to tab destination if navigate_to is missing (e.g. background notifications)
            navigateToTab = when {
                type.startsWith("SAVINGS_") -> "savings"
                type.startsWith("CHAT_") || intent.hasExtra("channelId") -> "chat"
                else -> null
            }
        }
    }

    private fun setNightMode(theme: AppTheme) {
        val mode = when (theme) {
            AppTheme.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            AppTheme.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            AppTheme.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
            val applicationMode = when (theme) {
                AppTheme.LIGHT -> UiModeManager.MODE_NIGHT_NO
                AppTheme.DARK -> UiModeManager.MODE_NIGHT_YES
                AppTheme.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            }
            try {
                // Using reflection to set application night mode to avoid potential compilation issues
                // with property access if the environment is not synced correctly.
                val method = uiModeManager.javaClass.getMethod("setApplicationNightMode", Int::class.javaPrimitiveType)
                method.invoke(uiModeManager, applicationMode)
            } catch (e: Exception) {
                android.util.Log.e("TasamaTheme", "Failed to set application night mode", e)
            }
        }
    }

}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
