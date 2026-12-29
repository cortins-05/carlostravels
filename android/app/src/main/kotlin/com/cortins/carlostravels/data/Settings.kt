package com.cortins.carlostravels.data

import android.content.Context
import androidx.core.content.edit
import com.cortins.carlostravels.domain.Group
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Who uses this phone. */
data class Profile(val name: String, val color: String)

/** A photo of a ticket still waiting in [path] to be saved. */
data class UnsavedTicket(val tripId: String, val day: String, val path: String)

/** A camera shot that reached neither the trip nor the gallery, waiting to be tried again. */
data class UnsavedPhoto(val tripId: String, val authorId: String, val day: String, val path: String)

/** Light, dark, or whatever the phone is in. */
enum class ThemeMode {
    AUTO, LIGHT, DARK;

    fun isDark(systemDark: Boolean) = when (this) {
        AUTO -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

/** Things that belong to this installation and are never synchronised. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val deviceId: String = prefs.getString(DEVICE, null)
        ?: newId().also { prefs.edit(commit = true) { putString(DEVICE, it) } }

    private val profileFlow = MutableStateFlow(readProfile())
    val profile: StateFlow<Profile?> = profileFlow

    private fun readProfile(): Profile? {
        val name = prefs.getString(NAME, null) ?: return null
        return Profile(name, prefs.getString(COLOR, null) ?: return null)
    }

    fun saveProfile(profile: Profile) {
        prefs.edit { putString(NAME, profile.name).putString(COLOR, profile.color) }
        profileFlow.value = profile
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val groupList = ListSerializer(Group.serializer())

    init {
        convertSingleFamily()
    }

    private val groupsFlow = MutableStateFlow(
        prefs.getString(GROUPS, null)?.let { runCatching { json.decodeFromString(groupList, it) }.getOrNull() }.orEmpty(),
    )

    /** The groups this phone is in, oldest first. */
    val groups: StateFlow<List<Group>> = groupsFlow

    private val tripGroupsFlow = MutableStateFlow(readTripGroups(GROUP_OF))

    /** Which group each trip belongs to. A trip that is not here is in none. */
    val tripGroups: StateFlow<Map<String, String>> = tripGroupsFlow

    /** Up to 0.2.0 a phone was in one family at most: it becomes the first group. */
    private fun convertSingleFamily() {
        val id = prefs.getString(FAMILY_ID, null) ?: return
        val name = prefs.getString(FAMILY_NAME, null)
        prefs.edit(commit = true) {
            if (name != null && !prefs.contains(GROUPS)) {
                putString(GROUPS, json.encodeToString(groupList, listOf(Group(id, name))))
                putString(LEGACY_GROUP, id)
            }
            remove(FAMILY_ID).remove(FAMILY_NAME)
        }
    }

    /** The group converted from 0.2.0 whose trips are still to be noted as its own. */
    val legacyGroup: String? get() = prefs.getString(LEGACY_GROUP, null)

    fun legacyDone(tripIds: List<String>) {
        val id = legacyGroup ?: return
        prefs.edit(commit = true) {
            tripIds.forEach { putString(GROUP_OF + it, id) }
            remove(LEGACY_GROUP)
        }
        tripGroupsFlow.value = readTripGroups(GROUP_OF)
    }

    fun group(id: String): Group? = groups.value.firstOrNull { it.id == id }

    /** Adds the group, or changes its name and kind. Trips kept when it was left go back to it. */
    fun saveGroup(group: Group) {
        val current = groups.value
        val next = if (current.any { it.id == group.id }) {
            current.map { if (it.id == group.id) group else it }
        } else {
            current + group
        }
        val returning = readTripGroups(FORMER_GROUP_OF).filterValues { it == group.id }.keys
        prefs.edit(commit = true) {
            putString(GROUPS, json.encodeToString(groupList, next))
            returning.forEach {
                putString(GROUP_OF + it, group.id)
                remove(FORMER_GROUP_OF + it)
            }
        }
        tripGroupsFlow.value = readTripGroups(GROUP_OF)
        groupsFlow.value = next
    }

    /**
     * Forgets a group. Its [trips] stay without one and remember where they were, unless they
     * are [removed] from the phone too.
     */
    fun dropGroup(groupId: String, trips: Collection<String>, removed: Boolean) {
        val next = groups.value.filter { it.id != groupId }
        prefs.edit(commit = true) {
            putString(GROUPS, json.encodeToString(groupList, next))
            trips.forEach {
                remove(GROUP_OF + it)
                if (removed) remove("me:$it") else putString(FORMER_GROUP_OF + it, groupId)
            }
        }
        tripGroupsFlow.value = readTripGroups(GROUP_OF)
        groupsFlow.value = next
    }

    fun groupOf(tripId: String): String? = tripGroups.value[tripId]

    /** True for a trip that was in a group this phone left. */
    fun wasInAGroup(tripId: String): Boolean = prefs.contains(FORMER_GROUP_OF + tripId)

    fun setTripGroup(tripId: String, groupId: String) {
        // Written at once: whatever arrives next is judged by it.
        prefs.edit(commit = true) { putString(GROUP_OF + tripId, groupId) }
        tripGroupsFlow.value += tripId to groupId
    }

    private fun readTripGroups(prefix: String): Map<String, String> = prefs.all.entries.mapNotNull { (key, value) ->
        if (!key.startsWith(prefix)) return@mapNotNull null
        key.removePrefix(prefix) to (value as? String ?: return@mapNotNull null)
    }.toMap()

    private val themeFlow = MutableStateFlow(
        ThemeMode.entries.firstOrNull { it.name == prefs.getString(THEME, null) } ?: ThemeMode.AUTO,
    )
    val themeMode: StateFlow<ThemeMode> = themeFlow

    fun setThemeMode(mode: ThemeMode) {
        // Written at once: the next launch must open in it.
        prefs.edit(commit = true) { putString(THEME, mode.name) }
        themeFlow.value = mode
    }

    private val notesFlow = MutableStateFlow(
        prefs.all.entries.mapNotNull { (key, value) ->
            if (!key.startsWith(NOTE)) return@mapNotNull null
            key.removePrefix(NOTE) to (value as? String ?: return@mapNotNull null)
        }.toMap(),
    )

    /** What happened the last time this phone read each ticket, by receipt id. */
    val readingNotes: StateFlow<Map<String, String>> = notesFlow

    fun setReadingNote(receiptId: String, note: String) {
        prefs.edit { putString(NOTE + receiptId, note) }
        notesFlow.value += receiptId to note
    }

    private val damagedFlow = MutableStateFlow(prefs.getBoolean(DAMAGED, false))

    /** True from the moment the database was found damaged until the person has read about it. */
    val databaseDamaged: StateFlow<Boolean> = damagedFlow

    fun setDatabaseDamaged(damaged: Boolean) {
        // Written at once: the app may be about to stop.
        prefs.edit(commit = true) { putBoolean(DAMAGED, damaged) }
        damagedFlow.value = damaged
    }

    /** Ticket shots that could not be saved, kept until the person says what to do with them. */
    fun unsavedTickets(): List<UnsavedTicket> = prefs.getStringSet(UNSAVED_TICKETS, null).orEmpty()
        .mapNotNull {
            val parts = it.split('|', limit = 3)
            if (parts.size == 3) UnsavedTicket(parts[0], parts[1], parts[2]) else null
        }
        .sortedBy { it.path }

    fun addUnsavedTicket(ticket: UnsavedTicket) = storeUnsaved(unsavedTickets().filter { it.path != ticket.path } + ticket)

    fun removeUnsavedTicket(path: String) = storeUnsaved(unsavedTickets().filter { it.path != path })

    private fun storeUnsaved(tickets: List<UnsavedTicket>) = prefs.edit {
        putStringSet(UNSAVED_TICKETS, tickets.map { "${it.tripId}|${it.day}|${it.path}" }.toSet())
    }

    /** Camera shots that could be stored nowhere: tried again without asking. */
    fun unsavedPhotos(): List<UnsavedPhoto> = prefs.getStringSet(UNSAVED_PHOTOS, null).orEmpty()
        .mapNotNull {
            val parts = it.split('|', limit = 4)
            if (parts.size == 4) UnsavedPhoto(parts[0], parts[1], parts[2], parts[3]) else null
        }
        .sortedBy { it.path }

    fun addUnsavedPhoto(photo: UnsavedPhoto) = storeUnsavedPhotos(unsavedPhotos().filter { it.path != photo.path } + photo)

    fun removeUnsavedPhoto(path: String) = storeUnsavedPhotos(unsavedPhotos().filter { it.path != path })

    // Written at once: the shot it points to is the only copy of that picture.
    private fun storeUnsavedPhotos(photos: List<UnsavedPhoto>) = prefs.edit(commit = true) {
        putStringSet(UNSAVED_PHOTOS, photos.map { "${it.tripId}|${it.authorId}|${it.day}|${it.path}" }.toSet())
    }

    fun setMyMember(tripId: String, memberId: String) = prefs.edit { putString("me:$tripId", memberId) }

    /** The member of a trip that is this phone's owner: the stored one, else the same name. */
    fun myMember(tripId: String, members: List<Pair<String, String>>): String {
        val stored = prefs.getString("me:$tripId", null)
        if (members.any { it.first == stored }) return stored.orEmpty()
        val name = profile.value?.name
        return (members.firstOrNull { it.second.equals(name, ignoreCase = true) } ?: members.firstOrNull())
            ?.first.orEmpty()
    }

    private companion object {
        const val DEVICE = "deviceId"
        const val THEME = "themeMode"
        const val NAME = "name"
        const val COLOR = "color"
        const val GROUPS = "groups"
        const val GROUP_OF = "groupOf:"
        const val FORMER_GROUP_OF = "formerGroupOf:"
        const val LEGACY_GROUP = "legacyGroup"
        const val FAMILY_ID = "familyId"
        const val FAMILY_NAME = "familyName"
        const val UNSAVED_TICKETS = "unsavedTickets"
        const val UNSAVED_PHOTOS = "unsavedPhotos"
        const val DAMAGED = "databaseDamaged"
        const val NOTE = "reading/"
    }
}
