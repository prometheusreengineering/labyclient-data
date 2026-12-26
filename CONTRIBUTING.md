# Contributing

Want help contributing? Join the [Discord](https://discord.gg/BFDWmPfmXg)!

This repository records the test account's LabyConnect session and serves it to the
[LabyMod patch](https://github.com/prometheusreengineering/minecraft-labyclient)'s CI. Problems with the patch itself go
to its repository.

Please use [Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/) in your pull request titles.

## Code Contributions

### Building and testing

`python scripts/fetch_labymod.py lib` downloads LabyMod to compile against, then `mvn -B package` (Java 25) builds and
tests three modules. `recorder`, a mod, and `redirect` run inside the game: they target Java 8, and Java 18 for the API
`redirect` implements. `replay` is only run by our CI and targets Java 25. `PublishedTest` cuts down a made-up session with
everything a real one can leak, and `ReplayServerTest` plays one back.

To record locally, sign Verity in once (`java -jar verity-cli.jar account login`), then run
`VERITY_CLI=/path/to/verity-cli.jar scripts/record.sh`. Do that before changing the recorder: CI only records with the
account after a change is merged.

### Rules

- **What is published is an allowlist and stays one.** A new packet or field is dropped until it's listed in
  `Published`. When the replay needs one, add it with a case in `PublishedTest` showing what personal data around it is
  still removed.
- **The replay answers from what was recorded,** and makes up only the sign-in, which is never recorded. When it lacks
  an answer, record one.

### Replaying

`labyclient-replay serve` listens where LabyMod expects LabyConnect, on port 30336. The game needs
`labyclient-redirect.jar` first on its class path, which points `play.laby.net` at 127.0.0.1 and leaves every other name
alone, and an offline player.

`--unanswered FILE` lists the packets that had no answer, and `--changes FILE` those that would have changed the
account: worn cosmetics, options and the emote wheel, which the patch answers itself. The patch's CI fails when one
gets here.

### AI

The use of AI-generated code is allowed so long as
 - It is used alongside human-generated code (fully vibe-coded PRs are not allowed)
 - You are the one creating and discussing the PR. We do not want to talk to your agent.
 - You are able to explain the code your agent has written as if you wrote it.
