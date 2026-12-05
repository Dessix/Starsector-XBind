package xbind

import com.fs.starfarer.BaseGameState
import com.fs.starfarer.api.input.InputEventAPI
import com.fs.starfarer.api.ui.UIPanelAPI
import org.lwjgl.input.Keyboard
import patchlib.api.context.BeforeContext
import patchlib.api.match.ClassMatch
import patchlib.api.match.MethodMatch
import patchlib.api.patch.Before
import patchlib.api.patch.Patch
import patchlib.api.query.MethodQuery
import patchlib.ui.DebugPanel

/**
 * Opens PatchLib's debug panel on the player's key instead of PatchLib's hardcoded Ctrl+P.
 *
 * It hooks exactly what PatchLib's own DebugPanelHotkeyPatch hooks (processInput of every game state:
 * title screen, campaign, combat, refit...), so the panel opens everywhere PatchLib's own key does.
 * While an override key is set, [Config] switches PatchLib's patch off and this one on; with no
 * override set it is the other way round and Ctrl+P behaves as PatchLib ships it.
 *
 * Modifiers must match exactly, so an override like Ctrl+Shift+P leaves Ctrl+P free for the game.
 */
@Patch(target = ClassMatch(subtype = BaseGameState::class))
object PanelKeyPatch {
    @Volatile @JvmStatic var key = 0
    @Volatile @JvmStatic var ctrl = false
    @Volatile @JvmStatic var shift = false
    @Volatile @JvmStatic var alt = false

    private val GET_SCREEN_PANEL = MethodQuery.create().methodName("getScreenPanel").parameterCount(0).build()

    @JvmStatic
    @Before(target = MethodMatch(methodName = "processInput", parameterCount = 2))
    fun beforeProcessInput(context: BeforeContext) {
        val want = key
        if (want <= 0) return
        @Suppress("UNCHECKED_CAST")
        val events = context.getArg(0) as? List<InputEventAPI> ?: return
        for (event in events) {
            if (event.isConsumed || event.isRepeat || !event.isKeyDownEvent || event.eventValue != want) continue
            if (event.isCtrlDown != ctrl || event.isShiftDown != shift || event.isAltDown != alt) continue
            if (!context.hasMethod(GET_SCREEN_PANEL)) return
            event.consume()
            val screen: UIPanelAPI = context.getMethod(GET_SCREEN_PANEL).call()
            DebugPanel.toggle(screen)
            return
        }
    }

    fun describe(): String = if (key <= 0) "PatchLib default (Ctrl+P)" else
        listOfNotNull("Ctrl".takeIf { ctrl }, "Shift".takeIf { shift }, "Alt".takeIf { alt }, Keyboard.getKeyName(key)).joinToString("+")
}
