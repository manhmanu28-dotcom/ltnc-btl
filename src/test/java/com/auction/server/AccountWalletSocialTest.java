package com.auction.server;

import com.auction.client.service.AccountClientService;
import com.auction.server.dao.AuctionDAO;
import com.auction.server.dao.UserDAO;
import com.auction.server.database.DBConnection;
import com.auction.server.model.entity.Bidder;
import com.auction.server.model.entity.Seller;
import com.auction.server.network.AuctionServer;
import com.auction.server.network.AuctionSocketClient;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;
import com.auction.server.service.AuctionManager;
import com.auction.server.service.EmailOtpService;
import com.auction.server.util.PasswordUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử toàn diện End-to-End cho 4 nhóm tính năng mới:
 * 1) Đăng ký 2 bước xác minh OTP qua Email
 * 2) Cập nhật thông tin cá nhân & chuyển đổi vai trò BIDDER <-> SELLER đúng phân quyền
 * 3) Trang cá nhân Seller, theo dõi người bán & thông báo tức thời khi Seller đăng sản phẩm mới
 * 4) Ví tiền Nạp / Rút với bảng lịch sử 3 cột (Mã GD, Biến động +/-, Số dư sau GD)
 */
class AccountWalletSocialTest {

    @TempDir
    Path tempDir;

    private AuctionServer server;
    private final Map<String, String> capturedOtps = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        DBConnection.resetInstance();
        DBConnection.getInstance("jdbc:sqlite:" + tempDir.resolve("account-social-wallet.db"));
        AuctionManager.getInstance().clearAll();

        capturedOtps.clear();
        EmailOtpService.getInstance().clearAll();
        EmailOtpService.getInstance().setResendCooldown(Duration.ZERO);
        EmailOtpService.getInstance().setEmailSender((toEmail, username, otpCode) ->
                capturedOtps.put(toEmail.toLowerCase(), otpCode));

        UserDAO userDAO = new UserDAO();
        String hash = PasswordUtil.hashPassword("Password123!");
        userDAO.create(new Seller("SELLER-01", "shop_seller", hash, "seller@example.com"));
        userDAO.create(new Bidder("BIDDER-01", "minh_bidder", hash, "bidder@example.com", 10_000_000));

        server = new AuctionServer(0);
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.close();
        }
        AuctionManager.getInstance().clearAll();
        EmailOtpService.getInstance().clearAll();
        EmailOtpService.getInstance().resetDefaultSender();
        DBConnection.resetInstance();
    }

    private AuctionSocketClient connectAndLogin(String username, String password) throws Exception {
        AuctionSocketClient client = new AuctionSocketClient("127.0.0.1", server.getLocalPort());
        client.connect();
        SocketResponse loginResp = client.sendRequest(SocketRequest.of(ActionType.LOGIN)
                .putPayload("username", username)
                .putPayload("password", password));
        assertTrue(loginResp.isSuccess(), loginResp.getMessage());
        return client;
    }

    private String approvePendingByAdmin(String pendingId) throws Exception {
        try (AuctionSocketClient adminClient = connectAndLogin("BIDION", "123")) {
            SocketResponse approveResp = adminClient.sendRequest(SocketRequest.of(ActionType.ADMIN_APPROVE_AUCTION)
                    .putPayload("pendingId", pendingId));
            assertTrue(approveResp.isSuccess(), approveResp.getMessage());
            return String.valueOf(((Map<?, ?>) approveResp.getData().get("auction")).get("auctionId"));
        }
    }

    @Test
    @DisplayName("1. Đăng ký 3 bước Email -> OTP -> Đặt mật khẩu cho đồng thời nhiều người dùng khác nhau")
    void twoStepEmailOtpRegistrationEnforcedStrictly() throws Exception {
        try (AuctionSocketClient client = new AuctionSocketClient("127.0.0.1", server.getLocalPort())) {
            client.connect();

            // Bước 1: Kiểm tra chặn tên đăng nhập trùng hoặc tên Admin BIDION ngay trước khi gửi OTP
            String targetEmail = "khachhang.moi@example.com";
            assertFalse(client.sendRequest(SocketRequest.of(ActionType.REQUEST_REGISTER_OTP)
                    .putPayload("username", "minh_bidder")
                    .putPayload("email", targetEmail)).isSuccess());
            assertFalse(client.sendRequest(SocketRequest.of(ActionType.REQUEST_REGISTER_OTP)
                    .putPayload("username", "BIDION")
                    .putPayload("email", targetEmail)).isSuccess());
            assertNull(capturedOtps.get(targetEmail));

            // Bước 1: Nhập Tên đăng nhập hợp lệ + Email -> gửi OTP đến đúng email đó
            SocketResponse step1 = client.sendRequest(SocketRequest.of(ActionType.REQUEST_REGISTER_OTP)
                    .putPayload("username", "khach_moi")
                    .putPayload("email", targetEmail));
            assertTrue(step1.isSuccess(), step1.getMessage());

            String otp = capturedOtps.get(targetEmail);
            assertNotNull(otp);
            assertEquals(6, otp.length());

            // Bước 2: Nhập sai OTP -> bị chặn ngay, chưa cho sang bước thiết lập mật khẩu
            String wrong = otp.equals("123456") ? "654321" : "123456";
            SocketResponse badOtp = client.sendRequest(SocketRequest.of(ActionType.VERIFY_REGISTER_OTP)
                    .putPayload("email", targetEmail)
                    .putPayload("otpCode", wrong));
            assertFalse(badOtp.isSuccess());

            // Bước 2: Nhập đúng OTP -> nhận verificationToken để sang Bước 3 đặt mật khẩu
            SocketResponse step2 = client.sendRequest(SocketRequest.of(ActionType.VERIFY_REGISTER_OTP)
                    .putPayload("email", targetEmail)
                    .putPayload("otpCode", otp));
            assertTrue(step2.isSuccess(), step2.getMessage());
            String token = String.valueOf(step2.getData().get("verificationToken"));
            assertNotNull(token);
            assertFalse(token.isBlank());

            // Dùng token cho email khác -> bị chặn
            SocketResponse wrongEmail = client.sendRequest(SocketRequest.of(ActionType.REGISTER)
                    .putPayload("username", "khach_moi")
                    .putPayload("password", "SecretPass99")
                    .putPayload("email", "other@example.com")
                    .putPayload("verificationToken", token));
            assertFalse(wrongEmail.isSuccess());

            // Bước 3: Thiết lập tên đăng nhập & mật khẩu với đúng email + token -> thành công
            SocketResponse step3 = client.sendRequest(SocketRequest.of(ActionType.REGISTER)
                    .putPayload("username", "khach_moi")
                    .putPayload("password", "SecretPass99")
                    .putPayload("email", targetEmail)
                    .putPayload("verificationToken", token));
            assertTrue(step3.isSuccess(), step3.getMessage());

            // Không thể dùng lại token cũ
            SocketResponse replay = client.sendRequest(SocketRequest.of(ActionType.REGISTER)
                    .putPayload("username", "khach_moi_2")
                    .putPayload("password", "SecretPass99")
                    .putPayload("email", targetEmail)
                    .putPayload("verificationToken", token));
            assertFalse(replay.isSuccess());
        }

        // Nhiều người dùng đăng ký song song với nhiều email khác nhau (không giới hạn 1 người)
        int userCount = 5;
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        java.util.concurrent.CopyOnWriteArrayList<Throwable> errors = new java.util.concurrent.CopyOnWriteArrayList<>();
        for (int i = 1; i <= userCount; i++) {
            final int idx = i;
            Thread t = new Thread(() -> {
                try (AuctionSocketClient c = new AuctionSocketClient("127.0.0.1", server.getLocalPort())) {
                    c.connect();
                    String mail = "user" + idx + "@multi.example.com";
                    String uname = "multi_user_" + idx;
                    String pass = "MultiPass_" + idx + "99";

                    assertTrue(c.sendRequest(SocketRequest.of(ActionType.REQUEST_REGISTER_OTP)
                            .putPayload("email", mail)).isSuccess());
                    String code = capturedOtps.get(mail);
                    assertNotNull(code);

                    SocketResponse v = c.sendRequest(SocketRequest.of(ActionType.VERIFY_REGISTER_OTP)
                            .putPayload("email", mail)
                            .putPayload("otpCode", code));
                    assertTrue(v.isSuccess(), v.getMessage());

                    String tok = String.valueOf(v.getData().get("verificationToken"));
                    SocketResponse reg = c.sendRequest(SocketRequest.of(ActionType.REGISTER)
                            .putPayload("username", uname)
                            .putPayload("password", pass)
                            .putPayload("email", mail)
                            .putPayload("verificationToken", tok));
                    assertTrue(reg.isSuccess(), reg.getMessage());

                    SocketResponse login = c.sendRequest(SocketRequest.of(ActionType.LOGIN)
                            .putPayload("username", uname)
                            .putPayload("password", pass));
                    assertTrue(login.isSuccess(), login.getMessage());
                } catch (Throwable ex) {
                    errors.add(ex);
                }
            });
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            t.join(10_000);
        }
        assertTrue(errors.isEmpty(), "Đăng ký nhiều người song song không được lỗi: " + errors);
    }

    @Test
    @DisplayName("2. Cập nhật thông tin cá nhân & chuyển đổi vai trò BIDDER <-> SELLER đúng phân quyền")
    void profileUpdateAndRoleSwitchingEnforcesPermissions() throws Exception {
        try (AuctionSocketClient client = connectAndLogin("minh_bidder", "Password123!")) {
            AccountClientService account = new AccountClientService(client);

            // Cập nhật hồ sơ cá nhân
            account.updateProfile("Nguyễn Quang Minh", "minh.updated@example.com", "0901234567", "Sưu tầm skin hiếm");
            var profile = account.getProfile();
            assertEquals("Nguyễn Quang Minh", profile.displayName());
            assertEquals("minh.updated@example.com", profile.email());
            assertEquals("0901234567", profile.phone());
            assertEquals("Sưu tầm skin hiếm", profile.bio());
            assertEquals("BIDDER", profile.role());
            assertTrue(profile.canBid());
            assertFalse(profile.canCreateAuction());

            // BIDDER không được đăng bán sản phẩm
            SocketResponse forbiddenCreate = client.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "AK-47 Redline")
                    .putPayload("category", "ELECTRONICS")
                    .putPayload("startingPrice", 1_000_000.0)
                    .putPayload("minIncrement", 100_000.0));
            assertFalse(forbiddenCreate.isSuccess());

            // Không được tự nâng cấp lên ADMIN
            assertThrows(IOException.class, () -> account.switchRole("ADMIN"));

            // Chuyển sang SELLER -> bảo toàn số dư ví 10,000,000 VNĐ, mở quyền đăng bán và chặn quyền đặt giá
            var switched = account.switchRole("SELLER");
            assertEquals("SELLER", switched.role());
            assertFalse(switched.canBid());
            assertTrue(switched.canCreateAuction());
            assertEquals(10_000_000.0, switched.balance(), 0.01);

            SocketResponse allowedCreate = client.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "AWP Dragon Lore")
                    .putPayload("category", "ELECTRONICS")
                    .putPayload("startingPrice", 5_000_000.0)
                    .putPayload("minIncrement", 500_000.0));
            assertTrue(allowedCreate.isSuccess(), allowedCreate.getMessage());
            assertEquals(Boolean.TRUE, allowedCreate.getData().get("queued"));
            String approvedAuctionId = approvePendingByAdmin(String.valueOf(allowedCreate.getData().get("pendingId")));

            // SELLER không được đặt giá
            SocketResponse forbiddenBid = client.sendRequest(SocketRequest.of(ActionType.PLACE_BID,
                            "BIDDER-01", approvedAuctionId)
                    .putPayload("amount", 6_000_000.0));
            assertFalse(forbiddenBid.isSuccess());

            // Chuyển ngược về BIDDER -> số dư ví vẫn còn nguyên 10,000,000 VNĐ
            var switchedBack = account.switchRole("BIDDER");
            assertEquals("BIDDER", switchedBack.role());
            assertTrue(switchedBack.canBid());
            assertEquals(10_000_000.0, switchedBack.balance(), 0.01);
        }
    }

    @Test
    @DisplayName("3. Theo dõi Seller -> Xem trang cá nhân & nhận thông báo Realtime ngay khi Seller đăng sản phẩm mới")
    void followSellerReceivesInstantNotificationAndListsAuctions() throws Exception {
        try (AuctionSocketClient bidderClient = connectAndLogin("minh_bidder", "Password123!");
             AuctionSocketClient sellerClient = connectAndLogin("shop_seller", "Password123!")) {

            AccountClientService bidderAccount = new AccountClientService(bidderClient);

            // Bidder vào trang Seller và bấm Theo dõi
            var beforeFollow = bidderAccount.getSellerProfile("SELLER-01");
            assertFalse(beforeFollow.following());
            assertEquals(0, beforeFollow.followerCount());

            bidderAccount.followSeller("SELLER-01");
            var afterFollow = bidderAccount.getSellerProfile("SELLER-01");
            assertTrue(afterFollow.following());
            assertEquals(1, afterFollow.followerCount());
            assertEquals("minh_bidder", afterFollow.followers().get(0).username());

            // Đăng ký lắng nghe Realtime NOTIFY_UPDATE trên Bidder client
            CountDownLatch notifLatch = new CountDownLatch(1);
            AtomicReference<SocketResponse> pushedNotif = new AtomicReference<>();
            bidderClient.addRealtimeListener(resp -> {
                if (resp != null && resp.getAction() == ActionType.NOTIFY_UPDATE) {
                    pushedNotif.set(resp);
                    notifLatch.countDown();
                }
            });

            // Seller đăng bán sản phẩm mới -> vào hàng đợi chờ Admin duyệt
            SocketResponse created = sellerClient.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "Karambit Doppler Sapphire")
                    .putPayload("description", "Float 0.008 cực hiếm")
                    .putPayload("category", "ART")
                    .putPayload("startingPrice", 25_000_000.0)
                    .putPayload("minIncrement", 1_000_000.0));
            assertTrue(created.isSuccess(), created.getMessage());
            assertEquals(Boolean.TRUE, created.getData().get("queued"));
            approvePendingByAdmin(String.valueOf(created.getData().get("pendingId")));

            // Bidder lập tức nhận được thông báo Realtime ngay khi Admin duyệt mở bán sản phẩm của Seller đang theo dõi
            assertTrue(notifLatch.await(5, TimeUnit.SECONDS),
                    "Người theo dõi phải nhận được thông báo NOTIFY_UPDATE ngay lập tức khi Seller có sản phẩm được duyệt mở bán!");
            assertNotNull(pushedNotif.get());
            assertTrue(pushedNotif.get().getMessage().contains("Karambit Doppler Sapphire"));

            // Kiểm tra danh sách thông báo lưu trong DB & đánh dấu đã đọc
            var feed = bidderAccount.getNotifications();
            assertEquals(1, feed.unreadCount());
            assertEquals(1, feed.items().size());
            assertTrue(feed.items().get(0).message().contains("Karambit Doppler Sapphire"));

            bidderAccount.markAllNotificationsRead();
            assertEquals(0, bidderAccount.getNotifications().unreadCount());

            // Vào lại trang cá nhân Seller -> thấy sản phẩm đã đăng bán
            var sellerProfile = bidderAccount.getSellerProfile("SELLER-01");
            assertEquals(1, sellerProfile.listedAuctions().size());
            assertEquals("Karambit Doppler Sapphire", sellerProfile.listedAuctions().get(0).title());
        }
    }

    @Test
    @DisplayName("4. Ví tiền Nạp / Rút: ghi nhận Mã GD, loại DEPOSIT/WITHDRAW, Số dư sau GD và chặn rút quá số dư khả dụng")
    void walletDepositWithdrawTracksLedgerAndRespectsEscrow() throws Exception {
        try (AuctionSocketClient bidderClient = connectAndLogin("minh_bidder", "Password123!");
             AuctionSocketClient sellerClient = connectAndLogin("shop_seller", "Password123!")) {

            AccountClientService wallet = new AccountClientService(bidderClient);

            // Nạp thêm 5,000,000 -> tổng 15,000,000
            var afterDeposit = wallet.deposit(5_000_000.0, "Nạp thử nghiệm");
            assertEquals(15_000_000.0, afterDeposit.balance(), 0.01);
            assertEquals(1, afterDeposit.transactions().size());
            var depTx = afterDeposit.transactions().get(0);
            assertTrue(depTx.transactionId().startsWith("TXN-"));
            assertTrue(depTx.isDeposit());
            assertEquals(5_000_000.0, depTx.amount(), 0.01);
            assertEquals(15_000_000.0, depTx.balanceAfter(), 0.01);

            // Rút 3,000,000 -> còn 12,000,000
            var afterWithdraw = wallet.withdraw(3_000_000.0, "Rút thử nghiệm");
            assertEquals(12_000_000.0, afterWithdraw.balance(), 0.01);
            assertEquals(2, afterWithdraw.transactions().size());
            var wTx = afterWithdraw.transactions().get(0); // Mới nhất lên đầu
            assertTrue(wTx.transactionId().startsWith("TXN-"));
            assertFalse(wTx.isDeposit());
            assertEquals("WITHDRAW", wTx.type());
            assertEquals(3_000_000.0, wTx.amount(), 0.01);
            assertEquals(12_000_000.0, wTx.balanceAfter(), 0.01);

            // Seller mở phiên -> Admin duyệt -> Bidder đặt giá 8,000,000 -> phong tỏa 8,000,000, khả dụng chỉ còn 4,000,000
            SocketResponse created = sellerClient.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "M4A1-S Printstream")
                    .putPayload("category", "ELECTRONICS")
                    .putPayload("startingPrice", 7_000_000.0)
                    .putPayload("minIncrement", 500_000.0));
            assertTrue(created.isSuccess(), created.getMessage());
            String auctionId = approvePendingByAdmin(String.valueOf(created.getData().get("pendingId")));

            SocketResponse bidResp = bidderClient.sendRequest(SocketRequest.of(ActionType.PLACE_BID, "BIDDER-01", auctionId)
                    .putPayload("amount", 8_000_000.0));
            assertTrue(bidResp.isSuccess(), bidResp.getMessage());

            // Không thể rút 5,000,000 vì số dư khả dụng chỉ còn 4,000,000
            assertThrows(IOException.class, () -> wallet.withdraw(5_000_000.0, "Vượt quá khả dụng"));

            // Không thể đổi sang SELLER khi đang bị phong tỏa tiền đặt giá
            assertThrows(IOException.class, () -> wallet.switchRole("SELLER"));

            // Rút 2,000,000 (<= 4,000,000 khả dụng) -> thành công, tổng còn 10,000,000
            var afterSecondWithdraw = wallet.withdraw(2_000_000.0, "Rút hợp lệ");
            assertEquals(10_000_000.0, afterSecondWithdraw.balance(), 0.01);
            assertEquals(2_000_000.0, afterSecondWithdraw.availableBalance(), 0.01);
            assertEquals(8_000_000.0, afterSecondWithdraw.heldBalance(), 0.01);
        }
    }

    @Test
    @DisplayName("5. Quên mật khẩu 3 bước Email -> OTP -> Đặt mật khẩu mới: sai OTP bị chặn, đúng OTP đổi mật khẩu thành công")
    void forgotPasswordThreeStepOtpFlowWorksAndCannotBeBypassed() throws Exception {
        try (AuctionSocketClient client = new AuctionSocketClient("127.0.0.1", server.getLocalPort())) {
            client.connect();

            // Email chưa tồn tại -> từ chối gửi OTP
            SocketResponse unknownEmail = client.sendRequest(SocketRequest.of(ActionType.REQUEST_PASSWORD_RESET_OTP)
                    .putPayload("email", "khong.ton.tai@example.com"));
            assertFalse(unknownEmail.isSuccess());

            // Bước 1: Gửi OTP khôi phục tới email đã đăng ký (bidder@example.com của minh_bidder)
            String email = "bidder@example.com";
            SocketResponse step1 = client.sendRequest(SocketRequest.of(ActionType.REQUEST_PASSWORD_RESET_OTP)
                    .putPayload("email", email));
            assertTrue(step1.isSuccess(), step1.getMessage());

            String otp = capturedOtps.get(email);
            assertNotNull(otp);
            assertTrue(otp.matches("\\d{6}"));

            // Bước 2: Nhập sai OTP -> bị chặn
            String wrongOtp = otp.equals("111111") ? "222222" : "111111";
            SocketResponse badOtp = client.sendRequest(SocketRequest.of(ActionType.VERIFY_PASSWORD_RESET_OTP)
                    .putPayload("email", email)
                    .putPayload("otpCode", wrongOtp));
            assertFalse(badOtp.isSuccess());

            // Bước 2: Nhập đúng OTP -> nhận resetToken
            SocketResponse step2 = client.sendRequest(SocketRequest.of(ActionType.VERIFY_PASSWORD_RESET_OTP)
                    .putPayload("email", email)
                    .putPayload("otpCode", otp));
            assertTrue(step2.isSuccess(), step2.getMessage());
            String resetToken = String.valueOf(step2.getData().get("resetToken"));
            assertNotNull(resetToken);
            assertFalse(resetToken.isBlank());

            // Bước 3: Đặt mật khẩu mới với resetToken hợp lệ
            SocketResponse step3 = client.sendRequest(SocketRequest.of(ActionType.RESET_PASSWORD)
                    .putPayload("email", email)
                    .putPayload("resetToken", resetToken)
                    .putPayload("newPassword", "NewSecurePass2026!"));
            assertTrue(step3.isSuccess(), step3.getMessage());
            assertEquals("minh_bidder", step3.getData().get("username"));

            // Token không thể tái sử dụng lần 2
            SocketResponse replay = client.sendRequest(SocketRequest.of(ActionType.RESET_PASSWORD)
                    .putPayload("email", email)
                    .putPayload("resetToken", resetToken)
                    .putPayload("newPassword", "AnotherPass999!"));
            assertFalse(replay.isSuccess());

            // Mật khẩu cũ không còn đăng nhập được, mật khẩu mới đăng nhập thành công
            assertFalse(client.sendRequest(SocketRequest.of(ActionType.LOGIN)
                    .putPayload("username", "minh_bidder")
                    .putPayload("password", "Password123!")).isSuccess());
            assertTrue(client.sendRequest(SocketRequest.of(ActionType.LOGIN)
                    .putPayload("username", "minh_bidder")
                    .putPayload("password", "NewSecurePass2026!")).isSuccess());
        }
    }

    @Test
    @DisplayName("6. Admin (BIDION/123): Hàng đợi duyệt sản phẩm Seller (chưa duyệt chưa lên sàn; duyệt lên sàn; từ chối báo Seller)")
    void adminApprovalQueueControlsMarketplaceVisibility() throws Exception {
        try (AuctionSocketClient sellerClient = connectAndLogin("shop_seller", "Password123!");
             AuctionSocketClient bidderClient = connectAndLogin("minh_bidder", "Password123!");
             AuctionSocketClient adminClient = connectAndLogin("BIDION", "123")) {

            AccountClientService adminAccount = new AccountClientService(adminClient);
            AccountClientService bidderAccount = new AccountClientService(bidderClient);

            // Bidder không được truy cập API Admin
            assertThrows(IOException.class, bidderAccount::getPendingAuctions);

            // Seller gửi 2 sản phẩm -> cả 2 vào hàng đợi, CHƯA lên sàn công khai
            SocketResponse sub1 = sellerClient.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "AK-47 | Wild Lotus")
                    .putPayload("category", "ART")
                    .putPayload("startingPrice", 40_000_000.0)
                    .putPayload("minIncrement", 1_000_000.0));
            assertTrue(sub1.isSuccess());
            assertEquals(Boolean.TRUE, sub1.getData().get("queued"));
            String pnd1 = String.valueOf(sub1.getData().get("pendingId"));

            SocketResponse sub2 = sellerClient.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "M4A4 | Howl Fake")
                    .putPayload("category", "ART")
                    .putPayload("startingPrice", 10_000_000.0)
                    .putPayload("minIncrement", 500_000.0));
            assertTrue(sub2.isSuccess());
            String pnd2 = String.valueOf(sub2.getData().get("pendingId"));

            // Sàn đấu giá công khai vẫn là 0 phiên trước khi Admin duyệt
            assertEquals(0, ((Number) bidderClient.sendRequest(SocketRequest.of(ActionType.GET_AUCTIONS))
                    .getData().get("total")).intValue());

            // Admin thấy đúng 2 đơn chờ duyệt trong hàng đợi
            assertEquals(2, adminAccount.getPendingAuctions().size());

            // Admin duyệt đơn 1 và từ chối đơn 2
            adminAccount.approvePendingAuction(pnd1);
            adminAccount.rejectPendingAuction(pnd2, "Sản phẩm nghi ngờ giả mạo.");

            assertEquals(0, adminAccount.getPendingAuctions().size());
            assertEquals(1, ((Number) bidderClient.sendRequest(SocketRequest.of(ActionType.GET_AUCTIONS))
                    .getData().get("total")).intValue());

            // Seller nhận đủ 2 thông báo (1 duyệt + 1 từ chối)
            AccountClientService sellerAccount = new AccountClientService(sellerClient);
            var sellerNotifs = sellerAccount.getNotifications();
            assertEquals(2, sellerNotifs.items().size());
        }
    }

    @Test
    @DisplayName("7. Admin cảnh báo 7 ngày (lần 1 ghi rõ thông báo, vi phạm lần 2 xóa tài khoản vĩnh viễn) & quyền xóa trực tiếp")
    void adminSevenDayWarningAndPermanentDeletionWorkEndToEnd() throws Exception {
        try (AuctionSocketClient bidderClient = connectAndLogin("minh_bidder", "Password123!");
             AuctionSocketClient sellerClient = connectAndLogin("shop_seller", "Password123!");
             AuctionSocketClient adminClient = connectAndLogin("BIDION", "123")) {

            AccountClientService adminAccount = new AccountClientService(adminClient);
            CountDownLatch warnLatch = new CountDownLatch(1);
            CountDownLatch deleteLatch = new CountDownLatch(1);
            AtomicReference<SocketResponse> warnPush = new AtomicReference<>();
            AtomicReference<SocketResponse> deletePush = new AtomicReference<>();

            bidderClient.addRealtimeListener(resp -> {
                if (resp != null && resp.getAction() == ActionType.NOTIFY_UPDATE) {
                    Object ev = resp.getData().get("eventType");
                    if ("ADMIN_WARNING".equals(ev)) {
                        warnPush.set(resp);
                        warnLatch.countDown();
                    } else if ("ACCOUNT_DELETED".equals(ev)) {
                        deletePush.set(resp);
                        deleteLatch.countDown();
                    }
                }
            });

            // Cảnh báo lần 1 (thời hạn 1 tuần / 7 ngày)
            var warn1 = adminAccount.warnUser("BIDDER-01", "Spam đặt giá ảo");
            assertFalse(warn1.deleted());
            assertEquals("WARNED", warn1.actionTaken());

            assertTrue(warnLatch.await(5, TimeUnit.SECONDS), "Người bị cảnh báo phải nhận được thông báo Realtime ngay!");
            assertTrue(warnPush.get().getMessage().contains("1 tuần"));
            assertTrue(warnPush.get().getMessage().contains("XÓA VĨNH VIỄN"));

            // Xác nhận danh sách người dùng của Admin hiển thị 1 cảnh báo đang hiệu lực
            var bidderEntry = adminAccount.getAdminUsers().stream()
                    .filter(u -> "BIDDER-01".equals(u.userId())).findFirst().orElseThrow();
            assertEquals(1, bidderEntry.activeWarnings());

            // Cảnh báo lần 2 trong thời hạn 7 ngày -> XÓA TÀI KHOẢN VĨNH VIỄN
            var warn2 = adminAccount.warnUser("BIDDER-01", "Tái phạm phá giá phiên đấu giá");
            assertTrue(warn2.deleted());
            assertEquals("DELETED_PERMANENTLY", warn2.actionTaken());

            assertTrue(deleteLatch.await(5, TimeUnit.SECONDS), "Người bị xóa do tái phạm lần 2 phải nhận thông báo!");
            assertTrue(deletePush.get().getMessage().contains("XÓA VĨNH VIỄN"));
            assertTrue(new UserDAO().findById("BIDDER-01").isEmpty());

            // Tài khoản đã bị xóa không thể đăng nhập lại nữa
            assertFalse(bidderClient.sendRequest(SocketRequest.of(ActionType.LOGIN)
                    .putPayload("username", "minh_bidder")
                    .putPayload("password", "Password123!")).isSuccess());

            // Admin xóa trực tiếp Seller -> Seller biến mất khỏi CSDL và không thể đăng nhập lại
            adminAccount.deleteUser("SELLER-01", "Bán vật phẩm vi phạm");
            assertTrue(new UserDAO().findById("SELLER-01").isEmpty());
            assertFalse(sellerClient.sendRequest(SocketRequest.of(ActionType.LOGIN)
                    .putPayload("username", "shop_seller")
                    .putPayload("password", "Password123!")).isSuccess());

            // Không được phép tự xóa tài khoản Admin BIDION
            assertThrows(IOException.class, () -> adminAccount.deleteUser("ADMIN-BIDION", "Test"));
        }
    }

    @Test
    @DisplayName("8. Admin gỡ cảnh báo: xóa cảnh báo hiệu lực, gửi thông báo cho user và reset mốc tính vi phạm lần 2")
    void adminCanClearUserWarningsResettingStrikeCount() throws Exception {
        try (AuctionSocketClient bidderClient = connectAndLogin("minh_bidder", "Password123!");
             AuctionSocketClient adminClient = connectAndLogin("BIDION", "123")) {

            AccountClientService adminAccount = new AccountClientService(adminClient);
            AccountClientService bidderAccount = new AccountClientService(bidderClient);

            // Bidder không được gọi API gỡ cảnh báo
            assertThrows(IOException.class, () -> bidderAccount.clearUserWarnings("BIDDER-01"));

            CountDownLatch clearedLatch = new CountDownLatch(1);
            AtomicReference<SocketResponse> clearedPush = new AtomicReference<>();
            bidderClient.addRealtimeListener(resp -> {
                if (resp != null && resp.getAction() == ActionType.NOTIFY_UPDATE
                        && "WARNING_CLEARED".equals(resp.getData().get("eventType"))) {
                    clearedPush.set(resp);
                    clearedLatch.countDown();
                }
            });

            // Cảnh báo lần 1 -> activeWarnings == 1
            var warn1 = adminAccount.warnUser("BIDDER-01", "Cảnh báo nhầm");
            assertFalse(warn1.deleted());
            var afterWarn1 = adminAccount.getAdminUsers().stream()
                    .filter(u -> "BIDDER-01".equals(u.userId())).findFirst().orElseThrow();
            assertEquals(1, afterWarn1.activeWarnings());

            // Admin gỡ cảnh báo -> activeWarnings về 0 & user nhận thông báo Realtime
            String clearMsg = adminAccount.clearUserWarnings("BIDDER-01");
            assertTrue(clearMsg.contains("gỡ"), clearMsg);
            assertTrue(clearedLatch.await(5, TimeUnit.SECONDS), "Người dùng phải nhận được thông báo đã gỡ cảnh báo!");
            assertNotNull(clearedPush.get());

            var afterClear = adminAccount.getAdminUsers().stream()
                    .filter(u -> "BIDDER-01".equals(u.userId())).findFirst().orElseThrow();
            assertEquals(0, afterClear.activeWarnings());

            // Gỡ lại khi đã không còn cảnh báo -> phản hồi idempotent rõ ràng
            String repeatMsg = adminAccount.clearUserWarnings("BIDDER-01");
            assertTrue(repeatMsg.contains("không có cảnh báo"), repeatMsg);

            // Cảnh báo lại sau khi đã gỡ -> tính là cảnh báo lần 1 (KHÔNG xóa tài khoản)
            var warnAfterClear = adminAccount.warnUser("BIDDER-01", "Vi phạm mới sau khi đã gỡ");
            assertFalse(warnAfterClear.deleted(), "Sau khi gỡ cảnh báo, lần cảnh báo kế tiếp không được xóa tài khoản!");
            assertEquals("WARNED", warnAfterClear.actionTaken());
            assertTrue(new UserDAO().findById("BIDDER-01").isPresent());
        }
    }

    @Test
    @DisplayName("Seller chỉ xóa được phiên của chính mình, không thể giả mạo chủ phiên")
    void sellerDeletionRequiresAuthenticatedOwnerAndSellerRole() throws Exception {
        new UserDAO().create(new Seller("SELLER-02", "other_seller",
                PasswordUtil.hashPassword("Password123!"), "other@example.com"));
        try (var owner = connectAndLogin("shop_seller", "Password123!");
             var other = connectAndLogin("other_seller", "Password123!");
             var bidder = connectAndLogin("minh_bidder", "Password123!");
             var anonymous = new AuctionSocketClient("127.0.0.1", server.getLocalPort())) {
            anonymous.connect();
            SocketResponse capabilities = anonymous.sendRequest(SocketRequest.of(ActionType.PING));
            assertEquals(true, capabilities.getData().get("sellerAuctionDeletion"));
            String id = createApprovedAuction(owner);
            assertFalse(anonymous.sendRequest(SocketRequest.of(ActionType.DELETE_AUCTION)
                    .putPayload("auctionId", id)).isSuccess());
            assertFalse(bidder.sendRequest(SocketRequest.of(ActionType.DELETE_AUCTION, "SELLER-01", id)
                    .putPayload("sellerId", "SELLER-01")).isSuccess());
            assertFalse(other.sendRequest(SocketRequest.of(ActionType.DELETE_AUCTION, "SELLER-01", id)
                    .putPayload("sellerId", "SELLER-01")).isSuccess());
            // The admin endpoint must remain restricted to admins.
            assertThrows(IOException.class, () -> new AccountClientService(owner).deleteAuction(id, ""));
            assertTrue(new AuctionDAO().findById(id).isPresent());
            assertNotNull(AuctionManager.getInstance().getAuction(id));

            AccountClientService account = new AccountClientService(owner);
            account.switchRole("BIDDER");
            assertThrows(IOException.class, () -> account.deleteOwnAuction(id));
            account.switchRole("SELLER");
            assertTrue(account.deleteOwnAuction(id).contains(id));
            assertThrows(IOException.class, () -> account.deleteOwnAuction(id));
            assertThrows(IOException.class, () -> account.deleteOwnAuction(" "));
        }
    }

    @Test
    @DisplayName("Seller xóa phiên đang chạy hoặc đã kết thúc: giải phóng tiền giữ và broadcast gỡ phiên")
    void sellerDeletionReleasesEscrowAndBroadcastsRemoval() throws Exception {
        try (var owner = connectAndLogin("shop_seller", "Password123!");
             var bidder = connectAndLogin("minh_bidder", "Password123!")) {
            var sellerAccount = new AccountClientService(owner);
            var bidderAccount = new AccountClientService(bidder);
            for (boolean finished : new boolean[] { false, true }) {
                String id = createApprovedAuction(owner);
                SocketResponse bid = bidder.sendRequest(SocketRequest.of(ActionType.PLACE_BID, "BIDDER-01", id)
                        .putPayload("amount", 2_000_000.0));
                assertTrue(bid.isSuccess(), bid.getMessage());
                if (finished) AuctionManager.getInstance().getAuction(id).closeAuction();
                assertEquals(2_000_000, bidderAccount.getWallet().heldBalance(), 0.01);
                CountDownLatch deleted = new CountDownLatch(1);
                java.util.function.Consumer<SocketResponse> listener = response -> {
                    if (response.getAction() == ActionType.STATUS_UPDATE
                            && "AUCTION_DELETED".equals(response.getData().get("eventType"))
                            && id.equals(response.getAuctionId())) deleted.countDown();
                };
                bidder.addRealtimeListener(listener);
                assertTrue(sellerAccount.deleteOwnAuction(id).contains(id));
                assertTrue(deleted.await(5, TimeUnit.SECONDS));
                bidder.removeRealtimeListener(listener);
                assertTrue(new AuctionDAO().findById(id).isEmpty());
                assertNull(AuctionManager.getInstance().getAuction(id));
                assertTrue(sellerAccount.getProfile().listedAuctions().isEmpty());
                var wallet = bidderAccount.getWallet();
                assertEquals(0, wallet.heldBalance(), 0.01);
                assertEquals(wallet.balance(), wallet.availableBalance(), 0.01);
            }
        }
    }

    @Test
    void sellerDeletionChecksDatabaseOwnershipWhenAuctionIsNotLoaded() throws Exception {
        new UserDAO().create(new Seller("SELLER-02", "other_seller",
                PasswordUtil.hashPassword("Password123!"), "other@example.com"));
        try (var owner = connectAndLogin("shop_seller", "Password123!");
             var other = connectAndLogin("other_seller", "Password123!")) {
            String id = createApprovedAuction(owner);
            AuctionManager.getInstance().unregisterAuction(id);
            assertThrows(IOException.class, () -> new AccountClientService(other).deleteOwnAuction(id));
            assertTrue(new AuctionDAO().findById(id).isPresent());
            assertTrue(new AccountClientService(owner).deleteOwnAuction(id).contains(id));
            assertTrue(new AuctionDAO().findById(id).isEmpty());
        }
    }

    private String createApprovedAuction(AuctionSocketClient seller) throws Exception {
        SocketResponse created = seller.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                .putPayload("title", "Seller deletion test")
                .putPayload("category", "ART")
                .putPayload("startingPrice", 1_000_000.0)
                .putPayload("minIncrement", 100_000.0));
        assertTrue(created.isSuccess(), created.getMessage());
        return approvePendingByAdmin(String.valueOf(created.getData().get("pendingId")));
    }

    @Test
    @DisplayName("9. Admin xóa phiên đấu giá: hoàn trả tiền cọc đang phong tỏa cho Bidder, xóa khỏi DB và broadcast AUCTION_DELETED")
    void adminCanDeleteAuctionReleasingEscrowAndBroadcastingRemoval() throws Exception {
        try (AuctionSocketClient sellerClient = connectAndLogin("shop_seller", "Password123!");
             AuctionSocketClient bidderClient = connectAndLogin("minh_bidder", "Password123!");
             AuctionSocketClient adminClient = connectAndLogin("BIDION", "123")) {

            AccountClientService adminAccount = new AccountClientService(adminClient);
            AccountClientService bidderAccount = new AccountClientService(bidderClient);
            AccountClientService sellerAccount = new AccountClientService(sellerClient);

            // Seller gửi sản phẩm & Admin duyệt mở bán ngay bằng phiên Admin hiện tại
            SocketResponse created = sellerClient.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "AWP | Dragon Lore Test Delete")
                    .putPayload("category", "ART")
                    .putPayload("startingPrice", 7_000_000.0)
                    .putPayload("minIncrement", 500_000.0));
            assertTrue(created.isSuccess(), created.getMessage());
            SocketResponse approvedResp = adminClient.sendRequest(SocketRequest.of(ActionType.ADMIN_APPROVE_AUCTION)
                    .putPayload("pendingId", String.valueOf(created.getData().get("pendingId"))));
            assertTrue(approvedResp.isSuccess(), approvedResp.getMessage());
            @SuppressWarnings("unchecked")
            Map<String, Object> approvedAuctionDto = (Map<String, Object>) approvedResp.getData().get("auction");
            String auctionId = String.valueOf(approvedAuctionDto.get("auctionId"));

            // Bidder đặt giá 8,000,000 -> bị phong tỏa 8,000,000
            SocketResponse bidResp = bidderClient.sendRequest(SocketRequest.of(ActionType.PLACE_BID, "BIDDER-01", auctionId)
                    .putPayload("amount", 8_000_000.0));
            assertTrue(bidResp.isSuccess(), bidResp.getMessage());
            var walletBeforeDelete = bidderAccount.getWallet();
            assertEquals(8_000_000.0, walletBeforeDelete.heldBalance(), 0.01);
            assertEquals(2_000_000.0, walletBeforeDelete.availableBalance(), 0.01);

            // Bidder không có quyền xóa phiên đấu giá
            assertThrows(IOException.class, () -> bidderAccount.deleteAuction(auctionId, "Không có quyền"));

            // Lắng nghe broadcast AUCTION_DELETED trên Bidder client
            CountDownLatch deletedBroadcastLatch = new CountDownLatch(1);
            AtomicReference<SocketResponse> deletedBroadcast = new AtomicReference<>();
            bidderClient.addRealtimeListener(resp -> {
                if (resp != null && resp.getAction() == ActionType.STATUS_UPDATE
                        && "AUCTION_DELETED".equals(resp.getData().get("eventType"))
                        && auctionId.equals(resp.getAuctionId())) {
                    deletedBroadcast.set(resp);
                    deletedBroadcastLatch.countDown();
                }
            });

            // Admin xem danh sách phiên đấu giá và xóa phiên này
            var adminAuctions = adminAccount.getAllAuctionsForAdmin();
            assertEquals(1, adminAuctions.size());
            assertEquals(auctionId, adminAuctions.get(0).auctionId());

            String delMsg = adminAccount.deleteAuction(auctionId, "Sản phẩm vi phạm quy định sàn");
            assertTrue(delMsg.contains(auctionId), delMsg);

            // Client nhận broadcast AUCTION_DELETED realtime
            assertTrue(deletedBroadcastLatch.await(5, TimeUnit.SECONDS),
                    "Các client phải nhận được broadcast STATUS_UPDATE (AUCTION_DELETED) để gỡ phiên khỏi sàn!");
            assertNotNull(deletedBroadcast.get());

            // Phiên bị xóa hoàn toàn khỏi DB và GET_AUCTIONS trả 0
            assertTrue(new AuctionDAO().findById(auctionId).isEmpty());
            assertEquals(0, ((Number) bidderClient.sendRequest(SocketRequest.of(ActionType.GET_AUCTIONS))
                    .getData().get("total")).intValue());

            // Tiền cọc đang phong tỏa của Bidder được giải phóng hoàn toàn về 0
            var walletAfterDelete = bidderAccount.getWallet();
            assertEquals(0.0, walletAfterDelete.heldBalance(), 0.01);
            assertEquals(walletAfterDelete.balance(), walletAfterDelete.availableBalance(), 0.01);

            // Seller nhận thông báo phiên đấu giá đã bị Admin xóa kèm lý do
            var sellerNotifs = sellerAccount.getNotifications();
            assertTrue(sellerNotifs.items().stream()
                    .anyMatch(n -> n.message().contains("AWP | Dragon Lore Test Delete")
                            && n.message().contains("vi phạm quy định")));
        }
    }

    @Test
    @DisplayName("10. Bảo mật 1 phiên duy nhất: 2 thiết bị cùng đăng nhập 1 tài khoản -> ép buộc đăng xuất thiết bị cũ tức thời")
    void secondDeviceLoginForcesFirstDeviceLogoutAndRevokesAccess() throws Exception {
        try (AuctionSocketClient device1 = new AuctionSocketClient("127.0.0.1", server.getLocalPort());
             AuctionSocketClient device2 = new AuctionSocketClient("127.0.0.1", server.getLocalPort())) {
            device1.connect();
            device2.connect();

            // Thiết bị 1 đăng nhập thành công (chưa thay thế phiên nào)
            SocketResponse login1 = device1.sendRequest(SocketRequest.of(ActionType.LOGIN)
                    .putPayload("username", "minh_bidder")
                    .putPayload("password", "Password123!"));
            assertTrue(login1.isSuccess(), login1.getMessage());
            assertEquals(0, ((Number) login1.getData().get("replacedSessions")).intValue());

            AccountClientService accountDevice1 = new AccountClientService(device1);
            assertEquals("minh_bidder", accountDevice1.getProfile().username());

            // Đăng ký lắng nghe sự kiện SESSION_REPLACED trên Thiết bị 1
            CountDownLatch kickedLatch = new CountDownLatch(1);
            AtomicReference<SocketResponse> kickedPush = new AtomicReference<>();
            device1.addRealtimeListener(resp -> {
                if (resp != null && resp.getAction() == ActionType.NOTIFY_UPDATE
                        && "SESSION_REPLACED".equals(resp.getData().get("eventType"))) {
                    kickedPush.set(resp);
                    kickedLatch.countDown();
                }
            });

            // Thiết bị 2 đăng nhập cùng tài khoản minh_bidder -> tự động ép đăng xuất Thiết bị 1
            SocketResponse login2 = device2.sendRequest(SocketRequest.of(ActionType.LOGIN)
                    .putPayload("username", "minh_bidder")
                    .putPayload("password", "Password123!"));
            assertTrue(login2.isSuccess(), login2.getMessage());
            assertEquals(1, ((Number) login2.getData().get("replacedSessions")).intValue());

            // Thiết bị 1 nhận ngay thông báo SESSION_REPLACED realtime
            assertTrue(kickedLatch.await(5, TimeUnit.SECONDS),
                    "Thiết bị cũ phải nhận được thông báo SESSION_REPLACED ngay khi thiết bị mới đăng nhập cùng tài khoản!");
            assertNotNull(kickedPush.get());
            assertTrue(kickedPush.get().getMessage().contains("thiết bị khác"));
            assertTrue(kickedPush.get().getMessage().contains("đăng xuất"));

            // Thiết bị 1 bị tước hoàn toàn quyền truy cập trên Server (mọi lệnh xác thực đều bị từ chối)
            assertThrows(IOException.class, accountDevice1::getProfile);
            assertThrows(IOException.class, () -> accountDevice1.deposit(1_000_000.0, "Thử nạp sau khi bị đá"));

            // Thiết bị 2 hoạt động hoàn toàn bình thường
            AccountClientService accountDevice2 = new AccountClientService(device2);
            assertEquals("minh_bidder", accountDevice2.getProfile().username());
            var walletAfter = accountDevice2.deposit(1_000_000.0, "Nạp trên thiết bị mới");
            assertEquals(11_000_000.0, walletAfter.balance(), 0.01);
        }
    }

    @Test
    @DisplayName("14. Gửi OTP qua HTTPS cổng 443 (Google Apps Script 302 redirect & Brevo HTTP API) xuyên tường lửa Railway")
    void httpsMailRelaySupportsAppsScriptRedirectAndBrevoApi() throws Exception {
        AtomicReference<String> receivedWebhookBody = new AtomicReference<>();
        AtomicReference<String> receivedBrevoKey = new AtomicReference<>();
        AtomicReference<String> receivedBrevoBody = new AtomicReference<>();

        var httpServer = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        int port = httpServer.getAddress().getPort();
        // Mô phỏng Google Apps Script Web App: POST /exec -> 302 redirect sang GET /echo -> 200 {"ok":true}
        httpServer.createContext("/exec", ex -> {
            receivedWebhookBody.set(new String(ex.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            ex.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/echo");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        httpServer.createContext("/echo", ex -> {
            byte[] ok = "{\"ok\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, ok.length);
            ex.getResponseBody().write(ok);
            ex.close();
        });
        httpServer.createContext("/exec-fail", ex -> {
            byte[] fail = "{\"ok\":false,\"error\":\"Invalid secret\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, fail.length);
            ex.getResponseBody().write(fail);
            ex.close();
        });
        httpServer.createContext("/brevo", ex -> {
            receivedBrevoKey.set(ex.getRequestHeaders().getFirst("api-key"));
            receivedBrevoBody.set(new String(ex.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            byte[] ok = "{\"messageId\":\"<test-123>\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(201, ok.length);
            ex.getResponseBody().write(ok);
            ex.close();
        });
        httpServer.start();

        var sender = new com.auction.server.service.SmtpEmailSender();
        try {
            // 1. Test Google Apps Script Webhook kèm 302 redirect + secret
            System.setProperty("auction.mail.webhook.url", "http://127.0.0.1:" + port + "/exec");
            System.setProperty("auction.mail.webhook.secret", "bidion-secret-2026");
            sender.sendOtpEmail("nguoidung@gmail.com", "minh_test", "482913");
            assertNotNull(receivedWebhookBody.get());
            assertTrue(receivedWebhookBody.get().contains("\"to\":\"nguoidung@gmail.com\""));
            assertTrue(receivedWebhookBody.get().contains("482913"));
            assertTrue(receivedWebhookBody.get().contains("\"secret\":\"bidion-secret-2026\""));

            // 2. Test Webhook trả về {"ok":false} -> báo lỗi IOException rõ ràng
            System.setProperty("auction.mail.webhook.url", "http://127.0.0.1:" + port + "/exec-fail");
            assertThrows(IOException.class, () -> sender.sendOtpEmail("nguoidung@gmail.com", "minh_test", "482913"));

            // 3. Test Brevo HTTP API
            System.clearProperty("auction.mail.webhook.url");
            System.clearProperty("auction.mail.webhook.secret");
            System.setProperty("auction.brevo.api.url", "http://127.0.0.1:" + port + "/brevo");
            System.setProperty("auction.brevo.api.key", "xkeysib-test-token");
            System.setProperty("auction.smtp.from", "sender@example.com");
            sender.sendOtpEmail("khach@gmail.com", "khach_moi", "771234");
            assertEquals("xkeysib-test-token", receivedBrevoKey.get());
            assertTrue(receivedBrevoBody.get().contains("khach@gmail.com"));
            assertTrue(receivedBrevoBody.get().contains("771234"));
        } finally {
            System.clearProperty("auction.mail.webhook.url");
            System.clearProperty("auction.mail.webhook.secret");
            System.clearProperty("auction.brevo.api.url");
            System.clearProperty("auction.brevo.api.key");
            System.clearProperty("auction.smtp.from");
            httpServer.stop(0);
        }
    }

    @Test
    @DisplayName("15. Tự động thanh toán khi phiên hết giờ: trừ tiền Bidder thắng, cộng tiền Seller, ghi lịch sử ví & đẩy Realtime")
    void testAutomaticSettlementOnTimerExpirationTransfersFundsAndPushesRealtime() throws Exception {
        com.auction.server.service.AuctionPersistenceService.getInstance()
                .initializeAndLoad(
                        AuctionManager.getInstance(),
                        server.getActiveBidders(),
                        server.getBroadcastManager());

        new UserDAO().updateBalance("SELLER-01", 1_000_000.0);

        try (var sellerClient = connectAndLogin("shop_seller", "Password123!");
             var bidderClient = connectAndLogin("minh_bidder", "Password123!")) {
            var sellerAccount = new AccountClientService(sellerClient);
            var bidderAccount = new AccountClientService(bidderClient);

            String auctionId = createApprovedAuction(sellerClient);
            SocketResponse bidResp = bidderClient.sendRequest(SocketRequest.of(ActionType.PLACE_BID, "BIDDER-01", auctionId)
                    .putPayload("amount", 2_500_000.0));
            assertTrue(bidResp.isSuccess(), bidResp.getMessage());

            // Trong lúc phiên đang chạy: Bidder vẫn có tổng số dư 10tr nhưng bị phong tỏa 2.5tr
            var midWallet = bidderAccount.getWallet();
            assertEquals(10_000_000.0, midWallet.balance(), 0.01);
            assertEquals(2_500_000.0, midWallet.heldBalance(), 0.01);
            assertEquals(7_500_000.0, midWallet.availableBalance(), 0.01);

            CountDownLatch bidderPushLatch = new CountDownLatch(1);
            CountDownLatch sellerPushLatch = new CountDownLatch(1);
            AtomicReference<Double> bidderPushedBal = new AtomicReference<>();
            AtomicReference<Double> sellerPushedBal = new AtomicReference<>();

            bidderClient.addRealtimeListener(resp -> {
                if (resp.getAction() == ActionType.NOTIFY_UPDATE
                        && "AUCTION_SETTLED".equals(resp.getData().get("eventType"))
                        && resp.getData().get("balance") instanceof Number n) {
                    bidderPushedBal.set(n.doubleValue());
                    bidderPushLatch.countDown();
                }
            });
            sellerClient.addRealtimeListener(resp -> {
                if (resp.getAction() == ActionType.NOTIFY_UPDATE
                        && "AUCTION_SETTLED".equals(resp.getData().get("eventType"))
                        && resp.getData().get("balance") instanceof Number n) {
                    sellerPushedBal.set(n.doubleValue());
                    sellerPushLatch.countDown();
                }
            });

            // Giả lập phiên hết giờ tự nhiên
            var auction = AuctionManager.getInstance().getAuctionOrThrow(auctionId);
            AuctionManager.getInstance().tickLifecycle(auction.getEndTime().plusSeconds(2));

            assertTrue(bidderPushLatch.await(5, TimeUnit.SECONDS), "Bidder phải nhận thông báo trừ tiền Realtime!");
            assertTrue(sellerPushLatch.await(5, TimeUnit.SECONDS), "Seller phải nhận thông báo cộng tiền Realtime!");
            assertEquals(7_500_000.0, bidderPushedBal.get(), 0.01);
            assertEquals(3_500_000.0, sellerPushedBal.get(), 0.01);

            // Kiểm tra trạng thái phiên trong RAM & DB đã chuyển sang PAID
            assertEquals(com.auction.server.model.auction.AuctionStatus.PAID, auction.getStatus());
            assertEquals("PAID", new AuctionDAO().findById(auctionId).orElseThrow().status());

            // Kiểm tra ví Bidder & lịch sử giao dịch
            var finalBidderWallet = bidderAccount.getWallet();
            assertEquals(7_500_000.0, finalBidderWallet.balance(), 0.01);
            assertEquals(0.0, finalBidderWallet.heldBalance(), 0.01);
            assertEquals(7_500_000.0, finalBidderWallet.availableBalance(), 0.01);
            assertTrue(finalBidderWallet.transactions().stream()
                    .anyMatch(tx -> "WITHDRAW".equals(tx.type()) && Math.abs(tx.amount() - 2_500_000.0) < 0.01));

            // Kiểm tra ví Seller & lịch sử giao dịch
            var finalSellerWallet = sellerAccount.getWallet();
            assertEquals(3_500_000.0, finalSellerWallet.balance(), 0.01);
            assertTrue(finalSellerWallet.transactions().stream()
                    .anyMatch(tx -> "DEPOSIT".equals(tx.type()) && Math.abs(tx.amount() - 2_500_000.0) < 0.01));

            // Gọi lại settlement nhiều lần phải chống trùng lặp (idempotent)
            com.auction.server.service.AuctionPersistenceService.getInstance()
                    .settleFinishedAuctionIfNeeded(auction, server.getActiveBidders(), server.getBroadcastManager());
            assertEquals(7_500_000.0, bidderAccount.getWallet().balance(), 0.01);
            assertEquals(3_500_000.0, sellerAccount.getWallet().balance(), 0.01);
        }
    }

    @Test
    @DisplayName("16. Người bán đóng phiên sớm (CLOSE_AUCTION): tự động trừ tiền Bidder thắng & cộng tiền Seller ngay")
    void testEarlyCloseAuctionSettlesWinnerAndSellerImmediately() throws Exception {
        new UserDAO().updateBalance("SELLER-01", 500_000.0);

        try (var sellerClient = connectAndLogin("shop_seller", "Password123!");
             var bidderClient = connectAndLogin("minh_bidder", "Password123!")) {
            var sellerAccount = new AccountClientService(sellerClient);
            var bidderAccount = new AccountClientService(bidderClient);

            String auctionId = createApprovedAuction(sellerClient);
            SocketResponse bidResp = bidderClient.sendRequest(SocketRequest.of(ActionType.PLACE_BID, "BIDDER-01", auctionId)
                    .putPayload("amount", 3_000_000.0));
            assertTrue(bidResp.isSuccess(), bidResp.getMessage());

            SocketResponse closeResp = sellerClient.sendRequest(
                    SocketRequest.of(ActionType.CLOSE_AUCTION, "SELLER-01", auctionId));
            assertTrue(closeResp.isSuccess(), closeResp.getMessage());

            var finalBidderWallet = bidderAccount.getWallet();
            assertEquals(7_000_000.0, finalBidderWallet.balance(), 0.01);
            assertEquals(0.0, finalBidderWallet.heldBalance(), 0.01);
            assertEquals(7_000_000.0, finalBidderWallet.availableBalance(), 0.01);

            var finalSellerWallet = sellerAccount.getWallet();
            assertEquals(3_500_000.0, finalSellerWallet.balance(), 0.01);
            assertEquals("PAID", new AuctionDAO().findById(auctionId).orElseThrow().status());
        }
    }

    @Test
    @DisplayName("17. Bộ sưu tập Bidder: tự động lưu vật phẩm khi thắng (hết giờ & đóng sớm), không trùng lặp & giữ bền vững")
    void testBidderCollectionSavesWonItemsAndSurvivesAuctionDeletion() throws Exception {
        com.auction.server.service.AuctionPersistenceService.getInstance()
                .initializeAndLoad(
                        AuctionManager.getInstance(),
                        server.getActiveBidders(),
                        server.getBroadcastManager());

        try (var sellerClient = connectAndLogin("shop_seller", "Password123!");
             var bidderClient = connectAndLogin("minh_bidder", "Password123!")) {
            var sellerAccount = new AccountClientService(sellerClient);
            var bidderAccount = new AccountClientService(bidderClient);

            // Ban đầu bộ sưu tập trống
            var initialCol = bidderAccount.getCollection();
            assertEquals(0, initialCol.total());
            assertEquals(0.0, initialCol.totalValue(), 0.01);
            assertTrue(initialCol.items().isEmpty());

            // Phiên 1: thắng bằng cách hết giờ tự động
            String auction1Id = createApprovedAuction(sellerClient);
            assertTrue(bidderClient.sendRequest(SocketRequest.of(ActionType.PLACE_BID, "BIDDER-01", auction1Id)
                    .putPayload("amount", 2_000_000.0)).isSuccess());
            var auction1 = AuctionManager.getInstance().getAuctionOrThrow(auction1Id);
            AuctionManager.getInstance().tickLifecycle(auction1.getEndTime().plusSeconds(2));

            // Phiên 2: thắng bằng cách Seller đóng phiên sớm
            String auction2Id = createApprovedAuction(sellerClient);
            assertTrue(bidderClient.sendRequest(SocketRequest.of(ActionType.PLACE_BID, "BIDDER-01", auction2Id)
                    .putPayload("amount", 3_500_000.0)).isSuccess());
            assertTrue(sellerClient.sendRequest(SocketRequest.of(ActionType.CLOSE_AUCTION, "SELLER-01", auction2Id))
                    .isSuccess());

            // Kiểm tra Bộ sưu tập của Bidder có đủ 2 vật phẩm và tổng giá trị 5,500,000 VNĐ
            var col = bidderAccount.getCollection();
            assertEquals(2, col.total());
            assertEquals(5_500_000.0, col.totalValue(), 0.01);
            assertTrue(col.items().stream().anyMatch(i ->
                    auction1Id.equals(i.auctionId())
                            && Math.abs(i.winningPrice() - 2_000_000.0) < 0.01
                            && "shop_seller".equals(i.sellerUsername())));
            assertTrue(col.items().stream().anyMatch(i ->
                    auction2Id.equals(i.auctionId())
                            && Math.abs(i.winningPrice() - 3_500_000.0) < 0.01
                            && "shop_seller".equals(i.sellerUsername())));

            // Seller không sở hữu vật phẩm đã bán trong bộ sưu tập của mình
            assertEquals(0, sellerAccount.getCollection().total());

            // Chống trùng lặp khi gọi lại addWonItem với cùng auctionId
            new com.auction.server.dao.CollectionDAO().addWonItem(
                    "BIDDER-01", auction1Id, "ITEM-DUP", "SELLER-01", "shop_seller",
                    "Duplicate Title", "", "ART", 2_000_000.0, java.time.LocalDateTime.now());
            assertEquals(2, bidderAccount.getCollection().total());

            // Xóa phiên gốc khỏi sàn -> vật phẩm vẫn được giữ bền vững trong Bộ sưu tập của Bidder
            assertTrue(sellerAccount.deleteOwnAuction(auction1Id).contains(auction1Id));
            var afterDelete = bidderAccount.getCollection();
            assertEquals(2, afterDelete.total());
            assertTrue(afterDelete.items().stream().anyMatch(i -> auction1Id.equals(i.auctionId())));
        }
    }
}
