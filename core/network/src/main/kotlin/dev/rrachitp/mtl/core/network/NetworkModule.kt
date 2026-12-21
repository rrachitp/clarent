package dev.rrachitp.mtl.core.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun guard(store: DataStore<Preferences>): DataStoreOfflineMode = DataStoreOfflineMode(store)

    @Provides
    fun offline(guard: DataStoreOfflineMode): OfflineMode = guard

    /** The one HTTP client of the app. HTTPS is enforced by the network security config and by each user of it. */
    @Provides
    @Singleton
    fun http(guard: DataStoreOfflineMode): OkHttpClient = guard.client()
}
