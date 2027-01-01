package de.isolarwidget.auto

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import de.isolarwidget.R
import de.isolarwidget.data.PvRepository
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.worker.SyncRunner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Android Auto (Kategorie IoT): zeigt Werte aus dem Cache und holt neue, solange die Ansicht offen ist. Keine Einrichtung im Auto.
 * Erlaubt sind laut Google-Vorgaben nur Vorlagen (Templates), keine Diagramme oder Animationen.
 */
class PvCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(): Session = PvSession()
}

class PvSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = PvCarScreen(carContext)
}

class PvCarScreen(context: CarContext) : Screen(context) {
    private var snap: PvSnapshot? = null
    private val repo = PvRepository.get(context)

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { repo.cache.snapshot.collect { snap = it; invalidate() } }
                // Solange die Ansicht im Auto offen ist: beim Öffnen und danach im Takt direkt holen, ohne Umweg über WorkManager
                var opening = true
                while (repo.isConfigured) {
                    val wait = CarView.waitMs(repo.cache.current(), System.currentTimeMillis(), opening)
                    // Mindestabstand, falls ein Abruf seinen Zeitpunkt nicht speichern konnte
                    delay(if (opening) wait else wait.coerceAtLeast(10_000L))
                    opening = false
                    SyncRunner.start(carContext).join()
                }
            }
        }
    }

    private fun refresh() {
        CarToast.makeText(carContext, "Werte werden aktualisiert", CarToast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            SyncRunner.start(carContext, live = true).join()
            if (repo.cache.current().status != SyncStatus.OK) {
                CarToast.makeText(carContext, "Aktualisieren hat nicht geklappt", CarToast.LENGTH_LONG).show()
            }
        }
    }

    override fun onGetTemplate(): Template = pvTemplate(carContext, snap, repo.isConfigured, ::refresh)
}

/** Baut die Ansicht aus [CarView]; getrennt vom Bildschirm, damit sie ohne Auto prüfbar ist. */
internal fun pvTemplate(context: Context, s: PvSnapshot?, configured: Boolean, onRefresh: () -> Unit): Template {
    if (s?.values == null) {
        return MessageTemplate.Builder(CarView.emptyText(s, configured))
            .setTitle(CarView.TITLE).setHeaderAction(Action.APP_ICON).build()
    }
    val items = ItemList.Builder()
    CarView.tiles(s).forEach { items.addItem(item(context, it)) }

    @Suppress("DEPRECATION")
    return GridTemplate.Builder()
        .setSingleList(items.build())
        .setTitle(CarView.TITLE)
        .setHeaderAction(Action.APP_ICON)
        .setActionStrip(
            ActionStrip.Builder()
                .addAction(Action.Builder().setTitle("Aktualisieren").setOnClickListener(onRefresh).build())
                .build(),
        )
        .build()
}

private fun item(context: Context, tile: CarView.Tile): GridItem {
    val (icon, color) = look(tile.kind)
    return GridItem.Builder()
        .setTitle(tile.kind.title)
        .setText(tile.text)
        .setImage(
            CarIcon.Builder(IconCompat.createWithResource(context, icon)).setTint(color).build(),
            GridItem.IMAGE_TYPE_ICON,
        )
        .build()
}

private fun look(kind: CarView.Kind): Pair<Int, CarColor> = when (kind) {
    CarView.Kind.PV -> R.drawable.ic_car_sun to YELLOW
    CarView.Kind.HAUS -> R.drawable.ic_car_home to TURQUOISE
    CarView.Kind.AKKU -> R.drawable.ic_car_battery to SALMON
    CarView.Kind.NETZ -> R.drawable.ic_car_grid to GREY
    CarView.Kind.ERTRAG -> R.drawable.ic_car_yield to ORANGE
    CarView.Kind.VERBRAUCH -> R.drawable.ic_car_home to TURQUOISE
    CarView.Kind.NETZ_HEUTE -> R.drawable.ic_car_updown to YELLOW
    CarView.Kind.STAND -> R.drawable.ic_car_clock to TURQUOISE
}

private val YELLOW: CarColor = CarColor.createCustom(0xFFF4C45C.toInt(), 0xFFF4C45C.toInt())
private val ORANGE: CarColor = CarColor.createCustom(0xFFF4A24C.toInt(), 0xFFF4A24C.toInt())
private val TURQUOISE: CarColor = CarColor.createCustom(0xFF3FA88F.toInt(), 0xFF86D8C3.toInt())
private val SALMON: CarColor = CarColor.createCustom(0xFFD9674D.toInt(), 0xFFF08B74.toInt())
private val GREY: CarColor = CarColor.createCustom(0xFF6E7B7E.toInt(), 0xFFC9D3D5.toInt())
