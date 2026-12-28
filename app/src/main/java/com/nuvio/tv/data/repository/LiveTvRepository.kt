package com.nuvio.tv.data.repository

import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.core.livetv.LiveChannel
import com.nuvio.tv.core.livetv.LiveTvRequest
import com.nuvio.tv.core.livetv.LiveTvSource
import com.nuvio.tv.core.livetv.isPlayableLiveUrl
import com.nuvio.tv.core.livetv.liveTvRequests
import com.nuvio.tv.core.livetv.mergeLiveChannels
import com.nuvio.tv.core.livetv.toLiveChannel
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.streams.supportsStreamResource
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.model.skipStep
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

data class LiveTvChannels(
    val channels: List<LiveChannel> = emptyList(),
    val sources: List<LiveTvSource> = emptyList(),
    val isLoading: Boolean = true,
    /** Every request failed, so an empty list says nothing about the add-ons' channels. */
    val failed: Boolean = false
)

/** One way to play a channel. Header values and keys can be private to the user: never log them. */
data class LiveStream(
    val url: String,
    val headers: Map<String, String>,
    val filename: String?,
    val declaredType: String?,
    val clearKeys: String?,
    val addonName: String
)

/** Lists the live channels of the installed add-ons and finds their streams. Nothing leaves the device. */
@Singleton
class LiveTvRepository internal constructor(
    private val addonRepository: AddonRepository,
    private val catalogRepository: CatalogRepository,
    private val streamRepository: StreamRepository,
    dispatcher: CoroutineDispatcher,
    private val elapsedRealtimeMs: () -> Long
) {
    @Inject
    constructor(
        addonRepository: AddonRepository,
        catalogRepository: CatalogRepository,
        streamRepository: StreamRepository
    ) : this(addonRepository, catalogRepository, streamRepository, Dispatchers.Default, SystemClock::elapsedRealtime)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _channels = MutableStateFlow(LiveTvChannels())
    val channels: StateFlow<LiveTvChannels> = _channels.asStateFlow()

    private var loadJob: Job? = null
    private var loadedRequests: List<LiveTvRequest>? = null
    private var loadedAtMs = 0L

    /** Loads the channel list, unless the one already held is recent and from the same add-ons. */
    @Synchronized
    fun load(addons: List<Addon>, force: Boolean = false) {
        val requests = addons.liveTvRequests()
        val sameRequests = requests.map { it.identity() } == loadedRequests?.map { it.identity() }
        val fresh = elapsedRealtimeMs() - loadedAtMs < MAX_AGE_MS && !_channels.value.failed
        if (sameRequests && !force && (fresh || loadJob?.isActive == true)) return
        loadJob?.cancel()
        loadedRequests = requests
        loadedAtMs = elapsedRealtimeMs()
        // A refresh swaps the finished list in, so numbers do not jump while someone is watching.
        val kept = if (sameRequests) _channels.value.channels else emptyList()
        _channels.value = LiveTvChannels(
            channels = kept,
            sources = requests.map { it.source }.distinct(),
            isLoading = requests.isNotEmpty()
        )
        if (requests.isEmpty()) return
        loadJob = scope.launch { fetchAll(requests, kept) }
    }

    private suspend fun fetchAll(requests: List<LiveTvRequest>, kept: List<LiveChannel>) {
        val sources = requests.map { it.source }.distinct()
        val pages = Array(requests.size) { emptyList<LiveChannel>() }
        val done = BooleanArray(requests.size)
        val succeeded = BooleanArray(requests.size)
        val mutex = Mutex()
        val startedAt = elapsedRealtimeMs()

        suspend fun publish(isFinal: Boolean) = mutex.withLock {
            if (!isFinal && kept.isNotEmpty()) return@withLock
            // Channels are numbered in add-on order, so a later catalog waits for the ones before it,
            // but not for ever: one dead add-on must not hold back the rest.
            val waited = elapsedRealtimeMs() - startedAt >= ORDER_GRACE_MS
            val firstPending = done.indexOfFirst { !it }
            val ready = if (isFinal || waited || firstPending < 0) pages.toList() else pages.take(firstPending + 1)
            val merged = mergeLiveChannels(ready)
            val failed = isFinal && succeeded.none { it }
            val shown = if (failed && kept.isNotEmpty()) kept else merged
            _channels.value = LiveTvChannels(shown, sources, isLoading = !isFinal, failed = failed && shown.isEmpty())
        }

        coroutineScope {
            val permits = Semaphore(MAX_PARALLEL_REQUESTS)
            requests.forEachIndexed { index, request ->
                launch {
                    permits.withPermit {
                        val ok = fetchPages(request) { channels ->
                            mutex.withLock { pages[index] = channels }
                            publish(isFinal = false)
                        }
                        mutex.withLock {
                            done[index] = true
                            succeeded[index] = ok
                        }
                    }
                    publish(isFinal = false)
                }
            }
        }
        publish(isFinal = true)
    }

    /** Reads a catalog to its end. Returns whether the add-on answered at all. */
    private suspend fun fetchPages(request: LiveTvRequest, onPage: suspend (List<LiveChannel>) -> Unit): Boolean {
        val seen = LinkedHashMap<String, LiveChannel>()
        var skip = 0
        repeat(MAX_PAGES) { page ->
            val row = when (val result = fetchPage(request, skip)) {
                is NetworkResult.Success -> result.data
                else -> return page > 0
            }
            val before = seen.size
            row.items.forEach { item ->
                item.toLiveChannel(request)?.let { seen.putIfAbsent(it.key, it) }
            }
            if (seen.size > before) onPage(seen.values.toList())
            // An add-on that ignores "skip" sends the same page again.
            if (seen.size == before || !row.hasMore || row.nextSkip <= skip) return true
            skip = row.nextSkip
        }
        return true
    }

    private suspend fun fetchPage(request: LiveTvRequest, skip: Int) =
        answerOrNull {
            catalogRepository.getCatalog(
                addonBaseUrl = request.addon.baseUrl,
                addonId = request.addon.id,
                addonName = request.addon.displayName,
                catalogId = request.catalog.id,
                catalogName = request.catalog.name,
                type = request.catalog.apiType,
                skip = skip,
                skipStep = request.catalog.skipStep(),
                extraArgs = request.extraArgs,
                supportsSkip = request.supportsSkip
            ).firstOrNull { it !is NetworkResult.Loading }
        }

    /** Streams for [channel], from its own add-on first and then from any other that knows it. */
    suspend fun findStreams(channel: LiveChannel): List<LiveStream> {
        val addons = addonRepository.getInstalledAddons().first().enabledAddons()
            .filter { it.supportsStreamResource(channel.type, channel.id) }
            .sortedByDescending { (if (it.id == channel.addonId) 1 else 0) + (if (it.baseUrl == channel.addonBaseUrl) 1 else 0) }
        for (addon in addons) {
            val result = answerOrNull {
                streamRepository.getStreamsFromAddon(addon, channel.type, channel.id)
            }
            val streams = (result as? NetworkResult.Success)?.data.orEmpty().toLiveStreams()
            if (streams.isNotEmpty()) return streams
        }
        // Some add-ons put the stream inside the channel's details; the full search reads those.
        return answerOrNull {
            streamRepository.getStreamsFromAllAddons(channel.type, channel.id, contentId = channel.id)
                .mapNotNull { result ->
                    (result as? NetworkResult.Success)?.data?.flatMap { it.streams }?.toLiveStreams()
                        ?.takeIf { it.isNotEmpty() }
                }
                .firstOrNull()
        }.orEmpty()
    }

    /** Null when an add-on is too slow or its answer cannot be read, so one bad add-on stops nothing else. */
    private suspend fun <T> answerOrNull(request: suspend () -> T): T? =
        try {
            withTimeoutOrNull(REQUEST_TIMEOUT_MS) { request() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Live TV request failed: ${error.javaClass.simpleName}")
            null
        }

    private fun LiveTvRequest.identity() = listOf(addon.baseUrl, addon.displayName, source.key, source.name, extraArgs)

    private companion object {
        const val TAG = "LiveTvRepository"
        const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
        const val REQUEST_TIMEOUT_MS = 20_000L
        const val ORDER_GRACE_MS = 6_000L
        const val MAX_PARALLEL_REQUESTS = 4
        const val MAX_PAGES = 100
    }
}

internal fun List<Stream>.toLiveStreams(): List<LiveStream> =
    mapNotNull { stream ->
        val url = stream.url?.trim()?.takeIf(::isPlayableLiveUrl) ?: return@mapNotNull null
        LiveStream(
            url = url,
            headers = stream.behaviorHints?.proxyHeaders?.request.orEmpty(),
            filename = stream.behaviorHints?.filename,
            declaredType = stream.declaredType,
            clearKeys = stream.behaviorHints?.clearKeys,
            addonName = stream.addonName
        )
    }.distinctBy { it.url to it.headers }
