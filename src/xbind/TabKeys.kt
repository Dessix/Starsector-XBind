package xbind

/**
 * The player's keys for the tabs of the campaign bottom bar. No game or library dependencies:
 * the patch reads this on every key check.
 */
internal object TabKeys {
    const val NONE = -1

    /**
     * The game's hidden control of each tab, in bar order. These are enum constant names, which the
     * game does not obfuscate (it stores control names in its settings).
     */
    val CONTROLS = arrayOf("CORE_CHARACTER", "CORE_FLEET", "CORE_REFIT", "CORE_CARGO", "CORE_MAP", "CORE_INTEL", "CORE_OUTPOSTS")

    /** The keys the game binds them to (C, F, R, I, Tab, E, D), from its control defaults in 0.98.5a-RC9. */
    val DEFAULTS = intArrayOf(46, 33, 19, 23, 15, 18, 32)

    /** LWJGL key code per tab, [NONE] for no key. Replaced as a whole, never mutated. */
    @Volatile
    var keys: IntArray = DEFAULTS.clone()

    val allDefault: Boolean get() = keys.contentEquals(DEFAULTS)

    fun tabOf(control: Any?): Int = if (control is Enum<*>) CONTROLS.indexOf(control.name) else -1
}
