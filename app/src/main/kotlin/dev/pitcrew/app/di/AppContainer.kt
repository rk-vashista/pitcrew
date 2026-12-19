package dev.pitcrew.app.di

import android.content.Context
import dev.pitcrew.app.data.FakeModelRepository
import dev.pitcrew.models.ModelRepository

/**
 * Hand-rolled dependency container, created once by the application.
 *
 * @param context The application context, passed to dependencies that need one.
 */
class AppContainer(context: Context) {
    val modelRepository: ModelRepository = FakeModelRepository()
}
