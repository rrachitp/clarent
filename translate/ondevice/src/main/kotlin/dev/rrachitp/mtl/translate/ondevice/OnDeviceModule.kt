package dev.rrachitp.mtl.translate.ondevice

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import dagger.multibindings.StringKey
import dev.rrachitp.mtl.core.data.AppStorage
import dev.rrachitp.mtl.core.data.ApplicationScope
import dev.rrachitp.mtl.ml.runtime.FormatCheck
import dev.rrachitp.mtl.ml.runtime.ModelManager
import dev.rrachitp.mtl.ml.runtime.manifest.ModelCatalog
import dev.rrachitp.mtl.ml.runtime.manifest.ModelManifestParser
import dev.rrachitp.mtl.ml.runtime.memory.AndroidMemoryBudget
import dev.rrachitp.mtl.ml.runtime.memory.MemoryPressure
import dev.rrachitp.mtl.ml.runtime.store.ModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object OnDeviceModule {
    @Provides
    @Singleton
    fun settings(store: DataStore<Preferences>): OnDeviceSettings = OnDeviceSettings(store)

    @Provides
    @Singleton
    fun engine(
        @ApplicationContext context: Context,
    ): LlmEngine = LiteRtLmEngine(
        // Plain strings: asking the context for its cache folder would create it on the main thread (StrictMode).
        cacheDir = File(context.applicationInfo.dataDir, AppStorage.LLM_CACHE),
        nativeLibraryDir = context.applicationInfo.nativeLibraryDir.orEmpty(),
    )

    @Provides
    @Singleton
    fun model(
        catalog: ModelCatalog,
        store: ModelStore,
        budget: AndroidMemoryBudget,
        engine: LlmEngine,
        settings: OnDeviceSettings,
        @ApplicationScope scope: CoroutineScope,
    ): OnDeviceModel {
        val model = OnDeviceModel({ catalog.manifest().models }, store::installed, budget, engine, settings)
        budget.addTrimListener { if (it == MemoryPressure.BACKGROUND) scope.launch(Dispatchers.IO) { model.releaseIfIdle() } }
        return model
    }

    @Provides
    @Singleton
    fun provider(model: OnDeviceModel): OnDeviceProvider = OnDeviceProvider(model)

    @Provides
    @Singleton
    fun models(
        manager: ModelManager,
        settings: OnDeviceSettings,
    ): OnDeviceModels = OnDeviceModels(manager, settings)

    @Provides
    fun check(
        provider: OnDeviceProvider,
        model: OnDeviceModel,
        settings: OnDeviceSettings,
    ): OnDeviceCheck = OnDeviceCheck(provider, model, settings)

    @Provides
    @IntoMap
    @StringKey(ModelManifestParser.LITERTLM)
    fun formatCheck(model: OnDeviceModel): FormatCheck = FormatCheck(model::check)
}
