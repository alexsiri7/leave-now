package net.interstellarai.leavenow.ui

import androidx.compose.runtime.Composable

/** For the phone's own way back, where it has one. An iPhone does not, so every page also has a button. */
@Composable
expect fun BackHandler(enabled: Boolean = true, onBack: () -> Unit)
