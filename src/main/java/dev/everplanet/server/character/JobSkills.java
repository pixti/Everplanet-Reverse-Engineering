package dev.everplanet.server.character;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Skills a character gets for free at a level: JobClassDb LearnSkillClass whose first SkillLearnReq costs 0 skill
 * points (T3: 2040050 '대상 고정' of cadetRogue at level 3 came with the quest report that reached L3, PdChangeLevel skill
 * entry + PdHaveLearnedSkill, 3/3). Job byte -> JobClass key = the T3 job code table's Korean name -> StringBag
 * (every key LearnSkillClass uses is covered).
 */
public final class JobSkills {

    /** a free skill: id, the level that grants it. */
    public record Free(long skill, int level) {
    }

    private static final Map<Integer, String> JOB_KEYS = Map.ofEntries(
            Map.entry(1, "cadetFighter"), Map.entry(2, "cadetMagician"), Map.entry(3, "cadetArcher"), Map.entry(4, "cadetRogue"),
            Map.entry(5, "regularFighter"), Map.entry(6, "regularMagician"), Map.entry(7, "regularArcher"), Map.entry(8, "regularRogue"),
            Map.entry(9, "warrior"), Map.entry(10, "knight"), Map.entry(11, "sorcerer"), Map.entry(12, "wizard"), Map.entry(13, "hunter"),
            Map.entry(14, "sniper"), Map.entry(15, "thief"), Map.entry(16, "assassin"), Map.entry(17, "cadetVampire"),
            Map.entry(18, "regularVampire"), Map.entry(19, "magnumVampire"), Map.entry(21, "swordMaster"), Map.entry(22, "paladin"),
            Map.entry(23, "demonicRuler"), Map.entry(24, "holyMagician"), Map.entry(25, "beastMaster"), Map.entry(26, "sharpshooter"),
            Map.entry(27, "darkWind"), Map.entry(28, "shadow"), Map.entry(31, "cadetGuarder"), Map.entry(32, "regularGuarder"),
            Map.entry(33, "thunderGuarder"), Map.entry(37, "cadetErif"), Map.entry(38, "regularErif"), Map.entry(39, "masterErif"),
            Map.entry(45, "roseAron"), Map.entry(51, "blastBomby"));

    private final Lazy<Map<String, List<Free>>> byJob;

    public JobSkills(DataRoot root) {
        this.byJob = Lazy.of(() -> load(root));
    }

    public static String jobKey(int job) {
        return JOB_KEYS.get(job);
    }

    /** free skills of a job ladder (the class's cadet / regular jobs and the current job) up to a level. */
    public List<Long> freeUpTo(int job, int level) {
        List<Integer> jobs = new ArrayList<>();
        String cls = Progression.jobClass(job);
        int[] ladder = cls == null ? null : Progression.CLASS_JOBS.get(cls);
        if (ladder != null) {
            jobs.add(ladder[0]);
            jobs.add(ladder[1]);
        }
        jobs.add(job);
        List<Long> out = new ArrayList<>();
        for (int j : jobs) {
            for (Free f : byJob.get().getOrDefault(JOB_KEYS.getOrDefault(j, ""), List.of())) {
                if (f.level() <= level && !out.contains(f.skill())) {
                    out.add(f.skill());
                }
            }
        }
        return out;
    }

    private static Map<String, List<Free>> load(DataRoot root) {
        Map<String, List<Free>> out = new HashMap<>();
        if (!root.exists("extracted/official/GameDb/@kr/JobClassDb.bml.xml")) {
            return out;
        }
        for (Element l : root.kGameDb("JobClassDb").all("LearnSkillClass")) {
            List<Element> req = XmlFile.children(l);
            if (req.isEmpty() || !req.get(0).getTagName().equals("SkillLearnReq") || !"0".equals(req.get(0).getAttribute("skillPoint"))) {
                continue;
            }
            out.computeIfAbsent(l.getAttribute("reqJobClass"), k -> new ArrayList<>())
                    .add(new Free(Long.parseLong(l.getAttribute("sclass")), Integer.parseInt(req.get(0).getAttribute("level"))));
        }
        return out;
    }
}
