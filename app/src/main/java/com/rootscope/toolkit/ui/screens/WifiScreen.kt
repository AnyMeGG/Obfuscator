package com.rootscope.toolkit.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rootscope.toolkit.modules.WifiSurvey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Wi-Fi survey screen: AP inventory with security posture flags. */
@Composable
fun WifiScreen() {
    val context = LocalContext.current
    var aps by remember { mutableStateOf<List<WifiSurvey.Ap>>(emptyList()) }
    var state by remember { mutableStateOf<WifiSurvey.WifiState?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        busy = true
        aps = withContext(Dispatchers.IO) { WifiSurvey.scan(context) }
        state = withContext(Dispatchers.IO) { WifiSurvey.state() }
        busy = false
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Wi-Fi attack surface", style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary)

        val scope = androidx.compose.runtime.rememberCoroutineScope()
        Button(onClick = {
            scope.launch(Dispatchers.IO) {
                busy = true
                aps = WifiSurvey.scan(context)
                state = WifiSurvey.state()
                busy = false
            }
        }, enabled = !busy) { Text("Rescan") }

        state?.let { s ->
            Card(Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Association", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text("SSID: ${s.currentSsid ?: "-"}  BSSID: ${s.bssid ?: "-"}")
                    Text("Channel: ${s.channel ?: "-"}   Country: ${s.country ?: "-"}")
                }
            }
        }

        val open = aps.count { it.open }
        val wpa3 = aps.count { it.wpa3 }
        Text("${aps.size} APs — $open open, $wpa3 WPA3-capable",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold)

        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(aps) { ap ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(ap.ssid.ifBlank { "<hidden>" }, fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodySmall)
                        Text("ch${ap.channel} ${ap.channelWidthMhz?.let { "${it}MHz" } ?: ""}  ${ap.rssi}dBm  ${ap.bssid}",
                            fontSize = 11.sp)
                        val flag = when {
                            ap.open -> "⚠ OPEN"
                            !ap.wpa3 -> "legacy-only"
                            else -> "WPA3"
                        }
                        Text("$flag  ${ap.security}", fontSize = 11.sp,
                            color = if (ap.open) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
        }
    }
}
