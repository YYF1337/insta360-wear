package com.insta360wear.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp

object OColors {
    val Yellow = Color(0xFFFFD400)
    val YellowPressed = Color(0xFFE5BF00)
    val YellowSoft = Color(0xFFFFEA80)
    val CardGrey = Color(0xFFF2F4F6)
    val PageGrey = Color(0xFFF5F5F5)
    val TextMain = Color(0xFF0F0F0D)
    val TextDark = Color(0xFF262629)
    val CircleBtn = Color(0x9931353D)
    val CapsuleGrey = Color(0x9931353D)
    val Red = Color(0xFFFF4040)
    val NewRed = Color(0xFFFF3329)
    val White40 = Color(0x66FFFFFF)
    val White56 = Color(0x8FF5F5F5)
    val White80 = Color(0x80FFFFFF)
}

@Composable
fun PressBox(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    scaleDown: Float = 0.92f,
    contentAlignment: Alignment = Alignment.Center,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) scaleDown else 1f,
        animationSpec = if (pressed) tween(120) else spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "official_press",
    )
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, enabled = enabled, onClick = onClick),
        contentAlignment = contentAlignment,
        content = content,
    )
}

@Composable
fun OImage(
    @DrawableRes res: Int,
    size: Dp,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    contentScale: ContentScale = ContentScale.Fit,
) {
    Image(
        painter = painterResource(id = res),
        contentDescription = null,
        modifier = modifier.size(size),
        contentScale = contentScale,
        colorFilter = tint?.let { ColorFilter.tint(it) },
    )
}
