package com.pasq96.headunit.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

private val Rise = 16.dp

/**
 * Panel enter/exit: alpha + a short rise over [Mo.base]. The animated value is read in the layer block only,
 * so a frame costs no recomposition; the content stays composed until the exit has finished.
 */
@Composable
internal fun <T : Any> PanelOf(value: T?, content: @Composable (T) -> Unit) {
    val t = remember { Animatable(0f) }
    var held by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != null) { held = value; t.animateTo(1f, tween(Mo.base)) }
        else { t.animateTo(0f, tween(Mo.base)); held = null }
    }
    // the current value wins while present: no frame shows the previous content after a switch
    val shown = value ?: held
    if (shown != null) Box(Modifier.graphicsLayer { alpha = t.value; translationY = (1f - t.value) * Rise.toPx() }) { content(shown) }
}

/** Boolean flavour of [PanelOf]. */
@Composable
internal fun Panel(visible: Boolean, content: @Composable () -> Unit) = PanelOf(if (visible) Unit else null) { content() }
