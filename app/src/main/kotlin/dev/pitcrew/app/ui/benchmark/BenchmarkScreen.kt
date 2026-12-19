package dev.pitcrew.app.ui.benchmark

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pitcrew.app.R
import dev.pitcrew.app.benchmark.BenchSlot
import dev.pitcrew.app.ui.components.PitcrewCard
import dev.pitcrew.app.ui.components.PrimaryButton
import dev.pitcrew.app.ui.components.QuietButton
import dev.pitcrew.app.ui.components.ScreenHeader
import dev.pitcrew.app.ui.components.SecondaryButton
import dev.pitcrew.app.ui.models.titleRes
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing

/** What the user can do on the Benchmark screen. */
@Stable
class BenchmarkActions(
    val onRunAll: () -> Unit,
    val onRun: (String) -> Unit,
    val onCancel: () -> Unit,
    val onDismissMessage: () -> Unit,
    val onOpenCrew: () -> Unit,
) {
    companion object {
        val None = BenchmarkActions({}, {}, {}, {}, {})
    }
}

/** Results per installed model, with a run button for each and one for all. */
@Composable
fun BenchmarkScreen(state: BenchmarkUiState, actions: BenchmarkActions, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(horizontal = Spacing.M, vertical = Spacing.S),
        verticalArrangement = Arrangement.spacedBy(Spacing.S),
    ) {
        item { ScreenHeader(stringResource(R.string.bench_title), subtitle = stringResource(R.string.bench_subtitle)) }
        state.message?.let { note -> item { MessageCard(note, actions.onDismissMessage) } }
        if (!state.hasModels) {
            item { EmptyState(actions.onOpenCrew) }
        } else {
            item { RunPanel(state, actions) }
            for (section in state.sections.filter { it.rows.isNotEmpty() }) {
                item(key = "header-${section.slot}") { SectionHeader(section.slot) }
                items(section.rows, key = { it.id }) { row ->
                    BenchRowCard(row, section.slot, state.device, enabled = !state.running, onRun = { actions.onRun(row.id) })
                }
            }
        }
    }
}

@Composable
private fun EmptyState(onOpenCrew: () -> Unit) {
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
            Text(stringResource(R.string.bench_empty), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.bench_no_models), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(stringResource(R.string.bench_open_crew), onClick = onOpenCrew, modifier = Modifier.fillMaxWidth(), height = 48.dp)
        }
    }
}

@Composable
private fun RunPanel(state: BenchmarkUiState, actions: BenchmarkActions) {
    val progress = state.progress
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.M), verticalArrangement = Arrangement.spacedBy(Spacing.S)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.S)) {
                Icon(painterResource(R.drawable.ic_speed), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text(stringResource(R.string.bench_device), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(state.device, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (progress == null) {
                PrimaryButton(stringResource(R.string.bench_run_all), onClick = actions.onRunAll, modifier = Modifier.fillMaxWidth(), height = 52.dp)
            } else {
                Text(stringResource(R.string.bench_running, progress.modelName), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(
                    progress = { (progress.position - 1f) / progress.total },
                    modifier = Modifier.fillMaxWidth(),
                    drawStopIndicator = {},
                )
                Text(
                    stringResource(R.string.bench_running_position, progress.position, progress.total),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SecondaryButton(stringResource(R.string.bench_cancel), onClick = actions.onCancel, modifier = Modifier.fillMaxWidth(), height = 52.dp)
            }
        }
    }
}

@Composable
private fun MessageCard(message: BenchMessage, onDismiss: () -> Unit) {
    val (title, body, tint) = when (message) {
        is BenchMessage.TooHot -> Triple(stringResource(R.string.bench_too_hot_title), stringResource(R.string.bench_too_hot_body, message.celsius), PitcrewTheme.colors.warning)
        is BenchMessage.Failed -> Triple(stringResource(R.string.bench_failed_title, message.modelName), stringResource(R.string.bench_failed_body), PitcrewTheme.colors.error)
        BenchMessage.Cancelled -> Triple(null, stringResource(R.string.bench_cancelled), MaterialTheme.colorScheme.onSurfaceVariant)
        BenchMessage.Finished -> Triple(null, stringResource(R.string.bench_finished), MaterialTheme.colorScheme.primary)
    }
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(start = Spacing.M, top = Spacing.S, end = Spacing.Xs, bottom = Spacing.S), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, color = tint)
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
            QuietButton(stringResource(R.string.bench_dismiss), onClick = onDismiss)
        }
    }
}

@Composable
private fun SectionHeader(slot: BenchSlot) {
    Column(modifier = Modifier.padding(top = Spacing.S)) {
        Text(stringResource(slot.modelSlot.titleRes), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Text(
            text = when (slot) {
                BenchSlot.LISTENER -> stringResource(R.string.bench_hint_listener)
                BenchSlot.THINKER -> stringResource(R.string.bench_hint_thinker)
                BenchSlot.VOICE -> stringResource(R.string.bench_hint_voice)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BenchRowCard(row: BenchRow, slot: BenchSlot, device: String, enabled: Boolean, onRun: () -> Unit) {
    PitcrewCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = Spacing.M, top = Spacing.S, end = Spacing.Xs, bottom = Spacing.Xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(row.name, style = MaterialTheme.typography.titleMedium)
                    Text(row.size, style = PitcrewTheme.mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (row.state) {
                    RowState.Running -> Text(stringResource(R.string.bench_testing), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = Spacing.S))
                    RowState.Queued -> Text(stringResource(R.string.bench_waiting), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = Spacing.S))
                    RowState.Idle -> {
                        val description = stringResource(R.string.cd_bench_run, row.name)
                        QuietButton(
                            text = stringResource(if (row.result == null) R.string.bench_run else R.string.bench_run_again),
                            onClick = onRun,
                            enabled = enabled,
                            modifier = Modifier.semantics { contentDescription = description },
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(end = Spacing.M, bottom = Spacing.Xs), verticalArrangement = Arrangement.spacedBy(Spacing.Xxs)) {
                when (val result = row.result) {
                    null -> Text(stringResource(R.string.bench_not_run), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    is ResultUi.Listener -> {
                        SpeedBar(result.bar, stringResource(R.string.bench_metric_speed_value, result.speedup), stringResource(R.string.bench_metric_speed), stringResource(slot.modelSlot.titleRes))
                        Metric(stringResource(R.string.bench_metric_rtf), result.realTimeFactor)
                        Metric(stringResource(R.string.bench_metric_load), result.loadTime)
                    }
                    is ResultUi.Thinker -> {
                        SpeedBar(result.bar, stringResource(R.string.bench_tokens_per_second, result.decode), stringResource(R.string.bench_metric_decode), stringResource(slot.modelSlot.titleRes))
                        Metric(stringResource(R.string.bench_metric_prefill), stringResource(R.string.bench_tokens_per_second, result.prefill))
                        Metric(stringResource(R.string.bench_metric_load), result.loadTime)
                    }
                    is ResultUi.Voice -> {
                        SpeedBar(result.bar, stringResource(R.string.bench_metric_speed_value, result.speedup), stringResource(R.string.bench_metric_speed), stringResource(slot.modelSlot.titleRes))
                        Metric(stringResource(R.string.bench_metric_rtf), result.realTimeFactor)
                        Metric(stringResource(R.string.bench_metric_load), result.loadTime)
                    }
                }
                row.result?.let {
                    Text(
                        text = stringResource(R.string.bench_measured, device, it.measuredAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.Xxs),
                    )
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = PitcrewTheme.mono)
    }
}

/** A bar of this model's speed against the fastest in its group, with the number on top. */
@Composable
private fun SpeedBar(fraction: Float, value: String, label: String, group: String) {
    val description = stringResource(R.string.cd_bench_bar, (fraction * 100).toInt(), group)
    Column(modifier = Modifier.padding(bottom = Spacing.Xxs)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = PitcrewTheme.mono.copy(fontSize = 16.sp), color = MaterialTheme.colorScheme.primary)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .semantics { contentDescription = description },
        ) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(8.dp).background(MaterialTheme.colorScheme.primary))
        }
    }
}

private val previewResults = listOf(
    BenchSection(
        BenchSlot.LISTENER,
        listOf(
            BenchRow("m", "Moonshine tiny (English)", "124 MB", RowState.Idle, ResultUi.Listener("0.06", "16.7×", "1.2 s", 1f, "19 Dec 2026, 16:40")),
            BenchRow("w", "Whisper tiny (English)", "104 MB", RowState.Idle, ResultUi.Listener("0.11", "9.1×", "700 ms", 0.55f, "19 Dec 2026, 16:41")),
        ),
    ),
    BenchSection(
        BenchSlot.THINKER,
        listOf(
            BenchRow("g", "Gemma 3 1B", "806 MB", RowState.Idle, ResultUi.Thinker("14.2", "41.0", "3.1 s", 0.3f, "19 Dec 2026, 16:43")),
            BenchRow("f", "FunctionGemma 270M", "253 MB", RowState.Idle, null),
        ),
    ),
    BenchSection(BenchSlot.VOICE, listOf(BenchRow("p", "Piper Amy (US English)", "67 MB", RowState.Idle, ResultUi.Voice("0.08", "12.5×", "1.3 s", 1f, "19 Dec 2026, 16:44")))),
)

@Preview(showBackground = true, widthDp = 411, heightDp = 1100)
@Composable
private fun BenchmarkResultsPreview() {
    PitcrewTheme { BenchmarkScreen(BenchmarkUiState(device = "Google Pixel 9a", sections = previewResults), BenchmarkActions.None) }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun BenchmarkRunningPreview() {
    PitcrewTheme {
        val sections = previewResults.map { section -> section.copy(rows = section.rows.mapIndexed { i, row -> if (row.id == "w") row.copy(state = RowState.Running) else if (i == 1) row.copy(state = RowState.Queued) else row }) }
        BenchmarkScreen(
            BenchmarkUiState("Google Pixel 9a", sections, RunProgress("Whisper tiny (English)", 2, 5), null),
            BenchmarkActions.None,
        )
    }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun BenchmarkTooHotPreview() {
    PitcrewTheme { BenchmarkScreen(BenchmarkUiState("Google Pixel 9a", previewResults, null, BenchMessage.TooHot("41.2")), BenchmarkActions.None) }
}

@Preview(showBackground = true, widthDp = 411, heightDp = 780)
@Composable
private fun BenchmarkEmptyPreview() {
    PitcrewTheme { BenchmarkScreen(BenchmarkUiState(device = "Google Pixel 9a"), BenchmarkActions.None) }
}
