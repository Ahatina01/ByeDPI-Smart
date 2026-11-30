package com.byedpi.smart.ui

import android.app.Activity
import android.net.VpnService
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import com.byedpi.smart.data.Mode
import com.byedpi.smart.utility.getPreferences
import com.byedpi.smart.utility.mode

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
        private const val VPN_PERMISSION_REQUEST = 100
    }

    private lateinit var viewModel: AppViewModel

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                viewModel.doConnect()
            } else {
                Log.w(TAG, "VPN permission denied")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        viewModel = ViewModelProvider(this)[AppViewModel::class.java]

        val preferences = getPreferences()
        com.byedpi.smart.utility.SettingsUtils.setLang(preferences.getString("language", "system") ?: "system")
        com.byedpi.smart.utility.SettingsUtils.setTheme(preferences.getString("app_theme", "system") ?: "system")

        setContent {
            val themePref by viewModel.themePref.collectAsState()
            ByeDPISmartTheme(themePref) {
                AppNav(
                    viewModel = viewModel,
                    onConnectRequested = { requestConnect() },
                )
            }
        }
    }

    private fun requestConnect() {
        val mode = getPreferences().mode()
        if (mode == Mode.VPN) {
            val prepare = VpnService.prepare(this)
            if (prepare != null) {
                vpnPermissionLauncher.launch(prepare)
                return
            }
        }
        viewModel.doConnect()
    }
}
