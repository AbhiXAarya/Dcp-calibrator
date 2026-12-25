package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.dcp.DcpBinarySummary
import com.example.model.DcpProfile
import com.example.model.PatchError
import com.example.ui.theme.MonoTextStyle
import com.example.viewmodel.ProfilerStep
import java.util.Locale

/**
 * Compact 3-step horizontal workflow indicator: Import -> Align -> Profile.
 */
@Composable
fun StepProgressRail(
  currentStep: ProfilerStep,
  canAlign: Boolean,
  canInspect: Boolean,
  onSelectStep: (ProfilerStep) -> Unit,
  modifier: Modifier = Modifier,
) {
  val steps = listOf(
    Triple(ProfilerStep.IMPORT, "1. Import", true),
    Triple(ProfilerStep.ALIGN, "2. Align", canAlign),
    Triple(ProfilerStep.INSPECT, "3. Profile", canInspect),
  )

  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    steps.forEach { (step, label, enabled) ->
      val active = step == currentStep
      val completed = step.index < currentStep.index
      val bg by animateColorAsState(
        targetValue = when {
          active -> MaterialTheme.colorScheme.primaryContainer
          completed -> MaterialTheme.colorScheme.surfaceContainerHigh
          else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        label = "step_bg",
      )
      val fg = when {
        active -> MaterialTheme.colorScheme.primary
        completed -> MaterialTheme.colorScheme.onSurface
        enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
      }

      Surface(
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(10.dp))
          .clickable(enabled = enabled) { onSelectStep(step) },
        color = bg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
          width = 1.dp,
          color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
          else MaterialTheme.colorScheme.outlineVariant,
        ),
      ) {
        Box(
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/**
 * Hero readout showing Mean and Max CIEDE2000 (ΔE2000) calibration accuracy.
 */
@Composable
fun DeltaESummaryBanner(
  profile: DcpProfile,
  modifier: Modifier = Modifier,
  isManualLookActive: Boolean = false,
) {
  val qualityColor = when {
    isManualLookActive -> MaterialTheme.colorScheme.secondary
    profile.meanDeltaE <= 1.5 -> MaterialTheme.colorScheme.tertiary
    profile.meanDeltaE <= 3.0 -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.error
  }
  val qualityLabel = when {
    isManualLookActive -> "CUSTOM DCP LOOK"
    profile.meanDeltaE <= 1.5 -> "REFERENCE GRADE"
    profile.meanDeltaE <= 3.0 -> "STUDIO ACCURATE"
    else -> "CHECK ALIGNMENT"
  }

  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, qualityColor.copy(alpha = 0.45f)),
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = if (isManualLookActive || profile.meanDeltaE <= 3.0) {
              Icons.Outlined.CheckCircle
            } else {
              Icons.Outlined.WarningAmber
            },
            contentDescription = null,
            tint = qualityColor,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = qualityLabel,
            style = MaterialTheme.typography.labelMedium,
            color = qualityColor,
          )
        }
        Text(
          text = "${profile.usedPatchCount}/24 patches",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
      ) {
        Column {
          Text(
            text = "MEAN ΔE2000",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = String.format(Locale.US, "%.2f", profile.meanDeltaE),
            style = MaterialTheme.typography.displaySmall,
            color = qualityColor,
          )
        }
        Column(horizontalAlignment = Alignment.End) {
          Text(
            text = "MAX ΔE2000 (${profile.worstPatchName})",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = String.format(Locale.US, "%.2f", profile.maxDeltaE),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }

      if (profile.clippedPatchCount > 0) {
        Text(
          text = "${profile.clippedPatchCount} clipped patch(es) excluded from regression to protect matrix linearity.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}

/**
 * 4x6 ColorChecker split-swatch grid comparing Reference D50 sRGB (top-left) vs Profiled Output (bottom-right).
 */
@Composable
fun PatchComparisonGrid(
  errors: List<PatchError>,
  selectedPatchIndex: Int?,
  onSelectPatch: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "24-Patch ColorChecker ΔE",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "Ref / Cal",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      for (row in 0 until 4) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          for (col in 0 until 6) {
            val idx = row * 6 + col
            val err = errors.getOrNull(idx)
            if (err != null) {
              PatchSwatchCell(
                error = err,
                isSelected = selectedPatchIndex == idx,
                onClick = { onSelectPatch(idx) },
                modifier = Modifier.weight(1f),
              )
            }
          }
        }
      }

      selectedPatchIndex?.let { idx ->
        errors.getOrNull(idx)?.let { err ->
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "#${err.index + 1} ${err.name}" + if (err.isClipped) " (Clipped)" else "",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "ΔE00 = ${String.format(Locale.US, "%.2f", err.deltaE2000)}",
              style = MonoTextStyle,
              color = MaterialTheme.colorScheme.secondary,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun PatchSwatchCell(
  error: PatchError,
  isSelected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val refColor = Color(error.referenceSrgb)
  val predColor = Color(error.predictedSrgb)
  val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant

  Column(
    modifier = modifier
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(6.dp))
      .clickable { onClick() },
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Surface(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(1f),
      shape = RoundedCornerShape(6.dp),
      border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor),
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        // Reference top-left triangle
        drawRect(color = refColor)
        val diag = Path().apply {
          moveTo(size.width, 0f)
          lineTo(size.width, size.height)
          lineTo(0f, size.height)
          close()
        }
        // Profiled predicted bottom-right triangle
        drawPath(diag, color = predColor)
      }
    }
    Text(
      text = if (error.isClipped) "CLIP" else String.format(Locale.US, "%.1f", error.deltaE2000),
      style = MaterialTheme.typography.labelSmall,
      color = when {
        error.isClipped -> MaterialTheme.colorScheme.primary
        error.deltaE2000 > 3.5 -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
      },
      textAlign = TextAlign.Center,
      maxLines = 1,
    )
  }
}

/**
 * Displays a 3x3 calibration matrix (ColorMatrix1 or ForwardMatrix1) in tabular monospace.
 */
@Composable
fun MatrixCard(
  title: String,
  tagLabel: String,
  subtitle: String,
  matrix: DoubleArray,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Surface(
          color = MaterialTheme.colorScheme.secondaryContainer,
          shape = RoundedCornerShape(6.dp),
        ) {
          Text(
            text = tagLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
      }
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(MaterialTheme.colorScheme.background, RoundedCornerShape(10.dp))
          .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        for (r in 0 until 3) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (c in 0 until 3) {
              val value = matrix.getOrElse(r * 3 + c) { 0.0 }
              Text(
                text = String.format(Locale.US, "%+.4f", value),
                style = MonoTextStyle.copy(fontWeight = FontWeight.Medium),
                color = if (r == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
              )
            }
          }
        }
      }
    }
  }
}

/**
 * Displays live binary TIFF/DCP header metadata and sorted IFD tag offsets.
 */
@Composable
fun BinaryStructureCard(
  summary: DcpBinarySummary,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.Memory,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.secondary,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Binary DCP / TIFF Layout",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SpecPill("Order ${summary.byteOrderHex}", Modifier.weight(1f))
        SpecPill("Magic ${summary.magic}", Modifier.weight(1f))
        SpecPill("${summary.totalBytes} B", Modifier.weight(1f))
      }

      Spacer(modifier = Modifier.height(2.dp))
      summary.tags.forEach { tag ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              modifier = Modifier
                .size(6.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
            Text(
              text = "${tag.tagId} ${tag.name}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = "${tag.typeName}[${tag.count}] " + if (tag.isInline) "inline" else "@${tag.offsetOrValue}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
private fun SpecPill(text: String, modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier,
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(8.dp),
  ) {
    Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
      Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.secondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
