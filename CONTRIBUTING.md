# Contributing

Bug reports from phones other than the Galaxy S25 help most right now. Use the [issue forms](https://github.com/Nainish-Rai/galaxy-link/issues/new/choose), and leave out message text, codes and anything else private.

## Change the code

1. For anything larger than a fix, open an issue first so that we agree on the approach.
2. Build both apps as the [README](README.md#build-it-yourself) shows. Read [DESIGN.md](GalaxyLink/blood/DESIGN.md) for how the packages fit together.
3. Run the checks for what you changed, from `GalaxyLink/`:

   ```sh
   (cd blood && blood test app)          # one package: wire, app, panel, phone, state…
   bash blood/app/tests/run.sh           # the whole Mac app, with a simulated phone
   bash blood/pairing/tests/run.sh       # attacks on pairing
   bash blood/tlslink/tests/run.sh       # attacks on the connection
   bash blood/phone/checks/pair.sh       # the phone's pairing code against the Mac's
   ```

   They use throwaway keys and never touch an installed Galaxy Link. Some need Go, and a Mac on a private network.
4. Open a pull request that says what changed and what you ran.

Changes to pairing or the connection need a test that fails without them. `android/`, `mac/`, `transport/` and `direct/` hold the older Java, Swift and Go version, kept for reference. New work goes in `blood/`.

Contributions are under the [Apache 2.0 licence](LICENSE).
