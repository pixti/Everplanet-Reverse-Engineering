package dev.everplanet.server.character;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.logging.Logger;

/**
 * Replaces a save file by its finished temporary file in one rename. On Windows the rename fails while another program
 * (virus scanner, backup, an editor) has the old file open, usually for some milliseconds only; the save at server stop
 * has no later autosave that would try again, so the rename itself is repeated for a short time (WORK.md 4.120).
 */
final class SaveFiles {

    private static final Logger LOG = Logger.getLogger(SaveFiles.class.getName());
    /** waits between the tries; the sum bounds how long a save inside a game task can hold the game. */
    private static final long[] WAIT_MS = {10, 30, 60, 120, 250};

    /** one try of the rename. */
    @FunctionalInterface
    interface Mover {
        void move(Path from, Path to) throws IOException;
    }

    private SaveFiles() {
    }

    static void replace(Path tmp, Path target) throws IOException {
        replace(tmp, target, (a, b) -> Files.move(a, b, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE));
    }

    static void replace(Path tmp, Path target, Mover mover) throws IOException {
        for (int i = 0; ; i++) {
            try {
                mover.move(tmp, target);
                if (i > 0) {
                    LOG.info("SAVE " + target.getFileName() + " replaced at try " + (i + 1));
                }
                return;
            } catch (AtomicMoveNotSupportedException | NoSuchFileException e) {
                throw e;                                        // waiting does not change these
            } catch (IOException e) {
                if (i == WAIT_MS.length) {
                    throw e;
                }
                try {
                    Thread.sleep(WAIT_MS[i]);
                } catch (InterruptedException x) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }
}
