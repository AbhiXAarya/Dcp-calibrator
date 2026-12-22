package com.example.dng

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.DngImageData
import com.example.model.DngMetadata
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Decodes uncompressed Bayer CFA, Linear Raw, and RGB DNG files into linear
 * floating-point camera RGB (BlackLevel subtracted, WhiteLevel scaled) without
 * applying tone curves or color matrices.
 */
object DngRawReader {

  private const val MAX_BUFFER_DIM = 1600
  private const val SAMPLE_FORMAT_FLOAT = 3

  /**
   * Reads a DNG from an Android SAF [Uri] using [Context.getContentResolver].
   */
  fun readFromUri(context: Context, uri: Uri): Result<DngImageData> = runCatching {
    val fileName = queryFileName(context, uri) ?: "capture.dng"
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
      ?: throw IllegalStateException("Unable to open DNG stream from selected URI.")
    readFromBytes(bytes, fileName).getOrThrow()
  }

  /**
   * Reads a DNG directly from raw [bytes] (also usable from JVM unit tests).
   */
  fun readFromBytes(bytes: ByteArray, fileName: String = "capture.dng"): Result<DngImageData> =
    runCatching {
      val reader = TiffReader(bytes)
      val warnings = mutableListOf<String>()

      val rootIfd = reader.ifds.firstOrNull()
        ?: throw IllegalArgumentException("No IFDs found in DNG file.")

      val imageIfd = selectPrimaryRawIfd(reader.ifds)
        ?: throw IllegalArgumentException("No readable RAW/LinearRaw image IFD found in DNG.")

      val width = imageIfd.getInt(TiffReader.TAG_IMAGE_WIDTH)
      val height = imageIfd.getInt(TiffReader.TAG_IMAGE_LENGTH)
      require(width > 0 && height > 0) { "Invalid DNG dimensions: ${width}x${height}" }

      val compression = imageIfd.getInt(TiffReader.TAG_COMPRESSION, DngMetadata.COMPRESSION_NONE)
      if (compression != DngMetadata.COMPRESSION_NONE) {
        throw UnsupportedOperationException(
          "Compressed DNG (compression=$compression, e.g. Lossless JPEG) is not yet supported. " +
            "Please export or capture an uncompressed Linear DNG or uncompressed Bayer RAW DNG."
        )
      }

      val photometric = imageIfd.getInt(
        TiffReader.TAG_PHOTOMETRIC_INTERPRETATION,
        DngMetadata.PHOTOMETRIC_LINEAR_RAW
      )
      val samplesPerPixel = imageIfd.getInt(
        TiffReader.TAG_SAMPLES_PER_PIXEL,
        if (photometric == DngMetadata.PHOTOMETRIC_CFA) 1 else 3
      )
      val bitsPerSample = imageIfd.getInts(TiffReader.TAG_BITS_PER_SAMPLE)
        ?: IntArray(samplesPerPixel) { 16 }
      val sampleFormats = imageIfd.getInts(TiffReader.TAG_SAMPLE_FORMAT)
        ?: IntArray(samplesPerPixel) { 1 }
      val planarConfig = imageIfd.getInt(TiffReader.TAG_PLANAR_CONFIGURATION, 1)

      if (planarConfig != 1) {
        throw UnsupportedOperationException("Planar DNG layout (PlanarConfiguration=$planarConfig) is not supported.")
      }

      val cfaDimArr = imageIfd.getInts(TiffReader.TAG_CFA_REPEAT_PATTERN_DIM)
      val cfaDim = if (cfaDimArr != null && cfaDimArr.size >= 2) {
        cfaDimArr[0] to cfaDimArr[1]
      } else {
        2 to 2
      }
      val cfaPattern = imageIfd.getBytes(TiffReader.TAG_CFA_PATTERN)
        ?: byteArrayOf(0, 1, 1, 2) // Default RGGB

      val blackRepeatDim = imageIfd.getInts(TiffReader.TAG_BLACK_LEVEL_REPEAT_DIM)
      val blackLevel = imageIfd.getDoubles(TiffReader.TAG_BLACK_LEVEL)
        ?: rootIfd.getDoubles(TiffReader.TAG_BLACK_LEVEL)
        ?: doubleArrayOf(0.0).also { warnings += "BlackLevel tag missing; assuming 0." }

      val maxPossibleValue = ((1L shl bitsPerSample[0].coerceAtMost(30)) - 1L).toDouble()
      val isFloat = sampleFormats.firstOrNull() == SAMPLE_FORMAT_FLOAT
      val defaultWhite = if (isFloat) 1.0 else maxPossibleValue
      val whiteLevel = imageIfd.getDoubles(TiffReader.TAG_WHITE_LEVEL)
        ?: rootIfd.getDoubles(TiffReader.TAG_WHITE_LEVEL)
        ?: doubleArrayOf(defaultWhite).also {
          warnings += "WhiteLevel tag missing; assuming $defaultWhite."
        }

      val make = rootIfd.getAscii(TiffReader.TAG_MAKE)
        ?: imageIfd.getAscii(TiffReader.TAG_MAKE)
        ?: ""
      val model = rootIfd.getAscii(TiffReader.TAG_MODEL)
        ?: imageIfd.getAscii(TiffReader.TAG_MODEL)
        ?: ""
      val uniqueCameraModel = rootIfd.getAscii(TiffReader.TAG_UNIQUE_CAMERA_MODEL)
        ?: imageIfd.getAscii(TiffReader.TAG_UNIQUE_CAMERA_MODEL)
        ?: listOf(make, model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Unknown Camera" }

      val asShotNeutral = rootIfd.getDoubles(TiffReader.TAG_AS_SHOT_NEUTRAL)
        ?: imageIfd.getDoubles(TiffReader.TAG_AS_SHOT_NEUTRAL)
      val colorMatrix1 = rootIfd.getDoubles(TiffReader.TAG_COLOR_MATRIX_1)
        ?: imageIfd.getDoubles(TiffReader.TAG_COLOR_MATRIX_1)
      val illuminant1 = rootIfd.getInt(
        TiffReader.TAG_CALIBRATION_ILLUMINANT_1,
        imageIfd.getInt(TiffReader.TAG_CALIBRATION_ILLUMINANT_1, DngMetadata.ILLUMINANT_D65)
      )
      val orientation = rootIfd.getInt(
        TiffReader.TAG_ORIENTATION,
        imageIfd.getInt(TiffReader.TAG_ORIENTATION, 1)
      )

      val metadata = DngMetadata(
        uniqueCameraModel = uniqueCameraModel,
        make = make,
        model = model,
        rawWidth = width,
        rawHeight = height,
        samplesPerPixel = samplesPerPixel,
        bitsPerSample = bitsPerSample,
        photometricInterpretation = photometric,
        compression = compression,
        cfaPatternDim = cfaDim,
        cfaPattern = cfaPattern,
        blackLevel = blackLevel,
        whiteLevel = whiteLevel,
        asShotNeutral = asShotNeutral,
        colorMatrix1 = colorMatrix1,
        calibrationIlluminant1 = illuminant1,
        orientation = orientation,
      )

      val pixelSource = PixelSource(bytes, reader.byteOrder, imageIfd, width, height, samplesPerPixel, bitsPerSample, isFloat)

      val decoded = when (photometric) {
        DngMetadata.PHOTOMETRIC_CFA -> decodeBayerSuperpixel(
          source = pixelSource,
          cfaDim = cfaDim,
          cfaPattern = cfaPattern,
          blackLevel = blackLevel,
          blackRepeatDim = blackRepeatDim,
          whiteLevel = whiteLevel,
        )
        DngMetadata.PHOTOMETRIC_LINEAR_RAW, DngMetadata.PHOTOMETRIC_RGB -> decodeLinearRgb(
          source = pixelSource,
          blackLevel = blackLevel,
          whiteLevel = whiteLevel,
        )
        else -> throw UnsupportedOperationException(
          "Unsupported PhotometricInterpretation=$photometric (expected CFA 32803, LinearRaw 34892, or RGB 2)."
        )
      }

      val (orientedW, orientedH, orientedBuf) = applyOrientation(
        decoded.width,
        decoded.height,
        decoded.buffer,
        orientation,
      )

      val previewBitmap = buildPreviewBitmap(orientedW, orientedH, orientedBuf)

      DngImageData(
        fileName = fileName,
        metadata = metadata,
        bufferWidth = orientedW,
        bufferHeight = orientedH,
        linearRgb = orientedBuf,
        previewBitmap = previewBitmap,
        warnings = warnings,
      )
    }

  private fun selectPrimaryRawIfd(ifds: List<TiffIfd>): TiffIfd? {
    val candidates = ifds.filter { ifd ->
      ifd.hasTag(TiffReader.TAG_IMAGE_WIDTH) &&
        ifd.hasTag(TiffReader.TAG_IMAGE_LENGTH) &&
        (ifd.hasTag(TiffReader.TAG_STRIP_OFFSETS) || ifd.hasTag(TiffReader.TAG_TILE_OFFSETS))
    }
    if (candidates.isEmpty()) return null

    // Prefer NewSubfileType == 0 (full resolution), CFA or LinearRaw photometric, largest pixel area
    return candidates.maxWithOrNull(compareBy(
      { if (it.getInt(TiffReader.TAG_NEW_SUBFILE_TYPE, 0) == 0) 1 else 0 },
      {
        when (it.getInt(TiffReader.TAG_PHOTOMETRIC_INTERPRETATION, -1)) {
          DngMetadata.PHOTOMETRIC_LINEAR_RAW -> 3
          DngMetadata.PHOTOMETRIC_CFA -> 2
          DngMetadata.PHOTOMETRIC_RGB -> 1
          else -> 0
        }
      },
      { it.getInt(TiffReader.TAG_IMAGE_WIDTH).toLong() * it.getInt(TiffReader.TAG_IMAGE_LENGTH).toLong() },
    ))
  }

  private class DecodedBuffer(val width: Int, val height: Int, val buffer: FloatArray)

  /**
   * 2x2 superpixel demosaicing for Bayer CFA: strictly linear, preserves channel independence,
   * avoids zipper/sharpening artifacts inside ColorChecker patches.
   */
  private fun decodeBayerSuperpixel(
    source: PixelSource,
    cfaDim: Pair<Int, Int>,
    cfaPattern: ByteArray,
    blackLevel: DoubleArray,
    blackRepeatDim: IntArray?,
    whiteLevel: DoubleArray,
  ): DecodedBuffer {
    val superW = source.width / 2
    val superH = source.height / 2
    require(superW > 0 && superH > 0) { "Bayer image is too small for 2x2 superpixel decoding." }

    val step = max(1, ceil(max(superW, superH).toDouble() / MAX_BUFFER_DIM).toInt())
    val outW = superW / step
    val outH = superH / step
    val out = FloatArray(outW * outH * 3)

    val patRows = cfaDim.first.coerceAtLeast(1)
    val patCols = cfaDim.second.coerceAtLeast(1)
    val blkRows = blackRepeatDim?.getOrNull(0)?.coerceAtLeast(1) ?: 1
    val blkCols = blackRepeatDim?.getOrNull(1)?.coerceAtLeast(1) ?: 1
    val white = whiteLevel.firstOrNull() ?: 65535.0

    for (oy in 0 until outH) {
      val baseY = oy * step * 2
      for (ox in 0 until outW) {
        val baseX = ox * step * 2
        var rSum = 0.0; var rCnt = 0
        var gSum = 0.0; var gCnt = 0
        var bSum = 0.0; var bCnt = 0

        for (dy in 0..1) {
          val py = baseY + dy
          for (dx in 0..1) {
            val px = baseX + dx
            val rawVal = source.readSample(px, py, 0)
            val blk = if (blackLevel.size == blkRows * blkCols) {
              blackLevel[(py % blkRows) * blkCols + (px % blkCols)]
            } else {
              blackLevel.firstOrNull() ?: 0.0
            }
            val denom = (white - blk).coerceAtLeast(1e-6)
            val normalized = ((rawVal - blk) / denom).coerceIn(0.0, 1.0)

            val patIdx = (py % patRows) * patCols + (px % patCols)
            when (cfaPattern.getOrNull(patIdx)?.toInt() ?: 1) {
              0 -> { rSum += normalized; rCnt++ }
              1 -> { gSum += normalized; gCnt++ }
              2 -> { bSum += normalized; bCnt++ }
              else -> { gSum += normalized; gCnt++ }
            }
          }
        }

        val idx = (oy * outW + ox) * 3
        out[idx] = if (rCnt > 0) (rSum / rCnt).toFloat() else 0f
        out[idx + 1] = if (gCnt > 0) (gSum / gCnt).toFloat() else 0f
        out[idx + 2] = if (bCnt > 0) (bSum / bCnt).toFloat() else 0f
      }
    }

    return DecodedBuffer(outW, outH, out)
  }

  /**
   * Direct decoder for LinearRaw (34892) and uncompressed RGB (2) DNGs.
   */
  private fun decodeLinearRgb(
    source: PixelSource,
    blackLevel: DoubleArray,
    whiteLevel: DoubleArray,
  ): DecodedBuffer {
    val step = max(1, ceil(max(source.width, source.height).toDouble() / MAX_BUFFER_DIM).toInt())
    val outW = source.width / step
    val outH = source.height / step
    val out = FloatArray(outW * outH * 3)

    val channels = min(3, source.samplesPerPixel)
    val b0 = blackLevel.getOrElse(0) { 0.0 }
    val b1 = blackLevel.getOrElse(1) { b0 }
    val b2 = blackLevel.getOrElse(2) { b0 }
    val w0 = whiteLevel.getOrElse(0) { 65535.0 }
    val w1 = whiteLevel.getOrElse(1) { w0 }
    val w2 = whiteLevel.getOrElse(2) { w0 }
    val d0 = (w0 - b0).coerceAtLeast(1e-6)
    val d1 = (w1 - b1).coerceAtLeast(1e-6)
    val d2 = (w2 - b2).coerceAtLeast(1e-6)

    for (oy in 0 until outH) {
      val py = oy * step
      for (ox in 0 until outW) {
        val px = ox * step
        val r = ((source.readSample(px, py, 0) - b0) / d0).coerceIn(0.0, 1.0)
        val g = if (channels >= 2) ((source.readSample(px, py, 1) - b1) / d1).coerceIn(0.0, 1.0) else r
        val b = if (channels >= 3) ((source.readSample(px, py, 2) - b2) / d2).coerceIn(0.0, 1.0) else r

        val idx = (oy * outW + ox) * 3
        out[idx] = r.toFloat()
        out[idx + 1] = g.toFloat()
        out[idx + 2] = b.toFloat()
      }
    }

    return DecodedBuffer(outW, outH, out)
  }

  private fun applyOrientation(
    width: Int,
    height: Int,
    src: FloatArray,
    orientation: Int,
  ): Triple<Int, Int, FloatArray> {
    return when (orientation) {
      6 -> { // Rotate 90 CW
        val dst = FloatArray(src.size)
        for (y in 0 until height) {
          for (x in 0 until width) {
            val s = (y * width + x) * 3
            val nx = height - 1 - y
            val ny = x
            val d = (ny * height + nx) * 3
            dst[d] = src[s]; dst[d + 1] = src[s + 1]; dst[d + 2] = src[s + 2]
          }
        }
        Triple(height, width, dst)
      }
      8 -> { // Rotate 270 CW
        val dst = FloatArray(src.size)
        for (y in 0 until height) {
          for (x in 0 until width) {
            val s = (y * width + x) * 3
            val nx = y
            val ny = width - 1 - x
            val d = (ny * height + nx) * 3
            dst[d] = src[s]; dst[d + 1] = src[s + 1]; dst[d + 2] = src[s + 2]
          }
        }
        Triple(height, width, dst)
      }
      3 -> { // Rotate 180
        val dst = FloatArray(src.size)
        for (y in 0 until height) {
          for (x in 0 until width) {
            val s = (y * width + x) * 3
            val nx = width - 1 - x
            val ny = height - 1 - y
            val d = (ny * width + nx) * 3
            dst[d] = src[s]; dst[d + 1] = src[s + 1]; dst[d + 2] = src[s + 2]
          }
        }
        Triple(width, height, dst)
      }
      else -> Triple(width, height, src)
    }
  }

  /**
   * Builds a visually readable sRGB preview bitmap from the linear buffer.
   * Uses a gentle 99th-percentile auto-gain for preview ONLY — the underlying
   * [DngImageData.linearRgb] remains completely untouched for color math.
   */
  fun buildPreviewBitmap(width: Int, height: Int, linearRgb: FloatArray): Bitmap {
    val maxPreviewDim = 1024
    val step = max(1, ceil(max(width, height).toDouble() / maxPreviewDim).toInt())
    val pw = (width / step).coerceAtLeast(1)
    val ph = (height / step).coerceAtLeast(1)

    // Estimate 98th percentile luminance for clean preview exposure
    val hist = IntArray(256)
    var total = 0
    for (y in 0 until ph) {
      val sy = y * step
      for (x in 0 until pw) {
        val sx = x * step
        val i = (sy * width + sx) * 3
        val lum = (0.2126f * linearRgb[i] + 0.7152f * linearRgb[i + 1] + 0.0722f * linearRgb[i + 2])
        val bin = (lum.coerceIn(0f, 1f) * 255f).toInt()
        hist[bin]++
        total++
      }
    }
    var acc = 0
    val target = (total * 0.98f).toInt()
    var p98 = 1f
    for (b in 255 downTo 0) {
      acc += hist[b]
      if (acc >= total - target) {
        p98 = (b + 1) / 255f
        break
      }
    }
    val gain = if (p98 in 0.02f..0.95f) (0.92f / p98).coerceAtMost(8f) else 1f

    val pixels = IntArray(pw * ph)
    for (y in 0 until ph) {
      val sy = y * step
      for (x in 0 until pw) {
        val sx = x * step
        val i = (sy * width + sx) * 3
        val r = linearToSrgbByte(linearRgb[i] * gain)
        val g = linearToSrgbByte(linearRgb[i + 1] * gain)
        val b = linearToSrgbByte(linearRgb[i + 2] * gain)
        pixels[y * pw + x] = Color.rgb(r, g, b)
      }
    }

    return Bitmap.createBitmap(pixels, pw, ph, Bitmap.Config.ARGB_8888)
  }

  private fun linearToSrgbByte(linear: Float): Int {
    val v = linear.coerceIn(0f, 1f)
    val srgb = if (v <= 0.0031308f) {
      12.92f * v
    } else {
      (1.055f * v.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
    }
    return (srgb * 255f).roundToInt().coerceIn(0, 255)
  }

  private fun queryFileName(context: Context, uri: Uri): String? {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
          if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
  }

  /**
   * Random-access pixel reader abstracting Strip vs Tile storage and packed bit depths.
   */
  private class PixelSource(
    private val bytes: ByteArray,
    private val byteOrder: ByteOrder,
    ifd: TiffIfd,
    val width: Int,
    val height: Int,
    val samplesPerPixel: Int,
    bitsPerSample: IntArray,
    private val isFloat: Boolean,
  ) {
    private val buffer = ByteBuffer.wrap(bytes).order(byteOrder)
    private val bps = bitsPerSample.firstOrNull() ?: 16
    private val isTiled = ifd.hasTag(TiffReader.TAG_TILE_OFFSETS)
    private val tileWidth = if (isTiled) ifd.getInt(TiffReader.TAG_TILE_WIDTH, width) else width
    private val tileHeight = if (isTiled) ifd.getInt(TiffReader.TAG_TILE_LENGTH, height) else
      ifd.getInt(TiffReader.TAG_ROWS_PER_STRIP, height).coerceAtLeast(1)
    private val offsets = if (isTiled) {
      ifd.getLongs(TiffReader.TAG_TILE_OFFSETS) ?: LongArray(0)
    } else {
      ifd.getLongs(TiffReader.TAG_STRIP_OFFSETS) ?: LongArray(0)
    }
    private val tilesAcross = if (isTiled) ceil(width.toDouble() / tileWidth).toInt() else 1

    fun readSample(x: Int, y: Int, channel: Int): Double {
      val clampedX = x.coerceIn(0, width - 1)
      val clampedY = y.coerceIn(0, height - 1)
      val tileCol = if (isTiled) clampedX / tileWidth else 0
      val tileRow = clampedY / tileHeight
      val tileIndex = tileRow * tilesAcross + tileCol
      val baseOffset = offsets.getOrNull(tileIndex)?.toInt() ?: return 0.0

      val localX = if (isTiled) clampedX % tileWidth else clampedX
      val localY = clampedY % tileHeight
      val rowWidth = if (isTiled) tileWidth else width
      val sampleIndex = (localY * rowWidth + localX) * samplesPerPixel + channel

      return when {
        isFloat && bps == 32 -> {
          val p = baseOffset + sampleIndex * 4
          if (p + 4 <= bytes.size) buffer.getFloat(p).toDouble() else 0.0
        }
        bps == 8 -> {
          val p = baseOffset + sampleIndex
          if (p < bytes.size) (bytes[p].toInt() and 0xFF).toDouble() else 0.0
        }
        bps == 16 -> {
          val p = baseOffset + sampleIndex * 2
          if (p + 2 <= bytes.size) (buffer.getShort(p).toInt() and 0xFFFF).toDouble() else 0.0
        }
        bps == 10 || bps == 12 || bps == 14 -> {
          readPackedUnsigned(baseOffset, localY, rowWidth, localX * samplesPerPixel + channel, bps)
        }
        bps == 32 -> {
          val p = baseOffset + sampleIndex * 4
          if (p + 4 <= bytes.size) (buffer.getInt(p).toLong() and 0xFFFFFFFFL).toDouble() else 0.0
        }
        else -> {
          val p = baseOffset + sampleIndex * 2
          if (p + 2 <= bytes.size) (buffer.getShort(p).toInt() and 0xFFFF).toDouble() else 0.0
        }
      }
    }

    private fun readPackedUnsigned(
      baseOffset: Int,
      localY: Int,
      rowWidth: Int,
      colSample: Int,
      bits: Int,
    ): Double {
      val rowBytes = (rowWidth * samplesPerPixel * bits + 7) / 8
      val bitPos = colSample * bits
      val byteIndex = baseOffset + localY * rowBytes + (bitPos / 8)
      val bitOffset = bitPos % 8
      if (byteIndex + 2 >= bytes.size) return 0.0
      val mask = (1 shl bits) - 1

      return if (byteOrder == ByteOrder.BIG_ENDIAN) {
        val acc = ((bytes[byteIndex].toInt() and 0xFF) shl 16) or
          ((bytes[byteIndex + 1].toInt() and 0xFF) shl 8) or
          (bytes[byteIndex + 2].toInt() and 0xFF)
        ((acc ushr (24 - bitOffset - bits)) and mask).toDouble()
      } else {
        val acc = (bytes[byteIndex].toInt() and 0xFF) or
          ((bytes[byteIndex + 1].toInt() and 0xFF) shl 8) or
          ((bytes[byteIndex + 2].toInt() and 0xFF) shl 16)
        ((acc ushr bitOffset) and mask).toDouble()
      }
    }
  }
}
