/*
 * Copyright (C) 2026 Marko Bosko, Mantra Productions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.app.settings.dictate

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.dictate.send.TakeSender
import dev.patrickgold.florisboard.dictate.send.TakeTarget
import dev.patrickgold.florisboard.dictate.ui.MaHost

/** Chirp takes to his Mac over Tailscale (24.12.2026): one switch, the address, one line of counts. */
@Composable
internal fun MaTakeSendSection() {
    val c = LocalContext.current
    val line by TakeSender.line.collectAsState()
    var on by remember { mutableStateOf(TakeSender.on(c)) }
    var address by remember { mutableStateOf(TakeSender.address(c)) }
    var saved by remember { mutableStateOf(address) }
    val good = address.isBlank() || TakeTarget.parse(address) != null
    // Only a finished entry is saved: on the way to 100.x.x.12 stands 100.x.x.1, which may be another machine.
    fun save() {
        if (address != saved && TakeSender.setAddress(c, address)) { address = TakeSender.address(c); saved = address }
    }
    LaunchedEffect(Unit) { TakeSender.wake(c) }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Send takes to the Mac", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Chirp 3 takes, audio and text, over Tailscale only. Needs \"keep audio\" in History.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = on, onCheckedChange = { TakeSender.setOn(c, it); on = it },
                colors = SwitchDefaults.colors(
                    checkedTrackColor = MaHost.SwitchOn, checkedThumbColor = Color.White,
                    uncheckedTrackColor = Color.White, uncheckedThumbColor = MaHost.Muted, uncheckedBorderColor = MaHost.Muted,
                ),
            )
        }
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            label = { Text("Address of the Mac (100.x.x.x:${TakeTarget.DEFAULT_PORT})") },
            isError = !good,
            supportingText = when {
                !good -> { { Text("Only a Tailscale address, in numbers") } }
                address != saved -> { { Text("Press Done to save") } }
                else -> null
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) save() },
        )
        Text(line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
