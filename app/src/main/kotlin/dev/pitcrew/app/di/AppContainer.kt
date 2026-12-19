package dev.pitcrew.app.di

import android.content.Context
import dev.pitcrew.models.ModelRepository
import dev.pitcrew.models.createModelRepository

/**
 * Hand-rolled dependency container, created once by the application.
 *
 * @param context The application context, passed to dependencies that need one.
 */
class AppContainer(context: Context) {
    val modelRepository: ModelRepository = createModelRepository(context)
}
