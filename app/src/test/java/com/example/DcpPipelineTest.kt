package com.example

import com.example.color.ColorMathEngine
import com.example.dcp.DcpBinaryWriter
import com.example.dng.PatchSampler
import com.example.dng.TiffReader
import com.example.model.ColorCheckerRef
import com.example.model.DcpProfile
import com.example.model.DngMetadata
import com.example.model.HueBand
import com.example.model.HueBandAdjustment
import com.example.model.LinearRgb
import com.example.model.ManualColorTuning
import com.example.model.QuadCorners
import com.example.model.SampledPatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * End-to-end JVM verification of patch sampling, SVD least-squares ColorMatrix1/ForwardMatrix1
 * solving, optional HueSatMap generation, and Adobe DNG-spec binary DCP serialization.
 */
class DcpPipelineTest {

  @Test
  fun fullColorScienceAndDcpBinaryRoundTrip() {
    // Known XYZ (D50) -> simulated camera linear RGB sensitivity matrix
    val xyzToCam = doubleArrayOf(
      1.65, -0.35, -0.18,
      -0.42, 1.38, 0.08,
      0.04, -0.22, 1.05,
    )

    // Render synthetic 4x6 ColorChecker linear RGB buffer (600x400)
    val width = 600
    val height = 400
    val buffer = FloatArray(width * height * 3)
    val refs = ColorCheckerRef.PATCHES

    for (y in 0 until height) {
      val row = (y * 4) / height
      for (x in 0 until width) {
        val col = (x * 6) / width
        val xyz = refs[row * 6 + col].xyzD50
        val cam = ColorMathEngine.applyMatrix3x3(xyzToCam, xyz.x, xyz.y, xyz.z)
        val idx = (y * width + x) * 3
        buffer[idx] = (cam.x * 0.55).coerceIn(0.0, 1.0).toFloat()
        buffer[idx + 1] = (cam.y * 0.55).coerceIn(0.0, 1.0).toFloat()
        buffer[idx + 2] = (cam.z * 0.55).coerceIn(0.0, 1.0).toFloat()
      }
    }

    // Sample full-frame chart with corner pins on exact corners
    val corners = QuadCorners(
      topLeft = com.example.model.PointF2D(0f, 0f),
      topRight = com.example.model.PointF2D(1f, 0f),
      bottomRight = com.example.model.PointF2D(1f, 1f),
      bottomLeft = com.example.model.PointF2D(0f, 1f),
    )
    val sampled: List<SampledPatch> = PatchSampler.samplePatches(width, height, buffer, corners)
    assertEquals(24, sampled.size)

    // Solve profile under D65
    val profile = ColorMathEngine.computeProfile(
      patches = sampled,
      uniqueCameraModel = "Pixel Test Pro",
      profileName = "Pixel Test Pro Calibrated",
      calibrationIlluminant1 = DngMetadata.ILLUMINANT_D65,
      includeHueSatMap = true,
      embedPolicy = DcpProfile.EMBED_POLICY_ALLOW_COPYING,
    )

    // Check near-exact color recovery (synthetic linear camera)
    assertTrue("Expected mean ΔE2000 < 0.5, was ${profile.meanDeltaE}", profile.meanDeltaE < 0.5)

    // Verify ForwardMatrix1 * [1,1,1] == D50_WHITE per Adobe DNG specification
    val fm = profile.forwardMatrix1
    val d50 = ColorCheckerRef.D50_WHITE
    assertEquals(d50.x, fm[0] + fm[1] + fm[2], 1e-4)
    assertEquals(d50.y, fm[3] + fm[4] + fm[5], 1e-4)
    assertEquals(d50.z, fm[6] + fm[7] + fm[8], 1e-4)

    // Serialize to binary .dcp
    val bytes = DcpBinaryWriter.serialize(
      profile = profile,
      includeForwardMatrix = true,
      includeHueSatMap = true,
      headerMagic = DcpBinaryWriter.TIFF_MAGIC_42,
    )

    // Verify exact TIFF header bytes (0x4949 Little Endian, magic 42, IFD0 offset 8)
    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    assertEquals(0x49.toByte(), bytes[0])
    assertEquals(0x49.toByte(), bytes[1])
    assertEquals(42, bb.getShort(2).toInt() and 0xFFFF)
    assertEquals(8, bb.getInt(4))

    // Verify ascending tag IDs via binary inspector
    val summary = DcpBinaryWriter.inspect(bytes)
    val tagIds = summary.tags.map { it.tagId }
    assertEquals(tagIds.sorted(), tagIds)
    assertTrue(tagIds.contains(50708))
    assertTrue(tagIds.contains(50721))
    assertTrue(tagIds.contains(50778))
    assertTrue(tagIds.contains(50936))
    assertTrue(tagIds.contains(50937))
    assertTrue(tagIds.contains(50938))
    assertTrue(tagIds.contains(50941))
    assertTrue(tagIds.contains(50964))

    // Round-trip parse through TiffReader
    val reader = TiffReader(bytes)
    val ifd = reader.ifds.first()
    assertEquals("Pixel Test Pro", ifd.getAscii(50708))
    assertEquals("Pixel Test Pro Calibrated", ifd.getAscii(50936))
    assertEquals(DngMetadata.ILLUMINANT_D65, ifd.getInt(50778))
    assertEquals(DcpProfile.EMBED_POLICY_ALLOW_COPYING, ifd.getInt(50941))
    val cm1Read = ifd.getDoubles(50721)
    assertNotNull(cm1Read)
    assertEquals(9, cm1Read!!.size)
    for (i in 0 until 9) {
      assertEquals(profile.colorMatrix1[i], cm1Read[i], 2e-4)
    }

    val dims = ifd.getInts(50937)
    assertNotNull(dims)
    assertEquals(36, dims!![0])
    assertEquals(12, dims[1])
    assertEquals(1, dims[2])
  }

  @Test
  fun patchSamplerExtractsExactCenterMedianIgnoringBorderGlare() {
    val width = 120
    val height = 80
    val buffer = FloatArray(width * height * 3)

    for (y in 0 until height) {
      val py = y % 20
      for (x in 0 until width) {
        val px = x % 20
        val idx = (y * width + x) * 3
        // Put glaring white border pixels around each 20x20 patch
        val isBorder = px < 3 || px >= 17 || py < 3 || py >= 17
        val valRgb = if (isBorder) 1.0f else 0.25f
        buffer[idx] = valRgb
        buffer[idx + 1] = valRgb * 0.8f
        buffer[idx + 2] = valRgb * 0.6f
      }
    }

    val sampled = PatchSampler.samplePatches(
      width = width,
      height = height,
      linearRgb = buffer,
      corners = QuadCorners(
        topLeft = com.example.model.PointF2D(0f, 0f),
        topRight = com.example.model.PointF2D(1f, 0f),
        bottomRight = com.example.model.PointF2D(1f, 1f),
        bottomLeft = com.example.model.PointF2D(0f, 1f),
      ),
    )

    val p0 = sampled[0].linearRgb
    assertEquals(LinearRgb(0.25, 0.20, 0.15).r, p0.r, 1e-3)
    assertEquals(LinearRgb(0.25, 0.20, 0.15).g, p0.g, 1e-3)
    assertEquals(LinearRgb(0.25, 0.20, 0.15).b, p0.b, 1e-3)
  }

  @Test
  fun manualColorTuningNeutralizesGreenAndPopsRedInSerializedDcp() {
    val refs = ColorCheckerRef.PATCHES
    val sampled = refs.map { ref ->
      SampledPatch(
        index = ref.index,
        row = ref.row,
        col = ref.col,
        name = ref.name,
        linearRgb = LinearRgb(ref.xyzD50.x * 0.6, ref.xyzD50.y * 0.6, ref.xyzD50.z * 0.6),
        stdDev = LinearRgb(0.0, 0.0, 0.0),
        sampleCount = 64,
      )
    }

    val manual = ManualColorTuning()
      .withBandAdjustment(HueBand.GREEN, HueBandAdjustment.NEUTRAL)
      .withBandAdjustment(HueBand.RED, HueBandAdjustment(saturation = 1.6f))

    val profile = ColorMathEngine.computeProfile(
      patches = sampled,
      uniqueCameraModel = "Test Cam",
      profileName = "Pop Red Mono Green",
      calibrationIlluminant1 = DngMetadata.ILLUMINANT_D65,
      includeHueSatMap = false, // Verify manual edits still force HueSatMap emission
      manualTuning = manual,
    )

    val hsm = profile.hueSatMap1
    assertNotNull(hsm)
    hsm!!

    // Check neutral axis lock (sat == 0) across all hue slices
    for (hi in 0 until hsm.hueDivs) {
      val idx = hi * hsm.satDivs * 3
      assertEquals(0f, hsm.data[idx], 1e-6f)
      assertEquals(1f, hsm.data[idx + 1], 1e-6f)
      assertEquals(1f, hsm.data[idx + 2], 1e-6f)
    }

    // Green slice (~120 deg -> hueIdx 12) at full sat should be strongly desaturated (~0.0)
    val greenSatScale = hsm.data[(12 * hsm.satDivs + (hsm.satDivs - 1)) * 3 + 1]
    assertTrue("Expected green satScale near 0.0, got $greenSatScale", greenSatScale < 0.05f)

    // Red slice (~10 deg -> hueIdx 1) at full sat should be boosted (~1.6)
    val redSatScale = hsm.data[(1 * hsm.satDivs + (hsm.satDivs - 1)) * 3 + 1]
    assertTrue("Expected red satScale > 1.45, got $redSatScale", redSatScale > 1.45f)

    // Verify HueSatMap tags are written into binary .dcp
    val bytes = DcpBinaryWriter.serialize(
      profile = profile,
      includeForwardMatrix = true,
      includeHueSatMap = true,
    )
    val summary = DcpBinaryWriter.inspect(bytes)
    val tagIds = summary.tags.map { it.tagId }
    assertTrue(tagIds.contains(DcpBinaryWriter.TAG_PROFILE_HUE_SAT_MAP_DIMS))
    assertTrue(tagIds.contains(DcpBinaryWriter.TAG_PROFILE_HUE_SAT_MAP_DATA_1))
  }
}
