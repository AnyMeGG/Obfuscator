package com.rootscope.toolkit.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rootscope.toolkit.modules.Console
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Root console screen: real su-backed command runner with history. */
@Composable
fun ConsoleScreen() {
    var cmd by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val listState = rememberLazyListState()
    val rendered = remember { mutableStateOf<List<Console.Line>>(emptyList()) }

    LaunchedEffect(Unit) {
        Console.lines.collect { line ->
            rendered.value = rendered.value + line
            listState.animateScrollToItem(maxOf(0, rendered.value.size - 1))
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Root console (su)", style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary)

        LazyColumn(Modifier.fillMaxSize().weight(1f), state = listState) {
            items(rendered.value) { line ->
                Text(
                    line.text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = when (line.kind) {
                        Console.Line.Kind.INPUT -> MaterialTheme.colorScheme.primary
                        Console.Line.Kind.ERROR -> MaterialTheme.colorScheme.error
                        Console.Line.Kind.INFO -> MaterialTheme.colorScheme.tertiary
                        Console.Line.Kind.OUTPUT -> MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = cmd, onValueChange = { cmd = it },
                label = { Text("Command (runs as root)") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = !busy,
            )
            Button(onClick = {
                val c = cmd
                cmd = ""
                scope.launch(Dispatchers.IO) {
                    busy = true
                    Console.submit(c)
                    busy = false
                }
            }, enabled = !busy && cmd.isNotBlank()) { Text("Run") }
        }
        if (busy) Text("running…", style = MaterialTheme.typography.bodySmall)
    }
}
