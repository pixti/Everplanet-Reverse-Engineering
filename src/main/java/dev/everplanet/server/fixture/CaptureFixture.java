package dev.everplanet.server.fixture;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Read-only view of a captured-connection fixture of the reference project
 * (tools/local_server/fixtures/T1-1.json: real-server capture, original plaintext bytes).
 *
 * <p>Java port of the Python {@code fixture_set.FixtureSet}. It only knows connections, directions,
 * classes and bytes - which packet answers which request is decided by {@link T1LoginProfile}.
 *
 * <p>{@code record} = an immutable data carrier (Java 16+): fields, constructor, equals/hashCode and
 * toString are generated, which suits a packet that is never modified after loading.
 */
public final class CaptureFixture {

    /** one captured message; {@code body} includes the class hash. */
    public record Packet(String direction, String className, byte[] body) {
    }

    /** one captured TCP connection. */
    public record Connection(int index, String role, List<Packet> packets) {
    }

    private final Path path;
    private final List<Connection> connections;

    private CaptureFixture(Path path, List<Connection> connections) {
        this.path = path;
        this.connections = List.copyOf(connections);
    }

    public static CaptureFixture load(Path path) throws IOException {
        JsonNode root = new ObjectMapper().readTree(Files.readString(path));
        JsonNode conns = root.path("connections");
        if (!conns.isArray()) {
            throw new IOException(path + ": no 'connections' array");
        }
        HexFormat hex = HexFormat.of();
        List<Connection> out = new ArrayList<>();
        for (JsonNode c : conns) {
            List<Packet> packets = new ArrayList<>();
            for (JsonNode p : c.path("packets")) {
                byte[] body = hex.parseHex(p.path("hex").asText());
                if (body.length != p.path("len").asInt(body.length)) {
                    throw new IOException(path + ": packet length field does not match its bytes (" + p.path("cls").asText() + ")");
                }
                packets.add(new Packet(p.path("dir").asText(), p.path("cls").asText(), body));
            }
            out.add(new Connection(c.path("idx").asInt(), c.path("role").asText(), List.copyOf(packets)));
        }
        return new CaptureFixture(path, out);
    }

    public List<Connection> connections() {
        return connections;
    }

    public Connection connection(int index) {
        return connections.get(index);
    }

    /** original bytes of the n-th server-to-client {@code className} packet of connection {@code index}. */
    public byte[] s2c(int index, String className, int n) {
        return nth(index, "S2C", className, n);
    }

    /** original bytes of the n-th client-to-server {@code className} packet of connection {@code index}. */
    public byte[] c2s(int index, String className, int n) {
        return nth(index, "C2S", className, n);
    }

    private byte[] nth(int index, String direction, String className, int n) {
        int seen = 0;
        for (Packet p : connection(index).packets()) {
            if (p.direction().equals(direction) && p.className().equals(className) && seen++ == n) {
                return p.body().clone();
            }
        }
        throw new IllegalArgumentException(String.format("fixture %s: connection c%d has no %s #%d (%s)",
                path.getFileName(), index, className, n, direction));
    }

    /** every client-to-server packet of a connection, in capture order (loopback replay). */
    public List<Packet> c2sSequence(int index) {
        return connection(index).packets().stream().filter(p -> p.direction().equals("C2S")).toList();
    }
}
