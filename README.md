# Nations (Arbor mod)

A port of the core of the Spigot plugin [Medieval Factions](https://github.com/Dans-Plugins/Medieval-Factions)
(Dans-Plugins) to [Arbor](https://github.com/Arborworks) on Minecraft 26.3, under the name *nations*. It is a clean-room rewrite from
the plugin's documented behaviour; none of its code is used. Medieval Factions is GPL-licensed and credit for the
design is its authors'. This is milestone M1 (nations and members); claims, protection, relations and chat follow.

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

`config/nations.properties`: `max-members` (50).

## Data

`arbor-data/nations/` only: one record per nation (`n.<nation uuid>`), holding the name, each member's player UUID
with role and last seen name, and pending invites. Players are always looked up by UUID; names are for display and for
commands that name a member. Every change is one `DataStore.setAll`, so a crash leaves either the old or the new
state. A record that cannot be read is left untouched on disk and reported in the log. The mod never reads or writes
the world, nor `plugins/MedievalFactions/`.

## Removing the mod

Nothing was added to the world, so just delete the jar; `check.sh` proves the plain game loads the same world with no ERROR.

## Layout and check

The rules are a pure-Java core (`NationBook`, `Nation`, `Names`, `Role`, `Outcome`) with no Arbor classes, unit-tested
in `test-src/` without a server; `Nations` is the thin Arbor adapter (commands, data store, messages).

`JAVA_HOME=<jdk 25> ARBOR_REPO=<arbor checkout> ./check.sh` runs the unit tests, builds `nations.jar`, and runs a real 26.3
server with Arbor's scripted bots (`scripts/run-nations-test.sh`): create, invite, join, info, list, roles, kick, leave,
disband, a restart, and a run without the mod. `ARBOR_TEST_REQUIRES=<version>` lets a checkout between releases (e.g.
`0.5.1-SNAPSHOT`) load the jar under test.
