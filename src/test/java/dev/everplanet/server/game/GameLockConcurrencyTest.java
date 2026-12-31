package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.character.Buddymons;
import dev.everplanet.server.character.CardBook;
import dev.everplanet.server.character.CharacterSave;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.ClientConnection;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.MessageNames;
import dev.everplanet.server.session.ServerContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * REVIEW 26.1: the server-wide game lock (ActiveCharacter.lock) against the autosave / stop save. Two connections
 * without sockets (their scheduler is used directly, run() is not called) stand for the WORLD and the GAME connection.
 * Deterministic: waits are latches and {@link ReentrantLock#hasQueuedThread}, never sleeps.
 */
class GameLockConcurrencyTest {

    private static final long WAIT_S = 10;

    @TempDir
    Path saves;
    private GameServer server;
    private ServerContext ctx;
    private ActiveCharacter ac;
    private PlayerCharacter pc;
    private ReentrantLock lock;
    private ClientConnection conn;
    private ClientConnection conn2;
    private final List<LogRecord> warnings = new CopyOnWriteArrayList<>();
    private final Handler recorder = new Handler() {
        @Override
        public void publish(LogRecord r) {
            if (r.getLevel().intValue() >= Level.WARNING.intValue()) {
                warnings.add(r);
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };
    private final Logger acLog = Logger.getLogger(ActiveCharacter.class.getName());

    @BeforeEach
    void up() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);       // skips without the reference project
        b.game.save = true;                                       // real files (in the temp folder)
        b.game.autosaveSeconds = 0;                               // the tests call the autosave themselves
        server = GameServer.start(b.build());
        ctx = server.context();
        ac = ctx.character();
        pc = ac.get();
        lock = ctx.gameLock();
        MessageDispatcher d = new MessageDispatcher().freeze();
        MessageNames n = MessageNames.of(Set.of());
        conn = new ClientConnection(new Socket(), ctx, d, n);
        conn2 = new ClientConnection(new Socket(), ctx, d, n);
        acLog.addHandler(recorder);
    }

    @AfterEach
    void down() throws Exception {
        acLog.removeHandler(recorder);
        if (conn != null) {
            stop(conn);
            stop(conn2);
            server.close();
        }
    }

    /** ends a socketless connection like a lost client: run() fails on the unconnected socket and closes the session. */
    private static void stop(ClientConnection c) throws InterruptedException {
        Thread t = Thread.ofVirtual().start(c);
        t.join(TimeUnit.SECONDS.toMillis(WAIT_S));
    }

    private static void awaitQueued(ReentrantLock l, Thread t) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_S);
        while (!l.hasQueuedThread(t)) {
            assertTrue(System.nanoTime() < end, "thread never waited for the game lock");
            assertTrue(t.isAlive(), "thread ended without waiting for the game lock");
            Thread.onSpinWait();
        }
    }

    private static void await(CountDownLatch l) throws InterruptedException {
        assertTrue(l.await(WAIT_S, TimeUnit.SECONDS), "timed out");
    }

    private static void awaitUninterruptibly(CountDownLatch l) {
        try {
            assertTrue(l.await(WAIT_S, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private void join(Thread t) throws InterruptedException {
        t.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(t.isAlive(), t.getName() + " did not end");
    }

    private List<String> saveFailures() {
        List<String> out = new ArrayList<>();
        for (LogRecord r : warnings) {
            if (r.getMessage().startsWith("SAVE FAILED")) {
                out.add(r.getMessage() + (r.getThrown() != null ? " " + r.getThrown() : ""));
            }
        }
        return out;
    }

    /** a game task stopped in the middle of a two-step change (cash spent, cash box not yet given). */
    private CountDownLatch halfChange(CountDownLatch inside, AtomicReference<Throwable> err) {
        CountDownLatch go = new CountDownLatch(1);
        conn.execute(() -> {
            try {
                assertTrue(pc.wallet().spendCash(100));
                inside.countDown();
                awaitUninterruptibly(go);
                pc.wallet().addBox(1, 100, List.of(203010001L));
            } catch (Throwable t) {
                err.set(t);
            }
        });
        return go;
    }

    private void assertBothSteps(CharacterSave s, long cash0, int boxes0) {
        assertNotNull(s, "no save file");
        assertEquals(cash0 - 100, s.cash, "cash step missing");
        assertEquals(boxes0 + 1, s.cashBoxes.size(), "cash box step missing");
    }

    @Test
    void autosaveWaitsForTheRunningTaskAndSavesBothSteps() throws Exception {
        pc.wallet().setCash(1000);
        long cash0 = pc.wallet().cash();
        int boxes0 = pc.wallet().boxes().size();
        CountDownLatch inside = new CountDownLatch(1);
        AtomicReference<Throwable> err = new AtomicReference<>();
        CountDownLatch go = halfChange(inside, err);
        await(inside);
        AtomicReference<Boolean> saved = new AtomicReference<>();
        Thread saver = Thread.ofPlatform().name("test-autosave").start(() -> {
            try {
                saved.set(ac.autosave());
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        awaitQueued(lock, saver);                     // the half change blocks the snapshot
        assertNull(ac.store().read(pc.charId()), "nothing may be written while the task runs");
        go.countDown();
        join(saver);
        assertNull(err.get());
        assertEquals(Boolean.TRUE, saved.get());
        assertBothSteps(ac.store().read(pc.charId()), cash0, boxes0);
        assertFalse(lock.isLocked());
        assertTrue(saveFailures().isEmpty(), saveFailures().toString());
    }

    @Test
    void autosaveIsInterruptibleWhileItWaits() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        AtomicReference<Throwable> err = new AtomicReference<>();
        pc.wallet().setCash(1000);
        CountDownLatch go = halfChange(inside, err);
        await(inside);
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread saver = Thread.ofPlatform().start(() -> {
            try {
                ac.autosave();
            } catch (InterruptedException e) {
                interrupted.set(true);
            }
        });
        awaitQueued(lock, saver);
        saver.interrupt();                             // autosave.shutdownNow() at server stop
        join(saver);
        assertTrue(interrupted.get());
        go.countDown();
        assertNull(ac.store().read(pc.charId()));
    }

    @Test
    void serverStopWaitsForTheRunningTask() throws Exception {
        pc.wallet().setCash(1000);
        long cash0 = pc.wallet().cash();
        int boxes0 = pc.wallet().boxes().size();
        CountDownLatch inside = new CountDownLatch(1);
        AtomicReference<Throwable> err = new AtomicReference<>();
        CountDownLatch go = halfChange(inside, err);
        await(inside);
        AtomicReference<Throwable> closeErr = new AtomicReference<>();
        Thread stopper = Thread.ofPlatform().name("test-stop").start(() -> {
            try {
                server.close();
            } catch (Throwable t) {
                closeErr.set(t);
            }
        });
        awaitQueued(lock, stopper);                    // GameServer.close -> saveFinal waits (at most 3 s) for the task
        go.countDown();
        join(stopper);
        assertNull(closeErr.get());
        assertNull(err.get());
        assertBothSteps(ac.store().read(pc.charId()), cash0, boxes0);
        assertTrue(warnings.stream().noneMatch(r -> r.getMessage().startsWith("SAVE SKIPPED")));
    }

    @Test
    void stopSaveIsSkippedWhenTheTaskDoesNotEnd() throws Exception {
        assertTrue(ac.save("base"));
        Path file = ac.store().path(pc.charId());
        byte[] before = Files.readAllBytes(file);
        pc.wallet().setCash(1000);
        CountDownLatch inside = new CountDownLatch(1);
        AtomicReference<Throwable> err = new AtomicReference<>();
        CountDownLatch go = halfChange(inside, err);
        await(inside);
        assertFalse(ac.saveFinal("test stop", Duration.ofMillis(100)));
        assertArrayEquals(before, Files.readAllBytes(file), "the half change must not reach the file");
        assertTrue(warnings.stream().anyMatch(r -> r.getMessage().startsWith("SAVE SKIPPED (test stop)")), warnings.toString());
        go.countDown();
        assertTrue(lock.tryLock(WAIT_S, TimeUnit.SECONDS), "the task never released the game lock");
        lock.unlock();
        assertNull(err.get());
    }

    @Test
    void saveAndRenameInsideATaskAreReentrant() throws Exception {
        String newName = pc.name() + "x";
        CompletableFuture<int[]> f = new CompletableFuture<>();
        conn.execute(() -> {
            try {
                int h0 = lock.getHoldCount();
                boolean saved = ac.save("in task");
                long renamed = ac.rename(pc.charId(), newName);
                ac.switchTo(pc.charId());                // same character: save + reload under the lock
                f.complete(new int[] {h0, lock.getHoldCount(), saved ? 1 : 0, (int) renamed});
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        int[] r = f.get(WAIT_S, TimeUnit.SECONDS);
        assertEquals(1, r[0], "a task holds the lock once");
        assertEquals(1, r[1], "save / rename / switchTo give back their own holds");
        assertEquals(1, r[2]);
        assertEquals(0, r[3]);
        assertTrue(lock.tryLock(WAIT_S, TimeUnit.SECONDS), "released after the task");
        lock.unlock();
        assertEquals(newName, ac.store().read(pc.charId()).name);
        assertEquals(newName, ac.get().name(), "switchTo reloaded the renamed character");
    }

    @Test
    void everyKindOfTaskRunsUnderTheLock() throws Exception {
        CountDownLatch done = new CountDownLatch(4);
        List<String> held = new CopyOnWriteArrayList<>();
        AtomicBoolean firstRun = new AtomicBoolean(true);
        Runnable check = () -> held.add(Thread.currentThread().getName() + ":" + lock.isHeldByCurrentThread() + ":" + lock.getHoldCount());
        conn.execute(() -> {
            throw new IllegalStateException("a failing task must still release the lock");
        });
        conn.execute(() -> {
            check.run();
            done.countDown();
        });
        assertNotNull(conn.schedule(0.01, () -> {
            check.run();
            done.countDown();
        }));
        ScheduledFuture<?> periodic = conn.every(0.01, () -> {
            check.run();
            if (firstRun.getAndSet(false)) {
                done.countDown();
            }
        });
        assertNotNull(periodic);
        conn2.execute(() -> {
            check.run();
            done.countDown();
        });
        await(done);
        periodic.cancel(false);
        assertFalse(held.isEmpty());
        for (String h : held) {
            assertTrue(h.endsWith(":true:1"), h);
            assertTrue(h.matches("conn-\\d+-game:.*"), "scheduler thread name kept: " + h);
        }
        assertTrue(lock.tryLock(WAIT_S, TimeUnit.SECONDS));
        lock.unlock();
    }

    @Test
    void twoConnectionsNeverRunTogether() throws Exception {
        int perConnection = 500;
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger overlaps = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(2 * perConnection);
        for (int i = 0; i < perConnection; i++) {
            for (ClientConnection c : List.of(conn, conn2)) {
                c.execute(() -> {
                    if (inside.incrementAndGet() != 1) {
                        overlaps.incrementAndGet();
                    }
                    for (int k = 0; k < 50; k++) {
                        Thread.onSpinWait();
                    }
                    Thread.yield();                         // give the other scheduler every chance to interleave
                    inside.decrementAndGet();
                    done.countDown();
                });
            }
        }
        await(done);
        assertEquals(0, overlaps.get());
    }

    /**
     * many game tasks, each a pair of changes that keeps an invariant, against repeated saves on another thread. Before
     * the game lock a save could catch a pair half done, and Jackson serialized the live planet map / hatcheries
     * outside every lock (ConcurrentModificationException -> SAVE FAILED).
     */
    @Test
    void savesNeverSeeHalfAPairAndNeverFail() throws Exception {
        int tasks = 1200;
        long cash0 = 1_000_000;
        pc.wallet().setCash(cash0);
        int bag0 = pc.buddymons().bagSize();
        pc.buddymons().syncHatcheries(List.of(1L));
        Buddymons.Hatchery hatch = pc.buddymons().hatchery(1L);
        List<Object> furni = new ArrayList<>();
        Map<String, Object> planet = new HashMap<>();
        planet.put("furni", furni);
        planet.put("n", 0);
        pc.setPlanet(planet);
        byte[] record = {1, 2, 3, 4};
        AtomicReference<Throwable> err = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(tasks);
        for (int i = 0; i < tasks; i++) {
            int k = i;
            conn.execute(() -> {
                try {
                    switch (k % 6) {
                        case 0 -> {
                            pc.wallet().spendCash(1);
                            window();
                            pc.consignments().add(record, 1, 1, k);
                        }
                        case 1 -> {
                            if (pc.mailbox().all().size() >= 10) {
                                pc.mailbox().discard(pc.mailbox().all().get(0).id());
                                window();
                                pc.cardBook().remove(pc.cardBook().all().keySet().iterator().next());
                            } else {
                                pc.mailbox().add("s", "t", "b", 0, 0, LocalDateTime.now());
                                window();
                                pc.cardBook().add(new CardBook.Card(1, false, k));
                            }
                        }
                        case 2 -> {
                            pc.buddymons().setBagSize(pc.buddymons().bagSize() + 1);
                            window();
                            pc.professions().learnRecipe(900_000L + k);
                        }
                        case 3 -> {
                            pc.quests().accept(990_000L + k);
                            window();
                            pc.quests().setCount(990_000L + k, 0, 1);
                        }
                        case 4 -> {
                            furni.add(k);
                            window();
                            planet.put("n", furni.size());
                        }
                        default -> {
                            hatch.egg = k;
                            window();
                            hatch.state = k;
                        }
                    }
                } catch (Throwable t) {
                    err.compareAndSet(null, t);
                } finally {
                    done.countDown();
                }
            });
        }
        List<String> broken = new CopyOnWriteArrayList<>();
        AtomicInteger saves = new AtomicInteger();
        Thread saver = Thread.ofPlatform().name("test-saver").start(() -> {
            int i = 0;
            do {
                try {
                    if (i++ % 2 == 0) {
                        ac.save("stress " + i);
                    } else {
                        ac.autosave();
                    }
                } catch (InterruptedException e) {
                    broken.add("interrupted");
                    return;
                }
                CharacterSave s = ac.store().read(pc.charId());
                if (s != null) {
                    saves.incrementAndGet();
                    String why = invariantBroken(s, cash0, bag0);
                    if (why != null) {
                        broken.add("save " + i + ": " + why);
                    }
                }
            } while (done.getCount() > 0);
        });
        await(done);
        join(saver);
        assertNull(err.get(), () -> "a game task failed: " + err.get());
        assertTrue(saveFailures().isEmpty(), () -> saveFailures().toString());
        assertTrue(broken.isEmpty(), () -> broken.size() + " broken saves, first " + broken.get(0));
        assertTrue(saves.get() > 0);
        ac.save("final");             // false when the saver wrote the last change already: the file is checked below
        assertNull(invariantBroken(ac.store().read(pc.charId()), cash0, bag0));
        CharacterSave last = ac.store().read(pc.charId());
        assertEquals(tasks / 6, last.sales.size());
    }

    /** a moment between the two steps of a pair (makes a torn snapshot likely without the lock). */
    private static void window() {
        for (int i = 0; i < 20; i++) {
            Thread.onSpinWait();
        }
        Thread.yield();
    }

    private static String invariantBroken(CharacterSave s, long cash0, int bag0) {
        long listed = s.sales.stream().mapToLong(x -> x.price).sum();
        if (s.cash + listed != cash0) {
            return "cash " + s.cash + " + listed " + listed;
        }
        if (s.posts.size() != s.cardBook.size()) {
            return "posts " + s.posts.size() + " cards " + s.cardBook.size();
        }
        long recipes = s.recipes.stream().filter(r -> r >= 900_000L).count();
        int bag = s.buddymons == null ? bag0 : s.buddymons.bagSize;
        if (bag - bag0 != recipes) {
            return "bag +" + (bag - bag0) + " recipes " + recipes;
        }
        for (Map.Entry<String, List<Integer>> q : s.activeQuests.entrySet()) {
            if (Long.parseLong(q.getKey()) >= 990_000L && q.getValue().get(0) != 1) {
                return "quest " + q.getKey() + " counts " + q.getValue();
            }
        }
        if (s.planet == null || !(s.planet.get("furni") instanceof List<?> l) || !(s.planet.get("n") instanceof Number n)
                || l.size() != n.intValue()) {
            return "planet " + s.planet;
        }
        if (s.buddymons != null) {
            for (Buddymons.Hatchery h : s.buddymons.hatcheries) {
                if (h.egg != h.state) {
                    return "hatchery egg " + h.egg + " state " + h.state;
                }
            }
        }
        return null;
    }
}
