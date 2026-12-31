# Performance budget

Every release stays inside this budget:

- under 2 MB of heap kept,
- one background thread (`ssc-io`),
- no work per tick or frame while nothing SSC is on screen,
- under 0.1 ms per frame with 200 chest outlines in view,
- SSC's own part of the jar under 330 KB,
- no FPS change you can measure,
- for block screens, one small request every 10 seconds while another player is in view, and more only while you have or watch one.

The mod uses only what Minecraft and Fabric API already ship (Gson, fastutil). No Kotlin, no extra libraries. Network calls use the JDK's blocking `HttpURLConnection` on the `ssc-io` thread, because `java.net.http.HttpClient` starts threads of its own.

## Building and the dev client

The code targets Minecraft 26.3 with Java 25. Minecraft 26.x ships unobfuscated, so the code uses Mojang's names and there are no mappings. With `JAVA_HOME` pointing at a JDK 25:

- `./gradlew build` builds `build/libs/ssc-<version>.jar` and fails if SSC's own part of it is over 330 KB.
- `./gradlew runClient` starts a dev client with the mod. It talks to the live SSC API unless you set `"apiUrl": "http://localhost:3000"` in `run/config/ssc.json`.

The tools in `src/dev` (`Recorder`, `Preview`) load only in `runClient`. The release build checks that the jar contains nothing from `gg/ssc/dev`.

## Release check

Before a jar goes out:

1. Run `./gradlew build`. It prints the size and fails over 330 KB.
2. Run `jar tf build/libs/ssc-<version>.jar | grep gg/ssc/dev`. It must print nothing.

The rest needs a real game. Install the release jar (not `runClient`), Fabric API and the spark mod for 26.3 in a normal client. Spark's client commands start with `/sparkc`. Each profiler run ends with a link to spark's viewer.

3. Threads. Join the server, open SSC once, then run `/sparkc profiler start --thread *` and `/sparkc profiler stop` a minute later. The only new thread from SSC is `ssc-io`, once the in-game browser has downloaded.
4. Idle cost. Stand somewhere with no outlines, no waypoint, no toast and no SSC screen. Run `/sparkc profiler start --thread *`, wait 60 s, then `/sparkc profiler stop`. Search the viewer for `gg.ssc`. It should show close to nothing.
5. Outlines. Set `"testOutlines": true` in `config/ssc.json` and restart the game. Every shop sign on a container then shows as a due chest. Stand in a market until about 200 are in view, and set a waypoint from SSC.
6. Frame cost. There, run `/sparkc profiler start --thread *` for 60 s, then `/sparkc profiler stop`. Note the FPS from F3 at the same time. In the viewer, add up the time of the `gg.ssc` methods under `Render thread`. Divide that by (seconds sampled x FPS) to get ms per frame. It must be under 0.1 ms.
7. Allocations. Repeat step 6 with `/sparkc profiler start --alloc`. No `gg.ssc` method should allocate per frame or per tick.
8. FPS. In the same spot and view, read the F3 FPS for 30 s with the mod and again with the jar removed. There should be no difference you can measure.
9. Heap. Budget: under 2 MB with 500 registered chests. With an account whose locations hold about 500 chests, join, walk past them, then run `/sparkc heapdump`. Open the `.hprof` in Eclipse MAT, open the dominator tree, group it by package and read the retained heap of `gg.ssc`.
10. Set `"testOutlines"` back to `false`. Put the numbers in the release commit message.
