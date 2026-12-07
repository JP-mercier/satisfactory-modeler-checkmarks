# Satisfactory Modeler Checkmarks

Adds a checkbox to every machine node in [Satisfactory Modeler](https://store.steampowered.com/app/3187030/) so you can tick off what you have already built in game.

![Ticked nodes with green outlines next to unticked ones](docs/coal-power-2.png)

- Left-click the box in the bottom-right corner of a node to tick or untick it. A ticked node gets a green tick and a green outline, which stays visible when zoomed out.
- Right-click a box to tick or untick every node in the current view.
- Clicks anywhere else on a node go to the Modeler as usual (select, drag, edit).
- Ticks are saved to `checkmarks.txt` in the Modeler folder and restored on the next launch.

The Modeler's own files are not modified apart from one line in its launcher config.

## Install

1. Download `satisfactory-modeler-checkmarks.zip` from the [latest release](../../releases/latest) and extract it anywhere.
2. Close Satisfactory Modeler.
3. Double-click `install.bat`. Windows may warn that the file came from the internet or that the publisher could not be verified; choose Run (or More info, Run anyway).
4. Start Satisfactory Modeler from Steam.

The installer looks for the Modeler in every Steam library. If it is somewhere else, run from PowerShell:

```powershell
.\install.ps1 -Path "D:\Games\Satisfactory Modeler"
```

The path is the folder that contains `satisfactory_modeler.exe`.

No Java install is needed: the Modeler ships its own Java runtime.

## After a Modeler update

A Steam update or "Verify integrity of game files" restores the original launcher config, so the checkboxes disappear. Ticks are kept in `checkmarks.txt`. Run `install.bat` again.

## Uninstall

Double-click `uninstall.bat` (or `.\install.ps1 -Uninstall`). It points the launcher back at the original jar and removes `checkmarks.jar`. `checkmarks.txt` is left in place.

## How it works

The Modeler is a Java Swing app packaged with jpackage. Its launcher reads `app\satisfactory_modeler.cfg`; the installer changes `app.mainjar` to `checkmarks.jar`, whose manifest puts the Modeler's own `modeler.jar` on the class path.

`Launcher` runs the Modeler's normal `main` first (it sets Java2D properties before AWT starts), then installs a transparent glass pane on the main window. The glass pane draws the boxes over the nodes and only claims mouse events inside a box (`contains()` returns false everywhere else), so dragging, wheel zoom and tooltips are unaffected. Boxes are hidden where a menu, popup or another node covers them.

The box fills the height of the node's dark bottom row (found through the node's `BorderLayout` parts), and the green outline is a share of the node size. The Modeler sets `sun.java2d.uiScale=1` and does its own scaling through the canvas zoom, so there are no fixed pixel sizes: everything follows what the Modeler lays out, at any zoom or screen resolution. Nodes without that row fall back to a box sized from the node.

Nodes are found through an AWT container listener. Node panels and model fields are reached by reflection on the Modeler's obfuscated class names (`satisfactory.modeler.gui.a.d`, `satisfactory.modeler.a.g`), checked against the build of 2026-05-13.

### Saved ticks

Save files have no stable node IDs, so each tick is stored as its outpost path plus recipe and position:

```
[ETHAN] > Copper Sheet@900,4900
```

The outpost title is used when it has one, otherwise `Outpost@x,y`.

## Limitations

- Moving a node while the Modeler is open keeps its tick. Renaming or moving an outpost loses the ticks of nodes inside it that were not opened in that session.
- All save files share one `checkmarks.txt`. Two different factories with the same recipe at the same position in the same outpost would share a tick.
- An update that renames the obfuscated classes breaks the overlay or the saving. Errors go to `checkmarks.log` in the Modeler folder; the Modeler itself keeps working.
- Only tested with the Steam version on Windows.

## Building

Needs JDK 21 or newer:

```powershell
.\install.ps1 -Build
```

This compiles `src\`, writes `checkmarks.jar` and installs it.

## License

MIT. See [LICENSE](LICENSE). Satisfactory Modeler itself is not included.
