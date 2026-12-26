Until it records again, the LabyMod patch's CI replays an older snapshot. This issue closes itself after the next
successful run. (`cosmetics.json` comes from LabyMod's public index, so it's kept up to date meanwhile.)

- **Sign-in failing** (Microsoft or Xbox Live refusing the refresh token): the test account's token expired or was
  revoked. Make a new one with `verity account ci-token <name>` and replace the `VERITY_MSA_REFRESH_TOKEN` secret in the
  `verity-account` environment, here and in the other data repositories.
- **"LabyMod never got the account's items from LabyConnect"**: LabyConnect was down, or LabyMod changed how it signs in
  or asks. The game's log in the run's report has the recorder's lines (`[labyclient-recorder]`).
- **"extend Published"**: LabyMod sends the account's id or a token somewhere new.
