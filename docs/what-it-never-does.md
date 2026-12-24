# What the mod never does

Each line names where in the code you can check it.

- **It never sends your Minecraft access token to SSC.** The token goes only to Mojang's session server, in the same `joinServer` call the game makes when you join a server ([`Link.java`](../src/main/java/gg/ssc/link/Link.java)). Search the source for `getAccessToken`: it appears once.
- **It never sends game data before you link it.** History walks, scans and uploads all check `Link.linked()` first. Before linking it only checks for updates and starts the link.
- **It never reads chat it did not ask for.** The chat hook returns without reading a line unless the mod is waiting for an answer to its own command or your click ([`ChatGate`](../src/main/java/gg/ssc/capture/ChatGate.java)). Private messages and public chat are never read or sent.
- **It never runs commands on its own except `/csn history` and `/csn clear`.** It runs those for your own sales history after you join. The banking commands (`/la deposit`, `/la withdraw`, `/pay`) run only when you press a Banking button and confirm. Search the source for `sendCommand`: those are all of them.
- **It never clears your history before SSC has it.** `/csn clear` runs only after SSC confirms it booked the walk.
- **It never touches your inventory.** It reads the slots of your own registered shop chests when you close them, and nothing else.
- **It never takes a screenshot** except the deposit proof you trigger yourself.
- **It never sends your position.** It sends shop sign positions you click, and nothing about where you are standing.
- **It never talks to any server except SSC and, while linking, Mojang.**
- **It never runs a background thread except `ssc-io`** and, while the in-game browser downloads, `ssc-chromium-download`. The only extra software it loads is that browser.
- **It never ships developer tools.** `src/dev` holds a recorder and a screen preview for development. They load only in a dev client, and the release build fails if the jar contains them.
