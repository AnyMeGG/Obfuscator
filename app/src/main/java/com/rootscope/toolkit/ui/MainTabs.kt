package com.rootscope.toolkit.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.rootscope.toolkit.ui.screens.CaptureScreen
import com.rootscope.toolkit.ui.screens.ConsoleScreen
import com.rootscope.toolkit.ui.screens.DeviceScreen
import com.rootscope.toolkit.ui.screens.NetReconScreen
import com.rootscope.toolkit.ui.screens.WifiScreen

private val TITLES = listOf("Device", "Network", "Capture", "Wi-Fi", "Console")

@Composable
fun MainTabs(activity: android.app.Activity) {
    var tab by remember { mutableIntStateOf(0) }
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            TITLES.forEachIndexed { i, title ->
                Tab(
                    selected = tab == i,
                    onClick = { tab = i },
                    text = { androidx.compose.material3.Text(title) },
                )
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            when (tab) {
                0 -> DeviceScreen()
                1 -> NetReconScreen()
                2 -> CaptureScreen()
                3 -> WifiScreen()
                4 -> ConsoleScreen()
            }
        }
    }
}
