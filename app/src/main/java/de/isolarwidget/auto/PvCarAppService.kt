package de.isolarwidget.auto

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.annotation.DrawableRes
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
import de.isolarwidget.data.cache.PvCache
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.ui.Format
import de.isolarwidget.worker.SyncScheduler
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Android Auto (Kategorie IoT): zeigt nur Werte aus dem lokalen Cache, keine Einrichtung im Auto.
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

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PvCache(carContext).snapshot.collect { snap = it; invalidate() }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val s = snap
        val v = s?.values
        if (s == null || v == null) {
            return MessageTemplate.Builder(
                if (s == null) "Lade Werte…" else "Noch keine Daten. Bitte PV Control am Handy einrichten.",
            ).setTitle("PV Control").setHeaderAction(Action.APP_ICON).build()
        }

        val grid = v.gridPowerW
        val bat = v.batteryPowerW
        val batText = when {
            bat == null -> "Akku"
            bat > 20 -> "Akku · lädt ${Format.power(bat)}"
            bat < -20 -> "Akku · entlädt ${Format.power(-bat)}"
            else -> "Akku"
        }
        val items = ItemList.Builder()
            .addItem(item(Format.power(v.pvPowerW), "PV-Leistung", R.drawable.ic_car_sun, YELLOW))
            .addItem(item(Format.power(v.loadPowerW), "Hausverbrauch", R.drawable.ic_car_home, TURQUOISE))
            .addItem(item(Format.percent(v.batterySocPct), batText, R.drawable.ic_car_battery, SALMON))
            .addItem(
                item(
                    Format.power(grid?.let { abs(it) }),
                    when { grid == null -> "Netz"; grid < 0 -> "Einspeisung"; grid > 0 -> "Netzbezug"; else -> "Netz" },
                    R.drawable.ic_car_grid, GREY,
                ),
            )
            .addItem(item("${Format.number(v.dailyYieldKwh)} kWh", "Ertrag heute", R.drawable.ic_car_yield, ORANGE))
            .addItem(item("${Format.number(v.consumptionTodayKwh)} kWh", "Verbrauch heute", R.drawable.ic_car_clock, TURQUOISE))
            .addItem(item("${Format.number(v.feedInTodayKwh)} kWh", "Eingespeist heute", R.drawable.ic_car_up, YELLOW))
            .addItem(item("${Format.number(v.gridBuyTodayKwh)} kWh", "Bezogen heute", R.drawable.ic_car_down, GREY))
            .build()

        val refresh = Action.Builder()
            .setTitle(if (s.syncing) "Aktualisiere…" else "Aktualisieren")
            .setOnClickListener {
                SyncScheduler.syncNow(carContext)
                CarToast.makeText(carContext, "Werte werden aktualisiert", CarToast.LENGTH_SHORT).show()
            }
            .build()

        @Suppress("DEPRECATION")
        return GridTemplate.Builder()
            .setSingleList(items)
            .setTitle("PV Control · Stand ${Format.time(s.lastUpdatedEpochMs)}")
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(ActionStrip.Builder().addAction(refresh).build())
            .build()
    }

    private fun item(value: String, label: String, @DrawableRes icon: Int, color: CarColor): GridItem =
        GridItem.Builder()
            .setTitle(value)
            .setText(label)
            .setImage(
                CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).setTint(color).build(),
                GridItem.IMAGE_TYPE_ICON,
            )
            .build()

    private companion object {
        val YELLOW: CarColor = CarColor.createCustom(0xFFF4C45C.toInt(), 0xFFF4C45C.toInt())
        val ORANGE: CarColor = CarColor.createCustom(0xFFF4A24C.toInt(), 0xFFF4A24C.toInt())
        val TURQUOISE: CarColor = CarColor.createCustom(0xFF3FA88F.toInt(), 0xFF86D8C3.toInt())
        val SALMON: CarColor = CarColor.createCustom(0xFFD9674D.toInt(), 0xFFF08B74.toInt())
        val GREY: CarColor = CarColor.createCustom(0xFF6E7B7E.toInt(), 0xFFC9D3D5.toInt())
    }
}
