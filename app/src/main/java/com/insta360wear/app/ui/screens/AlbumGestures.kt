package com.insta360wear.app.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.insta360wear.app.core.i18n.tr
import kotlin.math.abs

/** Only a deliberate one-finger horizontal swipe changes items. Playback controls stay outside. */
@Composable
internal fun Modifier.browseWorks(move: ((Int) -> Unit)?): Modifier {
    if (move == null) return this
    val step by rememberUpdatedState(move)
    val description = tr("Swipe to browse")
    return semantics { contentDescription = description }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var horizontal = false
            while (true) {
                val touch = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (touch.id != down.id || touch.isConsumed) break
                val delta = touch.position - down.position
                if (!horizontal && delta.getDistance() >= viewConfiguration.touchSlop) {
                    if (abs(delta.x) < abs(delta.y) * 1.5f) break
                    horizontal = true
                }
                if (horizontal) touch.consume()
                if (!touch.pressed) {
                    if (horizontal && abs(delta.x) > size.width * .22f && abs(delta.x) > abs(delta.y) * 1.5f) {
                        step(if (delta.x < 0) 1 else -1)
                    }
                    break
                }
            }
        }
    }
}
