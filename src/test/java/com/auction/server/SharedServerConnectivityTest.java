package com.auction.server;

import com.auction.client.model.AuctionSummary;
import com.auction.client.service.AuctionListService;
import com.auction.client.service.ConnectionPreferences;
import com.auction.server.dao.UserDAO;
import com.auction.server.database.DBConnection;
import com.auction.server.model.entity.Bidder;
import com.auction.server.model.entity.Seller;
import com.auction.server.network.AuctionServer;
import com.auction.server.network.AuctionSocketClient;
import com.auction.server.network.ServerEndpoint;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;
import com.auction.server.service.AuctionManager;
import com.auction.server.util.PasswordUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử kết nối dùng chung Cloud/TCP Server & đồng bộ Realtime đa Client.
 */
class SharedServerConnectivityTest {

    @TempDir
    Path tempDir;

    private AuctionManager auctionManager;

    @BeforeEach
    void setUp() throws Exception {
        DBConnection.resetInstance();
        DBConnection.getInstance("jdbc:sqlite:" + tempDir.resolve("shared-server-test.db"));
        UserDAO users = new UserDAO();
        String passwordHash = PasswordUtil.hashPassword("shared-pass-123");
        users.create(new Seller("USER-A", "alice_host", passwordHash, "alice@example.com"));
        users.create(new Bidder("USER-B", "bob_guest", passwordHash, "bob@example.com", 500_000_000));
        auctionManager = AuctionManager.getInstance();
        auctionManager.clearAll();
    }

    @AfterEach
    void tearDown() {
        auctionManager.clearAll();
        DBConnection.resetInstance();
    }

    @Test
    @DisplayName("1. Phân tích địa chỉ ServerEndpoint cho Cloud TCP và host:port")
    void parsesCloudAndTcpEndpoints() {
        ServerEndpoint cloud = ServerEndpoint.parse("mainline.proxy.rlwy.net:55437");
        assertEquals("mainline.proxy.rlwy.net", cloud.host());
        assertEquals(55437, cloud.port());
        assertFalse(cloud.isLoopback());

        ServerEndpoint tcpUri = ServerEndpoint.parse("tcp://mainline.proxy.rlwy.net:55437");
        assertEquals("mainline.proxy.rlwy.net", tcpUri.host());
        assertEquals(55437, tcpUri.port());
        assertEquals("mainline.proxy.rlwy.net:55437", tcpUri.toAddress());

        ServerEndpoint pastedIntoHostBox = ServerEndpoint.fromInputs("tcp://0.tcp.ap.ngrok.io:14567", "8888");
        assertEquals("0.tcp.ap.ngrok.io", pastedIntoHostBox.host());
        assertEquals(14567, pastedIntoHostBox.port());

        assertTrue(ServerEndpoint.parse("127.0.0.1", 8888).isLoopback());
        assertThrows(IllegalArgumentException.class, () -> ServerEndpoint.parse("192.168.1.15:99999"));
        assertThrows(IllegalArgumentException.class, () -> ServerEndpoint.fromInputs("", "8888"));
    }

    @Test
    @DisplayName("2. Kiểm tra sức khỏe Server qua lệnh PING (AuctionSocketClient.probe)")
    void probesServerHealthOverTcp() throws Exception {
        try (AuctionServer server = new AuctionServer("0.0.0.0", 0)) {
            server.start();
            AuctionSocketClient.ServerProbeResult probe = AuctionSocketClient
                    .probe(new ServerEndpoint("127.0.0.1", server.getLocalPort()), 3000);
            assertEquals(server.getLocalPort(), probe.endpoint().port());
            assertTrue(probe.latencyMillis() >= 1);
            assertEquals(0, probe.auctionCount());
        }
    }

    @Test
    @DisplayName("3. Hai Client kết nối chung 1 Server: Người A tạo phiên -> Admin duyệt -> Người B nhận Realtime tức thời")
    void multipleClientsShareSameServerAndReceiveCreatedAuctionRealtime() throws Exception {
        try (AuctionServer server = new AuctionServer("0.0.0.0", 0)) {
            server.start();
            int port = server.getLocalPort();

            CountDownLatch auctionCreatedBroadcast = new CountDownLatch(1);
            AtomicReference<AuctionSummary> receivedSummary = new AtomicReference<>();

            try (AuctionSocketClient clientA = new AuctionSocketClient("127.0.0.1", port);
                 AuctionSocketClient clientB = new AuctionSocketClient("127.0.0.1", port)) {
                clientA.connect();
                clientB.connect();

                assertTrue(clientA.sendRequest(SocketRequest.of(ActionType.LOGIN)
                        .putPayload("username", "alice_host")
                        .putPayload("password", "shared-pass-123")).isSuccess());
                assertTrue(clientB.sendRequest(SocketRequest.of(ActionType.LOGIN)
                        .putPayload("username", "bob_guest")
                        .putPayload("password", "shared-pass-123")).isSuccess());

                clientB.addRealtimeListener(response -> {
                    if (response.getAction() == ActionType.STATUS_UPDATE
                            && "AUCTION_CREATED".equals(response.getData().get("eventType"))
                            && response.getData().get("auction") instanceof Map<?, ?> auctionMap) {
                        receivedSummary.set(AuctionListService.parseAuctionSummary(auctionMap));
                        auctionCreatedBroadcast.countDown();
                    }
                });

                AuctionListService listService = new AuctionListService();
                listService.createAuction(
                        clientA,
                        "★ Butterfly Knife | Gamma Doppler Emerald",
                        "Skin CS2 · Knives / Butterfly Knife",
                        "OTHER",
                        1_000_000_000,
                        5_000_000,
                        60);

                assertEquals(0, listService.fetchAuctions(clientB).size());

                try (AuctionSocketClient adminClient = new AuctionSocketClient("127.0.0.1", port)) {
                    adminClient.connect();
                    assertTrue(adminClient.sendRequest(SocketRequest.of(ActionType.LOGIN)
                            .putPayload("username", "BIDION")
                            .putPayload("password", "123")).isSuccess());
                    SocketResponse queueResp = adminClient
                            .sendRequest(SocketRequest.of(ActionType.ADMIN_GET_PENDING_AUCTIONS));
                    assertTrue(queueResp.isSuccess());
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> pending = (List<Map<String, Object>>) queueResp.getData()
                            .get("pendingAuctions");
                    assertEquals(1, pending.size());
                    String pendingId = String.valueOf(pending.get(0).get("pendingId"));
                    assertTrue(adminClient.sendRequest(SocketRequest.of(ActionType.ADMIN_APPROVE_AUCTION)
                            .putPayload("pendingId", pendingId)).isSuccess());
                }

                assertTrue(auctionCreatedBroadcast.await(5, TimeUnit.SECONDS),
                        "Client B phải nhận được thông báo AUCTION_CREATED ngay khi Admin duyệt đơn bán!");
                assertNotNull(receivedSummary.get());
                assertEquals("★ Butterfly Knife | Gamma Doppler Emerald", receivedSummary.get().itemTitle());
                assertEquals("RUNNING", receivedSummary.get().status());

                List<AuctionSummary> auctionsVisibleToB = listService.fetchAuctions(clientB);
                assertEquals(1, auctionsVisibleToB.size());
                assertEquals("★ Butterfly Knife | Gamma Doppler Emerald", auctionsVisibleToB.get(0).itemTitle());
            }
        }
    }

    @Test
    @DisplayName("4. Nạp cấu hình máy chủ dùng chung từ CLI --server và file properties")
    void resolvesSharedServerFromCliArgsAndConfigFile() throws Exception {
        ServerEndpoint fromCli = ConnectionPreferences.resolveInitialEndpoint(
                List.of("--server=tcp://shared.example.com:9090"));
        assertEquals("shared.example.com", fromCli.host());
        assertEquals(9090, fromCli.port());

        Path propsFile = tempDir.resolve("auction-server.properties");
        Files.writeString(propsFile, "server=192.168.1.99:8888\n");
        ServerEndpoint fromProps = ServerEndpoint.parse(
                Files.readString(propsFile).replace("server=", "").trim(), 8888);
        assertEquals("192.168.1.99", fromProps.host());
        assertEquals(8888, fromProps.port());

        assertFalse(ConnectionPreferences.DEFAULT_ENDPOINT.isLoopback(),
                "Địa chỉ máy chủ mặc định phải là Server công khai (không dùng loopback cục bộ 127.0.0.1)!");
    }
}
