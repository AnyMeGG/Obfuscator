package com.rootscope.toolkit.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.rootscope.toolkit.core.RootShell
import com.rootscope.toolkit.modules.DeviceAudit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DeviceAudit.rememberScreen(this)
        setContent {
            RootScopeTheme {
                RootScopeApp(activity = this)
            }
        }
    }
}

@Composable
fun RootScopeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF00E676),
            onPrimary = Color.Black,
            background = Color(0xFF0A0E0A),
            surface = Color(0xFF101410),
            surfaceVariant = Color(0xFF161B16),
            secondary = Color(0xFF69F0AE),
            tertiary = Color(0xFFB2DFDB),
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize()) { content() }
    }
}

@Composable
fun RootScopeApp(activity: ComponentActivity) {
    var authorized by remember { mutableStateOf(false) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }

    // Check root once at startup (and again after authorization, since some
    // su managers only show the grant dialog on first use).
    LaunchedEffect(Unit) {
        rootAvailable = withContext(Dispatchers.IO) { RootShell.available() }
    }

    if (!authorized) {
        AuthorizationGate(
            rootAvailable = rootAvailable,
            onConfirm = { authorized = true },
        )
    } else {
        MainTabs(activity = activity)
    }
}
