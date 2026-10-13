package dev.everplanet.server.config;

import dev.everplanet.server.fixture.T1LoginProfile.Pin2;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServerConfigTest {

    @Test
    void defaultsFollowThePythonServer() {
        ServerConfig c = ServerConfig.parse(new String[0]);
        assertEquals(3392, c.port());
        assertEquals(209, c.country());
        assertEquals(Pin2.REGISTERED, c.pin2());
        assertEquals(300, c.timeoutSeconds());
    }

    @Test
    void parsesOptions() {
        ServerConfig c = ServerConfig.parse(new String[] {"--port", "0", "--country", "118", "--pin2", "unregistered",
                "--reference-root", "x", "--world-port", "4000"});
        assertEquals(0, c.port());
        assertEquals(118, c.country());
        assertEquals(Pin2.UNREGISTERED, c.pin2());
        assertEquals(4000, c.worldPort());
        assertEquals(Path.of("x", "tools", "local_server", "fixtures", "T1-1.json"), c.loginFixture());
    }

    @Test
    void rejectsBadOptions() {
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[] {"--port"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[] {"--port", "70000"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[] {"--country", "256"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[] {"--colour", "1"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[] {"--pin2", "maybe"}));
        assertThrows(NumberFormatException.class, () -> ServerConfig.parse(new String[] {"--timeout", "soon"}));
    }
}
