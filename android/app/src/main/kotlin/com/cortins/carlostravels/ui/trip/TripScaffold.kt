package com.cortins.carlostravels.ui.trip

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.motion.pressable
import com.cortins.carlostravels.ui.theme.DarkBackdrop
import com.cortins.carlostravels.ui.connection.LocalSyncNotice
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

enum class Tab(val label: Int) {
    DIARY(R.string.tab_diary),
    MAP(R.string.tab_map),
    EXPENSES(R.string.tab_expenses),
    MEMORY(R.string.tab_memory),
    ;

    val icon: ImageVector
        get() = when (this) {
            DIARY -> AppIcons.Diary
            MAP -> AppIcons.Map
            EXPENSES -> AppIcons.Euro
            MEMORY -> AppIcons.Star
        }
}

/** The content of a tab above the bottom bar, keeping clear of the system bars. */
@Composable
fun TripScaffold(tab: Tab, onTab: (Tab) -> Unit, content: @Composable () -> Unit) {
    val background = if (tab == Tab.MEMORY) Theme.colors.teal else Theme.colors.paper
    if (tab == Tab.MEMORY) DarkBackdrop()
    Column(Modifier.fillMaxSize().background(background)) {
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        ) { content() }
        // Opens and closes gently: the content gives up the room, nothing is covered.
        Column(Modifier.fillMaxWidth().animateContentSize()) { LocalSyncNotice.current() }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
        BottomBar(tab, onTab)
    }
}

@Composable
private fun BottomBar(selected: Tab, onTab: (Tab) -> Unit) {
    val density = LocalDensity.current
    // Four labels share the width: beyond this size they would be cut.
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
        Row(
            Modifier.fillMaxWidth().background(Theme.colors.card)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            Tab.entries.forEach { tab ->
                val active = tab == selected
                val color: Color = if (active) Theme.colors.onFill else Theme.colors.muted
                val interaction = remember { MutableInteractionSource() }
                Column(
                    Modifier.weight(1f).pressable(interaction).padding(horizontal = 3.dp).heightIn(min = 54.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (active) Theme.colors.teal else Color.Transparent)
                        .then(
                            if (active && Theme.colors.dark) {
                                Modifier.border(1.dp, Theme.colors.selectedRing, RoundedCornerShape(14.dp))
                            } else {
                                Modifier
                            },
                        )
                        .selectable(
                            selected = active, interactionSource = interaction, indication = LocalIndication.current,
                            role = Role.Tab,
                        ) { onTab(tab) }
                        .padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(tab.icon, null, tint = color)
                    Text(stringResource(tab.label), style = Type.small, color = color, maxLines = 1)
                }
            }
        }
    }
}
