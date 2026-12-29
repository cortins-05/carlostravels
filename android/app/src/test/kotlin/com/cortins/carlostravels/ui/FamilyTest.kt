package com.cortins.carlostravels.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.MainActivity
import com.cortins.carlostravels.data.Profile
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.GroupStatus
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.GroupKind
import com.cortins.carlostravels.ui.groups.GroupActions
import com.cortins.carlostravels.ui.groups.GroupScreen
import com.cortins.carlostravels.ui.groups.GroupsActions
import com.cortins.carlostravels.ui.groups.GroupsScreen
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.ui.family.qrMatrix
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val family = Group("3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d", "Los Muñoz")
    private val friends = Group("00000000-0000-4000-8000-000000000001", "Viajeros", GroupKind.FRIENDS)
    private var joined: Group? = null
    private var created: Group? = null

    private fun groups(vararg groups: Group) = groups.map { GroupStatus(it, ConnectionState()) }

    private fun show(current: List<GroupStatus>, invitation: String? = null, firstRun: Boolean = false) {
        compose.setContent {
            CarlosTravelsTheme {
                GroupsScreen(
                    current, invitation, GroupsActions(join = { joined = it }, create = { created = it }),
                    profile = Profile("Ana", "#0B5D53"), firstRun = firstRun,
                )
            }
        }
    }

    private fun decode(bitmap: Bitmap): String {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    }

    @Test
    fun `the QR of a friends group reads back as its invitation`() {
        compose.setContent {
            CarlosTravelsTheme { GroupScreen(GroupStatus(friends, ConnectionState()), GroupActions()) }
        }
        compose.onNodeWithText("Invitar").performScrollTo().performClick()
        val qr = compose.onNodeWithContentDescription("Código QR para unirse a Viajeros")
        qr.performScrollTo()
        assertEquals(Invitation.https(friends), decode(qr.captureToImage().asAndroidBitmap()))
    }

    @Test
    fun `without groups it offers to create one, join one or go on`() {
        show(emptyList(), firstRun = true)
        compose.onNodeWithText("Ahora no").assertExists()
        compose.onNodeWithText("Crear un grupo").performScrollTo().performClick()
        compose.onNodeWithText("Amigos").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Pandilla")
        compose.onNodeWithText("Crear").performScrollTo().performClick()
        assertEquals("Pandilla", created?.name)
        assertEquals(GroupKind.FRIENDS, created?.kind)
    }

    @Test
    fun `joining needs a yes and leaves the other groups alone`() {
        show(groups(friends), Invitation.app(family))
        compose.onNodeWithText("¿Unirte a la familia «Los Muñoz»?").assertExists()
        compose.onNodeWithText("Tus otros grupos y sus viajes no cambian", substring = true).assertExists()
        assertNull(joined)
        compose.onNodeWithText("Unirme").performScrollTo().performClick()
        assertEquals(family, joined)
    }

    @Test
    fun `the group one is already in changes nothing`() {
        show(groups(family), Invitation.https(family.copy(name = "Otro nombre")))
        compose.onNodeWithText("Ya estás en la familia «Los Muñoz»", substring = true).assertExists()
        assertEquals(0, compose.onAllNodesWithText("Unirme").fetchSemanticsNodes().size)
    }

    @Test
    fun `a hostile link is refused with a reason`() {
        show(emptyList(), "carlostravels://unirse?v=1&f=x&n=Casa")
        compose.onNodeWithText("incompleta o dañada", substring = true).assertExists()
        assertEquals(0, compose.onAllNodesWithText("Unirme").fetchSemanticsNodes().size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InvitationIntentTest {
    private val context = ApplicationProvider.getApplicationContext<CarlosTravelsApp>()
    private val link = "carlostravels://unirse?v=1&f=3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d&n=Casa"

    private fun view(uri: String) = Intent(Intent.ACTION_VIEW, uri.toUri())
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .setPackage(context.packageName)

    private fun resolves(uri: String) =
        (context as Context).packageManager.queryIntentActivities(view(uri), 0).isNotEmpty()

    @Test
    fun `the manifest opens invitation links and nothing else`() {
        assertEquals(true, resolves(link))
        assertEquals(false, resolves("carlostravels://borrar?v=1"))
        assertEquals(false, resolves("https://example.com/"))
    }

    @Test
    fun `a cold start keeps the link for confirmation and never joins`() {
        context.container.settings.saveProfile(Profile("Ana", "#0B5D53"))
        val intent = view(link).setClass(context, MainActivity::class.java)
        Robolectric.buildActivity(MainActivity::class.java, intent).use { activity ->
            activity.setup()
            assertEquals(link, context.container.invitation.value)
            assertNull(context.container.settings.groups.value.firstOrNull())
        }
    }

    @Test
    fun `a running app receives a new link`() {
        Robolectric.buildActivity(MainActivity::class.java).use { activity ->
            activity.setup()
            assertNull(context.container.invitation.value)
            activity.newIntent(view(link))
            assertEquals(link, context.container.invitation.value)
        }
    }
}
