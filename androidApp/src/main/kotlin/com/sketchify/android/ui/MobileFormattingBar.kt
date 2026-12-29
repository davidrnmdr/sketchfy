package com.sketchify.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchify.ui.theme.SketchifyTheme

enum class MobileFormatAction(
    val label: String,
    val isMonospace: Boolean = false,
) {
    H1("H1"),
    H2("H2"),
    MATH("\$Math\$", isMonospace = true),
    CODE("Code", isMonospace = true),
    IMAGE("Image"),
    LINK("[[Link]]", isMonospace = true),
}

@Composable
fun MobileFormattingBar(
    onAction: (MobileFormatAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SketchifyTheme.colors.panel)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(color = SketchifyTheme.colors.surface1, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MobileFormatAction.entries.forEach { action ->
                FormatActionChip(
                    action = action,
                    accentColor = accentForFormatAction(action),
                    onClick = { onAction(action) },
                )
            }
        }
    }
}

@Composable
private fun FormatActionChip(
    action: MobileFormatAction,
    accentColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = SketchifyTheme.colors.surface0,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
    ) {
        Text(
            text = action.label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            color = accentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = if (action.isMonospace) FontFamily.Monospace else FontFamily.Default,
        )
    }
}

@Composable
@ReadOnlyComposable
private fun accentForFormatAction(action: MobileFormatAction): Color = when (action) {
    MobileFormatAction.H1, MobileFormatAction.H2 -> SketchifyTheme.colors.secondary
    MobileFormatAction.MATH -> SketchifyTheme.colors.warm
    MobileFormatAction.CODE -> SketchifyTheme.colors.teal
    MobileFormatAction.IMAGE -> SketchifyTheme.colors.success
    MobileFormatAction.LINK -> SketchifyTheme.colors.blue
}
