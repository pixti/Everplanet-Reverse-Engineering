package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.character.Mailbox;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.mail.AttendanceData;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** posts and attendance against the T3 2nd capture (sender 이벤트운영자 / title 이벤트 보상 are T3's texts). */
class MailHandlersTest {

    private static final String SENDER = "이벤트운영자";
    private static final String TITLE = "이벤트 보상";
    private static final String BODY = "달성한 이벤트 보상을 받으세요.";   // 달성한 이벤트 보상을 받으세요.

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    @Test
    void wireTimeMatchesTheT3Dates() {
        // T3 post 1 of the 2026-10-08 23:28 session: sent 0x52a5b4dd = 23:30:28, expires 0x52a5b4fb (+30 days)
        assertEquals(0x52a5b4ddL, Mailbox.wireTime(LocalDateTime.of(2026, 10, 8, 23, 30, 28)));
        assertEquals(0x52a5b4fbL, Mailbox.wireTime(LocalDateTime.of(2026, 10, 8, 23, 30, 28).plusDays(Mailbox.EXPIRE_DAYS)));
        // T3 unread list of the 2026-10-05 19:09 session: 0x43c0b4da = 19:16:16
        assertEquals(0x43c0b4daL, Mailbox.wireTime(LocalDateTime.of(2026, 10, 5, 19, 16, 16)));
    }

    /** PrPostSend of the T3 2nd capture: money split into 2,000,000 entries, then the sent slots. */
    @Test
    void postSendAnswersMatchT3() {
        List<byte[]> e1 = new java.util.ArrayList<>(MailHandlers.moneyEntries(-35_925_310));
        e1.add(InventoryEntry.remove(411, 1));
        e1.add(InventoryEntry.remove(412, 1));
        assertEquals("cae8a24300000000000000000000000000000000040000001400000001bf23f401bf23f401bf23f401bf23f401bf23f401bf23f401bf23f401bf23f4"
                        + "01bf23f401bf23f401bf23f401bf23f401bf23f401bf23f401bf23f401bf23f401bf23f401bd05eb059b0101059c0101",
                hex(dev.everplanet.server.protocol.StatArchive.inventoryBlock(PacketWriter.message("PrPostSend").u32(0), e1, null).toBytes()));
        List<byte[]> e2 = new java.util.ArrayList<>(MailHandlers.moneyEntries(-(454_543 + MailHandlers.fee(454_543))));
        e2.add(InventoryEntry.remove(1203, 1));
        assertEquals("cae8a24300000000000000000000000000000000040000000200000001b00a3805b30401",
                hex(dev.everplanet.server.protocol.StatArchive.inventoryBlock(PacketWriter.message("PrPostSend").u32(0), e2, null).toBytes()));
    }

    @Test
    void answersMatchT3() {
        Mailbox.Post p1 = new Mailbox.Post(1, SENDER, TITLE, BODY, 0x52a5b4ddL, 0x52a5b4fbL, false, 203069296L, 1, null);
        assertEquals("ce7c09160000000001000000"
                        + "010600000074c7a4bcb8d2b4c601c690c7000000000600000074c7a4bcb8d22000f4bcc1c0ddb4a552fbb4a55200000000000100000070971a0c000000000001000000",
                hex(MailHandlers.postBox(List.of(p1))));
        Mailbox.Post p4 = new Mailbox.Post(4, SENDER, TITLE, BODY, 0x0224b4deL, 0x0224b4fcL, true, 203069296L, 1, null);
        String head4 = "0406000000" + "74c7a4bcb8d2b4c601c690c7" + "00000000" + "06000000" + "74c7a4bcb8d22000f4bcc1c0" + "deb42402fcb42402" + "01"
                + "11000000ecb231c15cd52000" + "74c7a4bcb8d22000f4bcc1c044c720001bbc3cc738c194c62e00";
        assertEquals("d8140f1501" + head4 + "00000000" + "00" + "01000000" + "00" + "0170971a0c", hex(MailHandlers.readAnswer(p4)));
        Mailbox.Post taken = new Mailbox.Post(4, SENDER, TITLE, BODY, 0x0224b4deL, 0x0224b4fcL, true, 0, 0, null);
        assertEquals("f2b4a26a0000000001" + head4 + "000000000000000000" + "000000000000000000000000040000" + "00" + "01000000" + "039d010170971a0c",
                hex(MailHandlers.changedAnswer(taken, List.of(InventoryEntry.set(413, 203069296L, 1)))));
        Mailbox.Post unread = new Mailbox.Post(1, SENDER, TITLE, BODY, 0x43c0b4daL, 0, false, 0, 0, null);
        assertEquals("61f915500100000001060000007" + "4c7a4bcb8d2b4c601c690c7060000007" + "4c7a4bcb8d22000f4bcc1c0dab4c043",
                hex(MailHandlers.unreadList(List.of(unread))));
    }

    @Test
    void mailboxRules() {
        Mailbox box = new Mailbox();
        LocalDateTime now = LocalDateTime.of(2026, 10, 14, 1, 0);
        Mailbox.Post a = box.add("s", "t", "b", 203069296L, 3, now);
        Mailbox.Post b = box.add("s", "t", "b", 0, 0, now);
        assertEquals(1, a.id());
        assertEquals(2, b.id());
        assertEquals(2, box.unread().size());
        box.markRead(2);
        assertEquals(1, box.takeAttachment(1, 2).count());
        assertEquals(0, box.takeAttachment(1, 1).item());
        assertEquals(1, box.discardRead());          // only the read post without an attachment
        assertEquals(2, box.add("s", "t", "b", 0, 0, now).id());      // the freed id is reused
        assertTrue(box.attend(LocalDate.of(2026, 10, 14)));
        assertFalse(box.attend(LocalDate.of(2026, 10, 14)));
        box.attend(LocalDate.of(2026, 10, 15));
        box.attend(LocalDate.of(2026, 11, 1));
        assertEquals(2, box.attendedInMonth(LocalDate.of(2026, 10, 20)));
    }

    @Test
    void attendanceCalendar() {
        ReferenceData.require("extracted/official/GameDb/@kr/AttendanceCalendarTable.bml.xml");
        AttendanceData d = new AttendanceData(new DataRoot(ReferenceData.root()));
        assertEquals(new AttendanceData.Reward(203069296L, 1, ""), d.daily(10));
        assertEquals(List.of(new AttendanceData.Reward(203031003L, 10, "")), d.accumulated(1, 11));
        assertEquals(List.of(), d.accumulated(1, 3));
    }

    /** T3 requests on the template character: attendance -> unread post, a second check-in the same day, read, take. */
    @Test
    void attendanceSession(@TempDir Path saves) throws IOException {
        try (GameServer server = TestServers.start(saves); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            List<byte[]> got = c.exchange(HexFormat.of().parseHex("3917c05300e93225"));          // T3 PqAttendanceReward
            // T3 2nd capture: answer only - no PdPostUnreadList before the post box was opened (K 0x7b2190 null window)
            assertEquals(1, got.size());
            assertEquals("3a93f7220000000000000000000000000000000000000000", hex(got.get(0)));
            assertEquals(1, c.exchange(HexFormat.of().parseHex("3917c05301f2b722")).size(), "second check-in: answer only");
            List<byte[]> read = c.exchange(PacketWriter.message("PqPostRead").u32(1).toBytes());
            assertEquals(1, read.size());
            assertTrue(hex(read.get(0)).endsWith("0170971a0c"), "attachment 203069296");
            List<byte[]> taken = c.exchange(PacketWriter.message("PqPostGetAllAttachments").u32(1).toBytes());
            assertEquals(1, taken.size());
            assertTrue(hex(taken.get(0)).contains("70971a0c"), "the reward item placed in a bag");
            assertEquals(List.of(hex(PacketWriter.message("PrPostDiscardAll").u32(0).toBytes())),
                    c.exchange(PacketWriter.message("PqPostDiscardAll").toBytes()).stream().map(MailHandlersTest::hex).toList());
        }
    }
}
