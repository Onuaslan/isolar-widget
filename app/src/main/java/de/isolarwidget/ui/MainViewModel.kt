package de.isolarwidget.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.isolarwidget.data.Plant
import de.isolarwidget.data.PvRepository
import de.isolarwidget.data.api.Region
import de.isolarwidget.data.auth.AppCredentials
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.home.HomeAccess
import de.isolarwidget.data.home.HomeException
import de.isolarwidget.logic.HomeReading
import de.isolarwidget.worker.SyncRunner
import de.isolarwidget.live.LiveService
import de.isolarwidget.live.Notifier
import de.isolarwidget.logic.DayEnergy
import de.isolarwidget.settings.AppSettings
import de.isolarwidget.settings.Settings
import java.time.LocalDate
import de.isolarwidget.ui.widget.Widgets
import de.isolarwidget.worker.SyncScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import de.isolarwidget.data.forecast.ForecastRepository
import de.isolarwidget.data.forecast.PhoneLocation
import de.isolarwidget.data.forecast.SunOutlook

data class UiState(
    val region: Region,
    val appKey: String,
    val secretKey: String,
    val appId: String,
    val loggedIn: Boolean,
    val plants: List<Plant> = emptyList(),
    val selectedPlantName: String?,
    val invertGridSign: Boolean,
    val busy: Boolean = false,
    val message: String? = null,
    val diagnostics: String? = null,
    /** Live-Prüfung (Widget-Stand gegen frische Cloud-Werte), null = noch nicht ausgeführt. */
    val liveCheck: LiveCheckResult? = null,
    /** Live-Prüfung noch nie geöffnet: Einstieg mit „NEU“ hervorheben. */
    val liveCheckNew: Boolean = false,
    val liveCheckBusy: Boolean = false,
    /** Heimnetz-Modus: Eingaben (Passwort nur im Speicher und verschlüsselt auf dem Handy) und letzter Verbindungstest. */
    val home: HomeAccess = HomeAccess(),
    val homeTest: HomeTestResult? = null,
    val homeTestBusy: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = PvRepository.get(app)

    private val _ui = MutableStateFlow(initialState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    val snapshot: StateFlow<PvSnapshot> =
        repo.cache.snapshot.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PvSnapshot.EMPTY)

    private val settingsStore = AppSettings.get(app)

    /** Einstellungen (Hinweise, Live-Modus, Preise, Darstellung). */
    val settings: StateFlow<Settings> =
        settingsStore.flow.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    /** Tageswerte vergangener Tage für Woche/Monat/Jahr und Ersparnis. */
    val history: StateFlow<Map<LocalDate, DayEnergy>> = repo.history.days

    private val forecast = ForecastRepository.get(app)

    /** Sonnen-Prognose (heute + 2 Tage) für die Karte auf der Startseite. */
    val outlook: StateFlow<SunOutlook> =
        forecast.outlookFlow(settingsStore.flow.map { it.forecast }).stateIn(viewModelScope, SharingStarted.Eagerly, SunOutlook.EMPTY)

    private val _locationMessage = MutableStateFlow<String?>(null)
    val locationMessage: StateFlow<String?> = _locationMessage.asStateFlow()

    /** Nach erteilter Erlaubnis: Standort grob übernehmen und Prognose sofort holen. */
    fun usePhoneLocation() = viewModelScope.launch {
        _locationMessage.value = "Standort wird ermittelt …"
        val loc = PhoneLocation.coarse(getApplication())
        if (loc == null) {
            _locationMessage.value = "Standort nicht verfügbar. Ist die Standortfunktion am Handy eingeschaltet?"
            return@launch
        }
        settingsStore.update { it.copy(forecast = it.forecast.copy(lat = loc.first, lon = loc.second)) }
        _locationMessage.value = "Standort übernommen."
        refreshForecast(force = true)
    }

    fun locationDenied() { _locationMessage.value = "Ohne Standort-Erlaubnis kann die App keine Prognose holen." }

    private suspend fun refreshForecast(force: Boolean) {
        val before = forecast.fetchedAtMs()
        forecast.refreshIfDue(settingsStore.current().forecast, force)
        if (forecast.fetchedAtMs() != before) Widgets.updateAll(getApplication())
    }

    fun updateSettings(transform: (Settings) -> Settings) = viewModelScope.launch {
        val before = settingsStore.current()
        settingsStore.update(transform)
        val after = settingsStore.current()
        if (before.forecast != after.forecast) refreshForecast(force = false)
        // Ausgeschaltete Hinweise sofort wegräumen, nicht erst beim nächsten Abruf
        val nm = androidx.core.app.NotificationManagerCompat.from(getApplication<Application>())
        if (before.notify.full && !after.notify.full) { nm.cancel(Notifier.ID_FULL); settingsStore.markDismissed("full") }
        if (before.notify.low && !after.notify.low) { nm.cancel(Notifier.ID_LOW); settingsStore.markDismissed("low") }
        if (before.notify.surplus && !after.notify.surplus) { nm.cancel(Notifier.ID_SURPLUS); settingsStore.markDismissed("surplus") }
        if (before.liveMode != after.liveMode || before.liveNotification != after.liveNotification) {
            if (after.liveMode) LiveService.ensure(getApplication()) else LiveService.stop(getApplication())
        }
        Widgets.updateAll(getApplication())
    }

    /** App im Vordergrund: Live-Modus starten (aus dem Vordergrund immer erlaubt). */
    fun onForeground() {
        LiveService.ensure(getApplication())
        viewModelScope.launch { refreshForecast(force = false) }
    }

    private fun initialState(): UiState {
        val c = repo.store.credentials
        return UiState(c.region, c.appKey, c.secretKey, c.appId, repo.isLoggedIn, emptyList(),
            repo.store.plantName, repo.store.invertGridSign,
            home = repo.store.home,
            liveCheckNew = !getApplication<Application>().getSharedPreferences("ui_hints", android.content.Context.MODE_PRIVATE).getBoolean("live_check_seen", false))
    }

    /** Andere Zugangsdaten → der alte Verbindungstest gilt nicht mehr. */
    fun editHome(a: HomeAccess) = _ui.update { it.copy(home = a.copy(pin = null, enabled = false)) }

    /** Fragt das Modul einmal ab und zeigt das Ergebnis; Widget und Cache bleiben unverändert. */
    fun testHome() = viewModelScope.launch {
        if (_ui.value.homeTestBusy) return@launch
        val a = _ui.value.home
        val host = HomeReading.privateHost(a.host)
        if (host == null) {
            _ui.update { it.copy(homeTest = HomeTestResult(null, "", "Das ist keine Adresse aus dem Heimnetz. Sie sieht so aus: 192.168.178.85")) }
            return@launch
        }
        _ui.update { it.copy(homeTestBusy = true, homeTest = null) }
        val access = a.copy(host = host, user = a.user.trim())
        val result = try {
            val r = SyncRunner.exclusive { repo.home.test(access) }
            HomeTestResult(r.reading, r.device, null)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            HomeTestResult(null, "", if (e is HomeException) e.message else "Unerwarteter Fehler: ${e.javaClass.simpleName}")
        }
        // Nach einem Fehler bleiben die Eingaben stehen, gespeicherte gültige Daten werden nicht überschrieben
        _ui.update { it.copy(homeTestBusy = false, homeTest = result, home = if (result.error == null) repo.store.home else it.home) }
    }

    fun setHomeEnabled(on: Boolean) {
        val saved = repo.store.home
        if (on && saved.pin == null) return
        repo.store.home = saved.copy(enabled = on)
        _ui.update { it.copy(home = repo.store.home) }
        syncNow()
    }

    fun edit(transform: (UiState) -> UiState) = _ui.update(transform)

    fun applyPortalUrl(url: String) {
        de.isolarwidget.data.auth.OAuth.parseSetupLink(url)?.let { setup ->
            _ui.update {
                it.copy(region = setup.region, appKey = setup.appKey, secretKey = setup.secretKey, appId = setup.appId,
                    message = "Zugangsdaten übernommen (${setup.region.label}, ID ${setup.appId}). Jetzt anmelden.")
            }
            return
        }
        val info = de.isolarwidget.data.auth.OAuth.parsePortalUrl(url)
        _ui.update {
            if (info == null) it.copy(message = "Authorize-URL nicht erkannt")
            else it.copy(region = info.region, appId = info.appId,
                message = "Übernommen: Region ${info.region.label}, Application-ID ${info.appId}")
        }
    }

    /** @return Autorisierungs-URL zum Öffnen im Browser, oder null wenn Angaben fehlen. */
    fun loginUrl(): String? {
        val s = _ui.value
        val creds = AppCredentials(s.region, s.appKey, s.secretKey, s.appId)
        if (!creds.isComplete) {
            _ui.update { it.copy(message = "Bitte Appkey, Secret Key und Application-ID eintragen") }
            return null
        }
        return repo.startLogin(creds)
    }

    fun handleRedirect(uri: Uri) = viewModelScope.launch {
        _ui.update { it.copy(busy = true, message = "Anmeldung wird abgeschlossen…") }
        val err = repo.completeLogin(uri)
        _ui.update { it.copy(busy = false, loggedIn = repo.isLoggedIn, message = err ?: "Angemeldet") }
        if (err == null) loadPlants()
    }

    fun loadPlants() = viewModelScope.launch {
        _ui.update { it.copy(busy = true) }
        val result = runCatching { repo.loadPlants() }
        _ui.update {
            it.copy(
                busy = false,
                plants = result.getOrDefault(emptyList()),
                loggedIn = repo.isLoggedIn,
                message = result.exceptionOrNull()?.let { e -> "Anlagen konnten nicht geladen werden: ${e.message}" }
                    ?: if (result.getOrNull().isNullOrEmpty()) "Keine Anlage freigegeben" else null,
            )
        }
    }

    fun selectPlant(plant: Plant) {
        repo.selectPlant(plant)
        _ui.update { it.copy(selectedPlantName = plant.name, message = "Anlage gespeichert, Widget kann jetzt hinzugefügt werden") }
        SyncScheduler.schedulePeriodic(getApplication())
        LiveService.ensure(getApplication())
        syncNow()
    }

    fun setInvertGrid(value: Boolean) {
        repo.store.invertGridSign = value
        _ui.update { it.copy(invertGridSign = value) }
        syncNow()
    }

    fun runDiagnostics() = viewModelScope.launch {
        _ui.update { it.copy(busy = true, diagnostics = null) }
        val text = repo.diagnose()
        _ui.update { it.copy(busy = false, diagnostics = text) }
    }

    private val hints = app.getSharedPreferences("ui_hints", android.content.Context.MODE_PRIVATE)

    /** Live-Prüfung öffnen: frisch abrufen, „NEU“ ab jetzt ausblenden. */
    fun openLiveCheck() {
        hints.edit().putBoolean("live_check_seen", true).apply()
        _ui.update { it.copy(liveCheckNew = false, liveCheck = null) }
        runLiveCheck()
    }

    /** Live-Prüfung: zeigt, was das Widget gerade anzeigt, und daneben alles frisch von iSolarCloud. Ändert nichts. */
    fun runLiveCheck() = viewModelScope.launch {
        if (_ui.value.liveCheckBusy) return@launch
        _ui.update { it.copy(liveCheckBusy = true) }
        val now = System.currentTimeMillis()
        val snap = repo.cache.current()
        val cfg = settingsStore.current()
        val v = snap.values
        val amp = de.isolarwidget.logic.Surplus.ampel(v, cfg.ampelGreenW, snap.lastUpdatedEpochMs, now)
        val tf = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")
        fun at(ms: Long?) = ms?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(tf) } ?: "–"
        fun w(x: Double?) = x?.let { "${Math.round(it)} W" } ?: "–"
        val widget = buildString {
            append("Live-Prüfung ${at(now)}\nPV Control Version ${Format.appVersion}\n\n")
            append("== Widget zeigt (Stand ${at(snap.lastUpdatedEpochMs)}) ==\n")
            append("Ampel: ${Format.ampel(amp)}\n")
            append("Netz: ${w(v?.gridPowerW)} (+ Bezug / − Einspeisung)\n")
            append("Netzwert-Quelle: ${if (v?.gridCalculated == true) "berechnet, ${v.gridBasis}" else if (v?.fromHome == true) "direkt vom Wechselrichter" else if (v?.gridPowerW != null) "Live-Wert" else "keine"}")
            append(" · letzter Abruf: ${repo.lastSource}\n")
            append("Akku: ${de.isolarwidget.logic.LiveCompare.batteryText(v?.batteryPowerW)}\n")
            append("PV: ${w(v?.pvPowerW)}   Haus: ${w(v?.loadPowerW)}   Akku-Stand: ${v?.batterySocPct?.let { "${Math.round(it)} %" } ?: "–"}\n")
            append("Heute: Bezug ${Format.number(v?.gridBuyTodayKwh)} kWh, Einspeisung ${Format.number(v?.feedInTodayKwh)} kWh\n")
            v?.gridBasis?.let { append("Rechnung: $it\n") }
            append("Messzeit: ${v?.measuredAtMs?.let { at(it) } ?: "unbekannt"}\n")
            if (repo.store.home.enabled) repo.home.lastError?.let { append("Direktabruf zuletzt: $it\n") }
            append("\n")
            append("== Letzte Abrufe (neueste zuerst) ==\n")
            append(repo.pollLog.entries().joinToString("\n").ifEmpty { "noch keine" }).append("\n\n")
        }
        val fresh = repo.liveCheck()
        val error = fresh.exceptionOrNull()?.message
        val result = LiveCheckResult(snap, fresh.getOrNull()?.first, error, widget + (fresh.getOrNull()?.second ?: "Fehler: $error"))
        _ui.update { it.copy(liveCheckBusy = false, liveCheck = result) }
    }

    fun syncNow() = viewModelScope.launch {
        repo.cache.setSyncing(true)
        Widgets.updateAll(getApplication())
        SyncScheduler.refresh(getApplication())
    }

    fun logout() = viewModelScope.launch {
        repo.logout()
        SyncScheduler.cancelAll(getApplication())
        LiveService.stop(getApplication())
        repo.cache.clear()
        Widgets.updateAll(getApplication())
        _ui.value = initialState().copy(message = "Abgemeldet")
    }
}
