package com.rootscope.toolkit.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.rootscope.toolkit.modules.DeviceAudit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Device screen: hardware/system baseline facts + root audit. */
@Composable
fun DeviceScreen() {
    val context = LocalContext.current
    var facts by remember { mutableStateOf<DeviceAudit.Facts?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        busy = true
        facts = withContext(Dispatchers.IO) { DeviceAudit.readBase(context) }
        facts = withContext(Dispatchers.IO) { DeviceAudit.enrichWithRoot(facts!!) }
        busy = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Button(onClick = {
                scope.launch(Dispatchers.IO) {
                    busy = true
                    facts = DeviceAudit.readBase(context)
                    facts = DeviceAudit.enrichWithRoot(facts!!)
                    busy = false
                }
            }, enabled = !busy) { Text("Refresh") }
            if (busy) CircularProgressIndicator(modifier = Modifier.padding(4.dp))
        }

        val f = facts
        if (f == null) {
            Text("Reading device facts…")
        } else {
            FactCard("Identity", listOf(
                "Brand / model: ${f.brand} ${f.model} (${f.device})",
                "Android: ${f.androidVersion} (SDK ${f.sdk}, patch ${f.securityPatch})",
                "SoC: ${f.soc}",
            ))
            FactCard("Compute & memory", listOf(
                "CPU: ${f.cpuCores} cores, max ${f.cpuFreqMaxKHz / 1000} MHz, ABI ${f.cpuAbi}",
                "RAM: ${f.ramTotalBytes / (1 shl 30)} GB total, ${f.ramAvailBytes / (1 shl 20)} MB available",
                "Battery: ${f.batteryPct ?: "?"}%",
            ))
            FactCard("Kernel & root posture", listOf(
                "Kernel: ${f.kernelRelease} (${f.kernelVersion})",
                "SELinux: ${f.selinux}",
                "Root manager: ${f.rootManager ?: "none detected"}",
                "Wi-Fi MAC: ${f.wifiMac ?: "unavailable"}",
            ))
            MountsCard()
        }
    }
}

@Composable
private fun FactCard(title: String, lines: List<String>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
            lines.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun MountsCard() {
    var mounts by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    LaunchedEffect(Unit) {
        mounts = withContext(Dispatchers.IO) {
            com.rootscope.toolkit.core.Json.parseArray(DeviceAudit.mountsJson())
                ?.let { arr ->
                    (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        listOf(
                            o.optString("mnt"), o.optString("type"),
                            o.optString("dev"), o.optString("opts"),
                        )
                    }
                } ?: emptyList()
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Mounts (${mounts.size})", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
            LazyColumn(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                items(mounts) { m ->
                    Text("${m[0]}  ${m[1]}  ${m[2]}", style = MaterialTheme.typography.bodySmall,
                        fontSize = 11.sp, modifier = Modifier.padding(vertical = 1.dp))
                }
            }
        }
    }
}

