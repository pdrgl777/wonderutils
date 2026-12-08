<p align="center">
  <img src="assets/logo-352.png" alt="Wonder Utils" width="176" style="image-rendering: pixelated">
</p>

<h1 align="center">Wonder Utils</h1>

<p align="center"><a href="https://pdrgl777.github.io/wonderutils/"><b>Website and download</b></a></p>

<p align="center">
  Quality of life features for Paper 26.3 servers, all in one jar.<br>
  Everything runs on the server, so it works the same for Java and Bedrock (Geyser) players.
</p>

## Features

Every feature can be turned on and off in game with `/wu panel` (OP only) or in `plugins/WonderUtils/config.yml`.

### Click Through
Right-clicking a **wall sign** or an **item frame with an item** on a chest, barrel, shulker, hopper, furnace or ender chest opens the container.
- Sneak to use the sign or frame as usual (edit the sign, rotate the frame).
- Dye, ink sacs and honeycomb still work on signs.
- Respects protection plugins and chests with a block on top.
- `/ct` turns it on or off just for you.
- **Better chest reach:** while aiming at a container (or a sign or frame on one), reach goes up to 6 blocks (configurable, max 10). Every other block keeps the normal reach.

### Drop protection
When you drop a valuable item, the first drop is cancelled and the action bar asks you to **drop it again within 3 s**. Works with Q, Ctrl+Q, dragging out of the inventory and on Bedrock.
- **Bows and crossbows:** only with more than 2 enchantments.
- **Tools** (pickaxe, axe, shovel, hoe, sword, spear): diamond and netherite always; other materials only with more than 3 enchantments.
- **Items renamed** on an anvil: always.
- **Fixed list:** dragon egg and head, elytra, nether star, beacon, conduit, heart of the sea, totem, enchanted golden apple, heavy core, mace, trident, trial keys, end crystal, everything netherite, every shulker box and every smithing template. Supports `*` wildcards.

### Portable blocks
Hold the block and right-click **the air** to use it without placing it. On Java you can also right-click the item **inside your inventory**.
- **Shulker box**, **ender chest**, **crafting table**, **enchanting table**, **anvil**, **grindstone**, **stonecutter**, **smithing table**, **cartography table** and **loom**. Each one can be turned off on its own.
- The shulker saves every change right away, is locked while open and won't take another shulker inside. No items lost or duplicated on disconnects, deaths or server shutdowns.
- The portable enchanting table only counts bookshelves around you; the portable anvil never gets damaged.

### Crafting grid actions
Things you normally do in the world, done right in the **crafting grid** (the 2x2 in your inventory or a crafting table). Put the tool and a stack of the item in: the result shows the whole stack converted (up to 64 at a time).
- **Axe:** logs, wood, stems, hyphae and bamboo blocks get stripped; oxidized copper goes back one stage; waxed copper loses its wax.
- **Shovel:** grass, dirt, podzol, mycelium and rooted dirt become dirt paths.
- **Hoe:** coarse dirt becomes dirt; rooted dirt becomes dirt and drops hanging roots.
- **Shears:** pumpkins get carved and drop 4 seeds. **Sword:** cobwebs become string. **Pickaxe:** stone becomes cobblestone.
- **Water bucket:** concrete powder becomes concrete (the bucket stays full); fills 3 bottles; soaks sponges. **Lava + water:** obsidian.
- **Water bottle:** dirt becomes mud (1 per bottle); washes dyed leather, colored shulkers and the top banner pattern.
- **Bone meal:** tall flowers get 1 copy per bone meal; with moss or nylium, converts stone/dirt or netherrack (8 blocks per bone meal).
- The tool stays in the grid, loses 1 durability per item and **stops before breaking**. Unbreakable tools work as usual.
- Each action can be turned off on its own. Normal game recipes always come first.

### Head library
Craft a blank head and pick what it turns into. Needs the [HeadDB](https://github.com/SilentDevelopment/HeadDB) plugin on the server, that's where the heads come from.
- **Recipe:** paper in the middle, leather on the 4 sides and brown dye in the 4 corners. Makes 2 blank heads.
- Hold the head and right-click the air. The library opens by category. Left-click changes the whole stack, right-click changes just one.
- **Search** in chat, in Portuguese or English (pizza, book, flower, tnt...). Portuguese is translated with MyMemory, which is free, or DeepL if you set a key. Each word is only translated once and saved in `traducoes.txt`.
- **Recent:** the last heads you used.
- Heads can still be changed after being placed and broken.
- The menu is only for picking: no item can be taken out of it.

### In-game panel
`/wu panel` opens a chest menu where OPs turn on, turn off and change **every option** of every feature: numbers with − and + buttons, messages through chat and the valuable items list (click an item in your inventory to add it). Changes apply right away, get saved to `config.yml`, and the console logs who changed what. Works on Java and Bedrock.
- It also has a **restart server** button (two clicks to confirm). It uses Paper's own restart, so `restart-script` in `spigot.yml` has to point to your start script; on most hosts the panel starts the server again by itself.

### Auto update
Every 6 hours (and 30 seconds after startup) the plugin checks the latest release here on GitHub. If it's newer, it downloads the jar to `plugins/update/` and Paper swaps it in on the next restart. OPs get a heads-up when they join.
- Checks the hash GitHub publishes and that the jar really is WonderUtils at the right version. If anything doesn't match, it's deleted.
- Pre-releases are ignored, so test builds can be published without servers picking them up.
- Can be set to only notify (`baixar-sozinho: false`) or turned off.
- For it to work, the release tag has to be the version (`1.2.0` or `v1.2.0`) and the `.jar` has to be attached.

## Commands

| Command | What it does | Permission |
|---|---|---|
| `/ct` | Turns Click Through on or off just for you | everyone |
| `/wu panel` | Opens the in-game panel | `wonderutils.admin` (OP) |
| `/wu reload` | Reloads `config.yml` after editing it by hand | `wonderutils.admin` (OP) |
| `/wu update` | Checks for a new version right now | `wonderutils.admin` (OP) |

`/wu painel`, `/wu atualizar` and `/wu config` work too.

## Install

1. Download `WonderUtils-<version>.jar` from the [website](https://pdrgl777.github.io/wonderutils/) or from Releases.
2. Put it in the `plugins` folder and restart the server.
3. For the head library, add [HeadDB](https://github.com/SilentDevelopment/HeadDB/releases) too.

The config file and in-game messages are in Portuguese.

## Building

Needs Java 25.

```bash
./gradlew build
```

The jar ends up in `build/libs/`. If there's no Gradle Wrapper, run `gradle wrapper` once.

## Versions

| Version | Changes |
|---|---|
| 1.1.0 | In-game panel, crafting grid actions, head library, auto update and a restart button |
| 1.0.0 | Click Through, better chest reach, drop protection and portable blocks |
