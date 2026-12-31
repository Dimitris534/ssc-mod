# What the mod sends

The mod's own code sends to one place: the SSC API over HTTPS, at the address in `apiUrl` in `config/ssc.json`. All requests go through [`Api`](../src/main/java/gg/ssc/io/Api.java), apart from the update check in [`UpdateCheck`](../src/main/java/gg/ssc/io/UpdateCheck.java). Every request runs on the mod's one background thread, `ssc-io`.

Once linked, each request carries `Authorization: Bearer <token>`, the link token SSC gave the mod. Removing the link on the SSC website stops the uploads at once: the mod gets a 401 and stops. [What it reads](what-it-reads.md#files) says where the token is kept.

Requests about [block screens](#block-screens) go straight to `home-pc.tailbac3d7.ts.net`, the SSC server behind that address, because they repeat every few seconds. If you changed `apiUrl`, they go there instead.

The in-game browser's files come from `home-pc.tailbac3d7.ts.net`, SSC's own server, with no token or player details in the request (see [how it works](how-it-works.md#the-ssc-website-in-game)).

The only other server the mod contacts is Mojang's session server, once, while linking (see [Linking](#linking)).

## Before you link

| Request                | Sends                             | When                                                   |
| ---------------------- | --------------------------------- | ------------------------------------------------------ |
| `GET /api/mod/latest`  | nothing                           | once per game session, to see if a newer jar is out    |
| `GET /mod/servers`     | nothing                           | when the game starts, for the servers the mod works on |
| `POST /mod/link/start` | your Minecraft name and UUID      | you open the link screen                               |
| `POST /mod/link/poll`  | the device code from `link/start` | every few seconds while the link screen waits          |

```json
{ "mcName": "Steve", "mcUuid": "8667ba71-b85a-4004-af54-457a9734eed7" }
```

## Linking

`link/start` answers with a short code to show you and a random `serverId`. The mod then calls Mojang's `joinServer` with that `serverId`, exactly as the game does when you join any online-mode server ([`Link.java`](../src/main/java/gg/ssc/link/Link.java)). Mojang then lets SSC check that this client really plays that account. Your access token goes only to Mojang, inside that call, and never to SSC.

## Events: `POST /mod/events`

Sales and scans go up as events, at most 500 per request. Every event has:

| Field      | Value                                         |
| ---------- | --------------------------------------------- |
| `id`       | a random UUID, so a resend counts once        |
| `kind`     | one of the kinds below                        |
| `raw`      | the chat lines or slot list as read, unparsed |
| `clientTs` | your PC's time when it was read               |

SSC parses `raw` on its side, so a ChestShop wording change is fixed there without a new jar.

Values in the examples below are made up. The `raw` text is whatever the server printed.

### `csn_history`: one sales line

Sent for each line of your `/csn history` the mod reads after you join.

```json
{
	"id": "…",
	"kind": "csn_history",
	"raw": "+ Alex bought 64 Diamond (+640 Coins)",
	"clientTs": "2026-12-15T18:04:11Z",
	"runId": "…",
	"page": 1
}
```

### `csn_done`: the end of a history walk

```json
{ "id": "…", "kind": "csn_done", "raw": "", "clientTs": "…", "runId": "…" }
```

SSC answers how many sales it booked. Only after that answer does the mod run `/csn clear`, then tell SSC with `POST /mod/csn/cleared {"runId": "…"}`. If the upload fails, nothing is cleared.

### `shop_info`: one shop scan

Sent when a shop's `Shop Information` arrives after you click its container, or after you run `/shopinfo` while looking at it.

```json
{
	"id": "…",
	"kind": "shop_info",
	"raw": "Shop Information:\nOwner: Steve\nStock: 128\nItem: Diamond\nBuy 64 for 700 Coins\nSell 64 for 600 Coins",
	"clientTs": "…",
	"x": 120,
	"y": 64,
	"z": -340,
	"dim": "overworld",
	"scanId": "…",
	"slots": 54,
	"stack": 64
}
```

`x`, `y`, `z` and `dim` (`overworld`, `nether` or `end`) are the shop sign's position. `slots` is the container's size and `stack` the item's stack size. In register mode it also carries `registerTo`, the SSC location you picked.

### `scan_done`: the end of a scan session

```json
{ "id": "…", "kind": "scan_done", "raw": "", "clientTs": "…", "scanId": "…" }
```

### `chest_slots`: what is in one of your shop chests

Sent when an owner or manager closes one of their own registered shop chests.

```json
{
	"id": "…",
	"kind": "chest_slots",
	"raw": "{\"size\":54,\"slots\":[[\"Diamond\",64,64],[\"Diamond\",10,64]]}",
	"clientTs": "…",
	"x": 120,
	"y": 64,
	"z": -340,
	"dim": "overworld"
}
```

An item ChestShop gives a code, such as `Potion#jKD`, goes under that name when the shop was scanned in the same session.

### `item_look`: how a special item looks

Sent after `chest_slots` for the items with extra data in that chest, and when you run `/iteminfo` with such an item in your hand. The same look is sent once per game session.

```json
{
	"id": "…",
	"kind": "item_look",
	"raw": "{\"label\":\"Paper\",\"name\":\"Washed Peridot\",\"typed\":false,\"item\":\"Paper#jEM\",\"picture\":{\"w\":16,\"h\":16,\"data\":\"…\"}}",
	"clientTs": "…"
}
```

`name` is the name on the item, and `typed` says whether it looks typed in an anvil. SSC doesn't use typed names, but one is sent when the item also has a picture. `picture` holds the pixels of the item's texture in the server's resource pack. Items that look like any other of their kind, 3D models and pictures over 64 pixels a side have none.

`item` is the code `/iteminfo` printed. From a chest there is none, and the event has the shop sign's `x`, `y`, `z` and `dim` instead.

## Reading SSC data

These only fetch from SSC. `host` is the address of the server you joined.

| Request                  | For                                                                          |
| ------------------------ | ---------------------------------------------------------------------------- |
| `GET /mod/chests?host=…` | the registered chests to outline, and which ones are due a scan              |
| `GET /mod/look`          | your SSC colours, so the screens match the website                           |
| `GET /mod/bank?host=…`   | your Banking accounts and vaults, before a deposit                           |
| `GET /mod/bridge-grants` | what each third-party app on your desktop may do, when the SSC desktop opens |

## Sent without a button

| Request                  | Sends                                                     | When                                             |
| ------------------------ | --------------------------------------------------------- | ------------------------------------------------ |
| `POST /mod/registry`     | the game's list of item names, nothing about you          | once per game session, after you join            |
| `POST /mod/link/replace` | only the link token, to get a new one                     | once, if yours came from a mod older than 0.3.10 |
| `POST /mod/app-spend`    | the third-party app's address, the command and the amount | an app ran a command that moves money            |

## Block screens

A block screen is the SSC website on the side of a block, which you put up with Sneak and the SSC key. Other players with the mod can see it, so SSC has to know where it is. While your screen is up and another player is within 48 blocks of it, the mod sends `PUT /mod/wall` every 5 seconds:

```json
{
	"dim": "overworld",
	"x": 120,
	"y": 70,
	"z": -340,
	"face": "south",
	"height": 3,
	"width": 6,
	"shared": false,
	"every": 2000,
	"near": ["8667ba71-b85a-4004-af54-457a9734eed7"]
}
```

`x`, `y` and `z` are the screen's top left block. `every` is how often you chose to update a shared picture, in milliseconds. `near` has the UUIDs of the players your game sees near it, at most 100. SSC tells only those players about your screen, along with your Minecraft name. With nobody near, nothing is sent.

While you play a video in Watch together on it, `watch` is added, and a change goes out at once:

```json
"watch": { "video": "aqz-KE-bpKQ", "at": 31.9, "playing": true }
```

`video` is the YouTube video's id and `at` is how many seconds in you are. The players near your screen get these too, whether or not you pressed Share.

| Request                               | Sends                                                          | When                                                                                                                    |
| ------------------------------------- | -------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------- |
| `PUT /mod/wall`                       | the fields above                                               | every 5 seconds while your screen is up and someone is near it                                                          |
| `PUT /mod/wall/tiles`                 | the parts of the page that changed, as JPEG                    | only after you press Share and while someone near looks at it, as often as you chose                                    |
| `DELETE /mod/wall`                    | only the link token                                            | your screen closes, or the last player near it leaves                                                                   |
| `GET /mod/walls`                      | only the link token                                            | every 10 seconds while another player is in view                                                                        |
| `GET /mod/walls/<id>/watch`           | the screen's id                                                | once a second while you watch a video on it with others                                                                 |
| `GET /mod/walls/<id>/tiles?since=<n>` | the screen's id and the number of the picture you already have | while you look at a screen someone shares, as often as its owner chose; every 2 seconds at most for all but the nearest |

The bar at the top of your screen sets how often a shared picture updates (every 5, 2, 1 or 0.5 seconds, 2 at first) and its quality (360, 480 or 720 pixels high, 480 at first).

Until you press Share, others see a cover with the SSC logo and your name. Every new screen starts unshared. A shared picture is the page as you see it, so if Banking is open, your balances are in it.

SSC keeps all of this in memory, never on disk. The picture goes when you stop sharing, and the rest when the screen closes. If your game stops sending, both are gone after 15 seconds.

## Actions you start

Each of these happens only when you do what the last column says.

| Request                              | Sends                                                                                     | After                                        |
| ------------------------------------ | ----------------------------------------------------------------------------------------- | -------------------------------------------- |
| `POST /mod/desktop/code`             | only the link token                                                                       | you open SSC in game                         |
| `POST /mod/chests/remove`            | `dim`, `x`, `y`, `z` of the chest                                                         | Ctrl + left click in register mode           |
| `POST /mod/bank/deposits`            | `org`, `account`, `host`, the server's reply line, a random `clientRef`, and a screenshot | you confirm a deposit in game                |
| `POST /mod/bank/<org>/requests/paid` | the player paid, the total, and the server's reply lines                                  | you confirm paying a payment request in game |
| `POST /mod/grant-mode`               | the third-party app's address                                                             | you press Allow all for an app               |

`desktop/code` answers with a one-time code. The in-game browser trades it for a sign-in to the SSC website, which the browser forgets when the game closes. From there the website sends what any visit to it sends.

A website you visit in SSC Browser gets what it gets from any browser, such as your IP address, and so does Discord in the Discord app. The mod doesn't tell SSC which sites you visit or what you do in Discord. If you share a block screen with a website, Discord or YouTube on it, the pictures of it go through SSC to the players nearby. A video in Watch together comes from YouTube, which gets the IP address of everyone who watches it.

The deposit screenshot is the only picture the mod takes of your game. It is your game view at that moment, with chat showing the server's deposit reply, at most 1280 pixels wide, as JPEG ([`Proof`](../src/main/java/gg/ssc/capture/Proof.java)). Banking staff use it as proof of the deposit.
