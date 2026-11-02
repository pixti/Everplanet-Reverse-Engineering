package dev.everplanet.server.character;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * PrChaSelect serialized from the character state (Python reference char_store.serialize_chaselect).
 *
 * <p>The T1-1 captured PrChaSelect was cut into segments (fixtures/T1-char-template.json): fields whose meaning is
 * known are written from the state, the rest ("raw" segments, meaning UNKNOWN) are copied from the capture. Layout and
 * field status: reference char_store.py docstring (ep_selftest part 11 checks it with the original reader).
 * <pre>
 *  [u32 result][15 B mask][u8] StatArchive: job (bit 83, last byte of the head), level, vint HP, vint MP, ...,
 *  skills [n][(u32 skill, u8 level)], u32 EXP, [u32][u32 used SP], ..., u32 vitality, ..., wstr name,
 *  [enc character id] ..., u32 money, inventory layout, [u16 n] item records, 2048 B completed-quest bitmap,
 *  [n][(u32 quest, 5 x u32 counts)], ..., [n][(u8 type, u32 id)] quick slots, raw tail
 * </pre>
 */
public final class ChaSelectSerializer {

    public static final int WORN = 30;
    public static final int NBAGS = 6;
    public static final int BANK = 24;
    public static final int QUICK_SLOTS = 18;

    /** one template segment: raw bytes (with its name) or a field written from the state. */
    private record Segment(String name, byte[] raw) {
        boolean isRaw() {
            return raw != null;
        }
    }

    private final List<Segment> segments;
    private final long templateCharId;
    private final JsonNode templateState;
    private final int bagSize;

    public ChaSelectSerializer(DataRoot root, int bagSize) {
        JsonNode t = Json.read(root.require(DataRoot.FIXTURES + "T1-char-template.json"));
        List<Segment> segs = new ArrayList<>();
        for (JsonNode s : t.path("segments")) {
            segs.add(s.has("raw") ? new Segment(s.path("name").asText(), HexFormat.of().parseHex(s.get("raw").asText()))
                    : new Segment(s.path("field").asText(), null));
        }
        this.segments = List.copyOf(segs);
        this.templateCharId = t.path("char_id").asLong();
        this.templateState = t.path("state");
        this.bagSize = bagSize;
    }

    public int bagSize() {
        return bagSize;
    }

    private java.util.Set<Long> hiddenAchievements = java.util.Set.of();

    /**
     * the achievements the client's country hides (PrLogin content list): left out of the template's achievement list
     * in raw_tail. K 2026-10-21: with the Korean hidden list in PrLogin and the T1 template's entries for 11 of those
     * achievements (16090032, 16110020 ..) the Korean client stopped right after PrChaSelect (no game connection).
     */
    public ChaSelectSerializer hidingAchievements(java.util.Set<Long> hidden) {
        this.hiddenAchievements = java.util.Set.copyOf(hidden);
        return this;
    }

    private static final int TAIL_ACHV = 63;
    private static final int TAIL_ACHV_FIRSTS = 383;
    private static final int ACHV_ENTRY = 24;

    /**
     * raw_tail achievement lists of the T1 template: +63 [n][(u32 achievement, u32 state, 16 B) x n] (the captured
     * character's 7) and +383 [n][(u8, u32 achievement, u32, u32, u32, wstr name) x n] (12 entries naming other
     * players of the Thai server - first achievers, LIKELY). The first loses the hidden achievements, the second is
     * emptied (no other players here). Any other layout is left as it is.
     */
    static byte[] achievementLists(byte[] tail, java.util.Set<Long> hidden) {
        try {
            PacketReader r = new PacketReader(tail, TAIL_ACHV);
            long n = r.u32();
            if (n > 64 || TAIL_ACHV + 4 + n * ACHV_ENTRY > TAIL_ACHV_FIRSTS) {
                return tail;
            }
            PacketWriter w = new PacketWriter(tail.length).bytes(java.util.Arrays.copyOfRange(tail, 0, TAIL_ACHV));
            List<byte[]> keep = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int at = TAIL_ACHV + 4 + i * ACHV_ENTRY;
                long id = new PacketReader(tail, at).u32();
                if (id < 16_000_000 || id >= 17_000_000) {
                    return tail;
                }
                if (!hidden.contains(id)) {
                    keep.add(java.util.Arrays.copyOfRange(tail, at, at + ACHV_ENTRY));
                }
            }
            w.u32(keep.size());
            keep.forEach(w::bytes);
            int after1 = TAIL_ACHV + 4 + (int) n * ACHV_ENTRY;
            w.bytes(java.util.Arrays.copyOfRange(tail, after1, TAIL_ACHV_FIRSTS));
            PacketReader q = new PacketReader(tail, TAIL_ACHV_FIRSTS);
            long m = q.u32();
            if (m > 64) {
                return tail;
            }
            for (int i = 0; i < m; i++) {
                q.u8();
                long id = q.u32();
                if (id < 16_000_000 || id >= 17_000_000) {
                    return tail;
                }
                q.u32();
                q.u32();
                q.u32();
                q.wstr();
            }
            w.u32(0);
            w.bytes(java.util.Arrays.copyOfRange(tail, q.position(), tail.length));
            return w.toBytes();
        } catch (RuntimeException e) {
            return tail;
        }
    }

    /** total item records = 30 worn + 6 bags + 24 bank. */
    public int totalRecords() {
        return totalRecords(null);
    }

    /** the size of bag tab k (0 = 200 .. 5 = 1200) with a save's expansion slots. */
    private int tabSize(CharacterSave s, int k) {
        Integer extra = s == null || s.bagSlots == null ? null : s.bagSlots.get(Integer.toString(200 * (k + 1)));
        return bagSize + (extra == null ? 0 : extra);
    }

    /** the vault records: 24 + the save's vault expansion. */
    private static int vaultSize(CharacterSave s) {
        Integer extra = s == null || s.bagSlots == null ? null : s.bagSlots.get("1400");
        return BANK + (extra == null ? 0 : extra);
    }

    public int totalRecords(CharacterSave s) {
        int n = WORN + vaultSize(s);
        for (int k = 0; k < NBAGS; k++) {
            n += tabSize(s, k);
        }
        return n;
    }

    /** record index (wire order) -> slot number. */
    public int slotOf(int index) {
        return slotOf(null, index);
    }

    public int slotOf(CharacterSave s, int index) {
        if (index < WORN) {
            return index;
        }
        int i = index - WORN;
        for (int k = 0; k < NBAGS; k++) {
            int n = tabSize(s, k);
            if (i < n) {
                return 200 * (k + 1) + i;
            }
            i -= n;
        }
        return 1400 + i;                // the bank
    }

    /** the job byte of the template (last byte of the head segment): 31 for the T1-1 character. */
    public int templateJob() {
        byte[] head = segments.get(0).raw();
        return head[head.length - 1] & 0xff;
    }

    public long templateCharId() {
        return templateCharId;
    }

    /** the captured character as a save (Python char_store.default_state). */
    public CharacterSave defaultSave() {
        JsonNode d = templateState;
        CharacterSave s = new CharacterSave();
        s.charId = templateCharId;
        s.name = d.path("name").asText();
        s.level = d.path("level").asInt();
        s.exp = d.path("exp").asLong();
        s.hp = d.path("hp").asInt();
        s.mp = d.path("mp").asInt();
        s.usedSp = d.path("sp_pair").get(1).asInt();
        s.vitality = d.path("vitality").asLong();
        for (JsonNode k : d.path("skills")) {
            s.skills.put(k.get(0).asText(), k.get(1).asInt());
        }
        s.money = d.path("money").asLong();
        int i = 0;
        for (JsonNode h : d.path("records")) {
            if (!h.asText().equals("00")) {
                s.records.put(Integer.toString(templateSlotOf(i)), h.asText());
            }
            i++;
        }
        d.path("completed_quests").forEach(q -> s.completedQuests.add(q.asInt()));
        for (JsonNode q : d.path("active_quests")) {
            List<Integer> c = new ArrayList<>();
            q.get(1).forEach(x -> c.add(x.asInt()));
            s.activeQuests.put(q.get(0).asText(), c);
        }
        for (JsonNode q : d.path("quickslots")) {
            s.quickslots.add(List.of(q.get(0).asLong(), q.get(1).asLong()));
        }
        return s;
    }

    /** the template's records were captured with 24-slot bags. */
    private static int templateSlotOf(int index) {
        return index < WORN ? index : 200 * (1 + (index - WORN) / 24) + (index - WORN) % 24;
    }

    /**
     * raw_e = [list +0xb98][list +0xba8][u8][u8][list][list] (T1 reader 0xa12630 after the active quests): the first list
     * carries the repeatable quests done in the current period as count << 16 | quest (T3 4/4: 0x00010DEB = daily 3563
     * once), which the completed bitmap leaves out. The template's list is empty.
     */
    static byte[] repeatList(byte[] rawE, CharacterSave save) {
        if (rawE.length < 4 || rawE[0] != 0 || rawE[1] != 0 || rawE[2] != 0 || rawE[3] != 0 || save.repeatQuests == null || save.repeatQuests.isEmpty()) {
            return rawE;
        }
        QuestLog q = new QuestLog();
        q.loadRepeats(save.repeatQuests);
        List<Long> list = q.repeatList(java.time.LocalDate.now().toEpochDay());
        PacketWriter w = new PacketWriter(rawE.length + 4 * list.size()).u32(list.size());
        list.forEach(w::u32);
        return w.bytes(java.util.Arrays.copyOfRange(rawE, 4, rawE.length)).toBytes();
    }

    /** raw_tail offsets (T1 reader 0xa12630 after the quick slots +0xbdc): 32 B, 2 empty lists, u8, empty list = 45 B. */
    private static final int TAIL_KEYMAP = 45;
    private static final int OPTION_LEN = 8;

    /**
     * the client settings inside raw_tail: +0xc40 [u8 present][u32 length][key map blob] (loader 0x545940: [u8 version
     * 1][(u8 action, u8 key | 0x80) x n]), +0xc44 the flags byte (bit 0 = PuChangeAutoSortInBag, char info +0xe94),
     * +0xc48 the option struct (reader 0x81d0d0 = PuChangeChaOption's own reader, 8 B). The template has no key map.
     */
    static byte[] clientSettings(byte[] tail, CharacterSave save) {
        if (tail.length < TAIL_KEYMAP + 2 + OPTION_LEN || tail[TAIL_KEYMAP] != 0) {
            return tail;
        }
        HexFormat hex = HexFormat.of();
        PacketWriter w = new PacketWriter(tail.length + 64).bytes(java.util.Arrays.copyOfRange(tail, 0, TAIL_KEYMAP));
        if (save.keyActionMap != null) {
            byte[] blob = hex.parseHex(save.keyActionMap);
            w.u8(1).u32(blob.length).bytes(blob);
        } else {
            w.u8(0);
        }
        w.u8(save.chaFlags != null ? save.chaFlags : tail[TAIL_KEYMAP + 1] & 0xff);
        byte[] opt = save.chaOption != null ? hex.parseHex(save.chaOption) : null;
        w.bytes(opt != null && opt.length == OPTION_LEN ? opt : java.util.Arrays.copyOfRange(tail, TAIL_KEYMAP + 2, TAIL_KEYMAP + 2 + OPTION_LEN));
        w.bytes(java.util.Arrays.copyOfRange(tail, TAIL_KEYMAP + 2 + OPTION_LEN, tail.length));
        return w.toBytes();
    }

    /**
     * the open-map flags (K PrChaSelect handler 0x79e879 copies raw_tail +0 32 B to player +0xdf8; world map / warp device
     * test 0x6d3880 = bit MapDb openMapFlagIdx for veil / visit maps; the client sets the bit itself and sends PuMapOpen [map]).
     * The saved bits are OR-ed into the template bytes.
     */
    static void openMaps(byte[] tail, CharacterSave save) {
        if (save.openMapFlags == null || save.openMapFlags.length() != 64 || tail.length < 32) {
            return;
        }
        byte[] b = HexFormat.of().parseHex(save.openMapFlags);
        for (int i = 0; i < 32; i++) {
            tail[i] |= b[i];
        }
    }

    /** raw_tail offset of the owned title list (+0xc30: 32 B, 2 lists, u8 before it - see {@link #TAIL_KEYMAP}). */
    private static final int TAIL_TITLES = 41;

    /**
     * the owned titles at login (WORK.md 4.107): raw_tail +0xc30 = [u32 n][(u8 1, u32 title, u32 end date) x n] (K reader
     * 0x637823 -> 0x424ba0; the PrChaSelect handler 0x79e8c0 copies it to the title list +0xe80 that PdTitleAcquired 0x6e6140
     * also fills). Date 'none' = 0xffff, 0. Applied last (the other raw_tail edits use template offsets after it).
     */
    static byte[] titleList(byte[] tail, CharacterSave save) {
        if (save.titles == null || save.titles.isEmpty() || tail.length < TAIL_TITLES + 4
                || new PacketReader(tail, TAIL_TITLES).u32() != 0) {
            return tail;
        }
        PacketWriter w = new PacketWriter(tail.length + 9 * save.titles.size()).bytes(java.util.Arrays.copyOfRange(tail, 0, TAIL_TITLES));
        w.u32(save.titles.size());
        for (long t : save.titles) {
            Integer end = save.titleExpire == null ? null : save.titleExpire.get(Long.toString(t));
            w.u8(1).u32(t).u32(end == null ? 0xffffL : end & 0xffffffffL);
        }
        return w.bytes(java.util.Arrays.copyOfRange(tail, TAIL_TITLES + 4, tail.length)).toBytes();
    }

    /** raw_d offset of the primary profession list (+0x2f8, after the character id and the u8 +0x2f4). */
    private static final int RAWD_PROFESSIONS = 5;

    /**
     * learned professions at login (WORK.md 4.107, the '접속 시 목록 복원 위치' of 4.13): raw_d +0x2f8 primary / +0x308 secondary
     * (ProfessionDb primary="true" / "false"; the K table flag +0x34 that 0x6e5620 tests) = [u32 n][(u32 profession, u32 grade,
     * u32 level, u32 xp, u32 m, m x u32 recipe) x n] (K reader 0x4249d0; PrLearnProfession 0x6e5620 builds the same entry
     * {id, grade, level 1, xp 0, no recipes}; PdPracticeProfession 0x6e5a50 sets +8 level / +0xc xp; PrLearnRecipe 0x6e5f20
     * adds to +0x10). The handler 0x79e6e8 copies them to +0x250 / +0x260. Recipes go to the entry of their RecipeTable b7
     * profession; recipes of professions not learned (forgotten) are left out.
     */
    private byte[] professionLists(byte[] rawD, CharacterSave save) {
        if (save.professions == null || save.professions.isEmpty() || rawD.length < RAWD_PROFESSIONS + 8
                || new PacketReader(rawD, RAWD_PROFESSIONS).u32() != 0 || new PacketReader(rawD, RAWD_PROFESSIONS + 4).u32() != 0) {
            return rawD;
        }
        java.util.Map<Integer, List<Long>> byProf = new java.util.TreeMap<>();
        if (save.recipes != null && recipeProfession != null) {
            for (long r : save.recipes) {
                Integer p = recipeProfession.apply(r);
                if (p != null) {
                    byProf.computeIfAbsent(p, k -> new ArrayList<>()).add(r);
                }
            }
        }
        PacketWriter prim = new PacketWriter(64);
        PacketWriter sec = new PacketWriter(64);
        int np = 0;
        int ns = 0;
        for (var e : save.professions.entrySet()) {
            int id = Integer.parseInt(e.getKey());
            List<Integer> lx = save.professionPractice == null ? null : save.professionPractice.get(e.getKey());
            List<Long> rec = byProf.getOrDefault(id, List.of());
            boolean primary = professionPrimary == null || professionPrimary.test(id);
            PacketWriter w = primary ? prim : sec;
            w.u32(id).u32(e.getValue()).u32(lx != null && lx.size() >= 2 ? lx.get(0) : 1).u32(lx != null && lx.size() >= 2 ? lx.get(1) : 0).u32(rec.size());
            rec.forEach(w::u32);
            if (primary) {
                np++;
            } else {
                ns++;
            }
        }
        return new PacketWriter(rawD.length + 64).bytes(java.util.Arrays.copyOfRange(rawD, 0, RAWD_PROFESSIONS))
                .u32(np).bytes(prim.toBytes()).u32(ns).bytes(sec.toBytes())
                .bytes(java.util.Arrays.copyOfRange(rawD, RAWD_PROFESSIONS + 8, rawD.length)).toBytes();
    }

    private java.util.function.IntPredicate professionPrimary;
    private java.util.function.LongFunction<Integer> recipeProfession;

    /** profession data for {@link #professionLists}: ProfessionDb primary flag and RecipeTable b7 (set by the services). */
    public void useProfessionData(java.util.function.IntPredicate primary, java.util.function.LongFunction<Integer> recipeToProfession) {
        this.professionPrimary = primary;
        this.recipeProfession = recipeToProfession;
    }

    /** PrChaSelect for a save (result 0). */
    public byte[] serialize(CharacterSave save) {
        HexFormat hex = HexFormat.of();
        PacketWriter w = new PacketWriter(4096).u32(ClassHash.of("PrChaSelect"));
        for (int i = 0; i < segments.size(); i++) {
            Segment g = segments.get(i);
            if (g.isRaw()) {
                byte[] raw = g.raw().clone();
                if (i == 0) {
                    raw[0] = 0;                     // u32 result 0 (the first 4 bytes of the head)
                    raw[1] = 0;
                    raw[2] = 0;
                    raw[3] = 0;
                    if (save.job != null) {
                        raw[raw.length - 1] = (byte) (int) save.job;    // bit 83 job = last byte of the head
                    }
                }
                if (g.name().equals("raw_inv_layout")) {
                    raw = inventoryLayout(save);
                }
                if (g.name().equals("raw_e")) {
                    raw = repeatList(raw, save);
                }
                if (g.name().equals("raw_tail")) {
                    if (!hiddenAchievements.isEmpty()) {
                        raw = achievementLists(raw, hiddenAchievements);
                    }
                    raw = clientSettings(raw, save);
                    raw = titleList(raw, save);
                    openMaps(raw, save);
                }
                if (g.name().equals("raw_d")) {
                    // reader T1 0xa12a60: [enc u32 own character id +0x2f0] - the ground-item owner check (0x6a2830)
                    System.arraycopy(CharacterIdCodec.encode(save.charId), 0, raw, 0, 4);
                    raw = professionLists(raw, save);
                }
                w.bytes(raw);
            } else {
                writeField(w, g.name(), save, hex);
            }
        }
        return w.toBytes();
    }

    /**
     * [0][6 x (bag size, end)][0,0][30,30][6 x bag, end][24, total] (T1 template layout for 24-slot bags); with expansion
     * tickets each tab its own size (K entry kind 8 grows the same per-tab sizes, 0x48d890).
     */
    private byte[] inventoryLayout(CharacterSave s) {
        PacketWriter w = new PacketWriter(84).u32(0);
        long end = WORN;
        for (int k = 0; k < NBAGS; k++) {
            end += tabSize(s, k);
            w.u32(tabSize(s, k)).u32(end);
        }
        w.u32(0).u32(0).u32(WORN).u32(WORN).u32(end - WORN).u32(end).u32(vaultSize(s)).u32(totalRecords(s));
        return w.toBytes();
    }

    private void writeField(PacketWriter w, String name, CharacterSave s, HexFormat hex) {
        switch (name) {
            case "level" -> w.u8(s.level);
            case "hp" -> w.vint(s.hp);
            case "mp" -> w.vint(s.mp);
            case "skills" -> {
                // sorted by skill id (Python: sorted((int(k), v) ...))
                List<Map.Entry<Long, Integer>> sk = new ArrayList<>();
                s.skills.forEach((k, v) -> sk.add(Map.entry(Long.parseLong(k), v)));
                sk.sort(Map.Entry.comparingByKey());
                w.u32(sk.size());
                sk.forEach(e -> w.u32(e.getKey()).u8(e.getValue()));
            }
            case "exp" -> w.u32(s.exp);
            case "sp_pair" -> w.u32(templateState.path("sp_pair").get(0).asLong()).u32(s.usedSp);
            case "vitality" -> w.u32(s.vitality);
            case "name" -> w.wstr(s.name);
            case "money" -> w.u32(s.money);
            case "records" -> {
                w.u16(totalRecords(s));
                for (int i = 0; i < totalRecords(s); i++) {
                    String h = s.records.get(Integer.toString(slotOf(s, i)));
                    w.bytes(hex.parseHex(h == null ? "00" : h));
                }
            }
            case "completed_quests" -> {
                byte[] bm = new byte[2048];
                for (int q : s.completedQuests) {
                    if (q >= 0 && q < 2048 * 8) {
                        bm[q / 8] |= (byte) (1 << (q % 8));
                    }
                }
                w.bytes(bm);
            }
            case "active_quests" -> {
                // numeric quest order (Python to_save sorts the quests by id before serializing)
                w.u32(s.activeQuests.size());
                s.activeQuests.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparingLong(Long::parseLong)))
                        .forEach(e -> {
                    String q = e.getKey();
                    List<Integer> c = e.getValue();
                    w.u32(Long.parseLong(q));
                    for (int k = 0; k < 5; k++) {
                        w.u32(k < c.size() ? c.get(k) : 0);
                    }
                });
            }
            case "quickslots" -> {
                w.u32(s.quickslots.size());
                s.quickslots.forEach(q -> w.u8((int) (long) q.get(0)).u32(q.get(1)));
            }
            default -> throw new IllegalStateException("template field " + name + " has no serializer");
        }
    }
}
