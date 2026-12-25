package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ColorTuningMode
import com.example.model.HueBand
import com.example.model.HueBandAdjustment
import com.example.model.ManualColorTuning
import com.example.ui.theme.MonoTextStyle
import java.util.Locale

/**
 * Interactive Auto vs Manual selective DCP color tuning panel.
 * Manual edits write directly into the serialized ProfileHueSatMapData1 (Tag 50938) table
 * so specific color bands can be pushed to pop or pulled all the way to neutral gray.
 */
@Composable
fun ColorTuningCard(
  mode: ColorTuningMode,
  manualTuning: ManualColorTuning,
  selectedBand: HueBand,
  onModeChange: (ColorTuningMode) -> Unit,
  onSelectBand: (HueBand) -> Unit,
  onGlobalSaturationChange: (Float) -> Unit,
  onBandAdjustmentChange: (HueBand, HueBandAdjustment) -> Unit,
  onResetAll: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(
      width = 1.dp,
      color = if (mode == ColorTuningMode.MANUAL && manualTuning.hasAdjustments) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
      } else {
        MaterialTheme.colorScheme.outlineVariant
      },
    ),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Color Tuning",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = if (mode == ColorTuningMode.AUTO) {
              "Pure ColorChecker accuracy"
            } else {
              val n = manualTuning.modifiedBandCount
              if (n == 0 && kotlin.math.abs(manualTuning.globalSaturation - 1f) < 0.005f) {
                "Manual ready — pick a color to pop or neutralize"
              } else {
                "Custom look baked into Tag 50938 ($n band${if (n == 1) "" else "s"})"
              }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (mode == ColorTuningMode.MANUAL && manualTuning.hasAdjustments) {
          TextButton(
            onClick = onResetAll,
            modifier = Modifier.testTag("reset_all_tuning_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Refresh,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.size(4.dp))
            Text("Reset")
          }
        }
      }

      // Auto / Manual segmented switcher
      SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth(),
      ) {
        SegmentedButton(
          selected = mode == ColorTuningMode.AUTO,
          onClick = { onModeChange(ColorTuningMode.AUTO) },
          shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
          icon = {
            Icon(
              imageVector = Icons.Outlined.AutoFixHigh,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
          },
          modifier = Modifier.testTag("tuning_mode_auto"),
        ) {
          Text("Auto")
        }
        SegmentedButton(
          selected = mode == ColorTuningMode.MANUAL,
          onClick = { onModeChange(ColorTuningMode.MANUAL) },
          shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
          icon = {
            Icon(
              imageVector = Icons.Outlined.Tune,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
          },
          modifier = Modifier.testTag("tuning_mode_manual"),
        ) {
          Text("Manual")
        }
      }

      AnimatedVisibility(visible = mode == ColorTuningMode.MANUAL) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          // Global saturation slider
          LabeledSlider(
            label = "Global Saturation",
            valueLabel = formatMultiplier(manualTuning.globalSaturation),
            value = manualTuning.globalSaturation,
            valueRange = 0.0f..1.8f,
            onValueChange = onGlobalSaturationChange,
            testTag = "slider_global_saturation",
          )

          // 8 selective hue band chips
          Text(
            text = "Selective Color Band",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            HueBand.entries.forEach { band ->
              val isSelected = band == selectedBand
              val isModified = !manualTuning.adjustmentFor(band).isIdentity
              val swatch = Color(band.swatchArgb)

              Surface(
                modifier = Modifier
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(10.dp))
                  .clickable { onSelectBand(band) }
                  .testTag("hue_band_${band.name.lowercase(Locale.US)}"),
                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                  width = if (isSelected) 1.5.dp else 1.dp,
                  color = if (isSelected) MaterialTheme.colorScheme.primary
                  else if (isModified) swatch.copy(alpha = 0.75f)
                  else MaterialTheme.colorScheme.outlineVariant,
                ),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Box(
                    modifier = Modifier
                      .size(12.dp)
                      .clip(CircleShape)
                      .background(swatch),
                  )
                  Text(
                    text = band.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  if (isModified) {
                    Box(
                      modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary),
                    )
                  }
                }
              }
            }
          }

          // Active band controls
          val adj = manualTuning.adjustmentFor(selectedBand)
          val swatchColor = Color(selectedBand.swatchArgb)

          Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          ) {
            Column(
              modifier = Modifier.padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Box(
                    modifier = Modifier
                      .size(14.dp)
                      .clip(CircleShape)
                      .background(swatchColor),
                  )
                  Text(
                    text = "${selectedBand.label} (${selectedBand.centerHueDeg.toInt()}°)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                }
                Text(
                  text = saturationStatusLabel(adj.saturation),
                  style = MaterialTheme.typography.labelSmall,
                  color = when {
                    adj.saturation <= 0.05f -> MaterialTheme.colorScheme.onSurfaceVariant
                    adj.saturation >= 1.25f -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.secondary
                  },
                )
              }

              // One-tap Neutral / Soft / Exact / Pop / Strong presets
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                listOf(
                  "Neutral" to HueBandAdjustment.NEUTRAL,
                  "Soft" to HueBandAdjustment.SOFT,
                  "Exact" to HueBandAdjustment.IDENTITY,
                  "Pop" to HueBandAdjustment.POP,
                  "Strong" to HueBandAdjustment.STRONG,
                ).forEach { (presetLabel, presetVal) ->
                  val matches = kotlin.math.abs(adj.saturation - presetVal.saturation) < 0.03f &&
                    kotlin.math.abs(adj.hueShiftDeg - presetVal.hueShiftDeg) < 0.5f &&
                    kotlin.math.abs(adj.luminance - presetVal.luminance) < 0.02f
                  FilterChip(
                    selected = matches,
                    onClick = { onBandAdjustmentChange(selectedBand, presetVal) },
                    label = { Text(presetLabel) },
                    modifier = Modifier.testTag("preset_${presetLabel.lowercase(Locale.US)}"),
                  )
                }
              }

              LabeledSlider(
                label = "Saturation / Pop",
                valueLabel = formatMultiplier(adj.saturation),
                value = adj.saturation,
                valueRange = 0.0f..2.0f,
                accentColor = swatchColor,
                onValueChange = { newSat ->
                  onBandAdjustmentChange(selectedBand, adj.copy(saturation = newSat))
                },
                testTag = "slider_band_saturation",
              )

              LabeledSlider(
                label = "Hue Shift",
                valueLabel = String.format(Locale.US, "%+.0f°", adj.hueShiftDeg),
                value = adj.hueShiftDeg,
                valueRange = -30.0f..30.0f,
                onValueChange = { newHue ->
                  onBandAdjustmentChange(selectedBand, adj.copy(hueShiftDeg = newHue))
                },
                testTag = "slider_band_hue",
              )

              LabeledSlider(
                label = "Luminance",
                valueLabel = formatMultiplier(adj.luminance),
                value = adj.luminance,
                valueRange = 0.70f..1.30f,
                onValueChange = { newLum ->
                  onBandAdjustmentChange(selectedBand, adj.copy(luminance = newLum))
                },
                testTag = "slider_band_luminance",
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LabeledSlider(
  label: String,
  valueLabel: String,
  value: Float,
  valueRange: ClosedFloatingPointRange<Float>,
  onValueChange: (Float) -> Unit,
  testTag: String,
  accentColor: Color = MaterialTheme.colorScheme.primary,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = valueLabel,
        style = MonoTextStyle,
        color = MaterialTheme.colorScheme.secondary,
      )
    }
    Slider(
      value = value,
      onValueChange = onValueChange,
      valueRange = valueRange,
      colors = SliderDefaults.colors(
        thumbColor = accentColor,
        activeTrackColor = accentColor,
      ),
      modifier = Modifier
        .fillMaxWidth()
        .height(36.dp)
        .testTag(testTag),
    )
  }
}

private fun formatMultiplier(value: Float): String =
  String.format(Locale.US, "%d%%", (value * 100f).toInt())

private fun saturationStatusLabel(sat: Float): String = when {
  sat <= 0.03f -> "NEUTRAL GRAY"
  sat < 0.95f -> "MUTED"
  sat <= 1.05f -> "ACCURATE"
  sat < 1.55f -> "POP"
  else -> "STRONG POP"
}
