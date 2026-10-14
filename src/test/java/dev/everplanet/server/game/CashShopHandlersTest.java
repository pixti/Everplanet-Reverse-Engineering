package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.cashshop.CashShopData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** the cash shop over a socket session with the T3 requests (product 900009 package, 1253170001 single). */
class CashShopHandlersTest {

    @TempDir
    Path saves;

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    private static byte[] bytes(String h) {
        return HexFormat.of().parseHex(h);
    }

    @Test
    void productList() {
        ReferenceData.require(CashShopData.CAPTURE_PATH);
        CashShopData d = new CashShopData(new DataRoot(ReferenceData.root()));
        assertEquals(18, d.fragments().size());
        assertEquals(15882, d.fragments().get(17).length);           // T3 last fragment
        assertEquals(3179, d.productCount());
        assertEquals(List.of(251010001L, 251020001L), d.product(900009).items());
        assertEquals(1500, d.product(900009).price());
        assertEquals(List.of(253170001L), d.product(1253170001L).items());
    }

    @Test
    void purchasePickUpUnsealSwapRefund() throws IOException {
        var cfg = TestServers.config(saves);
        cfg.game.importSaves = ReferenceData.require("tools/local_server/saves");
        try (GameServer server = GameServer.start(cfg.build()); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            List<byte[]> list = c.exchange(bytes("3b2f366f6200420000000000000000000000000000000000"));      // T3 first check
            assertEquals(19, list.size(), "PrCsCheckProducts + 18 fragments");
            assertEquals("faa2da7c01000000010000000a7e0400717d544700000000", hex(list.get(0)));
            assertEquals(0, new PacketReader(list.get(0), 4).u32() - 1);
            assertEquals(1, c.exchange(bytes("3b2f366f6f007700010000000a7e0400717d544773000000")).size(), "list held: no fragments");
            assertEquals(List.of("984cfd5a0000000080c3c90100000000", "0c359c1ee8030000"),
                    c.exchange(bytes("972f750e")).stream().map(CashShopHandlersTest::hex).toList());
            // buy the package 900009 (1,500) -> box 225 with 2 items
            assertEquals(List.of("8665a35201000000a9bb0d0001000000000000000000"),
                    c.exchange(bytes("05b9db0101000000a9bb0d00010000000000")).stream().map(CashShopHandlersTest::hex).toList());
            assertEquals("984cfd5a00000000a4bdc90100000000", hex(c.exchange(bytes("972f750e")).get(0)));
            String inv = hex(c.exchange(bytes("17777473")).get(0));
            assertTrue(inv.startsWith("98233c440000000001000000e1000000a9bb0d00"), inv);
            // pick up -> two sealed records in the cash bag
            String up = hex(c.exchange(bytes("6ea0be4fe1000000a9bb0d00")).get(0));
            assertTrue(up.startsWith("6fbd461c0000000000000000") && up.contains("8dd11bf60e18000000") && up.contains("8de142f60e18000000"), up);
            assertEquals("98233c440000000000000000", hex(c.exchange(bytes("17777473")).get(0)));
            int slot = Integer.parseInt(up.substring(up.indexOf("8dd11bf60e") - 4, up.indexOf("8dd11bf60e") - 2), 16)
                    | Integer.parseInt(up.substring(up.indexOf("8dd11bf60e") - 2, up.indexOf("8dd11bf60e")), 16) << 8;
            long serial = 1L << 48 | 0xd5;
            String unseal = hex(c.exchange(PacketWriter.message("PqInvenUnsealCashItem").u32(slot).u64(serial).toBytes()).get(0));
            assertTrue(unseal.contains("cdd11bf60e18000000d50000000000010001000000" + "4403"), unseal);
            List<String> swap = c.exchange(PacketWriter.message("PqCsItemSwapWithEp").u32(1).u32(slot).toBytes()).stream().map(CashShopHandlersTest::hex).toList();
            assertTrue(swap.get(0).endsWith("204c040000"), "EP 1,100 after the swap: " + swap);
            assertEquals("0c359c1e4c040000", swap.get(1));
            // buy the single 1253170001 (500) and refund it
            c.exchange(bytes("05b9db010100000051dbb14a010000000000"));
            assertEquals(List.of("2af8b87900000000"), c.exchange(bytes("293a9f26e200000051dbb14a")).stream().map(CashShopHandlersTest::hex).toList());
            assertEquals("984cfd5a00000000a4bdc90100000000", hex(c.exchange(bytes("972f750e")).get(0)), "refund: back to 29,998,500");
        }
    }
}
