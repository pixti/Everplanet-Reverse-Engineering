package dev.everplanet.server.network;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.combat.HitFormula;
import dev.everplanet.server.game.GameAdmin;
import dev.everplanet.server.game.GameSession;
import dev.everplanet.server.session.ServerContext;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Admin channel for the GameConsole GUI of the reference project (TEST ONLY) - the same protocol as the Python
 * admin_server: 127.0.0.1:{@code --admin-port} (default 3399, 0 = off), one JSON object per line each way:
 * <pre>
 *   -> {"op": "warp", "args": {"map": 260}}
 *   <- {"ok": true, "lines": ["맵 260 ... 로 이동합니다"], "data": true}
 * </pre>
 * Bound to the loopback address only, no authentication (local developer tool). Game ops run on the game session's
 * own thread ({@link GameAdmin}); one op at a time.
 */
public final class AdminServer implements AutoCloseable {

    private static final Logger LOG = Logger.getLogger(AdminServer.class.getName());
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long OP_TIMEOUT_S = 10;

    private final ServerSocket socket;
    private final ServerContext ctx;
    private final ReentrantLock lock = new ReentrantLock();

    private AdminServer(ServerSocket socket, ServerContext ctx) {
        this.socket = socket;
        this.ctx = ctx;
    }

    /** binds 127.0.0.1:port and starts accepting; the game server keeps running when this fails. */
    public static AdminServer start(int port, ServerContext ctx) throws IOException {
        AdminServer a = new AdminServer(new ServerSocket(port, 4, InetAddress.getLoopbackAddress()), ctx);
        Thread.ofVirtual().name("admin-accept").start(a::acceptLoop);
        LOG.info("admin channel (GameConsole) listening on 127.0.0.1:" + a.port());
        return a;
    }

    public int port() {
        return socket.getLocalPort();
    }

    private void acceptLoop() {
        while (!socket.isClosed()) {
            try {
                Socket c = socket.accept();
                Thread.ofVirtual().name("admin-client").start(() -> client(c));
            } catch (IOException e) {
                if (!socket.isClosed()) {
                    LOG.warning("admin accept: " + e.getMessage());
                }
            }
        }
    }

    private void client(Socket c) {
        try (c; BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = c.getOutputStream()) {
            String line;
            while ((line = in.readLine()) != null) {
                Map<String, Object> resp;
                try {
                    Map<String, Object> req = JSON.readValue(line, new TypeReference<>() {
                    });
                    resp = dispatch(req);
                } catch (IOException | RuntimeException e) {
                    resp = new LinkedHashMap<>();
                    resp.put("ok", false);
                    resp.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
                }
                out.write((JSON.writeValueAsString(resp) + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (IOException e) {
            LOG.fine("admin client closed: " + e.getMessage());
        }
    }

    /** one request -> response (the reference's op names). */
    public Map<String, Object> dispatch(Map<String, Object> req) {
        String op = String.valueOf(req.get("op"));
        @SuppressWarnings("unchecked")
        Map<String, Object> args = req.get("args") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", true);
        switch (op) {
            case "ping" -> resp.put("data", serverInfo());
            case "combat_sim" -> resp.put("data", combatSim(args));
            case "log_tail" -> resp.put("data", List.of());           // the Java server logs to the console only
            default -> {
                if (!(ctx.gameConnection() instanceof GameSession s) || s.closed()) {
                    throw new IllegalStateException("게임 접속 없음 (클라가 맵에 들어온 뒤 사용하세요)");
                }
                GameAdmin admin = new GameAdmin(s);
                Object data = onSession(s, () -> admin.run(op, args), !op.equals("live"));
                resp.put("lines", admin.lines());
                resp.put("data", data);
                if (!op.equals("live")) {
                    s.log("ADMIN " + op + " " + args + " -> " + (admin.lines().isEmpty() ? "-" : String.join(" / ", admin.lines())));
                }
            }
        }
        return resp;
    }

    private Object onSession(GameSession s, Supplier<Object> op, boolean exclusive) {
        if (exclusive) {
            lock.lock();
        }
        try {
            CompletableFuture<Object> f = new CompletableFuture<>();
            s.connection().execute(() -> {
                try {
                    f.complete(op.get());
                } catch (RuntimeException e) {
                    f.completeExceptionally(e);
                }
            });
            return f.get(OP_TIMEOUT_S, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (TimeoutException e) {
            throw new IllegalStateException("게임 연결이 응답하지 않습니다");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        } finally {
            if (exclusive) {
                lock.unlock();
            }
        }
    }

    private Map<String, Object> serverInfo() {
        GameSession s = ctx.gameConnection() instanceof GameSession g && !g.closed() ? g : null;
        var game = ctx.config().game();
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("online", true);
        d.put("game_connected", s != null);
        d.put("map", s == null ? null : s.curMap());
        d.put("log", null);
        d.put("uncaptured_maps", game.uncapturedMaps());
        d.put("chase_model", game.homingChase() ? "homing" : "segment");
        d.put("save_dir", game.saveDir().toString());
        List<String> reached = ctx.reached();
        d.put("milestones", reached.subList(Math.max(0, reached.size() - 12), reached.size()));
        return d;
    }

    /** calculation only: the monster's attack profile and the fitted hit model (the reference's combat_sim). */
    private Map<String, Object> combatSim(Map<String, Object> a) {
        long mid = Long.parseLong(String.valueOf(a.get("monster")));
        int lvl = a.get("level") == null ? 1 : (int) Double.parseDouble(String.valueOf(a.get("level")));
        int rank = a.get("rank") == null ? 0 : (int) Double.parseDouble(String.valueOf(a.get("rank")));
        int pdef = a.get("pdef") == null ? 0 : (int) Double.parseDouble(String.valueOf(a.get("pdef")));
        int n = Math.max(1, Math.min(a.get("n") == null ? 200 : (int) Double.parseDouble(String.valueOf(a.get("n"))), 5000));
        CombatData combat = ctx.services().data().combat();
        CombatData.AttackProfile prof = combat.attackProfile(mid, lvl, rank);
        Map<String, Object> d = new LinkedHashMap<>();
        if (prof == null) {
            d.put("error", "공격 프로필 없음 (MonsterTable b31 / 레벨)");
            d.put("monster", mid);
            d.put("level", lvl);
            return d;
        }
        Random rng = new Random(1);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CombatData.AttackSkill sk : prof.skills()) {
            List<Integer> dmg = new ArrayList<>();
            int dodge = 0;
            for (int i = 0; i < n; i++) {
                HitFormula.Hit h = HitFormula.monsterHit(prof.attack(), sk.mult(), lvl, pdef, rng, null, null, false);
                if (h.kind() == 0x21) {
                    dodge++;
                } else {
                    dmg.add(h.damage());
                }
            }
            dmg.sort(null);
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("skill", sk.skill());
            e.put("cooldown_ms", sk.cooldownMs());
            e.put("hit_ms", sk.hitMs());
            e.put("n", n);
            e.put("dodge", dodge);
            e.put("min", dmg.isEmpty() ? null : dmg.get(0));
            e.put("median", dmg.isEmpty() ? null : dmg.get(dmg.size() / 2));
            e.put("max", dmg.isEmpty() ? null : dmg.get(dmg.size() - 1));
            out.add(e);
        }
        d.put("monster", mid);
        d.put("level", lvl);
        d.put("rank", rank);
        d.put("pdef", pdef);
        d.put("attack", prof.attack());
        d.put("skills", out);
        d.put("max_hp", combat.monsterMaxHp(mid, lvl, rank));
        d.put("evidence", "피해량 = 피팅 모델 (t1fit); 게임 안 몬스터 공격 = 원본 클라 판정 함수");
        return d;
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
