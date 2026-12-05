package xbind

import com.fs.starfarer.api.BaseModPlugin
import com.fs.starfarer.api.Global
import lunalib.lunaSettings.LunaSettings
import xbind.ui.RadialTrigger
import lunalib.lunaSettings.LunaSettingsListener
import patchlib.api.PatchLib
import patchlib.patches.DebugPanelHotkeyPatch

private val log = Global.getLogger(XBindModPlugin::class.java)

class XBindModPlugin : BaseModPlugin() {
    override fun onApplicationLoad() {
        LunaSettings.addSettingsListener(Config)
        Config.reload()
    }

    override fun onGameLoad(newGame: Boolean) {
        Config.reload()
        CampaignAbilityRadial.register()
    }
}

/** Reads the keys from LunaLib into [TabKeys], at start and whenever the settings are saved. */
internal object Config : LunaSettingsListener {
    private const val MOD_ID = "xbind"
    private val FIELDS = arrayOf("xbind_tabCharacter", "xbind_tabFleet", "xbind_tabRefit", "xbind_tabCargo",
        "xbind_tabMap", "xbind_tabIntel", "xbind_tabCommand")

    fun reload() {
        try {
            // LunaLib stores an unset key as 0.
            TabKeys.keys = IntArray(FIELDS.size) { i ->
                (LunaSettings.getInt(MOD_ID, FIELDS[i]) ?: TabKeys.DEFAULTS[i]).let { if (it <= 0) TabKeys.NONE else it }
            }
        } catch (t: Throwable) {
            log.error("XBind: could not read the LunaLib settings, keeping the current keys", t)
        }
        try {
            // With every key on the game's default the patch is switched off in PatchLib's dispatcher altogether.
            if (TabKeys.allDefault) PatchLib.disablePatch(TabKeyPatch::class.java) else PatchLib.enablePatch(TabKeyPatch::class.java)
        } catch (t: Throwable) {
            log.warn("XBind: could not switch the patch in PatchLib ($t); it passes default keys through anyway")
        }
        try {
            PanelKeyPatch.ctrl = LunaSettings.getBoolean(MOD_ID, "xbind_panelCtrl") ?: false
            PanelKeyPatch.shift = LunaSettings.getBoolean(MOD_ID, "xbind_panelShift") ?: false
            PanelKeyPatch.alt = LunaSettings.getBoolean(MOD_ID, "xbind_panelAlt") ?: false
            PanelKeyPatch.key = (LunaSettings.getInt(MOD_ID, "xbind_panelKey") ?: 0).coerceAtLeast(0)
            // Exactly one of the two panel hotkeys runs: PatchLib's own Ctrl+P, or the override.
            if (PanelKeyPatch.key > 0) {
                PatchLib.disablePatch(DebugPanelHotkeyPatch::class.java)
                PatchLib.enablePatch(PanelKeyPatch::class.java)
            } else {
                PatchLib.disablePatch(PanelKeyPatch::class.java)
                PatchLib.enablePatch(DebugPanelHotkeyPatch::class.java)
            }
            log.info("XBind: PatchLib panel key is ${PanelKeyPatch.describe()}")
        } catch (t: Throwable) {
            log.error("XBind: could not set the PatchLib panel key; PatchLib's Ctrl+P stays as it is", t)
        }
        try {
            val on = LunaSettings.getBoolean(MOD_ID, "xbind_radialEnabled") ?: true
            val mouse = (LunaSettings.getInt(MOD_ID, "xbind_radialButton") ?: 5) - 1
            val key = (LunaSettings.getInt(MOD_ID, "xbind_radialKey") ?: 0).coerceAtLeast(0)
            CampaignAbilityRadial.trigger = if (on) RadialTrigger(mouse, key) else RadialTrigger()
            CampaignAbilityRadial.menu.style.radius = (LunaSettings.getInt(MOD_ID, "xbind_radialRadius") ?: 110).toFloat()
            CampaignAbilityRadial.menu.style.flickTime = (LunaSettings.getFloat(MOD_ID, "xbind_radialFlickTime") ?: 0.25f).coerceAtLeast(0f)
            CampaignAbilityRadial.menu.style.tooltipDelay = LunaSettings.getFloat(MOD_ID, "xbind_radialTooltipDelay") ?: 0.5f
            CampaignAbilityRadial.configure(
                (LunaSettings.getString(MOD_ID, "xbind_radialSource") ?: "Own layout") == "Own layout",
                (LunaSettings.getInt(MOD_ID, "xbind_radialSlotCount") ?: 8).coerceIn(1, 16))
        } catch (t: Throwable) {
            log.error("XBind: could not read the radial menu settings", t)
        }
        log.info("XBind: tab key codes ${TabKeys.keys.joinToString()}" +
            if (TabKeys.allDefault) " (all game defaults, patch off)" else " (key hook seen running: ${TabKeyPatch.active})")
    }

    override fun settingsChanged(modID: String) {
        if (modID == MOD_ID) reload()
    }
}
