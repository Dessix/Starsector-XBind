package xbind

import com.fs.starfarer.api.Global
import com.fs.starfarer.api.campaign.listeners.CampaignInputListener
import com.fs.starfarer.api.campaign.listeners.CampaignUIRenderingListener
import com.fs.starfarer.api.characters.AbilityPlugin
import com.fs.starfarer.api.combat.ViewportAPI
import com.fs.starfarer.api.input.InputEventAPI
import xbind.ui.RadialItem
import xbind.ui.RadialLayout
import xbind.ui.RadialMenu
import xbind.ui.RadialTrigger
import com.fs.starfarer.api.ui.TooltipMakerAPI
import org.starficz.starui.vanilla.VanillaColors
import java.awt.Color

/** One ability of the player's ability bar as a radial item; using it is the same as clicking its bar button. */
class AbilityRadialItem(val ability: AbilityPlugin) : RadialItem {
    override val id: String = ability.id
    override val label: String = ability.spec?.name ?: ability.id
    override val icon: String? = ability.spec?.iconName ?: ability.spriteName
    override val enabled get() = ability.isUsable || ability.isActive
    /** As the ability bar shows it, in the ability's own colours: progress while it runs, recharge after. */
    override val meter: Pair<Float, Color>?
        get() = when {
            ability.isInProgress && ability.showProgressIndicator() -> ability.progressFraction to (ability.progressColor ?: VanillaColors.base)
            ability.isActive && ability.showActiveIndicator() -> 1f to (ability.activeColor ?: VanillaColors.positive)
            ability.isOnCooldown && ability.showCooldownIndicator() -> ability.cooldownFraction to (ability.cooldownColor ?: VanillaColors.highlight)
            else -> null
        }
    override val status: Pair<String, Color>
        get() = when {
            ability.isActive || ability.isInProgress -> "Active" to VanillaColors.positive
            ability.isOnCooldown -> "Recharging ${(ability.cooldownFraction * 100).toInt()}%" to VanillaColors.highlight
            !ability.isUsable -> "Unavailable" to VanillaColors.negative
            else -> "Ready" to VanillaColors.base
        }
    override val tooltipWidth: Float get() = ability.tooltipWidth.takeIf { it > 0f } ?: 400f

    /** The ability's own tooltip, as its ability bar button shows it. */
    override fun createTooltip(tooltip: TooltipMakerAPI): Boolean {
        if (!ability.hasTooltip()) return false
        ability.createTooltip(tooltip, false)
        return true
    }

    override fun onSelect() {
        if (enabled) ability.pressButton()
        else Global.getSoundPlayer().playUISound("ui_button_disabled_pressed", 1f, 1f)
    }

    companion object {
        /** Every ability the player's fleet has, in the game's ability sort order. */
        fun all(): List<RadialItem> {
            val fleet = Global.getSector()?.playerFleet ?: return emptyList()
            return fleet.abilities.values.sortedWith(compareBy({ it.spec?.sortOrder ?: 0 }, { it.id })).map { AbilityRadialItem(it) }
        }

        /** The ability [id] if the fleet has it, otherwise a greyed placeholder that does nothing. */
        fun resolve(id: String): RadialItem {
            Global.getSector()?.playerFleet?.getAbility(id)?.let { return AbilityRadialItem(it) }
            val spec = try { Global.getSettings().getAbilitySpec(id) } catch (t: Throwable) { null }
            return object : RadialItem {
                override val id = id
                override val label = spec?.name ?: id
                override val icon = spec?.iconName
                override val enabled get() = false
                override val status get() = "Not in fleet" to VanillaColors.negative
                override fun createTooltip(tooltip: TooltipMakerAPI): Boolean {
                    tooltip.addTitle(label)
                    tooltip.addPara("Your fleet does not have this ability.", 10f, VanillaColors.negative)
                    return true
                }
                override fun onSelect() { Global.getSoundPlayer().playUISound("ui_button_disabled_pressed", 1f, 1f) }
            }
        }

        /** The current ability bar, in slot order, honouring each slot's hyperspace ability while in hyperspace. */
        fun currentBar(): List<RadialItem> {
            val fleet = Global.getSector()?.playerFleet ?: return emptyList()
            val slots = Global.getSector().uiData?.abilitySlotsAPI?.currSlotsCopy ?: return emptyList()
            val hyper = fleet.isInHyperspace
            return slots.sortedBy { it.slotId }.mapNotNull { slot ->
                val id = (if (hyper) slot.inHyperAbilityId?.takeIf { it.isNotEmpty() } else null) ?: slot.abilityId
                if (id.isNullOrEmpty()) null else fleet.getAbility(id)?.let { AbilityRadialItem(it) }
            }
        }
    }
}

/**
 * The campaign-map use of [RadialMenu]: hold the trigger to pick an ability. Either mirrors the current
 * ability bar, or uses its own layout, edited in place by opening the menu with Shift held and stored in
 * XBind's own file in the game's common folder ([LAYOUT_FILE]), shared by every save. Registered as a transient sector listener on each game load.
 */
object CampaignAbilityRadial : CampaignInputListener, CampaignUIRenderingListener {
    /** Mouse5 by default; set from LunaLib. Neither input set switches it off. */
    @Volatile @JvmStatic var trigger = RadialTrigger(mouseButton = 4)

    val menu = RadialMenu().apply {
        style.emptyText = "No abilities here"
        editTitle = "Radial ability menu"
        itemSource = AbilityRadialItem::currentBar
        canOpen = {
            val sector = Global.getSector()
            val ui = sector?.campaignUI
            ui != null && sector.playerFleet != null && !ui.isShowingDialog && !ui.isShowingMenu && ui.currentCoreTab == null
        }
    }

    /** In saves/common; the game appends ".data". One line: ability ids, comma-separated, clockwise from up. */
    const val LAYOUT_FILE = "xbind_radial_layout.txt"
    private val log = Global.getLogger(CampaignAbilityRadial::class.java)

    /** Own layout from [LAYOUT_FILE] with [count] slots, or null to mirror the ability bar. */
    fun configure(ownLayout: Boolean, count: Int) {
        if (!ownLayout) { menu.layout = null; return }
        val stored = load()
        var ids = RadialLayout.parse(stored, count)
        if (stored == null) {
            // First use: start from the current bar so the ring isn't empty.
            val bar = AbilityRadialItem.currentBar().map { it?.id }
            ids = List(count) { bar.getOrNull(it) }
        }
        menu.layout = RadialLayout(ids, AbilityRadialItem::resolve, AbilityRadialItem::all) { save(RadialLayout.format(it)) }
        if (stored == null && Global.getSector()?.playerFleet != null) save(RadialLayout.format(ids))
    }

    private fun load(): String? = try {
        val s = Global.getSettings()
        if (s.fileExistsInCommon(LAYOUT_FILE)) s.readTextFileFromCommon(LAYOUT_FILE).trim() else null
    } catch (t: Throwable) {
        log.error("XBind: could not read the radial layout from $LAYOUT_FILE", t); null
    }

    private fun save(text: String) {
        try { Global.getSettings().writeTextFileToCommon(LAYOUT_FILE, text) } catch (t: Throwable) {
            log.error("XBind: could not save the radial layout to $LAYOUT_FILE; it lasts until the game closes", t)
        }
    }

    fun register() {
        val lm = Global.getSector()?.listenerManager ?: return
        if (!lm.hasListener(this)) lm.addListener(this, true)
        menu.close()
    }

    override fun getListenerInputPriority() = 0
    // Input comes from [RadialInputPatch], ahead of every listener; see there for why.
    override fun processCampaignInputPreCore(events: List<InputEventAPI>) {}

    fun processInput(events: List<InputEventAPI>) {
        val t = trigger
        if (!t.isSet) { menu.close(); return }
        menu.handleInput(events, t)
    }
    override fun processCampaignInputPreFleetControl(events: List<InputEventAPI>) {}
    override fun processCampaignInputPostCore(events: List<InputEventAPI>) {}

    override fun renderInUICoordsAboveUIBelowTooltips(viewport: ViewportAPI?) {
        try { menu.render() } catch (t: Throwable) { log.error("XBind: radial menu render failed", t) }
    }
    override fun renderInUICoordsBelowUI(viewport: ViewportAPI?) {}
    override fun renderInUICoordsAboveUIAndTooltips(viewport: ViewportAPI?) {
        try { menu.renderOverlay() } catch (t: Throwable) { log.error("XBind: radial overlay render failed", t) }
    }
}
