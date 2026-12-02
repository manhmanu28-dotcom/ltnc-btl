package com.auction.server;

import com.auction.client.service.AccountClientService;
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

    @Test
    @DisplayName("1. Đăng ký 3 bước Email -> OTP -> Đặt mật khẩu cho đồng thời nhiều người dùng khác nhau")
    void twoStepEmailOtpRegistrationEnforcedStrictly() throws Exception {
        try (AuctionSocketClient client = new AuctionSocketClient("127.0.0.1", server.getLocalPort())) {
            client.connect();

            // Bước 1: Chỉ nhập Email -> gửi OTP đến đúng email đó
            String targetEmail = "khachhang.moi@example.com";
            SocketResponse step1 = client.sendRequest(SocketRequest.of(ActionType.REQUEST_REGISTER_OTP)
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

            // SELLER không được đặt giá
            SocketResponse forbiddenBid = client.sendRequest(SocketRequest.of(ActionType.PLACE_BID,
                            "BIDDER-01", String.valueOf(((Map<?, ?>) allowedCreate.getData().get("auction")).get("auctionId")))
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

            // Seller đăng bán sản phẩm mới
            SocketResponse created = sellerClient.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "Karambit Doppler Sapphire")
                    .putPayload("description", "Float 0.008 cực hiếm")
                    .putPayload("category", "ART")
                    .putPayload("startingPrice", 25_000_000.0)
                    .putPayload("minIncrement", 1_000_000.0));
            assertTrue(created.isSuccess(), created.getMessage());

            // Bidder lập tức nhận được thông báo Realtime
            assertTrue(notifLatch.await(5, TimeUnit.SECONDS),
                    "Người theo dõi phải nhận được thông báo NOTIFY_UPDATE ngay lập tức khi Seller đăng sản phẩm mới!");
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

            // Seller mở phiên và Bidder đặt giá 8,000,000 -> phong tỏa 8,000,000, khả dụng chỉ còn 4,000,000
            SocketResponse created = sellerClient.sendRequest(SocketRequest.of(ActionType.CREATE_AUCTION)
                    .putPayload("title", "M4A1-S Printstream")
                    .putPayload("category", "ELECTRONICS")
                    .putPayload("startingPrice", 7_000_000.0)
                    .putPayload("minIncrement", 500_000.0));
            assertTrue(created.isSuccess(), created.getMessage());
            String auctionId = String.valueOf(((Map<?, ?>) created.getData().get("auction")).get("auctionId"));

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
}
