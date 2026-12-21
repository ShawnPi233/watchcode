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

/**
 * What the PC said it can do with its own power (the gateway's /watch/power), and which system it is.
 *
 * [unknown] is a real answer here: a gateway older than this screen has no /watch/power at all, and a PC that is
 * briefly unreachable answers nothing. Either way the buttons stay (offering them and explaining a refusal beats a
 * screen where they silently are not there), with [note] saying why nothing was confirmed.
 */
data class PcPower(
    val lock: Boolean,
    val shutdown: Boolean,
    val platform: String = "",
    val unlock: Boolean = false,
    val locked: Boolean = false,
    val unknown: Boolean = false,
    val note: String = "",
)

/** Asks the PC, once per screen, whether these buttons do anything on it. */
@Composable
fun rememberPcPower(onKnown: (PcPower) -> Unit = {}): PcPower {
    val app = LocalApp.current
    var power by remember { mutableStateOf(PcPower(lock = true, shutdown = true, unknown = true, note = "Asking the PC…")) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            val answer = runCatching { app.store.api.get("/watch/power").obj }.getOrNull()
            val p = if (answer == null) {
                // No answer, or one that is not the gateway's shape (an older gateway: 404 here).
                PcPower(lock = true, shutdown = true, unknown = true, note = "Not confirmed by this PC · its gateway may be older than the watch app")
            } else {
                PcPower(
                    lock = answer["lock"]?.toString() == "true",
                    shutdown = answer["shutdown"]?.toString() == "true",
                    platform = answer["platform"]?.toString() ?: "",
                    unlock = answer["unlock"]?.toString() == "true",
                    locked = answer["locked"]?.toString() == "true",
                )
            }
            power = p
            onKnown(p)
            kotlinx.coroutines.delay(2000)
        }
    }
    return power
}

/** What a refused power request means, in the wearer's words: an old gateway, a system that will not, a failure. */
private fun powerError(e: Throwable, what: String): String = when {
    e is io.ocwatch.app.net.ApiException && e.status == 404 -> "This PC's gateway is older: update it for $what"
    e is io.ocwatch.app.net.ApiException && e.status == 501 -> "This PC cannot $what"
    e is io.ocwatch.app.net.ApiException && e.status == 502 -> e.message?.takeIf { it.isNotBlank() } ?: "The PC refused to $what"
    else -> "Could not $what"
}

/** Lock the PC's screen: the same call as Win+L, on the console session, no password on the watch. */
fun lockPc(app: io.ocwatch.app.App) = app.store.act {
    try {
        val r = app.store.api.post("/watch/power", jsonOf("action" to "lock")).obj
        if (r == null || r["ok"].text != "true") app.store.toast("The PC could not lock its screen")
        else app.store.toast("PC locked")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        app.store.toast(powerError(e, "lock it"))
    }
}

/** Wake a locked PC to its sign-in screen (macOS cannot type the password from here; the person signs in on the PC). */
fun unlockPc(app: io.ocwatch.app.App) = app.store.act {
    try {
        val r = app.store.api.post("/watch/power", jsonOf("action" to "unlock")).obj
        if (r == null || r["ok"].text != "true") app.store.toast("The PC could not wake its screen")
        else app.store.toast("PC woken — sign in on the PC")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        app.store.toast(powerError(e, "unlock it"))
    }
}

/** Sending the shutdown: the answer rarely comes back (the machine goes down first), so nothing is waited on. */
fun shutDownPc(app: io.ocwatch.app.App) = app.store.act {
    try {
        app.store.api.post("/watch/power", jsonOf("action" to "shutdown"))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // Only a refusal is worth saying: a lost answer after the machine went down is the normal outcome.
        if (e is io.ocwatch.app.net.ApiException && e.status in listOf(404, 501, 400)) app.store.toast(powerError(e, "shut it down"))
    }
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

// ---------------------------------------------------------------- OpenCode

/**
 * Whether OpenCode runs on the PC, from the gateway's /watch/opencode. A gateway older than the watch app has no such
 * route, and a PC that is briefly away answers nothing: both read as [unknown], and the workbench still offers the
 * button (which then says what it could not do).
 */
data class PcOpencode(val running: Boolean, val version: String = "", val startable: Boolean = true, val unknown: Boolean = false, val busy: Boolean = false)

/** Asked every couple of seconds while the workbench is open: the button says whether OpenCode is up, and follows a start. */
@Composable
fun rememberPcOpencode(started: Boolean): PcOpencode {
    val app = LocalApp.current
    var opencode by remember { mutableStateOf(PcOpencode(running = false, unknown = true, busy = started)) }
    androidx.compose.runtime.LaunchedEffect(started) {
        while (true) {
            val answer = runCatching { app.store.api.get("/watch/opencode").obj }.getOrNull()
            opencode = if (answer == null) {
                PcOpencode(running = false, unknown = true, busy = started)
            } else {
                PcOpencode(
                    running = answer["running"]?.toString() == "true",
                    version = answer["version"]?.toString() ?: "",
                    startable = answer["startable"]?.toString() != "false",
                    busy = started && answer["running"]?.toString() != "true",
                )
            }
            kotlinx.coroutines.delay(2000)
        }
    }
    return opencode
}

/**
 * Starting OpenCode on the PC: it runs where the wearer sits, so it is their own program starting there (`opencode
 * serve --service`, the way the desktop does), and the watch waits for the first answer rather than pretending.
 */
fun startOpencode(app: io.ocwatch.app.App, onStarted: (Boolean) -> Unit) = app.store.act {
    try {
        val r = app.store.api.post("/watch/opencode", jsonOf("action" to "start")).obj
        val running = r != null && r["running"].toString() == "true"
        val waited = (r?.get("waited")?.toString()?.toLongOrNull() ?: 0L) / 1000
        app.store.toast(when {
            running && waited <= 1 -> "OpenCode is running"
            running -> "OpenCode started (${waited}s)"
            else -> r?.get("detail")?.toString()?.takeIf { it.isNotBlank() } ?: "OpenCode did not start"
        })
        onStarted(running)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        app.store.toast(when {
            e is io.ocwatch.app.net.ApiException && e.status == 404 -> "This PC's gateway is older: update it to start OpenCode"
            e is io.ocwatch.app.net.ApiException && e.status == 501 -> "OpenCode is not installed on this PC"
            e is io.ocwatch.app.net.ApiException && e.status == 502 -> e.message?.takeIf { it.isNotBlank() } ?: "OpenCode did not start"
            else -> "Could not start OpenCode"
        })
        onStarted(false)
    }
}
