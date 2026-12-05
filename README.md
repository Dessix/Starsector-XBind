# XBind

Rebinds the keys of the campaign bottom-bar tabs (Character, Fleet, Refit, Cargo, Map, Intel, Command).
The game binds these to hidden controls (`CORE_CHARACTER`, `CORE_FLEET`, ...) that its controls screen does not list.

Needs LazyLib, LunaLib, PatchLib and StarUILib. Built for Starsector 0.98.5a-RC9. Safe to add to and remove from a save.
PatchLib needs the Fast Rendering mod on Java 25 or newer.

## Use

Enable the mod, load a campaign, open LunaLib's mod settings (F2 by default), pick "XBind", set the keys, save.
The keys apply at once. The defaults are the game's own keys, so nothing changes until a key is edited.

| Tab | Default | Setting |
|---|---|---|
| Character | C | `xbind_tabCharacter` |
| Fleet | F | `xbind_tabFleet` |
| Refit | R | `xbind_tabRefit` |
| Cargo | I | `xbind_tabCargo` |
| Map | Tab | `xbind_tabMap` |
| Intel | E | `xbind_tabIntel` |
| Command | D | `xbind_tabCommand` |

A tab key fires whatever modifiers are held, as the original keys do. A key that the game or another mod also uses
on the campaign map (for example S, or the ability keys) will do both things, so pick free keys.

## PatchLib debug panel key

PatchLib opens its debug panel on a hardcoded Ctrl+P, and consumes that key before the game sees it. Set
"Panel key override" in XBind's LunaLib settings to move it. Ctrl and Shift are required by default, and
modifiers must match exactly, so for example Ctrl+Shift+P leaves Ctrl+P to the game. Leave the key unset
to keep Ctrl+P.

`PanelKeyPatch` hooks the same method PatchLib's own `DebugPanelHotkeyPatch` hooks, every game state's
`processInput`, so the panel opens on every screen where PatchLib's own key works. While an override is
set, XBind switches PatchLib's patch off through `PatchLib.disablePatch` and turns its own on, so exactly
one of the two keys is live. It compiles against PatchLib's internal `DebugPanel` and
`DebugPanelHotkeyPatch` classes. If a PatchLib update renames them, XBind logs an error and Ctrl+P stays.

## Radial ability menu

Hold mouse button 5 (a side button), or a key of your choice, on the campaign map: abilities appear in a ring
around the cursor, with icon, name and a recharge wedge; greyed icons cannot be used now. Move toward one and
release to use it, exactly as clicking its bar button. A quick flick (release within `xbind_radialFlickTime`,
0.25 s) picks the ability nearest that direction from where you pressed, however far the cursor travelled, even
before the ring has drawn. Held longer, release over an ability's slice to use it; release in the centre circle or
past the ring's outer edge to cancel, so waiting out a wrong flick lets you take it back. Right-click while the
ring is open to edit its layout. The centre shows the pointed ability's name and state (Ready, Active, Recharging, Unavailable, Not in fleet).
Resting on an ability for half a second (`xbind_radialTooltipDelay`) shows the ability's own tooltip beside the
ring. Colours follow the game's UI theme (your faction's UI colours), as vanilla panels do.

The ring is drawn in vanilla's holo style (the look of its dialogs and title menu, as StarUI's `Holo` wraps it),
from the game's own textures and settings: a dark background of `scanline11` scanlines with a teal tint, a layer of
`noise` static in the game's `noiseColor` that bursts as the ring opens and settles to a flicker, and the double
rule of the `ui_border1` frame on both rims. The textures are mapped in screen space onto the ring's shape, so the
lines run continuously across slices. Recharge, progress and active state show as a thin arc around each icon in
the ability's own colours, as the ability bar uses them.

### Own layout (default)

The ring has fixed slots, so each ability is always in the same direction: slot 1 is straight up and the rest
follow clockwise at even spacing (with 8 slots: up, up-right, right, down-right, down, down-left, left, up-left).
Empty slots keep their place. Swiping toward an empty slot picks the nearest filled slot by angle, and the
ring is drawn as pie slices that show exactly which directions pick each ability. The first time, the layout is copied from the current ability bar.

To edit, press the trigger with **Shift** held, or **right-click while the ring is open**. The game pauses and the ring stays open, with a picker of every
ability your fleet has below it (vanilla-styled StarUI panel; hover an ability for its own tooltip):

- drag an ability from the picker onto a slot to put it there;
- click a slot in the ring, then an ability in the picker, to put it there ("Clear slot" empties it);
- drag a slot onto another to swap them;
- right-click a slot to clear it;
- Esc, "Done", or a click in the centre circle: done.

Each change is saved at once to XBind's own file, `saves/common/xbind_radial_layout.txt.data`, through the
game's public common-data API, so the layout is the same in every save. An ability in the layout that the
current fleet lacks shows greyed out as "Not in fleet". The file is one line you can also edit by hand: ability
ids, comma-separated, clockwise from straight up, an empty entry for an empty slot (e.g.
`transponder,,go_dark,,,,sustained_burn`). Delete it to start again from the current ability bar.

### Settings

XBind in LunaLib: `xbind_radialEnabled`; `xbind_radialButton` (1 left, 2 right, 3 middle, 4/5 side buttons, 0
none; default 5); `xbind_radialKey` (unset by default); `xbind_radialSource` (Own layout, or Current ability bar
to mirror whichever bar is selected, honouring hyperspace slots); `xbind_radialSlotCount` (default 8);
`xbind_radialRadius`; `xbind_radialFlickTime` (seconds); `xbind_radialTooltipDelay` (seconds, -1 for none). Mouse button and key both work when both are set. The menu does not
open while a dialog, menu or core tab is open.

### The component

`src/xbind/ui/RadialMenu.kt` holds the menu itself, with no campaign code in it, so it can be reused anywhere:

- `RadialItem`: label, icon, enabled, recharge shade, status line, `onSelect()`; read live every frame.
  `RadialItem.of(label, icon) { ... }` for simple ones.
- `RadialTrigger(mouseButton, key)`: a mouse button, a key, or both.
- `RadialLayout`: fixed slots of item ids with `set` / `swap` / `resize`, `parse` / `format` for a
  comma-separated string, and an `onChange` callback where the owner stores it. With a layout set, the menu
  keeps slot positions and offers edit mode (`openEditor`, or the trigger with `editModifier`, Shift by default).
- `RadialStyle`: radius, sizes, fonts, tooltip delay and texts; colours left null follow vanilla's theme
  (StarUI's `VanillaColors`).
- Items can fill a vanilla tooltip (`createTooltip`); it shows in a non-modal StarUI layer after the delay, and
  on the editor's picker entries.
- `RadialMenu`: `handleInput(events, trigger)` for hold-to-open from any `processInput` hook, or drive it by
  hand with `open` / `update` / `release` / `close`; `render()` draws the ring with plain GL (pie slices don't fit StarUI's rectangular components); the editor
  is a modal StarUI layer.
  `canOpen` and `itemSource` plug in the context.

`src/xbind/AbilityRadial.kt` is the campaign use: `AbilityRadialItem` adapts an ability, and
`CampaignAbilityRadial` drives a `RadialMenu` from the public `CampaignInputListener` and
`CampaignUIRenderingListener`, registered as a transient listener on each game load: no patch, nothing in the save.
A combat use would do the same from an `EveryFrameCombatPlugin`'s `processInputPreCoreControls` and `renderInUICoords`.

## How it works

One PatchLib patch, `src/xbind/TabKeyPatch.kt`, on the game's control table: the class that answers "is this
input event the key of that control". The bottom-bar buttons, tab switching inside the open screens and the tab
shortcuts on dialog options (trade, refit and so on when docked) all ask it, so all of them follow the configured
key, the original key stops matching, and text fields and dialogs keep the keyboard exactly as before. There is no
per-frame code.

- `@Before` on the key check `static boolean (event, mode, control)`: for a tab control whose key was changed, the
  answer is "a keyboard event of the type the mode asks for, with the configured key".
- `@After` on the key name `static String (control)`: returns the configured key's name, which the game uses for
  the highlighted letter or `[KEY]` hint when it builds a label.

With every key on its default the patch is switched off in PatchLib (`PatchLib.disablePatch`), and a tab left on its
default is always passed through to the original code.

### What the matching depends on

The class is `com.fs.starfarer.title.new.super` in 0.98.5a-RC9 and all of its member names are obfuscated, so nothing
is matched by those names:

- class: in or below the package `com.fs.starfarer.title`, declaring a static `boolean` method with three parameters
  and a static no-argument method returning `java.util.Map`. In this version exactly one class fits.
- methods: by static-ness, return type and parameter count only.
- at run time the handlers recognise the tab controls and the event modes by enum constant name (`CORE_FLEET`,
  `BUTTON_DOWN`, ...). The game keeps those readable (it stores control names in its settings).

What would break it is a game update that moves the class out of `com.fs.starfarer.title`, changes those method
shapes or renames the enum constants. The keys then simply stay the game's own; nothing else is affected.

## Checking it

- `starsector.log`: PatchLib logs `Discovered patch beforeKeyCheck in xbind.TabKeyPatch` and
  `Installed a hook patch site at com.fs.starfarer.title...`; the mod logs `XBind: tab key codes ...`.
- PatchLib's debug panel (Ctrl+P) lists the patch and can switch it off.
- `test/run.ps1` runs the real PatchLib agent against the real game jars outside the game and compares the key check
  for every control, mode, event type and key code with the unpatched game.

## Known limits

- Labels are built when a bar is created. After changing a key, the campaign bar shows the new letter or `[KEY]` hint
  from the next save load; the key itself works at once.
- The game rewrites the Character label every frame, so a key that is not a letter of "Character" shows no hint there.
  A `[KEY]` suffix can run past the button edge for long key names.

## Build

```powershell
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.4.8-hotspot'
.\build.ps1
.\test\run.ps1
```

`build.ps1` compiles to `out/` and copies to `jars/` only when the game is not running.
