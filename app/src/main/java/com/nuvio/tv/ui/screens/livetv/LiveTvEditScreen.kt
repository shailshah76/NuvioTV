package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LineupChannel
import com.nuvio.tv.core.livetv.LiveTvGroupKind
import com.nuvio.tv.core.livetv.LiveTvLineup
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.SettingsDetailHeader
import com.nuvio.tv.ui.screens.settings.SettingsGroupCard
import com.nuvio.tv.ui.screens.settings.SettingsRailButton
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import com.nuvio.tv.ui.screens.settings.SettingsWorkspaceSurface
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

private const val GROUP_FOCUS_SELECT_DELAY_MS = 150L

/** Turns whole groups and single channels off and on, laid out like Settings. */
@Composable
internal fun LiveTvEditScreen(
    lineup: LiveTvLineup,
    onSetGroupHidden: (String, Boolean) -> Unit,
    onSetChannelHidden: (LineupChannel, Boolean) -> Unit
) {
    val groups = remember(lineup) { lineup.groups.filter { it.kind != LiveTvGroupKind.FAVORITES } }
    var selectedId by remember { mutableStateOf(LiveTvLineup.GROUP_ALL) }
    val selected = groups.firstOrNull { it.id == selectedId } ?: groups.firstOrNull() ?: return
    // Hidden channels keep their place, so a row does not move away as it is switched.
    val channels = remember(lineup, selected.id) { lineup.channelsIn(selected.id, includeHidden = true) }
    val selectedRequester = remember { FocusRequester() }
    val firstRowRequester = remember { FocusRequester() }

    var focusedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusedId) {
        val target = focusedId ?: return@LaunchedEffect
        delay(GROUP_FOCUS_SELECT_DELAY_MS)
        selectedId = target
    }
    LaunchedEffect(Unit) { selectedRequester.requestFocusAfterFrames() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(LocalContentFocusRequester.current)
            .focusGroup()
            .padding(horizontal = NuvioTheme.spacing.xxl, vertical = NuvioTheme.spacing.xl)
    ) {
        SettingsWorkspaceSurface(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                LazyColumn(
                    modifier = Modifier
                        .width(236.dp)
                        .fillMaxHeight()
                        .focusRestorer(selectedRequester)
                        .focusGroup(),
                    contentPadding = PaddingValues(bottom = NuvioTheme.spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                ) {
                    items(groups, key = { it.id }) { group ->
                        SettingsRailButton(
                            title = group.label(),
                            isSelected = group.id == selected.id,
                            onClick = {
                                selectedId = group.id
                                runCatching { firstRowRequester.requestFocus() }
                            },
                            focusRequester = selectedRequester.takeIf { group.id == selected.id },
                            onFocused = { focusedId = group.id },
                            trailingText = if (group.isHidden) stringResource(R.string.live_tv_hidden) else null
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
                ) {
                    SettingsDetailHeader(
                        title = if (selected.kind == LiveTvGroupKind.ALL) {
                            stringResource(R.string.live_tv_edit)
                        } else {
                            selected.label()
                        },
                        subtitle = stringResource(R.string.live_tv_edit_subtitle)
                    )
                    SettingsGroupCard(modifier = Modifier.weight(1f)) {
                        key(selected.id) {
                            LazyColumn(
                                state = rememberLazyListState(),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .focusRestorer(firstRowRequester)
                                    .focusGroup(),
                                contentPadding = PaddingValues(bottom = NuvioTheme.spacing.lg),
                                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                            ) {
                                val hasGroupSwitch = selected.kind != LiveTvGroupKind.ALL
                                if (hasGroupSwitch) {
                                    item(key = "group_switch") {
                                        SettingsToggleRow(
                                            title = stringResource(R.string.live_tv_edit_show_group),
                                            subtitle = pluralStringResource(
                                                R.plurals.live_tv_channel_count, channels.size, channels.size
                                            ),
                                            checked = !selected.isHidden,
                                            onToggle = { onSetGroupHidden(selected.id, !selected.isHidden) },
                                            modifier = Modifier.focusRequester(firstRowRequester)
                                        )
                                    }
                                }
                                items(channels, key = { it.key }) { item ->
                                    val isFirst = !hasGroupSwitch && item.key == channels.first().key
                                    SettingsToggleRow(
                                        title = item.channel.name,
                                        subtitle = item.number
                                            ?.let { stringResource(R.string.live_tv_channel_number, it) }
                                            ?: stringResource(R.string.live_tv_hidden),
                                        checked = !item.isHidden,
                                        onToggle = { onSetChannelHidden(item, !item.isHidden) },
                                        modifier = if (isFirst) Modifier.focusRequester(firstRowRequester) else Modifier
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
