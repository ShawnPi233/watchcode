package io.ocwatch.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Text
import io.ocwatch.app.net.jsonOf
import io.ocwatch.app.net.obj
import io.ocwatch.app.net.text
import kotlinx.coroutines.launch

/** What the PC said it can do with its own power (the gateway's /watch/power), and which system it is. */
data class PcPower(val lock: Boolean, val shutdown: Boolean, val platform: String = "")

/** Asks the PC, once per screen, whether these buttons do anything on it. */
@Composable
fun rememberPcPower(onKnown: (PcPower) -> Unit = {}): PcPower? {
    val app = LocalApp.current
    var power by remember { mutableStateOf<PcPower?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        runCatching { app.store.api.get("/watch/power").obj }.getOrNull()?.let {
            val p = PcPower(it["lock"]?.toString() == "true", it["shutdown"]?.toString() == "true", it["platform"]?.toString() ?: "")
            power = p
            onKnown(p)
        }
    }
    return power
}

/** Lock the PC's screen: the same call as Win+L, on the console session, no password on the watch. */
fun lockPc(app: io.ocwatch.app.App) = app.store.act("Lock the PC") {
    val r = app.store.api.post("/watch/power", jsonOf("action" to "lock")).obj
    if (r == null || r["ok"].text != "true") throw io.ocwatch.app.net.ApiException(502, "lock_failed", "The PC could not lock its screen")
    app.store.toast("PC locked")
}

/**
 * The deliberate second step before the PC shuts down. The gateway asks Windows with /t 0 (no forced close: each
 * program may still ask about unsaved work); this screen is where the wearer means it.
 */
class PowerAsk(val name: String, val onYes: () -> Unit)

@Composable
fun PowerOffScreen(a: PowerAsk) {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().background(T.c.bg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
            IconDisc(Ic.Power, T.c.red, size = 34.dp)
            Spacer(Modifier.height(8.dp))
            Text("Shut down ${a.name}?", style = T.t.title, color = T.c.text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                "Every program closes first and may ask about unsaved work.",
                style = T.t.tiny, color = T.c.muted, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(34.dp)) {
                RoundAction(Ic.Close, size = 46.dp, description = "Cancel", container = T.c.surfaceHi, tint = T.c.text) { Haptics.tick(ctx); nav.back() }
                RoundAction(Ic.Check, size = 46.dp, description = "Shut down", container = T.c.red, tint = androidx.compose.ui.graphics.Color.White) {
                    Haptics.done(ctx)
                    nav.back()
                    a.onYes()
                }
            }
        }
    }
}
