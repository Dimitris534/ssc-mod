# What the mod sends

The mod talks to one server: the SSC API over HTTPS, at the address in `apiUrl` in `config/ssc.json`. All requests go through [`Api.call`](../src/main/java/gg/ssc/io/Api.java), apart from the update check in [`UpdateCheck`](../src/main/java/gg/ssc/io/UpdateCheck.java). Every request runs on the mod's one background thread, `ssc-io`.

Once linked, each request carries `Authorization: Bearer <token>`, the link token SSC gave the mod. Removing the link on the SSC website stops the uploads at once: the mod gets a 401 and stops.

The in-game browser's files come from `home-pc.tailbac3d7.ts.net`, SSC's own server, with no token or player details in the request (see [how it works](how-it-works.md#the-ssc-website-in-game)).

The only other server the mod contacts is Mojang's session server, once, while linking (see [Linking](#linking)).

## Before you link

| Request                | Sends                             | When                                                |
| ---------------------- | --------------------------------- | --------------------------------------------------- |
| `GET /api/mod/latest`  | nothing                           | once per game session, to see if a newer jar is out |
| `POST /mod/link/start` | your Minecraft name and UUID      | you open the link screen                            |
| `POST /mod/link/poll`  | the device code from `link/start` | every few seconds while the link screen waits       |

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

## Reading SSC data

These only fetch from SSC. `host` is the address of the server you joined.

| Request                                    | For                                                             |
| ------------------------------------------ | --------------------------------------------------------------- |
| `GET /mod/chests?host=…`                   | the registered chests to outline, and which ones are due a scan |
| `GET /mod/locations?host=…`                | your Logistics locations                                        |
| `GET /mod/locations/<id>/chests?host=…`    | one location's chests and stock                                 |
| `GET /mod/market?host=…`                   | the Market board                                                |
| `GET /mod/look`                            | your SSC colours, so the screens match the website              |
| `GET /mod/bank?host=…`                     | your Banking accounts                                           |
| `GET /mod/bank/<org>/accounts/<id>/ledger` | one account's history                                           |
| `GET /mod/bank/<org>/requests`             | open payment requests                                           |

## Actions you start

Each of these happens only when you press its button.

| Request                              | Sends                                                                                     | After                              |
| ------------------------------------ | ----------------------------------------------------------------------------------------- | ---------------------------------- |
| `POST /mod/chests/remove`            | `dim`, `x`, `y`, `z` of the chest                                                         | Ctrl + left click in register mode |
| `POST /mod/bank/withdrawals`         | `org`, `account`, `amount`                                                                | you ask to withdraw                |
| `POST /mod/bank/deposits`            | `org`, `account`, `host`, the server's reply line, a random `clientRef`, and a screenshot | you deposit in game                |
| `POST /mod/bank/<org>/requests/paid` | the player paid, the total, and the server's reply lines                                  | you pay a payment request in game  |

The deposit screenshot is the only image the mod ever takes. It is your game view at that moment, with chat showing the server's deposit reply, at most 1280 pixels wide, as JPEG ([`Proof`](../src/main/java/gg/ssc/capture/Proof.java)). Banking staff use it as proof of the deposit.
