# Access list

Every place in the mod's code that can run a command, see chat, touch items or the world, use your Minecraft login, or reach the network or your computer. The build fails when the code and these tables differ ([`AccessListTest`](../src/test/java/gg/ssc/AccessListTest.java)), so new access can't ship without a line here.

## In the code

| Call                         | File                         | Times | What for                                                                                                 |
| ---------------------------- | ---------------------------- | ----- | -------------------------------------------------------------------------------------------------------- |
| `sendCommand`                | `capture/HistoryWalk.java`   | 2     | `/csn history` after you join, and `/csn clear` once SSC booked the sales                                |
| `sendCommand`                | `capture/BankRun.java`       | 1     | the `/la` or `/pay` command of a Banking button, after you confirm it in the game                        |
| `sendCommand`                | `desktop/AppCommands.java`   | 2     | a third-party app's command that fits a form SSC staff approved, one at a time or as a list you approved |
| `ClientReceiveMessageEvents` | `SscClient.java`             | 1     | passes server messages to `ChatGate`, which reads only the answers it waits for                          |
| `ClientSendMessageEvents`    | `SscClient.java`             | 1     | notices when you run `/shopinfo` or `/iteminfo`                                                          |
| `getInventory`               | `desktop/AppActions.java`    | 4     | a third-party app reads your items or picks a hotbar slot                                                |
| `getInventory`               | `desktop/AppEvents.java`     | 1     | tells a third-party app that your items changed                                                          |
| `getMainHandItem`            | `capture/ItemAsk.java`       | 1     | the item you hold when you run `/iteminfo`                                                               |
| `getMainHandItem`            | `desktop/Bridge.java`        | 1     | a third-party app reads the item you hold                                                                |
| `handleContainerInput`       | `desktop/AppActions.java`    | 4     | a third-party app clicks in an open menu or moves a stack                                                |
| `useItemOn`                  | `desktop/AppActions.java`    | 1     | a third-party app clicks a block within 4.5 blocks                                                       |
| `gameMode.interact`          | `desktop/AppActions.java`    | 1     | a third-party app clicks a character within 4.5 blocks                                                   |
| `getAccessToken`             | `link/Link.java`             | 1     | proves to Mojang that you play this account, while linking                                               |
| `takeScreenshot`             | `capture/Proof.java`         | 1     | the proof of a deposit you confirmed                                                                     |
| `openConnection`             | `io/Api.java`                | 1     | requests to SSC                                                                                          |
| `openConnection`             | `io/UpdateCheck.java`        | 1     | asks SSC for the newest version                                                                          |
| `new Thread`                 | `io/Worker.java`             | 1     | `ssc-io`, the mod's background thread                                                                    |
| `new Thread`                 | `desktop/ChromiumFiles.java` | 1     | `ssc-chromium-download`, while the browser downloads                                                     |
| `getenv`                     | `Tokens.java`                | 2     | finds your computer account's data folder                                                                |

The in-game browser is separate software in [`mcef/`](../mcef). It opens SSC's website, the third-party apps you open in it, the websites you visit in SSC Browser, Discord, and YouTube in Watch together.

## What a web page can ask the mod for

A page is SSC's own website, or a third-party app that SSC staff added. "SSC" says whether SSC's own page may use it. A third-party app needs the permission in the last column, and you have to allow the app in the game first. No page can read chat or send it.

| Action              | SSC           | Third-party apps |
| ------------------- | ------------- | ---------------- |
| `player.get`        | no            | `you.read`       |
| `hand.get`          | no            | `you.read`       |
| `inventory.get`     | no            | `you.read`       |
| `scoreboard.get`    | no            | `you.read`       |
| `tablist.get`       | no            | `you.read`       |
| `nearby.get`        | no            | `you.read`       |
| `sign.get`          | no            | `you.read`       |
| `waypoint.set`      | yes           | `world.show`     |
| `waypoint.clear`    | no            | `world.show`     |
| `outline.show`      | no            | `world.show`     |
| `outline.clear`     | no            | `world.show`     |
| `toast.show`        | yes           | `world.show`     |
| `hud.text`          | no            | `world.show`     |
| `menu.get`          | no            | `menus.act`      |
| `menu.click`        | no            | `menus.act`      |
| `menu.close`        | no            | `menus.act`      |
| `inventory.move`    | no            | `menus.act`      |
| `hotbar.select`     | no            | `menus.act`      |
| `desktop.stepAside` | no            | `world.act`      |
| `desktop.return`    | no            | `world.act`      |
| `block.use`         | no            | `world.act`      |
| `entity.use`        | no            | `world.act`      |
| `look.at`           | no            | `world.act`      |
| `command.run`       | no            | `commands.run`   |
| `commands.plan`     | no            | `commands.run`   |
| `bank.deposit`      | yes, asks you | never            |
| `bank.pay`          | yes, asks you | never            |
| `register.start`    | yes           | never            |
| `register.stop`     | yes           | never            |
| `register.status`   | yes           | never            |
| `settings.get`      | yes           | never            |
| `settings.set`      | yes           | never            |
| `grants.refresh`    | yes           | never            |
| `browser.status`    | yes           | never            |
| `browser.open`      | yes           | never            |
| `browser.place`     | yes           | never            |
| `browser.go`        | yes           | never            |
| `browser.close`     | yes           | never            |

## What a web page can listen for

| Event               | SSC | Third-party apps |
| ------------------- | --- | ---------------- |
| `position`          | no  | `you.read`       |
| `inventory.changed` | no  | `you.read`       |
| `menu.opened`       | no  | `menus.act`      |
| `menu.changed`      | no  | `menus.act`      |
| `menu.closed`       | no  | `menus.act`      |
| `desktop.returned`  | no  | `world.act`      |
| `app.setup`         | yes | never            |

Any other website shown inside SSC's website can ask only for `player.get`, `hand.get`, `waypoint.set` and `waypoint.clear`, and each kind only after you allow that site.

SSC's page is also told the address, title and loading state of the website in SSC Browser, Discord's page and YouTube's page. Third-party apps are not.

Websites in SSC Browser, Discord and YouTube can ask for nothing. They open in separate pages that the mod gives no way to ask ([`McefWebPage`](../mcef/src/main/java/gg/ssc/mcef/McefWebPage.java)).
