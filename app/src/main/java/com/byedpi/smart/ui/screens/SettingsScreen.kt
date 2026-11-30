package com.byedpi.smart.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.byedpi.smart.R
import com.byedpi.smart.data.AppInfo
import com.byedpi.smart.ui.AppViewModel
import com.byedpi.smart.ui.SectionHeader
import com.byedpi.smart.utility.DiagnosticUtils
import com.byedpi.smart.utility.PermissionUtils
import com.byedpi.smart.utility.SettingsUtils
import com.byedpi.smart.utility.checkIp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(viewModel: AppViewModel) {
    val prefs by viewModel.prefs.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var reportText by remember { mutableStateOf<String?>(null) }
    var showResetDialog by remember { mutableStateOf(false) }
    var appsExpanded by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var selectedApps by remember { mutableStateOf<Set<String>>(emptySet()) }
    var appsQuery by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        selectedApps = context.getSharedPreferences(
            "${context.packageName}_preferences", android.content.Context.MODE_PRIVATE
        ).getStringSet("selected_apps", emptySet())?.toSet() ?: emptySet()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let {
            SettingsUtils.exportSettings(
                context, it,
                setOf(
                    SettingsUtils.Section.SETTINGS,
                    SettingsUtils.Section.HISTORY,
                    SettingsUtils.Section.APPS,
                    SettingsUtils.Section.DOMAIN_LISTS,
                ),
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            val import = SettingsUtils.readSettings(context, it)
            if (import != null) {
                SettingsUtils.importSettings(
                    context, import,
                    SettingsUtils.getAvailableSections(import),
                ) {
                    viewModel.refreshPrefs()
                    (context as? AppCompatActivity)?.recreate()
                }
            }
        }
    }

    fun loadApps(query: String = "") {
        scope.launch {
            apps = null
            val list = withContext(Dispatchers.IO) {
                val manager = context.packageManager
                val infoList = manager.getInstalledApplications(0).map { appInfo ->
                    AppInfo(
                        appName = appInfo.loadLabel(manager).toString(),
                        packageName = appInfo.packageName,
                        isSelected = appInfo.packageName in selectedApps,
                    )
                }
                val filtered = if (query.isBlank()) infoList
                else infoList.filter {
                    it.appName.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                }
                filtered.sortedBy { it.appName.lowercase() }
            }
            apps = list
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item { SectionHeader(stringResource(R.string.settings_category_engine)) }

        item {
            ChoiceRow(
                title = stringResource(R.string.engine_mode),
                options = listOf(
                    stringResource(R.string.engine_mode_vpn) to "vpn",
                    stringResource(R.string.engine_mode_proxy) to "proxy",
                ),
                selectedValue = prefs.mode.name.lowercase(),
                onSelect = { value ->
                    viewModel.updatePrefs { putString("byedpi_mode", value) }
                },
            )
        }
        item {
            SwitchRow(
                title = stringResource(R.string.engine_cmd_enable),
                checked = prefs.cmdEnable,
                onChange = { viewModel.updatePrefs { putBoolean("byedpi_enable_cmd_settings", it) } },
            )
        }
        item {
            OutlinedTextField(
                value = prefs.cmdArgs,
                onValueChange = { viewModel.updatePrefs { putString("byedpi_cmd_args", it) } },
                label = { Text(stringResource(R.string.engine_cmd_args)) },
                placeholder = { Text(stringResource(R.string.engine_cmd_args_hint)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                minLines = 1,
                maxLines = 4,
                enabled = prefs.cmdEnable,
            )
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = prefs.proxyIp,
                    onValueChange = {
                        if (checkIp(it)) viewModel.updatePrefs { putString("byedpi_proxy_ip", it) }
                    },
                    label = { Text(stringResource(R.string.engine_proxy_ip)) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = prefs.proxyPort,
                    onValueChange = {
                        it.toIntOrNull()?.let { port ->
                            if (port in 1..65535) viewModel.updatePrefs { putString("byedpi_proxy_port", it) }
                        }
                    },
                    label = { Text(stringResource(R.string.engine_proxy_port)) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = prefs.dnsIp,
                    onValueChange = {
                        if (checkIp(it)) viewModel.updatePrefs { putString("dns_ip", it) }
                    },
                    label = { Text(stringResource(R.string.engine_dns)) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = prefs.sni,
                    onValueChange = { viewModel.updatePrefs { putString("test_settings_sni", it) } },
                    label = { Text(stringResource(R.string.engine_sni)) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }
        }
        item {
            SwitchRow(
                title = stringResource(R.string.engine_ipv6),
                checked = prefs.ipv6,
                onChange = { viewModel.updatePrefs { putBoolean("ipv6_enable", it) } },
            )
        }

        item { SectionHeader(stringResource(R.string.settings_category_auto)) }
        item {
            SwitchRow(
                title = stringResource(R.string.auto_mode_enable),
                checked = prefs.autoMode,
                onChange = { viewModel.setAutoMode(it) },
            )
        }
        item {
            SwitchRow(
                title = stringResource(R.string.auto_mode_lite),
                checked = prefs.lite,
                onChange = { viewModel.updatePrefs { putBoolean("auto_mode_lite", it) } },
            )
        }
        item {
            SwitchRow(
                title = stringResource(R.string.auto_optimize_on_connect),
                checked = prefs.optimizeOnConnect,
                onChange = { viewModel.updatePrefs { putBoolean("auto_optimize_on_connect", it) } },
            )
        }
        item {
            SwitchRow(
                title = stringResource(R.string.auto_monitoring),
                subtitle = stringResource(R.string.auto_monitoring_summary),
                checked = prefs.monitoring,
                onChange = { viewModel.updatePrefs { putBoolean("auto_monitoring", it) } },
            )
        }
        item {
            SwitchRow(
                title = stringResource(R.string.auto_min_battery),
                checked = prefs.minBattery,
                onChange = { viewModel.updatePrefs { putBoolean("auto_min_battery", it) } },
            )
        }

        item { SectionHeader(stringResource(R.string.settings_category_apps)) }
        item {
            ChoiceRow(
                title = stringResource(R.string.apps_filter),
                options = listOf(
                    stringResource(R.string.apps_filter_disable) to "disable",
                    stringResource(R.string.apps_filter_whitelist) to "whitelist",
                    stringResource(R.string.apps_filter_blacklist) to "blacklist",
                ),
                selectedValue = prefs.applistType,
                onSelect = { viewModel.updatePrefs { putString("applist_type", it) } },
            )
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.apps_select) + " (${selectedApps.size})",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            appsExpanded = !appsExpanded
                            if (appsExpanded && apps == null) loadApps()
                        },
                )
                if (appsExpanded) {
                    TextButton(onClick = { appsExpanded = !appsExpanded }) {
                        Text(if (apps == null) "…" else "−")
                    }
                }
            }
        }
        if (appsExpanded) {
            item {
                OutlinedTextField(
                    value = appsQuery,
                    onValueChange = {
                        appsQuery = it
                        loadApps(it)
                    },
                    label = { Text("…") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    singleLine = true,
                )
            }
            if (apps == null) {
                item { CircularProgressIndicator(Modifier.padding(16.dp)) }
            } else {
                items((apps ?: emptyList()), key = { it.packageName }) { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedApps = if (app.packageName in selectedApps) {
                                    selectedApps - app.packageName
                                } else {
                                    selectedApps + app.packageName
                                }
                                viewModel.updatePrefs {
                                    putStringSet("selected_apps", selectedApps)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = app.packageName in selectedApps,
                            onCheckedChange = { checked ->
                                selectedApps = if (checked) {
                                    selectedApps + app.packageName
                                } else {
                                    selectedApps - app.packageName
                                }
                                viewModel.updatePrefs {
                                    putStringSet("selected_apps", selectedApps)
                                }
                            },
                        )
                        Text(
                            text = app.appName,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        }

        item { SectionHeader(stringResource(R.string.settings_category_ui)) }
        item {
            ChoiceRow(
                title = stringResource(R.string.ui_theme),
                options = listOf(
                    stringResource(R.string.ui_theme_system) to "system",
                    stringResource(R.string.ui_theme_light) to "light",
                    stringResource(R.string.ui_theme_dark) to "dark",
                ),
                selectedValue = prefs.theme,
                onSelect = { value ->
                    viewModel.updatePrefs { putString("app_theme", value) }
                    SettingsUtils.setTheme(value)
                },
            )
        }
        item {
            ChoiceRow(
                title = stringResource(R.string.ui_language),
                options = listOf(
                    stringResource(R.string.ui_language_system) to "system",
                    "Русский" to "ru",
                    "English" to "en",
                ),
                selectedValue = prefs.language,
                onSelect = { value ->
                    viewModel.updatePrefs { putString("language", value) }
                    SettingsUtils.setLang(value)
                },
            )
        }

        item { SectionHeader(stringResource(R.string.settings_category_diagnostics)) }
        item {
            SwitchRow(
                title = stringResource(R.string.settings_autostart),
                checked = prefs.autostart,
                onChange = { viewModel.updatePrefs { putBoolean("autostart", it) } },
            )
        }
        item {
            TextButton(
                onClick = { PermissionUtils.requestBatteryOptimization(context) },
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                Text(stringResource(R.string.battery_optimization))
            }
        }
        item {
            TextButton(
                onClick = { reportText = DiagnosticUtils.buildReport(context) },
                modifier = Modifier.padding(horizontal = 16.dp),
            ) {
                Text(stringResource(R.string.diagnostics_build_report))
            }
        }
        item {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = { exportLauncher.launch("byedpi-smart-settings.json") }) {
                    Text(stringResource(R.string.settings_export))
                }
                TextButton(onClick = { importLauncher.launch(arrayOf("application/json")) }) {
                    Text(stringResource(R.string.settings_import))
                }
                TextButton(onClick = { showResetDialog = true }) {
                    Text(stringResource(R.string.settings_reset))
                }
            }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item {
            Text(
                text = "ByeDPI Smart ${com.byedpi.smart.BuildConfig.VERSION_NAME}\n" +
                    "GPL-3.0 · ByeByeDPI (romanvht) · byedpi (hufrea) · hev-socks5-tunnel (heiher)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }

    if (reportText != null) {
        Dialog(onDismissRequest = { reportText = null }) {
            androidx.compose.material3.Surface {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        reportText ?: "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = {
                        com.byedpi.smart.utility.ClipboardUtils.copy(context, reportText ?: "")
                        reportText = null
                    }) {
                        Text(stringResource(R.string.diagnostics_copy))
                    }
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.settings_reset)) },
            text = { Text(stringResource(R.string.settings_reset_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showResetDialog = false
                    SettingsUtils.resetSettings(context) {
                        viewModel.refreshPrefs()
                        (context as? AppCompatActivity)?.recreate()
                    }
                }) {
                    Text(stringResource(R.string.common_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.common_no))
                }
            },
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    options: List<Pair<String, String>>,
    selectedValue: String,
    onSelect: (String) -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Row(
            modifier = Modifier.padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (label, value) ->
                FilterChip(
                    selected = selectedValue == value,
                    onClick = { onSelect(value) },
                    label = { Text(label, maxLines = 1) },
                )
            }
        }
    }
}
