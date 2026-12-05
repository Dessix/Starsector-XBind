package xbind.ui

import com.fs.starfarer.api.Global
import com.fs.starfarer.api.input.InputEventAPI
import com.fs.starfarer.api.ui.TooltipMakerAPI
import org.lazywizard.lazylib.ui.LazyFont
import org.lwjgl.opengl.GL11
import org.starficz.starui.Alignment
import org.starficz.starui.Anchor
import org.starficz.starui.Axis
import org.starficz.starui.Size
import org.starficz.starui.UIState
import org.starficz.starui.components.Box
import org.starficz.starui.components.Button
import org.starficz.starui.components.Column
import org.starficz.starui.components.CustomPanel
import org.starficz.starui.components.Image
import org.starficz.starui.components.Row
import org.starficz.starui.components.Text
import org.starficz.starui.components.TooltipMakerPanel
import org.starficz.starui.modifier.Modifier
import org.starficz.starui.modifier.align
import org.starficz.starui.modifier.anchor
import org.starficz.starui.modifier.background
import org.starficz.starui.modifier.border
import org.starficz.starui.modifier.onClick
import org.starficz.starui.modifier.onHover
import org.starficz.starui.modifier.onRender
import org.starficz.starui.modifier.padding
import org.starficz.starui.modifier.tooltip
import org.starficz.starui.vanilla.VanillaColors
import org.starficz.starui.vanilla.withAlpha
import org.starficz.starui.window.StarUILayer
import org.starficz.starui.window.showLayer
import java.awt.Color
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One entry of a [RadialMenu]. Everything is read every frame while the menu is open, so live state
 * (cooldowns, availability) can be returned directly. Build one with [RadialItem.of] or implement it.
 */
interface RadialItem {
    /** Stable id, used by [RadialLayout] to store the item. */
    val id: String get() = label
    val label: String
    /** Sprite path or settings sprite id for [com.fs.starfarer.api.SettingsAPI.getSprite]; null draws no icon. */
    val icon: String? get() = null
    /** Greys the icon out; selecting it still calls [onSelect], which decides what to do. */
    val enabled: Boolean get() = true
    /** A thin arc around the icon: how full (0..1) and in which colour (recharge, progress); null for none. */
    val meter: Pair<Float, Color>? get() = null
    /** Short state line shown in the centre while pointed at, e.g. "Ready"; null for none. */
    val status: Pair<String, Color>? get() = null
    val tooltipWidth: Float get() = 400f
    /** Fills a vanilla tooltip for this item; return false for none (the label is shown instead). */
    fun createTooltip(tooltip: TooltipMakerAPI): Boolean = false
    fun onSelect()

    companion object {
        fun of(label: String, icon: String? = null, id: String = label, enabled: () -> Boolean = { true }, onSelect: () -> Unit): RadialItem =
            object : RadialItem {
                override val id = id
                override val label = label
                override val icon = icon
                override val enabled get() = enabled()
                override fun onSelect() = onSelect()
            }
    }
}

/**
 * What opens a [RadialMenu] with [RadialMenu.handleInput]: an LWJGL mouse button (0 left, 1 right, 2 middle,
 * 3/4 side buttons; negative for none) and/or a LWJGL keyboard key code (0 for none). Either one works.
 */
data class RadialTrigger(var mouseButton: Int = -1, var key: Int = 0) {
    val isSet get() = mouseButton >= 0 || key > 0
    fun matches(e: InputEventAPI): Boolean = when {
        e.isMouseEvent -> mouseButton >= 0 && (e.isMouseDownEvent || e.isMouseUpEvent) && e.eventValue == mouseButton
        e.isKeyboardEvent -> key > 0 && e.eventValue == key
        else -> false
    }
}

/**
 * A user-arranged ring: fixed slots holding item ids, some empty. Slot positions stay put, so the
 * same item is always in the same direction. [RadialMenu] edits it in the editor and reports every
 * change through [onChange], where the owner stores the ids.
 *
 * @param resolve turns a stored id into an item; for an id that no longer means anything, return an
 *   item with `enabled = false` so the slot shows as unavailable instead of vanishing.
 * @param candidates everything the editor offers for a slot.
 */
class RadialLayout(
    slots: List<String?>,
    val resolve: (String) -> RadialItem?,
    val candidates: () -> List<RadialItem>,
    val onChange: (List<String?>) -> Unit = {},
) {
    private val ids = slots.toMutableList()
    val size get() = ids.size
    val slots: List<String?> get() = ids.toList()

    fun item(i: Int): RadialItem? = ids.getOrNull(i)?.let(resolve)

    fun set(i: Int, id: String?) {
        if (i !in ids.indices || ids[i] == id) return
        ids[i] = id; onChange(slots)
    }

    fun swap(i: Int, j: Int) {
        if (i == j || i !in ids.indices || j !in ids.indices) return
        val t = ids[i]; ids[i] = ids[j]; ids[j] = t; onChange(slots)
    }

    fun resize(n: Int) {
        if (n == ids.size || n < 1) return
        while (ids.size < n) ids.add(null)
        while (ids.size > n) ids.removeAt(ids.size - 1)
        onChange(slots)
    }

    companion object {
        /** "a,b,,c" form, an empty entry being an empty slot; padded or cut to [size]. */
        fun parse(text: String?, size: Int): List<String?> {
            val parts = text.orEmpty().split(',').map { it.trim().ifEmpty { null } }
            return List(size) { parts.getOrNull(it) }
        }
        fun format(slots: List<String?>): String = slots.joinToString(",") { it.orEmpty() }
    }
}

/**
 * Look of a [RadialMenu]. Sizes are in the coordinates the menu is drawn in (UI pixels for the screen overlays).
 * A colour left null follows vanilla's UI theme (the player faction's colours), read every frame.
 */
data class RadialStyle(
    var radius: Float = 110f,
    var iconSize: Float = 48f,
    var deadZone: Float = 28f,
    /**
     * Seconds after opening in which the selection goes by direction alone, at any distance, so a quick
     * flick that overshoots the ring still lands. After it, only the drawn pie (dead zone to the outer
     * edge of the icons) selects; the centre or beyond the ring cancels. 0 for no flick window.
     */
    var flickTime: Float = 0.25f,
    /** Seconds the cursor rests on an item before its tooltip shows; negative for never. */
    var tooltipDelay: Float = 0.5f,
    var labelFont: String = "graphics/fonts/insignia15LTaa.fnt",
    var titleFont: String = "graphics/fonts/orbitron20aa.fnt",
    var labelSize: Float = 15f,
    var titleSize: Float = 20f,
    var backdrop: Color? = null,
    var slot: Color? = null,
    var slotEmpty: Color? = null,
    var slotSelected: Color? = null,
    var slotEditing: Color? = null,
    var line: Color? = null,
    var label: Color? = null,
    var labelSelected: Color? = null,
    var hint: Color? = null,
    var cancelText: String = "Cancel",
    var emptyText: String = "Nothing here",
) {
    internal val cBackdrop get() = backdrop ?: VanillaColors.panel.withAlpha(200)
    internal val cSlot get() = slot ?: VanillaColors.dark.withAlpha(200)
    internal val cSlotEmpty get() = slotEmpty ?: VanillaColors.dark.withAlpha(90)
    internal val cSlotSelected get() = slotSelected ?: VanillaColors.base.withAlpha(150)
    internal val cSlotEditing get() = slotEditing ?: VanillaColors.highlight.withAlpha(150)
    internal val cLine get() = line ?: VanillaColors.base.withAlpha(160)
    internal val cLabel get() = label ?: VanillaColors.text
    internal val cLabelSelected get() = labelSelected ?: VanillaColors.bright
    internal val cHint get() = hint ?: VanillaColors.gray
}

/**
 * A press-drag-release ring menu, independent of where it is used. The owner feeds it input and calls
 * [render] in its own render pass; the menu holds no global state, so several can exist side by side
 * (campaign map, combat, a custom panel).
 *
 * Items come from [layout] when one is set (fixed slots, editable), otherwise from [itemSource]. Swiping
 * toward an empty slot picks the nearest item by angle; the ring is drawn as slices showing which
 * directions pick what. Resting on an item for [RadialStyle.tooltipDelay] shows its vanilla tooltip
 * (a StarUI layer beside the ring).
 *
 * Two ways to drive it:
 *  - [handleInput] with a [RadialTrigger] every frame: opens on press at the cursor, selects on release.
 *    Pressing with [editModifier] held opens the editor instead, when there is a layout, as does pressing
 *    [editButton] while the ring is open.
 *  - by hand: [open] / [openEditor], [update] and [tick] each frame, then [release] or [close].
 *
 * The editor is a modal StarUI layer (pauses, dims, Escape closes): the ring, plus a vanilla-styled picker of
 * [RadialLayout.candidates] with their tooltips.
 *
 * Coordinates are UI pixels (as UI-coordinate render callbacks use); [update] with no arguments reads the mouse.
 */
class RadialMenu(var style: RadialStyle = RadialStyle()) {
    var isOpen = false
        private set
    /** The editor layer is up. */
    var isEditing = false
        private set
    var centerX = 0f
        private set
    var centerY = 0f
        private set
    /** One entry per slot; null is an empty slot. */
    var items: List<RadialItem?> = emptyList()
        private set
    /** Slot the cursor points at, or -1. */
    var selected = -1
        private set

    /** Called before opening; return false to refuse (for example while a dialog is up). */
    var canOpen: () -> Boolean = { true }
    /** Supplies the items each time the menu opens, when there is no [layout]. */
    var itemSource: () -> List<RadialItem?> = { emptyList() }
    /** Fixed, editable slots; takes precedence over [itemSource]. */
    var layout: RadialLayout? = null
    /** Held while pressing the trigger to open the editor instead. */
    var editModifier: (InputEventAPI) -> Boolean = { it.isShiftDown }
    /** Mouse button (LWJGL index; 1 is right) that switches the open ring to the editor; negative for none. */
    var editButton: Int = 1
    /** Title of the editor's picker. */
    var editTitle: String = "Edit radial menu"

    private var openedBy: Pair<Boolean, Int>? = null
    private val editSlot = UIState(-1)
    private var dragFrom = -1
    /** Picker item being dragged onto the ring, if any; dropped on mouse-up over a slot. */
    private var dragItem: RadialItem? = null
    /** Picker item pressed but not yet moved far enough to count as a drag; a release before then is a click. */
    private var pressItem: RadialItem? = null
    private var pressX = 0f
    private var pressY = 0f
    private var editLayer: StarUILayer? = null

    private var hoverSlot = -1
    private var hoverSince = 0L
    private var tooltipLayer: StarUILayer? = null

    private val fonts = HashMap<String, LazyFont?>()

    private fun loadItems(): List<RadialItem?> = layout?.let { l -> List(l.size) { l.item(it) } } ?: itemSource()

    fun open(x: Float, y: Float) {
        items = loadItems()
        centerX = x; centerY = y
        selected = -1
        hoverSlot = -1
        openedAt = System.nanoTime()
        isOpen = true
    }

    fun close() {
        closeTooltip()
        val wasEditing = isEditing
        isOpen = false; isEditing = false; selected = -1; openedBy = null; dragFrom = -1; editSlot.value = -1
        if (wasEditing) editLayer?.let { editLayer = null; it.close() }
    }

    /** Closes and runs the pointed item, if any. Returns it. */
    fun release(): RadialItem? {
        val item = items.getOrNull(selected)
        close()
        try { item?.onSelect() } catch (t: Throwable) { log.error("RadialMenu: item '${item?.label}' failed", t) }
        return item
    }

    fun update(mouseX: Float = Global.getSettings().mouseX.toFloat(), mouseY: Float = Global.getSettings().mouseY.toFloat()) {
        if (!isOpen) return
        selected = pick(mouseX - centerX, mouseY - centerY)
    }

    /** Hover tooltip timing; call every frame while driving the menu by hand ([handleInput] calls it). */
    fun tick() {
        if (!isOpen || isEditing) { closeTooltip(); return }
        if (selected != hoverSlot) {
            hoverSlot = selected; hoverSince = System.nanoTime(); closeTooltip(); return
        }
        val delay = style.tooltipDelay
        if (tooltipLayer == null && delay >= 0f && selected >= 0 && (System.nanoTime() - hoverSince) / 1e9 >= delay) {
            items.getOrNull(selected)?.let { showTooltip(it) }
        }
    }

    /**
     * Hold-to-open on [trigger]. Opens on press at the cursor and selects on release of the same input;
     * consumes those presses and releases. Call every frame from a processInput hook (also with no events);
     * returns true if it consumed anything. While the editor is up its layer takes the input instead.
     */
    fun handleInput(events: List<InputEventAPI>, trigger: RadialTrigger): Boolean {
        if (isEditing) return false
        return try {
            handleInputUnsafe(events, trigger)
        } catch (t: Throwable) {
            log.error("RadialMenu: input handling failed, closing the menu", t)
            try { close() } catch (_: Throwable) {}
            false
        }
    }

    // The game throws on reading any data of a consumed event: everything is read before consume().
    private fun handleInputUnsafe(events: List<InputEventAPI>, trigger: RadialTrigger): Boolean {
        if (isOpen && !canOpen()) close()
        var used = false
        for (e in events) {
            // Another listener may consume events mid-loop; never read a consumed one.
            if (e.isConsumed) continue
            // While the ring is open, [editButton] switches to the editor (no chord needed).
            if (isOpen && layout != null && editButton >= 0 && e.isMouseEvent && e.isMouseDownEvent &&
                e.eventValue == editButton && !trigger.matches(e)) {
                val cx = centerX; val cy = centerY
                e.consume(); used = true
                openEditor(cx, cy)
                return true
            }
            if (!trigger.matches(e)) continue
            val mouse = e.isMouseEvent
            val source = mouse to e.eventValue
            val down = if (mouse) e.isMouseDownEvent else e.isKeyDownEvent
            val up = if (mouse) e.isMouseUpEvent else e.isKeyUpEvent
            val repeat = e.isRepeat
            // Keyboard events carry no cursor position: use the mouse's.
            val x = if (mouse) e.x.toFloat() else Global.getSettings().mouseX.toFloat()
            val y = if (mouse) e.y.toFloat() else Global.getSettings().mouseY.toFloat()
            if (down && !isOpen && canOpen()) {
                val edit = layout != null && editModifier(e)
                e.consume(); used = true
                if (edit) { openEditor(x, y); return true }
                open(x, y)
                openedBy = source
            } else if (down && isOpen && repeat) {
                e.consume(); used = true
            } else if (up && isOpen && openedBy == source) {
                e.consume(); used = true
                update(x, y)
                release()
            }
        }
        if (isOpen) { update(); tick() }
        return used
    }

    // ---------------------------------------------------------------------------------------------
    // Geometry

    /**
     * Where slot [i] is drawn. In use, an occupied slot sits in the middle of its pie slice (which grows
     * into neighbouring empty slots); in the editor every slot sits at its own direction.
     */
    fun angleOf(i: Int): Double {
        val u = if (isEditing || items.getOrNull(i) == null) i.toDouble()
                else slices().firstOrNull { it.first == i }?.let { (it.second + it.third) / 2 } ?: i.toDouble()
        return Math.PI / 2 - u * 2 * Math.PI / items.size
    }
    fun itemX(i: Int) = centerX + style.radius * cos(angleOf(i)).toFloat()
    fun itemY(i: Int) = centerY + style.radius * sin(angleOf(i)).toFloat()
    private val outerRadius get() = style.radius + style.iconSize

    /** Cursor direction in slot units: 0 straight up, increasing clockwise, in [0, items.size). */
    private fun slotUnits(dx: Float, dy: Float): Double {
        val a = ((Math.PI / 2 - atan2(dy.toDouble(), dx.toDouble())) % (2 * Math.PI) + 2 * Math.PI) % (2 * Math.PI)
        return a / (2 * Math.PI / items.size)
    }

    /**
     * Slot under the cursor. In the editor that is the nearest slot, empty or not; in use it is the nearest
     * occupied slot by angle, so swiping toward a gap picks the closest item on either side.
     */
    private fun pick(dx: Float, dy: Float): Int {
        if (items.isEmpty()) return -1
        val d = sqrt(dx * dx + dy * dy)
        val flicking = !isEditing && (System.nanoTime() - openedAt) / 1e9f < style.flickTime
        if (d < style.deadZone || (!flicking && d > outerRadius)) return -1
        val u = slotUnits(dx, dy)
        val n = items.size
        if (isEditing) return (u + 0.5).toInt() % n
        var best = -1
        var bestDist = Double.MAX_VALUE
        for (i in items.indices) {
            if (items[i] == null) continue
            val diff = Math.abs(u - i) % n
            val dist = min(diff, n - diff)
            if (dist < bestDist) { bestDist = dist; best = i }
        }
        return best
    }

    /** For each occupied slot, the span of directions (slot units) that [pick] maps to it. */
    private fun slices(): List<Triple<Int, Double, Double>> {
        val occ = items.indices.filter { items[it] != null }
        val n = items.size.toDouble()
        if (occ.size == 1) return listOf(Triple(occ[0], occ[0] - n / 2, occ[0] + n / 2))
        return occ.mapIndexed { k, i ->
            val prev = occ[(k - 1 + occ.size) % occ.size].let { if (it >= i) it - n else it.toDouble() }
            val next = occ[(k + 1) % occ.size].let { if (it <= i) it + n else it.toDouble() }
            Triple(i, (prev + i) / 2, (i + next) / 2)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tooltip (StarUI layer beside the ring)

    private fun showTooltip(item: RadialItem) {
        try {
            val w = item.tooltipWidth
            val screenW = Global.getSettings().screenWidth
            val screenH = Global.getSettings().screenHeight
            val gap = style.radius + style.iconSize + 12f
            val left = if (centerX + gap + w + 20f <= screenW) centerX + gap else (centerX - gap - w - 20f).coerceAtLeast(0f)
            val fromTop = (screenH - centerY - style.radius).coerceAtLeast(0f)
            tooltipLayer = showLayer(modal = false, dim = 0f, pause = false, closeOnEscape = false) {
                // A layer's root is a Box: absolute positions need a CustomPanel inside it.
                CustomPanel(Size.fillMaxSize()) {
                    guarded("tooltip") {
                        Column(modifier = Modifier.anchor(Anchor.inside.topLeft.ofParent(left, fromTop))
                            .background(VanillaColors.panel.withAlpha(240)).border().padding(10f)) {
                            TooltipMakerPanel(Size.mixed(Axis.Exact(w), Axis.WrapContent)) {
                                if (!item.createTooltip(this)) addPara(item.label, 0f)
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            log.error("RadialMenu: could not show the tooltip for '${item.label}'; tooltips are off until restart", t)
            style.tooltipDelay = -1f
        }
    }

    private fun closeTooltip() {
        tooltipLayer?.let { tooltipLayer = null; try { it.close() } catch (_: Throwable) {} }
    }

    // ---------------------------------------------------------------------------------------------
    // Editor (modal StarUI layer)

    /** Opens the editor at ([x], [y]), moved so the ring and the picker fit on screen. No-op without a [layout]. */
    fun openEditor(x: Float, y: Float) {
        val l = layout ?: return
        closeTooltip()
        open(x, y)
        isEditing = true
        editSlot.value = -1; dragFrom = -1; dragItem = null; pressItem = null
        val candidates = l.candidates()
        val cell = style.iconSize + 12f
        val columns = min(10, candidates.size).coerceAtLeast(4)
        val rows = (candidates.size + columns - 1) / columns
        val pickerW = columns * (cell + 6f) + 20f
        val pickerH = rows * (cell + 6f) + 110f
        val screenW = Global.getSettings().screenWidth
        val screenH = Global.getSettings().screenHeight
        val ring = outerRadius
        centerX = centerX.coerceIn(ring + 10f, (screenW - ring - 10f).coerceAtLeast(ring + 10f))
        centerY = centerY.coerceIn(ring + pickerH + 30f, (screenH - ring - 10f).coerceAtLeast(ring + pickerH + 30f))
        val pickerLeft = (centerX - pickerW / 2f).coerceIn(0f, (screenW - pickerW).coerceAtLeast(0f))
        val pickerFromTop = screenH - (centerY - ring - 16f)

        try {
            var failed = false
            editLayer = showLayer(modal = true, closeOnEscape = true, onClose = { if (isEditing) { editLayer = null; close() } }) { layer ->
              CustomPanel(Size.fillMaxSize()) {
               guarded("editor", onFail = { failed = true }) {
                CustomPanel(Size.exact(2 * ring, 2 * ring),
                    modifier = Modifier.anchor(Anchor.inside.bottomLeft.ofParent(centerX - ring, centerY - ring))
                        .onRender { a -> drawRing(a) }
                        .onHover { e -> ringEvent(e) })

                Column(modifier = Modifier.anchor(Anchor.inside.topLeft.ofParent(pickerLeft, pickerFromTop))
                    .background(VanillaColors.panel.withAlpha(240)).border().padding(10f), spacing = 6f) {
                    val slot = editSlot.value
                    Text(editTitle, color = VanillaColors.base)
                    Text(if (slot < 0) "Drag an ability onto a slot, or click a slot then an ability. Drag slots to swap; right-click clears."
                         else "Slot ${slot + 1}: pick what goes there.", color = VanillaColors.gray)
                    for (row in candidates.chunked(columns)) {
                        Row(spacing = 6f) {
                            for (item in row) {
                                Box(Size.exact(cell, cell), modifier = Modifier
                                    .background(VanillaColors.dark.withAlpha(if (slot >= 0) 200 else 90))
                                    .border()
                                    .tooltip(item.tooltipWidth) { if (!item.createTooltip(this)) addPara(item.label, 0f) }
                                    .onHover { e ->
                                        if (!e.isConsumed && e.isMouseDownEvent && e.eventValue == 0) {
                                            pressItem = item; pressX = e.x.toFloat(); pressY = e.y.toFloat()
                                        }
                                    }) {
                                    item.icon?.let { Image(it, size = Size.exact(style.iconSize, style.iconSize), modifier = Modifier.align(Alignment.Center)) }
                                }
                            }
                        }
                    }
                    Row(spacing = 8f) {
                        Button("Clear slot") { assign(null) }
                        Button("Done") { layer.close() }
                    }
                }
               }
              }
            }
            if (failed) close()
        } catch (t: Throwable) {
            log.error("RadialMenu: could not open the editor", t)
            close()
        }
    }

    /** Runs layer content; a failure is logged and handed to [onFail] instead of leaving a half-built layer. */
    private inline fun guarded(what: String, onFail: () -> Unit = {}, block: () -> Unit) {
        try { block() } catch (t: Throwable) {
            log.error("RadialMenu: could not build the $what", t)
            if (what == "tooltip") style.tooltipDelay = -1f
            onFail()
        }
    }

    private fun assign(id: String?) {
        val slot = editSlot.value
        if (slot < 0) return
        layout?.set(slot, id)
        items = loadItems()
    }

    /** Mouse events over the ring while editing. */
    private fun ringEvent(e: InputEventAPI) {
        try { ringEventUnsafe(e) } catch (t: Throwable) { log.error("RadialMenu: editor input failed", t) }
    }

    private fun ringEventUnsafe(e: InputEventAPI) {
        if (e.isConsumed) return
        val l = layout ?: return
        val x = e.x.toFloat(); val y = e.y.toFloat()
        update(x, y)
        if (e.isMouseMoveEvent || e.isMouseScrollEvent) return
        val inCentre = sqrt((x - centerX) * (x - centerX) + (y - centerY) * (y - centerY)) < style.deadZone
        when {
            e.isMouseDownEvent && e.eventValue == 0 -> {
                if (inCentre) { e.consume(); close(); return }
                if (selected >= 0) dragFrom = selected
            }
            e.isMouseUpEvent && e.eventValue == 0 && dragItem != null -> {
                if (selected >= 0) { l.set(selected, dragItem!!.id); items = loadItems(); editSlot.value = selected }
                dragItem = null
            }
            e.isMouseUpEvent && e.eventValue == 0 && dragFrom >= 0 -> {
                if (selected >= 0 && selected != dragFrom) { l.swap(dragFrom, selected); items = loadItems() }
                if (selected >= 0) editSlot.value = selected
                dragFrom = -1
            }
            e.isMouseDownEvent && e.eventValue == 1 && selected >= 0 -> { l.set(selected, null); items = loadItems() }
            else -> return
        }
        e.consume()
    }

    // ---------------------------------------------------------------------------------------------
    // Drawing: vanilla's holo look, from the game's own textures and colours. The holo (dialogs, the title menu)
    // is a dark background of black scanlines, a teal scanline tint, a layer of flickering static in the game's
    // noiseColor, and a ui_border1 frame with a bright outer and a cyan inner line. Here the same layers are
    // drawn on the ring's own shape: the textures are mapped in screen space, so the lines stay pixel-aligned
    // and continuous across slices, as they are across a vanilla panel.

    /** Draws the menu if open (the editor draws itself in its layer). Safe to call every frame. */
    fun render(alphaMult: Float = 1f) {
        if (!isOpen || isEditing) return
        drawRing(alphaMult)
    }

    /**
     * Drag-and-drop from the editor's picker, polled once a frame from a hook drawn above all UI (StarUI
     * routes the release to the picker box the press began on, so the ring never hears it). Tracks the slot
     * under the cursor, drops on release, and draws the dragged icon at the cursor on top of everything.
     */
    fun renderOverlay(alphaMult: Float = 1f) {
        if (!isEditing) { dragItem = null; pressItem = null; return }
        val mx = Global.getSettings().mouseX.toFloat(); val my = Global.getSettings().mouseY.toFloat()
        // Mouse state is plain input, not a GL query.
        val down = org.lwjgl.input.Mouse.isButtonDown(0)
        // StarUI's onClick fires on the press, too early to tell a click from a drag, so both are decided
        // here: released before moving DRAG_THRESHOLD is a click (fills the selected slot), otherwise a drag.
        pressItem?.let {
            if (!down) { pressItem = null; assign(it.id) }
            else if ((mx - pressX) * (mx - pressX) + (my - pressY) * (my - pressY) > DRAG_THRESHOLD * DRAG_THRESHOLD) {
                dragItem = it; pressItem = null
                editSlot.value = -1  // a drag picks its own slot
            }
        }
        val item = dragItem ?: return
        try {
            val dx = mx - centerX; val dy = my - centerY
            val d = sqrt(dx * dx + dy * dy)
            val slot = if (d <= outerRadius) pick(dx, dy) else -1
            selected = slot
            if (!down) {
                dragItem = null
                if (slot >= 0) {
                    layout?.set(slot, item.id); items = loadItems()
                    Global.getSoundPlayer().playUISound("ui_button_pressed", 1f, 1f)
                }
                return
            }
            icon(item, mx, my, style.iconSize * 0.9f, alphaMult * 0.85f)
        } catch (t: Throwable) {
            dragItem = null
            log.error("RadialMenu: drag failed", t)
        }
    }

    private fun drawRing(alpha: Float) {
        try {
            draw(alpha)
        } catch (t: Throwable) {
            close()
            log.error("RadialMenu: failed to draw", t)
        }
    }

    private var openedAt = 0L
    private val random = java.util.Random()

    private fun sprite(name: String) = try { Global.getSettings().getSprite("ui", name) } catch (t: Throwable) { null }
    private val scanlines by lazy { sprite("scanline11") }
    private val noise by lazy { sprite("noise") }
    private val noiseColor: Color by lazy {
        try { Global.getSettings().getColor("noiseColor") } catch (t: Throwable) { null } ?: Color(40, 152, 176)
    }

    private fun draw(alphaIn: Float) {
        val s = style
        // Opening: the ring grows out of its centre (vanilla's holos fold open) with a burst of static.
        val t = ((System.nanoTime() - openedAt) / 1e9f)
        val grow = (t / 0.15f).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
        val alpha = alphaIn * grow
        val r1 = s.deadZone + (outerRadius - s.deadZone) * (0.55f + 0.45f * grow)
        val r0 = s.deadZone + 2f
        val staticLevel = 0.06f + 0.5f * (1f - (t / 0.6f).coerceIn(0f, 1f))
        val slotR = s.iconSize * 0.62f

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS)
        GL11.glEnable(GL11.GL_BLEND)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
        GL11.glDisable(GL11.GL_TEXTURE_2D)
        GL11.glEnable(GL11.GL_LINE_SMOOTH)
        GL11.glHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_NICEST)

        // 1. The dark holo background, centre disc included.
        disc(0f, r1, s.cBackdrop, alpha)
        holoLayers(0f, r1, alpha, staticLevel)

        // 2. Slices (in use) or slot sockets (editor).
        val picked = editSlot.value
        if (isEditing) {
            for (i in items.indices) {
                val c = when {
                    i == picked -> s.cSlotEditing
                    i == selected -> s.cSlotSelected
                    items[i] == null -> s.cSlotEmpty
                    else -> s.cSlot
                }
                socket(itemX(i), itemY(i), slotR + 6f, c, alpha)
            }
        } else {
            val sl = slices()
            for ((i, from, to) in sl) if (i == selected) {
                band(r0, r1, from, to, s.cSlotSelected, alpha)
                // the lit edge of the pointed slice, as vanilla's buttons light their border on hover
                additive { band(r1 - 3f, r1, from, to, VanillaColors.bright.withAlpha(120), alpha) }
            }
            for ((_, from, _) in sl) if (sl.size > 1) radialLine(r0 + 2f, r1 - 2f, from, VanillaColors.dark, alpha)
            for ((i, from, to) in sl) if (i == selected) {
                radialLine(r0 + 2f, r1 - 2f, from, VanillaColors.bright.withAlpha(160), alpha)
                radialLine(r0 + 2f, r1 - 2f, to, VanillaColors.bright.withAlpha(160), alpha)
            }
        }

        // 3. The frame: ui_border1's bright outer line with a cyan line just inside, on both rims.
        rule(r1, alpha)
        rule(r0, alpha, inward = false)

        // 4. Icons and their meters.
        GL11.glEnable(GL11.GL_TEXTURE_2D)
        items.forEachIndexed { i, item -> if (item != null) icon(item, itemX(i), itemY(i), s.iconSize * (if (i == selected && !isEditing) 1.08f else 1f), alpha) }
        GL11.glDisable(GL11.GL_TEXTURE_2D)
        if (!isEditing) items.forEachIndexed { i, item -> if (item != null) meter(item, itemX(i), itemY(i), slotR + 3f, alpha) }

        // 5. Text, with vanilla's drop shadow so it reads over the map.
        GL11.glEnable(GL11.GL_TEXTURE_2D)
        val lf = font(s.labelFont)
        val tf = font(s.titleFont) ?: lf
        if (lf != null && tf != null) {
            items.forEachIndexed { i, item ->
                if (item != null) text(lf, item.label, if (i == selected) s.cLabelSelected else s.cLabel, s.labelSize, alpha, itemX(i), itemY(i) - slotR - 4f)
            }
            val sel = items.getOrNull(selected)
            val dragged = dragItem
            when {
                dragged != null -> {
                    text(tf, dragged.label, s.cLabelSelected, s.titleSize, alpha, centerX, centerY + s.titleSize + 2f, centreBox = true)
                    text(lf, if (selected >= 0) (if (sel != null) "Replaces ${sel.label}" else "Drop into slot ${selected + 1}") else "Drop on a slot",
                        s.cHint, s.labelSize, alpha, centerX, centerY - 2f, centreBox = true)
                }
                sel != null -> {
                    text(tf, sel.label, s.cLabelSelected, s.titleSize, alpha, centerX, centerY + s.titleSize + 2f, centreBox = true)
                    if (!isEditing) sel.status?.let { (st, c) -> text(lf, st, c, s.labelSize, alpha, centerX, centerY - 2f, centreBox = true) }
                }
                isEditing -> text(lf, if (selected >= 0) "(empty)" else "Done", s.cHint, s.labelSize, alpha, centerX, centerY + s.labelSize / 2f)
                else -> text(lf, if (items.none { it != null }) s.emptyText else s.cancelText, s.cHint, s.labelSize, alpha, centerX, centerY + s.labelSize / 2f)
            }
        }
        GL11.glPopAttrib()
    }

    private val savedTexParams = HashMap<Int, IntArray>()
    /** Off after a failure in the textured layers: the ring then draws without them instead of closing. */
    private var texturedLayers = true

    /** Scanlines, teal tint and static over the area between radii [r0] and [r1]. */
    private fun holoLayers(r0: Float, r1: Float, alpha: Float, staticLevel: Float) {
        if (!texturedLayers) return
        try {
            holoLayersUnsafe(r0, r1, alpha, staticLevel)
        } catch (t: Throwable) {
            texturedLayers = false
            log.error("RadialMenu: scanline/static layers failed; drawing the ring without them", t)
            try { GL11.glEnd() } catch (_: Throwable) {}
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
            GL11.glDisable(GL11.GL_TEXTURE_2D)
        }
    }

    private fun holoLayersUnsafe(r0: Float, r1: Float, alpha: Float, staticLevel: Float) {
        val lines = scanlines
        if (lines != null) {
            // black scanlines darken every other row; the tint lights the rows between them
            textured(lines, r0, r1, Color(0, 0, 0, 150), alpha, 0f, 0f)
            additive { textured(lines, r0, r1, VanillaColors.dark.withAlpha(70), alpha, 0f, 1f) }
        }
        val n = noise
        if (n != null) additive {
            textured(n, r0, r1, noiseColor.withAlpha((255 * staticLevel).toInt().coerceIn(0, 255)), alpha,
                random.nextInt(256).toFloat(), random.nextInt(256).toFloat())
        }
    }

    private inline fun additive(block: () -> Unit) {
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE)
        try { block() } finally { GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA) }
    }

    /** The full ring between [r0] and [r1] with [tex] tiled in screen space (one texel per UI pixel). */
    private fun textured(tex: com.fs.starfarer.api.graphics.SpriteAPI, r0: Float, r1: Float, c: Color, a: Float, ox: Float, oy: Float) {
        // Tiling needs the whole texture to be the sprite (power-of-two sizes: scanline11 is 32x2, noise 256x256).
        if (tex.textureWidth < 0.999f || tex.textureHeight < 0.999f) return
        GL11.glEnable(GL11.GL_TEXTURE_2D)
        tex.bindTexture()
        // These are the texture's own parameters, shared with vanilla's use of it: put back after drawing. Read once
        // per texture: a glGet blocks, and renderers that run GL on their own thread (Fast Rendering) refuse
        // repeated blocking calls.
        val params = TEX_PARAMS
        val saved = savedTexParams.getOrPut(tex.textureId) { IntArray(params.size) { GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, params[it]) } }
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST)
        glColor(c, a)
        val tw = tex.width; val th = tex.height
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP)
        for (k in 0..SEGMENTS) {
            val ang = k * 2 * Math.PI / SEGMENTS
            val cx = cos(ang).toFloat(); val sy = sin(ang).toFloat()
            for (r in floatArrayOf(r0, r1)) {
                val x = centerX + r * cx; val y = centerY + r * sy
                GL11.glTexCoord2f((x + ox) / tw, (y + oy) / th)
                GL11.glVertex2f(x, y)
            }
        }
        GL11.glEnd()
        for (i in params.indices) GL11.glTexParameteri(GL11.GL_TEXTURE_2D, params[i], saved[i])
        GL11.glDisable(GL11.GL_TEXTURE_2D)
    }

    private fun disc(r0: Float, r1: Float, c: Color, a: Float) = band(r0, r1, 0.0, items.size.coerceAtLeast(1).toDouble(), c, a)

    /** Ring sector between radii [r0] and [r1], over slot units [u0]..[u1] (0 straight up, clockwise). */
    private fun band(r0: Float, r1: Float, u0: Double, u1: Double, c: Color, a: Float) {
        glColor(c, a)
        val n = items.size.coerceAtLeast(1)
        val step = 2 * Math.PI / n
        val segs = ((u1 - u0) * SEGMENTS / n).toInt().coerceAtLeast(2)
        GL11.glBegin(GL11.GL_TRIANGLE_STRIP)
        for (k in 0..segs) {
            val ang = Math.PI / 2 - (u0 + (u1 - u0) * k / segs) * step
            val cx = cos(ang).toFloat(); val sy = sin(ang).toFloat()
            GL11.glVertex2f(centerX + r0 * cx, centerY + r0 * sy)
            GL11.glVertex2f(centerX + r1 * cx, centerY + r1 * sy)
        }
        GL11.glEnd()
    }

    /** ui_border1-style double rule on a rim: a bright line, and a cyan one 2 px inside it (or outside, for the inner rim). */
    private fun rule(r: Float, a: Float, inward: Boolean = true) {
        arc(centerX, centerY, r, 0f, 1f, VanillaColors.base.withAlpha(220), a, 1f)
        arc(centerX, centerY, if (inward) r - 2f else r + 2f, 0f, 1f, noiseColor.withAlpha(150), a, 1f)
    }

    private fun radialLine(r0: Float, r1: Float, u: Double, c: Color, a: Float) {
        glColor(c, a)
        val ang = Math.PI / 2 - u * 2 * Math.PI / items.size
        GL11.glLineWidth(1f)
        GL11.glBegin(GL11.GL_LINES)
        GL11.glVertex2f(centerX + r0 * cos(ang).toFloat(), centerY + r0 * sin(ang).toFloat())
        GL11.glVertex2f(centerX + r1 * cos(ang).toFloat(), centerY + r1 * sin(ang).toFloat())
        GL11.glEnd()
    }

    /** An arc of a circle around ([x], [y]), clockwise from twelve o'clock, from [f0] to [f1] of a turn. */
    private fun arc(x: Float, y: Float, r: Float, f0: Float, f1: Float, c: Color, a: Float, width: Float) {
        if (f1 <= f0) return
        glColor(c, a)
        GL11.glLineWidth(width)
        val segs = ((f1 - f0) * SEGMENTS).toInt().coerceAtLeast(2)
        GL11.glBegin(if (f1 - f0 >= 1f) GL11.GL_LINE_LOOP else GL11.GL_LINE_STRIP)
        for (k in 0..segs) {
            val ang = Math.PI / 2 - (f0 + (f1 - f0) * k / segs) * 2 * Math.PI
            GL11.glVertex2f(x + r * cos(ang).toFloat(), y + r * sin(ang).toFloat())
        }
        GL11.glEnd()
        GL11.glLineWidth(1f)
    }

    /** An editor socket: a filled disc with the double rule. */
    private fun socket(x: Float, y: Float, r: Float, c: Color, a: Float) {
        glColor(c, a)
        GL11.glBegin(GL11.GL_TRIANGLE_FAN)
        GL11.glVertex2f(x, y)
        for (k in 0..SEGMENTS) {
            val ang = k * 2 * Math.PI / SEGMENTS
            GL11.glVertex2f(x + r * cos(ang).toFloat(), y + r * sin(ang).toFloat())
        }
        GL11.glEnd()
        arc(x, y, r, 0f, 1f, VanillaColors.base.withAlpha(200), a, 1f)
        arc(x, y, r - 2f, 0f, 1f, noiseColor.withAlpha(120), a, 1f)
    }

    /** Recharge, progress or active state as a thin arc around the icon, in the item's own colour. */
    private fun meter(item: RadialItem, x: Float, y: Float, r: Float, a: Float) {
        val (fraction, color) = item.meter ?: return
        arc(x, y, r, 0f, 1f, Color(0, 0, 0, 160), a, 3f)
        additive { arc(x, y, r, 0f, fraction.coerceIn(0f, 1f), color, a, 2f) }
    }

    private fun icon(item: RadialItem, x: Float, y: Float, size: Float, alpha: Float) {
        val path = item.icon ?: return
        val sprite = try { Global.getSettings().getSprite(path) } catch (t: Throwable) { null } ?: return
        sprite.setSize(size, size)
        sprite.color = Color.WHITE
        sprite.alphaMult = alpha * if (item.enabled) 1f else 0.35f
        sprite.renderAtCenter(x, y)
    }

    private fun font(path: String): LazyFont? = fonts.getOrPut(path) {
        try { LazyFont.loadFont(path) } catch (t: Throwable) {
            log.warn("RadialMenu: font $path failed to load", t); null
        }
    }

    /** Text centred on [x] with its top at [top], with a drop shadow; [centreBox] keeps it inside the centre disc. */
    private fun text(f: LazyFont, str: String, c: Color, size: Float, alpha: Float, x: Float, top: Float, centreBox: Boolean = false) {
        if (str.isEmpty()) return
        val d = f.createText(str, fade(Color.BLACK, alpha * 0.8f), size)
        if (centreBox) d.maxWidth = (style.radius * 1.6f)
        val left = x - d.width / 2f
        d.draw(left + 1f, top - 1f)
        val front = f.createText(str, fade(c, alpha), size)
        if (centreBox) front.maxWidth = (style.radius * 1.6f)
        front.draw(left, top)
    }

    private fun fade(c: Color, a: Float) = Color(c.red, c.green, c.blue, (c.alpha * a).toInt().coerceIn(0, 255))

    private fun glColor(c: Color, a: Float) =
        GL11.glColor4ub(c.red.toByte(), c.green.toByte(), c.blue.toByte(), (c.alpha * a).toInt().coerceIn(0, 255).toByte())

    private companion object {
        /** Pixels the mouse must move with the button held before a press on a picker item becomes a drag. */
        const val DRAG_THRESHOLD = 6f
        const val SEGMENTS = 96
        val TEX_PARAMS = intArrayOf(GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_TEXTURE_MAG_FILTER)
        val log = Global.getLogger(RadialMenu::class.java)
    }
}
