package ani.sanin.ui.components

import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ani.sanin.isDarkTheme
import ani.sanin.isTvDevice
import ani.sanin.settings.AnimUtils
import ani.sanin.settings.saving.PrefName

data class PillOption(
    val label: String,
    val iconRes: Int = 0,
)

class SegmentPillController(
    val options: List<PillOption>,
    private val getIndex: () -> Int,
    private val onSelect: (Int) -> Unit,
) {
    val focused = mutableStateOf(false)
    private val selected = mutableStateOf(getIndex().coerceIn(options.indices))
    val currentIndex: Int get() = selected.value

    fun select(index: Int) {
        if (index !in options.indices) return
        selected.value = index
        onSelect(index)
    }

    fun attach(view: View) {
        view.isFocusable = true
        if (view is ViewGroup) view.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        view.setOnFocusChangeListener { _, hasFocus -> focused.value = hasFocus }
        view.setOnKeyListener { v, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val index = currentIndex
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (index > 0) select(index - 1)
                    else (v.parent as? View)?.focusSearch(View.FOCUS_LEFT)?.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (index < options.lastIndex) select(index + 1)
                    else (v.parent as? View)?.focusSearch(View.FOCUS_RIGHT)?.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    select((index + 1) % options.size)
                    true
                }
                KeyEvent.KEYCODE_MOVE_HOME -> {
                    select(0)
                    true
                }
                KeyEvent.KEYCODE_MOVE_END -> {
                    select(options.lastIndex)
                    true
                }
                else -> false
            }
        }
    }
}

@Composable
fun SegmentPill(
    controller: SegmentPillController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val showFocusBorder = isTvDevice(context)
    val compact = controller.options.size >= 4
    val narrow = LocalConfiguration.current.screenWidthDp < 400
    val tight = compact && narrow && !showFocusBorder
    val pillHeight = when {
        showFocusBorder -> 72.dp
        tight -> 46.dp
        else -> 56.dp
    }
    val textSize = when {
        tight -> 10.sp
        showFocusBorder && compact -> 13.sp
        showFocusBorder -> 14.sp
        compact -> 11.sp
        else -> 12.sp
    }
    val iconSize = when {
        tight -> 16.dp
        compact -> 18.dp
        else -> 24.dp
    }
    val iconGap = if (tight) 2.dp else if (compact) 4.dp else 8.dp
    val dark = isDarkTheme()
    val contentColor = if (dark) Color.White else Color(0xFF1A1A1A)
    val typedValue = TypedValue()
    context.theme.resolveAttribute(com.google.android.material.R.attr.colorPrimary, typedValue, true)
    val activeTint = Color(typedValue.data)
    val indicatorColor = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
    val focused = controller.focused.value
    val currentIndex = controller.currentIndex
    val animations = AnimUtils.enabled(PrefName.NavRailAnimations)
    val offset = remember { Animatable(currentIndex.toFloat()) }
    val iconTurn = remember { Animatable(0f) }

    LaunchedEffect(currentIndex) {
        if (animations) {
            offset.animateTo(
                currentIndex.toFloat(),
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessLow),
            )
            iconTurn.snapTo(-18f)
            iconTurn.animateTo(
                0f,
                animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
            )
        } else {
            offset.snapTo(currentIndex.toFloat())
            iconTurn.snapTo(0f)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(pillHeight)
            .border(
                width = if (focused && showFocusBorder) 2.dp else 1.dp,
                color = if (focused && showFocusBorder) activeTint else contentColor.copy(alpha = 0.15f),
                shape = RoundedCornerShape(50),
            )
            .background(contentColor.copy(alpha = 0.04f), RoundedCornerShape(50)),
        contentAlignment = Alignment.CenterStart,
    ) {
        val segmentWidth = maxWidth / controller.options.size
        Box(
            modifier = Modifier
                .offset(x = segmentWidth * offset.value)
                .width(segmentWidth)
                .fillMaxHeight()
                .background(indicatorColor, RoundedCornerShape(50)),
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            controller.options.forEachIndexed { index, option ->
                val selected = index == currentIndex
                Box(
                    modifier = Modifier
                        .width(segmentWidth)
                        .fillMaxHeight()
                        .clickable { controller.select(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.foundation.layout.Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (option.iconRes != 0) {
                            Icon(
                                painter = painterResource(id = option.iconRes),
                                contentDescription = null,
                                tint = if (selected) activeTint else contentColor.copy(alpha = 0.65f),
                                modifier = Modifier
                                    .padding(end = iconGap)
                                    .size(iconSize)
                                    .graphicsLayer {
                                        rotationZ = if (selected) iconTurn.value else 0f
                                    },
                            )
                        }
                        Text(
                            text = option.label,
                            color = if (selected) activeTint else contentColor.copy(alpha = 0.65f),
                            fontSize = textSize,
                        )
                    }
                }
            }
        }
    }
}
