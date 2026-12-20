package dev.rrachitp.mtl.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import dev.rrachitp.mtl.core.navigation.GlossaryKey
import dev.rrachitp.mtl.core.navigation.LibraryKey
import dev.rrachitp.mtl.core.navigation.MoreKey
import dev.rrachitp.mtl.core.navigation.Navigator
import dev.rrachitp.mtl.core.navigation.QueueKey
import dev.rrachitp.mtl.core.navigation.TopLevelKey

/** Tab order in the navigation bar / rail. */
val TOP_LEVEL_KEYS: List<TopLevelKey> = listOf(LibraryKey, QueueKey, GlossaryKey, MoreKey)

/**
 * Navigation 3 state owned by the app: one back stack per tab (so each tab keeps its place) and the current tab.
 * Back walks up the current tab's stack, then returns to Library, then leaves the app (Mihon behaviour).
 */
@Stable
class AppNavState(
    val stacks: Map<TopLevelKey, NavBackStack<NavKey>>,
    private val tabIndex: MutableIntState,
) : Navigator {
    val currentTab: TopLevelKey get() = TOP_LEVEL_KEYS[tabIndex.intValue]
    val currentStack: NavBackStack<NavKey> get() = stacks.getValue(currentTab)
    val isAtTabRoot: Boolean get() = currentStack.size <= 1
    override val currentKey: NavKey? get() = currentStack.lastOrNull()

    /** Selecting the current tab again returns it to its first screen. */
    fun selectTab(tab: TopLevelKey) {
        if (tab == currentTab) {
            popTo(currentStack, 1)
        } else {
            tabIndex.intValue = TOP_LEVEL_KEYS.indexOf(tab)
        }
    }

    override fun navigate(
        key: NavKey,
        replaceSameType: Boolean,
    ) {
        val stack = currentStack
        val top = stack.lastOrNull()
        when {
            top == key -> Unit
            replaceSameType && top != null && top::class == key::class -> stack[stack.lastIndex] = key
            else -> stack.add(key)
        }
    }

    override fun closeFrom(key: NavKey) {
        val stack = currentStack
        val index = stack.lastIndexOf(key)
        if (index > 0) popTo(stack, index) else goBack()
    }

    override fun goBack() {
        handleBack()
    }

    /** Returns false when there is nothing left to go back to (the system then closes the app). */
    fun handleBack(): Boolean = when {
        currentStack.size > 1 -> {
            currentStack.removeAt(currentStack.lastIndex)
            true
        }

        currentTab != LibraryKey -> {
            selectTab(LibraryKey)
            true
        }

        else -> false
    }

    private fun popTo(
        stack: NavBackStack<NavKey>,
        size: Int,
    ) {
        while (stack.size > size) stack.removeAt(stack.lastIndex)
    }
}

/**
 * Remembers the navigation state across configuration changes and process death (keys are @Serializable).
 * [initialStacks] lets tests open deep screens directly.
 */
@Composable
fun rememberAppNavState(
    initialTab: TopLevelKey = LibraryKey,
    initialStacks: Map<TopLevelKey, List<NavKey>> = emptyMap(),
): AppNavState {
    val stacks = TOP_LEVEL_KEYS.associateWith { tab -> rememberNavBackStack(*(initialStacks[tab] ?: listOf(tab)).toTypedArray()) }
    val tabIndex = rememberSaveable { mutableIntStateOf(TOP_LEVEL_KEYS.indexOf(initialTab)) }
    return remember(stacks, tabIndex) { AppNavState(stacks, tabIndex) }
}
