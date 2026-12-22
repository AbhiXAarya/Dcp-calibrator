package com.example.model

import android.graphics.Bitmap

/**
 * Normalized 2D coordinate in [0f, 1f] relative to displayed image width/height.
 */
data class PointF2D(
  val x: Float,
  val y: Float,
)

/**
 * Four corner pins defining a perspective quadrilateral around the 4x6 ColorChecker chart.
 */
data class QuadCorners(
  val topLeft: PointF2D = PointF2D(0.15f, 0.22f),
  val topRight: PointF2D = PointF2D(0.85f, 0.22f),
  val bottomRight: PointF2D = PointF2D(0.85f, 0.78f),
  val bottomLeft: PointF2D = PointF2D(0.15f, 0.78f),
) {
  fun asList(): List<PointF2D> = listOf(topLeft, topRight, bottomRight, bottomLeft)
}

/**
 * Linear camera-space RGB triplet (0.0 .. 1.0 after BlackLevel subtraction and WhiteLevel scaling).
 */
data class LinearRgb(
  val r: Double,
  val g: Double,
  val b: Double,
)

/**
 * Geometry of one ColorChecker patch projected into normalized [0, 1] image coordinates.
 */
data class PatchGeometry(
  val index: Int,
  val row: Int,
  val col: Int,
  val name: String,
  val outerQuad: List<PointF2D>,
  val innerQuad: List<PointF2D>,
)

/**
 * Result of sampling the center 50% of one ColorChecker patch.
 */
data class SampledPatch(
  val index: Int,
  val row: Int,
  val col: Int,
  val name: String,
  val linearRgb: LinearRgb,
  val stdDev: LinearRgb,
  val sampleCount: Int,
  val isClipped: Boolean = false,
)

/**
 * Metadata extracted from a DNG/TIFF IFD and SubIFD.
 */
data class DngMetadata(
  val uniqueCameraModel: String,
  val make: String,
  val model: String,
  val rawWidth: Int,
  val rawHeight: Int,
  val samplesPerPixel: Int,
  val bitsPerSample: IntArray,
  val photometricInterpretation: Int,
  val compression: Int,
  val cfaPatternDim: Pair<Int, Int>,
  val cfaPattern: ByteArray,
  val blackLevel: DoubleArray,
  val whiteLevel: DoubleArray,
  val asShotNeutral: DoubleArray?,
  val colorMatrix1: DoubleArray?,
  val calibrationIlluminant1: Int,
  val orientation: Int,
) {
  val isBayerCfa: Boolean
    get() = photometricInterpretation == PHOTOMETRIC_CFA

  val isLinearRawOrRgb: Boolean
    get() = photometricInterpretation == PHOTOMETRIC_LINEAR_RAW ||
      photometricInterpretation == PHOTOMETRIC_RGB

  val photometricLabel: String
    get() = when (photometricInterpretation) {
      PHOTOMETRIC_CFA -> "CFA Bayer"
      PHOTOMETRIC_LINEAR_RAW -> "Linear Raw"
      PHOTOMETRIC_RGB -> "RGB"
      else -> "Photometric #$photometricInterpretation"
    }

  companion object {
    const val PHOTOMETRIC_RGB = 2
    const val PHOTOMETRIC_CFA = 32803
    const val PHOTOMETRIC_LINEAR_RAW = 34892

    const val COMPRESSION_NONE = 1

    const val ILLUMINANT_D65 = 21
    const val ILLUMINANT_D50 = 23
    const val ILLUMINANT_STD_A = 17
  }
}

/**
 * Decoded linear camera RGB image and metadata ready for corner-pin patch sampling.
 */
data class DngImageData(
  val fileName: String,
  val metadata: DngMetadata,
  val bufferWidth: Int,
  val bufferHeight: Int,
  val linearRgb: FloatArray,
  val previewBitmap: Bitmap,
  val warnings: List<String> = emptyList(),
)
