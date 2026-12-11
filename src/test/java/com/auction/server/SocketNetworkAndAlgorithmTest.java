package com.auction.server;

import com.auction.server.model.auction.Auction;
import com.auction.server.model.entity.Seller;
import com.auction.server.model.item.Item;
import com.auction.server.model.item.ItemFactory;
import com.auction.server.network.AuctionServer;
import com.auction.server.network.AuctionSocketClient;
import com.auction.server.network.ClientHandler;
import com.auction.server.network.SocketBroadcastManager;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;
import com.auction.server.service.AuctionManager;
import com.auction.server.dao.UserDAO;
import com.auction.server.dao.WarningDAO;
import com.auction.server.database.DBConnection;
import com.auction.server.model.entity.Admin;
import com.auction.server.model.entity.Bidder;
import com.auction.server.util.PasswordUtil;
import java.nio.file.Files;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Bộ kiểm thử chuyên sâu cho Hạ tầng mạng Socket, Giao thức JSON, Realtime Observer
 * và các Thuật toán nâng cao (Nhiệm vụ Thành viên 2 - Nguyễn Hoàng Việt).
 */
class SocketNetworkAndAlgorithmTest {

    private AuctionManager auctionManager;
    private Auction sampleAuction;

    @BeforeEach
    void setUp() throws Exception {
        DBConnection.resetInstance();
        DBConnection.getInstance("jdbc:sqlite:" + Files.createTempFile("auction-network-test-", ".db"));
        UserDAO users = new UserDAO();
        String passwordHash = PasswordUtil.hashPassword("test-password");
        users.create(new Bidder("BIDDER-VIET", "hoang_viet", passwordHash, "viet@example.com", 100_000_000));
        users.create(new Bidder("BIDDER-NAM", "nhat_nam", passwordHash, "nam@example.com", 100_000_000));
        users.create(new Bidder("BIDDER-02", "viet_pro_bidder", passwordHash, "bidder@example.com", 100_000_000));
        auctionManager = AuctionManager.getInstance();
        auctionManager.clearAll();

        Map<String, Object> attrs = new HashMap<>();
        attrs.put("artistName", "Bùi Xuân Phái");
        attrs.put("hasCertificate", true);
        Item artItem = ItemFactory.createItem(
                ItemFactory.ItemType.ART,
                "ITEM-ART-01",
                "Tranh Phố Cổ Hà Nội",
                "Tranh sơn dầu nguyên bản có chứng nhận bảo tàng",
                20_000_000,
                attrs
        );

        Seller seller = new Seller("SELLER-ART", "gallery_hn", "hash", "gallery@vnu.edu.vn");
        LocalDateTime start = LocalDateTime.now().minusMinutes(10);
        LocalDateTime end = LocalDateTime.now().plusMinutes(30);

        sampleAuction = new Auction("AUC-NET-01", artItem, seller.getId(), 1_000_000, start, end);
        sampleAuction.startAuction();
        auctionManager.registerAuction(sampleAuction);
    }

    @AfterEach
    void tearDown() {
        auctionManager.clearAll();
        DBConnection.resetInstance();
    }

    @Test
    @DisplayName("1. Kiểm tra đóng gói (Serialize) và giải mã (Parse) bản tin JSON Request/Response")
    void testJsonProtocolSerializationAndDeserialization() {
        SocketRequest originalReq = SocketRequest.of(ActionType.PLACE_BID, "BIDDER-99", "AUC-NET-01")
                .withRequestId("REQ-TEST-01")
                .putPayload("amount", 25_000_000.0)
                .putPayload("username", "nguyen_hoang_viet")
                .putPayload("note", "Đặt giá \"đặc biệt\" hợp lệ");

        String jsonReq = originalReq.toJson();
        assertNotNull(jsonReq);
        assertFalse(jsonReq.contains("\n"), "Bản tin JSON truyền qua Socket phải nằm gọn trên 1 dòng!");

        SocketRequest parsedReq = SocketRequest.fromJson(jsonReq);
        assertEquals("REQ-TEST-01", parsedReq.getRequestId());
        assertEquals(ActionType.PLACE_BID, parsedReq.getAction());
        assertEquals("BIDDER-99", parsedReq.getUserId());
        assertEquals("AUC-NET-01", parsedReq.getAuctionId());
        assertEquals(25_000_000.0, parsedReq.getRequiredPayloadDouble("amount"));
        assertEquals("nguyen_hoang_viet", parsedReq.getPayloadString("username"));
        assertEquals("Đặt giá \"đặc biệt\" hợp lệ", parsedReq.getPayloadString("note"));

        SocketResponse originalResp = SocketResponse.ok(parsedReq, "Đặt giá thành công!")
                .putData("currentHighestBid", 25_000_000.0)
                .putData("timeExtended", true);

        String jsonResp = originalResp.toJson();
        SocketResponse parsedResp = SocketResponse.fromJson(jsonResp);
        assertTrue(parsedResp.isSuccess());
        assertEquals("REQ-TEST-01", parsedResp.getRequestId());
        assertEquals(ActionType.PLACE_BID, parsedResp.getAction());
        assertEquals("Đặt giá thành công!", parsedResp.getMessage());
        assertEquals(Boolean.TRUE, parsedResp.getData().get("timeExtended"));
    }

    @Test
    @DisplayName("2. Kiểm tra điều phối JSON qua ClientHandler: LOGIN, GET_AUCTIONS, PLACE_BID, AUTO_BID & Bắt lỗi")
    void testClientHandlerJsonDispatchAndErrorHandling() {
        SocketBroadcastManager broadcastManager = new SocketBroadcastManager();
        ClientHandler handler = new ClientHandler(null, auctionManager, broadcastManager, new ConcurrentHashMap<>());

        // Bước 1: Gửi gói tin LOGIN
        String loginJson = SocketRequest.of(ActionType.LOGIN, "BIDDER-VIET", null)
                .putPayload("username", "hoang_viet")
                .putPayload("password", "test-password")
                .toJson();
        SocketResponse loginResp = handler.processJsonMessage(loginJson);
        assertTrue(loginResp.isSuccess());
        assertEquals("BIDDER-VIET", loginResp.getData().get("userId"));

        // Bước 2: Gửi gói tin PLACE_BID hợp lệ (20.000.000 VNĐ)
        String bidJson = SocketRequest.of(ActionType.PLACE_BID, "BIDDER-VIET", "AUC-NET-01")
                .putPayload("amount", 20_000_000.0)
                .toJson();
        SocketResponse bidResp = handler.processJsonMessage(bidJson);
        assertTrue(bidResp.isSuccess());
        assertEquals(20_000_000.0, sampleAuction.getCurrentHighestBid());

        assertTrue(handler.processJsonMessage(SocketRequest.of(ActionType.LOGIN)
                .putPayload("username", "nhat_nam")
                .putPayload("password", "test-password").toJson()).isSuccess());

        // Bước 3: Người thứ 2 đặt giá thấp hơn mức tối thiểu -> phải trả về SocketResponse(success=false)
        String invalidBidJson = SocketRequest.of(ActionType.PLACE_BID, "BIDDER-NAM", "AUC-NET-01")
                .putPayload("username", "nhat_nam")
                .putPayload("amount", 20_500_000.0) // Bước giá tối thiểu là 1.000.000 -> cần >= 21.000.000
                .toJson();
        SocketResponse errorResp = handler.processJsonMessage(invalidBidJson);
        assertFalse(errorResp.isSuccess(), "Đặt giá thiếu bước giá tối thiểu phải trả về success = false!");
        assertTrue(errorResp.getMessage().contains("không hợp lệ"));

        // Bước 4: Người thứ 2 đăng ký AUTO_BID qua JSON (maxBid = 26.000.000, increment = 1.000.000)
        String autoBidJson = SocketRequest.of(ActionType.AUTO_BID, "BIDDER-NAM", "AUC-NET-01")
                .putPayload("username", "nhat_nam")
                .putPayload("maxBid", 26_000_000.0)
                .putPayload("increment", 1_000_000.0)
                .toJson();
        SocketResponse autoBidResp = handler.processJsonMessage(autoBidJson);
        assertTrue(autoBidResp.isSuccess());
        assertEquals("BIDDER-NAM", sampleAuction.getCurrentWinnerId());
        assertEquals(21_000_000.0, sampleAuction.getCurrentHighestBid());
    }

    @Test
    @DisplayName("3. Kiểm tra End-to-End Socket Server & Realtime Broadcast (Observer không dùng polling)")
    void testEndToEndSocketServerAndRealtimeBroadcast() throws Exception {
        // Sử dụng port = 0 để hệ điều hành tự cấp phát cổng trống khả dụng
        try (AuctionServer server = new AuctionServer(0)) {
            server.start();
            int port = server.getLocalPort();
            assertTrue(port > 0);

            CountDownLatch watcherReady = new CountDownLatch(1);
            CountDownLatch broadcastReceived = new CountDownLatch(1);
            AtomicReference<SocketResponse> pushedNotification = new AtomicReference<>();

            // Luồng Client 1: Mở kết nối Socket, gửi lệnh WATCH_AUCTION và ngồi chờ gói tin Push từ Server
            Thread watcherClientThread = new Thread(() -> {
                try (Socket watcherSocket = new Socket("127.0.0.1", port);
                     PrintWriter out = new PrintWriter(
                             new OutputStreamWriter(watcherSocket.getOutputStream(), StandardCharsets.UTF_8), true);
                     BufferedReader in = new BufferedReader(
                             new InputStreamReader(watcherSocket.getInputStream(), StandardCharsets.UTF_8))) {

                    // Gửi yêu cầu đăng ký xem phiên AUC-NET-01
                    SocketRequest watchReq = SocketRequest.of(ActionType.WATCH_AUCTION, "WATCHER-01", "AUC-NET-01");
                    out.println(watchReq.toJson());

                    // Đọc phản hồi xác nhận WATCH_AUCTION thành công
                    String ackLine = in.readLine();
                    SocketResponse ackResp = SocketResponse.fromJson(ackLine);
                    if (ackResp.isSuccess()) {
                        watcherReady.countDown();
                    }

                    // Ngồi lắng nghe gói tin Realtime Broadcast (KHÔNG POLLING!)
                    String pushLine = in.readLine();
                    if (pushLine != null) {
                        pushedNotification.set(SocketResponse.fromJson(pushLine));
                        broadcastReceived.countDown();
                    }
                } catch (Exception ignored) {
                }
            });
            watcherClientThread.setDaemon(true);
            watcherClientThread.start();

            assertTrue(watcherReady.await(5, TimeUnit.SECONDS), "Client 1 phải đăng ký WATCH_AUCTION thành công!");

            // Luồng Client 2: Kết nối vào Server và gửi lệnh PLACE_BID
            try (Socket bidderSocket = new Socket("127.0.0.1", port);
                 PrintWriter out = new PrintWriter(
                         new OutputStreamWriter(bidderSocket.getOutputStream(), StandardCharsets.UTF_8), true);
                 BufferedReader in = new BufferedReader(
                         new InputStreamReader(bidderSocket.getInputStream(), StandardCharsets.UTF_8))) {

                out.println(SocketRequest.of(ActionType.LOGIN)
                        .putPayload("username", "viet_pro_bidder")
                        .putPayload("password", "test-password").toJson());
                assertTrue(SocketResponse.fromJson(in.readLine()).isSuccess());

                SocketRequest bidReq = SocketRequest.of(ActionType.PLACE_BID, "BIDDER-02", "AUC-NET-01")
                        .putPayload("username", "viet_pro_bidder")
                        .putPayload("amount", 22_000_000.0);
                out.println(bidReq.toJson());

                String firstLine = in.readLine();
                assertNotNull(firstLine);
            }

            // Kiểm chứng: Client 1 ngay lập tức nhận được gói tin Realtime Broadcast BID_UPDATE từ Server!
            assertTrue(broadcastReceived.await(5, TimeUnit.SECONDS),
                    "Client 1 đang xem phiên phải nhận được thông báo BID_UPDATE tức thời qua Socket!");
            SocketResponse push = pushedNotification.get();
            assertNotNull(push);
            assertEquals(ActionType.BID_UPDATE, push.getAction());
            assertEquals("AUC-NET-01", push.getAuctionId());
            assertEquals("BIDDER-02", push.getData().get("currentWinnerId"));
            assertEquals(22_000_000.0, ((Number) push.getData().get("currentHighestBid")).doubleValue());
        }
    }

    @Test
    @DisplayName("4. Kiểm tra ClientHandler giữ nguyên requestId khi nhận Action không được hỗ trợ")
    void testUnknownActionPreservesRequestId() {
        ClientHandler handler = new ClientHandler(
                null,
                AuctionManager.getInstance(),
                new SocketBroadcastManager(),
                new ConcurrentHashMap<>());

        String rawJson = "{\"requestId\":\"REQ-UNKNOWN-01\",\"action\":\"FUTURE_UNSUPPORTED_ACTION\",\"userId\":\"U1\"}";
        SocketResponse response = handler.processJsonMessage(rawJson);

        assertFalse(response.isSuccess());
        assertEquals("REQ-UNKNOWN-01", response.getRequestId(),
                "Phản hồi lỗi khi action không được hỗ trợ vẫn phải giữ nguyên requestId!");
        assertEquals(ActionType.ERROR, response.getAction());
        assertTrue(response.getMessage().contains("FUTURE_UNSUPPORTED_ACTION"));
    }

    @Test
    @DisplayName("5. Kiểm tra AuctionSocketClient xử lý ERROR thiếu requestId từ Server cũ và Timeout sạch không hiện null")
    void testSocketClientHandlesLegacyNullRequestIdErrorAndCleanTimeout() throws Exception {
        try (ServerSocket mockServer = new ServerSocket(0)) {
            int port = mockServer.getLocalPort();
            Thread serverThread = new Thread(() -> {
                try (Socket clientSocket = mockServer.accept();
                     BufferedReader in = new BufferedReader(
                             new InputStreamReader(clientSocket.getInputStream(), StandardCharsets.UTF_8));
                     PrintWriter out = new PrintWriter(
                             new OutputStreamWriter(clientSocket.getOutputStream(), StandardCharsets.UTF_8), true)) {

                    // Request 1: giả lập Server cũ trả về ERROR với requestId = null cho GET_WALLET
                    String firstReq = in.readLine();
                    if (firstReq != null) {
                        out.println("{\"requestId\":null,\"action\":\"ERROR\",\"success\":false,"
                                + "\"message\":\"Hành động không hợp lệ hoặc không được hỗ trợ: GET_WALLET\","
                                + "\"auctionId\":null,\"timestamp\":\"2026-12-03T01:00:00\",\"data\":{}}");
                    }

                    // Request 2: cố tình không trả lời để kiểm tra thông báo timeout không chứa 'null'
                    String secondReq = in.readLine();
                    if (secondReq != null) {
                        Thread.sleep(2000);
                    }
                } catch (Exception ignored) {
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            try (AuctionSocketClient client = new AuctionSocketClient("127.0.0.1", port)) {
                client.connect();

                long start = System.currentTimeMillis();
                SocketRequest walletReq = SocketRequest.of(ActionType.GET_WALLET, "USER-1", null);
                SocketResponse legacyErrorResp = client.sendRequest(walletReq, 5_000L);
                long elapsed = System.currentTimeMillis() - start;

                assertFalse(legacyErrorResp.isSuccess());
                assertEquals(walletReq.getRequestId(), legacyErrorResp.getRequestId());
                assertTrue(elapsed < 2_500L, "Client phải nhận lỗi từ Server cũ ngay lập tức thay vì chờ timeout!");
                assertTrue(legacyErrorResp.getMessage().contains("GET_WALLET"));
                assertFalse(legacyErrorResp.getMessage().contains("null"));

                SocketRequest switchReq = SocketRequest.of(ActionType.SWITCH_ROLE, "USER-1", null);
                SocketResponse timeoutResp = client.sendRequest(switchReq, 600L);

                assertFalse(timeoutResp.isSuccess());
                assertNotNull(timeoutResp.getMessage());
                assertTrue(timeoutResp.getMessage().contains("Quá thời gian chờ phản hồi từ Server"));
                assertFalse(timeoutResp.getMessage().contains("null"),
                        "Thông báo timeout không được chứa chuỗi ': null'!");
            }
        }
    }

    @Test
    @DisplayName("6. Kiểm tra truy vấn gom batch Admin (không N+1 query) trả đủ balance, locked và warnings")
    void testBatchAdminQueriesAndAdminGetUsersResponse() {
        UserDAO userDAO = new UserDAO();
        WarningDAO warningDAO = new WarningDAO();

        Admin admin = new Admin("ADM-BATCH-01", "admin_batch", PasswordUtil.hashPassword("admin123"), "admin@bidion.vn");
        Bidder warnedBidder = new Bidder("BID-BATCH-01", "warned_user", PasswordUtil.hashPassword("pass123"), "w@bidion.vn", 7_500_000.0);
        Seller seller = new Seller("SEL-BATCH-01", "seller_batch", PasswordUtil.hashPassword("pass123"), "s@bidion.vn");

        userDAO.save(admin);
        userDAO.save(warnedBidder);
        userDAO.save(seller);
        userDAO.setUserLocked(warnedBidder.getId(), true);
        warningDAO.createWarning(warnedBidder.getId(), admin.getId(), "Spam giá đấu", LocalDateTime.now());

        Map<String, String> names = userDAO.findUsernamesByIds(List.of(seller.getId(), warnedBidder.getId(), "MISSING"));
        assertEquals("seller_batch", names.get(seller.getId()));
        assertEquals("warned_user", names.get(warnedBidder.getId()));
        assertFalse(names.containsKey("MISSING"));

        ClientHandler handler = new ClientHandler(
                null,
                AuctionManager.getInstance(),
                new SocketBroadcastManager(),
                new ConcurrentHashMap<>());
        SocketResponse loginResp = handler.processJsonMessage(SocketRequest.of(ActionType.LOGIN)
                .putPayload("username", "admin_batch")
                .putPayload("password", "admin123")
                .toJson());
        assertTrue(loginResp.isSuccess());

        SocketResponse usersResp = handler.processJsonMessage(SocketRequest.of(ActionType.ADMIN_GET_USERS).toJson());
        assertTrue(usersResp.isSuccess());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> users = (List<Map<String, Object>>) usersResp.getData().get("users");
        assertNotNull(users);

        Map<String, Object> target = users.stream()
                .filter(u -> "BID-BATCH-01".equals(u.get("userId")))
                .findFirst()
                .orElseThrow();
        assertEquals(7_500_000.0, ((Number) target.get("balance")).doubleValue());
        assertEquals(Boolean.TRUE, target.get("locked"));
        assertEquals(1, ((Number) target.get("activeWarnings")).intValue());
        assertEquals("Spam giá đấu", target.get("latestWarningReason"));
    }

    @Test
    @DisplayName("7. Kiểm tra Heartbeat PING tự động phát hiện và đóng kết nối half-open im lặng")
    void testSocketClientHeartbeatDetectsSilentServerAndClosesSocket() throws Exception {
        try (ServerSocket silentServer = new ServerSocket(0)) {
            int port = silentServer.getLocalPort();
            Thread acceptThread = new Thread(() -> {
                try (Socket ignored = silentServer.accept()) {
                    Thread.sleep(3000);
                } catch (Exception ignored) {
                }
            });
            acceptThread.setDaemon(true);
            acceptThread.start();

            try (AuctionSocketClient client = new AuctionSocketClient("127.0.0.1", port)) {
                client.connect();
                assertTrue(client.isConnected());

                // Kích hoạt heartbeat chu kỳ ngắn để kiểm chứng phát hiện socket im lặng (half-open)
                client.startHeartbeat(120L, 500L);

                long deadline = System.currentTimeMillis() + 2500L;
                while (client.isConnected() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(40);
                }
                assertFalse(client.isConnected(),
                        "Heartbeat phải tự đóng kết nối khi Server không phản hồi PING!");
            }
        }
    }

    /**
     * Cho phép chạy trực tiếp bộ kiểm thử Hạ tầng mạng Socket & Giao thức JSON từ IDE/CLI.
     */
    public static void main(String[] args) throws Exception {
        SocketNetworkAndAlgorithmTest suite = new SocketNetworkAndAlgorithmTest();
        String[] testNames = {
                "1. testJsonProtocolSerializationAndDeserialization",
                "2. testClientHandlerJsonDispatchAndErrorHandling",
                "3. testEndToEndSocketServerAndRealtimeBroadcast",
                "4. testUnknownActionPreservesRequestId",
                "5. testSocketClientHandlesLegacyNullRequestIdErrorAndCleanTimeout",
                "6. testBatchAdminQueriesAndAdminGetUsersResponse",
                "7. testSocketClientHeartbeatDetectsSilentServerAndClosesSocket"
        };
        Runnable[] tests = {
                suite::testJsonProtocolSerializationAndDeserialization,
                suite::testClientHandlerJsonDispatchAndErrorHandling,
                () -> {
                    try {
                        suite.testEndToEndSocketServerAndRealtimeBroadcast();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                },
                suite::testUnknownActionPreservesRequestId,
                () -> {
                    try {
                        suite.testSocketClientHandlesLegacyNullRequestIdErrorAndCleanTimeout();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                },
                suite::testBatchAdminQueriesAndAdminGetUsersResponse,
                () -> {
                    try {
                        suite.testSocketClientHeartbeatDetectsSilentServerAndClosesSocket();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }
        };

        System.out.println("==================================================================");
        System.out.println(" RUNNING SOCKET NETWORK, JSON PROTOCOL & REALTIME BROADCAST SUITE");
        System.out.println("==================================================================");
        int passed = 0;
        for (int i = 0; i < tests.length; i++) {
            suite.setUp();
            long start = System.currentTimeMillis();
            try {
                tests[i].run();
                long elapsed = System.currentTimeMillis() - start;
                System.out.printf("[PASS] %s (%d ms)%n", testNames[i], elapsed);
                passed++;
            } finally {
                suite.tearDown();
            }
        }
        System.out.println("==================================================================");
        System.out.printf(" RESULT: %d/%d TESTS PASSED SUCCESSFULLY!%n", passed, tests.length);
        System.out.println("==================================================================");
    }
}
