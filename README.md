# SwayTree

Trees that sway in the wind, for Minecraft 1.20.1 on Fabric.

**Version 1.1.0** · Client-only · Works with Sodium and Iris

SwayTree takes trees you build or download as schematics and makes them bend and sway when you're near them.
Trunks bend in a smooth arc, branches swing on their own while staying attached, and leaves flutter. Gusts
travel across the land, so a forest moves like a field of grass, with no two trees in step.

It's designed for hand-built and WorldPainter worlds, including large Conquest Reforged trees.

## Features

- **Natural wind:** uneven gusts that roll across the landscape, a direction that wanders, calm spells and
  stronger spells. Each tree is slightly stiffer or looser than its neighbours.
- **Trees that hold together:** the trunk stays planted on the ground and bends in one arc, and branches stay
  joined to the trunk. Diagonal and irregular trunks work too.
- **Per-tree settings:** presets for short and wide, balanced, tall and skinny, and willow trees, with sliders
  to adjust each tree type.
- **An in-game editor** with a live preview, for setting up new trees and tuning existing ones.
- **WorldPainter support:** paint whole forests with a custom object layer.
- **Built for forests:** tree meshes are kept on the graphics card, trees further away and in shadows are drawn
  in less detail, nearby and on-screen trees come first, and trees are released automatically when the frame
  rate drops.
- **Shader support:** works with Iris, including shadows, and with Sodium.
- **Slows with the game:** the wind follows game time, so it pauses and slows along with the game. This keeps
  it in sync with recording and replay mods.

## Requirements

- Minecraft 1.20.1
- Fabric Loader 0.14.21 or newer
- [Fabric API](https://modrinth.com/mod/fabric-api)
- Optional: Sodium 0.5 and Iris

SwayTree only needs installing on your own game, not on the server.

## Installing

1. Download the jar from the releases page, or build it yourself as described below.
2. Put it in your `mods` folder, with Fabric API.
3. Start the game and join a world. SwayTree creates its config folder and two test trees the first time.

## Supported files

SwayTree can set up trees from:

- **Sponge schematics (`.schem`)**, as saved by WorldEdit 7 and most modern tools
- **Older schematics (`.schematic`)**, as saved by MCEdit, Schematica and older WorldEdit. Their block numbers
  are converted to modern blocks using Minecraft's own conversion table. Blocks from mods are read from the
  file's own list of names where it has one.
- **Axiom blueprints (`.bp`)**. Axiom's empty space is left empty. Blocks added to Minecraft after 1.20.1 are
  skipped.

Whichever you start from, the tree is saved as a `.schem` with its sign, ready for WorldPainter.

**Old block names are converted.** Blocks saved by older versions of Minecraft are renamed using the same fixes
Minecraft runs when it loads an old world, for example `spruce_bark` to `spruce_wood` and `grass_path` to
`dirt_path`. Blocks are also checked against the game: old leaf properties such as `decayable` become
`persistent`, and properties a block doesn't have are removed, so tools like Axiom can read the saved tree.
Blocks from mods can't be renamed, and blocks from versions newer than 1.20.1 are skipped.

If no trunk can be found, SwayTree lists the blocks it couldn't find in this game, and writes every block in the
file to the game log.

## Getting started

Every animated tree has a **vanilla sign buried two blocks below the ground**, directly under its trunk, with
two blocks of ordinary ground between the sign and the tree. The sign reads `swaytree` on its first line and the
tree type on its second. Signs with anything else on them are ignored. It tells
SwayTree which tree it is, so it knows the tree's shape and which sway settings to use. A copy of each tree's
schematic also stays in SwayTree's config folder, so it can recognise the tree in the world.

Because the marker is a vanilla sign, worlds open normally without SwayTree, and nothing modded is saved in
them. SwayTree is client-only: it works in singleplayer and on servers that don't have it installed.

### 1. Set up a tree type

1. Press **K** in game, or type `/swaytree`.
2. Choose **New tree**. Pick a tree file from the list, or drag one onto the game window. Files in WorldEdit's
   schematics folder and Axiom's blueprints folder are listed too.
3. SwayTree finds the trunk, picks a type number and suggests a preset. Adjust the sliders while you watch the
   preview.
4. Press **Create**. This saves `<name>_rooted.schem` in `config/swaytree/trees`, with the sign added.

### 2. Place it

**With WorldPainter:**

1. Add a custom object layer and add your `_rooted.schem` files to it.
2. Paint your forest and export the world. For Minecraft 1.20.1, choose **Minecraft 1.19 - 1.20.4** as the
   map format.

The schematic is set up so the tree stands on your terrain, with the sign two blocks under the surface.
Random rotation and mirroring are supported.

**By hand:** paste the `_rooted.schem` file with WorldEdit, or mark an existing tree yourself. Dig down three
blocks under the trunk, place a sign, write `swaytree` on the first line and the type number on the second,
then fill the hole back in.

### 3. Walk up to it

Trees start swaying as you approach. Run `/swaytree status` to check what's loaded and animated.

Changing a tree's sway settings never needs a re-export. You only need to export the world again if you change
a tree's shape or add more trees.

## The menu

| Screen | What it does |
|---|---|
| Tree list | Every tree type. Choose one to change its preset and sway, with a moving preview. Trees of that type nearby update as you drag. |
| New tree | Turns a `.schem`, `.schematic` or Axiom `.bp` file into a tree type. Lists files in SwayTree's trees folder, WorldEdit's schematics folder and Axiom's blueprints folder, and accepts files dragged onto the window. |
| Blocks... | Sets each block in a tree as **wood**, **leaves** or **static**. Static blocks don't move. **Show parts** colours the preview so you can check. |
| Wind, distance | The sway distance, performance limits and wind. |

### Tree settings

| Setting | Effect |
|---|---|
| Preset | The starting values. The other sliders adjust them for this tree only. |
| Trunk sway / speed | How far and how fast the trunk bends |
| Branch sway / speed | How much branches swing and the top of the tree flexes |
| Leaf flutter / speed | How much the leaves move |

### Wind and distance

| Setting | Default | Effect |
|---|---|---|
| Sway distance | 96 blocks | How far away trees sway. They fade to still near the edge. |
| Most trees at once | 300 | The most trees animated at the same time |
| Most vertices | 3,000k | A limit on how much is drawn |
| Full detail within | 16 blocks | Trees this close bend layer by layer, with every leaf face drawn |
| Medium detail within | 48 blocks | Trees this close bend in a few sections. Further out, and in shadows, they use 3 |
| Simple distant trees | On | Leaves out leaf faces deep in hollows of distant canopies, which are hard to see |
| Keep FPS above | 60 | Below this frame rate, the least important trees are released. 0 turns it off. |
| Wind strength / speed / direction | | The overall wind |
| Gusts | 0.6 | How uneven the wind is |
| Variation | 0.6 | How much the direction wanders, and how differently each tree moves |
| Lowest wind | 0.4 | Stops trees going completely still between gusts |

Trees within 14 blocks of you are always animated. Further out, only trees on screen or just off its edge are
animated, nearest first, so trees are usually already moving as you turn towards them.

## Commands

| Command | Effect |
|---|---|
| `/swaytree` | Opens the menu |
| `/swaytree status` | What's loaded and animated, the frame rate, draw calls and time spent drawing trees, and any problems |
| `/swaytree reload` | Reads the config folder again after you edit it by hand |
| `/swaytree debug` | Colours trees in the world: trunk red, each branch its own colour, leaves a paler version |
| `/treeroots [radius]` | Counts the SwayTree signs nearby, by type |

## Config files

All in `config/swaytree`. Most of these can be changed in the menu instead.

- `trees/` holds one `.schem` per tree type. Each must contain a SwayTree sign. Files without one, and any
  `.schematic` or `.bp` files, are listed under **New tree**, ready to set up.
- `settings.json` holds the wind, distance and limits, the presets, and each tree type's preset and overrides.
- `block_parts.json` lists every block found in your trees as `wood`, `leaves` or `static`. SwayTree guesses
  from each block's name and tags, and you can correct it.

A tree type's settings in `settings.json` look like this:

```json
"37": { "preset": "tall_skinny", "overrides": { "trunk_sway": 1.5, "leaf_flutter": 0.4 } }
```

Tree types can be numbered from 0 to 9999. **Never reuse a tree type number.** Trees already placed in your worlds would be mistaken for the new tree.

## Using other people's trees

SwayTree only reads tree files from folders on your own computer: its own trees folder, and WorldEdit's and
Axiom's folders when you choose a file from them. It never uploads or shares them. If a tree's licence doesn't
allow redistribution, such as some Conquest Reforged trees, don't include it in anything you publish.

## How it works

- SwayTree looks for its signs in the chunks near you, and checks that the blocks above match that tree's
  schematic in any of its 8 possible orientations.
- When a tree is animated, its normal blocks are left out of the chunk mesh and an animated copy is drawn in
  their place. Collision, mining and Distant Horizons still see the real blocks.
- Each tree is split into horizontal layers. Each layer leans a little further than the one below and meets it
  exactly, so the trunk bends without lifting off the ground or coming apart.
- Larger branches get their own movement, which grows towards the tip and is zero where they join the trunk.
- A tree eases into the wind over about a second and a half when it starts being animated. When it is let go,
  it settles back to rest before its normal blocks return, so trees don't jump as they swap.
- Meshes are sent to the graphics card once. Each frame, only the position of each layer and branch changes.
- Trees further away are drawn with fewer, larger pieces, and shadows always use the simplest version. The
  bottom of the trunk, which barely moves, is always a single piece. This keeps the number of draw calls low
  in large forests.
- All visible trees are drawn together in each pass, so the shader is only set up once per pass rather than
  once per tree. With a shader pack, setting up the shader is most of the cost of drawing.

## Known limits

- Collision and the block outline don't move with the tree.
- Trees beyond your render distance can't be animated.
- Your shader pack's own leaf waving doesn't apply to animated trees.
- SwayTree lights animated trees itself, so a tree can look very slightly brighter or darker for a moment as it
  starts or stops being animated.
- Branches that run alongside the trunk, and single-block twigs, move with the trunk rather than on their own.
- Leaves on different branches can separate slightly when the wind is strong.
- Other mods that remove client entities, or draw the world without them, can stop trees animating. If that
  happens, SwayTree shows the normal blocks instead.

## Changelog

### 1.1.0
- Trees can be set up from older `.schematic` files and Axiom `.bp` blueprints, as well as `.schem`.
- Old block names in every file type are converted to current ones, and block properties are checked so saved
  trees can be imported into Axiom. Tree files saved by 1.0.0 are fixed automatically.
- Trees exported with the sign one block higher, as by early builds, are still recognised.
- Clearer message when no trunk is found, listing the blocks that couldn't be found.
- All visible trees are drawn in one batch per pass, which makes drawing much cheaper with shader packs.

### 1.0.0
First release.
- Trees marked with a buried vanilla sign, so SwayTree is client-only and worlds contain nothing modded.
- In-game editor with a live preview, presets and per-tree settings.
- Gusty wind that travels across the land, with a lowest-wind setting.
- Trunks bend in one arc from the ground up, and branches swing while staying attached.
- Three levels of detail, simplified shadows and frame rate limits for large forests.
- Trees ease in and out when they start and stop being animated, and are picked up just before they come into
  view.
- Signs keep their text with WorldPainter's "Minecraft 1.19 - 1.20.4" export. Tree files from earlier test
  builds are updated automatically.
- Draw calls and drawing time shown in `/swaytree status`.

## Building from source

1. Clone the repository and open `build.gradle` in IntelliJ IDEA as a project, using JDK 17 or 21.
2. Run the Gradle task `build`, or run `./gradlew build` (`.\gradlew.bat build` on Windows).
3. The mod is `build/libs/swaytree-<version>.jar`. Use the jar without `-sources` in its name.

The `worldpainter-test-trees` folder has two small test trees, an oak (type 12) and a spruce (type 37), for
checking a WorldPainter export.
