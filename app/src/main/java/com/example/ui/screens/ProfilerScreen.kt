package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.color.ColorMathEngine
import com.example.model.ColorCheckerRef
import com.example.model.ColorTuningMode
import com.example.model.DcpProfile
import com.example.model.DngMetadata
import com.example.model.HueBand
import com.example.model.HueBandAdjustment
import com.example.ui.components.BinaryStructureCard
import com.example.ui.components.ColorTuningCard
import com.example.ui.components.CornerPinOverlay
import com.example.ui.components.DeltaESummaryBanner
import com.example.ui.components.MatrixCard
import com.example.ui.components.PatchComparisonGrid
import com.example.ui.components.StepProgressRail
import com.example.viewmodel.ProfilerStep
import com.example.viewmodel.ProfilerUiState
import com.example.viewmodel.ProfilerViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilerScreen(
  viewModel: ProfilerViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current

  val openDngLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      viewModel.importDng(context, uri)
    }
  }

  val saveDcpLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
  ) { uri ->
    if (uri != null) {
      viewModel.exportDcp(context, uri)
    }
  }

  // Handle system back navigation across steps cleanly
  BackHandler(enabled = uiState.step != ProfilerStep.IMPORT) {
    when (uiState.step) {
      ProfilerStep.ALIGN -> viewModel.goToStep(ProfilerStep.IMPORT)
      ProfilerStep.INSPECT -> viewModel.goToStep(ProfilerStep.ALIGN)
      ProfilerStep.IMPORT -> Unit
    }
  }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      Column {
        TopAppBar(
          title = {
            Column {
              Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              uiState.dngImage?.let { img ->
                Text(
                  text = img.fileName,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          },
          navigationIcon = {
            if (uiState.step != ProfilerStep.IMPORT) {
              IconButton(
                onClick = {
                  val target = if (uiState.step == ProfilerStep.INSPECT) ProfilerStep.ALIGN else ProfilerStep.IMPORT
                  viewModel.goToStep(target)
                },
                modifier = Modifier.testTag("top_back_button"),
              ) {
                Icon(
                  imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                  contentDescription = stringResource(R.string.cd_back),
                )
              }
            }
          },
          actions = {
            if (uiState.step != ProfilerStep.IMPORT) {
              IconButton(
                onClick = { openDngLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier.testTag("open_another_dng_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.FileOpen,
                  contentDescription = stringResource(R.string.action_new_capture),
                  tint = MaterialTheme.colorScheme.primary,
                )
              }
            }
          },
          colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
          ),
        )
        StepProgressRail(
          currentStep = uiState.step,
          canAlign = uiState.dngImage != null,
          canInspect = uiState.computedProfile != null,
          onSelectStep = viewModel::goToStep,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        // Inline status banners
        AnimatedVisibility(visible = uiState.errorMessage != null) {
          uiState.errorMessage?.let { msg ->
            StatusBanner(
              message = msg,
              isError = true,
              onDismiss = viewModel::clearError,
            )
          }
        }
        AnimatedVisibility(visible = uiState.exportSuccessMessage != null) {
          uiState.exportSuccessMessage?.let { msg ->
            StatusBanner(
              message = msg,
              isError = false,
              onDismiss = viewModel::clearExportMessage,
            )
          }
        }

        AnimatedContent(
          targetState = uiState.step,
          transitionSpec = { fadeIn() togetherWith fadeOut() },
          label = "profiler_step_content",
          modifier = Modifier.weight(1f),
        ) { step ->
          when (step) {
            ProfilerStep.IMPORT -> ImportStepContent(
              onImportClick = { openDngLauncher.launch(arrayOf("*/*")) },
            )
            ProfilerStep.ALIGN -> AlignStepContent(
              uiState = uiState,
              onCornerMoved = viewModel::updateCorner,
              onResetCorners = viewModel::resetCorners,
              onSampleAndSolve = viewModel::sampleAndSolve,
            )
            ProfilerStep.INSPECT -> InspectStepContent(
              uiState = uiState,
              onProfileNameChange = viewModel::updateProfileName,
              onCameraModelChange = viewModel::updateCameraModel,
              onIlluminantChange = viewModel::updateIlluminant,
              onHueSatMapToggle = viewModel::updateIncludeHueSatMap,
              onForwardMatrixToggle = viewModel::updateIncludeForwardMatrix,
              onLegacyMagicToggle = viewModel::updateUseLegacyCrMagic,
              onEmbedPolicyChange = viewModel::updateEmbedPolicy,
              onTuningModeChange = viewModel::updateColorTuningMode,
              onSelectHueBand = viewModel::selectHueBand,
              onGlobalSaturationChange = viewModel::updateGlobalSaturation,
              onBandAdjustmentChange = viewModel::updateBandAdjustment,
              onResetAllTuning = viewModel::resetAllManualTuning,
              onExportClick = { saveDcpLauncher.launch(viewModel.suggestedFileName()) },
            )
          }
        }
      }

      // Blocking progress overlay during decoding or SVD matrix computation
      if (uiState.isLoading) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.78f)),
          contentAlignment = Alignment.Center,
        ) {
          Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          ) {
            Column(
              modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
              Text(
                text = uiState.loadingMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ImportStepContent(
  onImportClick: () -> Unit,
) {
  val accentSurface = MaterialTheme.colorScheme.surfaceContainerLow
  val bg = MaterialTheme.colorScheme.background

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(listOf(accentSurface.copy(alpha = 0.55f), bg)),
      ),
    contentAlignment = Alignment.TopCenter,
  ) {
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .widthIn(max = 600.dp),
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
      verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      item {
        ColorCheckerHeroCard()
      }

      item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = stringResource(R.string.hero_title),
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground,
          )
          Text(
            text = stringResource(R.string.hero_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      item {
        Button(
          onClick = onImportClick,
          modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("import_dng_button"),
          shape = RoundedCornerShape(14.dp),
        ) {
          Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(modifier = Modifier.size(10.dp))
          Text(
            text = stringResource(R.string.action_import_dng),
            style = MaterialTheme.typography.labelLarge,
          )
        }
      }

      item {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          shape = RoundedCornerShape(16.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text(
              text = "Pipeline Specifications",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
            SpecRow("Input", "Uncompressed LinearRaw (34892), RGB (2), or Bayer CFA (32803)")
            SpecRow("Bit Depth", "8 / 10 / 12 / 14 / 16-bit integer & 32-bit float (Strip/Tile)")
            SpecRow("Sampling", "8-DOF homography quad, center 50% median linear RGB")
            SpecRow("Solver", "SVD least-squares ForwardMatrix1 + Bradford ColorMatrix1")
            SpecRow("Output", "Binary TIFF .dcp (0x4949, magic 42, Tags 50708–50964)")
          }
        }
      }
    }
  }
}

@Composable
private fun ColorCheckerHeroCard() {
  val refColors = remember {
    ColorCheckerRef.PATCHES.map { Color(ColorMathEngine.xyzD50ToSrgbInt(it.xyzD50)) }
  }
  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .height(176.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLowest,
    shape = RoundedCornerShape(20.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
  ) {
    Canvas(modifier = Modifier.fillMaxSize().padding(14.dp)) {
      val gap = 6.dp.toPx()
      val cols = 6
      val rows = 4
      val cellW = (size.width - gap * (cols - 1)) / cols
      val cellH = (size.height - gap * (rows - 1)) / rows
      val radius = CornerRadius(4.dp.toPx(), 4.dp.toPx())

      for (r in 0 until rows) {
        for (c in 0 until cols) {
          val idx = r * cols + c
          drawRoundRect(
            color = refColors[idx],
            topLeft = Offset(c * (cellW + gap), r * (cellH + gap)),
            size = Size(cellW, cellH),
            cornerRadius = radius,
          )
        }
      }
    }
  }
}

@Composable
private fun SpecRow(label: String, detail: String) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.widthIn(min = 72.dp),
    )
    Text(
      text = detail,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun AlignStepContent(
  uiState: ProfilerUiState,
  onCornerMoved: (Int, com.example.model.PointF2D) -> Unit,
  onResetCorners: () -> Unit,
  onSampleAndSolve: () -> Unit,
) {
  val image = uiState.dngImage ?: return
  val meta = image.metadata

  Column(modifier = Modifier.fillMaxSize()) {
    // Metadata strip
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = meta.uniqueCameraModel,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "${meta.photometricLabel} · ${meta.rawWidth}×${meta.rawHeight} · " +
            "Blk ${formatVal(meta.blackLevel.firstOrNull() ?: 0.0)} / " +
            "Wht ${formatVal(meta.whiteLevel.firstOrNull() ?: 65535.0)}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(
        imageVector = Icons.Outlined.GridOn,
        contentDescription = stringResource(R.string.cd_rotate_hint),
        tint = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.size(18.dp),
      )
    }

    if (image.warnings.isNotEmpty()) {
      Text(
        text = image.warnings.joinToString(" "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
      )
    }

    // Maximized interactive corner-pin overlay
    CornerPinOverlay(
      bitmap = image.previewBitmap,
      corners = uiState.corners,
      onCornerMoved = onCornerMoved,
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
    )

    // Instruction + action bar
    Surface(
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 2.dp,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = stringResource(R.string.align_instruction),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          OutlinedButton(
            onClick = onResetCorners,
            modifier = Modifier
              .height(50.dp)
              .testTag("reset_grid_button"),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(6.dp))
            Text(stringResource(R.string.action_reset_grid))
          }
          Button(
            onClick = onSampleAndSolve,
            modifier = Modifier
              .weight(1f)
              .height(50.dp)
              .testTag("solve_profile_button"),
            shape = RoundedCornerShape(12.dp),
          ) {
            Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(8.dp))
            Text(stringResource(R.string.action_solve_profile))
          }
        }
      }
    }
  }
}

@Composable
private fun InspectStepContent(
  uiState: ProfilerUiState,
  onProfileNameChange: (String) -> Unit,
  onCameraModelChange: (String) -> Unit,
  onIlluminantChange: (Int) -> Unit,
  onHueSatMapToggle: (Boolean) -> Unit,
  onForwardMatrixToggle: (Boolean) -> Unit,
  onLegacyMagicToggle: (Boolean) -> Unit,
  onEmbedPolicyChange: (Int) -> Unit,
  onTuningModeChange: (ColorTuningMode) -> Unit,
  onSelectHueBand: (HueBand) -> Unit,
  onGlobalSaturationChange: (Float) -> Unit,
  onBandAdjustmentChange: (HueBand, HueBandAdjustment) -> Unit,
  onResetAllTuning: () -> Unit,
  onExportClick: () -> Unit,
) {
  val profile = uiState.computedProfile ?: return
  var selectedPatch by remember { mutableStateOf<Int?>(0) }

  Column(modifier = Modifier.fillMaxSize()) {
    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
      val isWide = maxWidth >= 800.dp

      if (isWide) {
        Row(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            item {
              DeltaESummaryBanner(
                profile = profile,
                isManualLookActive = uiState.isManualLookActive,
              )
            }
            item {
              PatchComparisonGrid(
                errors = profile.patchErrors,
                selectedPatchIndex = selectedPatch,
                onSelectPatch = { selectedPatch = it },
              )
            }
            item {
              ColorTuningCard(
                mode = uiState.colorTuningMode,
                manualTuning = uiState.manualTuning,
                selectedBand = uiState.selectedHueBand,
                onModeChange = onTuningModeChange,
                onSelectBand = onSelectHueBand,
                onGlobalSaturationChange = onGlobalSaturationChange,
                onBandAdjustmentChange = onBandAdjustmentChange,
                onResetAll = onResetAllTuning,
              )
            }
          }
          LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            item {
              ProfileSettingsCard(
                uiState = uiState,
                onProfileNameChange = onProfileNameChange,
                onCameraModelChange = onCameraModelChange,
                onIlluminantChange = onIlluminantChange,
                onHueSatMapToggle = onHueSatMapToggle,
                onForwardMatrixToggle = onForwardMatrixToggle,
                onLegacyMagicToggle = onLegacyMagicToggle,
                onEmbedPolicyChange = onEmbedPolicyChange,
              )
            }
            item {
              MatrixCard(
                title = "ColorMatrix1",
                tagLabel = "TAG 50721 · SRATIONAL[9]",
                subtitle = "XYZ (${ColorCheckerRef.illuminantLabel(profile.calibrationIlluminant1)}) → Camera RGB",
                matrix = profile.colorMatrix1,
              )
            }
            if (uiState.includeForwardMatrix) {
              item {
                MatrixCard(
                  title = "ForwardMatrix1",
                  tagLabel = "TAG 50964 · SRATIONAL[9]",
                  subtitle = "White-balanced Camera RGB → CIE XYZ (D50)",
                  matrix = profile.forwardMatrix1,
                )
              }
            }
            uiState.binarySummary?.let { summary ->
              item { BinaryStructureCard(summary) }
            }
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 640.dp),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          item {
            DeltaESummaryBanner(
              profile = profile,
              isManualLookActive = uiState.isManualLookActive,
            )
          }
          item {
            PatchComparisonGrid(
              errors = profile.patchErrors,
              selectedPatchIndex = selectedPatch,
              onSelectPatch = { selectedPatch = it },
            )
          }
          item {
            ColorTuningCard(
              mode = uiState.colorTuningMode,
              manualTuning = uiState.manualTuning,
              selectedBand = uiState.selectedHueBand,
              onModeChange = onTuningModeChange,
              onSelectBand = onSelectHueBand,
              onGlobalSaturationChange = onGlobalSaturationChange,
              onBandAdjustmentChange = onBandAdjustmentChange,
              onResetAll = onResetAllTuning,
            )
          }
          item {
            ProfileSettingsCard(
              uiState = uiState,
              onProfileNameChange = onProfileNameChange,
              onCameraModelChange = onCameraModelChange,
              onIlluminantChange = onIlluminantChange,
              onHueSatMapToggle = onHueSatMapToggle,
              onForwardMatrixToggle = onForwardMatrixToggle,
              onLegacyMagicToggle = onLegacyMagicToggle,
              onEmbedPolicyChange = onEmbedPolicyChange,
            )
          }
          item {
            MatrixCard(
              title = "ColorMatrix1",
              tagLabel = "TAG 50721",
              subtitle = "XYZ (${ColorCheckerRef.illuminantLabel(profile.calibrationIlluminant1)}) → Camera RGB",
              matrix = profile.colorMatrix1,
            )
          }
          if (uiState.includeForwardMatrix) {
            item {
              MatrixCard(
                title = "ForwardMatrix1",
                tagLabel = "TAG 50964",
                subtitle = "White-balanced Camera RGB → CIE XYZ (D50)",
                matrix = profile.forwardMatrix1,
              )
            }
          }
          uiState.binarySummary?.let { summary ->
            item { BinaryStructureCard(summary) }
          }
        }
      }
    }

    // Sticky export bar
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = 16.dp, vertical = 12.dp),
      ) {
        Button(
          onClick = onExportClick,
          modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("export_dcp_button"),
          shape = RoundedCornerShape(14.dp),
        ) {
          Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(modifier = Modifier.size(8.dp))
          Text(
            text = stringResource(R.string.action_export_dcp) +
              (uiState.serializedBytes?.let { " (${it.size} B)" } ?: ""),
            style = MaterialTheme.typography.labelLarge,
          )
        }
      }
    }
  }
}

@Composable
private fun ProfileSettingsCard(
  uiState: ProfilerUiState,
  onProfileNameChange: (String) -> Unit,
  onCameraModelChange: (String) -> Unit,
  onIlluminantChange: (Int) -> Unit,
  onHueSatMapToggle: (Boolean) -> Unit,
  onForwardMatrixToggle: (Boolean) -> Unit,
  onLegacyMagicToggle: (Boolean) -> Unit,
  onEmbedPolicyChange: (Int) -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        text = "DCP Profile Metadata",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )

      OutlinedTextField(
        value = uiState.profileName,
        onValueChange = onProfileNameChange,
        label = { Text("ProfileName (Tag 50936)") },
        singleLine = true,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("profile_name_input"),
      )

      OutlinedTextField(
        value = uiState.uniqueCameraModel,
        onValueChange = onCameraModelChange,
        label = { Text("UniqueCameraModel (Tag 50708)") },
        singleLine = true,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("camera_model_input"),
      )

      Text(
        text = "CalibrationIlluminant1 (Tag 50778)",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
          DngMetadata.ILLUMINANT_D65 to "D65",
          DngMetadata.ILLUMINANT_D50 to "D50",
          DngMetadata.ILLUMINANT_STD_A to "Std A",
        ).forEach { (tag, label) ->
          FilterChip(
            selected = uiState.calibrationIlluminant == tag,
            onClick = { onIlluminantChange(tag) },
            label = { Text(label) },
          )
        }
      }

      Text(
        text = "ProfileEmbedPolicy (Tag 50941)",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
          DcpProfile.EMBED_POLICY_ALLOW_COPYING to "Allow (0)",
          DcpProfile.EMBED_POLICY_EMBED_IF_USED to "If Used (1)",
          DcpProfile.EMBED_POLICY_NEVER_EMBED to "Never (2)",
        ).forEach { (policy, label) ->
          FilterChip(
            selected = uiState.embedPolicy == policy,
            onClick = { onEmbedPolicyChange(policy) },
            label = { Text(label) },
          )
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      SettingToggleRow(
        title = "Auto HueSatMap Calibration",
        subtitle = if (uiState.isManualLookActive) {
          "Manual tuning also active in Tags 50937/50938"
        } else {
          "Tags 50937/50938 residual correction in ProPhoto RGB"
        },
        checked = uiState.includeHueSatMap,
        onCheckedChange = onHueSatMapToggle,
        tag = "toggle_huesatmap",
      )
      SettingToggleRow(
        title = "Include ForwardMatrix1",
        subtitle = "Tag 50964 D50 white-point normalized",
        checked = uiState.includeForwardMatrix,
        onCheckedChange = onForwardMatrixToggle,
        tag = "toggle_forward_matrix",
      )
      SettingToggleRow(
        title = "Use legacy ACR magic (0x4352)",
        subtitle = "Off = TIFF magic 42; On = \"CR\" header",
        checked = uiState.useLegacyCrMagic,
        onCheckedChange = onLegacyMagicToggle,
        tag = "toggle_legacy_magic",
      )
    }
  }
}

@Composable
private fun SettingToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  tag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
      Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(tag),
    )
  }
}

@Composable
private fun StatusBanner(
  message: String,
  isError: Boolean,
  onDismiss: () -> Unit,
) {
  val bg = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer
  val fg = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .background(bg)
      .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = if (isError) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle,
      contentDescription = null,
      tint = fg,
      modifier = Modifier.size(18.dp),
    )
    Spacer(modifier = Modifier.size(10.dp))
    Text(
      text = message,
      style = MaterialTheme.typography.bodyMedium,
      color = fg,
      modifier = Modifier.weight(1f),
    )
    IconButton(onClick = onDismiss) {
      Icon(
        imageVector = Icons.Outlined.Close,
        contentDescription = stringResource(R.string.cd_dismiss),
        tint = fg,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

private fun formatVal(value: Double): String =
  if (value % 1.0 == 0.0) value.toInt().toString() else String.format(Locale.US, "%.1f", value)
