# Nations (Arbor mod)

A port of the core of the Spigot plugin [Medieval Factions](https://github.com/Dans-Plugins/Medieval-Factions)
(Dans-Plugins) to [Arbor](https://github.com/Arborworks) on Minecraft 26.3, under the name *nations*. It is a clean-room rewrite from
the plugin's documented behaviour; none of its code is used. Medieval Factions is GPL-licensed and credit for the
design is its authors'. This is milestone M2 (nations, members, land and power); protection, relations and chat follow.

**Needs Arbor 0.6.0 or later** (`CommandBuilder.literal`, `ModContext.data`, `DataStore.setAll`); the jar says `requires-arbor=0.6.0`.

## Commands

One root, `/nations` (no `/mf` or `/f` aliases). A player is in at most one nation.

| Command | Who | What it does |
| --- | --- | --- |
| `/nations create <name>` | anyone in no nation | Found a nation and own it. 3 to 20 letters, digits, `_`, `-`; unique ignoring case. |
| `/nations invite <player>` | officer, owner | Invite an online player (they are told). |
| `/nations join <nation>` | invited player | Join a nation you were invited to. |
| `/nations leave` | member, officer | Leave. The owner must `transfer` or `disband` first. |
| `/nations kick <player>` | officer (members), owner (anyone) | Remove a member by name. |
| `/nations promote <player>` / `demote <player>` | owner | Member to officer, officer to member. |
| `/nations transfer <player>` | owner | Hand the nation over; the old owner becomes an officer. |
| `/nations disband` | owner | Delete the nation; everyone is free. Asks first, with a clickable **[Confirm]** that runs `/nations disband confirm` (valid for 30 seconds). `confirm` without a request does nothing. |
| `/nations info [nation]` | anyone | Members by role (yours by default). |
| `/nations list` | anyone | All nations. |
| `/nations claim` | officer, owner | Claim the chunk you stand in (per dimension). Refused if it is claimed (by you or another nation) or the nation has no power for more land. |
| `/nations unclaim` | officer, owner | Release the chunk you stand in, if it is your nation's. |
| `/nations unclaimall` | owner | Release all of the nation's land. Asks first, with a clickable **[Confirm]** that runs `/nations unclaimall confirm` (valid for 30 seconds). |
| `/nations map` | anyone | A text map of the 21 x 11 chunks around you, north up: `+` you, `#` your nation, letters other nations (named in the legend), `.` wilderness. |
| `/nations power [nation]` | anyone | Your power, and your (or the named) nation's power and land. |

### In the game

A bare `/nations` lists the subcommands, grouped as Nations, Start or join, Land and Leaders:

![The /nations reply: "Nations: /nations list | info [nation] | power [nation]", "Start or join: create <name> | join <nation> | leave", "Land: claim | unclaim | unclaimall (asks first) | map", "Leaders: invite | kick | promote | demote | transfer <player> | disband (asks first)"](docs/media/nations-help.png)

`/nations create <name>` founds a nation and makes the player its owner:

![/nations create Rivermark answered with "Nation Rivermark founded. You are its owner."](docs/media/nations-create.png)

`/nations claim` takes the chunk the player stands in, and says how much of the nation's land allowance is used:

![/nations claim answered with "Claimed chunk 0, 0 for Rivermark (1/5 chunks)."](docs/media/nations-claim.png)

`/nations info` shows the members by role, and `/nations list` lists all nations:

![/nations info: "Rivermark (1 member, owner ArborDev)" and "owner: ArborDev"](docs/media/nations-info.png)

![/nations list: "Nations (1): Rivermark (1 member, owner ArborDev)"](docs/media/nations-list.png)

`/nations power` shows the player's power and the nation's power and land (after four claims here, 4 of 5 chunks):

![/nations power: "Your power: 5.2/20.0. Rivermark: power 5.2/20.0, land 4/5 chunks."](docs/media/nations-power.png)

`/nations map` prints the text map of the chunks around the player (north up): `+` is the player's own chunk, `#` the nation's land and `.` wilderness. The chat box is opened here so that all lines show:

![/nations map: "Map around chunk 0, 0 (north is up)" and a grid of dots with the player's chunk and three claimed chunks marked, and the legend "+ you # your nation . wilderness"](docs/media/nations-map.png)

Walking from one chunk into another with a different owner shows a title, "Wilderness" for unclaimed land:

![The title "Wilderness" with the subtitle "Unclaimed land"](docs/media/nations-title-wilderness.png)

and the nation's name inside its land:

![The title "Rivermark" with the subtitle "Your nation"](docs/media/nations-title-territory.png)

**Land.** Another nation's chunk can not be claimed (taking land in war comes with relations, a later milestone).
Claiming does not protect the land yet: that is milestone M3. When a player walks into a chunk with a different owner
than the one they left, a title shows the nation (or "Wilderness"). Disbanding a nation frees its land. Both `disband` and `unclaimall` are player-only commands (there is no console form), so they always ask a player first.

**Power.** Every player has power (start 5, maximum 20): +0.1 each minute online, -1 on death, never below 0. A nation's
power is the sum of its members' power. With `limit-land` on, a nation may hold as many chunks as its power in whole points;
losing power never removes claims, the nation is just over its limit until it is back under it. A player who leaves
takes their power with them.

`config/nations.properties`: `max-members` (50), `limit-land` (true), `power-initial` (5), `power-max` (20),
`power-gain-tenths` (1, per interval), `power-gain-seconds` (60), `power-death-loss` (1). These are whole numbers.
`territory-bar` (true): while a player stands in a nation's land, a boss bar at the top of the screen shows the nation's name, power and chunk count (green, yellow or red by how full its power is) and goes away outside nation land. Set `territory-bar=false` to turn it off. Vanilla clients show it; nothing is written to the world or the data folder, so removing the mod leaves nothing behind.

## Data

`arbor-data/nations/` only. `nations.properties`: one record per nation (`n.<nation uuid>`), holding the name, each member's player UUID
with role and last seen name, and pending invites. `claims.properties`: one key per claimed chunk (`c|<dimension>|<x>|<z>` = nation uuid).
`power.properties`: `p.<player uuid>` = power in tenths (a player with no entry has the initial power). Players are always looked up by UUID; names are for display and for
commands that name a member. Every change is one `DataStore.setAll`, so a crash leaves either the old or the new
state. A record that cannot be read (or a claim of a nation that does not exist) is left untouched on disk and reported in the log. The mod never reads or writes
the world, nor `plugins/MedievalFactions/`.

## Removing the mod

Nothing was added to the world, so just delete the jar; `check.sh` proves the plain game loads the same world with no ERROR.

## Layout and check

The rules are a pure-Java core (`NationBook`, `Land`, `Nation`, `Names`, `Role`, `Outcome`) using only Arbor's plain `ChunkPos` record, unit-tested
in `test-src/` without a server; `Nations` is the thin Arbor adapter (commands, data store, messages).

`JAVA_HOME=<jdk 25> ARBOR_REPO=<arbor checkout> ./check.sh` runs the unit tests, builds `nations.jar`, and runs a real 26.3
server with Arbor's scripted bots (`scripts/run-nations-test.sh`): create, invite, join, info, list, roles, kick, leave,
disband, claims, the limit, the territory title, the map, death and gain of power, a restart that keeps claims and power, and a run without the mod. `ARBOR_TEST_REQUIRES=<version>` lets a checkout between releases (e.g.
`0.5.1-SNAPSHOT`) load the jar under test.
