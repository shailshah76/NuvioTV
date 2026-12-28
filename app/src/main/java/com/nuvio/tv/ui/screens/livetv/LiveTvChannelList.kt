package com.nuvio.tv.ui.screens.livetv

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.core.livetv.LineupChannel
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.flow.first

private const val KEY_REPEAT_THROTTLE_MS = 80L

/** Where the channel list should put focus next; held by the screen so it outlives a group change. */
@Stable
internal class ChannelListFocus {
    sealed interface Target {
        /** The channel with [key], or the first one if it is not listed. */
        data class Channel(val key: String?, val groupId: String? = null) : Target

        /** The row that takes the place of [removedKey], once that is gone. */
        data class Replacing(val removedKey: String, val index: Int) : Target
    }

    var target by mutableStateOf<Target?>(null)
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun LiveTvChannelList(
    channels: List<LineupChannel>,
    groupId: String,
    focus: ChannelListFocus,
    listRequester: FocusRequester,
    logoBackground: Color,
    onClick: (LineupChannel) -> Unit,
    onLongClick: (LineupChannel, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val rowRequester = remember { FocusRequester() }
    var focusedIndex by remember { mutableIntStateOf(0) }
    var focusedKey by remember { mutableStateOf<String?>(null) }
    var hasFocus by remember { mutableStateOf(false) }
    val lastKeyRepeatTime = remember { longArrayOf(0L) }

    LaunchedEffect(focus.target, channels) {
        val target = focus.target ?: return@LaunchedEffect
        if (channels.isEmpty()) return@LaunchedEffect
        val index = when (target) {
            is ChannelListFocus.Target.Channel -> {
                if (target.groupId != null && target.groupId != groupId) return@LaunchedEffect
                channels.indexOfFirst { it.key == target.key }.coerceAtLeast(0)
            }
            is ChannelListFocus.Target.Replacing -> {
                if (channels.any { it.key == target.removedKey }) return@LaunchedEffect
                target.index.coerceIn(channels.indices)
            }
        }
        focusedIndex = index
        listState.showRow(index)
        rowRequester.requestFocusAfterFrames(frames = 1)
        focus.target = null
    }

    // A channel that became a favourite, or was moved, takes focus with it to its new place.
    LaunchedEffect(channels) {
        if (!hasFocus) return@LaunchedEffect
        val index = channels.indexOfFirst { it.key == focusedKey }
        if (index >= 0 && index != focusedIndex) {
            focusedIndex = index
            listState.showRow(index)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .focusRequester(listRequester)
            .focusRestorer(rowRequester)
            .focusGroup()
            .onFocusChanged { hasFocus = it.hasFocus }
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.action == AndroidKeyEvent.ACTION_DOWN && native.repeatCount > 0 &&
                    (native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_UP || native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN)
                ) {
                    if (native.eventTime - lastKeyRepeatTime[0] < KEY_REPEAT_THROTTLE_MS) return@onPreviewKeyEvent true
                    lastKeyRepeatTime[0] = native.eventTime
                }
                false
            },
        contentPadding = PaddingValues(top = NuvioTheme.spacing.xxs, bottom = NuvioTheme.spacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        itemsIndexed(channels, key = { _, item -> item.key }, contentType = { _, _ -> "channel" }) { index, item ->
            ChannelRow(
                item = item,
                logoBackground = logoBackground,
                onClick = { onClick(item) },
                onLongClick = { onLongClick(item, index) },
                modifier = Modifier
                    .then(if (index == focusedIndex) Modifier.focusRequester(rowRequester) else Modifier)
                    .onFocusChanged {
                        if (it.isFocused) {
                            focusedIndex = index
                            focusedKey = item.key
                        }
                    }
            )
        }
    }
}

/** Scrolls [index] into the upper half of the list, and returns once it is laid out. */
private suspend fun LazyListState.showRow(index: Int) {
    if (layoutInfo.visibleItemsInfo.none { it.index == index && it.offset >= 0 && it.offset + it.size <= layoutInfo.viewportEndOffset }) {
        scrollToItem((index - 2).coerceAtLeast(0))
    }
    snapshotFlow { layoutInfo.visibleItemsInfo.any { it.index == index } }.first { it }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ChannelRow(
    item: LineupChannel,
    logoBackground: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(NuvioTheme.radii.xl)
    Card(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .onFocusChanged { isFocused = it.isFocused },
        colors = CardDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            pressedContainerColor = NuvioTheme.colors.FocusBackground
        ),
        border = CardDefaults.border(
            focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)
        ),
        shape = CardDefaults.shape(shape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = NuvioTheme.spacing.sm, end = NuvioTheme.spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = item.number?.toString().orEmpty(),
                style = MaterialTheme.typography.labelLarge,
                color = NuvioTheme.colors.TextTertiary,
                textAlign = TextAlign.End,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(36.dp)
            )
            ChannelLogo(item.channel.logo, logoBackground, Modifier.width(68.dp).height(38.dp))
            Text(
                text = item.channel.name,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                color = if (isFocused) NuvioTheme.colors.TextPrimary else NuvioTheme.extendedColors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun ChannelLogo(url: String?, background: Color, modifier: Modifier = Modifier) {
    var loaded by remember(url) { mutableStateOf(false) }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(NuvioTheme.radii.sm))
            .background(background),
        contentAlignment = Alignment.Center
    ) {
        if (!loaded) {
            Icon(
                imageVector = Icons.Default.LiveTv,
                contentDescription = null,
                tint = NuvioTheme.colors.TextDisabled,
                modifier = Modifier.size(NuvioTheme.sizes.icons.sm)
            )
        }
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                modifier = Modifier.fillMaxSize().padding(NuvioTheme.spacing.xs)
            )
        }
    }
}
