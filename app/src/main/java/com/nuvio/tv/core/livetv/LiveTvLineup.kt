package com.nuvio.tv.core.livetv

import androidx.compose.runtime.Immutable
import java.util.Locale

/** One add-on catalog that lists live channels. */
@Immutable
data class LiveTvSource(
    val key: String,
    val name: String,
    val addonName: String
)

/**
 * A live channel, as listed by an add-on.
 *
 * [addonBaseUrl] can hold the user's own add-on configuration, so it never goes into [key], which
 * is what gets saved.
 */
@Immutable
data class LiveChannel(
    val addonId: String,
    val addonBaseUrl: String,
    val type: String,
    val id: String,
    val name: String,
    val logo: String?,
    val description: String?,
    val genres: List<String>,
    val sourceKeys: Set<String>
) {
    val key: String = liveChannelKey(addonId, type, id)
}

fun liveChannelKey(addonId: String, type: String, id: String): String = "$addonId|$type|$id"

/** The user's own channel choices. Stored on the device only. */
@Immutable
data class LiveTvSettings(
    val favorites: List<String> = emptyList(),
    val hiddenChannels: Set<String> = emptySet(),
    val hiddenGroups: Set<String> = emptySet(),
    /** Channels turned back on by hand although every group they are in is hidden. */
    val shownChannels: Set<String> = emptySet(),
    val lastChannel: String? = null
)

/** A channel with its place in the lineup. [number] is null while the channel is hidden. */
@Immutable
data class LineupChannel(
    val channel: LiveChannel,
    val number: Int?,
    val isFavorite: Boolean,
    val isHidden: Boolean
) {
    val key: String get() = channel.key
}

enum class LiveTvGroupKind { ALL, FAVORITES, SOURCE, GENRE }

@Immutable
data class LiveTvGroup(
    val id: String,
    val kind: LiveTvGroupKind,
    /** Name given by the add-on, blank for [LiveTvGroupKind.ALL] and [LiveTvGroupKind.FAVORITES]. */
    val name: String,
    val channelCount: Int,
    val isHidden: Boolean
)

/**
 * The channel list a viewer flips through: favourites first, in the viewer's order, then every
 * other channel in add-on order, numbered from 1. Hidden channels keep no number.
 */
@Immutable
class LiveTvLineup private constructor(
    /** Every channel, hidden ones included, in lineup order. */
    val all: List<LineupChannel>,
    val groups: List<LiveTvGroup>
) {
    val visible: List<LineupChannel> = all.filterNot { it.isHidden }
    private val byKey: Map<String, LineupChannel> = all.associateBy { it.key }

    fun find(key: String?): LineupChannel? = key?.let(byKey::get)

    fun findByNumber(number: Int): LineupChannel? = visible.getOrNull(number - 1)

    fun channelsIn(groupId: String, includeHidden: Boolean = false): List<LineupChannel> {
        val pool = if (includeHidden) all else visible
        return when {
            groupId == GROUP_ALL -> pool
            groupId == GROUP_FAVORITES -> pool.filter { it.isFavorite }
            else -> pool.filter { groupId in it.channel.groupIds() }
        }
    }

    /**
     * The channel [delta] places from [currentKey] within [groupId], wrapping at both ends. A
     * channel outside the group steps through the whole lineup instead.
     */
    fun step(currentKey: String?, delta: Int, groupId: String = GROUP_ALL): LineupChannel? {
        val group = channelsIn(groupId)
        val list = if (group.any { it.key == currentKey }) group else visible
        if (list.isEmpty()) return null
        val index = list.indexOfFirst { it.key == currentKey }
        // The current channel was just hidden: carry on from where it stood.
        if (index < 0) return if (delta >= 0) nextVisibleAfter(currentKey) else previousVisibleBefore(currentKey)
        return list[Math.floorMod(index + delta, list.size)]
    }

    private fun nextVisibleAfter(key: String?): LineupChannel? {
        val index = all.indexOfFirst { it.key == key }
        return all.drop(index + 1).firstOrNull { !it.isHidden } ?: visible.firstOrNull()
    }

    private fun previousVisibleBefore(key: String?): LineupChannel? {
        val index = all.indexOfFirst { it.key == key }
        return all.take(index.coerceAtLeast(0)).lastOrNull { !it.isHidden } ?: visible.lastOrNull()
    }

    companion object {
        const val GROUP_ALL = "all"
        const val GROUP_FAVORITES = "favorites"

        val EMPTY = LiveTvLineup(emptyList(), emptyList())

        fun build(
            channels: List<LiveChannel>,
            sources: List<LiveTvSource>,
            settings: LiveTvSettings
        ): LiveTvLineup {
            if (channels.isEmpty()) return EMPTY
            val byKey = channels.associateBy { it.key }
            val favorites = settings.favorites.distinct().mapNotNull(byKey::get)
            val favoriteKeys = favorites.mapTo(HashSet()) { it.key }
            val ordered = favorites + channels.filter { it.key !in favoriteKeys }

            var nextNumber = 1
            val lineup = ordered.map { channel ->
                val hidden = channel.isHiddenBy(settings)
                LineupChannel(
                    channel = channel,
                    number = if (hidden) null else nextNumber++,
                    isFavorite = channel.key in favoriteKeys,
                    isHidden = hidden
                )
            }
            return LiveTvLineup(lineup, buildGroups(lineup, sources, settings))
        }

        private fun buildGroups(
            lineup: List<LineupChannel>,
            sources: List<LiveTvSource>,
            settings: LiveTvSettings
        ): List<LiveTvGroup> {
            val visible = lineup.filterNot { it.isHidden }
            val counts = HashMap<String, Int>()
            val genreNames = LinkedHashMap<String, String>()
            lineup.forEach { item ->
                item.channel.groupIds().forEach { counts.merge(it, 1, Int::plus) }
                item.channel.genres.forEach { genreNames.putIfAbsent(genreGroupId(it), it.trim()) }
            }
            return buildList {
                add(LiveTvGroup(GROUP_ALL, LiveTvGroupKind.ALL, "", visible.size, false))
                add(
                    LiveTvGroup(
                        GROUP_FAVORITES, LiveTvGroupKind.FAVORITES, "", visible.count { it.isFavorite }, false
                    )
                )
                val listed = sources.filter { counts.containsKey(sourceGroupId(it.key)) }
                // One source is the same list as "All".
                if (listed.size > 1) {
                    val repeatedNames = listed.groupingBy { it.name.trim().lowercase(Locale.ROOT) }.eachCount()
                    listed.forEach { source ->
                        val id = sourceGroupId(source.key)
                        val plainName = source.name.trim()
                        val clashes = (repeatedNames[plainName.lowercase(Locale.ROOT)] ?: 0) > 1 ||
                            genreGroupId(plainName) in genreNames
                        val name = if (clashes) "$plainName (${source.addonName})" else plainName
                        add(LiveTvGroup(id, LiveTvGroupKind.SOURCE, name, counts.getValue(id), id in settings.hiddenGroups))
                    }
                }
                genreNames.entries
                    .sortedBy { it.value.lowercase(Locale.ROOT) }
                    .forEach { (id, name) ->
                        add(LiveTvGroup(id, LiveTvGroupKind.GENRE, name, counts.getValue(id), id in settings.hiddenGroups))
                    }
            }
        }
    }
}

fun sourceGroupId(sourceKey: String): String = "source:$sourceKey"

fun genreGroupId(genre: String): String = "genre:${genre.trim().lowercase(Locale.ROOT)}"

internal fun LiveChannel.groupIds(): Set<String> = buildSet {
    sourceKeys.forEach { add(sourceGroupId(it)) }
    genres.forEach { add(genreGroupId(it)) }
}

/**
 * A channel in several groups stays on while one of its sources and one of its genres is still
 * shown, so hiding "Shopping" does not take away a channel that is also listed under "News".
 */
private fun LiveChannel.isHiddenBy(settings: LiveTvSettings): Boolean =
    key in settings.hiddenChannels || (key !in settings.shownChannels && isGroupHiddenBy(settings))

private fun LiveChannel.isGroupHiddenBy(settings: LiveTvSettings): Boolean =
    (sourceKeys.isNotEmpty() && sourceKeys.all { sourceGroupId(it) in settings.hiddenGroups }) ||
        (genres.isNotEmpty() && genres.all { genreGroupId(it) in settings.hiddenGroups })

/** Joins the pages of all sources into one list; a channel listed twice keeps both sources. */
fun mergeLiveChannels(pages: List<List<LiveChannel>>): List<LiveChannel> {
    val merged = LinkedHashMap<String, LiveChannel>()
    pages.forEach { page ->
        page.forEach { channel ->
            val existing = merged[channel.key]
            merged[channel.key] = existing?.copy(
                logo = existing.logo ?: channel.logo,
                description = existing.description ?: channel.description,
                genres = (existing.genres + channel.genres).distinctBy(::genreGroupId),
                sourceKeys = existing.sourceKeys + channel.sourceKeys
            ) ?: channel
        }
    }
    return merged.values.toList()
}

fun LiveTvSettings.toggleFavorite(key: String): LiveTvSettings =
    copy(favorites = if (key in favorites) favorites - key else favorites + key)

/**
 * Moves a favourite one place up or down. [shownKeys] are the favourites on screen, so a saved
 * favourite whose add-on is currently off is skipped over instead of swallowing the press.
 */
fun LiveTvSettings.moveFavorite(key: String, delta: Int, shownKeys: List<String>): LiveTvSettings {
    val neighbour = shownKeys.indexOf(key).takeIf { it >= 0 }?.let { shownKeys.getOrNull(it + delta) } ?: return this
    val from = favorites.indexOf(key)
    val to = favorites.indexOf(neighbour)
    if (from < 0 || to < 0) return this
    val reordered = favorites.toMutableList()
    reordered.add(to, reordered.removeAt(from))
    return copy(favorites = reordered)
}

fun LiveTvSettings.setChannelHidden(channel: LiveChannel, hidden: Boolean): LiveTvSettings {
    val key = channel.key
    return if (hidden) {
        copy(hiddenChannels = hiddenChannels + key, shownChannels = shownChannels - key)
    } else {
        copy(
            hiddenChannels = hiddenChannels - key,
            shownChannels = if (channel.isGroupHiddenBy(this)) shownChannels + key else shownChannels
        )
    }
}

/** Hides or shows a whole group. [members] lose their one-off exceptions, so hiding hides all of it. */
fun LiveTvSettings.setGroupHidden(groupId: String, hidden: Boolean, members: List<LiveChannel>): LiveTvSettings {
    val memberKeys = members.mapTo(HashSet()) { it.key }
    return copy(
        hiddenGroups = if (hidden) hiddenGroups + groupId else hiddenGroups - groupId,
        hiddenChannels = if (hidden) hiddenChannels else hiddenChannels - memberKeys,
        shownChannels = shownChannels - memberKeys
    )
}

/**
 * Add-ons are third parties, so live playback takes plain web addresses only: never a file or a
 * content provider on this device.
 */
fun isPlayableLiveUrl(url: String?): Boolean {
    val trimmed = url?.trim() ?: return false
    return trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)
}

/** Collects the digits of a channel number typed on the remote. */
fun appendChannelDigit(typed: String, digit: Int): String =
    (typed + digit).trimStart('0').takeLast(MAX_CHANNEL_DIGITS)

const val MAX_CHANNEL_DIGITS = 5
