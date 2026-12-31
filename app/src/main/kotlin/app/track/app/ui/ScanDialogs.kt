package app.track.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.ScanWindow
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScanWindowSheet(
    onDismiss: () -> Unit,
    onStartScan: (ScanWindow) -> Unit,
) {
    var selectedWindow by remember { mutableStateOf<ScanWindow>(ScanWindow.Last90Days) }
    var showCustomPicker by remember { mutableStateOf(false) }

    TrackBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Scan SMS inbox",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = "Choose how far back to scan. Duplicates are skipped.",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )
            Text(
                text = "A very large inbox can take a few minutes; the scan keeps running in the background.",
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedWindow == ScanWindow.Last30Days,
                    onClick = { selectedWindow = ScanWindow.Last30Days },
                    label = { Text("Last 30 days") },
                )
                FilterChip(
                    selected = selectedWindow == ScanWindow.Last90Days,
                    onClick = { selectedWindow = ScanWindow.Last90Days },
                    label = { Text("Last 3 months") },
                )
                FilterChip(
                    selected = selectedWindow == ScanWindow.LastYear,
                    onClick = { selectedWindow = ScanWindow.LastYear },
                    label = { Text("Last 1 year") },
                )
                FilterChip(
                    selected = selectedWindow == ScanWindow.AllTime,
                    onClick = { selectedWindow = ScanWindow.AllTime },
                    label = { Text("All SMS") },
                )
                val customLabel = (selectedWindow as? ScanWindow.CustomRange)?.let {
                    formatDateRangePill(it.startMs, it.endMs)
                } ?: "Custom dates…"
                if (selectedWindow is ScanWindow.CustomRange) {
                    FilterChip(
                        selected = true,
                        onClick = { showCustomPicker = true },
                        label = { Text(customLabel) },
                    )
                } else {
                    TrackOutlinedButton(onClick = { showCustomPicker = true }) {
                        Text(customLabel)
                    }
                }
            }

            Button(shape = ControlShape, 
                onClick = { onStartScan(selectedWindow) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Start scan")
            }
        }
    }

    if (showCustomPicker) {
        CustomDateRangeDialog(
            onDismiss = { showCustomPicker = false },
            onConfirm = { startMs, endMs ->
                showCustomPicker = false
                selectedWindow = ScanWindow.CustomRange(startMs, endMs)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomDateRangeDialog(
    onDismiss: () -> Unit,
    onConfirm: (startMs: Long, endMs: Long) -> Unit,
) {
    val pickerState = rememberDateRangePickerState()
    val startUtcMs = pickerState.selectedStartDateMillis
    val endUtcMs = pickerState.selectedEndDateMillis

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TrackTextButton(
                enabled = startUtcMs != null && endUtcMs != null,
                onClick = {
                    val zone = ZoneId.systemDefault()
                    val startDate = Instant.ofEpochMilli(startUtcMs!!).atZone(ZoneOffset.UTC).toLocalDate()
                    val endDate = Instant.ofEpochMilli(endUtcMs!!).atZone(ZoneOffset.UTC).toLocalDate()
                    val startMs = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
                    val endMs = endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                    onConfirm(startMs, endMs)
                },
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TrackTextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    ) {
        DateRangePicker(
            state = pickerState,
            modifier = Modifier.height(460.dp),
            title = {
                Text(
                    text = "Select date range",
                    modifier = Modifier.padding(start = 24.dp, top = 16.dp),
                )
            },
        )
    }
}
