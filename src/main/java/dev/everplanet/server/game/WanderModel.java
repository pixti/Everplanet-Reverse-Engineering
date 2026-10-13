package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Monster idle wander measured on T1 (fixtures/T1-monster-wander.json, Python reference extract_t1_wander.py): offsets
 * of each move from the spawn point, waits after arriving, first move after the appear. Each choice is a uniform pick
 * from the measured list - the distribution is the capture's, the rule behind it is UNKNOWN.
 */
public record WanderModel(List<double[]> offsets, List<Double> waits, List<Double> firstMoves) {

    public static WanderModel load(DataRoot root) {
        Path f = root.resolve(DataRoot.FIXTURES + "T1-monster-wander.json");
        List<double[]> offs = new ArrayList<>();
        List<Double> waits = new ArrayList<>();
        List<Double> first = new ArrayList<>();
        if (Files.isRegularFile(f)) {
            JsonNode d = Json.read(f);
            d.path("offsets_from_spawn").forEach(o -> offs.add(new double[] {o.get(0).asDouble(), o.get(1).asDouble()}));
            d.path("waits_after_arrival_s").forEach(w -> waits.add(w.asDouble()));
            d.path("first_move_after_appear_s").forEach(w -> first.add(w.asDouble()));
        }
        if (first.isEmpty()) {
            first.add(0.0);
        }
        return new WanderModel(List.copyOf(offs), List.copyOf(waits), List.copyOf(first));
    }

    public boolean usable() {
        return !offsets.isEmpty() && !waits.isEmpty();
    }
}
