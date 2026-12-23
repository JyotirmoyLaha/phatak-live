package com.phataklive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.phataklive.update.UpdateChecker
import kotlinx.coroutines.launch
import com.phataklive.ui.MainScreen
import com.phataklive.ui.PhatakTheme
import com.phataklive.ui.isDark
import android.graphics.Color
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/**
 * Permission flow: the app explains why it needs location (onboarding screen) before the system dialog,
 * asks only for location (precise or approximate, both work), tells "denied" from "denied permanently"
 * and then offers Settings, and re-checks when the user comes back from Settings.
 */
class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.isEmpty()) return@registerForActivityResult      // the dialog was interrupted, not answered
        val granted = res[Manifest.permission.ACCESS_FINE_LOCATION] == true || res[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        // closing the very first dialog without an answer looks the same as "never ask again": ask once more before
        // sending the user to Settings
        val first = !prefs.getBoolean("asked_location", false)
        prefs.edit().putBoolean("asked_location", true).apply()
        vm.onLocationAccess(
            when {
                granted -> LocationAccess.GRANTED
                // after a refusal Android only shows the dialog again while a rationale is allowed
                !first && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) -> LocationAccess.BLOCKED
                else -> LocationAccess.DENIED
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 1.3.0-1.3.6 had a Route tab with trip alerts; it was removed. Clear its leftover notification and channels.
        runCatching {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm.cancel(41); nm.cancel(42)
            nm.deleteNotificationChannel("trip"); nm.deleteNotificationChannel("trip_alert")
        }
        // once per launch: drop any old downloaded update (onStart looks for a newer release)
        if (savedInstanceState == null) lifecycleScope.launch { runCatching { UpdateChecker.clearCache(this@MainActivity) } }
        setContent {
            val theme by vm.state.collectAsState()
            val dark = isDark(theme.theme)
            // the header is navy in both themes, so status-bar icons stay light; the nav bar follows the theme
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                )
                onDispose { }
            }
            PhatakTheme(theme.theme) {
                MainScreen(
                    vm,
                    onRequestLocation = ::requestLocation,
                    onOpenAppSettings = { openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) },
                    onOpenLocationSettings = { openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // also catches a permission granted in Settings or GPS switched on while the app was in the background
        if (hasLocation()) vm.onLocationAccess(LocationAccess.GRANTED)
        vm.onForeground(true)
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { UpdateChecker.check() }
    }

    // not onPause: in split screen the app stays visible, and must stay up to date, while another app has the focus
    override fun onStop() {
        vm.onForeground(false)
        super.onStop()
    }

    /** A few phones have no page for one of these settings; the main Settings always exists. */
    private fun openSettings(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestLocation() {
        askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
}
