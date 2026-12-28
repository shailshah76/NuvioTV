package com.nuvio.tv.core.livetv

import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.requiredExtraDefaults
import com.nuvio.tv.domain.model.supportsExtra
import java.util.Locale

/** Add-on types that hold live channels. */
private val LIVE_TYPES = setOf("tv", "channel")

/** A required genre is asked for value by value; this bounds how many requests that can make. */
private const val MAX_GENRE_REQUESTS = 60

/** One paged catalog request that lists channels. */
internal data class LiveTvRequest(
    val addon: Addon,
    val catalog: CatalogDescriptor,
    val source: LiveTvSource,
    val extraArgs: Map<String, String>,
    /** Genre asked for, given to channels that do not name one themselves. */
    val genre: String?
) {
    val supportsSkip: Boolean = catalog.supportsExtra("skip")
}

fun Addon.hasLiveTvCatalogs(): Boolean = enabled && liveCatalogs().isNotEmpty()

private fun Addon.liveCatalogs(): List<CatalogDescriptor> =
    if (ServerCatalog.isServerAddon(baseUrl)) {
        emptyList()
    } else {
        catalogs.filter { it.apiType.lowercase(Locale.ROOT) in LIVE_TYPES && it.extraArgVariants() != null }
    }

internal fun List<Addon>.liveTvRequests(): List<LiveTvRequest> =
    filter { it.enabled }.flatMap { addon ->
        addon.liveCatalogs().flatMap { catalog ->
            val source = LiveTvSource(
                key = "${addon.id}|${catalog.apiType}|${catalog.id}",
                name = catalog.name.ifBlank { addon.displayName },
                addonName = addon.displayName
            )
            catalog.extraArgVariants().orEmpty().map { args ->
                LiveTvRequest(addon, catalog, source, args, args.entries.firstOrNull { it.key.isGenre() }?.value)
            }
        }
    }

/**
 * The extra arguments to list a whole catalog with: one set, or one per genre when the add-on
 * insists on a genre. Null when it needs something only a viewer could give, such as a search.
 */
private fun CatalogDescriptor.extraArgVariants(): List<Map<String, String>>? {
    if (isSearchOnlyCatalog()) return null
    val required = (extra.filter { it.isRequired }.map { it.name } + extraRequired)
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.equals("skip", ignoreCase = true) }
        .distinctBy { it.lowercase(Locale.ROOT) }
    if (required.isEmpty()) return listOf(emptyMap())
    val defaults = requiredExtraDefaults()
    val withoutGenre = required.filterNot { it.isGenre() }
    val fixed = withoutGenre.associateWith { name ->
        defaults.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: return null
    }
    val genreName = required.firstOrNull { it.isGenre() } ?: return listOf(fixed)
    val options = extra.firstOrNull { it.name.trim().isGenre() }?.options.orEmpty()
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val genres = options.ifEmpty {
        listOfNotNull(defaults.entries.firstOrNull { it.key.isGenre() }?.value)
    }
    return genres.take(MAX_GENRE_REQUESTS).map { fixed + (genreName to it) }.ifEmpty { null }
}

private fun String.isGenre() = trim().equals("genre", ignoreCase = true)

internal fun MetaPreview.toLiveChannel(request: LiveTvRequest): LiveChannel? {
    if (id.isBlank() || name.isBlank()) return null
    return LiveChannel(
        addonId = request.addon.id,
        addonBaseUrl = request.addon.baseUrl,
        type = apiType,
        id = id,
        name = name.trim(),
        logo = (logo ?: rawPosterUrl ?: poster ?: background)?.takeIf { it.isNotBlank() },
        description = description?.trim()?.takeIf { it.isNotEmpty() },
        genres = genres.map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOfNotNull(request.genre) },
        sourceKeys = setOf(request.source.key)
    )
}
