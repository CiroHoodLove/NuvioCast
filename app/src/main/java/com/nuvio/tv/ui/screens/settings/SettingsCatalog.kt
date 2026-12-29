package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.BuildConfig

internal enum class SettingsRailGroup {
    YOU,
    LOOK,
    WATCH,
    EXTRAS,
    SERVICES,
    SYSTEM
}

internal enum class SettingsCategory(val group: SettingsRailGroup) {
    SEARCH(SettingsRailGroup.YOU),
    ACCOUNT(SettingsRailGroup.YOU),
    // Profiles & Sync: Nuvio's profiles, sync to other devices and backups on one page.
    SHARING(SettingsRailGroup.YOU),
    PROFILES(SettingsRailGroup.YOU),
    WATCH_PARTY(SettingsRailGroup.YOU),
    APPEARANCE(SettingsRailGroup.LOOK),
    LAYOUT(SettingsRailGroup.LOOK),
    SIDE_MENU(SettingsRailGroup.LOOK), // Live TV fork
    CONTENT_DISCOVERY(SettingsRailGroup.WATCH),
    PLAYBACK(SettingsRailGroup.WATCH),
    REMOTE_BUTTONS(SettingsRailGroup.WATCH), // Live TV fork
    LIVE_TV(SettingsRailGroup.EXTRAS), // Live TV fork
    ON_DEMAND(SettingsRailGroup.EXTRAS), // Live TV fork
    SPORTS(SettingsRailGroup.EXTRAS), // Live TV fork
    CALENDAR(SettingsRailGroup.EXTRAS), // Live TV fork
    VPN(SettingsRailGroup.EXTRAS),
    INTEGRATION(SettingsRailGroup.SERVICES),
    TRACKING(SettingsRailGroup.SERVICES),
    ADVANCED(SettingsRailGroup.SYSTEM),
    ABOUT(SettingsRailGroup.SYSTEM),
    DEBUG(SettingsRailGroup.SYSTEM),
    EXPERIENCE(SettingsRailGroup.SYSTEM)
}

internal fun visibleSettingsCategories(
    isPrimaryProfile: Boolean,
    isEssentialMode: Boolean,
    isDebugBuild: Boolean,
    isWatchPartyAvailable: Boolean = false
): List<SettingsCategory> = SettingsCategory.entries.filter { category ->
    if (BuildConfig.IS_IPTV_ONLY) {
        when (category) {
            SettingsCategory.SEARCH,
            SettingsCategory.APPEARANCE,
            SettingsCategory.SIDE_MENU,
            SettingsCategory.PLAYBACK,
            SettingsCategory.REMOTE_BUTTONS,
            SettingsCategory.LIVE_TV,
            SettingsCategory.ON_DEMAND,
            SettingsCategory.SPORTS,
            SettingsCategory.CALENDAR,
            SettingsCategory.ABOUT -> true
            // Keep ACCOUNT (primary profile) and SHARING so core AuthManager/Supabase
            // sign-in, profiles, backups, and LiveTvCloudSync stay reachable until inner
            // screens are audited and split.
            SettingsCategory.ACCOUNT -> isPrimaryProfile
            SettingsCategory.SHARING -> true
            SettingsCategory.DEBUG -> isDebugBuild
            SettingsCategory.PROFILES,
            SettingsCategory.WATCH_PARTY,
            SettingsCategory.LAYOUT,
            SettingsCategory.CONTENT_DISCOVERY,
            SettingsCategory.VPN,
            SettingsCategory.INTEGRATION,
            SettingsCategory.TRACKING,
            SettingsCategory.ADVANCED,
            SettingsCategory.EXPERIENCE -> false
        }
    } else {
        when (category) {
            SettingsCategory.ACCOUNT -> isPrimaryProfile
            // Manage Profiles lives on Profiles & Sync now.
            SettingsCategory.PROFILES -> false
            SettingsCategory.WATCH_PARTY -> isWatchPartyAvailable
            SettingsCategory.DEBUG -> isDebugBuild && !isEssentialMode
            SettingsCategory.EXPERIENCE -> false
            else -> true
        }
    }
}

internal fun List<SettingsCategory>.startsNewGroup(index: Int): Boolean =
    index > 0 && this[index - 1].group != this[index].group
