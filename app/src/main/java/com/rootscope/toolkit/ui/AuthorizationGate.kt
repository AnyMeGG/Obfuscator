package com.rootscope.toolkit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * AuthorizationGate — first-run scope gate. The tool refuses to operate
 * until the operator confirms the deployment is an authorized engagement.
 */
@Composable
fun AuthorizationGate(
    rootAvailable: Boolean?,
    onConfirm: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("RootScope", style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text("Android penetration testing toolkit", style = MaterialTheme.typography.bodyMedium)

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Authorized Security Testing Only",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "RootScope is designed for penetration testing and security auditing " +
                        "of systems and networks you own or have explicit written permission " +
                        "to test. Using it against networks or devices without authorization " +
                        "may be illegal. You are responsible for compliance with all applicable " +
                        "laws and the terms of your engagement.",
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.sp,
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Environment", style = MaterialTheme.typography.titleSmall)
                val root = when (rootAvailable) {
                    null -> "checking…"
                    true -> "available (su grants uid 0)"
                    false -> "NOT available — root features will fail"
                }
                Text("Root: $root", style = MaterialTheme.typography.bodySmall)
            }
        }

        Button(onClick = onConfirm, enabled = rootAvailable != null) {
            Text("I confirm this deployment is for authorized security testing")
        }

        Text(
            "Build & usage documentation: README.md in the project repository.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
