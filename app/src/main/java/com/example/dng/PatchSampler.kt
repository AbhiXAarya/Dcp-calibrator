package com.example.dng

import com.example.model.DngImageData
import com.example.model.LinearRgb
import com.example.model.PatchGeometry
import com.example.model.PointF2D
import com.example.model.QuadCorners
import com.example.model.SampledPatch
import org.apache.commons.math3.linear.Array2DRowRealMatrix
import org.apache.commons.math3.linear.ArrayRealVector
import org.apache.commons.math3.linear.LUDecomposition
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Projects a 4x6 ColorChecker Classic grid via exact 8-DOF planar homography
 * and extracts the median linear RGB from the center 50% of each patch.
 */
object PatchSampler {

  const val ROWS = 4
  const val COLS = 6
  const val PATCH_COUNT = ROWS * COLS

  /**
   * Inset fraction on each side of a patch cell so the sampled region covers the center 50%
   * of patch width and height ([0.25, 0.75] x [0.25, 0.75]), avoiding dividers and edge glare.
   */
  const val CENTER_INSET = 0.25

  val PATCH_NAMES: List<String> = listOf(
    "Dark Skin", "Light Skin", "Blue Sky", "Foliage", "Blue Flower", "Bluish Green",
    "Orange", "Purplish Blue", "Moderate Red", "Purple", "Yellow Green", "Orange Yellow",
    "Blue", "Green", "Red", "Yellow", "Magenta", "Cyan",
    "White 9.5", "Neutral 8", "Neutral 6.5", "Neutral 5", "Neutral 3.5", "Black 2",
  )

  /**
   * Computes projected outer and inner (center 50%) quads for all 24 patches
   * in normalized [0, 1] image coordinates for UI overlay rendering.
   */
  fun computePatchGeometries(corners: QuadCorners): List<PatchGeometry> {
    val h = solveHomographyFromUnitSquare(corners)
    val result = ArrayList<PatchGeometry>(PATCH_COUNT)

    for (r in 0 until ROWS) {
      for (c in 0 until COLS) {
        val index = r * COLS + c
        val u0 = c.toDouble() / COLS
        val u1 = (c + 1).toDouble() / COLS
        val v0 = r.toDouble() / ROWS
        val v1 = (r + 1).toDouble() / ROWS

        val du = (u1 - u0) * CENTER_INSET
        val dv = (v1 - v0) * CENTER_INSET

        val outerQuad = listOf(
          h.project(u0, v0),
          h.project(u1, v0),
          h.project(u1, v1),
          h.project(u0, v1),
        )
        val innerQuad = listOf(
          h.project(u0 + du, v0 + dv),
          h.project(u1 - du, v0 + dv),
          h.project(u1 - du, v1 - dv),
          h.project(u0 + du, v1 - dv),
        )

        result.add(
          PatchGeometry(
            index = index,
            row = r,
            col = c,
            name = PATCH_NAMES[index],
            outerQuad = outerQuad,
            innerQuad = innerQuad,
          )
        )
      }
    }
    return result
  }

  /**
   * Samples median linear camera RGB values from the center 50% of all 24 ColorChecker patches.
   */
  fun samplePatches(
    image: DngImageData,
    corners: QuadCorners,
    gridSamplesPerAxis: Int = 16,
  ): List<SampledPatch> = samplePatches(
    width = image.bufferWidth,
    height = image.bufferHeight,
    linearRgb = image.linearRgb,
    corners = corners,
    gridSamplesPerAxis = gridSamplesPerAxis,
  )

  /**
   * Pure buffer overload for direct unit testing without Android Bitmap allocation.
   */
  fun samplePatches(
    width: Int,
    height: Int,
    linearRgb: FloatArray,
    corners: QuadCorners,
    gridSamplesPerAxis: Int = 16,
  ): List<SampledPatch> {
    val h = solveHomographyFromUnitSquare(corners)
    val sampled = ArrayList<SampledPatch>(PATCH_COUNT)
    val n = gridSamplesPerAxis.coerceIn(4, 64)

    for (r in 0 until ROWS) {
      for (c in 0 until COLS) {
        val index = r * COLS + c
        val u0 = c.toDouble() / COLS
        val u1 = (c + 1).toDouble() / COLS
        val v0 = r.toDouble() / ROWS
        val v1 = (r + 1).toDouble() / ROWS

        val iu0 = u0 + (u1 - u0) * CENTER_INSET
        val iu1 = u1 - (u1 - u0) * CENTER_INSET
        val iv0 = v0 + (v1 - v0) * CENTER_INSET
        val iv1 = v1 - (v1 - v0) * CENTER_INSET

        // Sample dense homography-projected points across the inner 50% box
        val rVals = ArrayList<Double>(n * n)
        val gVals = ArrayList<Double>(n * n)
        val bVals = ArrayList<Double>(n * n)
        val visited = HashSet<Int>()
        var clippedCount = 0

        for (sy in 0 until n) {
          val v = iv0 + (iv1 - iv0) * ((sy + 0.5) / n)
          for (sx in 0 until n) {
            val u = iu0 + (iu1 - iu0) * ((sx + 0.5) / n)
            val pt = h.project(u, v)
            val px = (pt.x * width).toInt().coerceIn(0, width - 1)
            val py = (pt.y * height).toInt().coerceIn(0, height - 1)
            val key = py * width + px
            // Avoid double-weighting pixels when the chart occupies a tiny area
            if (visited.size < n * n && !visited.add(key)) continue

            val off = key * 3
            val rv = linearRgb[off].toDouble()
            val gv = linearRgb[off + 1].toDouble()
            val bv = linearRgb[off + 2].toDouble()
            rVals.add(rv)
            gVals.add(gv)
            bVals.add(bv)
            if (rv >= 0.995 || gv >= 0.995 || bv >= 0.995) {
              clippedCount++
            }
          }
        }

        // Fallback if very small chart caused deduplication to skip all pixels
        if (rVals.isEmpty()) {
          val pt = h.project((iu0 + iu1) * 0.5, (iv0 + iv1) * 0.5)
          val px = (pt.x * width).toInt().coerceIn(0, width - 1)
          val py = (pt.y * height).toInt().coerceIn(0, height - 1)
          val off = (py * width + px) * 3
          rVals.add(linearRgb[off].toDouble())
          gVals.add(linearRgb[off + 1].toDouble())
          bVals.add(linearRgb[off + 2].toDouble())
        }

        val medR = median(rVals)
        val medG = median(gVals)
        val medB = median(bVals)
        val stdR = stdDev(rVals, medR)
        val stdG = stdDev(gVals, medG)
        val stdB = stdDev(bVals, medB)

        val isClipped = clippedCount > (rVals.size * 0.1)

        sampled.add(
          SampledPatch(
            index = index,
            row = r,
            col = c,
            name = PATCH_NAMES[index],
            linearRgb = LinearRgb(medR, medG, medB),
            stdDev = LinearRgb(stdR, stdG, stdB),
            sampleCount = rVals.size,
            isClipped = isClipped,
          )
        )
      }
    }

    return sampled
  }

  /**
   * Solves the 3x3 planar homography mapping the unit square
   * (0,0)->TL, (1,0)->TR, (1,1)->BR, (0,1)->BL to normalized image coordinates.
   * Falls back to bilinear interpolation if the quad is nearly degenerate.
   */
  fun solveHomographyFromUnitSquare(corners: QuadCorners): PlanarTransform {
    val src = arrayOf(
      doubleArrayOf(0.0, 0.0),
      doubleArrayOf(1.0, 0.0),
      doubleArrayOf(1.0, 1.0),
      doubleArrayOf(0.0, 1.0),
    )
    val dst = arrayOf(
      doubleArrayOf(corners.topLeft.x.toDouble(), corners.topLeft.y.toDouble()),
      doubleArrayOf(corners.topRight.x.toDouble(), corners.topRight.y.toDouble()),
      doubleArrayOf(corners.bottomRight.x.toDouble(), corners.bottomRight.y.toDouble()),
      doubleArrayOf(corners.bottomLeft.x.toDouble(), corners.bottomLeft.y.toDouble()),
    )

    val aData = Array(8) { DoubleArray(8) }
    val bData = DoubleArray(8)
    for (i in 0 until 4) {
      val u = src[i][0]
      val v = src[i][1]
      val x = dst[i][0]
      val y = dst[i][1]

      val r0 = i * 2
      aData[r0][0] = u; aData[r0][1] = v; aData[r0][2] = 1.0
      aData[r0][6] = -u * x; aData[r0][7] = -v * x
      bData[r0] = x

      val r1 = i * 2 + 1
      aData[r1][3] = u; aData[r1][4] = v; aData[r1][5] = 1.0
      aData[r1][6] = -u * y; aData[r1][7] = -v * y
      bData[r1] = y
    }

    return runCatching {
      val solver = LUDecomposition(Array2DRowRealMatrix(aData)).solver
      if (!solver.isNonSingular) throw IllegalStateException("Singular quad.")
      val h = solver.solve(ArrayRealVector(bData)).toArray()
      HomographyTransform(h)
    }.getOrElse {
      BilinearTransform(corners)
    }
  }

  private fun median(values: MutableList<Double>): Double {
    if (values.isEmpty()) return 0.0
    values.sort()
    val mid = values.size / 2
    return if (values.size % 2 == 0) {
      (values[mid - 1] + values[mid]) * 0.5
    } else {
      values[mid]
    }
  }

  private fun stdDev(values: List<Double>, center: Double): Double {
    if (values.size < 2) return 0.0
    var sumSq = 0.0
    for (v in values) {
      val d = v - center
      sumSq += d * d
    }
    return sqrt(sumSq / values.size)
  }

  interface PlanarTransform {
    fun project(u: Double, v: Double): PointF2D
  }

  private class HomographyTransform(private val h: DoubleArray) : PlanarTransform {
    override fun project(u: Double, v: Double): PointF2D {
      val denom = h[6] * u + h[7] * v + 1.0
      val safeDenom = if (kotlin.math.abs(denom) < 1e-9) 1e-9 else denom
      val x = (h[0] * u + h[1] * v + h[2]) / safeDenom
      val y = (h[3] * u + h[4] * v + h[5]) / safeDenom
      return PointF2D(x.toFloat(), y.toFloat())
    }
  }

  private class BilinearTransform(private val c: QuadCorners) : PlanarTransform {
    override fun project(u: Double, v: Double): PointF2D {
      val topX = c.topLeft.x + (c.topRight.x - c.topLeft.x) * u
      val topY = c.topLeft.y + (c.topRight.y - c.topLeft.y) * u
      val botX = c.bottomLeft.x + (c.bottomRight.x - c.bottomLeft.x) * u
      val botY = c.bottomLeft.y + (c.bottomRight.y - c.bottomLeft.y) * u
      val x = topX + (botX - topX) * v
      val y = topY + (botY - topY) * v
      return PointF2D(x.toFloat(), y.toFloat())
    }
  }

  /**
   * Computes a quick normalized axis-aligned bounding hint for UI validation.
   */
  fun estimatePatchPixelSpan(corners: QuadCorners, imageWidth: Int, imageHeight: Int): Pair<Int, Int> {
    val xs = corners.asList().map { it.x }
    val ys = corners.asList().map { it.y }
    val spanX = ((xs.maxOrNull() ?: 1f) - (xs.minOrNull() ?: 0f)).coerceAtLeast(0f)
    val spanY = ((ys.maxOrNull() ?: 1f) - (ys.minOrNull() ?: 0f)).coerceAtLeast(0f)
    val patchW = max(1, ceil((spanX * imageWidth) / COLS).toInt())
    val patchH = max(1, ceil((spanY * imageHeight) / ROWS).toInt())
    return patchW to min(imageHeight, patchH)
  }
}
