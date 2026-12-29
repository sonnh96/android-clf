package com.clf.tunnel.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFFB45309),
    onPrimary = Color.White,
    background = Color(0xFFFAF8F5),
    surface = Color(0xFFFAF8F5),
    surfaceContainer = Color(0xFFF1EDE7),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFBAD41),
    onPrimary = Color(0xFF3A2200),
    background = Color(0xFF151311),
    surface = Color(0xFF151311),
    surfaceContainer = Color(0xFF211E1B),
)

@Composable
fun ClfTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
