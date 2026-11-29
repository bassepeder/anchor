package app.anchor.ui.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import app.anchor.BuildConfig
import app.anchor.MainActivity
import app.anchor.data.Rules
import app.anchor.protection.Control
import app.anchor.protection.Policies
import app.anchor.ui.components.AnchorCard
import app.anchor.ui.components.Confirm
import app.anchor.ui.components.ConfirmDialog
import app.anchor.ui.components.EntryRow
import app.anchor.ui.components.Muted
import app.anchor.ui.components.SectionHeader
import app.anchor.ui.components.SwitchCard
import app.anchor.ui.components.TabColumn
import app.anchor.update.SelfUpdater
import app.anchor.update.UpdateResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RulesScreen(version: Int, refresh: () -> Unit, onRunSetup: () -> Unit) {
    val ctx = LocalContext.current
    val canLoosen = remember(version) { Control.canLoosen(ctx) }
    val enforcing = remember(version) { Policies.isEnforcing(ctx) }
    val restarts = remember(version) { Rules.restarts(ctx) }
    val gapHours = remember(version) { Rules.gapHours(ctx) }
    val windowMinutes = remember(version) { Rules.windowMinutes(ctx) }
    val youtubeStrict = remember(version) { Rules.youtubeStrict(ctx) }
    val freezeInstalls = remember(version) { Rules.freezeInstalls(ctx) }
    val lockDeveloperOptions = remember(version) { Rules.lockDeveloperOptions(ctx) }
    val dnsFilter = remember(version) { Rules.dnsFilter(ctx) }
    val privateDnsHost = remember(version) { Rules.privateDnsHost(ctx) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    // A stricter change can't be undone without an unlock, so it's confirmed first.
    fun stricter(title: String, action: () -> Unit) {
        val apply = {
            action()
            refresh()
        }
        if (canLoosen) apply() else confirm = Confirm(title, "Undoing this will need an unlock.", "Apply", action = apply)
    }

    fun looser(action: () -> Unit) {
        action()
        refresh()
    }

    val gapUnit = Rules.gapUnit

    TabColumn {
        item { SectionHeader("Rules", "Making a rule stricter is instant. Making it looser needs an unlock.") }
        if (!enforcing) {
            item {
                AnchorCard("Start from a preset") {
                    Muted("Anchor isn't on yet, so you can run the setup again and pick a different preset.")
                    OutlinedButton(onClick = onRunSetup) { Text("Run setup again") }
                }
            }
        }
        item {
            ChoiceCard(
                title = "Restarts needed to unlock",
                options = Rules.RESTART_OPTIONS,
                selected = restarts,
                label = { "$it" },
                enabled = { it >= restarts || canLoosen },
            ) { n ->
                if (n > restarts) stricter("Require $n restarts?") { Control.setRestarts(ctx, n) }
                else looser { Control.setRestarts(ctx, n) }
            }
        }
        item {
            ChoiceCard(
                title = if (BuildConfig.STRICT) "Hours between restarts" else "Minutes between restarts",
                options = Rules.GAP_HOUR_OPTIONS,
                selected = gapHours,
                label = { "$it" },
                enabled = { it >= gapHours || canLoosen },
            ) { h ->
                if (h > gapHours) stricter("Require $h$gapUnit between restarts?") { Control.setGapHours(ctx, h) }
                else looser { Control.setGapHours(ctx, h) }
            }
        }
        item {
            ChoiceCard(
                title = "Minutes an unlock stays open",
                options = Rules.WINDOW_MINUTE_OPTIONS,
                selected = windowMinutes,
                label = { "$it" },
                enabled = { it <= windowMinutes || canLoosen },
            ) { m ->
                if (m < windowMinutes) stricter("Keep unlocks open for only $m minutes?") { Control.setWindowMinutes(ctx, m) }
                else looser { Control.setWindowMinutes(ctx, m) }
            }
        }
        item {
            SwitchCard(
                title = "Strict YouTube",
                description = "Restricted mode set to strict instead of moderate, in Chrome and every app.",
                checked = youtubeStrict,
                enabled = !youtubeStrict || canLoosen,
            ) { on ->
                if (on) stricter("Turn on strict YouTube?") { Control.setYoutubeStrict(ctx, true) }
                else looser { Control.setYoutubeStrict(ctx, false) }
            }
        }
        item {
            SwitchCard(
                title = "Freeze apps",
                description = "Nothing new can be installed, not even from the Play Store. App updates may stop too.",
                checked = freezeInstalls,
                enabled = !freezeInstalls || canLoosen,
            ) { on ->
                if (on) stricter("Freeze apps?") { Control.setFreezeInstalls(ctx, true) }
                else looser { Control.setFreezeInstalls(ctx, false) }
            }
        }
        if (BuildConfig.STRICT) {
            item {
                SwitchCard(
                    title = "Lock developer options",
                    description = "Developer options and USB debugging are switched off in Settings.",
                    checked = lockDeveloperOptions,
                    enabled = !lockDeveloperOptions || canLoosen,
                ) { on ->
                    if (on) stricter("Lock developer options?") { Control.setLockDeveloperOptions(ctx, true) }
                    else looser { Control.setLockDeveloperOptions(ctx, false) }
                }
            }
        }
        item {
            SectionHeader(
                "DNS filtering",
                "Anchor's filter blocks sites for every app, uses the adult-site list and forces SafeSearch. " +
                    "Turn it off to use your own filter, like AdGuard. Chrome stays locked down either way.",
            )
        }
        item {
            SwitchCard(
                title = "Anchor DNS filter",
                description = if (dnsFilter) "On: runs as an always-on VPN." else "Off: other apps only get your own DNS filter's protection.",
                checked = dnsFilter,
                enabled = !dnsFilter || canLoosen,
            ) { on ->
                if (on) {
                    stricter("Turn on the DNS filter?") {
                        Control.setDnsFilter(ctx, true)
                        (ctx as? MainActivity)?.ensureFilterRunning()
                    }
                } else {
                    looser { Control.setDnsFilter(ctx, false) }
                }
            }
        }
        if (!dnsFilter) {
            item {
                AnchorCard("Lock Private DNS") {
                    Muted(
                        "Pin the phone to your own DNS filter so it can't be switched off in Settings. " +
                            "For AdGuard DNS, use the hostname from your AdGuard dashboard, like xxxxxxxx.d.adguard-dns.com."
                    )
                    if (privateDnsHost == null) {
                        HostField { host -> stricter("Lock Private DNS to $host?") { Control.setPrivateDnsHost(ctx, host) } }
                    } else {
                        EntryRow(privateDnsHost, "Remove", enabled = canLoosen) {
                            looser { Control.setPrivateDnsHost(ctx, null) }
                        }
                    }
                }
            }
        }
        item { UpdateCard() }
        if (!BuildConfig.STRICT) {
            item { Muted("Debug build: the time between restarts counts in minutes, not hours.") }
        }
    }
    ConfirmDialog(confirm) { confirm = null }
}

@Composable
private fun UpdateCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateResult?>(null) }
    AnchorCard("Updates") {
        Muted(
            if (SelfUpdater.available(ctx)) {
                "Version ${BuildConfig.VERSION_NAME}. Anchor installs its own new releases from GitHub, twice a day at most."
            } else {
                "Version ${BuildConfig.VERSION_NAME}. Anchor updates itself only as a release build that is device owner."
            }
        )
        if (SelfUpdater.available(ctx)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    enabled = !checking,
                    onClick = {
                        checking = true
                        result = null
                        scope.launch {
                            result = withContext(Dispatchers.IO) { SelfUpdater.update(ctx.applicationContext) }
                            checking = false
                        }
                    },
                ) { Text(if (checking) "Checking…" else "Check now") }
                when (result) {
                    UpdateResult.UP_TO_DATE -> Muted("Up to date.")
                    UpdateResult.INSTALLING -> Muted("Installing. Anchor will restart.")
                    UpdateResult.FAILED -> Muted("Update failed. Check your connection.")
                    UpdateResult.UNAVAILABLE, null -> {}
                }
            }
        }
    }
}

@Composable
private fun HostField(onLock: (String) -> Unit) {
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = input,
            onValueChange = {
                input = it
                error = false
            },
            modifier = Modifier.weight(1f),
            singleLine = true,
            placeholder = { Text("dns.example.com") },
            isError = error,
            supportingText = if (error) {
                { Text("That doesn't look like a hostname.") }
            } else {
                null
            },
        )
        Button(
            onClick = {
                val host = Rules.normalizeHost(input)
                if (host == null) error = true else onLock(host)
            },
            enabled = input.isNotBlank(),
            modifier = Modifier.padding(top = 8.dp),
        ) { Text("Lock") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ChoiceCard(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    enabled: (T) -> Boolean,
    onSelect: (T) -> Unit,
) {
    AnchorCard(title) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { if (option != selected) onSelect(option) },
                    label = {
                        Text(label(option), maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    },
                    enabled = option == selected || enabled(option),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
