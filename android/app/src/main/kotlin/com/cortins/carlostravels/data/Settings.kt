package com.cortins.carlostravels.data

import android.content.Context
import androidx.core.content.edit
import com.cortins.carlostravels.domain.Family
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

    private val familyFlow = MutableStateFlow(readFamily())
    val family: StateFlow<Family?> = familyFlow

    private fun readFamily(): Family? {
        val id = prefs.getString(FAMILY_ID, null) ?: return null
        return Family(id, prefs.getString(FAMILY_NAME, null) ?: return null)
    }

    fun saveFamily(family: Family) {
        prefs.edit { putString(FAMILY_ID, family.id).putString(FAMILY_NAME, family.name) }
        familyFlow.value = family
    }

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
        const val FAMILY_ID = "familyId"
        const val FAMILY_NAME = "familyName"
        const val UNSAVED_TICKETS = "unsavedTickets"
        const val UNSAVED_PHOTOS = "unsavedPhotos"
        const val DAMAGED = "databaseDamaged"
        const val NOTE = "reading/"
    }
}
