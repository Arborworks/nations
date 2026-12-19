# Changelog

## Unreleased

- `/nations disband` and `/nations unclaimall` ask first: the reply has a clickable [Confirm] (or the command to type) that runs the same command with `confirm`, valid for 30 seconds per player. `confirm` without a request does nothing; refusals (not the owner, no land) come first and ask nothing.
- The question names the nation, its member count and (for land) its chunk count; a confirm only counts if all of them are still the same, so a change in between cancels it. Scripts or command blocks that ran these commands as a player now get the question and must send the same command with `confirm` as well.
- Requires Arbor 0.7.0 (was 0.6.0): the clickable question uses rich text, which 0.6.0 does not have. An older Arbor now refuses the mod at start and says why.

## 0.1.1 (2026-12-16)

- Fixed: when the server could not save (a full disk), the change stayed in the running game and the next save could write it half done. Nothing is changed now, and the player is told so.
- Fixed: lines a newer version wrote into a nation's record are kept when an older version saves it.
- Fixed: the land, name and members of a nation whose record cannot be read (a damaged file, or a newer version's) stay reserved. Its land used to look free, and another nation claiming it overwrote the stored claim.

## 0.1.0 (2026-12-13)

- First release. Requires Arbor 0.6.0.
- Territory boss bar (`territory-bar`, on by default): in a nation's land, the nation's name, power and chunk count; hidden outside nation land. Nothing is stored for it.
- M2: land and power. `/nations claim | unclaim | unclaimall | map | power`; chunk claims per dimension in
  `arbor-data/nations/claims.properties`; power per player in `power.properties` (+ over time online, - on death);
  `limit-land` caps a nation's chunks at its power; a territory title when the chunk's owner changes; a text map.
  Config: `limit-land`, `power-initial`, `power-max`, `power-gain-tenths`, `power-gain-seconds`, `power-death-loss`.
  Disbanding a nation removes its claims in the same atomic save. No protection yet (M3).

- M1: `/nations create | invite | join | leave | kick | promote | demote | transfer | disband | info | list`.
  Roles owner, officer, member; permission checks; names 3 to 20 letters, digits, `_`, `-`, unique ignoring case.
  Data in `arbor-data/nations/`, one record per nation keyed by its uuid, written with `DataStore.setAll`.
