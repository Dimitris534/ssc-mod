# What the mod reads

The mod reads only these things, and only at these moments. Everything else in the game passes it by.

## Chat

The mod has one chat hook, [`ChatGate`](../src/main/java/gg/ssc/capture/ChatGate.java). While the mod is not waiting for an answer, the hook returns at once without reading the line. It waits for an answer in three cases:

| While                                                        | It reads                                                                                                           | Code                                                              |
| ------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------- |
| It walks your sales history (`/csn history`, after you join) | Lines shaped like a ChestShop history entry (`+ Steve bought 64 Diamond (+640 Coins)`) and the `Page 1 / 3` footer | [`HistoryWalk`](../src/main/java/gg/ssc/capture/HistoryWalk.java) |
| You clicked a shop container, or ran `/shopinfo`             | ChestShop's `Shop Information` reply: the item, owner and buy and sell price lines                                 | [`ShopScan`](../src/main/java/gg/ssc/capture/ShopScan.java)       |
| You pressed a Banking button that runs a command             | The one answer that command can get (`You paid ...`, `MapClaims » You put ...`), for at most 10 seconds            | [`BankRun`](../src/main/java/gg/ssc/capture/BankRun.java)         |

Lines it uses are hidden from your chat so your screen does not fill with history pages. A banking deposit's answer stays visible, because the deposit's screenshot shows it. So does the answer to a `/shopinfo` you ran yourself. Any line that does not match goes to your chat untouched and is never stored or sent.

## Clicks

[`ShopScan`](../src/main/java/gg/ssc/capture/ShopScan.java) gets every left and right click on a block. It looks for a ChestShop sign on the clicked container. With no shop sign, or while you are not linked, it lets the click through and does nothing else. A click on the sign itself always goes through untouched, because that is how you buy and sell.

The one click it can stop is Ctrl + left click on a registered chest while you are in register mode, which removes that chest from your SSC location.

## The `/shopinfo` command

When you send a command, the mod checks whether it is ChestShop's `/shopinfo` (or its short forms `/sinfo` and `/shop`). If it is, the mod notes which shop you are looking at, so it can read the answer. It ignores every other command, and it never sends `/shopinfo` itself. In register mode, a left click on your own shop opens the chat with `/shopinfo` filled in, and you press Enter to send it.

## Chest contents

When you, as an owner or manager, right-click one of your own registered shop chests, [`ChestOpen`](../src/main/java/gg/ssc/capture/ChestOpen.java) reads that chest's slots when you close it: each slot's item name, count and stack size. SSC uses this to work out how much the chest can hold. It never reads chests that are not your registered shops, and it never reads your own inventory.

## Your game session

- Your Minecraft name and UUID, to link the mod to your SSC account and to keep one link per account if you play alts.
- The address of the server you joined, so SSC shows the shops on that server.
- Nearby signs, to draw outlines on registered chests and find the container a sign belongs to.

## Files

- `config/ssc.json`: your settings and one link token per linked Minecraft account.
- `config/ssc/spool.jsonl`: events waiting to be sent. An event leaves the file once SSC confirms it got it.
