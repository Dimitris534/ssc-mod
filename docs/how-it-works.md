# How the mod works

## Linking

1. Press I or type `/ssc`. While the mod is not linked, this shows a short link code.
2. On the SSC website, open Account, press Link account and enter the code.
3. The mod gets a link token and saves it outside the game folder ([where, and how it is protected](what-it-reads.md#files)). The screen closes by itself.

One SSC account can link several Minecraft accounts: alts, or a company's shop account. Each link is one Minecraft UUID. Removing it on the website stops that account's uploads.

To prove you play the account, the mod asks Mojang to confirm it, the same way a server checks you when you join. See [what it sends](what-it-sends.md#linking).

## Sales history

Thirty seconds after you join, if you are linked, the mod runs `/csn history` page by page and reads each sale line ([`HistoryWalk`](../src/main/java/gg/ssc/capture/HistoryWalk.java)). The lines are hidden from your chat. When it has every page and SSC confirms it booked them, it runs `/csn clear`, so the next walk only holds new sales. SSC drops duplicates, so a walk that runs twice never books a sale twice.

ChestShop words every line from the customer's side: `bought` means your shop sold, `sold you` means your shop bought.

## Shop scans

Sales show what moved. A scan shows what is in the chest right now, including a restock from your own inventory, which is not a sale.

Click a shop's container (not its sign) and ChestShop answers with `Shop Information`. The mod reads that answer and sends it to SSC. A registered shop scanned recently shows how long until it is due again.

ChestShop only answers a click from a player who can't open the chest. Your own chest just opens, so look at it and run `/shopinfo` instead. The mod reads that answer the same way. A tag reminds you after you open one, and never on a shop you can't open.

## Registering your shops

Start it in Logistics with Register chest shops. Tags above the chests then say what to do next:

1. `1/2 Left-click me, then press Enter`. The click opens the chat with `/shopinfo` filled in, and Enter sends it. When the answer comes, the chest is registered. Someone else's shop needs only the click.
2. `2/2 Now open me once`. Open the chest and close it, so the mod can count the slots that hold other items. The tag then says `Done`.

The line above your hotbar counts how many are done and how many you still have to open. Ctrl + left click takes a registered chest out again. Press the SSC key when you have finished.

## Chest capacity

When an owner or manager closes one of their own registered shop chests, the mod reads its slots and sends them. SSC uses this to know how full the shop is, leaving out slots that hold other items.

## Special items

ChestShop only calls a profession item something like `Paper#jEM`. The mod tells SSC the item's name and picture when its shop's owner or manager closes the chest. Any linked player can do the same without a shop: hold the item and run `/iteminfo`. SSC shows the name and picture once two players sent the same, or once SSC staff approve them.

## In-game screens

Press I to open SSC. Until your Minecraft account is linked, it shows the link code. After that it opens the SSC website in game, with Logistics, Banking and Market board. While its browser is still downloading you see a progress bar, and if it can't open you see why.

## Banking

Banking shows your accounts, their history and open payment requests. Depositing or paying first shows you the exact command in the game. After you confirm, the mod runs it (`/la deposit`, `/la withdraw` or `/pay`), waits up to 10 seconds for the server's answer and reports it to SSC. A deposit also takes one screenshot with the server's reply in chat, as proof.

## The SSC website in game

The SSC key opens the SSC website inside Minecraft, in a Chromium browser. The first time you start the game with the mod, it downloads that browser from SSC's server in the background, into the `ssc/chromium` folder of your Minecraft profile. It starts before the game's window opens, the game does not wait for it, and an interrupted download continues the next time you play. The mod checks the file against a SHA-256 written into its own code before unpacking it ([`ChromiumFiles`](../src/main/java/gg/ssc/desktop/ChromiumFiles.java)). It downloads again only when a mod update brings a newer browser.

| System                                    | Download |
| ----------------------------------------- | -------- |
| Windows, 64-bit Intel or AMD              | 163 MB   |
| Linux, 64-bit Intel or AMD                | 145 MB   |
| Mac with Apple Silicon, macOS 13 or newer | 136 MB   |
| Mac with Intel, macOS 13 or newer         | 148 MB   |

Windows and Linux on ARM have no browser, so SSC can't open in game there. Scanning, outlines and trade history still work. To turn the browser off, download included, set `"desktopOff": true` in `config/ssc.json`.

## SSC Browser

SSC Browser is an app on the SSC desktop in game. It opens Google, and from there any website. Type a search or an address in its bar.

The website runs in a page of its own, apart from SSC's website. It can't reach the game, and it doesn't get your SSC sign-in. The sites you sign in to and the cookies they set are forgotten when the game closes.

Some things work differently from the browser on your computer:

- There are no tabs. A link that would open a new window opens in the same one, and a sign-in that needs a second window doesn't work.
- It can't save files, and you can't upload any.
- Videos in H.264, and sound in AAC, don't play.

On a block screen you share, players nearby see the website too.

## Discord

The Discord app opens Discord's own website on the SSC desktop. You sign in on Discord's page, and stay signed in after the game closes and when you update the mod. A new Minecraft profile asks you to sign in again. To end it, log out in Discord.

The app stays on Discord. A link to another site opens in SSC Browser. Like there, the page can't reach the game, files can't be saved or uploaded, and H.264 videos don't play. It can't use your microphone.

On a block screen you share, players nearby see Discord too, your private messages included.

[Files](what-it-reads.md#files) says where the sign-in is kept and who can read it.

## Watch together

Put up a [block screen](#block-screens), open Watch together on it and play a video. The app is YouTube's own website. Players nearby with the mod see "Right-click to watch with" and your name on the screen. When they click, their own game plays the same video at the same time as yours, with sound. They see only the video, not the rest of your screen.

You alone pause, skip and change the video, and whoever watches follows. Someone who watches can stop by right-clicking the screen again, or by walking away.

A viewer's sound follows the Jukebox/Note Blocks slider in Minecraft's sound settings, and gets quieter farther from the screen.

Some videos play for you and not for the others, because their owner allows them on YouTube only. YouTube may show ads, to you and to everyone watching.

The app stays on YouTube and Google's sign-in, and has the same limits as Discord's page. If you sign in to YouTube, the sign-in is [kept like Discord's](what-it-reads.md#files).

## Block screens

Hold Sneak and press the SSC key while you look at the side of a block, and the website appears on it. Only walls work, and each block needs a full side with nothing solid in front.

| You                                          | What happens                                                       |
| -------------------------------------------- | ------------------------------------------------------------------ |
| Right-click elsewhere on the same wall       | the screen stretches to that block                                 |
| Sneak + right-click the screen               | it gets smaller: the part from that block to the nearest edge goes |
| Right-click the screen, up to 16 blocks away | you get a cursor to use the page                                   |
| Press Esc                                    | the picture freezes and you play on                                |
| Sneak + SSC key next to the screen           | you can stretch it again                                           |
| Sneak + SSC key on the screen                | it closes                                                          |
| SSC key alone                                | the page moves back to its normal panel                            |

An outline shows the new size before you click. A screen can be any size up to 512 blocks each way. Walk along the wall to stretch it past the 16 blocks you can reach.

It also closes after 2 minutes without use, when you are more than 32 blocks from its nearest part, and when a block behind it changes. You can have one at a time.

The screen is only drawn. No block changes, and the Minecraft server is not told about it. A right-click on it stops there, so it can't open a chest or place a block.

Other players with the mod who are near see a cover with your name. Press Share in the bar at the top to show them the page live, and Stop sharing to go back to the cover. Two more buttons there set how often the picture updates, from every 5 seconds to twice a second, and its quality. Faster and sharper pictures use more internet, yours and that of everyone watching. The mod remembers what you pick. Other players can't click or type in the page. Your game draws the 8 nearest screens of other players, and only while their owner is in view and the wall is really there.

All screens disappear while the mod takes a deposit's screenshot.

## What a page can ask the mod for

A page in the in-game browser reaches the game only by asking the mod, and the mod checks the page's address as the browser reports it ([`Bridge`](../src/main/java/gg/ssc/desktop/Bridge.java)). [The access list](access-list.md) has every action.

- **SSC's website** can start a deposit or a payment, which you confirm in the game each time. It can also start Register mode, change the mod's settings, set a waypoint and show a toast.
- **Third-party apps** that SSC staff added can do what you allowed. You choose in the app's setup, then the mod asks you once more in the game and remembers that answer on your computer. If the app's permissions, commands or money limits grow later, the mod asks again before the app can do anything.
- **Websites in SSC Browser** can ask for nothing.
- **Any other website** shown inside SSC's website can ask to see your name, position and held item, or to set your waypoint. The mod asks you first.

The questions are drawn by the mod over the page, so a page can't press Allow for you.

If someone broke into the SSC website, they could still see and do what the website itself can do with your SSC account, and could ask you to confirm a deposit or a payment. They could not run other commands, read or send chat, or touch your items. Read the command in the question before you press Allow.

## Updates

Once per game session the mod asks SSC for the newest version. If yours is older, a toast says so. It never downloads or installs a mod update itself.

## Offline and failures

Events wait in `config/ssc/spool.jsonl` and go up within 10 seconds. If SSC can't be reached, they stay there and the mod tries again, waiting longer each time, up to 5 minutes. They also survive a restart. Each event has its own id, so a resend never counts twice.
