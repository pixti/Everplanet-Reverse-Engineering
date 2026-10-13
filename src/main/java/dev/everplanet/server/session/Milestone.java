package dev.everplanet.server.session;

/**
 * Steps of the T1 real-server entry flow, in order (Python reference ep_server.MILESTONES + the return path).
 * A run reports how far the client got; the integration test asserts the sequence.
 */
public enum Milestone {
    LOGIN, WORLD_LIST, WORLD_SELECT, WORLD_CONNECT, WORLD_MOVEIN, AUTH, CHA_LIST, CHA_SELECT, MOVE_SERVER,
    GAME_CONNECT, ENTER_SERVER, MOVE_ZONE, ZONE_ACK,
    // after the first entry: back to character select and in again
    CHA_OUT, REENTER_SERVER, REENTER_ZONE_ACK
}
