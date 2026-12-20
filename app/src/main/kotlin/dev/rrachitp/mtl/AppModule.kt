package dev.rrachitp.mtl

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.ml.runtime.ModelHostConfig

/** Values that come from brand.properties (via BuildConfig) for library modules, which have no brand values. */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** Model files are published in the repo's models/ folder on the main branch (models/README.md). */
    @Provides
    fun modelHost(): ModelHostConfig = ModelHostConfig("https://raw.githubusercontent.com/${BuildConfig.GITHUB_OWNER}/${BuildConfig.REPO_NAME}/main")
}
