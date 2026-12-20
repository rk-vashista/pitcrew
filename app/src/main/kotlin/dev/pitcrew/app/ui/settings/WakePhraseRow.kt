package dev.pitcrew.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.pitcrew.app.R
import dev.pitcrew.app.ui.components.QuietButton
import dev.pitcrew.app.ui.components.SecondaryButton
import dev.pitcrew.app.ui.theme.PitcrewTheme
import dev.pitcrew.app.ui.theme.Spacing
import dev.pitcrew.core.wake.WakePhrase
import dev.pitcrew.core.wake.WakeTestResult

/**
 * The wake phrase: a text field with suggestions, advice on a good phrase and a "Test it" button.
 *
 * The field keeps its own draft. Only a valid phrase (2 to 5 words of letters) is passed to [onCommit], when the
 * user taps a suggestion, presses Done, leaves the field or taps Test it, so the stored settings are never invalid.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WakePhraseRow(
    phrase: String,
    test: WakeTestUi,
    microphoneAllowed: Boolean,
    onCommit: (String) -> Unit,
    onTest: (String) -> Unit,
    onDismissTest: () -> Unit,
    onAllowMicrophone: () -> Unit,
    onOpenCrew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by rememberSaveable(phrase) { mutableStateOf(phrase) }
    // Choosing another assistant's hotword is refused with the reason. A saved one is shown the same way, so it can be changed.
    val problem = WakePhrase.choiceProblem(draft)
    fun commit() {
        val tidy = WakePhrase.normalize(draft)
        if (WakePhrase.choiceProblem(tidy) == null) onCommit(tidy)
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.M, vertical = Spacing.S),
        verticalArrangement = Arrangement.spacedBy(Spacing.Xs),
    ) {
        RowText(stringResource(R.string.setting_wake_phrase), stringResource(R.string.setting_wake_phrase_summary))
        OutlinedTextField(
            value = draft,
            onValueChange = {
                draft = it
                if (test !is WakeTestUi.Idle) onDismissTest()
            },
            modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) commit() },
            singleLine = true,
            label = { Text(stringResource(R.string.setting_wake_phrase_label)) },
            isError = problem != null,
            supportingText = { Text(problem ?: stringResource(R.string.setting_wake_phrase_helper)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commit() }),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Xs), verticalArrangement = Arrangement.spacedBy(Spacing.Xxs)) {
            WakePhrase.Suggestions.forEach { suggestion ->
                AssistChip(
                    onClick = {
                        draft = suggestion
                        onCommit(suggestion)
                        onDismissTest()
                    },
                    label = { Text(suggestion) },
                )
            }
        }
        if (microphoneAllowed) {
            SecondaryButton(
                text = stringResource(if (test is WakeTestUi.Listening) R.string.wake_test_listening_button else R.string.wake_test_button),
                onClick = {
                    commit()
                    onTest(draft)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = problem == null && test !is WakeTestUi.Listening,
                height = 48.dp,
                icon = R.drawable.ic_mic,
            )
        } else {
            Text(stringResource(R.string.wake_test_needs_microphone), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(
                text = stringResource(R.string.permission_fix),
                onClick = onAllowMicrophone,
                modifier = Modifier.fillMaxWidth(),
                height = 48.dp,
                icon = R.drawable.ic_mic,
            )
        }
        WakeTestOutcome(test, onOpenCrew)
    }
}

/** What the test heard, as a live region so a screen reader says it when it appears. */
@Composable
private fun WakeTestOutcome(test: WakeTestUi, onOpenCrew: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
    when (test) {
        WakeTestUi.Idle -> Unit
        WakeTestUi.Listening -> Text(stringResource(R.string.wake_test_listening), modifier, style = MaterialTheme.typography.bodyMedium)
        is WakeTestUi.Done -> when (val result = test.result) {
            is WakeTestResult.Heard -> Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.Xxs)) {
                Text(stringResource(R.string.wake_test_heard, result.heard), style = MaterialTheme.typography.bodyLarge)
                if (result.matched) {
                    Text(stringResource(R.string.wake_test_matched), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                } else {
                    Text(stringResource(R.string.wake_test_not_matched, test.phrase), style = MaterialTheme.typography.bodyMedium, color = PitcrewTheme.colors.warning)
                }
            }
            WakeTestResult.NoSpeech -> Text(stringResource(R.string.wake_test_no_speech), modifier, style = MaterialTheme.typography.bodyMedium, color = PitcrewTheme.colors.warning)
            WakeTestResult.ModelMissing -> Column(modifier) {
                Text(stringResource(R.string.wake_test_model_missing), style = MaterialTheme.typography.bodyMedium, color = PitcrewTheme.colors.warning)
                QuietButton(stringResource(R.string.settings_crew_link), onClick = onOpenCrew)
            }
            is WakeTestResult.Failed -> Text(result.reason, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Preview(showBackground = true, widthDp = 411)
@Composable
private fun WakePhraseRowPreview() {
    PitcrewTheme {
        Column {
            WakePhraseRow("Hey Pitcrew", WakeTestUi.Idle, true, {}, {}, {}, {}, {})
            WakePhraseRow("Hey Pitcrew", WakeTestUi.Done("Hey Pitcrew", WakeTestResult.Heard("Hey, pit crew.", matched = true, score = 0.9f)), true, {}, {}, {}, {}, {})
            WakePhraseRow("OK Crew", WakeTestUi.Done("OK Crew", WakeTestResult.Heard("Okay cool", matched = false, score = 0f)), false, {}, {}, {}, {}, {})
        }
    }
}
