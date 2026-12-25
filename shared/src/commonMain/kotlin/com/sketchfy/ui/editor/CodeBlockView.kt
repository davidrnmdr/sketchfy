package com.sketchfy.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchfy.domain.model.CodeBlock
import com.sketchfy.ui.theme.CatppuccinMocha
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun CodeBlockView(
    block: CodeBlock,
    onChangeLanguage: (String) -> Unit,
    onChangeSource: (String) -> Unit,
    onDelete: () -> Unit,
    onFocus: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var languageMenuExpanded by remember(block.id) { mutableStateOf(false) }
    var wasFocused by remember(block.id) { mutableStateOf(false) }
    val textState = remember(block.id) { TextFieldState(initialText = block.code) }
    var lastEmitted by remember(block.id) { mutableStateOf(block.code) }
    val latestOnChangeSource by rememberUpdatedState(onChangeSource)
    val latestOnFocus by rememberUpdatedState(onFocus)

    LaunchedEffect(block.id, block.code) {
        if (block.code != lastEmitted && block.code != textState.text.toString()) {
            lastEmitted = block.code
            textState.setTextAndPlaceCursorAtEnd(block.code)
        }
    }

    LaunchedEffect(textState, block.id) {
        snapshotFlow { textState.text.toString() }
            .distinctUntilChanged()
            .collect { current ->
                if (current != lastEmitted) {
                    lastEmitted = current
                    latestOnChangeSource(current)
                }
            }
    }

    val outputTransformation = remember(block.language) {
        OutputTransformation {
            val highlighted = highlightCode(asCharSequence().toString(), block.language)
            highlighted.spanStyles.forEach { span ->
                addStyle(span.item, span.start, span.end)
            }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                if (focusState.hasFocus && !wasFocused) {
                    latestOnFocus()
                }
                wasFocused = focusState.hasFocus
            },
        shape = RoundedCornerShape(8.dp),
        color = CatppuccinMocha.Crust,
        border = BorderStroke(1.dp, CatppuccinMocha.Surface0),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CatppuccinMocha.Mantle)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Text(
                        text = "${block.language.ifBlank { "text" }} ▾",
                        color = CatppuccinMocha.Subtext0,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .clickable { languageMenuExpanded = true }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                    DropdownMenu(
                        expanded = languageMenuExpanded,
                        onDismissRequest = { languageMenuExpanded = false },
                        containerColor = CatppuccinMocha.Surface0,
                    ) {
                        SupportedCodeLanguages.forEach { lang ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = lang,
                                        color = if (lang == block.language) CatppuccinMocha.Mauve else CatppuccinMocha.Text,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                },
                                onClick = {
                                    languageMenuExpanded = false
                                    onChangeLanguage(lang)
                                },
                            )
                        }
                    }
                }

                Text(
                    text = "Delete",
                    color = CatppuccinMocha.Overlay1,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable(onClick = onDelete)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }

            HorizontalDivider(thickness = 1.dp, color = CatppuccinMocha.Surface0)

            BasicTextField(
                state = textState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                textStyle = TextStyle(
                    color = CatppuccinMocha.Text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                ),
                cursorBrush = SolidColor(CatppuccinMocha.Mauve),
                outputTransformation = outputTransformation,
                decorator = { innerTextField ->
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (textState.text.isEmpty()) {
                            Text(
                                text = "Write code...",
                                color = CatppuccinMocha.Overlay0,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
    }
}
