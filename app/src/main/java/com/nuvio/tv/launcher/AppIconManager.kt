package com.nuvio.tv.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.nuvio.tv.domain.model.AppIconOption
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class AppIconSettingsState(
    val selected: AppIconOption = AppIconOption.ORIGINAL,
    val pending: AppIconOption? = null,
    val changeFailed: Boolean = false
)

@Singleton
class AppIconManager @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val launcherClasses = mapOf(
        AppIconOption.ORIGINAL to "com.nuvio.tv.launcher.AppIconDefault",
        AppIconOption.ARCTIC_BLUE to "com.nuvio.tv.launcher.AppIconArcticBlue",
        AppIconOption.EMERALD to "com.nuvio.tv.launcher.AppIconEmerald",
        AppIconOption.ROSE_GOLD to "com.nuvio.tv.launcher.AppIconRoseGold",
        AppIconOption.COPPER to "com.nuvio.tv.launcher.AppIconCopper",
        AppIconOption.GRAPHITE to "com.nuvio.tv.launcher.AppIconGraphite"
    )

    // Live TV fork: the same colors with "+ IPTV" on the icon and banner.
    private val castClasses = mapOf(
        AppIconOption.ORIGINAL to "com.nuvio.tv.livetv.branding.CastIconDefault",
        AppIconOption.ARCTIC_BLUE to "com.nuvio.tv.livetv.branding.CastIconArcticBlue",
        AppIconOption.EMERALD to "com.nuvio.tv.livetv.branding.CastIconEmerald",
        AppIconOption.ROSE_GOLD to "com.nuvio.tv.livetv.branding.CastIconRoseGold",
        AppIconOption.COPPER to "com.nuvio.tv.livetv.branding.CastIconCopper",
        AppIconOption.GRAPHITE to "com.nuvio.tv.livetv.branding.CastIconGraphite"
    )
    private val brandingPrefs = context.getSharedPreferences("livetv_app_icon", Context.MODE_PRIVATE)
    private fun allClasses() = launcherClasses.values + castClasses.values
    private fun classFor(option: AppIconOption) = castClasses.getValue(option)

    private val _state = MutableStateFlow(AppIconSettingsState())
    val state: StateFlow<AppIconSettingsState> = _state.asStateFlow()

    init {
        normalizeLauncherEntries()
        _state.value = AppIconSettingsState(selected = currentOption())
    }

    /**
     * Exactly one launcher entry enabled: the chosen color, with or without "+ IPTV". Also moves
     * people who picked a color before this existed onto the matching "+ IPTV" version.
     */
    private fun normalizeLauncherEntries() {
        val pm = context.packageManager
        val enabled = allClasses().filter { isEnabled(pm, it) }
        val option = currentOption()
        val wanted = classFor(option)
        if (brandingPrefs.contains("iptv_branding")) brandingPrefs.edit().remove("iptv_branding").apply()
        if (enabled == listOf(wanted)) return
        activate(option)
    }

    private fun isEnabled(pm: PackageManager, className: String): Boolean {
        val setting = runCatching { pm.getComponentEnabledSetting(component(className)) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return setting == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            // The one entry the manifest enables by default.
            (setting == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && className == castClasses.getValue(AppIconOption.ORIGINAL))
    }

    fun select(option: AppIconOption): Boolean {
        val current = _state.value
        if (current.pending != null || current.selected == option) return false

        _state.value = current.copy(pending = option, changeFailed = false)
        val changed = activate(option)
        _state.value = if (changed) {
            brandingPrefs.edit().putString("color", option.name).apply()
            AppIconSettingsState(selected = option)
        } else {
            current.copy(changeFailed = true)
        }
        return changed
    }

    fun clearFailure() {
        val current = _state.value
        if (!current.changeFailed) return
        _state.value = current.copy(changeFailed = false)
    }

    private fun currentOption(): AppIconOption {
        val packageManager = context.packageManager
        // The color in use, whichever of the two styles it's in.
        val explicitlyEnabled = (castClasses.entries + launcherClasses.entries).firstOrNull { (_, className) ->
            packageManager.getComponentEnabledSetting(component(className)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        if (explicitlyEnabled != null) return explicitlyEnabled.key
        brandingPrefs.getString("color", null)?.let { name ->
            runCatching { AppIconOption.valueOf(name) }.getOrNull()
        }?.let { return it }
        return AppIconOption.ORIGINAL
    }

    private fun restoreDefaultIfNeeded() {
        val packageManager = context.packageManager
        val hasEnabledComponent = castClasses.values.any { className ->
            packageManager.getComponentEnabledSetting(component(className)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        if (hasEnabledComponent) return

        val defaultClass = castClasses.getValue(AppIconOption.ORIGINAL)
        if (
            packageManager.getComponentEnabledSetting(component(defaultClass)) !=
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        ) {
            return
        }
        packageManager.setComponentEnabledSetting(
            component(defaultClass),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
    }

    private fun activate(option: AppIconOption): Boolean {
        val selectedClass = classFor(option)
        val packageManager = context.packageManager
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.setComponentEnabledSettings(
                    allClasses().map { className ->
                        PackageManager.ComponentEnabledSetting(
                            component(className),
                            if (className == selectedClass) {
                                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            } else {
                                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                            },
                            PackageManager.DONT_KILL_APP
                        )
                    }
                )
            } else {
                packageManager.setComponentEnabledSetting(
                    component(selectedClass),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
                allClasses()
                    .filterNot { it == selectedClass }
                    .forEach { className ->
                        packageManager.setComponentEnabledSetting(
                            component(className),
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP
                        )
                    }
            }
        }.isSuccess
    }

    private fun component(className: String): ComponentName =
        ComponentName(context.packageName, className)
}
