package com.example.dng

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Minimal, spec-compliant Little/Big Endian TIFF 6.0 & DNG IFD reader.
 * Supports IFD chaining, SubIFDs (Tag 330), Strip and Tile layout queries,
 * and typed reads for BYTE, ASCII, SHORT, LONG, RATIONAL, SRATIONAL, FLOAT, and DOUBLE.
 */
class TiffReader(private val bytes: ByteArray) {

  val byteOrder: ByteOrder
  private val buffer: ByteBuffer
  val ifds: List<TiffIfd>

  init {
    require(bytes.size >= 8) { "File is too small to be a valid TIFF/DNG header (${bytes.size} bytes)." }
    val b0 = bytes[0].toInt() and 0xFF
    val b1 = bytes[1].toInt() and 0xFF
    byteOrder = when {
      b0 == 0x49 && b1 == 0x49 -> ByteOrder.LITTLE_ENDIAN
      b0 == 0x4D && b1 == 0x4D -> ByteOrder.BIG_ENDIAN
      else -> throw IllegalArgumentException(
        "Invalid TIFF byte order marker: 0x${b0.toString(16)}${b1.toString(16)} (expected II or MM)."
      )
    }

    buffer = ByteBuffer.wrap(bytes).order(byteOrder)
    val magic = buffer.getShort(2).toInt() and 0xFFFF
    require(magic == 42) { "Invalid TIFF magic number: $magic (expected 42)." }

    val firstIfdOffset = buffer.getInt(4).toLong() and 0xFFFFFFFFL
    val collected = mutableListOf<TiffIfd>()
    val visited = mutableSetOf<Long>()
    parseIfdTree(firstIfdOffset, collected, visited)
    ifds = collected
  }

  private fun parseIfdTree(offset: Long, out: MutableList<TiffIfd>, visited: MutableSet<Long>) {
    var currentOffset = offset
    while (currentOffset > 0L && currentOffset + 2L <= bytes.size && visited.add(currentOffset)) {
      val off = currentOffset.toInt()
      val entryCount = buffer.getShort(off).toInt() and 0xFFFF
      val entries = LinkedHashMap<Int, TiffEntry>(entryCount)

      var pos = off + 2
      for (i in 0 until entryCount) {
        if (pos + 12 > bytes.size) break
        val tag = buffer.getShort(pos).toInt() and 0xFFFF
        val type = buffer.getShort(pos + 2).toInt() and 0xFFFF
        val count = buffer.getInt(pos + 4).toLong() and 0xFFFFFFFFL
        val valueFieldOffset = pos + 8
        entries[tag] = TiffEntry(tag, type, count, valueFieldOffset)
        pos += 12
      }

      val ifd = TiffIfd(this, off, entries)
      out.add(ifd)

      // Follow SubIFDs (Tag 330) — standard DNG cameras place full-res RAW here
      val subIfdEntry = entries[TAG_SUB_IFDS]
      if (subIfdEntry != null) {
        val subOffsets = readLongs(subIfdEntry)
        for (subOff in subOffsets) {
          parseIfdTree(subOff, out, visited)
        }
      }

      // Follow EXIF IFD (Tag 34665) if present for additional metadata
      val nextIfdPos = off + 2 + entryCount * 12
      currentOffset = if (nextIfdPos + 4 <= bytes.size) {
        buffer.getInt(nextIfdPos).toLong() and 0xFFFFFFFFL
      } else {
        0L
      }
    }
  }

  private fun dataOffset(entry: TiffEntry): Int {
    val totalBytes = entry.count * typeByteSize(entry.type)
    return if (totalBytes <= 4L) {
      entry.valueFieldOffset
    } else {
      buffer.getInt(entry.valueFieldOffset)
    }
  }

  fun readAscii(entry: TiffEntry): String {
    val start = dataOffset(entry)
    if (start < 0 || start >= bytes.size) return ""
    val length = min(entry.count.toInt(), bytes.size - start)
    val raw = bytes.copyOfRange(start, start + length)
    val nulIndex = raw.indexOf(0)
    val clean = if (nulIndex >= 0) raw.copyOfRange(0, nulIndex) else raw
    return clean.toString(Charsets.US_ASCII).trim()
  }

  fun readBytes(entry: TiffEntry): ByteArray {
    val start = dataOffset(entry)
    if (start < 0 || start >= bytes.size) return ByteArray(0)
    val length = min(entry.count.toInt(), bytes.size - start)
    return bytes.copyOfRange(start, start + length)
  }

  fun readLongs(entry: TiffEntry): LongArray {
    val count = entry.count.toInt()
    val start = dataOffset(entry)
    val out = LongArray(count)
    val elemSize = typeByteSize(entry.type)
    for (i in 0 until count) {
      val p = start + i * elemSize
      if (p < 0 || p + elemSize > bytes.size) break
      out[i] = when (entry.type) {
        TYPE_BYTE, TYPE_UNDEFINED -> (bytes[p].toInt() and 0xFF).toLong()
        TYPE_SBYTE -> bytes[p].toLong()
        TYPE_SHORT -> (buffer.getShort(p).toInt() and 0xFFFF).toLong()
        TYPE_SSHORT -> buffer.getShort(p).toLong()
        TYPE_LONG, TYPE_IFD -> buffer.getInt(p).toLong() and 0xFFFFFFFFL
        TYPE_SLONG -> buffer.getInt(p).toLong()
        TYPE_RATIONAL -> {
          val num = buffer.getInt(p).toLong() and 0xFFFFFFFFL
          val den = buffer.getInt(p + 4).toLong() and 0xFFFFFFFFL
          if (den != 0L) num / den else 0L
        }
        TYPE_SRATIONAL -> {
          val num = buffer.getInt(p).toLong()
          val den = buffer.getInt(p + 4).toLong()
          if (den != 0L) num / den else 0L
        }
        else -> 0L
      }
    }
    return out
  }

  fun readInts(entry: TiffEntry): IntArray = readLongs(entry).let { longs ->
    IntArray(longs.size) { longs[it].toInt() }
  }

  fun readDoubles(entry: TiffEntry): DoubleArray {
    val count = entry.count.toInt()
    val start = dataOffset(entry)
    val out = DoubleArray(count)
    val elemSize = typeByteSize(entry.type)
    for (i in 0 until count) {
      val p = start + i * elemSize
      if (p < 0 || p + elemSize > bytes.size) break
      out[i] = when (entry.type) {
        TYPE_BYTE, TYPE_UNDEFINED -> (bytes[p].toInt() and 0xFF).toDouble()
        TYPE_SBYTE -> bytes[p].toDouble()
        TYPE_SHORT -> (buffer.getShort(p).toInt() and 0xFFFF).toDouble()
        TYPE_SSHORT -> buffer.getShort(p).toDouble()
        TYPE_LONG, TYPE_IFD -> (buffer.getInt(p).toLong() and 0xFFFFFFFFL).toDouble()
        TYPE_SLONG -> buffer.getInt(p).toDouble()
        TYPE_RATIONAL -> {
          val num = (buffer.getInt(p).toLong() and 0xFFFFFFFFL).toDouble()
          val den = (buffer.getInt(p + 4).toLong() and 0xFFFFFFFFL).toDouble()
          if (den != 0.0) num / den else 0.0
        }
        TYPE_SRATIONAL -> {
          val num = buffer.getInt(p).toDouble()
          val den = buffer.getInt(p + 4).toDouble()
          if (den != 0.0) num / den else 0.0
        }
        TYPE_FLOAT -> buffer.getFloat(p).toDouble()
        TYPE_DOUBLE -> buffer.getDouble(p)
        else -> 0.0
      }
    }
    return out
  }

  fun rawBytes(): ByteArray = bytes

  companion object {
    const val TYPE_BYTE = 1
    const val TYPE_ASCII = 2
    const val TYPE_SHORT = 3
    const val TYPE_LONG = 4
    const val TYPE_RATIONAL = 5
    const val TYPE_SBYTE = 6
    const val TYPE_UNDEFINED = 7
    const val TYPE_SSHORT = 8
    const val TYPE_SLONG = 9
    const val TYPE_SRATIONAL = 10
    const val TYPE_FLOAT = 11
    const val TYPE_DOUBLE = 12
    const val TYPE_IFD = 13

    // Core TIFF / DNG Tag IDs
    const val TAG_NEW_SUBFILE_TYPE = 254
    const val TAG_IMAGE_WIDTH = 256
    const val TAG_IMAGE_LENGTH = 257
    const val TAG_BITS_PER_SAMPLE = 258
    const val TAG_COMPRESSION = 259
    const val TAG_PHOTOMETRIC_INTERPRETATION = 262
    const val TAG_MAKE = 271
    const val TAG_MODEL = 272
    const val TAG_STRIP_OFFSETS = 273
    const val TAG_ORIENTATION = 274
    const val TAG_SAMPLES_PER_PIXEL = 277
    const val TAG_ROWS_PER_STRIP = 278
    const val TAG_STRIP_BYTE_COUNTS = 279
    const val TAG_PLANAR_CONFIGURATION = 284
    const val TAG_TILE_WIDTH = 322
    const val TAG_TILE_LENGTH = 323
    const val TAG_TILE_OFFSETS = 324
    const val TAG_TILE_BYTE_COUNTS = 325
    const val TAG_SUB_IFDS = 330
    const val TAG_SAMPLE_FORMAT = 339
    const val TAG_CFA_REPEAT_PATTERN_DIM = 33421
    const val TAG_CFA_PATTERN = 33422
    const val TAG_UNIQUE_CAMERA_MODEL = 50708
    const val TAG_BLACK_LEVEL_REPEAT_DIM = 50713
    const val TAG_BLACK_LEVEL = 50714
    const val TAG_WHITE_LEVEL = 50717
    const val TAG_COLOR_MATRIX_1 = 50721
    const val TAG_AS_SHOT_NEUTRAL = 50728
    const val TAG_CALIBRATION_ILLUMINANT_1 = 50778

    fun typeByteSize(type: Int): Int = when (type) {
      TYPE_BYTE, TYPE_ASCII, TYPE_SBYTE, TYPE_UNDEFINED -> 1
      TYPE_SHORT, TYPE_SSHORT -> 2
      TYPE_LONG, TYPE_SLONG, TYPE_FLOAT, TYPE_IFD -> 4
      TYPE_RATIONAL, TYPE_SRATIONAL, TYPE_DOUBLE -> 8
      else -> 1
    }
  }
}

data class TiffEntry(
  val tag: Int,
  val type: Int,
  val count: Long,
  val valueFieldOffset: Int,
)

class TiffIfd(
  private val reader: TiffReader,
  val offset: Int,
  private val entries: Map<Int, TiffEntry>,
) {
  fun hasTag(tag: Int): Boolean = entries.containsKey(tag)
  fun entry(tag: Int): TiffEntry? = entries[tag]

  fun getInt(tag: Int, default: Int = 0): Int =
    entries[tag]?.let { reader.readInts(it).firstOrNull() } ?: default

  fun getInts(tag: Int): IntArray? =
    entries[tag]?.let { reader.readInts(it) }

  fun getLongs(tag: Int): LongArray? =
    entries[tag]?.let { reader.readLongs(it) }

  fun getDouble(tag: Int, default: Double = 0.0): Double =
    entries[tag]?.let { reader.readDoubles(it).firstOrNull() } ?: default

  fun getDoubles(tag: Int): DoubleArray? =
    entries[tag]?.let { reader.readDoubles(it) }

  fun getBytes(tag: Int): ByteArray? =
    entries[tag]?.let { reader.readBytes(it) }

  fun getAscii(tag: Int): String? =
    entries[tag]?.let { reader.readAscii(it) }?.takeIf { it.isNotEmpty() }
}
