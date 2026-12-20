package dev.rrachitp.mtl.ml.runtime

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.ml.runtime.download.ModelDownloader
import dev.rrachitp.mtl.ml.runtime.manifest.ModelCatalog
import dev.rrachitp.mtl.ml.runtime.memory.AndroidMemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.runtime.session.InferenceEngine
import dev.rrachitp.mtl.ml.runtime.session.ModelRuntime
import dev.rrachitp.mtl.ml.runtime.session.OrtInferenceEngine
import dev.rrachitp.mtl.ml.runtime.store.ModelStore
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** Where model files are published: the repo's raw-file base (from brand.properties, provided by the app). */
data class ModelHostConfig(
    val repoRaw: String,
)

@Module
@InstallIn(SingletonComponent::class)
abstract class RuntimeModule {
    @Binds
    abstract fun budget(impl: AndroidMemoryBudget): MemoryBudget

    @Binds
    abstract fun settings(impl: DataStoreModelSettings): ModelSettingsRepository

    companion object {
        /**
         * no_backup/models: never in backups or device transfer. Built from dataDir (a plain string), because
         * Context.noBackupFilesDir creates the folder, a disk write Hilt would do on the main thread (StrictMode).
         */
        @Provides
        @Singleton
        fun store(
            @ApplicationContext context: Context,
        ): ModelStore = ModelStore(File(context.applicationInfo.dataDir, "no_backup/models"))

        @Provides
        @Singleton
        fun catalog(
            @ApplicationContext context: Context,
            host: ModelHostConfig,
        ): ModelCatalog = ModelCatalog(
            bundled = { context.assets.open("models/manifest.json").use { it.readBytes().decodeToString() } },
            overrideFile = { context.getExternalFilesDir(null)?.let { File(it, "models/manifest.json") } },
            repoRaw = host.repoRaw,
        )

        /** Model downloads only. HTTPS is enforced twice: by the manifest check and by the app's network config. */
        @Provides
        @Singleton
        fun http(): OkHttpClient = OkHttpClient
            .Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        @Provides
        @Singleton
        fun downloader(
            http: OkHttpClient,
            store: ModelStore,
        ): ModelDownloader = ModelDownloader(http, store)

        @Provides
        @Singleton
        fun engine(): InferenceEngine = OrtInferenceEngine()

        @Provides
        @Singleton
        fun runtime(
            engine: InferenceEngine,
            budget: MemoryBudget,
        ): ModelRuntime = ModelRuntime(engine, budget)

        @Provides
        @Singleton
        fun manager(
            @ApplicationContext context: Context,
            catalog: ModelCatalog,
            store: ModelStore,
            runtime: ModelRuntime,
            settings: ModelSettingsRepository,
        ): ModelManager = DefaultModelManager(context, catalog, store, runtime, settings, Dispatchers.IO)
    }
}
