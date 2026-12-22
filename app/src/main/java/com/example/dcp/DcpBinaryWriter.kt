package com.example.dcp

import com.example.dng.TiffReader
import com.example.model.DcpProfile
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/**
 * Pure Kotlin binary serializer that writes an Adobe DNG-specification TIFF-structured
 * camera profile (`.dcp`) with Little-Endian byte order (`0x4949`), exact 4-byte aligned
 * payload offsets, and strictly ascending IFD tag IDs.
 */
object DcpBinaryWriter {

  const val TIFF_BYTE_ORDER_LE: Short = 0x4949
  const val TIFF_MAGIC_42: Short = 42
  /** Legacy Adobe Camera Raw `.dcp` magic ("CR" = 0x4352) available if required by external hosts. */
  const val DCP_MAGIC_CR: Short = 0x4352

  const val TAG_UNIQUE_CAMERA_MODEL = 50708       // 0xC614 ASCII
  const val TAG_COLOR_MATRIX_1 = 50721            // 0xC621 SRATIONAL[9]
  const val TAG_CALIBRATION_ILLUMINANT_1 = 50778  // 0xC65A SHORT[1]
  const val TAG_PROFILE_NAME = 50936              // 0xC6F8 ASCII
  const val TAG_PROFILE_HUE_SAT_MAP_DIMS = 50937  // 0xC6F9 LONG[3]
  const val TAG_PROFILE_HUE_SAT_MAP_DATA_1 = 50938 // 0xC6FA FLOAT[h*s*v*3]
  const val TAG_PROFILE_EMBED_POLICY = 50941      // 0xC6FD LONG[1]
  const val TAG_PROFILE_COPYRIGHT = 50942         // 0xC6FE ASCII
  const val TAG_FORWARD_MATRIX_1 = 50964          // 0xC714 SRATIONAL[9]
  const val TAG_PROFILE_HUE_SAT_MAP_ENCODING = 51109 // 0xC7A5 LONG[1]

  private const val RATIONAL_DENOMINATOR = 10_000

  private data class PendingTag(
    val tag: Int,
    val type: Int,
    val count: Int,
    val data: ByteArray,
  )

  /**
   * Serializes [profile] into a complete `.dcp` binary payload.
   *
   * Header layout:
   *  - Bytes 0..1: `0x49, 0x49` (Little Endian)
   *  - Bytes 2..3: [headerMagic] (defaults to TIFF `42`)
   *  - Bytes 4..7: Offset to IFD0 (`8`)
   */
  fun serialize(
    profile: DcpProfile,
    includeForwardMatrix: Boolean = true,
    includeHueSatMap: Boolean = profile.hueSatMap1 != null,
    headerMagic: Short = TIFF_MAGIC_42,
  ): ByteArray {
    val tags = ArrayList<PendingTag>(10)

    // 50708 - UniqueCameraModel (ASCII, null-terminated)
    tags.add(asciiTag(TAG_UNIQUE_CAMERA_MODEL, profile.uniqueCameraModel))

    // 50721 - ColorMatrix1 (SRATIONAL[9], row-major 3x3)
    tags.add(srationalArrayTag(TAG_COLOR_MATRIX_1, profile.colorMatrix1))

    // 50778 - CalibrationIlluminant1 (SHORT[1])
    tags.add(shortTag(TAG_CALIBRATION_ILLUMINANT_1, profile.calibrationIlluminant1))

    // 50936 - ProfileName (ASCII, null-terminated)
    tags.add(asciiTag(TAG_PROFILE_NAME, profile.profileName))

    // Optional HueSatMap1 (Tags 50937, 50938, 51109)
    val hsm = profile.hueSatMap1
    if (includeHueSatMap && hsm != null) {
      tags.add(longArrayTag(TAG_PROFILE_HUE_SAT_MAP_DIMS, intArrayOf(hsm.hueDivs, hsm.satDivs, hsm.valDivs)))
      tags.add(floatArrayTag(TAG_PROFILE_HUE_SAT_MAP_DATA_1, hsm.data))
      tags.add(longTag(TAG_PROFILE_HUE_SAT_MAP_ENCODING, 0)) // 0 = Linear encoding
    }

    // 50941 - ProfileEmbedPolicy (LONG[1])
    tags.add(longTag(TAG_PROFILE_EMBED_POLICY, profile.profileEmbedPolicy))

    // 50942 - ProfileCopyright (ASCII, null-terminated)
    if (profile.copyright.isNotBlank()) {
      tags.add(asciiTag(TAG_PROFILE_COPYRIGHT, profile.copyright))
    }

    // 50964 - ForwardMatrix1 (SRATIONAL[9], row-major 3x3)
    if (includeForwardMatrix) {
      tags.add(srationalArrayTag(TAG_FORWARD_MATRIX_1, profile.forwardMatrix1))
    }

    // TIFF/DNG spec requires strictly ascending tag ID order within every IFD
    tags.sortBy { it.tag }

    val entryCount = tags.size
    val ifdOffset = 8
    val ifdSize = 2 + entryCount * 12 + 4
    val payloadStart = ifdOffset + ifdSize

    // Pre-calculate exact aligned byte offsets for every out-of-line tag payload
    val valueOrOffsets = IntArray(entryCount)
    val payloadStream = ByteArrayOutputStream()
    var cursor = payloadStart

    for (i in tags.indices) {
      val t = tags[i]
      if (t.data.size <= 4) {
        // Inline inside the 4-byte value field (padded with zeros on the right)
        val padded = ByteArray(4)
        t.data.copyInto(padded, 0, 0, t.data.size)
        valueOrOffsets[i] = ByteBuffer.wrap(padded).order(ByteOrder.LITTLE_ENDIAN).int
      } else {
        // Align payload to 4-byte boundary for strict reader compatibility
        val pad = (4 - (cursor % 4)) % 4
        if (pad > 0) {
          payloadStream.write(ByteArray(pad))
          cursor += pad
        }
        valueOrOffsets[i] = cursor
        payloadStream.write(t.data)
        cursor += t.data.size
      }
    }

    val payloadBytes = payloadStream.toByteArray()
    val totalSize = payloadStart + payloadBytes.size
    val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)

    // TIFF Header (8 bytes)
    out.putShort(TIFF_BYTE_ORDER_LE)  // 0x4949 Little Endian
    out.putShort(headerMagic)         // 42 (0x002A) or optional 0x4352
    out.putInt(ifdOffset)             // First IFD offset = 8

    // IFD0 Entry Count
    out.putShort(entryCount.toShort())

    // IFD0 Entries (12 bytes each)
    for (i in tags.indices) {
      val t = tags[i]
      out.putShort(t.tag.toShort())
      out.putShort(t.type.toShort())
      out.putInt(t.count)
      out.putInt(valueOrOffsets[i])
    }

    // Next IFD Offset (0 = end of chain)
    out.putInt(0)

    // Data payload section
    out.put(payloadBytes)

    return out.array()
  }

  /**
   * Parses back a serialized `.dcp` byte array to verify its header, tag IDs, offsets, and sizes.
   */
  fun inspect(bytes: ByteArray): DcpBinarySummary {
    require(bytes.size >= 14) { "Buffer too small (${bytes.size} bytes)." }
    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val endian = bb.short.toInt() and 0xFFFF
    val magic = bb.short.toInt() and 0xFFFF
    val firstIfd = bb.int
    val entryCount = bb.getShort(firstIfd).toInt() and 0xFFFF

    val entries = ArrayList<DcpTagInfo>(entryCount)
    var pos = firstIfd + 2
    for (i in 0 until entryCount) {
      val tag = bb.getShort(pos).toInt() and 0xFFFF
      val type = bb.getShort(pos + 2).toInt() and 0xFFFF
      val count = bb.getInt(pos + 4)
      val valOrOff = bb.getInt(pos + 8)
      val totalBytes = count * TiffReader.typeByteSize(type)
      entries.add(
        DcpTagInfo(
          tagId = tag,
          name = tagName(tag),
          typeName = typeName(type),
          count = count,
          isInline = totalBytes <= 4,
          offsetOrValue = valOrOff,
        )
      )
      pos += 12
    }

    return DcpBinarySummary(
      byteOrderHex = "0x${endian.toString(16).uppercase()}",
      magic = magic,
      totalBytes = bytes.size,
      firstIfdOffset = firstIfd,
      tags = entries,
    )
  }

  private fun asciiTag(tag: Int, value: String): PendingTag {
    val clean = value.replace('\u0000', ' ')
    val raw = clean.toByteArray(Charsets.US_ASCII)
    val terminated = raw.copyOf(raw.size + 1) // trailing NUL byte
    return PendingTag(tag, TiffReader.TYPE_ASCII, terminated.size, terminated)
  }

  private fun shortTag(tag: Int, value: Int): PendingTag {
    val buf = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort())
    return PendingTag(tag, TiffReader.TYPE_SHORT, 1, buf.array())
  }

  private fun longTag(tag: Int, value: Int): PendingTag {
    val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    return PendingTag(tag, TiffReader.TYPE_LONG, 1, buf.array())
  }

  private fun longArrayTag(tag: Int, values: IntArray): PendingTag {
    val buf = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    for (v in values) buf.putInt(v)
    return PendingTag(tag, TiffReader.TYPE_LONG, values.size, buf.array())
  }

  private fun floatArrayTag(tag: Int, values: FloatArray): PendingTag {
    val buf = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    for (v in values) buf.putFloat(v)
    return PendingTag(tag, TiffReader.TYPE_FLOAT, values.size, buf.array())
  }

  private fun srationalArrayTag(tag: Int, values: DoubleArray): PendingTag {
    require(values.size == 9) { "Expected 9 elements for 3x3 matrix tag $tag, got ${values.size}." }
    val buf = ByteBuffer.allocate(values.size * 8).order(ByteOrder.LITTLE_ENDIAN)
    for (v in values) {
      val clamped = v.coerceIn(-100_000.0, 100_000.0)
      val num = (clamped * RATIONAL_DENOMINATOR).roundToLong().toInt()
      buf.putInt(num)
      buf.putInt(RATIONAL_DENOMINATOR)
    }
    return PendingTag(tag, TiffReader.TYPE_SRATIONAL, values.size, buf.array())
  }

  private fun tagName(tag: Int): String = when (tag) {
    TAG_UNIQUE_CAMERA_MODEL -> "UniqueCameraModel"
    TAG_COLOR_MATRIX_1 -> "ColorMatrix1"
    TAG_CALIBRATION_ILLUMINANT_1 -> "CalibrationIlluminant1"
    TAG_PROFILE_NAME -> "ProfileName"
    TAG_PROFILE_HUE_SAT_MAP_DIMS -> "ProfileHueSatMapDims"
    TAG_PROFILE_HUE_SAT_MAP_DATA_1 -> "ProfileHueSatMapData1"
    TAG_PROFILE_EMBED_POLICY -> "ProfileEmbedPolicy"
    TAG_PROFILE_COPYRIGHT -> "ProfileCopyright"
    TAG_FORWARD_MATRIX_1 -> "ForwardMatrix1"
    TAG_PROFILE_HUE_SAT_MAP_ENCODING -> "ProfileHueSatMapEncoding"
    else -> "Tag $tag"
  }

  private fun typeName(type: Int): String = when (type) {
    TiffReader.TYPE_ASCII -> "ASCII"
    TiffReader.TYPE_SHORT -> "SHORT"
    TiffReader.TYPE_LONG -> "LONG"
    TiffReader.TYPE_SRATIONAL -> "SRATIONAL"
    TiffReader.TYPE_FLOAT -> "FLOAT"
    else -> "TYPE($type)"
  }
}

data class DcpTagInfo(
  val tagId: Int,
  val name: String,
  val typeName: String,
  val count: Int,
  val isInline: Boolean,
  val offsetOrValue: Int,
)

data class DcpBinarySummary(
  val byteOrderHex: String,
  val magic: Int,
  val totalBytes: Int,
  val firstIfdOffset: Int,
  val tags: List<DcpTagInfo>,
)
