package io.ocwatch.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Text
import io.ocwatch.app.App
import kotlinx.coroutines.launch

/**
 * Another PC, one tap from the workbench: the machines on the tailnet are probed as they were at the gate, and picking
 * one switches to it at once (the gate pairs with it if it has never seen this watch). Swapping the target resets what
 * was read from the old PC, so the workbench never shows one machine's windows under another's name.
 */
@Composable
fun PcPickerScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val node by app.link.node.collectAsState()
    var probes by remember { mutableStateOf(0) }
    val state = remember { mutableStateMapOf<String, Boolean?>() }
    LaunchedEffect(node.peers, probes) {
        for (p in node.peers.filter { it.online }) {
            state[p.ip] = null
            launch { state[p.ip] = runCatching { app.link.probe(p.ip) }.getOrDefault(false) }
        }
    }
    val search = rememberTextInput { text ->
        val host = text.trim().removePrefix("http://").substringBefore('/').substringBefore(':')
        if (host.isNotEmpty()) switchPc(app, nav, host, host)
    }
    ListScreen { ctx ->
        item { Heading("Another PC", sub = app.ui.targetName.ifEmpty { "None chosen" }, modifier = morph(ctx.spec)) }
        // Which machine this is, right now: green, and not offered again.
        item(key = "now") {
            Item(
                app.ui.targetName.ifEmpty { "This PC" }, sub = listOf(app.ui.targetHost, if (app.ui.mode == "direct") "Direct" else "Tailscale").filter { it.isNotEmpty() }.joinToString(" · "),
                icon = Ic.Computer, tint = T.c.green, modifier = morph(ctx.spec),
            )
        }
        if (app.ui.mode == "tailscale") {
            item { Section("On the tailnet", morph(ctx.spec)) }
            if (node.peers.isEmpty()) item(key = "peers-none") {
                Text(
                    if (node.phase == "running") "Reading the devices on the tailnet…" else "Tailscale is not running",
                    style = T.t.small, color = T.c.muted, textAlign = TextAlign.Center, modifier = morph(ctx.spec).padding(12.dp),
                )
            }
            items(node.peers.size, key = { "p" + node.peers[it].ip }) { i ->
                val p = node.peers[i]
                val ready = state[p.ip]
                val here = p.ip == app.ui.targetHost
                Item(
                    p.name,
                    sub = when {
                        here -> "Connected now"
                        !p.online -> "Offline"
                        ready == null -> "Checking…"
                        ready -> "The OpenCode gateway is ready"
                        else -> "No watch gateway running"
                    },
                    icon = Ic.Computer,
                    tint = if (ready == true) T.c.green else if (p.online) T.c.muted else T.c.faint,
                    enabled = !here && p.online && ready == true,
                    trailingIcon = if (ready == true && !here) Ic.Forward else null,
                    modifier = morph(ctx.spec),
                ) { switchPc(app, nav, p.ip, p.name) }
            }
            item { Item("Check again", icon = Ic.Refresh, tint = T.c.muted, modifier = morph(ctx.spec)) { probes++ } }
        } else {
            item { Section("Same network", morph(ctx.spec)) }
            item { Item("Type the PC's address", sub = "IP or host name", icon = Ic.Keyboard, modifier = morph(ctx.spec)) { search("PC address", null) } }
            item {
                Item("Use Tailscale", sub = "Machines signed in to the same tailnet", icon = Ic.Mesh, tint = T.c.muted, modifier = morph(ctx.spec)) {
                    app.switchMode("tailscale"); nav.home()
                }
            }
        }
        if (app.ui.mode == "tailscale") item {
            Item("Use an address instead", sub = "Same network, no Tailscale", icon = Ic.Link, tint = T.c.muted, modifier = morph(ctx.spec)) {
                app.switchMode("direct"); nav.home()
            }
        }
        item {
            Item("Forget this PC", sub = "Choose from the start", icon = Ic.Close, tint = T.c.red, titleColor = T.c.red, modifier = morph(ctx.spec)) {
                app.forgetTarget(); nav.home()
            }
        }
    }
}

/** The new machine as this watch's PC: what was read from the old one goes, then the gate takes over. */
private fun switchPc(app: App, nav: Nav, host: String, name: String) {
    if (host == app.ui.targetHost) { nav.home(); return }
    app.switchTarget(host, name)
    nav.home()
}
