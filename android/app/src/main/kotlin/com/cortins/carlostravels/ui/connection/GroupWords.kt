package com.cortins.carlostravels.ui.connection

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.res.stringResource
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.GroupKind

/** The kind of the group being talked about, for screens that are about one. */
val LocalGroupKind = compositionLocalOf { GroupKind.FAMILY }

/** The Google account that group uses, if any. */
val LocalGroupAccount = compositionLocalOf<String?> { null }

private val friends = mapOf(
    R.string.connection_drive_text to R.string.connection_drive_text_friends,
    R.string.status_update to R.string.status_update_friends,
    R.string.devices_title to R.string.devices_title_friends,
    R.string.drive_question to R.string.drive_question_friends,
    R.string.drive_question_note to R.string.drive_question_note_friends,
    R.string.drive_account_title to R.string.drive_account_title_friends,
    R.string.drive_consent_text to R.string.drive_consent_text_friends,
    R.string.drive_signin_title to R.string.drive_signin_title_friends,
    R.string.join_server_warning to R.string.join_server_warning_friends,
    R.string.join_server_confirm to R.string.join_server_confirm_friends,
    R.string.join_drive to R.string.join_drive_friends,
    R.string.join_question to R.string.join_question_friends,
    R.string.join_not_a_key to R.string.join_not_a_key_friends,
    R.string.join_already to R.string.join_already_friends,
    R.string.problem_needs_family to R.string.problem_needs_family_friends,
    R.string.problem_family_exists to R.string.problem_family_exists_friends,
    R.string.problem_devices to R.string.problem_devices_friends,
    R.string.problem_sign_in to R.string.problem_sign_in_friends,
    R.string.problem_permission to R.string.problem_permission_friends,
)

/** "La familia" or "el grupo", by kind. */
@Composable
fun words(id: Int, vararg args: Any): String =
    stringResource(if (LocalGroupKind.current == GroupKind.FRIENDS) friends[id] ?: id else id, *args)
