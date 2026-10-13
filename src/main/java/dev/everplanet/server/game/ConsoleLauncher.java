package dev.everplanet.server.game;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * '!콘솔' / '!console' in the game chat starts the reference's GameConsole GUI (tools/local_server/game_console.py)
 * on the server's admin port, one window at a time (Python reference ep_server._open_console). The Python interpreter:
 * EP_PYTHON, else %LOCALAPPDATA%\Programs\Python\Python313\python.exe, else 'python' (RunGameConsole.bat order).
 */
final class ConsoleLauncher {

    private static final Set<String> COMMANDS = Set.of("콘솔", "console");
    private static Process proc;

    private ConsoleLauncher() {
    }

    /** true when the chat text is the console command (it is then not echoed). */
    static boolean isCommand(String text) {
        if (!text.startsWith("!")) {
            return false;
        }
        String[] parts = text.substring(1).trim().split("\\s+", 2);
        return parts.length > 0 && COMMANDS.contains(parts[0].toLowerCase());
    }

    static synchronized void open(GameSession s) {
        if (proc != null && proc.isAlive()) {
            s.log("!콘솔: GameConsole already running (pid " + proc.pid() + ")");
            return;
        }
        int port = s.ctx().config().game().adminPort();
        if (port == 0) {
            s.log("!콘솔: admin channel off (--admin-port 0) - GameConsole not started");
            return;
        }
        Path root = s.ctx().config().referenceRoot().toAbsolutePath().normalize();
        Path script = root.resolve("tools/local_server/game_console.py");
        if (!Files.isRegularFile(script)) {
            s.log("!콘솔: " + script + " not found - GameConsole not started");
            return;
        }
        try {
            proc = new ProcessBuilder(List.of(python(), script.toString(), "--port", String.valueOf(port))).directory(root.toFile())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            s.log("!콘솔: GameConsole started (pid " + proc.pid() + ", admin port " + port + ")");
        } catch (IOException e) {
            s.log("!콘솔: GameConsole start failed: " + e.getMessage());
        }
    }

    private static String python() {
        String env = System.getenv("EP_PYTHON");
        if (env != null && Files.isRegularFile(Path.of(env))) {
            return env;
        }
        String local = System.getenv("LOCALAPPDATA");
        if (local != null) {
            Path p = Path.of(local, "Programs", "Python", "Python313", "python.exe");
            if (Files.isRegularFile(p)) {
                return p.toString();
            }
        }
        return "python";
    }
}
