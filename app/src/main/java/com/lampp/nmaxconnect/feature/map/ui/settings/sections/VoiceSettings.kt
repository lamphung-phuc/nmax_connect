package com.lampp.nmaxconnect.feature.map.ui.settings.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.voice.VoiceEngine
import com.lampp.nmaxconnect.feature.map.ui.dpadHighlight
import com.lampp.nmaxconnect.feature.map.ui.dpadRowSibling
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel
import com.lampp.nmaxconnect.feature.map.ui.settings.GroupDivider
import com.lampp.nmaxconnect.feature.map.ui.settings.Hint
import com.lampp.nmaxconnect.feature.map.ui.settings.SelectableRow
import com.lampp.nmaxconnect.feature.map.ui.settings.SettingsGroup
import com.lampp.nmaxconnect.feature.map.ui.settings.SettingsScaffold
import com.lampp.nmaxconnect.feature.map.ui.settings.ToggleRow
import com.lampp.nmaxconnect.feature.map.ui.settings.settingsAnchor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Voice sub-screen: TTS engine list, and the Piper voice library. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun VoiceSettingsScreen(vm: MapViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    SettingsScaffold(stringResource(R.string.settings_voice), onBack) { topRow ->
        Spacer(Modifier.height(4.dp))
        // The master choice: persisted, and the in-nav speaker button steps the SAME state (issue
        // 735): on or off.
        SettingsGroup(title = stringResource(R.string.settings_spoken_directions)) {
            listOf(
                false to stringResource(R.string.settings_voice_mode_on),
                true to stringResource(R.string.settings_voice_mode_off),
            ).forEachIndexed { i, (muted, label) ->
                SelectableRow(
                    label = label,
                    selected = state.voiceMuted == muted,
                    onClick = { vm.setVoiceMode(muted) },
                    // The top focusable control: Back routes its DOWN here, UP from here goes back to Back.
                    modifier = if (i == 0) topRow else Modifier,
                )
            }
            // Nested under the master switch: it has
            // nothing to say while nothing is being spoken. It stays in the settings search index all
            // the same, so a search lands on this page with the switch that reveals it in view.
            if (!state.voiceMuted) {
                ToggleRow(
                    label = stringResource(R.string.settings_spoken_road_names),
                    checked = com.lampp.nmaxconnect.feature.map.ui.SpokenRoadNames.on.value,
                    onCheckedChange = { com.lampp.nmaxconnect.feature.map.ui.SpokenRoadNames.set(context, it) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        // Enumerate TTS engines OFF the main thread. PackageManager.queryIntentServices + the
        // per-engine loadLabel is a binder IPC that took >5 s on the flip phone and ANR'd the UI
        // when run in composition (input-dispatch timeout). Load async (cached in VoiceGuide);
        // render nothing until ready so there's no flash of the "no engines" hint.
        val engines by produceState<List<VoiceEngine>?>(null) {
            value = withContext(Dispatchers.IO) { vm.voiceEngines() }
        }
        val engineList = engines
        if (engineList == null) {
            // still loading - render nothing
        } else if (engineList.isEmpty()) {
            Hint(stringResource(R.string.settings_voice_none_hint))
        } else {
            SettingsGroup {
                // Google's engine ("Speech Recognition and Synthesis from Google") is not offered.
                engineList.filterNot { it.packageName == "com.google.android.tts" }.forEachIndexed { i, e ->
                    if (i > 0) GroupDivider()
                    SelectableRow(
                        label = e.label,
                        selected = state.selectedEngine?.packageName == e.packageName,
                        onClick = { vm.setVoiceEngine(e) },
                    )
                }
                GroupDivider()
                Spacer(Modifier.height(8.dp))
                // FlowRow, not Row: a long translated label ("System voice settings") squeezed into a
                // Row wraps INSIDE the button into a tall two-line pill (user screenshot). In a FlowRow
                // the whole pill moves to the next line instead - the MapDialog button pattern.
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // D-pad L/R across the pair (issue #24 - Test voice unreachable). See dpadRowSibling.
                    val voiceTestFocus = remember { List(2) { FocusRequester() } }
                    FilledTonalButton(modifier = Modifier.dpadRowSibling(voiceTestFocus, 0), onClick = {
                        vm.testVoice()
                    }) { Text(stringResource(R.string.settings_voice_test), maxLines = 1) }
                    FilledTonalButton(
                        modifier = Modifier.dpadRowSibling(voiceTestFocus, 1),
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent("com.android.settings.TTS_SETTINGS")
                                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    ) { Text(stringResource(R.string.settings_voice_system_settings), maxLines = 1) }
                }
                // Guidance volume (issue #245): tiers, not a slider - the useful range is small and
                // discrete choices read instantly. Boost applies to the Map voice's own audio;
                // system voices can only be made softer (Android caps their volume param at 1.0).
                // Beside Test voice, not under Advanced: a voice that is too quiet is the first thing
                // someone comes here for, and the tiers sat below the fold in a collapsed section.
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.settings_voice_volume),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.settingsAnchor(stringResource(R.string.settings_voice_volume)).padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                )
                val volPrefs = androidx.compose.ui.platform.LocalContext.current
                    .getSharedPreferences("map_settings", android.content.Context.MODE_PRIVATE)
                var voiceVol by remember { mutableStateOf(volPrefs.getFloat("voice_volume", 1.0f)) }
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0.6f to stringResource(R.string.settings_voice_volume_softer),
                        1.0f to stringResource(R.string.settings_voice_volume_normal),
                        1.6f to stringResource(R.string.settings_voice_volume_louder),
                        2.2f to stringResource(R.string.settings_voice_volume_loudest),
                    ).forEach { (v, label) ->
                        FilterChip(
                            selected = voiceVol == v,
                            onClick = { voiceVol = v; vm.setVoiceVolume(v) },
                            label = { Text(label) },
                            shape = androidx.compose.foundation.shape.CircleShape,
                            modifier = Modifier.dpadHighlight(androidx.compose.foundation.shape.CircleShape),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}
