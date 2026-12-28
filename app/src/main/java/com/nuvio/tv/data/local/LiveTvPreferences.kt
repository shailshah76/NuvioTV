package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.gson.Gson
import com.nuvio.tv.core.livetv.LiveTvSettings
import com.nuvio.tv.core.profile.ProfileManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Each profile's favourite and hidden channels. Kept on this device: the feature name is not one of
 * those ProfileSettingsSyncService uploads.
 */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class LiveTvPreferences @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    private val gson = Gson()

    val settings: Flow<LiveTvSettings> = profileManager.activeProfileId
        .flatMapLatest { profileId -> factory.get(profileId, FEATURE).data.map(::read) }
        .distinctUntilChanged()

    suspend fun update(transform: (LiveTvSettings) -> LiveTvSettings) {
        factory.get(profileManager.activeProfileId.value, FEATURE).edit { preferences ->
            preferences.write(transform(read(preferences)))
        }
    }

    private fun read(preferences: Preferences) = LiveTvSettings(
        favorites = preferences[favoritesKey]?.let { json ->
            // A list, not a set: its order is the viewer's channel order.
            runCatching { gson.fromJson(json, Array<String>::class.java)?.filterNotNull() }.getOrNull()
        }.orEmpty(),
        hiddenChannels = preferences[hiddenChannelsKey].orEmpty(),
        hiddenGroups = preferences[hiddenGroupsKey].orEmpty(),
        shownChannels = preferences[shownChannelsKey].orEmpty(),
        lastChannel = preferences[lastChannelKey]
    )

    private fun MutablePreferences.write(settings: LiveTvSettings) {
        this[favoritesKey] = gson.toJson(settings.favorites)
        this[hiddenChannelsKey] = settings.hiddenChannels
        this[hiddenGroupsKey] = settings.hiddenGroups
        this[shownChannelsKey] = settings.shownChannels
        settings.lastChannel?.let { this[lastChannelKey] = it }
    }

    private companion object {
        const val FEATURE = "live_tv"
        val favoritesKey = stringPreferencesKey("favorites")
        val hiddenChannelsKey = stringSetPreferencesKey("hidden_channels")
        val hiddenGroupsKey = stringSetPreferencesKey("hidden_groups")
        val shownChannelsKey = stringSetPreferencesKey("shown_channels")
        val lastChannelKey = stringPreferencesKey("last_channel")
    }
}
