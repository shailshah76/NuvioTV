package com.nuvio.tv.data.repository

import com.nuvio.tv.core.livetv.LiveChannel
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import com.nuvio.tv.domain.repository.StreamRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTvRepositoryTest {
    private val streams = mockk<StreamRepository>()
    private val addons = mockk<AddonRepository>()
    private val calls = mutableListOf<String>()

    private fun addon(id: String, vararg catalogs: String) = Addon(
        id = id, name = id, version = "1", description = null, logo = null, baseUrl = "https://$id.example",
        catalogs = catalogs.map {
            CatalogDescriptor(ContentType.TV, "tv", it, it, extra = listOf(CatalogExtra("skip")))
        },
        types = listOf(ContentType.TV),
        resources = listOf(AddonResource("stream", listOf("tv"), null))
    )

    private fun meta(id: String) = MetaPreview(
        id = id, type = ContentType.TV, name = id, poster = null, posterShape = PosterShape.SQUARE,
        background = null, logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList()
    )

    private fun stream(url: String?) = Stream(
        name = null, title = null, description = null, url = url, ytId = null, infoHash = null, fileIdx = null,
        externalUrl = null, behaviorHints = null, addonName = "a", addonLogo = null
    )

    /** Answers each catalog from [pages]: its pages in order, or a failure when it has none. */
    private fun TestScope.repository(
        pages: Map<String, List<List<String>>>,
        delays: Map<String, Long> = emptyMap()
    ): LiveTvRepository {
        val catalogs = mockk<CatalogRepository>()
        every {
            catalogs.getCatalog(
                addonBaseUrl = any(), addonId = any(), addonName = any(), catalogId = any(), catalogName = any(),
                type = any(), skip = any(), skipStep = any(), extraArgs = any(), supportsSkip = any(), posterScreen = any()
            )
        } answers {
            val catalogId = arg<String>(3)
            val skip = arg<Int>(6)
            flow {
                emit(NetworkResult.Loading)
                calls += "$catalogId@$skip"
                delay(delays[catalogId] ?: 0)
                val all = pages[catalogId]
                if (all == null) {
                    emit(NetworkResult.Error("down"))
                    return@flow
                }
                var start = 0
                val page = all.firstOrNull { p -> (start == skip).also { start += p.size } }.orEmpty()
                emit(
                    NetworkResult.Success(
                        CatalogRow(
                            addonId = "a", addonName = "a", addonBaseUrl = "u", catalogId = catalogId,
                            catalogName = catalogId, type = ContentType.TV, items = page.map(::meta),
                            hasMore = page.isNotEmpty(), nextSkip = skip + page.size
                        )
                    )
                )
            } as Flow<NetworkResult<CatalogRow>>
        }
        return LiveTvRepository(addons, catalogs, streams, StandardTestDispatcher(testScheduler)) { currentTime }
    }

    private fun LiveTvRepository.ids() = channels.value.channels.map { it.id }

    @Test
    fun `reads every page of every catalog in add-on order`() = runTest {
        val repository = repository(
            mapOf("one" to listOf(listOf("a", "b"), listOf("c")), "two" to listOf(listOf("d"))),
            delays = mapOf("one" to 500)
        )
        repository.load(listOf(addon("x", "one", "two")))
        advanceTimeBy(100)
        assertEquals("the second catalog waits for the first", emptyList<String>(), repository.ids())
        advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "d"), repository.ids())
        assertFalse(repository.channels.value.isLoading)
    }

    @Test
    fun `a slow add-on does not hold back the others for ever`() = runTest {
        val repository = repository(
            mapOf("slow" to listOf(listOf("a")), "mid" to listOf(listOf("b"))),
            delays = mapOf("slow" to 15_000, "mid" to 7_000)
        )
        repository.load(listOf(addon("x", "slow", "mid")))
        advanceTimeBy(7_500)
        assertEquals(listOf("b"), repository.ids())
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), repository.ids())
    }

    @Test
    fun `one dead catalog leaves the rest working`() = runTest {
        val repository = repository(mapOf("ok" to listOf(listOf("a"))))
        repository.load(listOf(addon("x", "dead", "ok")))
        advanceUntilIdle()
        assertEquals(listOf("a"), repository.ids())
        assertFalse(repository.channels.value.failed)
    }

    @Test
    fun `nothing reachable is reported as a failure and tried again`() = runTest {
        val repository = repository(emptyMap())
        val installed = listOf(addon("x", "dead"))
        repository.load(installed)
        advanceUntilIdle()
        assertTrue(repository.channels.value.failed)
        val before = calls.size
        repository.load(installed)
        advanceUntilIdle()
        assertTrue(calls.size > before)
    }

    @Test
    fun `the same add-ons are not loaded twice`() = runTest {
        val repository = repository(mapOf("one" to listOf(listOf("a"))))
        repository.load(listOf(addon("x", "one")))
        advanceUntilIdle()
        val before = calls.size
        repository.load(listOf(addon("x", "one")))
        advanceUntilIdle()
        assertEquals(before, calls.size)
        repository.load(emptyList())
        assertEquals(emptyList<String>(), repository.ids())
        assertFalse(repository.channels.value.isLoading)
    }

    @Test
    fun `only playable web streams are used, from the next add-on if need be`() = runTest {
        val own = addon("own", "one")
        val other = addon("other", "one")
        every { addons.getInstalledAddons() } returns flowOf(listOf(other, own))
        coEvery { streams.getStreamsFromAddon(own, "tv", "a") } returns
            NetworkResult.Success(listOf(stream("file:///sdcard/x"), stream(null)))
        coEvery { streams.getStreamsFromAddon(other, "tv", "a") } returns
            NetworkResult.Success(listOf(stream("https://ok/a.m3u8"), stream("https://ok/a.m3u8")))
        val channel = LiveChannel("own", own.baseUrl, "tv", "a", "a", null, null, emptyList(), emptySet())
        assertEquals(listOf("https://ok/a.m3u8"), repository(emptyMap()).findStreams(channel).map { it.url })
        coVerify(exactly = 1) { streams.getStreamsFromAddon(own, "tv", "a") }
    }

    @Test
    fun `an add-on whose answer cannot be read does not stop the others`() = runTest {
        val bad = addon("bad", "one")
        val good = addon("good", "one")
        every { addons.getInstalledAddons() } returns flowOf(listOf(bad, good))
        coEvery { streams.getStreamsFromAddon(bad, "tv", "a") } throws IllegalStateException("unreadable")
        coEvery { streams.getStreamsFromAddon(good, "tv", "a") } returns
            NetworkResult.Success(listOf(stream("https://ok/a.m3u8")))
        val channel = LiveChannel("bad", bad.baseUrl, "tv", "a", "a", null, null, emptyList(), emptySet())
        assertEquals(listOf("https://ok/a.m3u8"), repository(emptyMap()).findStreams(channel).map { it.url })
    }

    @Test
    fun `no streams anywhere gives an empty list`() = runTest {
        every { addons.getInstalledAddons() } returns flowOf(listOf(addon("own", "one")))
        coEvery { streams.getStreamsFromAddon(any(), any(), any()) } returns NetworkResult.Error("down")
        every { streams.getStreamsFromAllAddons(any(), any(), contentId = any()) } returns emptyFlow()
        val channel = LiveChannel("own", "", "tv", "a", "a", null, null, emptyList(), emptySet())
        assertEquals(emptyList<LiveStream>(), repository(emptyMap()).findStreams(channel))
    }
}
