package com.nuvio.tv.ui.screens.livetv

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.livetv.LineupChannel
import com.nuvio.tv.core.livetv.LiveChannel
import com.nuvio.tv.core.livetv.LiveTvGroup
import com.nuvio.tv.core.livetv.LiveTvLineup
import com.nuvio.tv.core.livetv.LiveTvSettings
import com.nuvio.tv.core.livetv.appendChannelDigit
import com.nuvio.tv.core.livetv.hasLiveTvCatalogs
import com.nuvio.tv.core.livetv.moveFavorite
import com.nuvio.tv.core.livetv.setChannelHidden
import com.nuvio.tv.core.livetv.setGroupHidden
import com.nuvio.tv.core.livetv.toggleFavorite
import com.nuvio.tv.data.local.LiveTvPreferences
import com.nuvio.tv.data.repository.LiveStream
import com.nuvio.tv.data.repository.LiveTvRepository
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class LiveTvUiState(
    val lineup: LiveTvLineup = LiveTvLineup.EMPTY,
    val groups: List<LiveTvGroup> = emptyList(),
    val selectedGroupId: String = LiveTvLineup.GROUP_ALL,
    val channels: List<LineupChannel> = emptyList(),
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val lastChannelKey: String? = null,
    /** False until saved choices are read, so nothing hidden flashes up first. */
    val isReady: Boolean = false
)

@HiltViewModel
class LiveTvViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: LiveTvRepository,
    private val preferences: LiveTvPreferences,
    private val addonRepository: AddonRepository
) : ViewModel() {

    private val livePlayer = LiveTvPlayer(context, viewModelScope)
    internal val player = livePlayer.player
    internal val playback = livePlayer.playback

    private val selectedGroup = MutableStateFlow(LiveTvLineup.GROUP_ALL)

    val uiState: StateFlow<LiveTvUiState> =
        combine(repository.channels, preferences.settings, selectedGroup) { loaded, settings, groupId ->
            val lineup = LiveTvLineup.build(loaded.channels, loaded.sources, settings)
            val groups = lineup.groups.filterNot { it.isHidden }
            val group = groups.firstOrNull { it.id == groupId }?.id ?: LiveTvLineup.GROUP_ALL
            LiveTvUiState(
                lineup = lineup,
                groups = groups,
                selectedGroupId = group,
                channels = lineup.channelsIn(group),
                isLoading = loaded.isLoading,
                loadFailed = loaded.failed,
                lastChannelKey = settings.lastChannel,
                isReady = true
            )
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvUiState())

    private val _current = MutableStateFlow<LiveChannel?>(null)
    /** The channel being watched, kept even if it has just been hidden. */
    val current: StateFlow<LiveChannel?> = _current.asStateFlow()

    private val _typedNumber = MutableStateFlow("")
    val typedNumber: StateFlow<String> = _typedNumber.asStateFlow()

    private var addons: List<Addon> = emptyList()
    private var previous: LiveChannel? = null
    private var tuneJob: Job? = null
    private var typeJob: Job? = null
    private var stopJob: Job? = null
    private var visibleScreens = 0
    private var isStopped = true

    init {
        viewModelScope.launch {
            addonRepository.getInstalledAddons().collect { installed ->
                // The list is empty for a moment at start; loading "nothing" would show an empty screen.
                if (installed.none { it.hasLiveTvCatalogs() } && !addonRepository.installedAddonsLoaded.value) return@collect
                addons = installed
                repository.load(installed)
            }
        }
        viewModelScope.launch {
            // Turn on with the last channel, like a TV, unless the viewer picks one first.
            val last = preferences.settings.first().lastChannel ?: return@launch
            val item = uiState.first { it.lineup.find(last)?.isHidden == false }.lineup.find(last) ?: return@launch
            if (_current.value == null) tune(item.channel)
        }
        viewModelScope.launch {
            playback.collect { state ->
                // Only a channel that played is worth coming back to.
                if (state is LivePlayback.Playing) _current.value?.let { remember(it) }
            }
        }
    }

    fun refresh() = repository.load(addons, force = true)

    fun selectGroup(groupId: String) {
        selectedGroup.value = groupId
    }

    fun tune(channel: LiveChannel, settleMs: Long = 0L) {
        clearTypedNumber()
        val old = _current.value
        if (old?.key == channel.key && playback.value !in setOf(LivePlayback.Idle, LivePlayback.Failed)) return
        if (old != null && old.key != channel.key) previous = old
        _current.value = channel
        start(channel, settleMs)
    }

    private fun start(channel: LiveChannel, settleMs: Long = 0L) {
        tuneJob?.cancel()
        // Not on screen yet: onScreenStarted plays it.
        if (visibleScreens == 0) return
        isStopped = false
        livePlayer.tuning()
        tuneJob = viewModelScope.launch {
            // While the viewer flips through channels, only look up the one they stop at.
            delay(settleMs)
            livePlayer.play(repository.findStreams(channel))
        }
    }

    fun step(delta: Int) {
        val state = uiState.value
        val item = state.lineup.step(_current.value?.key, delta, state.selectedGroupId) ?: return
        if (item.key == _current.value?.key) return
        tune(item.channel, SETTLE_MS)
    }

    fun tunePrevious() {
        previous?.let { tune(it) }
    }

    fun retry() {
        _current.value?.let { start(it) }
    }

    fun tryNextStream() = livePlayer.playNextStream()

    val streamCount: Int get() = livePlayer.streamCount
    val currentStream: LiveStream? get() = livePlayer.currentStream

    fun toggleFavorite(channel: LiveChannel) = edit { it.toggleFavorite(channel.key) }

    fun moveFavorite(channel: LiveChannel, delta: Int) {
        val shown = uiState.value.lineup.channelsIn(LiveTvLineup.GROUP_FAVORITES).map { it.key }
        edit { it.moveFavorite(channel.key, delta, shown) }
    }

    fun setHidden(channel: LiveChannel, hidden: Boolean) = edit { it.setChannelHidden(channel, hidden) }

    /** Hides the channel being watched and goes on to the next one. */
    fun hideCurrent() {
        val channel = _current.value ?: return
        step(1)
        setHidden(channel, true)
        if (previous?.key == channel.key) previous = null
    }

    fun setGroupHidden(groupId: String, hidden: Boolean) {
        val members = uiState.value.lineup.channelsIn(groupId, includeHidden = true).map { it.channel }
        edit { it.setGroupHidden(groupId, hidden, members) }
    }

    private fun edit(transform: (LiveTvSettings) -> LiveTvSettings) {
        viewModelScope.launch { preferences.update(transform) }
    }

    private suspend fun remember(channel: LiveChannel) =
        preferences.update { if (it.lastChannel == channel.key) it else it.copy(lastChannel = channel.key) }

    /** Adds a digit from the remote and, after a pause, goes to that channel. */
    fun typeDigit(digit: Int, onTuned: () -> Unit = {}) {
        _typedNumber.value = appendChannelDigit(_typedNumber.value, digit)
        typeJob?.cancel()
        typeJob = viewModelScope.launch {
            delay(TYPING_PAUSE_MS)
            val item = _typedNumber.value.toIntOrNull()?.let { uiState.value.lineup.findByNumber(it) }
            _typedNumber.value = ""
            if (item != null) {
                tune(item.channel)
                onTuned()
            }
        }
    }

    private fun clearTypedNumber() {
        // Called from the typing job itself too, which ends right after.
        _typedNumber.value = ""
    }

    /** The guide and the full screen share the player, so it stops only once neither is showing. */
    fun onScreenStarted() {
        visibleScreens++
        stopJob?.cancel()
        if (isStopped) _current.value?.let { start(it) }
    }

    fun onScreenStopped() {
        visibleScreens = (visibleScreens - 1).coerceAtLeast(0)
        if (visibleScreens > 0) return
        stopJob?.cancel()
        stopJob = viewModelScope.launch {
            delay(HANDOVER_MS)
            stopPlayback()
        }
    }

    /** Frees the decoder at once, for another player about to open. */
    fun stopPlayback() {
        tuneJob?.cancel()
        typeJob?.cancel()
        _typedNumber.value = ""
        isStopped = true
        livePlayer.release()
    }

    override fun onCleared() {
        livePlayer.release()
    }

    private companion object {
        const val SETTLE_MS = 350L
        const val TYPING_PAUSE_MS = 1_500L
        const val HANDOVER_MS = 700L
    }
}
