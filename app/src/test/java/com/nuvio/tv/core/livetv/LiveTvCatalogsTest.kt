package com.nuvio.tv.core.livetv

import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvCatalogsTest {
    private fun catalog(type: String = "tv", id: String = "c", extra: List<CatalogExtra> = emptyList()) =
        CatalogDescriptor(type = ContentType.fromString(type), rawType = type, id = id, name = id, extra = extra)

    private fun addon(vararg catalogs: CatalogDescriptor, enabled: Boolean = true) = Addon(
        id = "iptv", name = "IPTV", version = "1", description = null, logo = null,
        baseUrl = "https://example.com", catalogs = catalogs.toList(), types = emptyList(),
        resources = emptyList(), enabled = enabled
    )

    @Test
    fun `only live types count`() {
        assertTrue(addon(catalog("movie"), catalog("tv")).hasLiveTvCatalogs())
        assertTrue(addon(catalog("channel")).hasLiveTvCatalogs())
        assertFalse(addon(catalog("movie"), catalog("series")).hasLiveTvCatalogs())
        assertFalse(addon(catalog("tv"), enabled = false).hasLiveTvCatalogs())
    }

    @Test
    fun `a search-only catalog cannot be listed`() {
        assertFalse(addon(catalog(extra = listOf(CatalogExtra("search", isRequired = true)))).hasLiveTvCatalogs())
    }

    @Test
    fun `an optional genre is left out`() {
        val requests = listOf(addon(catalog(extra = listOf(CatalogExtra("genre", options = listOf("News")))))).liveTvRequests()
        assertEquals(listOf(emptyMap<String, String>()), requests.map { it.extraArgs })
    }

    @Test
    fun `a required genre is asked for value by value`() {
        val genre = CatalogExtra("genre", isRequired = true, options = listOf("News", " ", "Kids", "News"))
        val requests = listOf(addon(catalog(extra = listOf(genre)))).liveTvRequests()
        assertEquals(listOf(mapOf("genre" to "News"), mapOf("genre" to "Kids")), requests.map { it.extraArgs })
        assertEquals(listOf("News", "Kids"), requests.map { it.genre })
    }

    @Test
    fun `a catalog needing an unknown value is skipped`() {
        assertFalse(addon(catalog(extra = listOf(CatalogExtra("country", isRequired = true)))).hasLiveTvCatalogs())
        val withDefault = CatalogExtra("country", isRequired = true, defaultValue = "in")
        assertEquals(
            listOf(mapOf("country" to "in")),
            listOf(addon(catalog(extra = listOf(withDefault)))).liveTvRequests().map { it.extraArgs }
        )
    }
}
