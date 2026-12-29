package com.nuvio.tv.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.nuvio.tv.BuildConfig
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
    val changeFailed: Boolean = false,
    val castBranding: Boolean = !BuildConfig.IS_IPTV_ONLY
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
    private val isIptvOnly = BuildConfig.IS_IPTV_ONLY
    private val defaultClass =
        if (isIptvOnly) launcherClasses.getValue(AppIconOption.ORIGINAL)
        else castClasses.getValue(AppIconOption.ORIGINAL)
    private val brandingPrefs = context.getSharedPreferences("livetv_app_icon", Context.MODE_PRIVATE)
    private fun castBranding() =
        if (isIptvOnly) false else brandingPrefs.getBoolean("cast_branding", true)
    private fun allClasses(): List<String> =
        if (isIptvOnly) launcherClasses.values.toList() else launcherClasses.values + castClasses.values
    private fun classFor(option: AppIconOption, cast: Boolean) =
        (if (cast && !isIptvOnly) castClasses else launcherClasses).getValue(option)

    private val stateLock = Any()
    private val _state = MutableStateFlow(AppIconSettingsState())
    val state: StateFlow<AppIconSettingsState> = _state.asStateFlow()

    init {
        normalizeLauncherEntries()
        _state.value = AppIconSettingsState(selected = currentOption(), castBranding = castBranding())
    }

    /**
     * Exactly one launcher entry enabled: the chosen color, with or without "+ IPTV". Also moves
     * people who picked a color before this existed onto the matching "+ IPTV" version.
     */
    fun setCastBranding(enabled: Boolean): Boolean {
        if (isIptvOnly) return false
        return synchronized(stateLock) {
            val current = _state.value
            if (current.pending != null || current.castBranding == enabled) return@synchronized false
            val changed = activate(current.selected, enabled)
            if (changed) brandingPrefs.edit().putBoolean("cast_branding", enabled).commit()
            _state.value = if (changed) current.copy(castBranding = enabled, changeFailed = false)
            else current.copy(changeFailed = true)
            changed
        }
    }

    private fun normalizeLauncherEntries() {
        synchronized(stateLock) {
            val pm = context.packageManager
            val enabled = allClasses().filter { isEnabled(pm, it) }
            val option = currentOption()
            val wanted = classFor(option, castBranding())
            if (enabled == listOf(wanted)) return
            activate(option, castBranding())
        }
    }

    private fun isEnabled(pm: PackageManager, className: String): Boolean {
        val setting = runCatching { pm.getComponentEnabledSetting(component(className)) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return setting == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            // The one entry the manifest enables by default.
            (setting == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && className == defaultClass)
    }

    fun select(option: AppIconOption): Boolean {
        return synchronized(stateLock) {
            val current = _state.value
            if (current.pending != null || current.selected == option) return@synchronized false

            _state.value = current.copy(pending = option, changeFailed = false)
            val cast = if (isIptvOnly) false else current.castBranding
            val changed = activate(option, cast)
            _state.value = if (changed) {
                brandingPrefs.edit().putString("color", option.name).commit()
                AppIconSettingsState(selected = option, castBranding = cast)
            } else {
                current.copy(changeFailed = true)
            }
            changed
        }
    }

    fun clearFailure() {
        synchronized(stateLock) {
            val current = _state.value
            if (!current.changeFailed) return
            _state.value = current.copy(changeFailed = false)
        }
    }

    private fun currentOption(): AppIconOption {
        val packageManager = context.packageManager
        // The color in use, whichever of the two styles it's in.
        val entries =
            if (isIptvOnly) launcherClasses.entries else (castClasses.entries + launcherClasses.entries)
        val explicitlyEnabled = entries.firstOrNull { (_, className) ->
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
        val classes = if (isIptvOnly) launcherClasses.values else castClasses.values
        val hasEnabledComponent = classes.any { className ->
            packageManager.getComponentEnabledSetting(component(className)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        if (hasEnabledComponent) return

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

    private fun activate(option: AppIconOption, cast: Boolean = castBranding()): Boolean {
        val selectedClass = classFor(option, cast)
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
