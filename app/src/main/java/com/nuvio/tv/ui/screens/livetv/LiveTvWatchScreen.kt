package com.nuvio.tv.ui.screens.livetv

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LineupChannel
import com.nuvio.tv.core.livetv.LiveChannel
import com.nuvio.tv.core.livetv.LiveTvGroupKind
import com.nuvio.tv.data.repository.LiveStream
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.player.DialogButton
import com.nuvio.tv.ui.theme.NuvioMotion
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.isRtlLayout
import kotlinx.coroutines.delay

private const val BANNER_MS = 4_000L

/** A channel, full screen. The remote works as on a TV: up and down change channel, digits go to one. */
@Composable
fun LiveTvWatchScreen(
    viewModel: LiveTvViewModel,
    onBackPress: () -> Unit,
    onOpenPlayer: (LiveChannel, LiveStream) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val current by viewModel.current.collectAsStateWithLifecycle()
    val typedNumber by viewModel.typedNumber.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()

    val rootRequester = remember { FocusRequester() }
    var listOpen by remember { mutableStateOf(false) }
    var optionsFor by remember { mutableStateOf<Pair<LineupChannel, Int>?>(null) }
    var bannerRequests by remember { mutableIntStateOf(0) }
    var bannerVisible by remember { mutableStateOf(true) }
    val selectPress = remember { KeyPress() }
    val backPress = remember { KeyPress() }
    val previousKey = if (isRtlLayout()) AndroidKeyEvent.KEYCODE_DPAD_RIGHT else AndroidKeyEvent.KEYCODE_DPAD_LEFT

    val failed = playback == LivePlayback.Failed
    val currentItem = uiState.lineup.find(current?.key)

    LifecycleStartEffect(viewModel) {
        viewModel.onScreenStarted()
        onStopOrDispose { viewModel.onScreenStopped() }
    }

    // The banner stays while the channel starts, then for a few seconds of picture.
    LaunchedEffect(current?.key, bannerRequests, playback is LivePlayback.Playing) {
        bannerVisible = true
        if (playback is LivePlayback.Playing) {
            delay(BANNER_MS)
            bannerVisible = false
        }
    }

    // Buttons, list and dialog take focus while they are up; otherwise the picture has the remote.
    LaunchedEffect(failed, listOpen, optionsFor == null) {
        if (!failed && !listOpen && optionsFor == null) rootRequester.requestFocusAfterFrames(frames = 1)
    }

    fun goBack() {
        if (listOpen) listOpen = false else onBackPress()
    }
    BackHandler(onBack = ::goBack)

    fun openOptions() {
        currentItem?.let { optionsFor = it to -1 }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                val isDown = native.action == AndroidKeyEvent.ACTION_DOWN
                native.channelDigit()?.let { digit ->
                    if (isDown && native.repeatCount == 0) {
                        listOpen = false
                        // Typing the number of the channel already on shows its banner.
                        viewModel.typeDigit(digit, onTuned = { bannerRequests++ })
                    }
                    return@onPreviewKeyEvent true
                }
                when (native.keyCode) {
                    AndroidKeyEvent.KEYCODE_CHANNEL_UP -> {
                        if (isDown) viewModel.step(1)
                        return@onPreviewKeyEvent true
                    }
                    AndroidKeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        if (isDown) viewModel.step(-1)
                        return@onPreviewKeyEvent true
                    }
                    // Handled here because Compose would first use Back to move focus out of the
                    // list to the picture around it, and the viewer would have to press it twice.
                    AndroidKeyEvent.KEYCODE_BACK, AndroidKeyEvent.KEYCODE_ESCAPE -> {
                        backPress.onKey(native, onPress = ::goBack)
                        return@onPreviewKeyEvent true
                    }
                    AndroidKeyEvent.KEYCODE_LAST_CHANNEL -> {
                        if (isDown && native.repeatCount == 0) viewModel.tunePrevious()
                        return@onPreviewKeyEvent true
                    }
                }
                if (listOpen) return@onPreviewKeyEvent false
                when (native.keyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                        if (isDown) viewModel.step(1)
                        true
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (isDown) viewModel.step(-1)
                        true
                    }
                    AndroidKeyEvent.KEYCODE_MENU -> {
                        if (isDown && native.repeatCount == 0) openOptions()
                        true
                    }
                    AndroidKeyEvent.KEYCODE_INFO -> {
                        if (isDown) bannerRequests++
                        true
                    }
                    // The error screen's buttons use the rest.
                    else -> if (failed) {
                        false
                    } else {
                        when (native.keyCode) {
                            AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                            AndroidKeyEvent.KEYCODE_ENTER,
                            AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                selectPress.onKey(
                                    native,
                                    onPress = { listOpen = true },
                                    onLongPress = ::openOptions
                                )
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_LEFT, AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                                if (isDown && native.repeatCount == 0) {
                                    if (native.keyCode == previousKey) viewModel.tunePrevious() else bannerRequests++
                                }
                                true
                            }
                            else -> false
                        }
                    }
                }
            }
            .focusRequester(rootRequester)
            .focusable()
    ) {
        LiveTvVideo(player = player, inline = false, modifier = Modifier.fillMaxSize())

        if (playback == LivePlayback.Starting || playback == LivePlayback.Playing(buffering = true)) {
            LoadingIndicator(modifier = Modifier.align(Alignment.Center))
        }

        if (failed) {
            ChannelFailed(
                name = current?.name.orEmpty(),
                streamCount = viewModel.streamCount,
                takeFocus = !listOpen && optionsFor == null,
                onRetry = viewModel::retry,
                onHide = viewModel::hideCurrent
            )
        }

        AnimatedVisibility(
            visible = bannerVisible && !failed && !listOpen && current != null,
            enter = fadeIn(tween(NuvioMotion.tokens.durations.fast)),
            exit = fadeOut(tween(NuvioMotion.tokens.durations.medium)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            current?.let { channel ->
                val group = uiState.selectedGroupId
                ChannelBanner(
                    channel = channel,
                    number = currentItem?.number,
                    next = uiState.lineup.step(channel.key, 1, group)?.takeIf { it.key != channel.key },
                    previous = uiState.lineup.step(channel.key, -1, group)?.takeIf { it.key != channel.key }
                )
            }
        }

        if (typedNumber.isNotEmpty()) TypedNumber(typedNumber, Modifier.align(Alignment.TopEnd))

        AnimatedVisibility(
            visible = listOpen,
            enter = fadeIn(tween(NuvioMotion.tokens.durations.fast)),
            exit = fadeOut(tween(NuvioMotion.tokens.durations.fast))
        ) {
            ChannelListPanel(
                uiState = uiState,
                currentKey = current?.key,
                onPick = { item ->
                    listOpen = false
                    if (item.key == current?.key) bannerRequests++ else viewModel.tune(item.channel)
                },
                onOptions = { item, index -> optionsFor = item to index }
            )
        }
    }

    optionsFor?.let { (item, _) ->
        val isCurrent = item.key == current?.key
        ChannelOptionsDialog(
            item = item,
            lineup = uiState.lineup,
            onDismiss = { optionsFor = null },
            onToggleFavorite = { viewModel.toggleFavorite(item.channel) },
            onMove = { viewModel.moveFavorite(item.channel, it) },
            onHide = {
                listOpen = false
                if (isCurrent) viewModel.hideCurrent() else viewModel.setHidden(item.channel, true)
            },
            onNextStream = viewModel::tryNextStream.takeIf { isCurrent && viewModel.streamCount > 1 },
            onOpenPlayer = viewModel.currentStream?.takeIf { isCurrent }?.let { stream ->
                {
                    // Lets go of the decoder first: many TV boxes have only one.
                    viewModel.stopPlayback()
                    onOpenPlayer(item.channel, stream)
                }
            }
        )
    }
}

/** Tells a press of a key from a hold. A release with no press before it belongs to another screen. */
private class KeyPress {
    private var isPressed = false

    fun onKey(event: AndroidKeyEvent, onPress: () -> Unit, onLongPress: (() -> Unit)? = null) {
        when (event.action) {
            AndroidKeyEvent.ACTION_DOWN -> when {
                event.repeatCount == 0 -> isPressed = true
                onLongPress != null && isPressed && (event.isLongPress || event.repeatCount >= LONG_PRESS_REPEATS) -> {
                    isPressed = false
                    onLongPress()
                }
            }
            AndroidKeyEvent.ACTION_UP -> if (isPressed) {
                isPressed = false
                if (!event.isCanceled) onPress()
            }
        }
    }

    private companion object {
        /** For remotes that repeat the key but never flag it as a long press. */
        const val LONG_PRESS_REPEATS = 10
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun TypedNumber(number: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(150.dp)
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
            .padding(horizontal = NuvioTheme.spacing.xxl, vertical = NuvioTheme.spacing.xl),
        contentAlignment = Alignment.TopEnd
    ) {
        Text(text = number, style = MaterialTheme.typography.displayLarge, color = Color.White)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ChannelBanner(
    channel: LiveChannel,
    number: Int?,
    next: LineupChannel?,
    previous: LineupChannel?
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
            .padding(horizontal = NuvioTheme.spacing.xxl, vertical = NuvioTheme.spacing.xl),
        contentAlignment = Alignment.BottomCenter
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxl),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                    if (number != null) {
                        Text(
                            text = number.toString(),
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White.copy(alpha = 0.72f)
                        )
                    }
                    Text(
                        text = channel.name,
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                channel.description?.let { description ->
                    Text(
                        text = description,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.9f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (channel.genres.isNotEmpty()) {
                    Text(
                        text = channel.genres.joinToString(" • "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                next?.let { Neighbour(Icons.Default.KeyboardArrowUp, it) }
                previous?.let { Neighbour(Icons.Default.KeyboardArrowDown, it) }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Neighbour(icon: ImageVector, item: LineupChannel) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(
            text = item.number?.toString().orEmpty(),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White.copy(alpha = 0.9f)
        )
        Text(
            text = item.channel.name,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp)
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ChannelListPanel(
    uiState: LiveTvUiState,
    currentKey: String?,
    onPick: (LineupChannel) -> Unit,
    onOptions: (LineupChannel, Int) -> Unit
) {
    val focus = remember {
        ChannelListFocus().apply { target = ChannelListFocus.Target.Channel(currentKey) }
    }
    val listRequester = remember { FocusRequester() }
    val group = uiState.groups.firstOrNull { it.id == uiState.selectedGroupId }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.34f))) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .width(372.dp)
                .clip(RoundedCornerShape(topEnd = NuvioTheme.spacing.lg, bottomEnd = NuvioTheme.spacing.lg))
                .background(NuvioTheme.colors.BackgroundElevated)
                .padding(start = NuvioTheme.spacing.lg, end = NuvioTheme.spacing.lg, top = NuvioTheme.spacing.xl)
        ) {
            Text(
                text = if (group == null || group.kind == LiveTvGroupKind.ALL) {
                    stringResource(R.string.live_tv_all_channels)
                } else {
                    group.label()
                },
                style = MaterialTheme.typography.headlineSmall,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = NuvioTheme.spacing.md)
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))
            key(uiState.selectedGroupId) {
                LiveTvChannelList(
                    channels = uiState.channels,
                    groupId = uiState.selectedGroupId,
                    focus = focus,
                    listRequester = listRequester,
                    logoBackground = NuvioTheme.colors.SurfaceVariant,
                    onClick = onPick,
                    onLongClick = onOptions,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ChannelFailed(
    name: String,
    streamCount: Int,
    takeFocus: Boolean,
    onRetry: () -> Unit,
    onHide: () -> Unit
) {
    val retryRequester = remember { FocusRequester() }
    LaunchedEffect(takeFocus, name) {
        if (takeFocus) retryRequester.requestFocusAfterFrames()
    }
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.9f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            Text(
                text = stringResource(R.string.live_tv_not_working, name),
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xxl)
            )
            Text(
                text = if (streamCount == 0) {
                    stringResource(R.string.live_tv_no_streams)
                } else {
                    pluralStringResource(R.plurals.live_tv_streams_failed, streamCount, streamCount)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xxl)
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                DialogButton(
                    text = stringResource(R.string.live_tv_try_again),
                    onClick = onRetry,
                    isPrimary = true,
                    modifier = Modifier.focusRequester(retryRequester)
                )
                DialogButton(
                    text = stringResource(R.string.live_tv_hide_channel),
                    onClick = onHide,
                    isPrimary = false
                )
            }
            Text(
                text = stringResource(R.string.live_tv_change_channel_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.62f)
            )
        }
    }
}
