package io.ocwatch.app.ui

import androidx.compose.runtime.Composable

/** A string in the current UI language; English (the original app's language) by default. */
@Composable
internal fun tr(en: String, zh: String): String = tr(LocalApp.current.ui.language, en, zh)

internal fun tr(lang: String, en: String, zh: String): String = if (lang == "zh") zh else en
