package gg.ssc.io;

import gg.ssc.SscClient;
import net.minecraft.client.Minecraft;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The mod's only thread (ADR-0023). Every HTTP call, spool write and config save
 * runs here, one at a time, so none of them need locks and the game thread never
 * waits on disk or network. Results go back to the game with {@link #toGame}.
 */
public final class Worker {
    private Worker() {}

    /** Work that may throw; a failure is logged and never kills the thread. */
    public interface Task {
        void run() throws Exception;
    }

    // Made on first use, so a player who never joins a server never starts it.
    private static final class Holder {
        static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ssc-io");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
    }

    public static void run(Task task) {
        Holder.EXEC.execute(() -> guarded(task));
    }

    public static ScheduledFuture<?> later(long ms, Task task) {
        return Holder.EXEC.schedule(() -> guarded(task), ms, TimeUnit.MILLISECONDS);
    }

    public static void toGame(Runnable task) {
        Minecraft.getInstance().execute(task);
    }

    private static void guarded(Task task) {
        try {
            task.run();
        } catch (Exception e) {
            SscClient.LOG.warn("[SSC] background task failed", e);
        }
    }
}
