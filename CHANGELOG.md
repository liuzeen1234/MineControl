# Changelog

English | [简体中文](CHANGELOG.zh-CN.md)

## 1.1.0 — 2026-12-29

### Added

The following API additions apply to Minecraft 26.2 / 26.3:

- `menu.snapshot` reads non-player menu slots, names, lore, item components, merchant offers, payment items, and merchant experience.
- `menu.click` validates the container ID, state ID, title, and expected item name before clicking. Player inventory slots and clicks with an occupied cursor are rejected. Added CLI `menu snapshot` / `menu click`, SDK `menu()` / `clickMenu()`, and menu snapshot types.
- `menu.lock_select` / `menu.lock_take` perform a single locking trade: emeralds for one bookshelf or paper for one emerald. Checks include offer uses, payment items, an empty inventory slot, and cursor state.
- `observe.fishing` reports synchronized hook presence, bite state, and whether the hook is attached to an entity.
- `detection.scan` options `pointed_dripstone` and `end_city` scan pointed dripstone or end rods, dragon heads, and purpur blocks. The default detector scope is unchanged. Pointed dripstone is also supported by `detection.mark`.
- `key.hold` accepts `renew: true` to extend a simulated hold without releasing and pressing the key again.
- `chat.local` displays a local chat message.

### Fixed

- F9 emergency stop immediately revokes all macro sessions, including prepared sessions whose processes have not started, and terminates unregistered processes owned by the manager. Revoked tokens cannot inject further input.
- Added state and session cleanup when macro startup throws an exception.
- Fixed CLI output treating the text supplied to `ui type` as the region blueprint output flag.

### Documentation and validation

- Reorganized the English and Chinese READMEs, corrected version requirements, connection concurrency, F8, and SDK heartbeat descriptions, and moved Python mining instructions into a separate guide.
- Launched updated 26.2 / 26.3 clients and verified real menu transactions, cursor protection, fishing synchronization, scans, hold renewal, emergency stop, and world lifecycle cleanup. Native-input regression checks passed: 42 on 26.2 and 31 on 26.3. See the [Mod test records](docs/mod-change-test/README.md).
- This round did not validate 1.20.1 / 1.20.4, remote multiplayer servers, Xaero integration, or every trade type in-game. The modern API additions do not imply new legacy support.

### Upgrading

- The Mod and Java SDK use version `1.1.0`. Mod filenames follow `minecontrol-mc<game-version>-1.1.0.jar`; Mod metadata uses `1.1.0+mc<game-version>`.
- Replace the Mod matching your game version and restart the client. External programs using new APIs should update their SDK dependency.
- Macro programs remain separate jars that users add or replace manually. The main Mod does not bundle or automatically install macro programs. Its hidden shared runtime is not listed as a runnable macro.
