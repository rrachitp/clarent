package dev.rrachitp.mtl.feature.settings

import android.graphics.Typeface
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.rrachitp.mtl.core.data.FontImport
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.data.PipelineSettingsRepository
import dev.rrachitp.mtl.core.model.LetteringFont
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.LetteringSize
import dev.rrachitp.mtl.core.model.NameTemplate
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class PipelineUiState(
    val textRemoval: TextRemovalQuality,
    val lettering: LetteringSettings = LetteringSettings(),
    /** Name of the user's own font file, or null if there is none. */
    val ownFont: String? = null,
    /** Why the last font file was not taken. */
    val fontProblem: FontImport? = null,
    val nameTemplate: String = NameTemplate.DEFAULT,
    /** To show each font in its own letters. */
    val typefaces: Map<LetteringFont, Typeface> = emptyMap(),
)

sealed interface PipelineEvent {
    data class TextRemoval(
        val quality: TextRemovalQuality,
    ) : PipelineEvent

    data class Font(
        val font: LetteringFont,
    ) : PipelineEvent

    data class FontPicked(
        val uri: String,
    ) : PipelineEvent

    data class Size(
        val size: LetteringSize,
    ) : PipelineEvent

    data class Capitals(
        val on: Boolean,
    ) : PipelineEvent

    data class SoundEffects(
        val mode: SoundEffectMode,
    ) : PipelineEvent

    data class Template(
        val template: String,
    ) : PipelineEvent
}

@HiltViewModel
class PipelineViewModel
@Inject
constructor(
    private val repository: PipelineSettingsRepository,
    private val fonts: LetteringFonts,
) : ViewModel() {
    private val problem = MutableStateFlow<FontImport?>(null)

    private val faces: Flow<Pair<String?, Map<LetteringFont, Typeface>>> =
        fonts.own
            .map { own -> own?.name to LetteringFont.entries.filter { it != LetteringFont.OWN || own != null }.associateWith(fonts::typeface) }
            .flowOn(Dispatchers.IO)

    /** null until the stored settings are loaded. */
    val state: StateFlow<PipelineUiState?> =
        combine(repository.textRemoval, repository.lettering, repository.nameTemplate, faces, problem) { removal, lettering, template, (own, faces), problem ->
            PipelineUiState(removal, lettering, own, problem, template, faces)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    fun onEvent(event: PipelineEvent) {
        viewModelScope.launch {
            when (event) {
                is PipelineEvent.TextRemoval -> repository.setTextRemoval(event.quality)

                is PipelineEvent.Font -> repository.updateLettering { it.copy(font = event.font) }

                is PipelineEvent.Size -> repository.updateLettering { it.copy(size = event.size) }

                is PipelineEvent.Capitals -> repository.updateLettering { it.copy(capitals = event.on) }

                is PipelineEvent.SoundEffects -> repository.updateLettering { it.copy(soundEffects = event.mode) }

                is PipelineEvent.Template -> repository.setNameTemplate(event.template)

                is PipelineEvent.FontPicked -> {
                    val result = fonts.import(event.uri)
                    problem.value = result.takeIf { it != FontImport.DONE }
                    if (result == FontImport.DONE) repository.updateLettering { it.copy(font = LetteringFont.OWN) }
                }
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
