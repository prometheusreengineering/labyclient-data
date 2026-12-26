# minecraft-labyclient-data

Data for [Prometheus' LabyMod patch](https://github.com/prometheusreengineering/minecraft-labyclient), kept up to
date by a job that runs several times a day.

[![Record](https://img.shields.io/github/actions/workflow/status/prometheusreengineering/minecraft-labyclient-data/record.yml?branch=main&style=for-the-badge&label=Record)](https://github.com/prometheusreengineering/minecraft-labyclient-data/actions/workflows/record.yml)
[![Build](https://img.shields.io/github/actions/workflow/status/prometheusreengineering/minecraft-labyclient-data/build.yml?branch=main&style=for-the-badge&label=Build)](https://github.com/prometheusreengineering/minecraft-labyclient-data/actions/workflows/build.yml)
[![Discord](https://img.shields.io/discord/1197794960985043034?style=for-the-badge&label=Discord&color=rgb(88%2C%20101%2C%20242)%20)](https://discord.gg/BFDWmPfmXg)

- **[`cosmetics.json`](cosmetics.json)**: every cosmetic LabyMod's public index has ever listed, as LabyMod describes
  it. Each run adds the new ones; one LabyMod stops listing stays, so the patch can still offer it.
- **The `snapshot` branch**: a test fixture for the patch's CI. It holds:
  - `published.jsonl`: what LabyConnect, LabyMod's server, sent one session of the test account, stripped of the
    account's data;
  - `labyclient-replay.jar`, which plays it back as LabyConnect on loopback;
  - `labyclient-redirect.jar`, which sends a game there from its class path;
  - `labymod_client.py`, which downloads LabyMod for a game without its launcher;
  - `manifest.json`: when it was recorded, and by which run.

  The patch's CI replays it on every version and loader LabyMod ships, on Linux and Windows, so its games run signed in
  without an account or a secret. It is not a service for players.

## How it works

`record.yml` runs every 6 hours, on main only (GitHub runs it less often):

1. Download the latest LabyMod, build the recorder, `labyclient-redirect` and `labyclient-replay`, and run their unit
   tests.
2. Start one game with [Verity](https://github.com/prometheusreengineering/verity): Fabric 1.21.8 with plain LabyMod (no
   Prometheus patch), signed in with the test account, and the recorder as its only mod.
3. LabyMod signs in to the real LabyConnect and asks for the player's items. The recorder gets the answers through the
   handlers LabyMod's own parts use, cuts them down to what can be published, and only then writes them to a file.
4. The recording, `labyclient-replay.jar`, `labyclient-redirect.jar`, `labymod_client.py` and `manifest.json` replace the
   single commit on `snapshot`.
5. New and changed entries of LabyMod's public index go into `cosmetics.json` on main.

If two runs in a row fail, the Alert job opens a "Recording is failing" issue, which lists the usual causes. The next
successful run closes it.

**What the recording keeps:** what the account owns, wears and has on its emote wheel, its LabyMod groups, and the
variants LabyConnect lists.

**What it drops or replaces:**
- The sign-in and everything else LabyConnect sends (friends, chats, other players) is never recorded.
- The account's id becomes Verity's offline player's, its items' ids are renumbered, and dates are dropped.
- Anything not on `Published`'s lists is dropped, and it refuses to write a file that still holds the account's id or a
  token.

## The token

`VERITY_MSA_REFRESH_TOKEN` (from `verity account ci-token <name>`) lives only in the `verity-account` environment,
which is limited to deployment branch `main`, so the only code that runs next to the token is code merged to main:
- `build.yml` runs a pull request's code, with no secrets and no game.
- `record.yml` has no `pull_request` trigger, and the token reaches only its Verity step.

## Locally

```bash
python scripts/fetch_labymod.py lib                      # LabyMod, to compile against
mvn -B package
java -jar verity-cli.jar account login                   # once, with the account to record with
VERITY_CLI=/path/to/verity-cli.jar scripts/record.sh     # records published.jsonl
```

[CONTRIBUTING.md](CONTRIBUTING.md#replaying) explains how to play a recording back.

## Disclaimer

This project is intended for educational purposes only. We are not responsible for any damage caused by this project.

Prometheus is not affiliated with or endorsed by LabyMedia. LabyMod and its cosmetics belong to their owners. Using
Prometheus may go against LabyMod's terms of service: you use it at your own risk, including to your LabyMod account.

## License

AGPL-3.0-or-later © Prometheus Reengineering
