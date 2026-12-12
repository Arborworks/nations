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
| `/nations disband` | owner | Delete the nation; everyone is free. |
| `/nations info [nation]` | anyone | Members by role (yours by default). |
| `/nations list` | anyone | All nations. |
| `/nations claim` | officer, owner | Claim the chunk you stand in (per dimension). Refused if it is claimed (by you or another nation) or the nation has no power for more land. |
| `/nations unclaim` | officer, owner | Release the chunk you stand in, if it is your nation's. |
| `/nations unclaimall` | owner | Release all of the nation's land. |
| `/nations map` | anyone | A text map of the 21 x 11 chunks around you, north up: `+` you, `#` your nation, letters other nations (named in the legend), `.` wilderness. |
| `/nations power [nation]` | anyone | Your power, and your (or the named) nation's power and land. |

**Land.** Another nation's chunk can not be claimed (taking land in war comes with relations, a later milestone).
Claiming does not protect the land yet: that is milestone M3. When a player walks into a chunk with a different owner
than the one they left, a title shows the nation (or "Wilderness"). Disbanding a nation frees its land.

**Power.** Every player has power (start 5, maximum 20): +0.1 each minute online, -1 on death, never below 0. A nation's
power is the sum of its members' power. With `limit-land` on, a nation may hold as many chunks as its power in whole points;
losing power never removes claims, the nation is just over its limit until it is back under it. A player who leaves
takes their power with them.

`config/nations.properties`: `max-members` (50), `limit-land` (true), `power-initial` (5), `power-max` (20),
`power-gain-tenths` (1, per interval), `power-gain-seconds` (60), `power-death-loss` (1). These are whole numbers.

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
