# What the mod never does

Each line names where in the code you can check it. [The access list](access-list.md) has every place the mod can run a command, see chat, touch items or reach the network, and the build fails when the code and that list differ.

- **It never sends your Minecraft access token to SSC.** The token goes only to Mojang's session server, in the same `joinServer` call the game makes when you join a server ([`Link.java`](../src/main/java/gg/ssc/link/Link.java)). Search the source for `getAccessToken`: it appears once.
- **It never sends game data before you link it.** History walks, scans and uploads all check `Link.linked()` first. Before linking it only fetches the server list, checks for updates, downloads its browser and starts the link.
- **It never reads chat it did not ask for.** The chat hook returns without reading a line unless the mod is waiting for an answer to its own command or your click ([`ChatGate`](../src/main/java/gg/ssc/capture/ChatGate.java)). Private messages and public chat are never kept or sent.
- **It never gives chat to a web page and never sends chat for one.** That covers SSC's own website and third-party apps. Commands that send messages, such as `/msg` and `/r`, are refused too ([`CommandPattern`](../src/main/java/gg/ssc/desktop/CommandPattern.java)).
- **It never runs a command you did not agree to.** On its own it runs only `/csn history` and `/csn clear`, for your own sales history after you join. Banking commands (`/la deposit`, `/la withdraw`, `/pay`) run after you confirm each one in the game. A third-party app's commands run after you confirm them, or without asking if you chose Auto for that app, within the money limits you agreed to.
- **It never lets SSC's website play for you.** The site can ask for ten things, listed in [the access list](access-list.md#what-a-web-page-can-ask-the-mod-for). It can't run a command of its choosing, read your position or items, or click anything.
- **It never lets a third-party app act before you say yes in the game.** The question is drawn by the mod, not by a web page. The mod keeps your answer on your computer and asks again if SSC ever says the app may do more than you agreed to ([`Consent`](../src/main/java/gg/ssc/desktop/Consent.java)).
- **It never clears your history before SSC has it.** `/csn clear` runs only after SSC confirms it booked the walk.
- **It never touches your items for SSC.** For SSC it reads the slots of your own registered shop chests when you close them. Your inventory is read or moved only for a third-party app you allowed to do that.
- **It never takes a screenshot** except the proof of a deposit you confirmed.
- **It never sends SSC your position.** It sends shop sign positions you click, and nothing about where you are standing. A third-party app or another website sees your position only if you allowed it.
- **It never keeps your link token in the game folder.** See [Files](what-it-reads.md#files).
- **The mod's own code never talks to any server except SSC's and, while linking, Mojang's.** The in-game browser is a web browser: it also loads the third-party apps you open in it and the pictures SSC's site shows.
- **It never runs a background thread except `ssc-io`** and, while the in-game browser downloads, `ssc-chromium-download`. The only extra software it loads is that browser.
- **It never ships developer tools.** `src/dev` holds a recorder and a screen preview for development. They load only in a dev client, and the release build fails if the jar contains them.
