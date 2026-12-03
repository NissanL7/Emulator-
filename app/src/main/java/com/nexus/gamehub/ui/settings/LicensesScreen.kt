package com.nexus.gamehub.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.ui.components.CardSurface

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val licenses = listOf(
        "Nexus CHIP-8 core" to "MIT — original implementation, (c) Nexus Game Hub contributors",
        "Kotlin" to "Apache License 2.0 — JetBrains",
        "Jetpack Compose / AndroidX (activity, navigation, lifecycle)" to "Apache License 2.0 — Google",
        "Room" to "Apache License 2.0 — Google",
        "DataStore" to "Apache License 2.0 — Google",
        "Coil" to "Apache License 2.0 — Coil Contributors",
        "DocumentFile" to "Apache License 2.0 — Google",
        "libretro cores (optional, user-supplied addons)" to "Respective upstream licenses (GPL-family and custom); not distributed with Nexus",
        "Moonlight (external client)" to "GPLv3 — Moonlight Stream Project (external app, not bundled)",
        "Box64 (user-supplied runtime pack component)" to "MIT — Copyright (c) 2020 ptitSeb (github.com/ptitSeb/box64); never bundled with Nexus",
        "Wine (user-supplied runtime pack component)" to "LGPL-2.1 — WineHQ; never bundled with Nexus",
        "proot (user-supplied runtime pack component)" to "GPL-2.0 — proot-me/proot; never bundled with Nexus",
        "gambatte / nestopia / snes9x / mGBA / PPSSPP / melonDS (optional addons)" to "Upstream licenses apply — see each project",
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Open-source licenses", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
        ) {
            item {
                Text(
                    "Nexus Game Hub ships only original code (MIT) and Apache-2.0 Android libraries. " +
                        "Emulator cores are never bundled; the upstream license governs any core a user " +
                        "loads as an addon.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            licenses.forEach { (name, license) ->
                item {
                    CardSurface(modifier = Modifier.padding(vertical = 6.dp)) {
                        Text(name, fontWeight = FontWeight.Bold)
                        Text(license, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
