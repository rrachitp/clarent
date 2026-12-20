package dev.rrachitp.mtl.core.navigation

import androidx.navigation3.runtime.NavKey

/** What screens may ask of navigation. Implemented by the app shell (one back stack per tab). */
interface Navigator {
    /** The screen on top of the current tab (observable: reading it in composition recomposes on change). */
    val currentKey: NavKey?

    /**
     * Opens [key] in the current tab. With [replaceSameType], an entry of the same type on top is replaced
     * instead of stacked (used for detail panes, so switching categories doesn't grow the back stack).
     */
    fun navigate(
        key: NavKey,
        replaceSameType: Boolean = false,
    )

    /** Closes [key] and everything opened after it in the current tab. */
    fun closeFrom(key: NavKey)

    /** Same as the system back gesture. */
    fun goBack()
}
