package com.rootscope.toolkit.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import com.rootscope.toolkit.modules.NetRecon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Network recon screen: subnet discovery + port scanning. */
@Composable
fun NetReconScreen() {
    var ifaces by remember { mutableStateOf<List<NetRecon.InterfaceInfo>>(emptyList()) }
    var hosts by remember { mutableStateOf<List<NetRecon.Host>>(emptyList()) }
    var scanHost by remember { mutableStateOf("") }
    var portLo by remember { mutableStateOf("1") }
    var portHi by remember { mutableStateOf("1000") }
    var scanResults by remember { mutableStateOf<List<NetRecon.PortResult>>(emptyList()) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var status by remember { mutableStateOf("Idle") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        ifaces = withContext(Dispatchers.IO) { NetRecon.localInterfaces() }
        val wlan = ifaces.firstOrNull { it.name.startsWith("wlan") } ?: ifaces.firstOrNull()
        scanHost = wlan?.ipCidr?.substringBefore("/") ?: "127.0.0.1"
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Interfaces", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary)
                ifaces.forEach {
                    Text("${it.name}: ${it.ipCidr ?: "-"} ${it.state} mac=${it.mac ?: "?"}",
                        style = MaterialTheme.typography.bodySmall, fontSize = 12.sp)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = {
                busy = true
                status = "Sweeping subnet (root ping + ARP)…"
                scope.launch(Dispatchers.IO) {
                    try {
                        val wlan = ifaces.firstOrNull { it.name.startsWith("wlan") }
                            ?: ifaces.firstOrNull()
                        val ip = wlan?.ipCidr?.substringBefore("/") ?: scanHost
                        val prefix = wlan?.ipCidr?.substringAfter("/")?.toIntOrNull() ?: 24
                        hosts = NetRecon.discoverHosts(ip, prefix)
                        status = "Found ${hosts.size} live hosts"
                    } catch (e: Exception) {
                        status = "Error: ${e.message}"
                    } finally {
                        busy = false
                    }
                }
            }, enabled = !busy) { Text("Discover hosts") }
            Button(onClick = {
                busy = true
                scanResults = emptyList()
                status = "Scanning ports…"
                scope.launch(Dispatchers.IO) {
                    try {
                        val lo = portLo.toIntOrNull() ?: 1
                        val hi = portHi.toIntOrNull() ?: 1000
                        val res = NetRecon.scanPortsChunked(scanHost, lo, hi, chunk = 512, portsOnly = true) { done, total ->
                            progress = done.toFloat() / total
                        }
                        scanResults = res
                        status = "Done: ${res.size} open ports on ${scanHost}"
                    } catch (e: Exception) {
                        status = "Error: ${e.message}"
                    } finally {
                        progress = null
                        busy = false
                    }
                }
            }, enabled = !busy && scanHost.isNotBlank()) { Text("Scan ports") }
        }

        OutlinedTextField(
            value = scanHost, onValueChange = { scanHost = it },
            label = { Text("Target host") }, modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = portLo, onValueChange = { portLo = it },
                label = { Text("Port from") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = portHi, onValueChange = { portHi = it },
                label = { Text("Port to") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }

        Text(status, style = MaterialTheme.typography.bodySmall)
        progress?.let { LinearProgressIndicator(progress = it, modifier = Modifier.fillMaxWidth()) }

        if (hosts.isNotEmpty()) {
            Text("Live hosts (${hosts.size})", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
            hosts.take(30).forEach { h ->
                Card(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Column(Modifier.padding(8.dp)) {
                        Text("${h.ip}  ${h.mac ?: ""}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (scanResults.isNotEmpty()) {
            Text("Open ports on ${scanHost} (${scanResults.size})",
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            LazyColumn(Modifier.fillMaxSize()) {
                items(scanResults) { p ->
                    Text("  ${p.port}/tcp ${p.state}  ${p.banner}",
                        style = MaterialTheme.typography.bodySmall, fontSize = 12.sp)
                }
            }
        }
    }
}

