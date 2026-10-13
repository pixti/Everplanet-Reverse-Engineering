package dev.everplanet.server.config;

import dev.everplanet.server.fixture.T1LoginProfile.Pin2;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * Command line options. Names and defaults follow the Python reference ep_server.py so both servers can be
 * started the same way.
 *
 * <p>A {@code record} because a configuration never changes after start-up: every thread can read it without
 * synchronization. Records have no setters, so parsing fills a mutable {@link Builder} and builds the record
 * once at the end.
 *
 * @param host           listen address
 * @param port           listen port; 0 = any free port (tests)
 * @param publicHost     IPv4 address written into PrWorldSelect / PdChaMoveServer
 * @param worldPort      port advertised for the world connection; 0 = the listen port (T1 layout: one endpoint)
 * @param gamePort       port advertised for the game connection; 0 = the listen port
 * @param country        PcFirstMessage country byte (209 = T1/T2, 118 = Korean client)
 * @param pin2           PIN2 path of the T1-1 capture
 * @param timeoutSeconds a connection without client traffic for this long is closed
 * @param referenceRoot  root of the Python reference project (capture fixtures, catalogs)
 * @param game           game behaviour options ({@link GameOptions})
 */
public record ServerConfig(String host, int port, String publicHost, int worldPort, int gamePort, int country,
                           Pin2 pin2, int timeoutSeconds, Path referenceRoot, GameOptions game) {

    public static final String USAGE = """
            usage: everplanet-server [--host 127.0.0.1] [--port 3392] [--public-host 127.0.0.1]
                                     [--world-port N] [--game-port N] [--country 209|118]
                                     [--pin2 registered|unregistered] [--timeout 300]
                                     [--reference-root ../EverPlanet] [game options]
            game options (same names and defaults as the Python reference ep_server.py):
            """ + "  " + GameOptions.Builder.optionList().replaceAll("(.{1,110})(?: |$)", "$1\n  ").stripTrailing() + "\n";

    private static final Set<String> SERVER_OPTIONS = Set.of("--host", "--port", "--public-host", "--world-port",
            "--game-port", "--country", "--pin2", "--timeout", "--reference-root");

    public static Builder builder() {
        return new Builder();
    }

    /** parses {@code --name value} pairs on top of the defaults. */
    public static ServerConfig parse(String[] args) {
        Builder b = builder();
        for (int i = 0; i < args.length; ) {
            int used = b.game.apply(args, i);
            if (used > 0) {
                i += used;
                continue;
            }
            String key = args[i];
            if (!SERVER_OPTIONS.contains(key)) {
                throw new IllegalArgumentException("unknown option " + key);
            }
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("missing value for " + key);
            }
            String v = args[i + 1];
            switch (key) {
                case "--host" -> b.host = v;
                case "--port" -> b.port = range(v, 0, 65535);
                case "--public-host" -> b.publicHost = v;
                case "--world-port" -> b.worldPort = range(v, 0, 65535);
                case "--game-port" -> b.gamePort = range(v, 0, 65535);
                case "--country" -> b.country = range(v, 0, 255);
                case "--pin2" -> b.pin2 = Pin2.valueOf(v.toUpperCase(Locale.ROOT));
                case "--timeout" -> b.timeoutSeconds = range(v, 1, 86400);
                case "--reference-root" -> b.referenceRoot = Path.of(v);
                default -> throw new IllegalArgumentException("unknown option " + key);
            }
            i += 2;
        }
        return b.build();
    }

    /** T1-1 capture fixture of the reference project (required). */
    public Path loginFixture() {
        return referenceRoot.resolve(Path.of("tools", "local_server", "fixtures", "T1-1.json"));
    }

    /** message class catalog of the reference project (optional: names in logs). */
    public Path protoCatalog() {
        return referenceRoot.resolve(Path.of("analysis", "net", "proto-catalog.json"));
    }

    private static int range(String v, int min, int max) {
        int n = Integer.parseInt(v);
        if (n < min || n > max) {
            throw new IllegalArgumentException(v + " is outside " + min + ".." + max);
        }
        return n;
    }

    /** mutable companion of the record; fields start at the defaults of the Python reference. */
    public static final class Builder {
        public String host = "127.0.0.1";
        public int port = 3392;
        public String publicHost = "127.0.0.1";
        public int worldPort;
        public int gamePort;
        public int country = 209;
        public Pin2 pin2 = Pin2.REGISTERED;
        public int timeoutSeconds = 300;
        public Path referenceRoot = Path.of("..", "EverPlanet");
        public final GameOptions.Builder game = new GameOptions.Builder();

        private Builder() {
        }

        public ServerConfig build() {
            return new ServerConfig(host, port, publicHost, worldPort, gamePort, country, pin2, timeoutSeconds, referenceRoot, game.build());
        }
    }
}
