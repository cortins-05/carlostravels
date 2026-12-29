package com.cortins.carlostravels.data

import android.content.Context
import androidx.core.content.edit
import com.cortins.carlostravels.domain.Family
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Who uses this phone. */
data class Profile(val name: String, val color: String)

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
        const val NAME = "name"
        const val COLOR = "color"
        const val FAMILY_ID = "familyId"
        const val FAMILY_NAME = "familyName"
    }
}
