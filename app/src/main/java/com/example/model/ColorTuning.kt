package com.example.model

/**
 * Controls whether the DCP HueSatMap purely targets accurate ColorChecker recovery (AUTO)
 * or layers user-defined selective color adjustments on top (MANUAL).
 */
enum class ColorTuningMode {
  AUTO,
  MANUAL,
}

/**
 * Selective hue bands aligned to linear ProPhoto RGB (ROMM RGB, D50) hue angles
 * matching typical ColorChecker Classic patch clusters.
 */
enum class HueBand(
  val label: String,
  val centerHueDeg: Double,
  val swatchArgb: Long,
) {
  RED("Red", 12.0, 0xFFD94A43),
  ORANGE("Orange", 40.0, 0xFFE68A39),
  YELLOW("Yellow", 66.0, 0xFFE5C83B),
  GREEN("Green", 122.0, 0xFF47B35E),
  CYAN("Cyan", 188.0, 0xFF39B5CC),
  BLUE("Blue", 240.0, 0xFF4A7FE0),
  PURPLE("Purple", 285.0, 0xFF8B63CF),
  MAGENTA("Magenta", 330.0, 0xFFC953A8),
}

/**
 * Per-hue manual tuning written directly into DCP ProfileHueSatMapData1 (Tag 50938).
 *
 * @param saturation 0.0 = completely neutral/desaturated, 1.0 = calibrated/auto, 2.0 = strong pop.
 * @param hueShiftDeg additive hue rotation in degrees (-30..+30).
 * @param luminance multiplicative value scale (0.70..1.30).
 */
data class HueBandAdjustment(
  val saturation: Float = 1.0f,
  val hueShiftDeg: Float = 0.0f,
  val luminance: Float = 1.0f,
) {
  val isIdentity: Boolean
    get() = kotlin.math.abs(saturation - 1.0f) < 0.005f &&
      kotlin.math.abs(hueShiftDeg) < 0.05f &&
      kotlin.math.abs(luminance - 1.0f) < 0.005f

  companion object {
    val IDENTITY = HueBandAdjustment()
    val NEUTRAL = HueBandAdjustment(saturation = 0.0f)
    val SOFT = HueBandAdjustment(saturation = 0.6f)
    val POP = HueBandAdjustment(saturation = 1.45f)
    val STRONG = HueBandAdjustment(saturation = 1.80f)
  }
}

/**
 * Complete manual look tuning layered onto the calibrated DCP HueSatMap.
 */
data class ManualColorTuning(
  val globalSaturation: Float = 1.0f,
  val bandAdjustments: Map<HueBand, HueBandAdjustment> = emptyMap(),
) {
  fun adjustmentFor(band: HueBand): HueBandAdjustment =
    bandAdjustments[band] ?: HueBandAdjustment.IDENTITY

  fun withBandAdjustment(band: HueBand, adjustment: HueBandAdjustment): ManualColorTuning {
    val clamped = HueBandAdjustment(
      saturation = adjustment.saturation.coerceIn(0.0f, 2.0f),
      hueShiftDeg = adjustment.hueShiftDeg.coerceIn(-30.0f, 30.0f),
      luminance = adjustment.luminance.coerceIn(0.70f, 1.30f),
    )
    val nextMap = bandAdjustments.toMutableMap()
    if (clamped.isIdentity) {
      nextMap.remove(band)
    } else {
      nextMap[band] = clamped
    }
    return copy(bandAdjustments = nextMap)
  }

  val hasAdjustments: Boolean
    get() = kotlin.math.abs(globalSaturation - 1.0f) >= 0.005f ||
      bandAdjustments.values.any { !it.isIdentity }

  val modifiedBandCount: Int
    get() = bandAdjustments.values.count { !it.isIdentity }
}
