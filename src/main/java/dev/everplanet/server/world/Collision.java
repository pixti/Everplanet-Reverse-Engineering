package dev.everplanet.server.world;

import java.util.List;

/**
 * Server-side collision for monster moves (packet units). The original client has no monster collision; the reference
 * server keeps monsters out of walls with its collision world (tools/collision). Players collide on the client.
 */
public interface Collision {

    /** the collide-and-slide legs of a move {ax, ay, bx, by}; empty = fully blocked. */
    List<int[]> monsterLegs(Long map, int x0, int y0, int x1, int y1);

    /** a closed reactor gate between two points blocks unprovoked sight (localhost rule). */
    boolean sightBlocked(Long map, double x0, double y0, double x1, double y1);

    /** server collision of a reactor model (gates / bars); model null removes it. */
    default void setEntity(Long map, long key, int index, String model, double[] pos, float[] orient, float scale) {
    }

    default void resetEntities(Long map) {
    }

    /** no collision geometry: every move is one straight leg. */
    Collision NONE = new Collision() {
        @Override
        public List<int[]> monsterLegs(Long map, int x0, int y0, int x1, int y1) {
            return List.of(new int[] {x0, y0, x1, y1});
        }

        @Override
        public boolean sightBlocked(Long map, double x0, double y0, double x1, double y1) {
            return false;
        }
    };
}
