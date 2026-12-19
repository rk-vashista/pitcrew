package dev.pitcrew.driving

import dev.pitcrew.core.settings.SettingsStore
import dev.pitcrew.core.tools.Toolbox
import dev.pitcrew.models.ModelRepository

/**
 * What the driving session needs from the app. The app builds each once, in `Application.onCreate`, and
 * passes the same instances to its UI, so both sides see one set of settings and one set of installed models.
 *
 * @property models the installed-model repository.
 * @property settings the one settings store. Two stores on the same file do not see each other's changes.
 * @property tools the phone tools, from `createToolbox(context)` in the `tools` module.
 */
public class DrivingDependencies(
    public val models: ModelRepository,
    public val settings: SettingsStore,
    public val tools: Toolbox,
)
