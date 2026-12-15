package ani.sanin.ui.components

import android.util.TypedValue
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ani.sanin.R
import ani.sanin.isDarkTheme
import ani.sanin.isTvDevice
import ani.sanin.settings.AnimUtils
import ani.sanin.settings.saving.PrefName

private val THEME_MODES = listOf(2, 0, 1)
private val THEME_LABELS = mapOf(2 to "System", 0 to "Light", 1 to "Dark")
private val THEME_ICONS = mapOf(
    2 to R.drawable.ic_theme_system,
    0 to R.drawable.ic_theme_light,
    1 to R.drawable.ic_theme_dark,
)

@Composable
fun ThemeModePill(
    currentMode: Int,
    onSelect: (Int) -> Unit,
) {
    val view = LocalView.current
    val context = LocalContext.current
    val showFocusBorder = isTvDevice(context)
    val pillHeight = if (showFocusBorder) 72.dp else 56.dp
    val textSize = if (isTvDevice(context)) 14.sp else 12.sp
    val dark = isDarkTheme()
    val contentColor = if (dark) Color.White else Color(0xFF1A1A1A)
    val typedValue = TypedValue()
    context.theme.resolveAttribute(com.google.android.material.R.attr.colorPrimary, typedValue, true)
    val activeTint = Color(typedValue.data)
    val indicatorColor = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)

    var focused by remember { mutableStateOf(false) }
    val index = THEME_MODES.indexOf(currentMode).coerceAtLeast(0)
    val animations = AnimUtils.enabled(PrefName.NavRailAnimations)
    val offset = remember { Animatable(index.toFloat()) }
    val iconTurn = remember { Animatable(0f) }

    LaunchedEffect(index) {
        if (animations) {
            offset.animateTo(
                index.toFloat(),
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessLow),
            )
            iconTurn.snapTo(-18f)
            iconTurn.animateTo(
                0f,
                animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
            )
        } else {
            offset.snapTo(index.toFloat())
            iconTurn.snapTo(0f)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(pillHeight)
            .focusable()
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyUp) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        if (index > 0) onSelect(THEME_MODES[index - 1])
                        else (view.parent as? View)?.focusSearch(View.FOCUS_LEFT)?.requestFocus()
                        true
                    }
                    Key.DirectionRight -> {
                        if (index < THEME_MODES.lastIndex) onSelect(THEME_MODES[index + 1])
                        else (view.parent as? View)?.focusSearch(View.FOCUS_RIGHT)?.requestFocus()
                        true
                    }
                    Key.MoveHome -> { onSelect(THEME_MODES.first()); true }
                    Key.MoveEnd -> { onSelect(THEME_MODES.last()); true }
                    Key.Enter, Key.DirectionCenter -> {
                        onSelect(THEME_MODES[(index + 1) % THEME_MODES.size])
                        true
                    }
                    else -> false
                }
            }
            .border(
                width = if (focused && showFocusBorder) 2.dp else 1.dp,
                color = if (focused && showFocusBorder) activeTint else contentColor.copy(alpha = 0.15f),
                shape = RoundedCornerShape(50),
            )
            .background(contentColor.copy(alpha = 0.04f), RoundedCornerShape(50)),
        contentAlignment = Alignment.CenterStart,
    ) {
        val segmentWidth = maxWidth / THEME_MODES.size
        Box(
            modifier = Modifier
                .offset(x = segmentWidth * offset.value)
                .width(segmentWidth)
                .fillMaxHeight()
                .background(indicatorColor, RoundedCornerShape(50)),
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            THEME_MODES.forEach { mode ->
                val selected = mode == currentMode
                Box(
                    modifier = Modifier
                        .width(segmentWidth)
                        .fillMaxHeight()
                        .clickable { onSelect(mode) }
                        .focusable(false),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.foundation.layout.Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(id = THEME_ICONS[mode]!!),
                            contentDescription = null,
                            tint = if (selected) activeTint else contentColor.copy(alpha = 0.65f),
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .graphicsLayer {
                                    rotationZ = if (selected) iconTurn.value else 0f
                                },
                        )
                        Text(
                            text = THEME_LABELS[mode]!!,
                            color = if (selected) activeTint else contentColor.copy(alpha = 0.65f),
                            fontSize = textSize,
                        )
                    }
                }
            }
        }
    }
}
