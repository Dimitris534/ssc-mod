package gg.ssc;

import gg.ssc.desktop.ChromiumFiles;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/**
 * Runs once the player clicks Play, before the game's window opens: starts the
 * desktop's browser download, so it is ready sooner. The game does not wait for it.
 * No net.minecraft class may load this early.
 */
public final class PreLaunch implements PreLaunchEntrypoint {
    @Override
    public void onPreLaunch() {
        Config.load();
        ChromiumFiles.prepare();
    }
}
