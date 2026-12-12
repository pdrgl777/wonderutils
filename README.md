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

### Alarm sensor
A third tier of the sculk sensor that quietly writes down who came by. Only the owner (and whoever they share it with) can read it, and only by going there.
- **Recipe:** a calibrated sculk sensor in the middle, echo shards on the 4 sides and redstone in the 4 corners. It's its own item: the name and lore show it's an alarm even if someone renames it.
- Rename it on an anvil and place it. Without a name it's called "Alarme"; repeated names become "Name (1)", "Name (2)"...
- It logs every vibration made by a player near it: no redstone, no sound, and nobody gets a message. Wool doesn't block it. Sneaking hides footsteps, but opening a chest, breaking a block, hitting a mob and so on still get logged.
- **Log book:** sneak and right-click it with an empty hand. Visits are grouped (same player, less than 30 s apart) and show when, who and what they did ("opened a chest 2x"). People with access are marked with ✔. The owner is never logged.
- **Breaking:** any pickaxe drops it with everything kept (name, log, access). If someone without access breaks it, nothing drops. The owner gets a title and a bell sound, or a summary when they join. Explosions destroy it; pistons and mobs can't move it.
- If someone with access picks it up, it stays the owner's only if it goes back on the same spot or right next to it. Anywhere else, it becomes theirs.
- **`/alarms`:** a chest menu with the heads of everyone whose alarms you can see, then their alarms with dimension and coordinates. Share one alarm or all of them with players or with your scoreboard team. **Locate** works up to 80 blocks away: on Java the alarm glows through walls, and everyone gets the distance and direction in the action bar.
- 5 alarms per player by default; OPs can change it per player with `/alarms limit <player> <number>`.

### Extra recipes
- **Stonecutter, wood:** logs, wood and stems (stripped too) turn into planks, stairs, slabs, fences, fence gates, doors, trapdoors, buttons, pressure plates, signs and shelves, with more per log than the crafting table. Planks turn into buttons, fences, slabs, stairs and trapdoors. Bamboo included.
- **Stonecutter, stone:** stone and deepslate cut straight into their cobbled forms and everything those make; polished blocks go back to plain; mossy cobblestone and mossy stone bricks go back to normal.
- **Stonecutter, copper:** copper blocks, cut copper, chiseled copper, grates and cut copper stairs turn into bars, chains, doors, trapdoors and lightning rods, for every oxidation stage, waxed or not.
- **Stonecutter, recycling:** wooden stairs, doors, trapdoors, fences and fence gates turn into smaller pieces; stone-like stairs go back to a full block, slab or wall; iron doors become iron trapdoors.
- **Stonecutter, gravel:** stone and cobblestone become gravel, gravel becomes flint.
- **Stonecutter, wool (woolcutter):** wool turns into 2 slabs, stairs, 2 carpets or a cushion of the same color.
- **Unpacking:** wool → 4 string, nether wart block → 9 nether wart, blue ice → 9 packed ice, packed ice → 9 ice.
- **Gravel from flint:** 4 flint in a square → 1 gravel.
- **Back to blocks:** 2 slabs stacked → 1 block, 4 stairs in a square → 3 blocks. Never more than what they cost. Slabs the game already turns into something that way (chiseled blocks, purpur pillar, bamboo mosaic) keep the vanilla recipe.
- **Grass:** dirt + wheat seeds in the crafting table.
- **Leather:** rotten flesh in a smoker (smoker only).
- **Invisible item frames:** 8 item frames (or glow item frames) around a potion of invisibility. With an item inside the frame is invisible; empty, it shows up so nobody loses it. Breaking it gives the invisible frame back.

### Tweaks
- **Heads keep their data:** placing and breaking a head keeps its name, lore and everything else on the item.
- **Living moss:** bone meal on moss can grow glow lichen on top and, with air below, spore blossoms or cave vines.
- **Direct XP:** experience goes straight to the nearest player (16 blocks by default) instead of spawning orbs. Mending still repairs first.
- **Shulker shells:** shulkers always drop 1 or 2 shells (half the time 2, +10% per Looting level).
- **Fast leaf decay:** break a tree's logs and its loose leaves fall within a couple of seconds, with their normal drops. Leaves placed by players never fall.
- **Hoe harvest:** right-click a ripe wheat, carrot, potato, beetroot or nether wart with a hoe to harvest and replant it. One seed less drops (the one planted), it costs 1 durability and Fortune works. Crops that aren't ripe aren't touched.
- **Villager workstation:** hold a paper and sneak next to a villager for 3 seconds to see its workstation (glows on Java, particles on Bedrock, coordinates in chat).
- **Bottled XP:** sneak and right-click an enchanting table holding a glass bottle: 10 experience points become a bottle o' enchanting that gives back 9.

### Free-form nether portals
Any closed obsidian frame, of any shape, lights up with flint and steel or a fire charge, up to 441 portal blocks by default (the size of the biggest vanilla portal). Crying obsidian in the frame can be turned on in the panel. Breaking the frame breaks the portal, as usual.

### Chunk loaders
- Crafted with a nether star on top, a lodestone in the middle and redstone blocks left, right and below. Recognized even if renamed.
- Keeps its chunk loaded all the time, also after restarts. Only one per chunk (yours or anyone's); next to each other is fine.
- Limit per player (2 by default); at the limit it isn't placed.
- Only the owner and OPs get it back when breaking it. Anyone else breaks it and it's gone (the owner is told). Explosions and pistons don't affect it.
- `/loaders` (`/carregadores`) lists your loaders and locates them; OPs see everyone's.
- Redstone, furnaces, hoppers and mobs walking around keep running. Crop growth and mob spawning may still need a player nearby (vanilla rule).

### Carrying chests
- Sneak and break a chest, trapped chest, barrel or copper chest with a Silk Touch tool: it goes straight to your inventory with everything inside (and its name). With no free slot it isn't broken.
- An empty one just breaks and drops as usual.
- While it's anywhere in your inventory you get Slowness III, can't jump, and can only carry one at a time.
- It can't be dropped, or put in any container, bundle, item frame or crafting grid. To let go, place it on the ground: everything is back inside.
- If you die carrying it, it's placed back as a block where you died (when you could build there).

### Revive
Instead of dying, a player goes down and someone can pick them up.
- While down they crawl (on Java a tiny invisible shulker over their head makes their own game lie them down, without getting stuck on slabs or steps; on Bedrock they walk slowly), can't jump, sprint, attack, use items or build, have 3 hearts that don't heal, and mobs ignore them.
- Only another player can hurt them (PvP), and can finish them off. Fire, lava, the void and `/kill` still kill; nothing else hurts them.
- Someone sneaking next to them for 5 seconds picks them up with half their health. Holding sneak for 3 seconds gives up (the server reads the key, so it works while lying down and on Bedrock).
- After 30 seconds they die for real, from what knocked them down. Fire, lava, the void and `/kill` kill right away; totems still work first. Leaving the server while down counts as dying.

### Graves
When a player dies, their items and XP go into a grave instead of falling on the ground.
- The grave is a wall block with "Tumba de <name>" over it. The wall depends on the death: nether brick (lava), red nether brick (fire), prismarine (drowning), cobbled deepslate (explosion), blackstone (Nether), end stone brick (End), and a random stone wall otherwise.
- Only the owner (and OPs) can open it, by clicking it. Items go back to the same slots, armor equipped; whatever doesn't fit goes elsewhere or drops.
- It goes away after 45 real minutes and drops what's left. Explosions don't break it but take 5 minutes off. In lava it rises to the surface; in the void there's no grave.
- No grave with 2 items or fewer, and at most 6 graves per player: past that, items drop like normal.
- No grave where the owner couldn't place a block (spawn protection, outside the world border, or areas guarded by protection plugins): items drop like normal.
- `/graves` (`/tumbas`, `/mortes`) lists your graves with coordinates and time left, locates them and deletes them (the items drop there). OPs can use `/graves <player>`.
- Works with Revive: a player who goes down and dies gets a grave.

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
| `/alarms` (`/alarmes`) | Your alarms and the ones shared with you | `wonderutils.alarm.use` (everyone) |
| `/alarms limit <player> <number\|default>` | Changes one player's alarm limit | `wonderutils.admin` (OP) |
| `/graves` (`/tumbas`, `/mortes`) | Your graves: find or delete them | everyone |
| `/graves <player>` | Someone else's graves | `wonderutils.admin` (OP) |
| `/loaders` (`/carregadores`) | Your chunk loaders (OPs: everyone's) | everyone |

`/wu painel`, `/wu atualizar` and `/wu config` work too.

Other permissions: `wonderutils.alarm.admin` (OP) sees every alarm, reads any log book and picks up any alarm without losing it. `wonderutils.alarm.bypass` (nobody by default) never shows up in alarm logs. The player pedrogl777 can do everything an OP can.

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
| 1.6.0 | Carrying chests. Revive: downed players have 3 hearts and can be finished off in PvP, crawl without getting stuck on slabs and steps, and can't jump or sprint on Bedrock |
| 1.5.0 | Chunk loaders, free-form nether portals, woolcutter, unpacking and back-to-blocks recipes, hoe harvest, fast leaf decay, shulker shells, villager workstation finder and bottled XP |
| 1.4.0 | Revive and graves |
| 1.3.0 | Extra recipes (stonecutter, grass, leather, invisible item frames) and tweaks (heads keep their data, living moss, direct XP) |
| 1.2.0 | Alarm sensor. Drop protection on Bedrock touch screens now puts the item back in its slot |
| 1.1.0 | In-game panel, crafting grid actions, head library, auto update and a restart button |
| 1.0.0 | Click Through, better chest reach, drop protection and portable blocks |
