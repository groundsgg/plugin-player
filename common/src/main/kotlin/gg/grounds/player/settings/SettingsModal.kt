package gg.grounds.player.settings

internal sealed interface SettingsModal {
    data object Language : SettingsModal
}

internal data class SettingsUiState(
    val tab: SettingsMenu.Tab,
    val modal: SettingsModal? = null,
    val choosingManualRegion: Boolean = false,
)
