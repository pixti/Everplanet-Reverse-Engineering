package dev.everplanet.server.data;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Locations of the reference project's data (F:\dev\EverPlanet): extracted client tables, catalogs and capture
 * fixtures. Nothing here is copied into this repository - the data is the original game's and the captures contain a
 * real account's traffic.
 */
public record DataRoot(Path root) {

    public static final String DTTB_K = "analysis/dttb-json/";
    public static final String DTTB_T1 = "analysis/dttb-json/T1/";
    public static final String CATALOG = "analysis/catalog/";
    public static final String GAMEDB_K = "extracted/official/GameDb/@kr/";
    public static final String GAMEDB_T1 = "extracted/T1/GameDb/@th/";
    public static final String FIXTURES = "tools/local_server/fixtures/";

    public Path resolve(String relative) {
        return root.resolve(relative);
    }

    public boolean exists(String relative) {
        return Files.exists(resolve(relative));
    }

    /** the path of a file that must exist (start-up fails with the absolute path otherwise). */
    public Path require(String relative) {
        Path p = resolve(relative);
        if (!Files.exists(p)) {
            throw new DataException("required reference data not found: " + p.toAbsolutePath().normalize());
        }
        return p;
    }

    public DttbTable kTable(String name) {
        return DttbTable.load(resolve(DTTB_K + name + ".json"));
    }

    public DttbTable t1Table(String name) {
        return DttbTable.load(resolve(DTTB_T1 + name + ".json"));
    }

    public XmlFile kGameDb(String name) {
        return XmlFile.load(require(GAMEDB_K + name + ".bml.xml"));
    }

    public XmlFile t1GameDb(String name) {
        return XmlFile.load(require(GAMEDB_T1 + name + ".bml.xml"));
    }
}
