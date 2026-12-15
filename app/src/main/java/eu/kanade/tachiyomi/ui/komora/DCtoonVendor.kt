package eu.kanade.tachiyomi.ui.komora

import eu.kanade.presentation.util.Screen

internal object DCtoonVendor : VendorAdapter {
    override val source = DCtoonSource
    override val key = "dctoon"
    override val home: () -> Screen = { DCtoonWorksScreen() }
}
