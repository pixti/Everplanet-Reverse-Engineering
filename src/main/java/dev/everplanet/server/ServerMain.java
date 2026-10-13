package dev.everplanet.server;

import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;

/** Command line entry point: {@code gradlew run} or {@code java -jar ... [options]} (see {@link ServerConfig#USAGE}). */
public final class ServerMain {

    private ServerMain() {
    }

    public static void main(String[] args) throws InterruptedException {
        // one line per log record: "time level message"
        System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tH:%1$tM:%1$tS.%1$tL %4$-7s %5$s%6$s%n");
        ServerConfig config;
        try {
            config = ServerConfig.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println("error: " + e.getMessage());
            System.err.print(ServerConfig.USAGE);
            System.exit(2);
            return;
        }
        GameServer server;
        try {
            server = GameServer.start(config);
        } catch (IOException e) {
            System.err.println("server not started: " + e.getMessage());
            System.exit(1);
            return;
        }
        CountDownLatch stopped = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {     // Ctrl+C
            try {
                server.close();
            } catch (IOException e) {
                System.err.println("close: " + e.getMessage());
            }
            stopped.countDown();
        }));
        stopped.await();
    }
}
