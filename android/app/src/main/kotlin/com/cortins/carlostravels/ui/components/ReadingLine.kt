package com.cortins.carlostravels.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.receipts.ReadingNote
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

/** Who read the ticket; touching it shows why, in a few words that can be sent in a screenshot. */
@Composable
fun ReadingLine(note: ReadingNote, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val why = note.reason
    Column(
        modifier.fillMaxWidth()
            .then(
                if (why == null) {
                    Modifier
                } else {
                    Modifier.heightIn(min = 48.dp)
                        .clickable(onClickLabel = stringResource(R.string.note_show_reason)) { open = !open }
                },
            ),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(
                when (note.kind) {
                    ReadingNote.Kind.MODEL -> R.string.note_model
                    ReadingNote.Kind.BASIC -> R.string.note_basic
                    ReadingNote.Kind.BUSY -> R.string.note_busy
                },
            ),
            style = Type.small, color = Theme.colors.muted,
        )
        if (open && why != null) {
            Text(stringResource(R.string.note_reason, why), style = Type.small, color = Theme.colors.muted)
        }
    }
}
