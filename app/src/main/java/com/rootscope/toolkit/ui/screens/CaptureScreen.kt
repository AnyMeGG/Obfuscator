package com.rootscope.toolkit.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rootscope.toolkit.core.CaptureService
import com.rootscope.toolkit.core.Rscap
import com.rootscope.toolkit.modules.PcapAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Capture screen: run rscap (root, AF_PACKET) and analyze the pcap. */
@Composable
fun CaptureScreen() {
    val context = LocalContext.current
    var iface by remember { mutableStateOf("wlan0") }
    var filter by remember { mutableStateOf("") }
    var promisc by remember { mutableStateOf(false) }
    var limitMb by remember { mutableStateOf("512") }
    var running by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf<List<String>>(emptyList()) }
    var summary by remember { mutableStateOf<PcapAnalyzer.PcapSummary?>(null) }
    var outPath by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val ifs = withContext(Dispatchers.IO) {
            com.rootscope.toolkit.core.Json.parseArray(
                com.rootscope.toolkit.core.Native.sysInterfaces()
            )?.let { arr ->
                (0 until arr.length()).map { arr.getJSONObject(it).optString("name") }
            } ?: emptyList()
        }
        iface = ifs.firstOrNull { it == "wlan0" } ?: ifs.firstOrNull() ?: "wlan0"
        outPath = File(context.getExternalFilesDir(null) ?: context.filesDir, "capture.pcap").absolutePath
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("AF_PACKET capture (root)", style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary)

        OutlinedTextField(value = iface, onValueChange = { iface = it },
            label = { Text("Interface") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = filter, onValueChange = { filter = it },
            label = { Text("Filter (tcp, udp, icmp, arp, host A.B.C.D, port N, not …)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked = promisc, onCheckedChange = { promisc = it })
            Text("Promiscuous mode", style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(value = limitMb, onValueChange = { limitMb = it },
            label = { Text("Size limit (MiB)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Button(onClick = {
                running = true
                log = emptyList()
                summary = null
                val params = Rscap.Params(
                    iface = iface, outPath = outPath,
                    filter = filter.ifBlank { null },
                    limitMb = limitMb.toIntOrNull() ?: 512,
                    promisc = promisc,
                )
                CaptureService.start(context, params)
                // Watch the pcap file growth while capturing (the service
                // writes status lines to logcat; file size is our progress).
                scope.launch {
                    while (running) {
                        val f = File(outPath)
                        if (f.isFile) {
                            log = log.takeLast(50) + "capturing… ${f.length() / 1024} KiB"
                        }
                        kotlinx.coroutines.delay(1000)
                    }
                }
            }, enabled = !running) { Text("Start") }

            Button(onClick = {
                running = false
                CaptureService.stop(context)
                summary = withContext(Dispatchers.IO) { PcapAnalyzer.summarize(outPath) }
                log = log + "capture written to $outPath"
            }, enabled = running) { Text("Stop & analyze") }
        }

        Text("Output: $outPath", style = MaterialTheme.typography.bodySmall, fontSize = 11.sp)

        if (log.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxWidth()) {
                items(log) { l -> Text(l, fontSize = 11.sp, style = MaterialTheme.typography.bodySmall) }
            }
        }

        val s = summary
        if (s != null) {
            Card(Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Capture summary", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text("Packets: ${s.packetCount}   Bytes: ${s.bytesTotal}")
                    Text("Duration: ${((s.lastTs ?: 0.0) - (s.firstTs ?: 0.0)).toFixed(1)} s")
                    Text("Protocols: " + s.byProtocol.entries.joinToString { "${it.key}=${it.value}" })
                    Text("Top conversations:", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    s.conversations.take(10).forEach {
                        Text("  ${it.a} ⇔ ${it.b}  ${it.proto}  ${it.packets} pkt / ${it.bytes} B",
                            fontSize = 11.sp)
                    }
                }
                }
        }
    }
}

private fun Double.toFixed(n: Int): String = java.lang.String.format("%.${n}f", this)
