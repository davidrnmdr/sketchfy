package com.sketchify.ui.icons

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom vector icons for Sketchify (zero external icon-pack dependency).
 * Every icon uses white fill/stroke so Material3 [Icon] tinting adapts seamlessly to any Theme.
 */
object SketchifyIcons {
    const val BRAND_ASPECT_RATIO: Float = 868.848f / 1024f

    /**
     * Exact Sketchify brand mark derived from the project's `sketchify.svg` (EvenOdd fill rule).
     */
    val BrandMark: ImageVector by lazy {
        ImageVector.Builder(
            name = "SketchifyBrandMark",
            defaultWidth = 24.dp,
            defaultHeight = 28.285.dp,
            viewportWidth = 868.848f,
            viewportHeight = 1024f,
        ).apply {
            path(
                fill = SolidColor(Color.White),
                pathFillType = PathFillType.EvenOdd,
            ) {
                moveTo(297.35f, 155.151f)
                lineTo(437.028f, 155.151f)
                curveTo(452.108f, 65.94f, 529.141f, 0.483f, 619.617f, 0.003f)
                curveTo(710.093f, -0.478f, 787.817f, 64.156f, 803.844f, 153.202f)
                curveTo(819.87f, 242.249f, 769.56f, 329.927f, 684.594f, 361.022f)
                curveTo(599.628f, 392.118f, 504.607f, 357.628f, 459.368f, 279.273f)
                lineTo(348.936f, 279.273f)
                curveTo(297.523f, 279.273f, 255.845f, 320.951f, 255.845f, 372.364f)
                curveTo(255.845f, 423.776f, 297.523f, 465.454f, 348.936f, 465.454f)
                lineTo(535.117f, 465.454f)
                curveTo(632.341f, 465.454f, 717.724f, 530.061f, 744.151f, 623.624f)
                curveTo(790.411f, 632.885f, 829.944f, 662.69f, 851.576f, 704.615f)
                curveTo(873.209f, 746.541f, 874.59f, 796.031f, 855.33f, 839.098f)
                curveTo(836.07f, 882.165f, 798.261f, 914.129f, 752.59f, 925.955f)
                curveTo(706.919f, 937.781f, 658.348f, 928.185f, 620.606f, 899.879f)
                lineTo(361.716f, 899.879f)
                curveTo(331.49f, 985.37f, 244.07f, 1036.652f, 154.698f, 1021.319f)
                curveTo(65.327f, 1005.985f, 0f, 928.495f, 0f, 837.818f)
                curveTo(0f, 747.141f, 65.327f, 669.651f, 154.698f, 654.318f)
                curveTo(244.07f, 638.984f, 331.49f, 690.266f, 361.716f, 775.758f)
                lineTo(535.117f, 775.758f)
                curveTo(586.53f, 775.757f, 628.207f, 734.079f, 628.207f, 682.667f)
                curveTo(628.207f, 631.254f, 586.53f, 589.576f, 535.117f, 589.576f)
                lineTo(348.936f, 589.576f)
                curveTo(291.019f, 589.576f, 235.501f, 566.446f, 194.716f, 525.326f)
                curveTo(153.931f, 484.206f, 131.257f, 428.5f, 131.731f, 370.586f)
                curveTo(77.476f, 362.301f, 31.635f, 325.968f, 11.179f, 275.039f)
                curveTo(-9.277f, 224.109f, -1.303f, 166.162f, 32.147f, 122.65f)
                curveTo(65.598f, 79.138f, 119.548f, 56.537f, 174.025f, 63.213f)
                curveTo(228.501f, 69.889f, 275.397f, 104.85f, 297.35f, 155.151f)
                close()
                // Top-right ring cutout
                moveTo(713.697f, 186.182f)
                curveTo(713.696f, 134.77f, 672.018f, 93.092f, 620.606f, 93.092f)
                curveTo(569.194f, 93.092f, 527.516f, 134.77f, 527.515f, 186.182f)
                curveTo(527.516f, 237.594f, 569.194f, 279.271f, 620.606f, 279.271f)
                curveTo(672.018f, 279.271f, 713.696f, 237.594f, 713.697f, 186.182f)
                close()
                // Top-left ring cutout
                moveTo(155.152f, 155.151f)
                curveTo(189.427f, 155.151f, 217.212f, 182.937f, 217.212f, 217.212f)
                curveTo(217.212f, 251.487f, 189.427f, 279.273f, 155.152f, 279.273f)
                curveTo(120.876f, 279.273f, 93.091f, 251.487f, 93.091f, 217.212f)
                curveTo(93.091f, 182.937f, 120.876f, 155.151f, 155.152f, 155.151f)
                close()
                // Bottom-right ring cutout
                moveTo(713.697f, 713.697f)
                curveTo(747.972f, 713.697f, 775.758f, 741.482f, 775.758f, 775.758f)
                curveTo(775.758f, 810.033f, 747.972f, 837.818f, 713.697f, 837.818f)
                curveTo(679.422f, 837.818f, 651.636f, 810.033f, 651.636f, 775.758f)
                curveTo(651.636f, 741.482f, 679.422f, 713.697f, 713.697f, 713.697f)
                close()
                // Bottom-left ring cutout
                moveTo(279.273f, 837.818f)
                curveTo(279.273f, 786.405f, 237.594f, 744.727f, 186.182f, 744.727f)
                curveTo(134.769f, 744.727f, 93.091f, 786.405f, 93.091f, 837.818f)
                curveTo(93.091f, 889.231f, 134.769f, 930.909f, 186.182f, 930.909f)
                curveTo(237.594f, 930.909f, 279.273f, 889.231f, 279.273f, 837.818f)
                close()
            }
        }.build()
    }

    /**
     * Fluid Euler-blob & connected-nodes constellation icon for the Graph view.
     */
    val Graph: ImageVector by lazy {
        ImageVector.Builder(
            name = "SketchifyGraph",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Soft outer Euler blob halo around the primary cluster
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.14f,
                stroke = SolidColor(Color.White),
                strokeAlpha = 0.35f,
                strokeLineWidth = 1.15f,
            ) {
                moveTo(4.2f, 6.8f)
                curveTo(4.2f, 3.8f, 7.6f, 2.4f, 10.6f, 3.4f)
                curveTo(13.2f, 4.3f, 13.8f, 7.4f, 12.6f, 10.2f)
                curveTo(11.3f, 13.1f, 7.8f, 14.3f, 5.4f, 12.6f)
                curveTo(3.6f, 11.3f, 4.2f, 8.9f, 4.2f, 6.8f)
                close()
            }
            // Curved connecting arcs between nodes
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(10.5f, 7.8f)
                quadTo(13.5f, 5.8f, 15.6f, 6.5f)
                moveTo(9.8f, 10.4f)
                quadTo(11.8f, 14.0f, 13.6f, 15.8f)
                moveTo(17.7f, 9.2f)
                quadTo(18.6f, 12.4f, 17.0f, 14.9f)
            }
            // Primary node (top-left)
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.28f,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.75f,
            ) {
                circlePath(cx = 8.2f, cy = 8.4f, r = 2.6f)
            }
            // Satellite node (top-right)
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.24f,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
            ) {
                circlePath(cx = 17.6f, cy = 7.0f, r = 2.1f)
            }
            // Bottom-right node
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.26f,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.75f,
            ) {
                circlePath(cx = 15.4f, cy = 17.2f, r = 2.5f)
            }
            // Inner highlight dot in the primary node
            path(fill = SolidColor(Color.White)) {
                circlePath(cx = 8.2f, cy = 8.4f, r = 0.85f)
            }
        }.build()
    }

    /**
     * Sculpted minimalist bin with translucent body fill and fluted ribs for Trash.
     */
    val Trash: ImageVector by lazy {
        ImageVector.Builder(
            name = "SketchifyTrash",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Tapered rounded bin body with soft translucent fill
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.16f,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6.2f, 7.2f)
                lineTo(7.2f, 18.6f)
                curveTo(7.35f, 19.95f, 8.45f, 20.9f, 9.8f, 20.9f)
                lineTo(14.2f, 20.9f)
                curveTo(15.55f, 20.9f, 16.65f, 19.95f, 16.8f, 18.6f)
                lineTo(17.8f, 7.2f)
                close()
            }
            // Top lid bar + arched handle + interior fluted ribs
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Lid bar
                moveTo(4.2f, 7.2f)
                lineTo(19.8f, 7.2f)
                // Handle arch
                moveTo(9.2f, 7.2f)
                lineTo(9.6f, 4.9f)
                curveTo(9.75f, 4.1f, 10.4f, 3.6f, 11.2f, 3.6f)
                lineTo(12.8f, 3.6f)
                curveTo(13.6f, 3.6f, 14.25f, 4.1f, 14.4f, 4.9f)
                lineTo(14.8f, 7.2f)
                // Fluted interior ribs
                moveTo(10.3f, 11.2f)
                lineTo(10.6f, 16.8f)
                moveTo(13.7f, 11.2f)
                lineTo(13.4f, 16.8f)
            }
        }.build()
    }

    /**
     * Rounded beveled keycap with crisp command-clover glyph for Shortcuts.
     */
    val Shortcuts: ImageVector by lazy {
        ImageVector.Builder(
            name = "SketchifyShortcuts",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Soft keycap surface
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.14f,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                roundedRectPath(left = 3.2f, top = 3.2f, right = 20.8f, bottom = 20.8f, radius = 4.6f)
            }
            // Crisp command clover (⌘) centered inside keycap
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Center square
                moveTo(10.2f, 10.2f)
                lineTo(13.8f, 10.2f)
                lineTo(13.8f, 13.8f)
                lineTo(10.2f, 13.8f)
                close()
                // Top-left loop
                moveTo(10.2f, 10.2f)
                lineTo(8.5f, 10.2f)
                curveTo(7.4f, 10.2f, 6.6f, 9.4f, 6.6f, 8.4f)
                curveTo(6.6f, 7.4f, 7.4f, 6.6f, 8.4f, 6.6f)
                curveTo(9.4f, 6.6f, 10.2f, 7.4f, 10.2f, 8.5f)
                close()
                // Top-right loop
                moveTo(13.8f, 10.2f)
                lineTo(13.8f, 8.5f)
                curveTo(13.8f, 7.4f, 14.6f, 6.6f, 15.6f, 6.6f)
                curveTo(16.6f, 6.6f, 17.4f, 7.4f, 17.4f, 8.4f)
                curveTo(17.4f, 9.4f, 16.6f, 10.2f, 15.5f, 10.2f)
                close()
                // Bottom-right loop
                moveTo(13.8f, 13.8f)
                lineTo(15.5f, 13.8f)
                curveTo(16.6f, 13.8f, 17.4f, 14.6f, 17.4f, 15.6f)
                curveTo(17.4f, 16.6f, 16.6f, 17.4f, 15.6f, 17.4f)
                curveTo(14.6f, 17.4f, 13.8f, 16.6f, 13.8f, 15.5f)
                close()
                // Bottom-left loop
                moveTo(10.2f, 13.8f)
                lineTo(10.2f, 15.5f)
                curveTo(10.2f, 16.6f, 9.4f, 17.4f, 8.4f, 17.4f)
                curveTo(7.4f, 17.4f, 6.6f, 16.6f, 6.6f, 15.6f)
                curveTo(6.6f, 14.6f, 7.4f, 13.8f, 8.5f, 13.8f)
                close()
            }
        }.build()
    }

    /**
     * Sculpted dual-layer precision gear medallion for Settings.
     */
    val Settings: ImageVector by lazy {
        ImageVector.Builder(
            name = "SketchifySettings",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Soft outer 6-lobe sculpted gear ring
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.15f,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(10.2f, 3.4f)
                curveTo(10.4f, 2.7f, 11.1f, 2.3f, 12.0f, 2.3f)
                curveTo(12.9f, 2.3f, 13.6f, 2.7f, 13.8f, 3.4f)
                lineTo(14.3f, 4.9f)
                curveTo(15.0f, 5.15f, 15.65f, 5.5f, 16.2f, 5.95f)
                lineTo(17.75f, 5.55f)
                curveTo(18.45f, 5.38f, 19.2f, 5.75f, 19.65f, 6.5f)
                curveTo(20.1f, 7.25f, 20.1f, 8.1f, 19.6f, 8.65f)
                lineTo(18.55f, 9.8f)
                curveTo(18.75f, 10.5f, 18.85f, 11.25f, 18.85f, 12.0f)
                curveTo(18.85f, 12.75f, 18.75f, 13.5f, 18.55f, 14.2f)
                lineTo(19.6f, 15.35f)
                curveTo(20.1f, 15.9f, 20.1f, 16.75f, 19.65f, 17.5f)
                curveTo(19.2f, 18.25f, 18.45f, 18.62f, 17.75f, 18.45f)
                lineTo(16.2f, 18.05f)
                curveTo(15.65f, 18.5f, 15.0f, 18.85f, 14.3f, 19.1f)
                lineTo(13.8f, 20.6f)
                curveTo(13.6f, 21.3f, 12.9f, 21.7f, 12.0f, 21.7f)
                curveTo(11.1f, 21.7f, 10.4f, 21.3f, 10.2f, 20.6f)
                lineTo(9.7f, 19.1f)
                curveTo(9.0f, 18.85f, 8.35f, 18.5f, 7.8f, 18.05f)
                lineTo(6.25f, 18.45f)
                curveTo(5.55f, 18.62f, 4.8f, 18.25f, 4.35f, 17.5f)
                curveTo(3.9f, 16.75f, 3.9f, 15.9f, 4.4f, 15.35f)
                lineTo(5.45f, 14.2f)
                curveTo(5.25f, 13.5f, 5.15f, 12.75f, 5.15f, 12.0f)
                curveTo(5.15f, 11.25f, 5.25f, 10.5f, 5.45f, 9.8f)
                lineTo(4.4f, 8.65f)
                curveTo(3.9f, 8.1f, 3.9f, 7.25f, 4.35f, 6.5f)
                curveTo(4.8f, 5.75f, 5.55f, 5.38f, 6.25f, 5.55f)
                lineTo(7.8f, 5.95f)
                curveTo(8.35f, 5.5f, 9.0f, 5.15f, 9.7f, 4.9f)
                close()
            }
            // Inner precision ring
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.22f,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.65f,
            ) {
                circlePath(cx = 12f, cy = 12f, r = 3.2f)
            }
            // Center jewel dot
            path(fill = SolidColor(Color.White), fillAlpha = 0.85f) {
                circlePath(cx = 12f, cy = 12f, r = 1.0f)
            }
        }.build()
    }

    /**
     * Dual orbital sync arcs with glowing core dot for Sync.
     */
    val Sync: ImageVector by lazy {
        ImageVector.Builder(
            name = "SketchifySync",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Soft orbital core dot
            path(
                fill = SolidColor(Color.White),
                fillAlpha = 0.26f,
                stroke = SolidColor(Color.White),
                strokeAlpha = 0.5f,
                strokeLineWidth = 1.2f,
            ) {
                circlePath(cx = 12f, cy = 12f, r = 2.1f)
            }
            // Upper sweeping orbital arc + arrowhead
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5.1f, 10.6f)
                curveTo(5.8f, 6.8f, 9.1f, 4.2f, 13.0f, 4.4f)
                curveTo(15.6f, 4.55f, 17.8f, 6.0f, 19.0f, 8.2f)
                // Upper-right arrowhead
                moveTo(15.7f, 8.3f)
                lineTo(19.2f, 8.5f)
                lineTo(19.4f, 5.0f)
                // Lower sweeping orbital arc + arrowhead
                moveTo(18.9f, 13.4f)
                curveTo(18.2f, 17.2f, 14.9f, 19.8f, 11.0f, 19.6f)
                curveTo(8.4f, 19.45f, 6.2f, 18.0f, 5.0f, 15.8f)
                // Lower-left arrowhead
                moveTo(8.3f, 15.7f)
                lineTo(4.8f, 15.5f)
                lineTo(4.6f, 19.0f)
            }
        }.build()
    }

    val WindowMinimize: ImageVector by lazy {
        ImageVector.Builder(
            name = "WindowMinimize",
            defaultWidth = 16.dp,
            defaultHeight = 16.dp,
            viewportWidth = 16f,
            viewportHeight = 16f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.35f,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(3.5f, 8.5f)
                lineTo(12.5f, 8.5f)
            }
        }.build()
    }

    val WindowMaximize: ImageVector by lazy {
        ImageVector.Builder(
            name = "WindowMaximize",
            defaultWidth = 16.dp,
            defaultHeight = 16.dp,
            viewportWidth = 16f,
            viewportHeight = 16f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.3f,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                roundedRectPath(left = 3.5f, top = 3.5f, right = 12.5f, bottom = 12.5f, radius = 1.5f)
            }
        }.build()
    }

    val WindowRestore: ImageVector by lazy {
        ImageVector.Builder(
            name = "WindowRestore",
            defaultWidth = 16.dp,
            defaultHeight = 16.dp,
            viewportWidth = 16f,
            viewportHeight = 16f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.3f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Front square
                roundedRectPath(left = 3.2f, top = 5.4f, right = 10.6f, bottom = 12.8f, radius = 1.2f)
                // Back square top-right contour
                moveTo(5.6f, 5.4f)
                lineTo(5.6f, 4.2f)
                curveTo(5.6f, 3.65f, 6.05f, 3.2f, 6.6f, 3.2f)
                lineTo(11.8f, 3.2f)
                curveTo(12.35f, 3.2f, 12.8f, 3.65f, 12.8f, 4.2f)
                lineTo(12.8f, 9.4f)
                curveTo(12.8f, 9.95f, 12.35f, 10.4f, 11.8f, 10.4f)
                lineTo(10.6f, 10.4f)
            }
        }.build()
    }

    val WindowClose: ImageVector by lazy {
        ImageVector.Builder(
            name = "WindowClose",
            defaultWidth = 16.dp,
            defaultHeight = 16.dp,
            viewportWidth = 16f,
            viewportHeight = 16f,
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.4f,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(4f, 4f)
                lineTo(12f, 12f)
                moveTo(12f, 4f)
                lineTo(4f, 12f)
            }
        }.build()
    }
}

@Composable
fun SketchifyLogoMark(
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = "Sketchify",
) {
    Icon(
        imageVector = SketchifyIcons.BrandMark,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.aspectRatio(SketchifyIcons.BRAND_ASPECT_RATIO),
    )
}

private fun androidx.compose.ui.graphics.vector.PathBuilder.circlePath(
    cx: Float,
    cy: Float,
    r: Float,
) {
    val k = r * 0.5522848f
    moveTo(cx, cy - r)
    curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
    curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
    curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
    curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
    close()
}

private fun androidx.compose.ui.graphics.vector.PathBuilder.roundedRectPath(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    radius: Float,
) {
    val r = radius.coerceAtMost(minOf((right - left) / 2f, (bottom - top) / 2f))
    val k = r * 0.5522848f
    moveTo(left + r, top)
    lineTo(right - r, top)
    curveTo(right - r + k, top, right, top + r - k, right, top + r)
    lineTo(right, bottom - r)
    curveTo(right, bottom - r + k, right - r + k, bottom, right - r, bottom)
    lineTo(left + r, bottom)
    curveTo(left + r - k, bottom, left, bottom - r + k, left, bottom - r)
    lineTo(left, top + r)
    curveTo(left, top + r - k, left + r - k, top, left + r, top)
    close()
}
