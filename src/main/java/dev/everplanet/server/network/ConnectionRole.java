package dev.everplanet.server.network;

/**
 * One endpoint serves every connection, like the T1 real server (all T1-1 connections went to the login
 * IP:3392). A connection's role is decided by its first request after the clock sync.
 */
public enum ConnectionRole {
    LOGIN, WORLD, GAME, UNKNOWN;

    public static ConnectionRole fromFirstRequest(String className) {
        return switch (className) {
            case "PqLogin" -> LOGIN;
            case "PqWorldMoveIn" -> WORLD;
            case "PuChaEnterServer" -> GAME;
            default -> UNKNOWN;
        };
    }
}
