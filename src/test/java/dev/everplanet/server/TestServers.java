package dev.everplanet.server;

import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Servers for integration tests: any free port, the reference project's data, no save files written and the template
 * character (no import of real saves). Monster AI is off unless a test turns it on: its asynchronous moves would mix
 * with the answers of the request under test.
 */
public final class TestServers {

    private TestServers() {
    }

    public static ServerConfig.Builder config(Path saveDir) {
        ReferenceData.require("tools/local_server/fixtures/T1-1.json");
        ServerConfig.Builder b = ServerConfig.builder();
        b.port = 0;
        b.timeoutSeconds = 30;
        b.referenceRoot = ReferenceData.root();
        b.game.saveDir = saveDir;
        b.game.save = false;
        b.game.importSaves = saveDir.resolve("no-import");
        b.game.bagSize = 24;
        b.game.monsterMove = false;
        b.game.seed = 1L;
        b.game.adminPort = 0;
        return b;
    }

    public static GameServer start(Path saveDir) throws IOException {
        return GameServer.start(config(saveDir).build());
    }
}
