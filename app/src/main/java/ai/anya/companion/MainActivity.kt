package ai.anya.companion

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import ai.anya.companion.core.data.local.AppLocale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import ai.anya.companion.core.designsystem.theme.AnyaTheme
import ai.anya.companion.core.domain.repository.AppUpdateMonitor
import ai.anya.companion.core.domain.repository.ConnectionRepository
import ai.anya.companion.core.domain.repository.SessionRepository
import ai.anya.companion.core.domain.repository.ThemeRepository
import ai.anya.companion.navigation.AnyaNavHost
import ai.anya.companion.notify.CompanionNotifier
import ai.anya.companion.feature.settings.NotificationOnboarding
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var pairUri by mutableStateOf<String?>(null)
    private var notificationChat by mutableStateOf<Pair<String, String?>?>(null)
    private var openAbout by mutableStateOf(false)

    @Inject
    lateinit var connectionRepository: ConnectionRepository

    @Inject
    lateinit var sessionRepository: SessionRepository

    @Inject
    lateinit var updateMonitor: AppUpdateMonitor

    @Inject
    lateinit var themeRepository: ThemeRepository

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) sessionRepository.requestDeliverySync()
        }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeIntent(intent)
        enableEdgeToEdge()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                connectionRepository.backgroundConnectionRequested.collect { enabled ->
                    val service = Intent(this@MainActivity, KeepAliveService::class.java)
                    if (enabled) {
                        try {
                            ContextCompat.startForegroundService(this@MainActivity, service)
                        } catch (error: IllegalStateException) {
                            timber.log.Timber.w(error, "Could not start messaging service while leaving foreground")
                        }
                    } else {
                        stopService(service)
                    }
                }
            }
        }
        setContent {
            val theme by themeRepository.theme.collectAsState()
            val darkTheme = theme.resolvesDark(isSystemInDarkTheme())
            val view = LocalView.current
            SideEffect {
                val insets = WindowCompat.getInsetsController(window, view)
                insets.isAppearanceLightStatusBars = !darkTheme
                insets.isAppearanceLightNavigationBars = !darkTheme
            }
            AnyaTheme(darkTheme = darkTheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var showSplash by remember { mutableStateOf(savedInstanceState == null) }
                    Box(modifier = Modifier.fillMaxSize()) {
                        AnyaNavHost(
                            initialPairUri = pairUri,
                            notificationChat = notificationChat,
                            onChatConsumed = {
                                notificationChat = null
                                intent?.removeExtra("sessionId")
                                intent?.removeExtra("messageId")
                            },
                            openAbout = openAbout,
                            onOpenAboutConsumed = { openAbout = false },
                        )
                        if (showSplash) {
                            MascotSplash(darkTheme = darkTheme, onFinished = { showSplash = false })
                        } else {
                            NotificationOnboarding(onRequestPermission = ::requestNotificationPermissionIfNeeded)
                        }
                    }
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        // Background sockets are often silently killed by the OS / carrier NAT;
        // verify and reconnect as soon as the user comes back.
        connectionRepository.nudge()
        sessionRepository.requestDeliverySync()
        updateMonitor.onForeground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntent(intent)
    }

    private fun consumeIntent(intent: Intent?) {
        pairUri = intent?.dataString
        notificationChat = intent?.getStringExtra("sessionId")?.let { it to intent.getStringExtra("messageId") }
        if (intent?.getBooleanExtra(CompanionNotifier.EXTRA_OPEN_ABOUT, false) == true) {
            openAbout = true
        }
    }
}
