package com.sketchfy.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sketchfy.data.ImageAssetStore
import com.sketchfy.domain.model.ImageBlock
import com.sketchfy.ui.theme.CatppuccinMocha
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

@Composable
fun ImageBlockView(
    block: ImageBlock,
    imageAssetStore: ImageAssetStore?,
    onChangeCaption: (String) -> Unit,
    onDelete: () -> Unit,
    onFocus: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<ImageBitmap?>(
        initialValue = null,
        block.imageId,
        block.mimeType,
        imageAssetStore,
    ) {
        value = null
        value = withContext(Dispatchers.Default) {
            val ext = imageExtensionForMime(block.mimeType) ?: return@withContext null
            val bytes = imageAssetStore?.loadBytes(block.imageId, ext) ?: return@withContext null
            decodeImageBitmap(bytes)
        }
    }

    val initialCaption = block.caption.orEmpty()
    val captionState = remember(block.id) { TextFieldState(initialText = initialCaption) }
    var lastEmitted by remember(block.id) { mutableStateOf(initialCaption) }
    var wasFocused by remember(block.id) { mutableStateOf(false) }
    val latestOnChangeCaption by rememberUpdatedState(onChangeCaption)
    val latestOnFocus by rememberUpdatedState(onFocus)

    LaunchedEffect(block.id, initialCaption) {
        if (initialCaption != lastEmitted && initialCaption != captionState.text.toString()) {
            lastEmitted = initialCaption
            captionState.setTextAndPlaceCursorAtEnd(initialCaption)
        }
    }

    LaunchedEffect(captionState, block.id) {
        snapshotFlow { captionState.text.toString() }
            .distinctUntilChanged()
            .collect { current ->
                if (current != lastEmitted) {
                    lastEmitted = current
                    latestOnChangeCaption(current)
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
        color = CatppuccinMocha.Mantle,
        border = BorderStroke(1.dp, CatppuccinMocha.Surface0),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CatppuccinMocha.Crust)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${block.widthPx} × ${block.heightPx} · ${block.mimeType.removePrefix("image/").uppercase()}",
                    color = CatppuccinMocha.Subtext0,
                    fontSize = 12.sp,
                )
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

            val loadedBitmap = bitmap
            if (loadedBitmap != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = loadedBitmap,
                        contentDescription = block.caption ?: "Embedded image",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .clip(RoundedCornerShape(6.dp)),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp)
                        .height(140.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(CatppuccinMocha.Surface0),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Image unavailable (${block.widthPx} × ${block.heightPx})",
                        color = CatppuccinMocha.Subtext0,
                        fontSize = 13.sp,
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = CatppuccinMocha.Surface0)

            BasicTextField(
                state = captionState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                textStyle = TextStyle(
                    color = CatppuccinMocha.Subtext1,
                    fontSize = 13.sp,
                ),
                cursorBrush = SolidColor(CatppuccinMocha.Mauve),
                lineLimits = TextFieldLineLimits.SingleLine,
                decorator = { innerTextField ->
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (captionState.text.isEmpty()) {
                            Text(
                                text = "Add a caption...",
                                color = CatppuccinMocha.Overlay0,
                                fontSize = 13.sp,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
    }
}
