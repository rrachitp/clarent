package dev.rrachitp.mtl.ui

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.core.data.AppearanceRepository
import dev.rrachitp.mtl.core.data.BackgroundSettingsRepository
import dev.rrachitp.mtl.core.data.ChapterExporter
import dev.rrachitp.mtl.core.data.ChapterSource
import dev.rrachitp.mtl.core.data.FolderAccessProvider
import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.data.LibraryRepository
import dev.rrachitp.mtl.core.data.LibrarySettingsRepository
import dev.rrachitp.mtl.core.data.PipelineSettingsRepository
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.data.TranslationQueue
import dev.rrachitp.mtl.core.data.TranslationSettingsRepository
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.network.OfflineMode
import dev.rrachitp.mtl.core.security.SecretStore
import dev.rrachitp.mtl.ml.detect.DetectionService
import dev.rrachitp.mtl.ml.inpaint.InpaintService
import dev.rrachitp.mtl.ml.ocr.OcrService
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.ModelSettingsRepository
import dev.rrachitp.mtl.ml.runtime.manifest.ModelCatalog
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.store.ModelStore
import dev.rrachitp.mtl.pipeline.JobFolder
import dev.rrachitp.mtl.pipeline.PageFinisher
import dev.rrachitp.mtl.pipeline.PageStages
import dev.rrachitp.mtl.pipeline.queue.DeviceConditions
import dev.rrachitp.mtl.pipeline.queue.ExitReasons
import dev.rrachitp.mtl.pipeline.queue.QueueRunner
import dev.rrachitp.mtl.pipeline.queue.QueueScheduler
import dev.rrachitp.mtl.translate.TranslationRouter
import dev.rrachitp.mtl.translate.gemini.GeminiAccount
import dev.rrachitp.mtl.translate.gemini.GeminiCheck
import dev.rrachitp.mtl.translate.gemini.GeminiTextModel
import dev.rrachitp.mtl.translate.ondevice.LlmEngine
import dev.rrachitp.mtl.translate.ondevice.OnDeviceCheck
import dev.rrachitp.mtl.translate.ondevice.OnDeviceModel
import dev.rrachitp.mtl.translate.ondevice.OnDeviceProvider
import dev.rrachitp.mtl.translate.ondevice.OnDeviceSettings

/**
 * Singletons that device tests read to save and restore the user's settings around a test. Declared in main
 * code so it is part of the app's real Hilt component (a test-only entry point is not; see M01 fix).
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppEntryPoint {
    fun appearance(): AppearanceRepository

    fun library(): LibraryRepository

    fun librarySettings(): LibrarySettingsRepository

    fun folders(): FolderAccessProvider

    fun models(): ModelManager

    fun modelSettings(): ModelSettingsRepository

    fun modelStore(): ModelStore

    fun modelRuntime(): ModelRuntime

    fun modelCatalog(): ModelCatalog

    fun detection(): DetectionService

    fun ocr(): OcrService

    fun inpaint(): InpaintService

    fun pipelineSettings(): PipelineSettingsRepository

    fun chapterExporter(): ChapterExporter

    fun letteringFonts(): LetteringFonts

    fun pageFinisher(): PageFinisher

    fun database(): MtlDatabase

    fun queue(): TranslationQueue

    fun queueStore(): QueueStore

    fun queueRunner(): QueueRunner

    fun queueScheduler(): QueueScheduler

    fun jobFolder(): JobFolder

    fun chapterSource(): ChapterSource

    fun pageStages(): PageStages

    fun deviceConditions(): DeviceConditions

    fun exitReasons(): ExitReasons

    fun backgroundSettings(): BackgroundSettingsRepository

    fun offline(): OfflineMode

    fun secrets(): SecretStore

    fun gemini(): GeminiAccount

    fun geminiCheck(): GeminiCheck

    fun geminiModel(): GeminiTextModel

    fun translationSettings(): TranslationSettingsRepository

    fun translationRouter(): TranslationRouter

    fun onDeviceModel(): OnDeviceModel

    fun onDeviceProvider(): OnDeviceProvider

    fun onDeviceSettings(): OnDeviceSettings

    fun onDeviceCheck(): OnDeviceCheck

    fun llmEngine(): LlmEngine
}
