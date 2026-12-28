package com.nuvio.tv.ui.screens.livetv

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LineupChannel
import com.nuvio.tv.core.livetv.LiveChannel
import com.nuvio.tv.core.livetv.LiveTvGroup
import com.nuvio.tv.core.livetv.LiveTvGroupKind
import com.nuvio.tv.core.livetv.LiveTvLineup
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.isRtlLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val GROUP_FOCUS_SELECT_DELAY_MS = 150L

@Composable
fun LiveTvScreen(
    viewModel: LiveTvViewModel = hiltViewModel(),
    showBuiltInHeader: Boolean = true,
    onWatch: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }

    if (editing) {
        BackHandler { editing = false }
        LiveTvEditScreen(
            lineup = uiState.lineup,
            onSetGroupHidden = viewModel::setGroupHidden,
            onSetChannelHidden = { item, hidden -> viewModel.setHidden(item.channel, hidden) }
        )
    } else {
        LiveTvGuide(
            viewModel = viewModel,
            uiState = uiState,
            showBuiltInHeader = showBuiltInHeader,
            onEdit = { editing = true },
            onWatch = onWatch
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LiveTvGuide(
    viewModel: LiveTvViewModel,
    uiState: LiveTvUiState,
    showBuiltInHeader: Boolean,
    onEdit: () -> Unit,
    onWatch: () -> Unit
) {
    val current by viewModel.current.collectAsStateWithLifecycle()
    val typedNumber by viewModel.typedNumber.collectAsStateWithLifecycle()
    val listFocus = remember { ChannelListFocus() }
    val listRequester = remember { FocusRequester() }
    val selectedGroupRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val headerRequester = remember { FocusRequester() }
    var optionsFor by remember { mutableStateOf<Pair<LineupChannel, Int>?>(null) }
    // Until the viewer presses something, focus follows the channels as they arrive.
    var autoFocus by remember { mutableStateOf(true) }

    LifecycleStartEffect(viewModel) {
        viewModel.onScreenStarted()
        onStopOrDispose { viewModel.onScreenStopped() }
    }

    val hasChannels = uiState.channels.isNotEmpty()
    LaunchedEffect(hasChannels, uiState.isReady) {
        if (!autoFocus || !uiState.isReady) return@LaunchedEffect
        if (hasChannels) {
            listFocus.target = ChannelListFocus.Target.Channel(current?.key ?: uiState.lastChannelKey)
            autoFocus = false
        } else {
            headerRequester.requestFocusAfterFrames()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background)
            .focusRequester(LocalContentFocusRequester.current)
            .focusGroup()
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.action == AndroidKeyEvent.ACTION_DOWN) {
                    native.channelDigit()?.let { digit ->
                        viewModel.typeDigit(digit, onTuned = onWatch)
                        return@onPreviewKeyEvent true
                    }
                }
                false
            }
            .padding(start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xxxl, top = NuvioTheme.spacing.xl)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.nav_live_tv),
                style = MaterialTheme.typography.headlineMedium,
                color = if (showBuiltInHeader) NuvioTheme.colors.TextPrimary else Color.Transparent,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp
            )
            Spacer(modifier = Modifier.weight(1f))
            val canEdit = uiState.lineup.all.isNotEmpty()
            if (typedNumber.isNotEmpty()) {
                Text(
                    text = typedNumber,
                    style = MaterialTheme.typography.headlineMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    modifier = Modifier.padding(end = NuvioTheme.spacing.xl)
                )
            }
            Button(
                onClick = if (canEdit) onEdit else viewModel::refresh,
                modifier = Modifier.focusRequester(headerRequester),
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
            ) {
                Text(stringResource(if (canEdit) R.string.live_tv_edit else R.string.live_tv_try_again))
            }
        }
        Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

        if (uiState.lineup.all.isEmpty()) {
            GuideMessage(uiState)
            return@Column
        }

        Row(modifier = Modifier.weight(1f)) {
            GroupColumn(
                groups = uiState.groups,
                selectedGroupId = uiState.selectedGroupId,
                selectedRequester = selectedGroupRequester,
                onSelect = viewModel::selectGroup,
                onEnter = { groupId ->
                    viewModel.selectGroup(groupId)
                    // An empty group has no row to go to, so focus stays on its name.
                    if (uiState.lineup.channelsIn(groupId).isNotEmpty()) {
                        listFocus.target = ChannelListFocus.Target.Channel(current?.key, groupId)
                    }
                },
                modifier = Modifier.width(172.dp).fillMaxHeight()
            )
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (uiState.channels.isEmpty()) {
                    Text(
                        text = stringResource(
                            if (uiState.selectedGroupId == LiveTvLineup.GROUP_FAVORITES) {
                                R.string.live_tv_no_favorites
                            } else {
                                R.string.live_tv_all_hidden
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary,
                        modifier = Modifier.padding(NuvioTheme.spacing.md)
                    )
                } else {
                    key(uiState.selectedGroupId) {
                        LiveTvChannelList(
                            channels = uiState.channels,
                            groupId = uiState.selectedGroupId,
                            focus = listFocus,
                            listRequester = listRequester,
                            logoBackground = NuvioTheme.colors.BackgroundCard,
                            onClick = { item ->
                                viewModel.tune(item.channel)
                                onWatch()
                            },
                            onLongClick = { item, index -> optionsFor = item to index },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.xl))
            Preview(viewModel, current, modifier = Modifier.width(288.dp))
        }
    }

    optionsFor?.let { (item, index) ->
        ChannelOptionsDialog(
            item = item,
            lineup = uiState.lineup,
            onDismiss = { optionsFor = null },
            onToggleFavorite = {
                if (uiState.selectedGroupId == LiveTvLineup.GROUP_FAVORITES) {
                    listFocus.target = ChannelListFocus.Target.Replacing(item.key, index)
                }
                viewModel.toggleFavorite(item.channel)
            },
            onMove = { viewModel.moveFavorite(item.channel, it) },
            onHide = {
                listFocus.target = ChannelListFocus.Target.Replacing(item.key, index)
                viewModel.setHidden(item.channel, true)
            }
        )
    }

    // Taking away the last channel of a group leaves no row to go back to.
    LaunchedEffect(uiState.channels.isEmpty()) {
        if (uiState.channels.isEmpty() && listFocus.target is ChannelListFocus.Target.Replacing) {
            listFocus.target = null
            val groupId = uiState.selectedGroupId
            // The system may first hand focus to the top group, which then selects itself, so this
            // outlives the effect and asks again until things have settled.
            scope.launch {
                repeat(3) {
                    viewModel.selectGroup(groupId)
                    selectedGroupRequester.requestFocusAfterFrames()
                    delay(GROUP_FOCUS_SELECT_DELAY_MS)
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun GuideMessage(uiState: LiveTvUiState) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (uiState.isLoading || !uiState.isReady) {
            LoadingIndicator()
        } else {
            com.nuvio.tv.ui.components.EmptyScreenState(
                title = stringResource(
                    if (uiState.loadFailed) R.string.live_tv_load_failed_title else R.string.live_tv_empty_title
                ),
                subtitle = stringResource(
                    if (uiState.loadFailed) R.string.live_tv_load_failed_subtitle else R.string.live_tv_empty_subtitle
                ),
                icon = Icons.Default.LiveTv
            )
        }
    }
}

@Composable
internal fun LiveTvGroup.label(): String = when (kind) {
    LiveTvGroupKind.ALL -> stringResource(R.string.live_tv_group_all)
    LiveTvGroupKind.FAVORITES -> stringResource(R.string.live_tv_group_favorites)
    LiveTvGroupKind.SOURCE, LiveTvGroupKind.GENRE -> name
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun GroupColumn(
    groups: List<LiveTvGroup>,
    selectedGroupId: String,
    selectedRequester: FocusRequester,
    onSelect: (String) -> Unit,
    onEnter: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val enterKey = if (isRtlLayout()) AndroidKeyEvent.KEYCODE_DPAD_LEFT else AndroidKeyEvent.KEYCODE_DPAD_RIGHT

    // Debounced, so holding the D-pad does not build a channel list for every group it passes.
    var focusedGroupId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusedGroupId) {
        val target = focusedGroupId ?: return@LaunchedEffect
        delay(GROUP_FOCUS_SELECT_DELAY_MS)
        onSelect(target)
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .focusRestorer(selectedRequester)
            .focusGroup()
            .onFocusChanged { if (!it.hasFocus) focusedGroupId = null },
        contentPadding = PaddingValues(top = NuvioTheme.spacing.xxs, bottom = NuvioTheme.spacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        items(groups, key = { it.id }) { group ->
            val isSelected = group.id == selectedGroupId
            var isFocused by remember { mutableStateOf(false) }
            val shape = NuvioTheme.shapes.navItem
            Card(
                onClick = { onEnter(group.id) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .then(if (isSelected) Modifier.focusRequester(selectedRequester) else Modifier)
                    .onFocusChanged {
                        isFocused = it.isFocused
                        if (it.isFocused) focusedGroupId = group.id
                    }
                    .onPreviewKeyEvent { event ->
                        // Goes in with this group chosen, even if the debounce has not run yet.
                        val native = event.nativeKeyEvent
                        if (native.keyCode == enterKey && native.action == AndroidKeyEvent.ACTION_DOWN) {
                            onEnter(group.id)
                            true
                        } else {
                            false
                        }
                    }
                    .semantics {
                        role = Role.Tab
                        selected = isSelected
                    },
                colors = CardDefaults.colors(
                    containerColor = if (isSelected) NuvioTheme.colors.BackgroundCard else Color.Transparent,
                    focusedContainerColor = NuvioTheme.colors.FocusBackground,
                    pressedContainerColor = NuvioTheme.colors.FocusBackground
                ),
                border = CardDefaults.border(
                    focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)
                ),
                shape = CardDefaults.shape(shape),
                scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
            ) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = NuvioTheme.spacing.lg),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = group.label(),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isSelected || isFocused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Preview(viewModel: LiveTvViewModel, current: LiveChannel?, modifier: Modifier = Modifier) {
    val player by viewModel.player.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(NuvioTheme.radii.xl))
                .background(if (current == null) NuvioTheme.colors.BackgroundCard else Color.Black),
            contentAlignment = Alignment.Center
        ) {
            LiveTvVideo(player = player, inline = true, modifier = Modifier.fillMaxSize())
            when {
                current == null || playback == LivePlayback.Failed -> Icon(
                    imageVector = Icons.Default.LiveTv,
                    contentDescription = null,
                    tint = NuvioTheme.colors.TextDisabled,
                    modifier = Modifier.size(NuvioTheme.sizes.icons.xl)
                )
                playback == LivePlayback.Starting || playback == LivePlayback.Playing(buffering = true) ->
                    LoadingIndicator()
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        if (current == null) {
            Text(
                text = stringResource(R.string.live_tv_press_ok),
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary
            )
            return@Column
        }
        Text(
            text = current.name,
            style = MaterialTheme.typography.titleLarge,
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        val detail = if (playback == LivePlayback.Failed) {
            stringResource(R.string.live_tv_not_working, current.name)
        } else {
            current.description ?: current.genres.joinToString(" • ")
        }
        if (detail.isNotEmpty()) {
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
