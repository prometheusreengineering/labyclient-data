# CLAUDE.md

Recorder and replay of LabyConnect for the Prometheus LabyMod patch (`prometheusreengineering/labyclient`).
Read `README.md` and `CONTRIBUTING.md` first. Every patch's data repository follows the same model
([.github](https://github.com/prometheusreengineering/.github)'s GUIDELINES.md, "Recorded sessions"); the shared steps
are its `recording.py`: change them there.

- **The account never meets unmerged code.** `record.yml` runs on main only, in the `verity-account` environment, with no
  `pull_request` trigger. `build.yml` is the only thing that runs a pull request's code: no secrets, no game.
- **Never loosen `Published`**: it's an allowlist, and it refuses output that still holds the account's id or a token.
  It runs in the game, so a raw recording never exists as a file: keep it that way.
- **Why a mod records, not a proxy:** LabyConnect encrypts its connection itself, from within its own protocol.
- **What was read from LabyMod** (`lib/labymod.mock.jar` and the `labylib` jars; verify again when it changes):
  - LabyConnect is `play.laby.net:30336`, fixed in LabyMod's code. `HostRedirect`, a JDK resolver provider in
    `labyclient-redirect.jar`, points that one name at loopback in the replayed games.
  - A frame is a varint length, `0x50`, the packet's namespace and id, then its fields. Encryption starts only when the
    server asks for it, which the replay doesn't.
  - An offline player has no Minecraft session (`premium()` is false), so LabyMod has nothing to prove: the replay's
    `authenticate_result` OK after `client_options` signs it in. No token is made up, and nothing goes to LabyMod's
    servers.
  - LabyMod then asks for `user_items` itself; the replay sends the recorded profile right after the sign-in.
- **`labymod_client.py`** is the only copy: the patch's CI takes it from the snapshot. It also fetches the Forge files
  labyforge would download at start (`forge_files`): Forge's Maven answers 404 at times, labyforge doesn't retry, and the
  game then starts without Forge. On 1.8.9 and 1.12.2 it also makes the mappings LabyMod builds at start from two
  downloads off the same server (`mappings`), without which the game closes.
- **Code style:** Java 8 in `recorder`, which runs in the game (`HostRedirect` implements a Java 18 API), and Java 25 in
  `replay`; match the surrounding code; sparse comments that explain why.
  Conventional Commits.
