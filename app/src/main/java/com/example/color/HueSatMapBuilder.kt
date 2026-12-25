package com.example.color

import com.example.model.CieXyz
import com.example.model.ColorCheckerRef
import com.example.model.HueBand
import com.example.model.HueBandAdjustment
import com.example.model.HueSatMap
import com.example.model.ManualColorTuning
import com.example.model.SampledPatch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Generates an Adobe DNG-compliant 2.5D HueSatMap (ProfileHueSatMapDims / ProfileHueSatMapData1)
 * operating in linear ProPhoto RGB (ROMM RGB, D50), correcting non-linear hue and saturation
 * residuals remaining after the 3x3 ForwardMatrix1 and optionally layering manual selective
 * color pop / neutralize adjustments.
 */
object HueSatMapBuilder {

  const val DEFAULT_HUE_DIVS = 36
  const val DEFAULT_SAT_DIVS = 12
  const val DEFAULT_VAL_DIVS = 1

  /** CIE XYZ (D50) -> linear ProPhoto RGB (ROMM RGB, D50), row-major 3x3. */
  private val XYZ_D50_TO_PROPHOTO = doubleArrayOf(
    1.3459433, -0.2556075, -0.0511118,
    -0.5445989, 1.5081673, 0.0205351,
    0.0000000, 0.0000000, 1.2118128,
  )

  /** linear ProPhoto RGB (D50) -> CIE XYZ (D50), row-major 3x3. */
  private val PROPHOTO_TO_XYZ_D50 = doubleArrayOf(
    0.7976749, 0.1351917, 0.0313534,
    0.2880402, 0.7118741, 0.0000857,
    0.0000000, 0.0000000, 0.8252100,
  )

  private data class Hsv(val h: Double, val s: Double, val v: Double)

  private data class ResidualSample(
    val h: Double,
    val s: Double,
    val dHue: Double,
    val satScale: Double,
    val valScale: Double,
  )

  /**
   * Builds the calibrated Auto HueSatMap from ColorChecker patch residuals.
   */
  fun build(
    patches: List<SampledPatch>,
    activeIndices: List<Int>,
    forwardMatrix1: DoubleArray,
    wbScale: DoubleArray,
    exposureScale: Double,
    includeAutoCalibration: Boolean = true,
    manualTuning: ManualColorTuning? = null,
    hueDivs: Int = DEFAULT_HUE_DIVS,
    satDivs: Int = DEFAULT_SAT_DIVS,
    valDivs: Int = DEFAULT_VAL_DIVS,
  ): HueSatMap {
    val refs = ColorCheckerRef.PATCHES

    // Collect chromatic (non-neutral) patch residuals in ProPhoto HSV when Auto calibration is enabled
    val samples = ArrayList<ResidualSample>(18)
    if (includeAutoCalibration) {
      for (idx in activeIndices) {
        val ref = refs[idx]
        if (ref.isNeutral) continue

        val p = patches[idx].linearRgb
        val predXyz = ColorMathEngine.applyMatrix3x3(
          forwardMatrix1,
          p.r * wbScale[0] * exposureScale,
          p.g * wbScale[1] * exposureScale,
          p.b * wbScale[2] * exposureScale,
        )

        val predHsv = xyzToProPhotoHsv(predXyz)
        val refHsv = xyzToProPhotoHsv(ref.xyzD50)
        if (predHsv.s < 0.04 || refHsv.s < 0.04 || predHsv.v < 0.01) continue

        val dHue = wrapHueDelta(refHsv.h - predHsv.h).coerceIn(-25.0, 25.0)
        val satScale = (refHsv.s / predHsv.s).coerceIn(0.65, 1.35)
        val valScale = (refHsv.v / predHsv.v).coerceIn(0.80, 1.25)

        samples.add(ResidualSample(predHsv.h, predHsv.s, dHue, satScale, valScale))
      }
    }

    val activeManual = manualTuning?.takeIf { it.hasAdjustments }

    // DNG spec order (outer -> inner): val, hue, sat; 3 floats per entry: (hueShift, satScale, valScale)
    val data = FloatArray(valDivs * hueDivs * satDivs * 3)
    val sigmaHue = 32.0
    val sigmaSat = 0.28
    val priorWeight = 0.12 // Keeps table smooth & safe when extrapolating away from chart patches

    var ptr = 0
    for (vi in 0 until valDivs) {
      for (hi in 0 until hueDivs) {
        val hue = (hi.toDouble() / hueDivs) * 360.0
        val manualKnot = if (activeManual != null) {
          interpolateManualTuning(hue, activeManual)
        } else {
          HueBandAdjustment.IDENTITY
        }
        val globalSat = activeManual?.globalSaturation?.toDouble() ?: 1.0

        for (si in 0 until satDivs) {
          val sat = if (satDivs > 1) si.toDouble() / (satDivs - 1) else 0.0

          // Per Adobe DNG spec, sat == 0 must stay strictly neutral
          if (sat == 0.0) {
            data[ptr++] = 0f
            data[ptr++] = 1f
            data[ptr++] = 1f
            continue
          }

          // 1. Auto residual calibration component
          var autoDHue = 0.0
          var autoSat = 1.0
          var autoVal = 1.0
          if (samples.isNotEmpty()) {
            var wSum = priorWeight
            var dHueSum = 0.0
            var satScaleSum = priorWeight * 1.0
            var valScaleSum = priorWeight * 1.0

            for (sample in samples) {
              val dh = wrapHueDelta(hue - sample.h) / sigmaHue
              val ds = (sat - sample.s) / sigmaSat
              val w = exp(-0.5 * (dh * dh + ds * ds))
              wSum += w
              dHueSum += w * sample.dHue
              satScaleSum += w * sample.satScale
              valScaleSum += w * sample.valScale
            }

            // Smoothly attenuate auto correction very close to the neutral axis
            val neutralFade = (sat / 0.15).coerceIn(0.0, 1.0)
            autoDHue = (dHueSum / wSum) * neutralFade
            autoSat = 1.0 + ((satScaleSum / wSum) - 1.0) * neutralFade
            autoVal = 1.0 + ((valScaleSum / wSum) - 1.0) * neutralFade
          }

          // 2. Manual selective hue & global saturation look layered smoothly on top
          val finalDHue: Double
          val finalSat: Double
          val finalVal: Double
          if (activeManual != null) {
            // Gentle ramp right next to sat=0 avoids harsh neutral-gray clipping boundaries
            val manualFade = (sat / 0.08).coerceIn(0.0, 1.0)
            val targetManualSat = (manualKnot.saturation * globalSat).coerceIn(0.0, 2.5)
            finalDHue = (autoDHue + manualKnot.hueShiftDeg * manualFade).coerceIn(-60.0, 60.0)
            finalSat = (autoSat * (1.0 + (targetManualSat - 1.0) * manualFade)).coerceIn(0.0, 3.0)
            finalVal = (autoVal * (1.0 + (manualKnot.luminance - 1.0) * manualFade)).coerceIn(0.5, 1.8)
          } else {
            finalDHue = autoDHue
            finalSat = autoSat
            finalVal = autoVal
          }

          data[ptr++] = finalDHue.toFloat()
          data[ptr++] = finalSat.toFloat()
          data[ptr++] = finalVal.toFloat()
        }
      }
    }

    return HueSatMap(hueDivs, satDivs, valDivs, data)
  }

  /**
   * Periodic smoothstep interpolation across the ordered 8 HueBand knots around 0..360°.
   * Guarantees exact values at every hue center, zero overshoot when adjacent hues match,
   * and strict identity when all knots are untouched.
   */
  private fun interpolateManualTuning(hueDeg: Double, tuning: ManualColorTuning): HueBandAdjustment {
    val bands = HueBand.entries
    val h = ((hueDeg % 360.0) + 360.0) % 360.0

    var leftBand = bands.last()
    var rightBand = bands.first()
    for (i in bands.indices) {
      val curr = bands[i]
      val next = bands[(i + 1) % bands.size]
      val start = curr.centerHueDeg
      val end = if (i == bands.lastIndex) next.centerHueDeg + 360.0 else next.centerHueDeg
      val testH = if (i == bands.lastIndex && h < start) h + 360.0 else h
      if (testH in start..end) {
        leftBand = curr
        rightBand = next
        val span = (end - start).coerceAtLeast(1e-6)
        val tLin = ((testH - start) / span).coerceIn(0.0, 1.0)
        // Cubic smoothstep for natural photographic hue transitions
        val t = (tLin * tLin * (3.0 - 2.0 * tLin)).toFloat()

        val lAdj = tuning.adjustmentFor(leftBand)
        val rAdj = tuning.adjustmentFor(rightBand)
        return HueBandAdjustment(
          saturation = lAdj.saturation + (rAdj.saturation - lAdj.saturation) * t,
          hueShiftDeg = lAdj.hueShiftDeg + (rAdj.hueShiftDeg - lAdj.hueShiftDeg) * t,
          luminance = lAdj.luminance + (rAdj.luminance - lAdj.luminance) * t,
        )
      }
    }
    return tuning.adjustmentFor(leftBand)
  }

  /**
   * Trilinearly/bilinearly applies [map] to an XYZ (D50) triplet in linear ProPhoto RGB
   * so the UI preview and ΔE2000 readout match what Lightroom/ACR will produce.
   */
  fun applyHueSatMapToXyz(xyz: CieXyz, map: HueSatMap): CieXyz {
    val hsv = xyzToProPhotoHsv(xyz)
    if (hsv.s <= 1e-5 || hsv.v <= 1e-6) return xyz

    val hScaled = (hsv.h / 360.0) * map.hueDivs
    val h0 = Math.floorMod(hScaled.toInt(), map.hueDivs)
    val h1 = (h0 + 1) % map.hueDivs
    val hf = hScaled - kotlin.math.floor(hScaled)

    val sScaled = hsv.s.coerceIn(0.0, 1.0) * (map.satDivs - 1).coerceAtLeast(1)
    val s0 = sScaled.toInt().coerceIn(0, map.satDivs - 1)
    val s1 = (s0 + 1).coerceAtMost(map.satDivs - 1)
    val sf = sScaled - s0

    val vi = 0

    fun fetch(hi: Int, si: Int, comp: Int): Double {
      val idx = ((vi * map.hueDivs + hi) * map.satDivs + si) * 3 + comp
      return map.data[idx].toDouble()
    }

    fun bilerp(comp: Int): Double {
      val c00 = fetch(h0, s0, comp)
      val c10 = fetch(h1, s0, comp)
      val c01 = fetch(h0, s1, comp)
      val c11 = fetch(h1, s1, comp)
      val c0 = c00 + (c10 - c00) * hf
      val c1 = c01 + (c11 - c01) * hf
      return c0 + (c1 - c0) * sf
    }

    val dHue = bilerp(0)
    val satScale = bilerp(1)
    val valScale = bilerp(2)

    val newH = ((hsv.h + dHue) % 360.0 + 360.0) % 360.0
    val newS = (hsv.s * satScale).coerceIn(0.0, 1.0)
    val newV = (hsv.v * valScale).coerceAtLeast(0.0)
    return proPhotoHsvToXyz(Hsv(newH, newS, newV))
  }

  private fun xyzToProPhotoHsv(xyz: CieXyz): Hsv {
    val r = max(0.0, XYZ_D50_TO_PROPHOTO[0] * xyz.x + XYZ_D50_TO_PROPHOTO[1] * xyz.y + XYZ_D50_TO_PROPHOTO[2] * xyz.z)
    val g = max(0.0, XYZ_D50_TO_PROPHOTO[3] * xyz.x + XYZ_D50_TO_PROPHOTO[4] * xyz.y + XYZ_D50_TO_PROPHOTO[5] * xyz.z)
    val b = max(0.0, XYZ_D50_TO_PROPHOTO[6] * xyz.x + XYZ_D50_TO_PROPHOTO[7] * xyz.y + XYZ_D50_TO_PROPHOTO[8] * xyz.z)

    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC

    val h = if (delta < 1e-8) {
      0.0
    } else {
      val raw = when (maxC) {
        r -> ((g - b) / delta) % 6.0
        g -> ((b - r) / delta) + 2.0
        else -> ((r - g) / delta) + 4.0
      } * 60.0
      if (raw < 0.0) raw + 360.0 else raw
    }

    val s = if (maxC < 1e-8) 0.0 else delta / maxC
    return Hsv(h, s, maxC)
  }

  private fun proPhotoHsvToXyz(hsv: Hsv): CieXyz {
    val c = hsv.v * hsv.s
    val x = c * (1.0 - abs((hsv.h / 60.0) % 2.0 - 1.0))
    val m = hsv.v - c

    val (r1, g1, b1) = when {
      hsv.h < 60.0 -> Triple(c, x, 0.0)
      hsv.h < 120.0 -> Triple(x, c, 0.0)
      hsv.h < 180.0 -> Triple(0.0, c, x)
      hsv.h < 240.0 -> Triple(0.0, x, c)
      hsv.h < 300.0 -> Triple(x, 0.0, c)
      else -> Triple(c, 0.0, x)
    }

    val r = r1 + m
    val g = g1 + m
    val b = b1 + m
    return CieXyz(
      x = PROPHOTO_TO_XYZ_D50[0] * r + PROPHOTO_TO_XYZ_D50[1] * g + PROPHOTO_TO_XYZ_D50[2] * b,
      y = PROPHOTO_TO_XYZ_D50[3] * r + PROPHOTO_TO_XYZ_D50[4] * g + PROPHOTO_TO_XYZ_D50[5] * b,
      z = PROPHOTO_TO_XYZ_D50[6] * r + PROPHOTO_TO_XYZ_D50[7] * g + PROPHOTO_TO_XYZ_D50[8] * b,
    )
  }

  private fun wrapHueDelta(delta: Double): Double {
    var d = delta % 360.0
    if (d > 180.0) d -= 360.0
    if (d < -180.0) d += 360.0
    return d
  }
}
