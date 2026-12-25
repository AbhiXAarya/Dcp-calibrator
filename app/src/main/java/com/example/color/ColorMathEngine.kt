package com.example.color

import com.example.model.CieLab
import com.example.model.CieXyz
import com.example.model.ColorCheckerRef
import com.example.model.DcpProfile
import com.example.model.HueSatMap
import com.example.model.ManualColorTuning
import com.example.model.PatchError
import com.example.model.SampledPatch
import org.apache.commons.math3.linear.Array2DRowRealMatrix
import org.apache.commons.math3.linear.LUDecomposition
import org.apache.commons.math3.linear.RealMatrix
import org.apache.commons.math3.linear.SingularValueDecomposition
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Color science engine implementing:
 *  - Camera neutral estimation from ColorChecker gray ramp
 *  - Weighted least-squares (SVD pseudoinverse) ForwardMatrix1 (white-balanced CamRGB -> XYZ D50)
 *  - Bradford chromatic adaptation (D50 <-> calibration illuminant)
 *  - ColorMatrix1 (XYZ illuminant -> un-white-balanced Camera RGB) per Adobe DNG specification
 *  - Exact CIEDE2000 (ΔE2000) diagnostic evaluation
 *  - Optional 3D/2.5D HueSatMap generation in linear ProPhoto RGB
 */
object ColorMathEngine {

  /** Standard Bradford cone response matrix M_BFD. */
  private val BRADFORD = arrayOf(
    doubleArrayOf(0.8951, 0.2664, -0.1614),
    doubleArrayOf(-0.7502, 1.7135, 0.0367),
    doubleArrayOf(0.0389, -0.0685, 1.0296),
  )

  private val BRADFORD_INV = arrayOf(
    doubleArrayOf(0.9869929, -0.1470543, 0.1599627),
    doubleArrayOf(0.4323053, 0.5183603, 0.0492912),
    doubleArrayOf(-0.0085287, 0.0400428, 0.9684867),
  )

  /** XYZ (D50) -> linear sRGB (D65-adapted via Bradford), row-major 3x3. */
  private val XYZ_D50_TO_SRGB = doubleArrayOf(
    3.1338561, -1.6168667, -0.4906146,
    -0.9787684, 1.9161415, 0.0334540,
    0.0719453, -0.2289914, 1.4052427,
  )

  /**
   * Solves a complete [DcpProfile] from 24 sampled linear ColorChecker patches.
   */
  fun computeProfile(
    patches: List<SampledPatch>,
    uniqueCameraModel: String,
    profileName: String,
    calibrationIlluminant1: Int,
    includeHueSatMap: Boolean = true,
    asShotNeutralHint: DoubleArray? = null,
    embedPolicy: Int = DcpProfile.EMBED_POLICY_ALLOW_COPYING,
    manualTuning: ManualColorTuning? = null,
  ): DcpProfile {
    require(patches.size == ColorCheckerRef.PATCHES.size) {
      "Expected 24 sampled ColorChecker patches, got ${patches.size}."
    }

    val refs = ColorCheckerRef.PATCHES
    val activeIndices = patches.indices.filter { !patches[it].isClipped && luminance(patches[it]) > 1e-4 }
    val clippedCount = patches.count { it.isClipped }
    require(activeIndices.size >= 6) {
      "Too few unclipped patches (${activeIndices.size}). Please re-expose or realign the grid."
    }

    // 1. Estimate camera white-balance neutral vector from neutral gray ramp (patches 18..23)
    val wbNeutral = estimateCameraNeutral(patches, activeIndices, asShotNeutralHint)
    val wbScale = doubleArrayOf(
      1.0 / wbNeutral[0].coerceAtLeast(1e-6),
      1.0 / wbNeutral[1].coerceAtLeast(1e-6),
      1.0 / wbNeutral[2].coerceAtLeast(1e-6),
    )

    // Normalize overall exposure factor so Neutral patches match reference Y scale cleanly
    val exposureScale = estimateExposureScale(patches, activeIndices, wbScale)

    // 2. Build weighted linear system for ForwardMatrix1:
    //    XYZ_D50 ≈ FM1 * (diag(wbScale) * exposureScale * camRGB)
    val m = activeIndices.size
    val aData = Array(m) { DoubleArray(3) }
    val bData = Array(m) { DoubleArray(3) }

    for (rowIdx in 0 until m) {
      val idx = activeIndices[rowIdx]
      val p = patches[idx]
      val ref = refs[idx]

      // Mild perceptual weighting: keep neutral ramp strong without letting Black 2 amplify noise
      val weight = when {
        ref.isNeutral && idx in 19..22 -> 1.35
        ref.isNeutral -> 0.85
        else -> 1.0
      }

      aData[rowIdx][0] = p.linearRgb.r * wbScale[0] * exposureScale * weight
      aData[rowIdx][1] = p.linearRgb.g * wbScale[1] * exposureScale * weight
      aData[rowIdx][2] = p.linearRgb.b * wbScale[2] * exposureScale * weight

      bData[rowIdx][0] = ref.xyzD50.x * weight
      bData[rowIdx][1] = ref.xyzD50.y * weight
      bData[rowIdx][2] = ref.xyzD50.z * weight
    }

    // Solve A * M_T = B using SVD pseudoinverse => M_T (3x3), then transpose to get FM1 (3x3)
    val rawFm1 = solveLeastSquares3x3(aData, bData)

    // 3. Enforce Adobe DNG spec white-point normalization on ForwardMatrix1:
    //    FM1 * [1, 1, 1]^T must map exactly to D50 white point [0.96422, 1.0, 0.82521]^T
    val d50 = ColorCheckerRef.D50_WHITE
    val d50Vec = doubleArrayOf(d50.x, d50.y, d50.z)
    val fm1 = rawFm1.copyOf()
    for (r in 0 until 3) {
      val rowSum = fm1[r * 3] + fm1[r * 3 + 1] + fm1[r * 3 + 2]
      if (abs(rowSum) > 1e-6) {
        val factor = d50Vec[r] / rowSum
        fm1[r * 3] *= factor
        fm1[r * 3 + 1] *= factor
        fm1[r * 3 + 2] *= factor
      }
    }

    // 4. Derive ColorMatrix1 (Tag 50721):
    //    Un-white-balanced CameraRGB = CM1 * XYZ_illum
    //    First compute raw CamRGB -> XYZ_D50: M_camToXyzD50 = FM1 * diag(wbScale)
    val camToXyzD50 = DoubleArray(9)
    for (r in 0 until 3) {
      for (c in 0 until 3) {
        camToXyzD50[r * 3 + c] = fm1[r * 3 + c] * wbScale[c]
      }
    }

    // Adapt D50 -> target calibration illuminant via Bradford transform
    val illumWhite = ColorCheckerRef.whitePointForIlluminant(calibrationIlluminant1)
    val bradfordAdapt = bradfordAdaptationMatrix(d50, illumWhite)
    val camToXyzIllum = multiply3x3(bradfordAdapt, camToXyzD50)

    // Invert to get XYZ_illum -> CameraRGB (Adobe DNG ColorMatrix1 convention)
    val rawCm1 = invert3x3(camToXyzIllum)
      ?: throw IllegalStateException("Color matrix is singular; please check ColorChecker grid alignment.")

    // Normalize CM1 so that (CM1 * illumWhite)[1] (green response at white) == 1.0
    val greenRef = rawCm1[3] * illumWhite.x + rawCm1[4] * illumWhite.y + rawCm1[5] * illumWhite.z
    val cmScale = if (abs(greenRef) > 1e-6) 1.0 / greenRef else 1.0
    val cm1 = DoubleArray(9) { rawCm1[it] * cmScale }

    // 5. Build smooth 2.5D HueSatMap from residual errors and/or manual selective color tuning
    val hasManualEdits = manualTuning?.hasAdjustments == true
    val hueSatMap: HueSatMap? = if (includeHueSatMap || hasManualEdits) {
      HueSatMapBuilder.build(
        patches = patches,
        activeIndices = activeIndices,
        forwardMatrix1 = fm1,
        wbScale = wbScale,
        exposureScale = exposureScale,
        includeAutoCalibration = includeHueSatMap,
        manualTuning = manualTuning,
      )
    } else {
      null
    }

    // 6. Evaluate CIEDE2000 (ΔE2000) across all 24 patches using FM1 (+ optional HueSatMap)
    val patchErrors = patches.mapIndexed { idx, patch ->
      val ref = refs[idx]
      val predXyzRaw = applyMatrix3x3(
        fm1,
        patch.linearRgb.r * wbScale[0] * exposureScale,
        patch.linearRgb.g * wbScale[1] * exposureScale,
        patch.linearRgb.b * wbScale[2] * exposureScale,
      )
      val predXyz = if (hueSatMap != null) {
        HueSatMapBuilder.applyHueSatMapToXyz(predXyzRaw, hueSatMap)
      } else {
        predXyzRaw
      }
      val predLab = ColorCheckerRef.xyzToLab(predXyz, d50)
      val dE = deltaE2000(ref.labD50, predLab)

      PatchError(
        index = idx,
        name = ref.name,
        deltaE2000 = dE,
        referenceSrgb = xyzD50ToSrgbInt(ref.xyzD50),
        predictedSrgb = xyzD50ToSrgbInt(predXyz),
        isClipped = patch.isClipped,
      )
    }

    val evalErrors = activeIndices.map { patchErrors[it] }
    val meanDeltaE = evalErrors.map { it.deltaE2000 }.average()
    val worst = evalErrors.maxByOrNull { it.deltaE2000 }

    return DcpProfile(
      profileName = profileName.ifBlank { "$uniqueCameraModel Calibrated" },
      uniqueCameraModel = uniqueCameraModel.ifBlank { "Unknown Camera" },
      calibrationIlluminant1 = calibrationIlluminant1,
      profileEmbedPolicy = embedPolicy,
      colorMatrix1 = cm1,
      forwardMatrix1 = fm1,
      whiteBalanceNeutral = wbNeutral,
      exposureScale = exposureScale,
      hueSatMap1 = hueSatMap,
      patchErrors = patchErrors,
      meanDeltaE = meanDeltaE,
      maxDeltaE = worst?.deltaE2000 ?: 0.0,
      worstPatchName = worst?.name ?: "",
      usedPatchCount = activeIndices.size,
      clippedPatchCount = clippedCount,
    )
  }

  /**
   * Computes camera neutral triplet (normalized so G = 1.0) from unclipped gray ramp patches.
   */
  private fun estimateCameraNeutral(
    patches: List<SampledPatch>,
    activeIndices: List<Int>,
    hint: DoubleArray?,
  ): DoubleArray {
    // Prefer middle grays #20 (Neutral 8), #21 (Neutral 6.5), #22 (Neutral 5), #23 (Neutral 3.5)
    val neutralIndices = listOf(19, 20, 21, 22).filter { it in activeIndices }
      .ifEmpty { listOf(18, 23).filter { it in activeIndices } }

    if (neutralIndices.isEmpty()) {
      if (hint != null && hint.size >= 3 && hint[1] > 1e-6) {
        return doubleArrayOf(hint[0] / hint[1], 1.0, hint[2] / hint[1])
      }
      return doubleArrayOf(1.0, 1.0, 1.0)
    }

    var sumR = 0.0
    var sumG = 0.0
    var sumB = 0.0
    for (idx in neutralIndices) {
      val rgb = patches[idx].linearRgb
      sumR += rgb.r
      sumG += rgb.g
      sumB += rgb.b
    }
    val gNorm = sumG.coerceAtLeast(1e-6)
    return doubleArrayOf(sumR / gNorm, 1.0, sumB / gNorm)
  }

  /**
   * Estimates exposure multiplier aligning average white-balanced luminance of neutral patches
   * to the ColorChecker reference Y values.
   */
  private fun estimateExposureScale(
    patches: List<SampledPatch>,
    activeIndices: List<Int>,
    wbScale: DoubleArray,
  ): Double {
    val neutralIndices = listOf(19, 20, 21, 22).filter { it in activeIndices }
      .ifEmpty { activeIndices }

    var num = 0.0
    var den = 0.0
    for (idx in neutralIndices) {
      val refY = ColorCheckerRef.PATCHES[idx].xyzD50.y
      val p = patches[idx].linearRgb
      val camLum = (p.r * wbScale[0] + p.g * wbScale[1] + p.b * wbScale[2]) / 3.0
      num += refY * camLum
      den += camLum * camLum
    }
    return if (den > 1e-9) (num / den).coerceIn(0.05, 50.0) else 1.0
  }

  /**
   * Solves min ||A * M^T - B||_F via SVD pseudoinverse, returning row-major 3x3 matrix M.
   */
  private fun solveLeastSquares3x3(aData: Array<DoubleArray>, bData: Array<DoubleArray>): DoubleArray {
    val a = Array2DRowRealMatrix(aData)
    val b = Array2DRowRealMatrix(bData)
    val svd = SingularValueDecomposition(a)
    val pinv = svd.solver.inverse // 3 x m pseudoinverse
    val mTranspose: RealMatrix = pinv.multiply(b) // 3 x 3
    val m = mTranspose.transpose()
    return DoubleArray(9) { i -> m.getEntry(i / 3, i % 3) }
  }

  /**
   * Builds the 3x3 Bradford chromatic adaptation matrix transforming XYZ from [srcWhite] to [dstWhite].
   */
  fun bradfordAdaptationMatrix(srcWhite: CieXyz, dstWhite: CieXyz): DoubleArray {
    val bfd = Array2DRowRealMatrix(BRADFORD)
    val bfdInv = Array2DRowRealMatrix(BRADFORD_INV)

    val srcCone = bfd.operate(doubleArrayOf(srcWhite.x, srcWhite.y, srcWhite.z))
    val dstCone = bfd.operate(doubleArrayOf(dstWhite.x, dstWhite.y, dstWhite.z))

    val diag = Array2DRowRealMatrix(
      arrayOf(
        doubleArrayOf(dstCone[0] / srcCone[0], 0.0, 0.0),
        doubleArrayOf(0.0, dstCone[1] / srcCone[1], 0.0),
        doubleArrayOf(0.0, 0.0, dstCone[2] / srcCone[2]),
      )
    )

    val adapt = bfdInv.multiply(diag).multiply(bfd)
    return DoubleArray(9) { i -> adapt.getEntry(i / 3, i % 3) }
  }

  /**
   * Exact CIEDE2000 (ΔE00) color difference formula (Sharma, Wu, Dalal 2005).
   */
  fun deltaE2000(lab1: CieLab, lab2: CieLab): Double {
    val kL = 1.0
    val kC = 1.0
    val kH = 1.0

    val c1 = sqrt(lab1.a * lab1.a + lab1.b * lab1.b)
    val c2 = sqrt(lab2.a * lab2.a + lab2.b * lab2.b)
    val cBar = 0.5 * (c1 + c2)
    val cBar7 = cBar.pow(7.0)
    val g = 0.5 * (1.0 - sqrt(cBar7 / (cBar7 + 25.0.pow(7.0))))

    val a1p = (1.0 + g) * lab1.a
    val a2p = (1.0 + g) * lab2.a
    val c1p = sqrt(a1p * a1p + lab1.b * lab1.b)
    val c2p = sqrt(a2p * a2p + lab2.b * lab2.b)

    fun hpDeg(b: Double, ap: Double): Double {
      if (ap == 0.0 && b == 0.0) return 0.0
      val angle = Math.toDegrees(atan2(b, ap))
      return if (angle >= 0.0) angle else angle + 360.0
    }

    val h1p = hpDeg(lab1.b, a1p)
    val h2p = hpDeg(lab2.b, a2p)

    val dLp = lab2.l - lab1.l
    val dCp = c2p - c1p

    val dhp = when {
      c1p * c2p == 0.0 -> 0.0
      abs(h2p - h1p) <= 180.0 -> h2p - h1p
      h2p - h1p > 180.0 -> h2p - h1p - 360.0
      else -> h2p - h1p + 360.0
    }
    val dHp = 2.0 * sqrt(c1p * c2p) * sin(Math.toRadians(dhp * 0.5))

    val lBarp = 0.5 * (lab1.l + lab2.l)
    val cBarp = 0.5 * (c1p + c2p)

    val hBarp = when {
      c1p * c2p == 0.0 -> h1p + h2p
      abs(h1p - h2p) <= 180.0 -> 0.5 * (h1p + h2p)
      h1p + h2p < 360.0 -> 0.5 * (h1p + h2p + 360.0)
      else -> 0.5 * (h1p + h2p - 360.0)
    }

    val t = 1.0 -
      0.17 * cos(Math.toRadians(hBarp - 30.0)) +
      0.24 * cos(Math.toRadians(2.0 * hBarp)) +
      0.32 * cos(Math.toRadians(3.0 * hBarp + 6.0)) -
      0.20 * cos(Math.toRadians(4.0 * hBarp - 63.0))

    val dTheta = 30.0 * exp(-((hBarp - 275.0) / 25.0).pow(2.0))
    val cBarp7 = cBarp.pow(7.0)
    val rC = 2.0 * sqrt(cBarp7 / (cBarp7 + 25.0.pow(7.0)))
    val lMinus50Sq = (lBarp - 50.0).pow(2.0)
    val sL = 1.0 + (0.015 * lMinus50Sq) / sqrt(20.0 + lMinus50Sq)
    val sC = 1.0 + 0.045 * cBarp
    val sH = 1.0 + 0.015 * cBarp * t
    val rT = -sin(Math.toRadians(2.0 * dTheta)) * rC

    val termL = dLp / (kL * sL)
    val termC = dCp / (kC * sC)
    val termH = dHp / (kH * sH)
    return sqrt(termL * termL + termC * termC + termH * termH + rT * termC * termH)
  }

  fun applyMatrix3x3(m: DoubleArray, x: Double, y: Double, z: Double): CieXyz = CieXyz(
    x = m[0] * x + m[1] * y + m[2] * z,
    y = m[3] * x + m[4] * y + m[5] * z,
    z = m[6] * x + m[7] * y + m[8] * z,
  )

  fun multiply3x3(a: DoubleArray, b: DoubleArray): DoubleArray {
    val out = DoubleArray(9)
    for (r in 0 until 3) {
      for (c in 0 until 3) {
        out[r * 3 + c] =
          a[r * 3] * b[c] +
            a[r * 3 + 1] * b[3 + c] +
            a[r * 3 + 2] * b[6 + c]
      }
    }
    return out
  }

  fun invert3x3(m: DoubleArray): DoubleArray? = runCatching {
    val mat = Array2DRowRealMatrix(
      arrayOf(
        doubleArrayOf(m[0], m[1], m[2]),
        doubleArrayOf(m[3], m[4], m[5]),
        doubleArrayOf(m[6], m[7], m[8]),
      )
    )
    val inv = LUDecomposition(mat).solver.inverse
    DoubleArray(9) { i -> inv.getEntry(i / 3, i % 3) }
  }.getOrNull()

  fun xyzD50ToSrgbInt(xyz: CieXyz): Int {
    val rLin = XYZ_D50_TO_SRGB[0] * xyz.x + XYZ_D50_TO_SRGB[1] * xyz.y + XYZ_D50_TO_SRGB[2] * xyz.z
    val gLin = XYZ_D50_TO_SRGB[3] * xyz.x + XYZ_D50_TO_SRGB[4] * xyz.y + XYZ_D50_TO_SRGB[5] * xyz.z
    val bLin = XYZ_D50_TO_SRGB[6] * xyz.x + XYZ_D50_TO_SRGB[7] * xyz.y + XYZ_D50_TO_SRGB[8] * xyz.z
    val r = linearToSrgbByte(rLin)
    val g = linearToSrgbByte(gLin)
    val b = linearToSrgbByte(bLin)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
  }

  private fun linearToSrgbByte(linear: Double): Int {
    val v = linear.coerceIn(0.0, 1.0)
    val s = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1.0 / 2.4) - 0.055
    return (s * 255.0).roundToInt().coerceIn(0, 255)
  }

  private fun luminance(patch: SampledPatch): Double =
    max(0.0, 0.2126 * patch.linearRgb.r + 0.7152 * patch.linearRgb.g + 0.0722 * patch.linearRgb.b)
}
