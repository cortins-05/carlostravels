package com.cortins.carlostravels

import android.content.res.Configuration
import java.util.Locale

/**
 * The app is written in Spanish, so the numbers inside its sentences are too: without this, a phone
 * set to Arabic writes "página ١ de ٢". Overrides the language only.
 */
fun spanishResources() = Configuration().apply {
    // Zero is "leave as it is": a new Configuration would otherwise undo the person's letter size.
    fontScale = 0f
    setLocale(Locale.forLanguageTag("es-ES"))
}
