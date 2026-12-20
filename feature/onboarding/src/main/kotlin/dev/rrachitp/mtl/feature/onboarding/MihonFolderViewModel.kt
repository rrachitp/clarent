package dev.rrachitp.mtl.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.LibraryRepository
import dev.rrachitp.mtl.core.model.FolderAccess
import dev.rrachitp.mtl.core.model.FolderInspection
import dev.rrachitp.mtl.core.model.MihonFolderKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The folder step's state. [check] is the result for the folder just picked (null before a pick). */
data class FolderUiState(
    val currentName: String? = null,
    val access: FolderAccess = FolderAccess.NOT_SET,
    val checking: Boolean = false,
    val check: FolderInspection? = null,
) {
    /** The picked folder was accepted and saved. */
    val accepted: Boolean get() = check?.kind == MihonFolderKind.MIHON_ROOT
}

@HiltViewModel
class MihonFolderViewModel
@Inject
constructor(
    private val library: LibraryRepository,
) : ViewModel() {
    private val pick = MutableStateFlow(PickState())

    private data class PickState(
        val checking: Boolean = false,
        val check: FolderInspection? = null,
    )

    val state: StateFlow<FolderUiState> =
        combine(library.folderName, library.access, pick) { name, access, p ->
            FolderUiState(name, access, p.checking, p.check)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FolderUiState())

    /** Result of the system folder picker ([uri] null = cancelled). Only a real Mihon folder is saved. */
    fun onPicked(uri: String?) {
        if (uri == null) return
        viewModelScope.launch {
            pick.value = PickState(checking = true)
            val check = library.inspect(uri)
            if (check.kind == MihonFolderKind.MIHON_ROOT) library.setFolder(uri)
            pick.value = PickState(checking = false, check = check)
        }
    }

    fun finishOnboarding() {
        viewModelScope.launch { library.finishOnboarding() }
    }
}
