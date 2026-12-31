# SSC mod

The Fabric client mod for SSC (Stoneworks Software Company) on the Stoneworks Minecraft server. It reads your ChestShop sales and shop stock in game and sends them to your SSC account, so Logistics stays up to date without you typing anything in. It also puts SSC's Logistics, Banking and Market board on a key in game.

This repository is the mod's full source. You can read every line it runs and build the same jar yourself.

## What it reads, what it sends, what it never does

- [What it reads](docs/what-it-reads.md): the chat lines, clicks and chest contents it looks at, and when.
- [What it sends](docs/what-it-sends.md): every request to SSC, with an example of each.
- [What it never does](docs/what-it-never-does.md): your Minecraft login, your other chat, commands you did not agree to.
- [Access list](docs/access-list.md): every place in the code that can run a command, see chat, touch items or reach the network, and what a web page can ask for. The build fails when the code differs from it.
- [How it works](docs/how-it-works.md): linking, sales history, shop scans, banking, the market board.

The short version: the mod sends no game data until you link it to your SSC account, and your Minecraft access token never goes to SSC. To prove you own the account, the mod makes the same call to Mojang that joining any server makes.

## Install

1. Install [Fabric Loader](https://fabricmc.net/use/) 0.20.1 or newer for Minecraft 26.3, and [Fabric API](https://modrinth.com/mod/fabric-api).
2. Download `ssc-<version>.jar` from this repository's [Releases](../../releases), or from the SSC website, and put it in your `mods` folder.
3. Start the game, join Stoneworks and press I (or type `/ssc`). The first time, it shows a link code. Enter it on the SSC website under Account.

Settings are in `config/ssc.json`. Your link token is kept [outside the game folder](docs/what-it-reads.md#files). Unsent data waits in `config/ssc/spool.jsonl` until SSC confirms it got it.

## Check the jar you have

GitHub Actions builds every release on this page from the tagged source and lists the jar's SHA-256 in the release notes. From 0.3.1 on, the SSC website serves the same file. To compare:

- Windows (PowerShell): `Get-FileHash ssc-0.3.1.jar`
- macOS or Linux: `sha256sum ssc-0.3.1.jar`

To build it yourself you need JDK 25:

```
./gradlew build
```

The jar lands in `build/libs/`. The build is reproducible, so a jar you build from a release tag has the same SHA-256 as that release.

## Layout

```
src/main/java/gg/ssc/
  SscClient.java     startup: reads the config, registers the key, the chat hook and the click hooks
  Config.java        config/ssc.json
  Tokens.java        the link tokens, outside the game folder
  link/              linking to your SSC account
  capture/           everything that reads the game: sales history, shop scans, chest slots, banking replies
  desktop/           the in-game browser, what its pages can ask for, and your answers
  io/                the one network thread, the upload queue, the update check
  ui/                the in-game screens and toasts
  world/             chest outlines and the waypoint
src/main/resources/  textures, fonts (Nunito, SIL Open Font License) and text
src/dev/             developer tools that load only in a dev client; release jars never contain them
```

## Performance

The mod uses one background thread, does no work per frame while nothing is on screen, and SSC's own part of the jar stays under 330 KB. The budget and how each release is checked: [docs/performance.md](docs/performance.md).

## About this repository

SSC builds the mod in its private main repository and copies each release here unchanged, with a commit that names the source commit. Code comments that cite `ADR-00xx` refer to the team's internal decision log.

`command-patterns.json` at the root is a copy of the test vectors SSC's API runs too, so the mod and SSC agree on which commands an app may run.

## License

Copyright (c) 2026 SSC (Stoneworks Software Company).

The mod is free software under the GNU Lesser General Public License, version 3 only ([LICENSE](LICENSE), which builds on the GPL in [COPYING](COPYING)). You may use, change and share it, and ship your own builds. A changed copy of the mod has to stay under the LGPL, with its source available. Other mods may link against it under any licence.

The bundled MCEF in `mcef/` is LGPL-2.1-or-later, and its java-cef part is BSD-licensed; see the licence files in that folder. Nunito is under the SIL Open Font License (`src/main/resources/licenses/nunito-ofl.txt`).

Contributions: [CONTRIBUTING.md](CONTRIBUTING.md).

Found a security problem? See [SECURITY.md](SECURITY.md).
