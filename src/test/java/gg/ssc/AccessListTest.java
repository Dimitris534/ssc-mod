package gg.ssc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * docs/access-list.md is a promise to players, so it has to match the code (ADR-0072).
 * When this fails, the mod gained or lost access: update that page, and what-it-never-does.md
 * and what-it-reads.md if they say otherwise, in the same change.
 */
public class AccessListTest {
    /** Calls that act as the player, see their game, or leave the mod. The name in the page, then how it looks in code. */
    private static final Map<String, Pattern> CALLS = Map.ofEntries(
            // Anything that sends to the server as the player, whatever Minecraft names it.
            Map.entry("sendCommand", Pattern.compile("\\.sendCommand\\(")),
            Map.entry("sendChat", Pattern.compile("\\.sendChat\\(")),
            Map.entry("sendUnattendedCommand", Pattern.compile("\\.sendUnattendedCommand\\(")),
            Map.entry("send packet", Pattern.compile("(getConnection\\(\\)|\\bconnection)\\.send\\(")),
            Map.entry("ClientReceiveMessageEvents", Pattern.compile("ClientReceiveMessageEvents\\.\\w+\\.register")),
            Map.entry("ClientSendMessageEvents", Pattern.compile("ClientSendMessageEvents\\.\\w+\\.register")),
            Map.entry("getChat", Pattern.compile("\\.getChat\\(")),
            Map.entry("getInventory", Pattern.compile("\\.getInventory\\(")),
            Map.entry("getMainHandItem", Pattern.compile("\\.getMainHandItem\\(")),
            Map.entry("handleContainerInput", Pattern.compile("\\.handleContainerInput\\(")),
            Map.entry("useItemOn", Pattern.compile("\\.useItemOn\\(")),
            Map.entry("useItem", Pattern.compile("\\.useItem\\(")),
            Map.entry("gameMode.interact", Pattern.compile("gameMode\\.interact\\(")),
            Map.entry("gameMode.attack", Pattern.compile("gameMode\\.(attack|startDestroyBlock|continueDestroyBlock)\\(")),
            Map.entry("getAccessToken", Pattern.compile("\\.getAccessToken\\(")),
            Map.entry("takeScreenshot", Pattern.compile("\\.takeScreenshot\\(")),
            Map.entry("openConnection", Pattern.compile("\\.openConnection\\(")),
            Map.entry("HttpClient", Pattern.compile("HttpClient\\.new|new Socket\\(|\\.openStream\\(")),
            Map.entry("start a program", Pattern.compile("new ProcessBuilder|Runtime\\.getRuntime\\(\\)\\.exec")),
            Map.entry("new Thread", Pattern.compile("new Thread\\(")),
            Map.entry("getenv", Pattern.compile("System\\.getenv\\(")));

    private static final Path MAIN = Path.of("src/main/java/gg/ssc");

    @Test
    void everyCallInTheCodeIsListed() throws IOException {
        Map<String, Integer> code = new TreeMap<>();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String name = MAIN.relativize(f).toString().replace('\\', '/');
                String text = withoutComments(Files.readString(f));
                CALLS.forEach((call, look) -> {
                    int n = (int) look.matcher(text).results().count();
                    if (n > 0) code.put(call + " in " + name, n);
                });
            }
        }
        Map<String, Integer> page = new TreeMap<>();
        for (List<String> row : table("In the code")) page.put(row.get(0) + " in " + row.get(1), Integer.parseInt(row.get(2)));
        assertEquals(page, code, "docs/access-list.md, In the code");
    }

    /** The page's rows for actions and events, for the bridge's own test in gg.ssc.desktop. */
    public static Map<String, List<String>> rows(String heading) throws IOException {
        Map<String, List<String>> out = new TreeMap<>();
        for (List<String> row : table(heading)) out.put(row.get(0), row.subList(1, row.size()));
        return out;
    }

    private static List<List<String>> table(String heading) throws IOException {
        String page = Files.readString(Path.of("docs/access-list.md")).replace("\r\n", "\n");
        String section = page.substring(page.indexOf("## " + heading + "\n") + heading.length() + 4);
        int end = section.indexOf("\n## ");
        List<List<String>> rows = new ArrayList<>();
        for (String line : (end < 0 ? section : section.substring(0, end)).split("\n")) {
            if (!line.startsWith("| `")) continue;
            List<String> cells = new ArrayList<>();
            for (String cell : line.substring(1, line.lastIndexOf('|')).split("\\|")) cells.add(cell.trim().replace("`", ""));
            rows.add(cells);
        }
        return rows;
    }

    private static String withoutComments(String code) {
        Matcher m = Pattern.compile("(?s:/\\*.*?\\*/)|(?m:^\\s*//.*$)").matcher(code);
        return m.replaceAll("");
    }
}
