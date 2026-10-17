package dev.everplanet.server.character;

import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.XmlFile;
import dev.everplanet.server.item.Equipment;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import org.w3c.dom.Element;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * New characters from the client's JobClassDb (Python reference account_store.new_character):
 * InitInven equipment (male / female column) + bag items, InitialQuickSlot, level-1 skills (LearnSkillClass of the
 * start job whose first SkillLearnReq costs 0 points at a level <= the start level). Start = map 257 at the position
 * T1 new characters arrived at (2/2; T3 3/3 also 257). Hero classes (Aron / Tani) start at level 30 in Riverrun town
 * n3:1 (769): their self-accepted arrival quests 1702 / 1706 (QuestTable b27 = 1, b7 map group 768, b17 level 30, b21
 * jobs 45 / 51) say they have just landed and the greeter NPC 4030162 waits at the dock; the spot = the map's
 * interplanetary stop (AtlasDb type 2, posDummy stop1, 17.6 m from the NPC) - LIKELY, no hero creation was captured.
 *
 * <p>PqChaCreate [32 B pin token][wstr name][enc u32 class][enc u8 gender][enc u32 face][enc u32 skin][enc u8 skin
 * colour][enc u32 hair][enc u8 hair colour] - CONFIRMED 5/5 captures.
 */
public final class CharacterFactory {

    public static final int START_MAP = 257;
    public static final List<Double> START_POS = List.of(65.10698699951172, 285.9067077636719, -3.3205599784851074);
    public static final int HERO_START_MAP = 769;
    /** n3:1 MoDummy stop1 (AtlasDb stop 10, type 2). */
    public static final List<Double> HERO_START_POS = List.of(67.04373, 76.41713, -2.680001);
    /** Aron / Bomby start as their 2nd job at level 30 (K ContentDb hides cadet/regular; first SkillLearnReq level 30). */
    private static final Map<String, StartJob> SPECIAL_START = Map.of(
            "aron", new StartJob("roseAron", 45, 30, HERO_START_MAP, HERO_START_POS),
            "bomby", new StartJob("blastBomby", 51, 30, HERO_START_MAP, HERO_START_POS));
    private static final Map<String, Integer> QUICK_TYPE = Map.of("skill", 1, "item", 2);

    /** a parsed PqChaCreate. */
    public record CreateRequest(String name, int cls, int gender, long face, long skin, int skinColour, long hair, int hairColour) {

        public static CreateRequest parse(byte[] body) {
            PacketReader r = new PacketReader(body, 36);
            String name = r.wstr();
            if (r.remaining() < 19) {
                throw new IllegalArgumentException("PqChaCreate too short (" + body.length + " B)");
            }
            byte[] f = r.bytes(19);
            return new CreateRequest(name, (int) CharacterIdCodec.decode(f, 0), CharacterIdCodec.decodeU8(f[4]),
                    CharacterIdCodec.decode(f, 5), CharacterIdCodec.decode(f, 9), CharacterIdCodec.decodeU8(f[13]),
                    CharacterIdCodec.decode(f, 14), CharacterIdCodec.decodeU8(f[18]));
        }

        public CreateRequest withName(String n) {
            return new CreateRequest(n, cls, gender, face, skin, skinColour, hair, hairColour);
        }
    }

    /** start of a class: JobClassDb job name, job byte, level, map and position. */
    public record StartJob(String jobName, int job, int level, int map, List<Double> pos) {
    }

    /** a start quick slot of a class (JobClassDb QuickSlot). */
    private record Quick(int slot, String type, long id) {
    }

    private record ClassData(List<long[]> equip, List<long[]> bag, List<Quick> quick, List<Long> skills) {
    }

    private final ItemData items;
    private final Progression progression;
    private final Lazy<Map<String, ClassData>> jobDb;

    public CharacterFactory(DataRoot root, ItemData items, Progression progression) {
        this.items = items;
        this.progression = progression;
        this.jobDb = Lazy.of(() -> loadJobDb(root));
    }

    public static StartJob startJob(String cls) {
        StartJob s = SPECIAL_START.get(cls);
        if (s != null) {
            return s;
        }
        return new StartJob("cadet" + Character.toUpperCase(cls.charAt(0)) + cls.substring(1), Progression.CLASS_JOBS.get(cls)[0], 1,
                START_MAP, START_POS);
    }

    private static Map<String, ClassData> loadJobDb(DataRoot root) {
        XmlFile db = root.kGameDb("JobClassDb");
        Element inv = db.first("InitInven");
        Element qs = db.first("InitialQuickSlot");
        List<Element> learn = db.all("LearnSkillClass");
        Map<String, ClassData> out = new HashMap<>();
        for (String c : Progression.CLASSES) {
            Element ic = inv == null ? null : XmlFile.first(inv, "Inven_" + c);
            Element qc = qs == null ? null : XmlFile.first(qs, "QuickSlotList_" + c);
            List<long[]> equip = new ArrayList<>();
            List<long[]> bag = new ArrayList<>();
            if (ic != null) {
                for (Element e : XmlFile.all(ic, "Equip")) {
                    equip.add(new long[] {Long.parseLong(e.getAttribute("male")), Long.parseLong(e.getAttribute("female"))});
                }
                for (Element e : XmlFile.all(ic, "Bag")) {
                    bag.add(new long[] {Long.parseLong(e.getAttribute("itemId")), Long.parseLong(e.getAttribute("count"))});
                }
            }
            List<Quick> quick = new ArrayList<>();
            if (qc != null) {
                for (Element e : XmlFile.all(qc, "QuickSlot")) {
                    quick.add(new Quick(Integer.parseInt(e.getAttribute("slotIdx")), e.getAttribute("type"), Long.parseLong(e.getAttribute("cmdId"))));
                }
            }
            StartJob sj = startJob(c);
            List<Long> skills = new ArrayList<>();
            for (Element l : learn) {
                if (!sj.jobName().equals(l.getAttribute("reqJobClass"))) {
                    continue;
                }
                List<Element> req = XmlFile.children(l);
                if (req.isEmpty() || !req.get(0).getTagName().equals("SkillLearnReq") || !"0".equals(req.get(0).getAttribute("skillPoint"))) {
                    continue;
                }
                if (Integer.parseInt(req.get(0).getAttribute("level")) <= sj.level()) {
                    skills.add(Long.parseLong(l.getAttribute("sclass")));
                }
            }
            out.put(c, new ClassData(equip, bag, quick, skills));
        }
        return out;
    }

    /** avatar part record: face [01][item]; skin / hair [05][item][u16 sub 0002][u8 colour] (PrChaCreate 5/5). */
    static byte[] lookRecord(long item, Integer colour) {
        if (colour == null) {
            return new PacketWriter(5).u8(1).u32(item).toBytes();
        }
        return new PacketWriter(8).u8(5).u32(item).u16(2).u8(colour).toBytes();
    }

    /** the save of a new character. */
    public CharacterSave create(long charId, CreateRequest req, int bagSize) {
        if (req.cls() < 1 || req.cls() > Progression.CLASSES.size()) {
            throw new IllegalArgumentException("class choice " + req.cls() + " outside 1.." + Progression.CLASSES.size());
        }
        String cls = Progression.CLASSES.get(req.cls() - 1);
        StartJob sj = startJob(cls);
        ClassData db = jobDb.get().get(cls);
        Inventory inv = new Inventory(items, bagSize);
        Map<Integer, byte[]> worn = new LinkedHashMap<>();
        record Look(long item, Integer colour) {
        }
        for (Look l : List.of(new Look(req.face(), null), new Look(req.skin(), req.skinColour()), new Look(req.hair(), req.hairColour()))) {
            List<Integer> sl = Equipment.equipSlots(items, l.item());
            if (sl.isEmpty()) {
                throw new IllegalArgumentException("look item " + l.item() + " has no worn slot");
            }
            worn.put(sl.get(0), lookRecord(l.item(), l.colour()));
        }
        for (long[] e : db.equip()) {
            long item = req.gender() == 2 ? e[1] : e[0];
            List<Integer> sl = Equipment.equipSlots(items, item);
            if (!sl.isEmpty()) {
                worn.put(sl.get(0), ItemRecord.create(item, 1, items.maxDurability(item)));
            }
        }
        worn.forEach((s, rec) -> inv.put(s, ItemRecord.parse(rec).item(), 1, rec));
        for (long[] b : db.bag()) {
            inv.add(b[0], (int) b[1]);
        }
        List<List<Long>> quick = new ArrayList<>();
        for (int i = 0; i < ChaSelectSerializer.QUICK_SLOTS; i++) {
            quick.add(new ArrayList<>(List.of(0L, 0L)));
        }
        for (Quick q : db.quick()) {
            if (q.slot() >= 0 && q.slot() < ChaSelectSerializer.QUICK_SLOTS) {
                quick.set(q.slot(), new ArrayList<>(List.of((long) QUICK_TYPE.getOrDefault(q.type(), 0), q.id())));
            }
        }
        Progression.MaxHpMp m = progression.playerMaxHpMp(sj.job(), sj.level());
        CharacterSave s = new CharacterSave();
        s.charId = charId;
        s.name = req.name();
        s.job = sj.job();
        s.gender = req.gender();
        s.level = sj.level();
        s.exp = 0;
        s.hp = m.hp() != null ? m.hp() : 0;
        s.mp = m.mp() != null ? m.mp() : 0;
        s.usedSp = 0;
        s.vitality = 4000000;
        db.skills().forEach(k -> s.skills.put(Long.toString(k), 1));
        s.money = 0;
        s.records.putAll(inv.saveRecords());
        s.quickslots = quick;
        s.map = sj.map();
        s.pos = new ArrayList<>(sj.pos());
        s.hpModel = 1;
        s.listLook = new ArrayList<>(List.of(1, 1));
        Map<String, Integer> look = new LinkedHashMap<>();
        look.put("face", (int) req.face());
        look.put("skin", (int) req.skin());
        look.put("skin_colour", req.skinColour());
        look.put("hair", (int) req.hair());
        look.put("hair_colour", req.hairColour());
        s.look = look;
        s.created = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        s.introSeen = false;
        return s;
    }
}
