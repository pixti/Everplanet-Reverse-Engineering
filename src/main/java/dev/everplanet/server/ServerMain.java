package dev.everplanet.server;

import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CountDownLatch;
import java.util.logging.FileHandler;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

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
        logFile(config);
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

    /** the log also goes to {@code <dir>/server-<date>-<time>.log} (UTF-8), kept outside the server folder. */
    private static void logFile(ServerConfig config) {
        String d = config.game().logDir();
        if ("off".equals(d)) {
            return;
        }
        Path dir = d != null ? Path.of(d) : config.referenceRoot().resolve(Path.of("logs", "java-server"));
        try {
            Files.createDirectories(dir);
            String name = "server-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".log";
            FileHandler h = new FileHandler(dir.resolve(name).toString(), false);
            h.setEncoding("UTF-8");
            h.setFormatter(new SimpleFormatter());
            Logger.getLogger("").addHandler(h);
            Logger.getLogger(ServerMain.class.getName()).info("log file " + dir.resolve(name).toAbsolutePath().normalize());
        } catch (IOException e) {
            System.err.println("log file not opened in " + dir + ": " + e.getMessage() + " (console only)");
        }
    }
}
