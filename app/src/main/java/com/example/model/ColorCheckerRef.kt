package com.example.model

import kotlin.math.pow

/**
 * CIE XYZ tristimulus value (typically D50 normalized with Yn = 1.0).
 */
data class CieXyz(
  val x: Double,
  val y: Double,
  val z: Double,
)

/**
 * CIE L*a*b* color coordinate (D50, 2-degree observer).
 */
data class CieLab(
  val l: Double,
  val a: Double,
  val b: Double,
)

/**
 * Authoritative X-Rite / Calibrite ColorChecker Classic 24-patch reference data
 * under D50 illuminant, 2-degree standard observer.
 */
data class ReferencePatch(
  val index: Int,
  val row: Int,
  val col: Int,
  val name: String,
  val labD50: CieLab,
  val xyzD50: CieXyz,
  val isNeutral: Boolean,
)

object ColorCheckerRef {

  /** Standard CIE D50 white point (2-degree observer, Y = 1.0). */
  val D50_WHITE = CieXyz(0.96422, 1.00000, 0.82521)

  /** Standard CIE D65 white point (2-degree observer, Y = 1.0). */
  val D65_WHITE = CieXyz(0.95047, 1.00000, 1.08883)

  /** Standard Illuminant A white point (2856K tungsten, 2-degree observer, Y = 1.0). */
  val ILLUM_A_WHITE = CieXyz(1.09850, 1.00000, 0.35585)

  private data class RawRefEntry(
    val name: String,
    val l: Double,
    val a: Double,
    val b: Double,
    val isNeutral: Boolean = false,
  )

  private val rawEntries = listOf(
    // Row 0
    RawRefEntry("Dark Skin", 37.54, 14.37, 14.92),
    RawRefEntry("Light Skin", 64.66, 19.27, 17.50),
    RawRefEntry("Blue Sky", 49.32, -3.82, -22.54),
    RawRefEntry("Foliage", 43.46, -12.74, 22.72),
    RawRefEntry("Blue Flower", 54.94, 9.61, -24.79),
    RawRefEntry("Bluish Green", 70.48, -32.26, -0.37),
    // Row 1
    RawRefEntry("Orange", 62.73, 35.83, 56.50),
    RawRefEntry("Purplish Blue", 39.43, 10.75, -45.17),
    RawRefEntry("Moderate Red", 50.57, 48.64, 16.67),
    RawRefEntry("Purple", 30.10, 22.54, -20.87),
    RawRefEntry("Yellow Green", 71.77, -24.13, 58.19),
    RawRefEntry("Orange Yellow", 71.51, 18.24, 67.37),
    // Row 2
    RawRefEntry("Blue", 28.37, 15.42, -49.80),
    RawRefEntry("Green", 54.38, -39.72, 32.27),
    RawRefEntry("Red", 42.43, 51.05, 28.62),
    RawRefEntry("Yellow", 81.80, 2.67, 80.41),
    RawRefEntry("Magenta", 50.63, 51.28, -14.12),
    RawRefEntry("Cyan", 49.57, -29.71, -28.32),
    // Row 3 (neutral gray ramp)
    RawRefEntry("White 9.5", 95.19, -1.03, 2.93, isNeutral = true),
    RawRefEntry("Neutral 8", 81.29, -0.57, 0.44, isNeutral = true),
    RawRefEntry("Neutral 6.5", 66.89, -0.75, -0.06, isNeutral = true),
    RawRefEntry("Neutral 5", 50.76, -0.13, 0.14, isNeutral = true),
    RawRefEntry("Neutral 3.5", 35.63, -0.46, -0.48, isNeutral = true),
    RawRefEntry("Black 2", 20.64, 0.07, -0.46, isNeutral = true),
  )

  val PATCHES: List<ReferencePatch> = rawEntries.mapIndexed { idx, entry ->
    val lab = CieLab(entry.l, entry.a, entry.b)
    ReferencePatch(
      index = idx,
      row = idx / 6,
      col = idx % 6,
      name = entry.name,
      labD50 = lab,
      xyzD50 = labToXyz(lab, D50_WHITE),
      isNeutral = entry.isNeutral,
    )
  }

  /**
   * Standard CIE L*a*b* -> CIE XYZ conversion using exact rational constants (216/24389, 24389/27).
   */
  fun labToXyz(lab: CieLab, white: CieXyz = D50_WHITE): CieXyz {
    val epsilon = 216.0 / 24389.0
    val kappa = 24389.0 / 27.0

    val fy = (lab.l + 16.0) / 116.0
    val fx = fy + lab.a / 500.0
    val fz = fy - lab.b / 200.0

    val xr = fx * fx * fx
    val zr = fz * fz * fz
    val xNorm = if (xr > epsilon) xr else (116.0 * fx - 16.0) / kappa
    val yNorm = if (lab.l > kappa * epsilon) ((lab.l + 16.0) / 116.0).pow(3.0) else lab.l / kappa
    val zNorm = if (zr > epsilon) zr else (116.0 * fz - 16.0) / kappa

    return CieXyz(
      x = xNorm * white.x,
      y = yNorm * white.y,
      z = zNorm * white.z,
    )
  }

  /**
   * Standard CIE XYZ -> CIE L*a*b* conversion.
   */
  fun xyzToLab(xyz: CieXyz, white: CieXyz = D50_WHITE): CieLab {
    val epsilon = 216.0 / 24389.0
    val kappa = 24389.0 / 27.0

    fun f(t: Double): Double = if (t > epsilon) t.pow(1.0 / 3.0) else (kappa * t + 16.0) / 116.0

    val fx = f(xyz.x / white.x)
    val fy = f(xyz.y / white.y)
    val fz = f(xyz.z / white.z)

    return CieLab(
      l = 116.0 * fy - 16.0,
      a = 500.0 * (fx - fy),
      b = 200.0 * (fy - fz),
    )
  }

  fun whitePointForIlluminant(dngIlluminantTag: Int): CieXyz = when (dngIlluminantTag) {
    DngMetadata.ILLUMINANT_D50 -> D50_WHITE
    DngMetadata.ILLUMINANT_STD_A -> ILLUM_A_WHITE
    else -> D65_WHITE
  }

  fun illuminantLabel(dngIlluminantTag: Int): String = when (dngIlluminantTag) {
    DngMetadata.ILLUMINANT_D50 -> "D50 (5000K)"
    DngMetadata.ILLUMINANT_D65 -> "D65 (6504K)"
    DngMetadata.ILLUMINANT_STD_A -> "Std A (2856K)"
    else -> "EXIF #$dngIlluminantTag"
  }
}
