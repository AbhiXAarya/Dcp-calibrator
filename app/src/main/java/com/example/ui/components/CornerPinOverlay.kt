package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.dng.PatchSampler
import com.example.model.PointF2D
import com.example.model.QuadCorners
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive 4x6 perspective corner-pin overlay drawn over the linear DNG preview bitmap.
 * Maps pointer drags strictly inside the aspect-fitted image bounds so normalized corner
 * coordinates always match underlying image pixels across screen sizes and orientations.
 */
@Composable
fun CornerPinOverlay(
  bitmap: Bitmap,
  corners: QuadCorners,
  onCornerMoved: (Int, PointF2D) -> Unit,
  modifier: Modifier = Modifier,
) {
  val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
  val density = LocalDensity.current
  val currentCorners by rememberUpdatedState(corners)
  val currentOnMoved by rememberUpdatedState(onCornerMoved)

  var activeCornerIndex by remember { mutableIntStateOf(-1) }

  val amber = MaterialTheme.colorScheme.primary
  val cyan = MaterialTheme.colorScheme.secondary
  val scrimColor = MaterialTheme.colorScheme.background.copy(alpha = 0.56f)
  val handleBg = MaterialTheme.colorScheme.background.copy(alpha = 0.85f)
  val onHandleText = MaterialTheme.colorScheme.onBackground
  val cdCanvas = stringResource(R.string.cd_corner_pin_canvas)

  val patchGeometries = remember(corners) {
    PatchSampler.computePatchGeometries(corners)
  }

  val labelPaint = remember(density, onHandleText) {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.argb(
        220,
        (onHandleText.red * 255).toInt(),
        (onHandleText.green * 255).toInt(),
        (onHandleText.blue * 255).toInt(),
      )
      textSize = with(density) { 10.dp.toPx() }
      textAlign = Paint.Align.CENTER
      typeface = Typeface.MONOSPACE
    }
  }

  val pinLabelPaint = remember(density) {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.WHITE
      textSize = with(density) { 10.dp.toPx() }
      textAlign = Paint.Align.CENTER
      typeface = Typeface.DEFAULT_BOLD
    }
  }

  BoxWithConstraints(
    modifier = modifier
      .background(MaterialTheme.colorScheme.surfaceContainerLowest)
      .testTag("corner_pin_canvas")
      .semantics { contentDescription = cdCanvas },
  ) {
    val boxW = with(density) { maxWidth.toPx() }
    val boxH = with(density) { maxHeight.toPx() }
    val hitRadiusPx = with(density) { 40.dp.toPx() } // 80.dp diameter touch hit zone (> 48.dp)

    // Compute exact aspect-fit rectangle of the bitmap inside the container
    val imgRect = remember(boxW, boxH, bitmap.width, bitmap.height) {
      val pad = with(density) { 12.dp.toPx() }
      val availW = (boxW - pad * 2f).coerceAtLeast(1f)
      val availH = (boxH - pad * 2f).coerceAtLeast(1f)
      val scale = min(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
      val drawW = bitmap.width * scale
      val drawH = bitmap.height * scale
      val left = (boxW - drawW) * 0.5f
      val top = (boxH - drawH) * 0.5f
      ImageFitRect(left, top, drawW, drawH)
    }

    fun toScreen(pt: PointF2D): Offset = Offset(
      x = imgRect.left + pt.x * imgRect.width,
      y = imgRect.top + pt.y * imgRect.height,
    )

    fun toNormalized(pos: Offset): PointF2D = PointF2D(
      x = ((pos.x - imgRect.left) / imgRect.width).coerceIn(0.01f, 0.99f),
      y = ((pos.y - imgRect.top) / imgRect.height).coerceIn(0.01f, 0.99f),
    )

    Canvas(
      modifier = Modifier
        .fillMaxSize()
        .pointerInput(imgRect) {
          detectDragGestures(
            onDragStart = { startOffset ->
              val list = currentCorners.asList()
              var bestIdx = -1
              var bestDist = Float.MAX_VALUE
              list.forEachIndexed { idx, pt ->
                val p = toScreen(pt)
                val dist = hypot(startOffset.x - p.x, startOffset.y - p.y)
                if (dist < bestDist) {
                  bestDist = dist
                  bestIdx = idx
                }
              }
              activeCornerIndex = if (bestDist <= hitRadiusPx * 1.4f) bestIdx else -1
            },
            onDrag = { change, _ ->
              if (activeCornerIndex in 0..3) {
                change.consume()
                currentOnMoved(activeCornerIndex, toNormalized(change.position))
              }
            },
            onDragEnd = { activeCornerIndex = -1 },
            onDragCancel = { activeCornerIndex = -1 },
          )
        },
    ) {
      // 1. Draw linear DNG preview bitmap inside exact aspect-fit rect
      drawImage(
        image = imageBitmap,
        dstOffset = IntOffset(imgRect.left.roundToInt(), imgRect.top.roundToInt()),
        dstSize = IntSize(imgRect.width.roundToInt(), imgRect.height.roundToInt()),
      )

      // 2. Darken exterior outside the ColorChecker quad using EvenOdd cutout path
      val tl = toScreen(corners.topLeft)
      val tr = toScreen(corners.topRight)
      val br = toScreen(corners.bottomRight)
      val bl = toScreen(corners.bottomLeft)

      val cutoutPath = Path().apply {
        fillType = PathFillType.EvenOdd
        moveTo(imgRect.left, imgRect.top)
        lineTo(imgRect.left + imgRect.width, imgRect.top)
        lineTo(imgRect.left + imgRect.width, imgRect.top + imgRect.height)
        lineTo(imgRect.left, imgRect.top + imgRect.height)
        close()

        moveTo(tl.x, tl.y)
        lineTo(tr.x, tr.y)
        lineTo(br.x, br.y)
        lineTo(bl.x, bl.y)
        close()
      }
      drawPath(cutoutPath, color = scrimColor)

      // 3. Draw 24 outer patch cells and inner center-50% sampling quads
      val dashedStroke = Stroke(
        width = 1.25.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())),
      )
      val cellStroke = Stroke(width = 0.9.dp.toPx())

      for (patch in patchGeometries) {
        val outerPath = Path().apply {
          patch.outerQuad.forEachIndexed { idx, pt ->
            val sp = toScreen(pt)
            if (idx == 0) moveTo(sp.x, sp.y) else lineTo(sp.x, sp.y)
          }
          close()
        }
        drawPath(outerPath, color = Color.White.copy(alpha = 0.35f), style = cellStroke)

        val innerPath = Path().apply {
          patch.innerQuad.forEachIndexed { idx, pt ->
            val sp = toScreen(pt)
            if (idx == 0) moveTo(sp.x, sp.y) else lineTo(sp.x, sp.y)
          }
          close()
        }
        drawPath(innerPath, color = cyan.copy(alpha = 0.9f), style = dashedStroke)

        // Label key orientation anchors (#1, #6, #19, #24) cleanly plus subtle numbers
        val cx = patch.innerQuad.map { toScreen(it).x }.average().toFloat()
        val cy = patch.innerQuad.map { toScreen(it).y }.average().toFloat()
        val showIndex = patch.index + 1
        drawIntoCanvas { canvas ->
          canvas.nativeCanvas.drawText(
            "$showIndex",
            cx,
            cy + 3.5.dp.toPx(),
            labelPaint,
          )
        }
      }

      // 4. Outer perspective quad frame
      val framePath = Path().apply {
        moveTo(tl.x, tl.y)
        lineTo(tr.x, tr.y)
        lineTo(br.x, br.y)
        lineTo(bl.x, bl.y)
        close()
      }
      drawPath(
        framePath,
        color = amber,
        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
      )

      // 5. Four draggable corner pin handles with clear labels (TL/TR/BR/BL)
      val tags = listOf("1", "6", "24", "19")
      val screenCorners = listOf(tl, tr, br, bl)
      val pinRadius = 15.dp.toPx()
      val activeHalo = 28.dp.toPx()

      screenCorners.forEachIndexed { idx, pos ->
        val isActive = idx == activeCornerIndex
        if (isActive) {
          drawCircle(color = amber.copy(alpha = 0.28f), radius = activeHalo, center = pos)
        }
        drawCircle(color = handleBg, radius = pinRadius, center = pos)
        drawCircle(
          color = if (isActive) cyan else amber,
          radius = pinRadius,
          center = pos,
          style = Stroke(width = if (isActive) 3.dp.toPx() else 2.2.dp.toPx()),
        )
        // Crosshair ticks
        val tick = 5.dp.toPx()
        drawLine(
          color = if (isActive) cyan else amber,
          start = Offset(pos.x - pinRadius - tick, pos.y),
          end = Offset(pos.x - pinRadius + 2.dp.toPx(), pos.y),
          strokeWidth = 1.5.dp.toPx(),
        )
        drawLine(
          color = if (isActive) cyan else amber,
          start = Offset(pos.x + pinRadius - 2.dp.toPx(), pos.y),
          end = Offset(pos.x + pinRadius + tick, pos.y),
          strokeWidth = 1.5.dp.toPx(),
        )
        drawLine(
          color = if (isActive) cyan else amber,
          start = Offset(pos.x, pos.y - pinRadius - tick),
          end = Offset(pos.x, pos.y - pinRadius + 2.dp.toPx()),
          strokeWidth = 1.5.dp.toPx(),
        )
        drawLine(
          color = if (isActive) cyan else amber,
          start = Offset(pos.x, pos.y + pinRadius - 2.dp.toPx()),
          end = Offset(pos.x, pos.y + pinRadius + tick),
          strokeWidth = 1.5.dp.toPx(),
        )

        drawIntoCanvas { canvas ->
          canvas.nativeCanvas.drawText(
            tags[idx],
            pos.x,
            pos.y + 3.5.dp.toPx(),
            pinLabelPaint,
          )
        }
      }

      // 6. Subtle image border frame
      drawRect(
        color = Color.White.copy(alpha = 0.14f),
        topLeft = Offset(imgRect.left, imgRect.top),
        size = Size(imgRect.width, imgRect.height),
        style = Stroke(width = 1.dp.toPx()),
      )
    }
  }
}

private data class ImageFitRect(
  val left: Float,
  val top: Float,
  val width: Float,
  val height: Float,
)
