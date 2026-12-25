package com.example.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.color.ColorMathEngine
import com.example.dcp.DcpBinarySummary
import com.example.dcp.DcpBinaryWriter
import com.example.dng.DngRawReader
import com.example.dng.PatchSampler
import com.example.model.ColorTuningMode
import com.example.model.DcpProfile
import com.example.model.DngImageData
import com.example.model.DngMetadata
import com.example.model.HueBand
import com.example.model.HueBandAdjustment
import com.example.model.ManualColorTuning
import com.example.model.PointF2D
import com.example.model.QuadCorners
import com.example.model.SampledPatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ProfilerStep(val index: Int) {
  IMPORT(0),
  ALIGN(1),
  INSPECT(2),
}

data class ProfilerUiState(
  val step: ProfilerStep = ProfilerStep.IMPORT,
  val isLoading: Boolean = false,
  val loadingMessage: String = "",
  val errorMessage: String? = null,
  val exportSuccessMessage: String? = null,
  val dngImage: DngImageData? = null,
  val corners: QuadCorners = QuadCorners(),
  val sampledPatches: List<SampledPatch> = emptyList(),
  val profileName: String = "",
  val uniqueCameraModel: String = "",
  val calibrationIlluminant: Int = DngMetadata.ILLUMINANT_D65,
  val includeHueSatMap: Boolean = true,
  val includeForwardMatrix: Boolean = true,
  val useLegacyCrMagic: Boolean = false,
  val embedPolicy: Int = DcpProfile.EMBED_POLICY_ALLOW_COPYING,
  val colorTuningMode: ColorTuningMode = ColorTuningMode.AUTO,
  val manualTuning: ManualColorTuning = ManualColorTuning(),
  val selectedHueBand: HueBand = HueBand.RED,
  val computedProfile: DcpProfile? = null,
  val serializedBytes: ByteArray? = null,
  val binarySummary: DcpBinarySummary? = null,
) {
  val isManualLookActive: Boolean
    get() = colorTuningMode == ColorTuningMode.MANUAL && manualTuning.hasAdjustments
}

class ProfilerViewModel : ViewModel() {

  private val _uiState = MutableStateFlow(ProfilerUiState())
  val uiState: StateFlow<ProfilerUiState> = _uiState.asStateFlow()

  fun importDng(context: Context, uri: Uri) {
    val appContext = context.applicationContext
    _uiState.update {
      it.copy(
        isLoading = true,
        loadingMessage = "Decoding linear DNG buffer…",
        errorMessage = null,
        exportSuccessMessage = null,
      )
    }

    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        DngRawReader.readFromUri(appContext, uri)
      }

      result.fold(
        onSuccess = { data ->
          val cleanModel = data.metadata.uniqueCameraModel.ifBlank { "Unknown Camera" }
          val defaultName = "$cleanModel ColorChecker"
          _uiState.update {
            it.copy(
              isLoading = false,
              loadingMessage = "",
              dngImage = data,
              corners = QuadCorners(),
              sampledPatches = emptyList(),
              computedProfile = null,
              serializedBytes = null,
              binarySummary = null,
              uniqueCameraModel = cleanModel,
              profileName = defaultName,
              calibrationIlluminant = data.metadata.calibrationIlluminant1.takeIf { tag ->
                tag == DngMetadata.ILLUMINANT_D50 ||
                  tag == DngMetadata.ILLUMINANT_D65 ||
                  tag == DngMetadata.ILLUMINANT_STD_A
              } ?: DngMetadata.ILLUMINANT_D65,
              step = ProfilerStep.ALIGN,
            )
          }
        },
        onFailure = { error ->
          _uiState.update {
            it.copy(
              isLoading = false,
              loadingMessage = "",
              errorMessage = error.message ?: "Failed to decode DNG file.",
            )
          }
        },
      )
    }
  }

  fun updateCorner(cornerIndex: Int, normalizedPoint: PointF2D) {
    val clamped = PointF2D(
      x = normalizedPoint.x.coerceIn(0.01f, 0.99f),
      y = normalizedPoint.y.coerceIn(0.01f, 0.99f),
    )
    _uiState.update { state ->
      val updated = when (cornerIndex) {
        0 -> state.corners.copy(topLeft = clamped)
        1 -> state.corners.copy(topRight = clamped)
        2 -> state.corners.copy(bottomRight = clamped)
        3 -> state.corners.copy(bottomLeft = clamped)
        else -> state.corners
      }
      state.copy(corners = updated)
    }
  }

  fun resetCorners() {
    _uiState.update { it.copy(corners = QuadCorners()) }
  }

  fun sampleAndSolve() {
    val snapshot = _uiState.value
    val image = snapshot.dngImage ?: return

    _uiState.update {
      it.copy(
        isLoading = true,
        loadingMessage = "Sampling 24 patches & solving ColorMatrix1…",
        errorMessage = null,
      )
    }

    viewModelScope.launch {
      val result = withContext(Dispatchers.Default) {
        runCatching {
          val patches = PatchSampler.samplePatches(image, snapshot.corners)
          val activeManual = if (snapshot.colorTuningMode == ColorTuningMode.MANUAL) {
            snapshot.manualTuning
          } else {
            null
          }
          val profile = ColorMathEngine.computeProfile(
            patches = patches,
            uniqueCameraModel = snapshot.uniqueCameraModel,
            profileName = snapshot.profileName,
            calibrationIlluminant1 = snapshot.calibrationIlluminant,
            includeHueSatMap = snapshot.includeHueSatMap,
            asShotNeutralHint = image.metadata.asShotNeutral,
            embedPolicy = snapshot.embedPolicy,
            manualTuning = activeManual,
          )
          val magic = if (snapshot.useLegacyCrMagic) {
            DcpBinaryWriter.DCP_MAGIC_CR
          } else {
            DcpBinaryWriter.TIFF_MAGIC_42
          }
          val emitHueSatMap = snapshot.includeHueSatMap || (activeManual?.hasAdjustments == true)
          val bytes = DcpBinaryWriter.serialize(
            profile = profile,
            includeForwardMatrix = snapshot.includeForwardMatrix,
            includeHueSatMap = emitHueSatMap,
            headerMagic = magic,
          )
          val summary = DcpBinaryWriter.inspect(bytes)
          Triple(patches, profile, bytes to summary)
        }
      }

      result.fold(
        onSuccess = { (patches, profile, binaryPair) ->
          _uiState.update {
            it.copy(
              isLoading = false,
              loadingMessage = "",
              sampledPatches = patches,
              computedProfile = profile,
              serializedBytes = binaryPair.first,
              binarySummary = binaryPair.second,
              step = ProfilerStep.INSPECT,
            )
          }
        },
        onFailure = { error ->
          _uiState.update {
            it.copy(
              isLoading = false,
              loadingMessage = "",
              errorMessage = error.message ?: "Failed to solve color profile.",
            )
          }
        },
      )
    }
  }

  fun updateProfileName(name: String) {
    _uiState.update { it.copy(profileName = name) }
    recomputeIfAvailable()
  }

  fun updateCameraModel(model: String) {
    _uiState.update { it.copy(uniqueCameraModel = model) }
    recomputeIfAvailable()
  }

  fun updateIlluminant(illuminant: Int) {
    _uiState.update { it.copy(calibrationIlluminant = illuminant) }
    recomputeIfAvailable()
  }

  fun updateIncludeHueSatMap(enabled: Boolean) {
    _uiState.update { it.copy(includeHueSatMap = enabled) }
    recomputeIfAvailable()
  }

  fun updateIncludeForwardMatrix(enabled: Boolean) {
    _uiState.update { it.copy(includeForwardMatrix = enabled) }
    recomputeIfAvailable()
  }

  fun updateUseLegacyCrMagic(enabled: Boolean) {
    _uiState.update { it.copy(useLegacyCrMagic = enabled) }
    reserializeOnly()
  }

  fun updateEmbedPolicy(policy: Int) {
    _uiState.update { it.copy(embedPolicy = policy) }
    recomputeIfAvailable()
  }

  fun updateColorTuningMode(mode: ColorTuningMode) {
    _uiState.update { it.copy(colorTuningMode = mode) }
    recomputeIfAvailable()
  }

  fun selectHueBand(band: HueBand) {
    _uiState.update { it.copy(selectedHueBand = band) }
  }

  fun updateGlobalSaturation(value: Float) {
    _uiState.update {
      it.copy(
        colorTuningMode = ColorTuningMode.MANUAL,
        manualTuning = it.manualTuning.copy(globalSaturation = value.coerceIn(0.0f, 1.8f)),
      )
    }
    recomputeIfAvailable()
  }

  fun updateBandAdjustment(band: HueBand, adjustment: HueBandAdjustment) {
    _uiState.update {
      it.copy(
        colorTuningMode = ColorTuningMode.MANUAL,
        manualTuning = it.manualTuning.withBandAdjustment(band, adjustment),
      )
    }
    recomputeIfAvailable()
  }

  fun resetAllManualTuning() {
    _uiState.update { it.copy(manualTuning = ManualColorTuning()) }
    recomputeIfAvailable()
  }

  private fun recomputeIfAvailable() {
    val snapshot = _uiState.value
    val patches = snapshot.sampledPatches
    if (patches.size != 24 || snapshot.step != ProfilerStep.INSPECT) return

    viewModelScope.launch {
      val result = withContext(Dispatchers.Default) {
        runCatching {
          val activeManual = if (snapshot.colorTuningMode == ColorTuningMode.MANUAL) {
            snapshot.manualTuning
          } else {
            null
          }
          val profile = ColorMathEngine.computeProfile(
            patches = patches,
            uniqueCameraModel = snapshot.uniqueCameraModel,
            profileName = snapshot.profileName,
            calibrationIlluminant1 = snapshot.calibrationIlluminant,
            includeHueSatMap = snapshot.includeHueSatMap,
            asShotNeutralHint = snapshot.dngImage?.metadata?.asShotNeutral,
            embedPolicy = snapshot.embedPolicy,
            manualTuning = activeManual,
          )
          val magic = if (snapshot.useLegacyCrMagic) {
            DcpBinaryWriter.DCP_MAGIC_CR
          } else {
            DcpBinaryWriter.TIFF_MAGIC_42
          }
          val emitHueSatMap = snapshot.includeHueSatMap || (activeManual?.hasAdjustments == true)
          val bytes = DcpBinaryWriter.serialize(
            profile = profile,
            includeForwardMatrix = snapshot.includeForwardMatrix,
            includeHueSatMap = emitHueSatMap,
            headerMagic = magic,
          )
          Triple(profile, bytes, DcpBinaryWriter.inspect(bytes))
        }
      }

      result.onSuccess { (profile, bytes, summary) ->
        _uiState.update {
          it.copy(
            computedProfile = profile,
            serializedBytes = bytes,
            binarySummary = summary,
          )
        }
      }
    }
  }

  private fun reserializeOnly() {
    val snapshot = _uiState.value
    val profile = snapshot.computedProfile ?: return
    val magic = if (snapshot.useLegacyCrMagic) {
      DcpBinaryWriter.DCP_MAGIC_CR
    } else {
      DcpBinaryWriter.TIFF_MAGIC_42
    }
    val emitHueSatMap = snapshot.includeHueSatMap || snapshot.isManualLookActive
    val bytes = DcpBinaryWriter.serialize(
      profile = profile,
      includeForwardMatrix = snapshot.includeForwardMatrix,
      includeHueSatMap = emitHueSatMap,
      headerMagic = magic,
    )
    _uiState.update {
      it.copy(
        serializedBytes = bytes,
        binarySummary = DcpBinaryWriter.inspect(bytes),
      )
    }
  }

  fun exportDcp(context: Context, uri: Uri) {
    val bytes = _uiState.value.serializedBytes ?: return
    val appContext = context.applicationContext

    _uiState.update {
      it.copy(
        isLoading = true,
        loadingMessage = "Writing binary .dcp file…",
        errorMessage = null,
        exportSuccessMessage = null,
      )
    }

    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        runCatching {
          appContext.contentResolver.openOutputStream(uri)?.use { stream ->
            stream.write(bytes)
            stream.flush()
          } ?: throw IllegalStateException("Unable to open destination file for writing.")
        }
      }

      result.fold(
        onSuccess = {
          _uiState.update {
            it.copy(
              isLoading = false,
              loadingMessage = "",
              exportSuccessMessage = "Saved ${bytes.size} bytes as a valid binary .dcp profile.",
            )
          }
        },
        onFailure = { error ->
          _uiState.update {
            it.copy(
              isLoading = false,
              loadingMessage = "",
              errorMessage = error.message ?: "Export failed.",
            )
          }
        },
      )
    }
  }

  fun suggestedFileName(): String {
    val raw = _uiState.value.profileName.ifBlank { "camera_profile" }
    val safe = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('_').ifBlank { "camera_profile" }
    return "$safe.dcp"
  }

  fun goToStep(step: ProfilerStep) {
    _uiState.update { state ->
      val allowed = when (step) {
        ProfilerStep.IMPORT -> true
        ProfilerStep.ALIGN -> state.dngImage != null
        ProfilerStep.INSPECT -> state.computedProfile != null
      }
      if (allowed) state.copy(step = step) else state
    }
  }

  fun clearError() {
    _uiState.update { it.copy(errorMessage = null) }
  }

  fun clearExportMessage() {
    _uiState.update { it.copy(exportSuccessMessage = null) }
  }
}
