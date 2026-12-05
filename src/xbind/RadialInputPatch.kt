package xbind

import com.fs.starfarer.api.input.InputEventAPI
import com.fs.starfarer.campaign.CampaignState
import patchlib.api.context.BeforeContext
import patchlib.api.match.ClassMatch
import patchlib.api.match.MethodMatch
import patchlib.api.patch.Before
import patchlib.api.patch.Patch

/**
 * Feeds the campaign radial its input ahead of the whole campaign input pipeline, the way PanelKeyPatch
 * sees keys before anything else. The events the radial uses are then taken out of the list, not just
 * consumed: some listeners (IndEvo's skillshot) read events without checking isConsumed, and crash on a
 * consumed one. Nothing after this hook ever sees the radial's presses.
 */
@Patch(target = ClassMatch(type = CampaignState::class))
object RadialInputPatch {
    private val log = com.fs.starfarer.api.Global.getLogger(RadialInputPatch::class.java)
    private var reported = false

    @JvmStatic
    @Before(target = MethodMatch(methodName = "processInput", parameterCount = 2))
    fun beforeProcessInput(context: BeforeContext) {
        @Suppress("UNCHECKED_CAST")
        val events = context.getArg(0) as? List<InputEventAPI> ?: return
        val fresh = events.filterTo(HashSet()) { !it.isConsumed }
        CampaignAbilityRadial.processInput(events)
        if (fresh.none { it.isConsumed }) return
        val how = try {
            (events as MutableList<InputEventAPI>).removeAll { it in fresh && it.isConsumed }
            "removed from the game's list"
        } catch (_: UnsupportedOperationException) {
            // Not editable: hand the rest of the game a filtered copy instead.
            try {
                context.setArg(0, events.filterNot { it in fresh && it.isConsumed })
                "game's list is read-only; passed on a filtered copy"
            } catch (t: Throwable) {
                log.warn("XBind: could not strip the radial's events; they stay in the list, consumed", t)
                "left in place, consumed (read-only list and no copy)"
            }
        }
        if (!reported) { reported = true; log.info("XBind: radial input events $how (${events.javaClass.name})") }
    }
}
