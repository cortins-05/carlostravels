package com.cortins.carlostravels.ui.trips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.Profile
import com.cortins.carlostravels.ui.components.ColorPicker
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.theme.Palette
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

@Composable
fun OnboardingScreen(initial: Profile?, onDone: (Profile) -> Unit, onClose: (() -> Unit)? = null) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var color by rememberSaveable { mutableStateOf(initial?.color ?: Palette.members.first()) }
    if (onClose != null) BackHandler(onBack = onClose)

    Column(
        Modifier.fillMaxSize().background(Theme.colors.paper)
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(if (initial == null) R.string.onboarding_title else R.string.profile),
            style = Type.heading(34),
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.onboarding_text), style = Type.body, color = Theme.colors.muted)
        Field(name, { name = it.take(30) }, stringResource(R.string.your_name), capitalization = KeyboardCapitalization.Words)
        Text(stringResource(R.string.your_color), style = Type.bold)
        ColorPicker(color) { color = it }
        PrimaryButton(
            stringResource(if (initial == null) R.string.start else R.string.save),
            onClick = { onDone(Profile(name.trim(), color)) },
            enabled = name.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
