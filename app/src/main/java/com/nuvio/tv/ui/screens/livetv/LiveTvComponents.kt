package com.nuvio.tv.ui.screens.livetv

import android.view.KeyEvent as AndroidKeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.OptIn as AndroidXOptIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.livetv.LineupChannel
import com.nuvio.tv.core.livetv.LiveTvLineup
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * The live picture. [inline] draws it as part of the page, so it can be clipped to round corners;
 * full screen uses a surface of its own, which is cheaper and keeps HDR.
 */
@AndroidXOptIn(UnstableApi::class)
@Composable
internal fun LiveTvVideo(player: Player?, inline: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            val view = if (inline) {
                LayoutInflater.from(context).inflate(R.layout.trailer_player_view, null) as PlayerView
            } else {
                PlayerView(context).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                }
            }
            view.apply {
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        },
        update = { view ->
            if (view.player !== player) view.player = player
            view.keepScreenOn = player != null
        },
        onRelease = { view ->
            view.player = null
            view.keepScreenOn = false
        },
        modifier = modifier.focusProperties { canFocus = false }
    )
}

/** The digit of a number key on the remote, or null for any other key. */
internal fun AndroidKeyEvent.channelDigit(): Int? = when (keyCode) {
    in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> keyCode - AndroidKeyEvent.KEYCODE_0
    in AndroidKeyEvent.KEYCODE_NUMPAD_0..AndroidKeyEvent.KEYCODE_NUMPAD_9 -> keyCode - AndroidKeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ChannelOptionsDialog(
    item: LineupChannel,
    lineup: LiveTvLineup,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onMove: (Int) -> Unit,
    onHide: () -> Unit,
    onNextStream: (() -> Unit)? = null,
    onOpenPlayer: (() -> Unit)? = null
) {
    val firstRequester = remember { FocusRequester() }
    val favorites = remember(lineup) { lineup.channelsIn(LiveTvLineup.GROUP_FAVORITES) }
    val place = favorites.indexOfFirst { it.key == item.key }

    LaunchedEffect(Unit) { firstRequester.requestFocusAfterFrames() }

    NuvioDialog(
        onDismiss = onDismiss,
        title = item.channel.name,
        subtitle = item.number?.let { stringResource(R.string.live_tv_channel_number, it) }
            ?: stringResource(R.string.live_tv_hidden)
    ) {
        OptionButton(
            text = stringResource(if (item.isFavorite) R.string.live_tv_remove_favorite else R.string.live_tv_add_favorite),
            modifier = Modifier.focusRequester(firstRequester),
            onClick = { onDismiss(); onToggleFavorite() }
        )
        // Only favourites can be moved: they are the channels the viewer puts in order.
        listOf(-1, 1).forEach { delta ->
            val number = if (place >= 0) favorites.getOrNull(place + delta)?.number else null
            if (number != null) {
                OptionButton(stringResource(R.string.live_tv_move_to, number)) { onDismiss(); onMove(delta) }
            }
        }
        OptionButton(stringResource(R.string.live_tv_hide_channel)) { onDismiss(); onHide() }
        onNextStream?.let { next ->
            OptionButton(stringResource(R.string.live_tv_next_stream)) { onDismiss(); next() }
        }
        onOpenPlayer?.let { open ->
            OptionButton(stringResource(R.string.live_tv_open_player)) { onDismiss(); open() }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun OptionButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = ButtonDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            contentColor = NuvioTheme.colors.TextPrimary
        ),
        scale = ButtonDefaults.scale(focusedScale = 1f)
    ) {
        Text(text)
    }
}
