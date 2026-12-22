package dev.rrachitp.mtl.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.core.database.MtlDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    abstract fun appearance(impl: DataStoreAppearanceRepository): AppearanceRepository

    @Binds
    abstract fun librarySettings(impl: DataStoreLibrarySettingsRepository): LibrarySettingsRepository

    @Binds
    abstract fun folderAccess(impl: AndroidFolderAccessProvider): FolderAccessProvider

    @Binds
    abstract fun translationSettings(impl: DataStoreTranslationSettings): TranslationSettingsRepository

    @Binds
    abstract fun tokenUse(impl: DataStoreTranslationSettings): TokenUseRepository

    @Binds
    abstract fun pipelineSettings(impl: DataStorePipelineSettings): PipelineSettingsRepository

    @Binds
    abstract fun backgroundSettings(impl: DataStoreBackgroundSettings): BackgroundSettingsRepository

    companion object {
        /** App settings file (files/datastore/settings.preferences_pb). Excluded from backups by data_extraction_rules. */
        @Provides
        @Singleton
        fun settingsStore(
            @ApplicationContext context: Context,
        ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            // Resolved lazily on the IO scope, so the main thread never touches the disk (StrictMode).
            produceFile = { context.preferencesDataStoreFile("settings") },
        )

        /** Work that outlives a screen (library scans). */
        @Provides
        @Singleton
        @ApplicationScope
        fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        @Provides
        @Singleton
        fun database(
            @ApplicationContext context: Context,
        ): MtlDatabase = MtlDatabase.build(context)

        @Provides
        @Singleton
        fun appStorage(
            @ApplicationContext context: Context,
        ): AppStorage = AppStorage(File(context.applicationInfo.dataDir))

        @Provides
        @Singleton
        fun library(
            @ApplicationContext context: Context,
            db: MtlDatabase,
            settings: LibrarySettingsRepository,
            pipeline: PipelineSettingsRepository,
            folders: FolderAccessProvider,
            @ApplicationScope scope: CoroutineScope,
        ): LibraryRepository = DefaultLibraryRepository(
            db = db,
            settings = settings,
            folders = folders,
            // context.cacheDir creates the folder (a disk write); dataDir is a plain string, so the main thread stays clean.
            covers = CoverStore(File(context.applicationInfo.dataDir, AppStorage.COVERS)),
            appScope = scope,
            io = Dispatchers.IO,
            nameTemplate = { pipeline.nameTemplate.first() },
        )
    }
}

/** The app-wide coroutine scope (never cancelled while the process lives). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope
