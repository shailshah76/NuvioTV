package com.nuvio.tv.core.livetv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvLineupTest {
    private val sources = listOf(
        LiveTvSource("addon|tv|india", "India", "IPTV"),
        LiveTvSource("addon|tv|usa", "USA", "IPTV")
    )

    private fun channel(
        id: String,
        source: String = "india",
        genres: List<String> = emptyList()
    ) = LiveChannel(
        addonId = "addon",
        addonBaseUrl = "https://example.com/secret-token",
        type = "tv",
        id = id,
        name = id.uppercase(),
        logo = null,
        description = null,
        genres = genres,
        sourceKeys = setOf("addon|tv|$source")
    )

    private fun key(id: String) = liveChannelKey("addon", "tv", id)

    private fun lineup(settings: LiveTvSettings = LiveTvSettings(), vararg channels: LiveChannel) =
        LiveTvLineup.build(channels.toList(), sources, settings)

    private fun LiveTvLineup.numbers() = visible.map { it.number to it.channel.id }

    @Test
    fun `channels are numbered in add-on order`() {
        assertEquals(listOf(1 to "a", 2 to "b"), lineup(LiveTvSettings(), channel("a"), channel("b")).numbers())
    }

    @Test
    fun `favourites take the first numbers in the viewer's order`() {
        val result = lineup(
            LiveTvSettings(favorites = listOf(key("c"), key("gone"), key("b"))),
            channel("a"), channel("b"), channel("c")
        )
        assertEquals(listOf(1 to "c", 2 to "b", 3 to "a"), result.numbers())
        assertEquals(listOf("c", "b"), result.channelsIn(LiveTvLineup.GROUP_FAVORITES).map { it.channel.id })
    }

    @Test
    fun `hidden channels lose their number and close the gap`() {
        val result = lineup(
            LiveTvSettings(hiddenChannels = setOf(key("b"))),
            channel("a"), channel("b"), channel("c")
        )
        assertEquals(listOf(1 to "a", 2 to "c"), result.numbers())
        assertNull(result.find(key("b"))?.number)
        assertEquals(3, result.channelsIn(LiveTvLineup.GROUP_ALL, includeHidden = true).size)
    }

    @Test
    fun `hiding a source hides its channels`() {
        val result = lineup(
            LiveTvSettings(hiddenGroups = setOf(sourceGroupId("addon|tv|usa"))),
            channel("a"), channel("b", source = "usa")
        )
        assertEquals(listOf(1 to "a"), result.numbers())
    }

    @Test
    fun `a channel stays while one of its genres is shown`() {
        val settings = LiveTvSettings(hiddenGroups = setOf(genreGroupId("Shopping")))
        val result = lineup(
            settings,
            channel("a", genres = listOf("Shopping")),
            channel("b", genres = listOf("shopping ", "News"))
        )
        assertEquals(listOf(1 to "b"), result.numbers())
        // The hidden group stays listed so it can be turned back on.
        assertTrue(result.groups.single { it.id == genreGroupId("shopping") }.isHidden)
    }

    @Test
    fun `stepping wraps at both ends`() {
        val result = lineup(LiveTvSettings(), channel("a"), channel("b"), channel("c"))
        assertEquals("a", result.step(key("c"), 1)?.channel?.id)
        assertEquals("c", result.step(key("a"), -1)?.channel?.id)
    }

    @Test
    fun `stepping stays in the group the channel was opened from`() {
        val result = lineup(LiveTvSettings(), channel("a"), channel("b", source = "usa"), channel("c"))
        val india = sourceGroupId("addon|tv|india")
        assertEquals("c", result.step(key("a"), 1, india)?.channel?.id)
        // Jumped by number to a channel outside the group.
        assertEquals("c", result.step(key("b"), 1, india)?.channel?.id)
    }

    @Test
    fun `stepping from a channel that was just hidden goes to its neighbours`() {
        val result = lineup(
            LiveTvSettings(hiddenChannels = setOf(key("b"))),
            channel("a"), channel("b"), channel("c")
        )
        assertEquals("c", result.step(key("b"), 1)?.channel?.id)
        assertEquals("a", result.step(key("b"), -1)?.channel?.id)
    }

    @Test
    fun `stepping an empty lineup does nothing`() {
        assertNull(LiveTvLineup.EMPTY.step(null, 1))
        assertNull(lineup(LiveTvSettings(hiddenChannels = setOf(key("a"))), channel("a")).step(key("a"), 1))
    }

    @Test
    fun `channel numbers resolve within range only`() {
        val result = lineup(LiveTvSettings(), channel("a"), channel("b"))
        assertEquals("b", result.findByNumber(2)?.channel?.id)
        assertNull(result.findByNumber(0))
        assertNull(result.findByNumber(3))
    }

    @Test
    fun `a channel in two catalogs is listed once with both sources`() {
        val merged = mergeLiveChannels(
            listOf(
                listOf(channel("a", genres = listOf("News"))),
                listOf(channel("a", source = "usa", genres = listOf("news", "World")).copy(logo = "logo"))
            )
        )
        assertEquals(1, merged.size)
        assertEquals(setOf("addon|tv|india", "addon|tv|usa"), merged.single().sourceKeys)
        assertEquals(listOf("News", "World"), merged.single().genres)
        assertEquals("logo", merged.single().logo)
    }

    @Test
    fun `sources with the same name show their add-on`() {
        val groups = LiveTvLineup.build(
            listOf(channel("a"), channel("b", source = "other")),
            listOf(LiveTvSource("addon|tv|india", "TV", "One"), LiveTvSource("addon|tv|other", "TV", "Two")),
            LiveTvSettings()
        ).groups
        assertEquals(
            listOf("TV (One)", "TV (Two)"),
            groups.filter { it.kind == LiveTvGroupKind.SOURCE }.map { it.name }
        )
    }

    @Test
    fun `moving a favourite skips ones that are not on screen`() {
        val settings = LiveTvSettings(favorites = listOf("a", "gone", "b"))
        assertEquals(listOf("b", "a", "gone"), settings.moveFavorite("b", -1, listOf("a", "b")).favorites)
        assertEquals(listOf("gone", "b", "a"), settings.moveFavorite("a", 1, listOf("a", "b")).favorites)
        assertSame(settings, settings.moveFavorite("a", -1, listOf("a", "b")))
    }

    @Test
    fun `toggles are reversible`() {
        val settings = LiveTvSettings()
        assertEquals(settings, settings.toggleFavorite("a").toggleFavorite("a"))
        val a = channel("a")
        assertEquals(settings, settings.setChannelHidden(a, true).setChannelHidden(a, false))
        assertEquals(settings, settings.setGroupHidden("g", true, listOf(a)).setGroupHidden("g", false, listOf(a)))
    }

    @Test
    fun `one channel can be kept from a hidden group`() {
        val a = channel("a", genres = listOf("Shopping"))
        val b = channel("b", genres = listOf("Shopping"))
        val shopping = genreGroupId("Shopping")
        val kept = LiveTvSettings().setGroupHidden(shopping, true, listOf(a, b)).setChannelHidden(a, false)
        assertEquals(listOf(1 to "a"), lineup(kept, a, b).numbers())
        assertEquals(emptyList<Any>(), lineup(kept.setGroupHidden(shopping, true, listOf(a, b)), a, b).numbers())
        assertEquals(emptyList<Any>(), lineup(kept.setChannelHidden(a, true), a, b).numbers())
    }

    @Test
    fun `a single source is not listed as a group of its own`() {
        val groups = lineup(LiveTvSettings(), channel("a"), channel("b")).groups
        assertEquals(listOf(LiveTvGroupKind.ALL, LiveTvGroupKind.FAVORITES), groups.map { it.kind })
    }

    @Test
    fun `only web addresses are playable`() {
        assertTrue(isPlayableLiveUrl("https://example.com/a.m3u8"))
        assertTrue(isPlayableLiveUrl(" HTTP://example.com/a.ts"))
        assertFalse(isPlayableLiveUrl("file:///data/data/com.nuvio.tv/files/secret"))
        assertFalse(isPlayableLiveUrl("content://settings/secure"))
        assertFalse(isPlayableLiveUrl("magnet:?xt=urn:btih:abc"))
        assertFalse(isPlayableLiveUrl(null))
    }

    @Test
    fun `saved keys never hold the add-on address`() {
        assertFalse(channel("a").key.contains("secret-token"))
    }

    @Test
    fun `typed digits drop leading zeros and stay short`() {
        assertEquals("", appendChannelDigit("", 0))
        assertEquals("12", appendChannelDigit("1", 2))
        assertEquals("23456", appendChannelDigit("12345", 6))
    }
}
