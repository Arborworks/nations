# Arbor API gaps found while building nations M1

1. **No offline player lookup by name for commands.** `ArgType.PLAYER` accepts only online players, so `invite` needs the
   invitee online, and `kick`/`promote`/`demote`/`transfer` take a plain `WORD` matched against member names the mod
   stored itself (updated on join). A `Server.playerId(name)` exists but only for players the server has seen; no
   argument type offers tab completion over a mod's own list of names (e.g. a nation's members).
2. **No dynamic choice.** `ArgType.choice` is a fixed set; `/nations join <nation>` and `info <nation>` would complete
   from the nations that exist (or the ones that invited you) if a command argument could take a supplier of words.
3. **No hook for a player's name change or first join separately**: `onPlayerJoin` is enough to refresh stored names.
4. **RESOLVED: clickable text exists.** Clickable invites (`[Accept]`) and hover text are available in the rich-text API (Arbor 0.7.0). `disband` and `unclaimall` use it for their `[Confirm]`; invites are still plain strings.
