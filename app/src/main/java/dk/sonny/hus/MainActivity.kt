package dk.sonny.hus

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dk.sonny.hus.providers.Airthings
import dk.sonny.hus.providers.HomeConnect
import dk.sonny.hus.providers.LgThinq
import dk.sonny.hus.providers.Tuya

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(this)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(this)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) { App() }
        }
    }
}

@Composable
fun App(vm: HusViewModel = viewModel()) {
    var showSettings by rememberSaveable { mutableStateOf(!vm.anyConfigured()) }
    if (showSettings) {
        BackHandler { showSettings = false; vm.refresh() }
        SettingsScreen(vm) { showSettings = false; vm.refresh() }
    } else {
        LaunchedEffect(Unit) { vm.refresh() }
        Dashboard(vm) { showSettings = true }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Dashboard(vm: HusViewModel, onSettings: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Hus") },
            actions = {
                IconButton(onClick = { vm.refresh() }) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
            },
        )
    }) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (vm.loading) item(key = "progress") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (!vm.anyConfigured()) item(key = "empty") { Text("Add your accounts under Settings to get started.") }
            Source.entries.forEach { src ->
                val list = vm.devices.filter { it.source == src }
                val err = vm.errors[src]
                if (list.isEmpty() && err == null) return@forEach
                item(key = "h-$src") {
                    Text(src.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                }
                if (err != null) item(key = "e-$src") {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Text(err, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
                items(list, key = { "${it.source}-${it.id}" }) { d -> DeviceCard(d) { vm.toggle(d) } }
            }
        }
    }
}

@Composable
fun DeviceCard(d: Device, onToggle: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(d.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (d.online) d.kind else "${d.kind} · offline",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                d.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            d.toggle?.let { t -> Switch(checked = t.on, onCheckedChange = { onToggle() }, enabled = d.online) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: HusViewModel, onDone: () -> Unit) {
    val s = vm.store
    val context = LocalContext.current
    var lgPat by remember { mutableStateOf(s.get(LgThinq.PAT)) }
    var hcId by remember { mutableStateOf(s.get(HomeConnect.CLIENT_ID)) }
    var hcSecret by remember { mutableStateOf(s.get(HomeConnect.CLIENT_SECRET)) }
    var airId by remember { mutableStateOf(s.get(Airthings.CLIENT_ID)) }
    var airSecret by remember { mutableStateOf(s.get(Airthings.CLIENT_SECRET)) }
    var tuyaId by remember { mutableStateOf(s.get(Tuya.ACCESS_ID)) }
    var tuyaSecret by remember { mutableStateOf(s.get(Tuya.ACCESS_SECRET)) }
    var tuyaHost by remember { mutableStateOf(s.get(Tuya.HOST, Tuya.DEFAULT_HOST)) }

    fun save() {
        s.set(LgThinq.PAT, lgPat)
        s.set(HomeConnect.CLIENT_ID, hcId); s.set(HomeConnect.CLIENT_SECRET, hcSecret)
        s.set(Airthings.CLIENT_ID, airId); s.set(Airthings.CLIENT_SECRET, airSecret)
        s.set(Tuya.ACCESS_ID, tuyaId); s.set(Tuya.ACCESS_SECRET, tuyaSecret); s.set(Tuya.HOST, tuyaHost)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Accounts") },
            navigationIcon = {
                IconButton(onClick = { save(); onDone() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            },
        )
    }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Leave a brand empty to skip it. Keys stay on this phone.", style = MaterialTheme.typography.bodyMedium)

            Section("LG ThinQ")
            Secret("Personal access token", lgPat) { lgPat = it }

            Section("Home Connect (Bosch / Siemens)")
            Field("Client ID", hcId) { hcId = it }
            Secret("Client secret", hcSecret) { hcSecret = it }
            FilledTonalButton(onClick = {
                save()
                vm.loginHomeConnect { url -> context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }, enabled = hcId.isNotBlank()) {
                Text(if (vm.homeConnectConnected()) "Log in again" else "Log in to Home Connect")
            }
            vm.homeConnectStatus?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

            Section("Airthings")
            Field("Client ID", airId) { airId = it }
            Secret("Client secret", airSecret) { airSecret = it }

            Section("SmartLife (Tuya)")
            Field("Access ID", tuyaId) { tuyaId = it }
            Secret("Access secret", tuyaSecret) { tuyaSecret = it }
            Field("Server", tuyaHost) { tuyaHost = it }

            Spacer(Modifier.height(8.dp))
            Button(onClick = { save(); onDone() }, modifier = Modifier.fillMaxWidth()) { Text("Save") }
        }
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(title, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Secret(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
    )
}
