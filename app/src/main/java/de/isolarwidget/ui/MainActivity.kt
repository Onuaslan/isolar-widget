package de.isolarwidget.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.sp
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.ui.theme.Pv
import de.isolarwidget.ui.theme.PvTheme
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.isolarwidget.data.api.Region
import de.isolarwidget.data.auth.OAuth
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.settings.Settings
import android.Manifest
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import de.isolarwidget.live.Background
import de.isolarwidget.live.Notifier
import de.isolarwidget.logic.DayEnergy
import java.time.LocalDate

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Startanimation nur beim normalen Öffnen, nicht nach Drehung oder Rücksprung vom Login
        val playSplash = savedInstanceState == null && intent?.data == null
        handleIntent(intent)
        setContent {
            val cfg by vm.settings.collectAsStateWithLifecycle()
            PvTheme(cfg.theme, cfg.accent) {
                var splash by rememberSaveable { mutableStateOf(playSplash) }
                val ui by vm.ui.collectAsStateWithLifecycle()
                val snap by vm.snapshot.collectAsStateWithLifecycle()
                val history by vm.history.collectAsStateWithLifecycle()
                Box(Modifier.fillMaxSize().background(Pv.background)) {
                    if (splash) SplashScreen { splash = false } else Screen(ui, snap, cfg, history)
                }
            }
        }
    }

    /** Bei jeder Rückkehr aus den Einstellungen neu geprüft. */
    private var backgroundAllowed by mutableStateOf(true)

    override fun onResume() {
        super.onResume()
        backgroundAllowed = Background.allowed(this)
        vm.onForeground()
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        when {
            data.scheme == "isolarwidget" && data.host == "setup" -> vm.applyPortalUrl(data.toString())
            data.toString().startsWith(OAuth.REDIRECT_URI) -> vm.handleRedirect(data)
        }
    }

    private fun openLogin() {
        val url = vm.loginUrl() ?: return
        CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(url))
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen(ui: UiState, snap: PvSnapshot, cfg: Settings, history: Map<LocalDate, DayEnergy>) {
        // Ohne Anmeldung direkt die Einrichtung zeigen
        var showSettings by rememberSaveable { mutableStateOf(!ui.loggedIn) }
        // Android 13+: Erlaubnis für Daueranzeige und Hinweise einmal erfragen, sobald eine Anlage gewählt ist
        val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) vm.onForeground()
        }
        val outlook by vm.outlook.collectAsStateWithLifecycle()
        val locationMessage by vm.locationMessage.collectAsStateWithLifecycle()
        val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) vm.usePhoneLocation() else vm.locationDenied()
        }
        val usePhoneLocation: () -> Unit = {
            if (de.isolarwidget.data.forecast.PhoneLocation.hasPermission(this@MainActivity)) vm.usePhoneLocation()
            else locationPermission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        var asked by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(ui.selectedPlantName) {
            if (!asked && ui.selectedPlantName != null && Build.VERSION.SDK_INT >= 33 && !Notifier.canPost(this@MainActivity)) {
                asked = true
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        var showLiveCheck by rememberSaveable { mutableStateOf(false) }
        val homeScroll = rememberScrollState()
        if (showLiveCheck) {
            // Nach Neustart des Prozesses ist die Ansicht noch offen, das Ergebnis aber weg
            LaunchedEffect(Unit) { if (ui.liveCheck == null) vm.runLiveCheck() }
            LiveCheckScreen(ui.liveCheck, ui.liveCheckBusy, onRefresh = { vm.runLiveCheck() }, onBack = { showLiveCheck = false })
            return
        }
        var showHomeTest by rememberSaveable { mutableStateOf(false) }
        if (showHomeTest) {
            HomeTestScreen(
                ui.homeTest, ui.homeTestBusy, ui.home.enabled,
                onEnable = { vm.setHomeEnabled(true) }, onRetry = { vm.testHome() }, onBack = { showHomeTest = false },
            )
            return
        }
        val liveCheckEntry: @Composable () -> Unit = {
            if (ui.loggedIn && ui.selectedPlantName != null) LiveCheckEntry(ui.liveCheckNew) { vm.openLiveCheck(); showLiveCheck = true }
        }
        // Herunterziehen = sofort neu abrufen
        PullToRefreshBox(isRefreshing = snap.syncing, onRefresh = { vm.syncNow() }, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            Column(
                Modifier.fillMaxSize().verticalScroll(homeScroll)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AppHeader(snap, ui.selectedPlantName, cfg.staleMin, cfg.offlineMin)
                if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Pv.Turquoise, trackColor = Pv.Tile)
                ui.message?.let { Text(it, color = Pv.Turquoise, fontSize = 14.sp) }
                snap.message?.takeIf { snap.status != SyncStatus.OK }?.let { Text(it, color = Pv.Salmon, fontSize = 14.sp) }

                if (wide) {
                    // Aufgeklappt (Honor Magic V6) und Querformat: zwei Spalten, gleiche Größen wie im Hochformat
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            HeroCard(snap, onRefresh = { vm.syncNow() })
                            SunForecastCard(outlook, cfg, snap, onSetup = { showSettings = true })
                            DayTiles(snap.values)
                            liveCheckEntry()
                            NowCard(snap, cfg)
                            WeekMiniCard(history, snap.values)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            DayCurveCard(snap)
                            TodayCard(snap.values)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                        YieldsCard(history, snap.values, Modifier.weight(1f))
                        SavingsSection(history, snap.values, cfg, Modifier.weight(1f))
                    }
                } else {
                    HeroCard(snap, onRefresh = { vm.syncNow() })
                    SunForecastCard(outlook, cfg, snap, onSetup = { showSettings = true })
                    DayTiles(snap.values)
                    liveCheckEntry()
                    DayCurveCard(snap)
                    YieldsCard(history, snap.values)
                    TodayCard(snap.values)
                    SavingsSection(history, snap.values, cfg)
                }

                PvCard {
                    CardTitle("Verbindung")
                    Text(
                        if (ui.loggedIn) "iSolarCloud (${ui.region.label}) · Anlage „${ui.selectedPlantName ?: "keine gewählt"}“"
                        else "Noch nicht mit iSolarCloud verbunden",
                        color = Pv.Sub, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    SoftButton(if (showSettings) "Einstellungen schließen" else "Einstellungen & Zugang") { showSettings = !showSettings }
                }
                AnimatedVisibility(showSettings) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        AccessSettings(ui)
                        if (ui.loggedIn) {
                            val update: ((Settings) -> Settings) -> Unit = { t -> vm.updateSettings(t) }
                            val askPermission = {
                                if (Build.VERSION.SDK_INT >= 33 && !Notifier.canPost(this@MainActivity)) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            LiveCard(cfg, { t -> askPermission(); update(t) }, ::openAppSettings)
                            HomeModeCard(ui.home, vm::editHome, vm::setHomeEnabled) { vm.testHome(); showHomeTest = true }
                            NotificationsCard(cfg) { t -> askPermission(); update(t) }
                            val wpInstalled = remember { de.isolarwidget.link.HeatPumpLink.isInstalled(this@MainActivity) }
                            val (wpCheck, wpSentMs) = remember { de.isolarwidget.settings.AppSettings.get(this@MainActivity).heatPumpCheck }
                                .collectAsStateWithLifecycle(null to null).value
                            val pause by remember { de.isolarwidget.settings.AppSettings.get(this@MainActivity).syncPause }
                                .collectAsStateWithLifecycle(null)
                            WpControlCard(cfg, de.isolarwidget.logic.HeatPumpStatus.of(cfg.heatPumpLink, wpInstalled, wpCheck, wpSentMs),
                                backgroundAllowed, pause?.text(), { Background.openSettings(this@MainActivity) }, update)
                            ForecastSettingsCard(cfg, update, usePhoneLocation, locationMessage)
                            PricesCard(cfg, update)
                            AppearanceCard(cfg, update)
                        }
                    }
                }
                Text(
                    "PV Control ist keine App von Sungrow. iSolarCloud ist eine Marke der Sungrow Power Supply Co., Ltd.",
                    color = Pv.Sub.copy(alpha = 0.7f), fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )
            }
        }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AccessSettings(ui: UiState) {
        var pasted by remember { mutableStateOf("") }
        var portalUrl by remember { mutableStateOf("") }
        PvCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardTitle("Zugang (iSolarCloud Developer-Portal)")
                var expanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(
                        value = ui.region.label, onValueChange = {}, readOnly = true, label = { Text("Region") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        Region.entries.forEach { r ->
                            DropdownMenuItem(text = { Text(r.label) }, onClick = {
                                vm.edit { it.copy(region = r) }; expanded = false
                            })
                        }
                    }
                }
                Text(
                    "Region muss zum Server deiner Developer-App passen. Am einfachsten die Authorize-URL " +
                        "aus dem Developer-Portal unten einfügen, dann werden Region und ID übernommen.",
                    color = Pv.Sub, fontSize = 13.sp,
                )
                OutlinedTextField(portalUrl, { portalUrl = it },
                    label = { Text("Einrichtungs-Link oder Authorize-URL einfügen") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                if (portalUrl.isNotBlank()) TextButton(onClick = { vm.applyPortalUrl(portalUrl); portalUrl = "" }) {
                    Text("Aus URL übernehmen")
                }
                OutlinedTextField(ui.appKey, { v -> vm.edit { it.copy(appKey = v) } },
                    label = { Text("Appkey") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(ui.secretKey, { v -> vm.edit { it.copy(secretKey = v) } },
                    label = { Text("Secret Key (x-access-key)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(ui.appId, { v -> vm.edit { it.copy(appId = v) } },
                    label = { Text("Application-ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Redirect-URL im Portal: ${OAuth.REDIRECT_URI}", color = Pv.Sub, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GradientButton(if (ui.loggedIn) "Neu verbinden" else "Bei iSolarCloud anmelden", enabled = !ui.busy, onClick = ::openLogin)
                    if (ui.loggedIn) OutlinedButton(onClick = { vm.logout() }) { Text("Abmelden") }
                }
                // Fallback, falls der Browser nicht in die App zurückspringt.
                OutlinedTextField(pasted, { pasted = it }, label = { Text("Oder Redirect-URL einfügen") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                if (pasted.isNotBlank()) TextButton(onClick = { vm.handleRedirect(Uri.parse(pasted.trim())); pasted = "" }) {
                    Text("Code übernehmen")
                }
            }
        }

        if (ui.loggedIn) PvCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardTitle("Anlage")
                Text("Ausgewählt: ${ui.selectedPlantName ?: "keine"}", color = Pv.Sub)
                OutlinedButton(onClick = { vm.loadPlants() }, enabled = !ui.busy) { Text("Anlagen laden") }
                ui.plants.forEach { p ->
                    TextButton(onClick = { vm.selectPlant(p) }) { Text("${p.name} (${p.id})") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Netz-Vorzeichen umkehren", Modifier.weight(1f))
                    Switch(checked = ui.invertGridSign, onCheckedChange = vm::setInvertGrid)
                }
                OutlinedButton(onClick = { vm.runDiagnostics() }, enabled = !ui.busy) { Text("Messpunkte anzeigen (Diagnose)") }
                ui.diagnostics?.let { d ->
                    val clipboard = LocalClipboardManager.current
                    TextButton(onClick = { clipboard.setText(AnnotatedString(d)) }) { Text("Diagnose kopieren") }
                    SelectionContainer { Text(d, fontSize = 12.sp) }
                }
                Text(
                    "Datenschutz: Zugangsdaten bleiben verschlüsselt auf diesem Gerät. Die App spricht nur mit iSolarCloud und, falls eingeschaltet, im Heimnetz mit deinem Wechselrichter-Modul.",
                    color = Pv.Sub, fontSize = 12.sp,
                )
            }
        }
    }
}
