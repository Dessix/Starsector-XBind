package xbind

import com.fs.starfarer.api.input.InputEventAPI
import org.lwjgl.input.Keyboard
import patchlib.api.context.AfterContext
import patchlib.api.context.BeforeContext
import patchlib.api.match.ClassMatch
import patchlib.api.match.MethodMatch
import patchlib.api.match.StaticType
import patchlib.api.patch.After
import patchlib.api.patch.Before
import patchlib.api.patch.Patch

/**
 * Patches the game's control table, the one place that decides whether an input event is the key of
 * a control. The tab buttons of the bottom bar, tab switching inside the open screens and the
 * tab shortcuts on dialog options (makeOptionOpenCore) all ask it, so they all follow the keys in
 * [TabKeys] and the original key stops matching.
 *
 * The class and its methods have obfuscated names (com.fs.starfarer.title.new.super in 0.98.5a-RC9),
 * so they are matched by shape instead, and each handler checks its arguments before doing anything:
 *  - class: under com.fs.starfarer.title, declaring a static boolean method with three parameters
 *    and a static no-argument method returning java.util.Map (the binding table getter)
 *  - key check: static boolean (event, mode, control)
 *  - key name: static String (control), used for the highlighted letter or "[KEY]" on a label
 * Only the package name and those shapes are assumed; a tab whose key is the game's own is passed through.
 */
@Patch(target = ClassMatch(
    packageName = "com.fs.starfarer.title", packageRecursive = true,
    methodMatches = [
        MethodMatch(staticType = StaticType.STATIC, returnTypeName = "boolean", parameterCount = 3),
        MethodMatch(staticType = StaticType.STATIC, returnTypeName = "java.util.Map", parameterCount = 0),
    ]))
object TabKeyPatch {
    /** Set once a tab control has been seen by the key check: the proof that the hook is installed. */
    @Volatile
    @JvmStatic
    var active = false
        private set

    /** boolean matches(event, mode, control): answers for a rebound tab control with the player's key. */
    @JvmStatic
    @Before(target = MethodMatch(staticType = StaticType.STATIC, returnTypeName = "boolean", parameterCount = 3))
    fun beforeKeyCheck(context: BeforeContext) {
        try {
            val tab = TabKeys.tabOf(context.getArg(2))
            if (tab < 0) return
            active = true
            val key = TabKeys.keys[tab]
            if (key == TabKeys.DEFAULTS[tab]) return
            val event = context.getArg(0) as? InputEventAPI ?: return
            // The modes are an enum whose constant names are not obfuscated either.
            val rightType = when ((context.getArg(1) as? Enum<*>)?.name) {
                "BUTTON_DOWN" -> event.isKeyDownEvent
                "BUTTON_UP" -> event.isKeyUpEvent
                "OTHER" -> event.isKeyboardEvent
                else -> return
            }
            // As in the original for these controls: the key alone decides, whatever modifiers are held.
            context.skipOriginal(key > 0 && rightType && event.isKeyboardEvent && event.eventValue == key)
        } catch (t: Throwable) {
            // Leave the game's own answer in place.
        }
    }

    /** String keyName(control): null means "no key", and the label is then left without a hint. */
    @JvmStatic
    @After(target = MethodMatch(staticType = StaticType.STATIC, returnTypeName = "java.lang.String", parameterCount = 1))
    fun afterKeyName(context: AfterContext) {
        try {
            val tab = TabKeys.tabOf(context.getArg(0))
            if (tab < 0) return
            val key = TabKeys.keys[tab]
            if (key == TabKeys.DEFAULTS[tab]) return
            context.setReturnValue(if (key > 0) Keyboard.getKeyName(key) else null)
        } catch (t: Throwable) {
        }
    }
}
