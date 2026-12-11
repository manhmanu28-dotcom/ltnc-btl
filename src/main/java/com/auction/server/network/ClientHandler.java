package com.auction.server.network;

import com.auction.server.dao.AuctionDAO;
import com.auction.server.dao.CollectionDAO;
import com.auction.server.dao.FollowDAO;
import com.auction.server.dao.ItemDAO;
import com.auction.server.dao.NotificationDAO;
import com.auction.server.dao.PendingAuctionDAO;
import com.auction.server.dao.UserDAO;
import com.auction.server.dao.WalletDAO;
import com.auction.server.dao.WarningDAO;
import com.auction.server.database.DBConnection;
import com.auction.server.exception.AuctionException;
import com.auction.server.model.auction.Auction;
import com.auction.server.model.auction.AuctionStatus;
import com.auction.server.model.auction.AutoBidConfig;
import com.auction.server.model.auction.BidTransaction;
import com.auction.server.model.entity.Bidder;
import com.auction.server.model.entity.Seller;
import com.auction.server.model.entity.User;
import com.auction.server.service.AuthenticationService;
import com.auction.server.model.item.Item;
import com.auction.server.model.item.ItemFactory;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.JsonProtocolUtil;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;
import com.auction.server.service.AuctionManager;
import com.auction.server.service.AuctionPersistenceService;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class ClientHandler implements Runnable, Closeable {

    private final String clientId;
    private final Socket socket;
    private final AuctionManager auctionManager;
    private final SocketBroadcastManager broadcastManager;
    private final ConcurrentMap<String, Bidder> activeBidders;

    private final Object writeLock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(true);

    private BufferedReader reader;
    private PrintWriter writer;
    private User authenticatedUser;
    private Bidder authenticatedBidder;

    public ClientHandler(Socket socket,
                         AuctionManager auctionManager,
                         SocketBroadcastManager broadcastManager,
                         ConcurrentMap<String, Bidder> activeBidders) {
        this.clientId = "CLIENT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        this.socket = socket;
        this.auctionManager = auctionManager;
        this.broadcastManager = broadcastManager;
        this.activeBidders = activeBidders;
    }

    @Override
    public void run() {
        try {
            this.reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            this.writer = new PrintWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            broadcastManager.registerClient(this);

            String line;
            while (running.get() && (line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                SocketResponse response = processJsonMessage(trimmed);
                if (response != null) {
                    sendResponse(response);
                }
            }
        } catch (IOException ignored) {
        } finally {
            close();
        }
    }

    public SocketResponse processJsonMessage(String rawJson) {
        SocketRequest request = null;
        try {
            request = SocketRequest.fromJson(rawJson);
            return dispatchRequest(request);
        } catch (AuctionException | IllegalArgumentException e) {
            return buildErrorResponse(request, rawJson, e.getMessage());
        } catch (Exception e) {
            return buildErrorResponse(request, rawJson, "Lỗi xử lý yêu cầu trên Server: " + e.getMessage());
        }
    }

    private SocketResponse buildErrorResponse(SocketRequest request, String rawJson, String message) {
        SocketResponse response = SocketResponse.error(request, message);
        if (response.getRequestId() == null) {
            String extractedRequestId = JsonProtocolUtil.extractRequestId(rawJson);
            if (extractedRequestId != null) {
                response.setRequestId(extractedRequestId);
            }
        }
        return response;
    }

    public SocketResponse dispatchRequest(SocketRequest request) {
        if (request == null || request.getAction() == null) {
            throw new IllegalArgumentException("Yêu cầu không hợp lệ: Thiếu trường 'action'!");
        }

        ActionType action = request.getAction();
        switch (action) {
            case PING:
                return SocketResponse.ok(request, "PONG")
                        .putData("clientId", clientId)
                        .putData("auctionCount", auctionManager.getAllAuctions().size())
                        .putData("connectedClients", broadcastManager.getConnectedClientCount())
                        .putData("protocolVersion", "2.2-seller-auction-deletion")
                        .putData("sellerAuctionDeletion", true)
                        .putData("supportedActions", ActionType.values().length);

            case REQUEST_REGISTER_OTP:
                return handleRequestRegisterOtp(request);

            case VERIFY_REGISTER_OTP:
                return handleVerifyRegisterOtp(request);

            case REQUEST_PASSWORD_RESET_OTP:
                return handleRequestPasswordResetOtp(request);

            case VERIFY_PASSWORD_RESET_OTP:
                return handleVerifyPasswordResetOtp(request);

            case RESET_PASSWORD:
                return handleResetPassword(request);

            case LOGIN:
                return handleLogin(request);

            case REGISTER:
                return handleRegister(request);

            case LOGOUT:
                return handleLogout(request);

            case GET_PROFILE:
                return handleGetProfile(request);

            case UPDATE_PROFILE:
                return handleUpdateProfile(request);

            case SWITCH_ROLE:
                return handleSwitchRole(request);

            case GET_SELLER_PROFILE:
                return handleGetSellerProfile(request);

            case FOLLOW_SELLER:
                return handleFollowSeller(request);

            case UNFOLLOW_SELLER:
                return handleUnfollowSeller(request);

            case GET_NOTIFICATIONS:
                return handleGetNotifications(request);

            case MARK_NOTIFICATIONS_READ:
                return handleMarkNotificationsRead(request);

            case GET_WALLET:
                return handleGetWallet(request);

            case DEPOSIT:
                return handleDeposit(request);

            case WITHDRAW:
                return handleWithdraw(request);

            case GET_COLLECTION:
                return handleGetCollection(request);

            case GET_AUCTIONS:
                return handleGetAuctions(request);

            case GET_AUCTION_DETAIL:
                return handleGetAuctionDetail(request);

            case WATCH_AUCTION:
                return handleWatchAuction(request);

            case UNWATCH_AUCTION:
                return handleUnwatchAuction(request);

            case PLACE_BID:
                return handlePlaceBid(request);

            case AUTO_BID:
                return handleAutoBid(request);

            case CREATE_AUCTION:
                return handleCreateAuction(request);

            case CLOSE_AUCTION:
                return handleCloseAuction(request);

            case CANCEL_AUCTION:
                return handleCancelAuction(request);

            case DELETE_AUCTION:
                return handleSellerDeleteAuction(request);

            case ADMIN_GET_PENDING_AUCTIONS:
                return handleAdminGetPendingAuctions(request);

            case ADMIN_APPROVE_AUCTION:
                return handleAdminApproveAuction(request);

            case ADMIN_REJECT_AUCTION:
                return handleAdminRejectAuction(request);

            case ADMIN_GET_USERS:
                return handleAdminGetUsers(request);

            case ADMIN_WARN_USER:
                return handleAdminWarnUser(request);

            case ADMIN_CLEAR_WARNINGS:
                return handleAdminClearWarnings(request);

            case ADMIN_DELETE_USER:
                return handleAdminDeleteUser(request);

            case ADMIN_DELETE_AUCTION:
                return handleAdminDeleteAuction(request);

            default:
                return SocketResponse.error(request, "Chức năng chưa được hỗ trợ: " + action);
        }
    }

    private SocketResponse handleRequestRegisterOtp(SocketRequest request) {
        String username = request.getPayloadString("username");
        String email = request.getPayloadString("email");
        new AuthenticationService().requestRegistrationOtp(username, passwordOf(request), email);
        return SocketResponse.ok(request,
                        "Đã gửi mã xác minh OTP 6 chữ số tới " + email.trim()
                                + ". Vui lòng kiểm tra hộp thư (kể cả Spam) để nhập mã ở bước 2.")
                .putData("email", email.trim())
                .putData("expiresInSeconds", 300);
    }

    private SocketResponse handleVerifyRegisterOtp(SocketRequest request) {
        String email = request.getPayloadString("email");
        String otpCode = request.getPayloadString("otpCode");
        String verificationToken = new AuthenticationService().verifyRegistrationOtp(email, otpCode);
        return SocketResponse.ok(request,
                        "Xác minh mã OTP thành công! Mời bạn tạo mật khẩu để hoàn tất đăng ký.")
                .putData("email", email.trim())
                .putData("verificationToken", verificationToken);
    }

    private SocketResponse handleRequestPasswordResetOtp(SocketRequest request) {
        String email = request.getPayloadString("email");
        new AuthenticationService().requestPasswordResetOtp(email);
        return SocketResponse.ok(request,
                        "Đã gửi mã OTP khôi phục mật khẩu tới " + email.trim()
                                + ". Vui lòng kiểm tra hộp thư (kể cả Spam).")
                .putData("email", email.trim())
                .putData("expiresInSeconds", 300);
    }

    private SocketResponse handleVerifyPasswordResetOtp(SocketRequest request) {
        String email = request.getPayloadString("email");
        String otpCode = request.getPayloadString("otpCode");
        String resetToken = new AuthenticationService().verifyPasswordResetOtp(email, otpCode);
        return SocketResponse.ok(request,
                        "Xác minh mã OTP thành công! Mời bạn nhập mật khẩu mới.")
                .putData("email", email.trim())
                .putData("resetToken", resetToken);
    }

    private SocketResponse handleResetPassword(SocketRequest request) {
        String email = request.getPayloadString("email");
        String resetToken = request.getPayloadString("resetToken");
        Object rawNewPass = request.getPayload().get("newPassword");
        String newPassword = rawNewPass instanceof String value ? value : passwordOf(request);
        String username = new AuthenticationService().resetPassword(email, resetToken, newPassword);
        return SocketResponse.ok(request, "Đặt lại mật khẩu thành công! Bạn có thể đăng nhập bằng mật khẩu mới.")
                .putData("username", username);
    }

    private SocketResponse handleLogin(SocketRequest request) {
        this.authenticatedUser = null;
        this.authenticatedBidder = null;
        User user = new AuthenticationService().login(request.getPayloadString("username"), passwordOf(request));

        String kickReason = "Tài khoản @" + user.getUsername()
                + " vừa được đăng nhập trên một thiết bị khác. Phiên làm việc trên thiết bị này đã bị đăng xuất tự động.";
        int replacedSessions;
        double balance;
        synchronized (broadcastManager.getSessionLock()) {
            replacedSessions = broadcastManager.replaceExistingUserSessions(user.getId(), this, kickReason);
            this.authenticatedUser = user;
            if (user instanceof Bidder bidder) {
                this.authenticatedBidder = activeBidders.computeIfAbsent(bidder.getId(), id -> bidder);
                balance = this.authenticatedBidder.getBalance();
            } else {
                balance = new UserDAO().findBalance(user.getId());
            }
        }

        int unreadNotifications = new NotificationDAO().countUnread(user.getId());
        String loginMessage = replacedSessions > 0
                ? "Đăng nhập thành công! Đã tự động đăng xuất " + replacedSessions + " thiết bị khác đang sử dụng tài khoản này."
                : "Đăng nhập thành công!";
        return SocketResponse.ok(request, loginMessage)
                .putData("clientId", clientId)
                .putData("userId", user.getId())
                .putData("username", user.getUsername())
                .putData("displayName", user.getDisplayName())
                .putData("email", user.getEmail())
                .putData("bio", user.getBio())
                .putData("phone", user.getPhone())
                .putData("role", user.getRoleName())
                .putData("balance", balance)
                .putData("unreadNotifications", unreadNotifications)
                .putData("replacedSessions", replacedSessions);
    }

    private SocketResponse handleRegister(SocketRequest request) {
        User user = new AuthenticationService().register(
                request.getPayloadString("username"),
                passwordOf(request),
                request.getPayloadString("email"),
                request.getPayloadString("verificationToken"),
                request.getPayloadString("otpCode"));
        return SocketResponse.ok(request, "Xác minh OTP và tạo tài khoản thành công! Bạn có thể đăng nhập ngay.")
                .putData("userId", user.getId())
                .putData("username", user.getUsername());
    }

    private String passwordOf(SocketRequest request) {
        Object password = request.getPayload().get("password");
        return password instanceof String value ? value : null;
    }

    private SocketResponse handleLogout(SocketRequest request) {
        this.authenticatedUser = null;
        this.authenticatedBidder = null;
        return SocketResponse.ok(request, "Đã đăng xuất khỏi phiên làm việc.");
    }

    private SocketResponse handleGetProfile(SocketRequest request) {
        User user = requireAuthenticatedUser();
        UserDAO userDAO = new UserDAO();
        User fresh = userDAO.findById(user.getId()).orElse(user);
        this.authenticatedUser = fresh;

        double balance = currentUserBalance(fresh, userDAO);
        double heldBalance = (this.authenticatedBidder != null) ? this.authenticatedBidder.getHeldBalance() : 0.0;
        double availableBalance = Math.max(0.0, balance - heldBalance);
        double rating = (fresh instanceof Seller s) ? s.getRating() : 5.0;

        FollowDAO followDAO = new FollowDAO();
        List<FollowDAO.FollowerSummary> followers = followDAO.findFollowers(fresh.getId());
        List<Map<String, Object>> listedAuctions = buildSellerListedAuctions(fresh.getId());
        int unreadNotifications = new NotificationDAO().countUnread(fresh.getId());

        return SocketResponse.ok(request, "Tải hồ sơ cá nhân thành công.")
                .putData("userId", fresh.getId())
                .putData("username", fresh.getUsername())
                .putData("displayName", fresh.getDisplayName())
                .putData("email", fresh.getEmail())
                .putData("bio", fresh.getBio())
                .putData("phone", fresh.getPhone())
                .putData("role", fresh.getRoleName())
                .putData("canBid", fresh.canBid())
                .putData("canCreateAuction", fresh.canCreateAuction())
                .putData("balance", balance)
                .putData("availableBalance", availableBalance)
                .putData("heldBalance", heldBalance)
                .putData("rating", rating)
                .putData("followerCount", followers.size())
                .putData("followers", toFollowerDtoList(followers))
                .putData("listedAuctions", listedAuctions)
                .putData("unreadNotifications", unreadNotifications);
    }

    private SocketResponse handleUpdateProfile(SocketRequest request) {
        User user = requireAuthenticatedUser();
        String displayName = request.getPayloadString("displayName");
        String email = request.getPayloadString("email");
        String phone = request.getPayloadString("phone");
        String bio = request.getPayloadString("bio");

        if (displayName == null || displayName.isBlank()) {
            displayName = user.getUsername();
        } else if (displayName.length() > 80) {
            throw new IllegalArgumentException("Tên hiển thị tối đa 80 ký tự.");
        }
        if (email == null || email.isBlank()) {
            email = user.getEmail();
        } else if (email.length() > 254 || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw new IllegalArgumentException("Email không hợp lệ.");
        }
        if (phone == null) {
            phone = "";
        } else if (phone.length() > 24) {
            throw new IllegalArgumentException("Số điện thoại tối đa 24 ký tự.");
        }
        if (bio == null) {
            bio = "";
        } else if (bio.length() > 300) {
            throw new IllegalArgumentException("Giới thiệu bản thân tối đa 300 ký tự.");
        }

        UserDAO userDAO = new UserDAO();
        userDAO.updateProfile(user.getId(), displayName, bio, phone, email);
        user.setDisplayName(displayName);
        user.setEmail(email);
        user.setPhone(phone);
        user.setBio(bio);

        return SocketResponse.ok(request, "Cập nhật thông tin cá nhân thành công!")
                .putData("userId", user.getId())
                .putData("username", user.getUsername())
                .putData("displayName", user.getDisplayName())
                .putData("email", user.getEmail())
                .putData("phone", user.getPhone())
                .putData("bio", user.getBio())
                .putData("role", user.getRoleName());
    }

    private SocketResponse handleSwitchRole(SocketRequest request) {
        User user = requireAuthenticatedUser();
        if ("ADMIN".equalsIgnoreCase(user.getRoleName())) {
            throw new IllegalArgumentException("Tài khoản Quản trị viên không thể chuyển vai trò.");
        }
        String targetRole = request.getPayloadString("role");
        if (targetRole == null || (!"BIDDER".equalsIgnoreCase(targetRole) && !"SELLER".equalsIgnoreCase(targetRole))) {
            throw new IllegalArgumentException("Vai trò chỉ được chuyển giữa BIDDER (Người đấu giá) và SELLER (Người bán).");
        }
        String normalizedRole = targetRole.trim().toUpperCase();

        if ("SELLER".equals(normalizedRole) && this.authenticatedBidder != null
                && this.authenticatedBidder.getHeldBalance() > 0) {
            throw new IllegalArgumentException(String.format(
                    "Bạn đang có %,.0f VNĐ bị phong tỏa trong phiên đấu giá đang dẫn đầu, chưa thể chuyển sang Người bán.",
                    this.authenticatedBidder.getHeldBalance()));
        }

        UserDAO userDAO = new UserDAO();
        DBConnection db = DBConnection.getInstance();
        synchronized (db) {
            double latestBalance = currentUserBalance(user, userDAO);
            userDAO.updateBalance(user.getId(), latestBalance);
            userDAO.updateRole(user.getId(), normalizedRole);
            User updated = userDAO.findById(user.getId())
                    .orElseThrow(() -> new IllegalStateException("Không tìm thấy tài khoản sau khi cập nhật vai trò."));
            this.authenticatedUser = updated;
            if (updated instanceof Bidder bidder) {
                Bidder existing = activeBidders.get(bidder.getId());
                if (existing != null) {
                    existing.setBalance(latestBalance);
                    this.authenticatedBidder = existing;
                } else {
                    bidder.setBalance(latestBalance);
                    activeBidders.put(bidder.getId(), bidder);
                    this.authenticatedBidder = bidder;
                }
            } else {
                this.authenticatedBidder = null;
                Bidder existing = activeBidders.get(updated.getId());
                if (existing != null && existing.getHeldBalance() <= 0) {
                    activeBidders.remove(updated.getId());
                }
            }
        }

        double balance = currentUserBalance(this.authenticatedUser, userDAO);
        double heldBalance = (this.authenticatedBidder != null) ? this.authenticatedBidder.getHeldBalance() : 0.0;
        String roleLabel = "SELLER".equals(normalizedRole) ? "Người bán (SELLER)" : "Người đấu giá (BIDDER)";
        return SocketResponse.ok(request, "Đã chuyển sang chế độ " + roleLabel + " thành công!")
                .putData("userId", this.authenticatedUser.getId())
                .putData("username", this.authenticatedUser.getUsername())
                .putData("role", this.authenticatedUser.getRoleName())
                .putData("canBid", this.authenticatedUser.canBid())
                .putData("canCreateAuction", this.authenticatedUser.canCreateAuction())
                .putData("balance", balance)
                .putData("availableBalance", Math.max(0.0, balance - heldBalance))
                .putData("heldBalance", heldBalance);
    }

    private SocketResponse handleGetSellerProfile(SocketRequest request) {
        String sellerId = request.getPayloadString("sellerId");
        if (sellerId == null || sellerId.isBlank()) {
            sellerId = (this.authenticatedUser != null) ? this.authenticatedUser.getId() : null;
        }
        if (sellerId == null || sellerId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã người bán (sellerId).");
        }
        sellerId = sellerId.trim();

        UserDAO userDAO = new UserDAO();
        Optional<User> sellerOpt = userDAO.findById(sellerId);
        String username = sellerOpt.map(User::getUsername).orElse(sellerId);
        String displayName = sellerOpt.map(User::getDisplayName).orElse(username);
        String bio = sellerOpt.map(User::getBio).orElse("");
        String email = sellerOpt.map(User::getEmail).orElse("");
        String role = sellerOpt.map(User::getRoleName).orElse("SELLER");
        double rating = sellerOpt.filter(u -> u instanceof Seller).map(u -> ((Seller) u).getRating()).orElse(5.0);

        FollowDAO followDAO = new FollowDAO();
        List<FollowDAO.FollowerSummary> followers = followDAO.findFollowers(sellerId);
        boolean isSelf = this.authenticatedUser != null && sellerId.equals(this.authenticatedUser.getId());
        boolean following = !isSelf && this.authenticatedUser != null
                && followDAO.isFollowing(this.authenticatedUser.getId(), sellerId);
        List<Map<String, Object>> listedAuctions = buildSellerListedAuctions(sellerId);

        return SocketResponse.ok(request, "Tải trang cá nhân người bán thành công.")
                .putData("sellerId", sellerId)
                .putData("username", username)
                .putData("displayName", displayName)
                .putData("bio", bio)
                .putData("phone", sellerOpt.map(User::getPhone).orElse(""))
                .putData("email", email)
                .putData("role", role)
                .putData("rating", rating)
                .putData("isSelf", isSelf)
                .putData("following", following)
                .putData("followerCount", followers.size())
                .putData("followers", toFollowerDtoList(followers))
                .putData("listedAuctions", listedAuctions);
    }

    private SocketResponse handleFollowSeller(SocketRequest request) {
        User currentUser = requireAuthenticatedUser();
        String sellerId = request.getPayloadString("sellerId");
        if (sellerId == null || sellerId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã người bán cần theo dõi.");
        }
        sellerId = sellerId.trim();
        if (sellerId.equals(currentUser.getId())) {
            throw new IllegalArgumentException("Bạn không thể tự theo dõi chính mình.");
        }
        UserDAO userDAO = new UserDAO();
        if (userDAO.findById(sellerId).isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy người bán với mã: " + sellerId);
        }

        FollowDAO followDAO = new FollowDAO();
        followDAO.follow(currentUser.getId(), sellerId);
        List<FollowDAO.FollowerSummary> followers = followDAO.findFollowers(sellerId);

        return SocketResponse.ok(request, "Đã theo dõi người bán! Bạn sẽ nhận thông báo ngay khi họ đăng sản phẩm mới.")
                .putData("sellerId", sellerId)
                .putData("following", true)
                .putData("followerCount", followers.size())
                .putData("followers", toFollowerDtoList(followers));
    }

    private SocketResponse handleUnfollowSeller(SocketRequest request) {
        User currentUser = requireAuthenticatedUser();
        String sellerId = request.getPayloadString("sellerId");
        if (sellerId == null || sellerId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã người bán cần hủy theo dõi.");
        }
        sellerId = sellerId.trim();
        FollowDAO followDAO = new FollowDAO();
        followDAO.unfollow(currentUser.getId(), sellerId);
        List<FollowDAO.FollowerSummary> followers = followDAO.findFollowers(sellerId);

        return SocketResponse.ok(request, "Đã hủy theo dõi người bán.")
                .putData("sellerId", sellerId)
                .putData("following", false)
                .putData("followerCount", followers.size())
                .putData("followers", toFollowerDtoList(followers));
    }

    private SocketResponse handleGetNotifications(SocketRequest request) {
        User currentUser = requireAuthenticatedUser();
        NotificationDAO notificationDAO = new NotificationDAO();
        List<NotificationDAO.NotificationRecord> records = notificationDAO.findByUserId(currentUser.getId());
        int unreadCount = notificationDAO.countUnread(currentUser.getId());

        List<Map<String, Object>> dtoList = new ArrayList<>(records.size());
        for (NotificationDAO.NotificationRecord record : records) {
            dtoList.add(toNotificationDto(record));
        }

        return SocketResponse.ok(request, "Tải danh sách thông báo thành công.")
                .putData("unreadCount", unreadCount)
                .putData("notifications", dtoList);
    }

    private SocketResponse handleMarkNotificationsRead(SocketRequest request) {
        User currentUser = requireAuthenticatedUser();
        NotificationDAO notificationDAO = new NotificationDAO();
        notificationDAO.markAllRead(currentUser.getId());
        return SocketResponse.ok(request, "Đã đánh dấu tất cả thông báo là đã đọc.")
                .putData("unreadCount", 0);
    }

    private SocketResponse handleGetWallet(SocketRequest request) {
        User currentUser = requireAuthenticatedUser();
        UserDAO userDAO = new UserDAO();
        WalletDAO walletDAO = new WalletDAO();
        double balance = currentUserBalance(currentUser, userDAO);
        double heldBalance = (this.authenticatedBidder != null) ? this.authenticatedBidder.getHeldBalance() : 0.0;
        double availableBalance = Math.max(0.0, balance - heldBalance);
        List<WalletDAO.WalletTransaction> txs = walletDAO.findByUserId(currentUser.getId());

        return SocketResponse.ok(request, "Tải thông tin ví tiền thành công.")
                .putData("balance", balance)
                .putData("availableBalance", availableBalance)
                .putData("heldBalance", heldBalance)
                .putData("transactions", toWalletTxDtoList(txs));
    }

    private SocketResponse handleDeposit(SocketRequest request) {
        User currentUser = requireAuthenticatedUser();
        double amount = request.getRequiredPayloadDouble("amount");
        if (!Double.isFinite(amount) || amount <= 0) {
            throw new IllegalArgumentException("Số tiền nạp phải là số dương lớn hơn 0.");
        }
        if (amount > 10_000_000_000.0) {
            throw new IllegalArgumentException("Số tiền nạp mỗi lần tối đa 10,000,000,000 VNĐ.");
        }

        UserDAO userDAO = new UserDAO();
        WalletDAO walletDAO = new WalletDAO();
        DBConnection db = DBConnection.getInstance();
        WalletDAO.WalletTransaction recorded;
        double newBalance;
        double heldBalance;
        List<WalletDAO.WalletTransaction> history;

        synchronized (db) {
            double currentBalance = currentUserBalance(currentUser, userDAO);
            newBalance = currentBalance + amount;
            if (this.authenticatedBidder != null) {
                this.authenticatedBidder.setBalance(newBalance);
                heldBalance = this.authenticatedBidder.getHeldBalance();
            } else {
                heldBalance = 0.0;
            }
            userDAO.updateBalance(currentUser.getId(), newBalance);
            String note = request.getPayloadString("note");
            recorded = walletDAO.recordTransaction(currentUser.getId(), "DEPOSIT", amount, newBalance,
                    (note != null && !note.isBlank()) ? note : "Nạp tiền vào ví");
            history = walletDAO.findByUserId(currentUser.getId());
        }

        return SocketResponse.ok(request, String.format("Nạp thành công +%,.0f VNĐ vào ví!", amount))
                .putData("transaction", toWalletTxDto(recorded))
                .putData("balance", newBalance)
                .putData("availableBalance", Math.max(0.0, newBalance - heldBalance))
                .putData("heldBalance", heldBalance)
                .putData("transactions", toWalletTxDtoList(history));
    }

    private SocketResponse handleWithdraw(SocketRequest request) {
        User currentUser = requireAuthenticatedUser();
        double amount = request.getRequiredPayloadDouble("amount");
        if (!Double.isFinite(amount) || amount <= 0) {
            throw new IllegalArgumentException("Số tiền rút phải là số dương lớn hơn 0.");
        }

        UserDAO userDAO = new UserDAO();
        WalletDAO walletDAO = new WalletDAO();
        DBConnection db = DBConnection.getInstance();
        WalletDAO.WalletTransaction recorded;
        double newBalance;
        double heldBalance;
        List<WalletDAO.WalletTransaction> history;

        synchronized (db) {
            double currentBalance = currentUserBalance(currentUser, userDAO);
            heldBalance = (this.authenticatedBidder != null) ? this.authenticatedBidder.getHeldBalance() : 0.0;
            double availableBalance = Math.max(0.0, currentBalance - heldBalance);
            if (amount > availableBalance) {
                throw new IllegalArgumentException(String.format(
                        "Số dư khả dụng không đủ để rút! Khả dụng: %,.0f VNĐ (đang phong tỏa: %,.0f VNĐ).",
                        availableBalance, heldBalance));
            }
            newBalance = currentBalance - amount;
            if (this.authenticatedBidder != null) {
                this.authenticatedBidder.setBalance(newBalance);
            }
            userDAO.updateBalance(currentUser.getId(), newBalance);
            String note = request.getPayloadString("note");
            recorded = walletDAO.recordTransaction(currentUser.getId(), "WITHDRAW", amount, newBalance,
                    (note != null && !note.isBlank()) ? note : "Rút tiền khỏi ví");
            history = walletDAO.findByUserId(currentUser.getId());
        }

        return SocketResponse.ok(request, String.format("Rút thành công -%,.0f VNĐ từ ví!", amount))
                .putData("transaction", toWalletTxDto(recorded))
                .putData("balance", newBalance)
                .putData("availableBalance", Math.max(0.0, newBalance - heldBalance))
                .putData("heldBalance", heldBalance)
                .putData("transactions", toWalletTxDtoList(history));
    }

    private SocketResponse handleGetCollection(SocketRequest request) {
        User currentUser = requireAuthenticatedUser();
        CollectionDAO collectionDAO = new CollectionDAO();
        collectionDAO.backfillFromPaidAuctionsForOwner(currentUser.getId());
        List<CollectionDAO.CollectionItemRecord> records = collectionDAO.findByOwnerId(currentUser.getId());

        double totalValue = 0.0;
        List<Map<String, Object>> dtoList = new ArrayList<>(records.size());
        for (CollectionDAO.CollectionItemRecord rec : records) {
            totalValue += rec.winningPrice();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rec.id());
            m.put("auctionId", rec.auctionId());
            m.put("itemId", rec.itemId());
            m.put("sellerId", rec.sellerId());
            m.put("sellerUsername", rec.sellerUsername());
            m.put("title", rec.title());
            m.put("description", rec.description());
            m.put("category", rec.category());
            m.put("winningPrice", rec.winningPrice());
            m.put("wonAt", rec.wonAt());
            dtoList.add(m);
        }

        return SocketResponse.ok(request, "Tải bộ sưu tập vật phẩm thành công.")
                .putData("total", dtoList.size())
                .putData("totalValue", totalValue)
                .putData("items", dtoList);
    }

    private SocketResponse handleGetAuctions(SocketRequest request) {
        String statusFilter = request.getPayloadString("status");
        Collection<Auction> auctions;
        if (statusFilter != null && !statusFilter.isEmpty()) {
            AuctionStatus status = AuctionStatus.valueOf(statusFilter.toUpperCase());
            auctions = auctionManager.getAuctionsByStatus(status);
        } else {
            auctions = auctionManager.getAllAuctions();
        }

        UserDAO userDAO = new UserDAO();
        List<String> sellerIds = new ArrayList<>(auctions.size());
        for (Auction auction : auctions) {
            if (auction.getSellerId() != null && !auction.getSellerId().isBlank()) {
                sellerIds.add(auction.getSellerId());
            }
        }
        Map<String, String> sellerNameCache = new HashMap<>(userDAO.findUsernamesByIds(sellerIds));
        List<Map<String, Object>> auctionList = new ArrayList<>(auctions.size());
        for (Auction auction : auctions) {
            Map<String, Object> dto = JsonProtocolUtil.toAuctionDto(auction, false);
            String sellerId = auction.getSellerId();
            String sellerUsername = (sellerId == null || sellerId.isBlank())
                    ? "Người bán"
                    : sellerNameCache.getOrDefault(sellerId, sellerId);
            dto.put("sellerUsername", sellerUsername);
            auctionList.add(dto);
        }

        return SocketResponse.ok(request, "Lấy danh sách phiên đấu giá thành công.")
                .putData("total", auctionList.size())
                .putData("auctions", auctionList);
    }

    private SocketResponse handleGetAuctionDetail(SocketRequest request) {
        String auctionId = requireAuctionId(request);
        Auction auction = auctionManager.getAuctionOrThrow(auctionId);
        Map<String, Object> dto = JsonProtocolUtil.toAuctionDto(auction, true);
        dto.put("sellerUsername", resolveSellerUsername(auction.getSellerId(), new UserDAO(), new HashMap<>()));

        return SocketResponse.ok(request, "Lấy chi tiết phiên đấu giá thành công.")
                .putData("auction", dto);
    }

    private SocketResponse handleWatchAuction(SocketRequest request) {
        String auctionId = requireAuctionId(request);
        Auction auction = auctionManager.getAuctionOrThrow(auctionId);
        broadcastManager.watchAuction(auction.getId(), this);
        Map<String, Object> dto = JsonProtocolUtil.toAuctionDto(auction, true);
        dto.put("sellerUsername", resolveSellerUsername(auction.getSellerId(), new UserDAO(), new HashMap<>()));

        return SocketResponse.ok(request, "Đã đăng ký nhận cập nhật Realtime cho phiên: " + auction.getId())
                .putData("watcherCount", broadcastManager.getWatcherCount(auction.getId()))
                .putData("auction", dto);
    }

    private SocketResponse handleUnwatchAuction(SocketRequest request) {
        String auctionId = requireAuctionId(request);
        broadcastManager.unwatchAuction(auctionId, this);
        return SocketResponse.ok(request, "Đã hủy theo dõi phiên đấu giá: " + auctionId);
    }

    private SocketResponse handlePlaceBid(SocketRequest request) {
        String auctionId = requireAuctionId(request);
        Bidder bidder = resolveBidder(request);
        Auction auction = auctionManager.getAuctionOrThrow(auctionId);
        if (bidder.getId().equals(auction.getSellerId())) {
            throw new IllegalArgumentException("Bạn là người bán của phiên này nên không thể tự đặt giá.");
        }
        double amount = request.getRequiredPayloadDouble("amount");

        broadcastManager.watchAuction(auctionId, this);

        BidTransaction transaction = auctionManager.placeBid(auctionId, bidder, amount);
        Auction updatedAuction = auctionManager.getAuctionOrThrow(auctionId);

        return SocketResponse.ok(request, "Đặt giá thành công!")
                .putData("transaction", JsonProtocolUtil.toBidTransactionDto(transaction))
                .putData("currentHighestBid", updatedAuction.getCurrentHighestBid())
                .putData("minimumNextBid", updatedAuction.getMinimumNextBid())
                .putData("currentWinnerId", updatedAuction.getCurrentWinnerId())
                .putData("currentWinnerUsername", updatedAuction.getCurrentWinnerUsername())
                .putData("endTime", updatedAuction.getEndTime().toString());
    }

    private SocketResponse handleAutoBid(SocketRequest request) {
        String auctionId = requireAuctionId(request);
        Bidder bidder = resolveBidder(request);
        double maxBid = request.getRequiredPayloadDouble("maxBid");
        Auction auction = auctionManager.getAuctionOrThrow(auctionId);
        if (bidder.getId().equals(auction.getSellerId())) {
            throw new IllegalArgumentException("Bạn là người bán của phiên này nên không thể cài Auto-Bid.");
        }
        double increment = request.getPayloadDouble("increment", auction.getMinIncrement());

        broadcastManager.watchAuction(auctionId, this);

        AutoBidConfig config = auctionManager.registerAutoBid(auctionId, bidder, maxBid, increment);

        return SocketResponse.ok(request, "Đăng ký Auto-Bid thành công!")
                .putData("bidderId", config.getBidderId())
                .putData("maxBid", config.getMaxBid())
                .putData("increment", config.getIncrement())
                .putData("currentHighestBid", auction.getCurrentHighestBid())
                .putData("currentWinnerId", auction.getCurrentWinnerId())
                .putData("currentWinnerUsername", auction.getCurrentWinnerUsername());
    }

    private SocketResponse handleCreateAuction(SocketRequest request) {
        if (this.authenticatedUser != null && !this.authenticatedUser.canCreateAuction()) {
            throw new IllegalArgumentException(
                    "Tài khoản Người đấu giá (BIDDER) không được phép đăng bán sản phẩm. "
                            + "Vui lòng chuyển sang vai trò Người bán (SELLER) trong mục Tài khoản.");
        }
        String sellerId = (this.authenticatedUser != null)
                ? this.authenticatedUser.getId()
                : request.getUserId();
        if (sellerId == null || sellerId.trim().isEmpty()) {
            sellerId = request.getPayloadString("sellerId");
        }
        if (sellerId == null || sellerId.trim().isEmpty()) {
            throw new IllegalArgumentException("Vui lòng đăng nhập tài khoản Người bán trước khi đăng bán sản phẩm!");
        }

        String categoryStr = request.getPayloadString("category");
        ItemFactory.ItemType itemType = (categoryStr != null && !categoryStr.isEmpty())
                ? ItemFactory.ItemType.valueOf(categoryStr.trim().toUpperCase())
                : ItemFactory.ItemType.ELECTRONICS;

        String title = request.getPayloadString("title");
        if (title == null || title.isEmpty()) {
            throw new IllegalArgumentException("Tên sản phẩm đấu giá (title) không được để trống!");
        }
        String description = request.getPayloadString("description");
        if (description == null) {
            description = "";
        }
        double startingPrice = request.getRequiredPayloadDouble("startingPrice");
        if (!Double.isFinite(startingPrice) || startingPrice < 0) {
            throw new IllegalArgumentException("Giá khởi điểm không hợp lệ.");
        }
        double minIncrement = request.getPayloadDouble("minIncrement", Math.max(10_000.0, startingPrice * 0.05));
        if (!Double.isFinite(minIncrement) || minIncrement <= 0) {
            throw new IllegalArgumentException("Bước giá tối thiểu phải lớn hơn 0.");
        }
        int durationMinutes = Math.max(1, request.getPayloadInt("durationMinutes", 60));

        ItemFactory.createItem(itemType, "CHK-" + UUID.randomUUID().toString().substring(0, 8),
                title, description, startingPrice, request.getPayload());

        String sellerUsername = resolveSellerUsername(sellerId.trim(), new UserDAO(), new HashMap<>());
        PendingAuctionDAO pendingDAO = new PendingAuctionDAO();
        PendingAuctionDAO.PendingAuctionRecord pending = pendingDAO.enqueue(
                sellerId.trim(),
                sellerUsername,
                title.trim(),
                description,
                itemType.name(),
                startingPrice,
                minIncrement,
                durationMinutes);

        SocketResponse adminPush = SocketResponse.broadcast(
                        ActionType.NOTIFY_UPDATE,
                        pending.id(),
                        "Đơn đăng bán mới chờ duyệt từ @" + sellerUsername + ": \"" + pending.title() + "\"")
                .putData("eventType", "PENDING_AUCTION_SUBMITTED")
                .putData("pendingAuction", toPendingAuctionDto(pending));
        broadcastManager.sendToRole("ADMIN", adminPush);

        return SocketResponse.ok(request,
                        "Sản phẩm \"" + pending.title()
                                + "\" đã được gửi vào hàng đợi kiểm duyệt. Vui lòng chờ Admin xác nhận trước khi hiển thị lên sàn!")
                .putData("queued", true)
                .putData("pendingId", pending.id())
                .putData("pendingAuction", toPendingAuctionDto(pending));
    }

    private User requireAdminUser() {
        User user = requireAuthenticatedUser();
        if (!"ADMIN".equalsIgnoreCase(user.getRoleName())) {
            throw new IllegalArgumentException("Chức năng này chỉ dành cho Quản trị viên (ADMIN).");
        }
        return user;
    }

    private SocketResponse handleAdminGetPendingAuctions(SocketRequest request) {
        requireAdminUser();
        List<PendingAuctionDAO.PendingAuctionRecord> queue = new PendingAuctionDAO().findPendingQueue();
        List<Map<String, Object>> dtoList = new ArrayList<>(queue.size());
        for (PendingAuctionDAO.PendingAuctionRecord rec : queue) {
            dtoList.add(toPendingAuctionDto(rec));
        }
        return SocketResponse.ok(request, "Tải hàng đợi sản phẩm chờ duyệt thành công.")
                .putData("total", dtoList.size())
                .putData("pendingAuctions", dtoList);
    }

    private SocketResponse handleAdminApproveAuction(SocketRequest request) {
        requireAdminUser();
        String pendingId = request.getPayloadString("pendingId");
        if (pendingId == null || pendingId.isBlank()) {
            pendingId = request.getAuctionId();
        }
        if (pendingId == null || pendingId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã đơn chờ duyệt (pendingId).");
        }
        final String targetPendingId = pendingId.trim();

        PendingAuctionDAO pendingDAO = new PendingAuctionDAO();
        PendingAuctionDAO.PendingAuctionRecord pending = pendingDAO.findById(targetPendingId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn chờ duyệt: " + targetPendingId));
        if (!"PENDING".equalsIgnoreCase(pending.status())) {
            throw new IllegalArgumentException("Đơn chờ duyệt này đã được xử lý trước đó (" + pending.status() + ").");
        }
        if (!pendingDAO.markReviewed(pending.id(), "APPROVED", "Admin đã phê duyệt mở bán")) {
            throw new IllegalStateException("Không thể cập nhật trạng thái duyệt cho đơn " + pending.id());
        }

        ItemFactory.ItemType itemType;
        try {
            itemType = ItemFactory.ItemType.valueOf(pending.category().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            itemType = ItemFactory.ItemType.ELECTRONICS;
        }
        String itemId = "ITEM-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Item item = ItemFactory.createItem(itemType, itemId, pending.title(), pending.description(),
                pending.startingPrice(), Map.of());

        String auctionId = "AUC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        LocalDateTime startTime = LocalDateTime.now().minusSeconds(1);
        LocalDateTime endTime = startTime.plusMinutes(Math.max(1, pending.durationMinutes()));

        Auction auction = new Auction(auctionId, item, pending.sellerId(), pending.minIncrement(), startTime, endTime);
        auction.startAuction();

        auctionManager.registerAuction(auction);
        AuctionPersistenceService.getInstance().persistCreatedAuction(auction);

        String sellerUsername = resolveSellerUsername(auction.getSellerId(), new UserDAO(), new HashMap<>());
        Map<String, Object> auctionDto = JsonProtocolUtil.toAuctionDto(auction, false);
        auctionDto.put("sellerUsername", sellerUsername);

        SocketResponse notifyNewAuction = SocketResponse.broadcast(
                        ActionType.STATUS_UPDATE,
                        auction.getId(),
                        "Phiên đấu giá mới vừa được Admin duyệt mở bán: " + item.getTitle())
                .putData("eventType", "AUCTION_CREATED")
                .putData("auction", auctionDto);
        broadcastManager.broadcastToAll(notifyNewAuction.toJson());

        NotificationDAO notificationDAO = new NotificationDAO();
        NotificationDAO.NotificationRecord sellerNotif = notificationDAO.create(
                pending.sellerId(),
                AuthenticationService.DEFAULT_ADMIN_ID,
                auction.getId(),
                "Đơn đăng bán đã được Admin duyệt",
                "Sản phẩm \"" + item.getTitle() + "\" của bạn đã được Admin phê duyệt và hiển thị lên sàn đấu giá.");
        broadcastManager.sendToUser(pending.sellerId(),
                SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, auction.getId(), sellerNotif.message())
                        .putData("eventType", "AUCTION_APPROVED")
                        .putData("unreadCount", notificationDAO.countUnread(pending.sellerId()))
                        .putData("notification", toNotificationDto(sellerNotif)));

        notifyFollowersOfNewListing(auction, sellerUsername);

        return SocketResponse.ok(request, "Đã phê duyệt và mở bán sản phẩm \"" + item.getTitle() + "\" lên sàn!")
                .putData("pendingId", pending.id())
                .putData("auction", auctionDto);
    }

    private SocketResponse handleAdminRejectAuction(SocketRequest request) {
        requireAdminUser();
        String pendingId = request.getPayloadString("pendingId");
        if (pendingId == null || pendingId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã đơn chờ duyệt (pendingId).");
        }
        String reason = request.getPayloadString("reason");
        if (reason == null || reason.isBlank()) {
            reason = "Nội dung sản phẩm chưa đạt tiêu chuẩn kiểm duyệt của sàn.";
        }

        PendingAuctionDAO pendingDAO = new PendingAuctionDAO();
        PendingAuctionDAO.PendingAuctionRecord pending = pendingDAO.findById(pendingId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đơn chờ duyệt: " + pendingId));
        if (!"PENDING".equalsIgnoreCase(pending.status())) {
            throw new IllegalArgumentException("Đơn chờ duyệt này đã được xử lý trước đó.");
        }
        pendingDAO.markReviewed(pending.id(), "REJECTED", reason);

        NotificationDAO notificationDAO = new NotificationDAO();
        NotificationDAO.NotificationRecord sellerNotif = notificationDAO.create(
                pending.sellerId(),
                AuthenticationService.DEFAULT_ADMIN_ID,
                "",
                "Đơn đăng bán bị Admin từ chối",
                "Sản phẩm \"" + pending.title() + "\" không được duyệt lên sàn. Lý do: " + reason);
        broadcastManager.sendToUser(pending.sellerId(),
                SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, "", sellerNotif.message())
                        .putData("eventType", "AUCTION_REJECTED")
                        .putData("unreadCount", notificationDAO.countUnread(pending.sellerId()))
                        .putData("notification", toNotificationDto(sellerNotif)));

        return SocketResponse.ok(request, "Đã từ chối đơn đăng bán \"" + pending.title() + "\".")
                .putData("pendingId", pending.id());
    }

    private SocketResponse handleAdminGetUsers(SocketRequest request) {
        requireAdminUser();
        UserDAO userDAO = new UserDAO();
        WarningDAO warningDAO = new WarningDAO();
        LocalDateTime now = LocalDateTime.now();
        List<UserDAO.AdminUserSummary> allUsers = userDAO.findAllAdminSummaries();
        Map<String, List<WarningDAO.WarningRecord>> warningsByUser = warningDAO.findAllActiveWarningsGrouped(now);

        List<Map<String, Object>> dtoList = new ArrayList<>(allUsers.size());
        for (UserDAO.AdminUserSummary u : allUsers) {
            List<WarningDAO.WarningRecord> activeWarnings = warningsByUser.getOrDefault(u.userId(), List.of());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", u.userId());
            m.put("username", u.username());
            m.put("displayName", u.displayName());
            m.put("email", u.email());
            m.put("role", u.role());
            m.put("balance", u.balance());
            m.put("locked", u.locked());
            m.put("activeWarnings", activeWarnings.size());
            m.put("warningExpiresAt", activeWarnings.isEmpty() ? "" : activeWarnings.get(0).expiresAt());
            m.put("latestWarningReason", activeWarnings.isEmpty() ? "" : activeWarnings.get(0).reason());
            dtoList.add(m);
        }
        return SocketResponse.ok(request, "Tải danh sách tài khoản người dùng thành công.")
                .putData("total", dtoList.size())
                .putData("users", dtoList);
    }

    private SocketResponse handleAdminWarnUser(SocketRequest request) {
        User admin = requireAdminUser();
        String targetUserId = request.getPayloadString("userId");
        if (targetUserId == null || targetUserId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã người dùng cần cảnh báo.");
        }
        String reason = request.getPayloadString("reason");
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Vui lòng nhập lý do cảnh báo vi phạm.");
        }
        reason = reason.trim();

        UserDAO userDAO = new UserDAO();
        User target = userDAO.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy người dùng: " + targetUserId));
        if ("ADMIN".equalsIgnoreCase(target.getRoleName())) {
            throw new IllegalArgumentException("Không thể cảnh báo tài khoản Quản trị viên.");
        }

        WarningDAO warningDAO = new WarningDAO();
        LocalDateTime now = LocalDateTime.now();
        List<WarningDAO.WarningRecord> activeWarnings = warningDAO.findActiveWarnings(target.getId(), now);

        if (!activeWarnings.isEmpty()) {
            String deleteNotice = String.format(
                    "Tài khoản @%s của bạn đã bị XÓA VĨNH VIỄN do tái phạm lần thứ 2 trong thời hạn cảnh báo 1 tuần. Lý do vi phạm lần 2: %s.",
                    target.getUsername(), reason);
            SocketResponse kickPush = SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, "", deleteNotice)
                    .putData("eventType", "ACCOUNT_DELETED")
                    .putData("reason", reason)
                    .putData("strikeCount", 2);
            broadcastManager.sendToUser(target.getId(), kickPush);

            activeBidders.remove(target.getId());
            userDAO.delete(target.getId());
            broadcastManager.forceLogoutUser(target.getId());

            return SocketResponse.ok(request,
                            "Người dùng @" + target.getUsername()
                                    + " đã vi phạm lần 2 trong thời hạn cảnh báo 1 tuần -> Đã XÓA TÀI KHOẢN VĨNH VIỄN!")
                    .putData("actionTaken", "DELETED_PERMANENTLY")
                    .putData("deleted", true)
                    .putData("userId", target.getId())
                    .putData("username", target.getUsername());
        }

        WarningDAO.WarningRecord warning = warningDAO.createWarning(target.getId(), admin.getId(), reason, now);
        String expiryFormatted = LocalDateTime.parse(warning.expiresAt())
                .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
        String roleText = "SELLER".equalsIgnoreCase(target.getRoleName()) ? "Người bán (Seller)" : "Người đấu giá (Bidder)";
        String warnTitle = "Cảnh báo vi phạm lần 1/2 (Hiệu lực 7 ngày)";
        String warnMessage = String.format(
                "Tài khoản %s (@%s) vừa nhận CẢNH BÁO VI PHẠM từ Admin. Lý do: %s. "
                        + "Cảnh báo có thời hạn 1 tuần (đến %s). "
                        + "LƯU Ý: Nếu bạn vi phạm lần thứ 2 trong thời hạn 7 ngày này, tài khoản của bạn sẽ bị XÓA VĨNH VIỄN!",
                roleText, target.getUsername(), reason, expiryFormatted);

        NotificationDAO notificationDAO = new NotificationDAO();
        NotificationDAO.NotificationRecord savedNotif = notificationDAO.create(
                target.getId(), admin.getId(), "", warnTitle, warnMessage);

        SocketResponse warnPush = SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, "", warnMessage)
                .putData("eventType", "ADMIN_WARNING")
                .putData("warningId", warning.id())
                .putData("expiresAt", warning.expiresAt())
                .putData("expiresAtFormatted", expiryFormatted)
                .putData("reason", reason)
                .putData("unreadCount", notificationDAO.countUnread(target.getId()))
                .putData("notification", toNotificationDto(savedNotif));
        broadcastManager.sendToUser(target.getId(), warnPush);

        return SocketResponse.ok(request,
                        "Đã gửi cảnh báo vi phạm lần 1/2 (thời hạn 7 ngày đến " + expiryFormatted
                                + ") tới @" + target.getUsername() + ".")
                .putData("actionTaken", "WARNED")
                .putData("deleted", false)
                .putData("userId", target.getId())
                .putData("warningId", warning.id())
                .putData("expiresAt", warning.expiresAt())
                .putData("activeWarnings", 1);
    }

    private SocketResponse handleAdminDeleteUser(SocketRequest request) {
        requireAdminUser();
        String targetUserId = request.getPayloadString("userId");
        if (targetUserId == null || targetUserId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã người dùng cần xóa.");
        }
        String reason = request.getPayloadString("reason");
        if (reason == null || reason.isBlank()) {
            reason = "Vi phạm quy định sàn đấu giá BIDION.";
        }

        UserDAO userDAO = new UserDAO();
        User target = userDAO.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy người dùng: " + targetUserId));
        if ("ADMIN".equalsIgnoreCase(target.getRoleName())) {
            throw new IllegalArgumentException("Không thể xóa tài khoản Quản trị viên.");
        }

        String notice = "Tài khoản @" + target.getUsername() + " của bạn đã bị Quản trị viên XÓA VĨNH VIỄN. Lý do: " + reason;
        SocketResponse kickPush = SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, "", notice)
                .putData("eventType", "ACCOUNT_DELETED")
                .putData("reason", reason);
        broadcastManager.sendToUser(target.getId(), kickPush);

        activeBidders.remove(target.getId());
        userDAO.delete(target.getId());
        broadcastManager.forceLogoutUser(target.getId());

        return SocketResponse.ok(request, "Đã xóa vĩnh viễn tài khoản @" + target.getUsername() + ".")
                .putData("deleted", true)
                .putData("userId", target.getId())
                .putData("username", target.getUsername());
    }

    private SocketResponse handleAdminClearWarnings(SocketRequest request) {
        User admin = requireAdminUser();
        String targetUserId = request.getPayloadString("userId");
        if (targetUserId == null || targetUserId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã người dùng cần xóa cảnh báo.");
        }
        UserDAO userDAO = new UserDAO();
        User target = userDAO.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy người dùng: " + targetUserId));

        int removedCount = new WarningDAO().clearWarningsForUser(target.getId());
        if (removedCount > 0) {
            NotificationDAO notificationDAO = new NotificationDAO();
            String msg = "Quản trị viên đã gỡ bỏ toàn bộ cảnh báo vi phạm cho tài khoản @" + target.getUsername()
                    + ". Trạng thái tài khoản của bạn đã trở lại bình thường (0/2).";
            NotificationDAO.NotificationRecord saved = notificationDAO.create(
                    target.getId(), admin.getId(), "", "Cảnh báo vi phạm đã được gỡ bỏ", msg);
            broadcastManager.sendToUser(target.getId(),
                    SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, "", msg)
                            .putData("eventType", "WARNING_CLEARED")
                            .putData("unreadCount", notificationDAO.countUnread(target.getId()))
                            .putData("notification", toNotificationDto(saved)));
        }

        return SocketResponse.ok(request,
                        removedCount > 0
                                ? "Đã gỡ bỏ " + removedCount + " cảnh báo cho @" + target.getUsername() + "."
                                : "Tài khoản @" + target.getUsername() + " hiện không có cảnh báo nào.")
                .putData("userId", target.getId())
                .putData("clearedCount", removedCount);
    }

    private SocketResponse handleAdminDeleteAuction(SocketRequest request) {
        return deleteAuction(request, requireAdminUser(), true);
    }

    private SocketResponse handleSellerDeleteAuction(SocketRequest request) {
        User seller = requireAuthenticatedUser();
        if (!"SELLER".equalsIgnoreCase(seller.getRoleName())) {
            throw new IllegalArgumentException("Chỉ người bán mới có quyền xóa phiên do mình tạo.");
        }
        return deleteAuction(request, seller, false);
    }

    private SocketResponse deleteAuction(SocketRequest request, User actor, boolean adminDeletion) {
        String auctionId = request.getAuctionId();
        if (auctionId == null || auctionId.isBlank()) {
            auctionId = request.getPayloadString("auctionId");
        }
        if (auctionId == null || auctionId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã phiên đấu giá cần xóa (auctionId).");
        }
        String targetId = auctionId.trim();
        String reason = request.getPayloadString("reason");
        if (reason == null || reason.isBlank()) {
            reason = adminDeletion ? "Quản trị viên gỡ bỏ phiên đấu giá khỏi sàn."
                    : "Người bán gỡ bỏ phiên đấu giá của mình khỏi sàn.";
        }

        Auction liveAuction = auctionManager.getAuction(targetId);
        AuctionDAO auctionDAO = new AuctionDAO();
        Optional<AuctionDAO.AuctionRecord> dbRecord = auctionDAO.findById(targetId);
        if (liveAuction == null && dbRecord.isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy phiên đấu giá: " + targetId);
        }

        String sellerId = liveAuction != null ? liveAuction.getSellerId() : dbRecord.get().sellerId();
        if (!adminDeletion && !actor.getId().equals(sellerId)) {
            throw new IllegalArgumentException("Bạn chỉ có quyền xóa phiên đấu giá do chính mình tạo.");
        }
        String itemTitle = (liveAuction != null && liveAuction.getItem() != null)
                ? liveAuction.getItem().getTitle()
                : targetId;

        if (liveAuction != null && (liveAuction.getStatus() == AuctionStatus.OPEN
                || liveAuction.getStatus() == AuctionStatus.RUNNING
                || liveAuction.getStatus() == AuctionStatus.FINISHED)) {
            liveAuction.cancelAuction();
        }
        if (dbRecord.isPresent() && !auctionDAO.deleteById(targetId)) {
            throw new IllegalStateException("Không thể xóa phiên khỏi cơ sở dữ liệu. Vui lòng thử lại.");
        }
        auctionManager.unregisterAuction(targetId);

        SocketResponse deleteBroadcast = SocketResponse.broadcast(
                        ActionType.STATUS_UPDATE,
                        targetId,
                        "Phiên đấu giá \"" + itemTitle + "\" đã được "
                                + (adminDeletion ? "Quản trị viên" : "người bán") + " xóa khỏi sàn.")
                .putData("eventType", "AUCTION_DELETED")
                .putData("auctionId", targetId);
        broadcastManager.broadcastToAll(deleteBroadcast.toJson());

        if (adminDeletion && sellerId != null && !sellerId.isBlank() && new UserDAO().findById(sellerId).isPresent()) {
            NotificationDAO notificationDAO = new NotificationDAO();
            String msg = "Phiên đấu giá \"" + itemTitle + "\" (" + targetId
                    + ") của bạn đã bị Quản trị viên xóa khỏi sàn. Lý do: " + reason;
            NotificationDAO.NotificationRecord saved = notificationDAO.create(
                    sellerId, actor.getId(), "", "Phiên đấu giá đã bị xóa bởi Admin", msg);
            broadcastManager.sendToUser(sellerId,
                    SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, "", msg)
                            .putData("eventType", "AUCTION_DELETED")
                            .putData("unreadCount", notificationDAO.countUnread(sellerId))
                            .putData("notification", toNotificationDto(saved)));
        }

        return SocketResponse.ok(request, "Đã xóa phiên đấu giá \"" + itemTitle + "\" (" + targetId + ") khỏi sàn!")
                .putData("deleted", true)
                .putData("auctionId", targetId);
    }

    private static Map<String, Object> toPendingAuctionDto(PendingAuctionDAO.PendingAuctionRecord rec) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pendingId", rec.id());
        m.put("sellerId", rec.sellerId());
        m.put("sellerUsername", rec.sellerUsername());
        m.put("title", rec.title());
        m.put("description", rec.description());
        m.put("category", rec.category());
        m.put("startingPrice", rec.startingPrice());
        m.put("minIncrement", rec.minIncrement());
        m.put("durationMinutes", rec.durationMinutes());
        m.put("status", rec.status());
        m.put("reviewNote", rec.reviewNote());
        m.put("createdAt", rec.createdAt());
        return m;
    }

    private void notifyFollowersOfNewListing(Auction auction, String sellerUsername) {
        try {
            FollowDAO followDAO = new FollowDAO();
            List<String> followerIds = followDAO.findFollowerIds(auction.getSellerId());
            if (followerIds.isEmpty()) {
                return;
            }
            NotificationDAO notificationDAO = new NotificationDAO();
            String notifTitle = "Sản phẩm mới từ " + sellerUsername;
            String notifMessage = String.format(
                    "%s vừa đăng bán \"%s\" (Giá khởi điểm: %,.0f VNĐ).",
                    sellerUsername, auction.getItem().getTitle(), auction.getItem().getStartingPrice());

            for (String followerId : followerIds) {
                if (followerId.equals(auction.getSellerId())) {
                    continue;
                }
                NotificationDAO.NotificationRecord saved = notificationDAO.create(
                        followerId, auction.getSellerId(), auction.getId(), notifTitle, notifMessage);
                int unreadCount = notificationDAO.countUnread(followerId);
                SocketResponse push = SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, auction.getId(), notifMessage)
                        .putData("eventType", "SELLER_NEW_LISTING")
                        .putData("sellerId", auction.getSellerId())
                        .putData("sellerUsername", sellerUsername)
                        .putData("unreadCount", unreadCount)
                        .putData("notification", toNotificationDto(saved));
                broadcastManager.sendToUser(followerId, push);
            }
        } catch (Exception e) {
            System.err.println("[ClientHandler] Lỗi gửi thông báo người theo dõi: " + e.getMessage());
        }
    }

    private SocketResponse handleCloseAuction(SocketRequest request) {
        User seller = requireAuthenticatedUser();
        String auctionId = requireAuctionId(request);
        Auction auction = auctionManager.getAuctionOrThrow(auctionId);

        if (!seller.getId().equals(auction.getSellerId())) {
            throw new IllegalArgumentException("Bạn chỉ có quyền dừng phiên đấu giá do chính mình tạo.");
        }
        if (auction.getStatus() != AuctionStatus.RUNNING) {
            throw new IllegalArgumentException(
                    "Chỉ có thể dừng phiên đấu giá đang diễn ra (RUNNING). Trạng thái hiện tại: " + auction.getStatus());
        }

        auction.closeAuction();
        new AuctionDAO().updateEndTime(auction.getId(), auction.getEndTime().toString());
        AuctionPersistenceService.getInstance()
                .settleFinishedAuctionIfNeeded(auction, activeBidders, broadcastManager);

        String winnerUsername = auction.getCurrentWinnerUsername();
        String message = (winnerUsername != null && !winnerUsername.isBlank())
                ? String.format("Đã dừng phiên đấu giá sớm và thanh toán thành công! Người thắng là @%s với giá %,.0f VNĐ.",
                        winnerUsername, auction.getCurrentHighestBid())
                : "Đã dừng phiên đấu giá sớm (chưa có người tham gia trả giá).";

        return SocketResponse.ok(request, message)
                .putData("auction", JsonProtocolUtil.toAuctionDto(auction, false));
    }

    private SocketResponse handleCancelAuction(SocketRequest request) {
        String auctionId = requireAuctionId(request);
        Auction auction = auctionManager.getAuctionOrThrow(auctionId);
        auction.cancelAuction();

        return SocketResponse.ok(request, "Đã hủy phiên đấu giá [" + auctionId + "] thành công!")
                .putData("auction", JsonProtocolUtil.toAuctionDto(auction, false));
    }

    private String requireAuctionId(SocketRequest request) {
        String auctionId = request.getAuctionId();
        if (auctionId == null || auctionId.trim().isEmpty()) {
            auctionId = request.getPayloadString("auctionId");
        }
        if (auctionId == null || auctionId.trim().isEmpty()) {
            throw new IllegalArgumentException("Thiếu mã phiên đấu giá (auctionId)!");
        }
        return auctionId.trim();
    }

    private Bidder resolveBidder(SocketRequest request) {
        if (this.authenticatedUser != null && !this.authenticatedUser.canBid()) {
            throw new IllegalArgumentException(
                    "Tài khoản Người bán (SELLER) không được phép tham gia đấu giá. "
                            + "Vui lòng chuyển sang vai trò Người đấu giá (BIDDER) trong mục Tài khoản.");
        }
        if (this.authenticatedBidder != null) {
            String requestedId = request.getUserId();
            if (requestedId != null && !requestedId.equals(this.authenticatedBidder.getId())) {
                throw new IllegalArgumentException("Tài khoản đặt giá không khớp phiên đăng nhập.");
            }
            return this.authenticatedBidder;
        }
        throw new IllegalArgumentException("Vui lòng đăng nhập tài khoản người đấu giá trước khi đặt giá.");
    }

    public boolean sendResponse(SocketResponse response) {
        if (response == null) {
            return false;
        }
        return sendJsonLine(response.toJson());
    }

    public boolean sendJsonLine(String jsonLine) {
        if (!running.get() || jsonLine == null) {
            return false;
        }
        synchronized (writeLock) {
            if (writer == null) {
                return false;
            }
            writer.println(jsonLine);
            return !writer.checkError();
        }
    }

    private User requireAuthenticatedUser() {
        if (this.authenticatedUser == null) {
            throw new IllegalArgumentException("Vui lòng đăng nhập trước khi thực hiện thao tác này.");
        }
        return this.authenticatedUser;
    }

    private double currentUserBalance(User user, UserDAO userDAO) {
        if (this.authenticatedBidder != null) {
            return this.authenticatedBidder.getBalance();
        }
        return userDAO.findBalance(user.getId());
    }

    private String resolveSellerUsername(String sellerId, UserDAO userDAO, Map<String, String> cache) {
        if (sellerId == null || sellerId.isBlank()) {
            return "Người bán";
        }
        return cache.computeIfAbsent(sellerId, id ->
                userDAO.findById(id).map(User::getUsername).orElse(id));
    }

    private List<Map<String, Object>> buildSellerListedAuctions(String sellerId) {
        Map<String, Map<String, Object>> byAuctionId = new LinkedHashMap<>();
        for (Auction auction : auctionManager.getAllAuctions()) {
            if (sellerId.equals(auction.getSellerId())) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("auctionId", auction.getId());
                row.put("title", auction.getItem() != null ? auction.getItem().getTitle() : auction.getId());
                row.put("startingPrice", auction.getItem() != null ? auction.getItem().getStartingPrice() : 0.0);
                row.put("currentPrice", auction.getCurrentHighestBid());
                row.put("status", auction.getStatus().name());
                row.put("endTime", auction.getEndTime().toString());
                byAuctionId.put(auction.getId(), row);
            }
        }
        try {
            AuctionDAO auctionDAO = new AuctionDAO();
            ItemDAO itemDAO = new ItemDAO();
            Map<String, Item> itemMap = new HashMap<>();
            for (Item item : itemDAO.findBySellerId(sellerId)) {
                itemMap.put(item.getId(), item);
            }
            for (AuctionDAO.AuctionRecord rec : auctionDAO.findBySellerId(sellerId)) {
                byAuctionId.computeIfAbsent(rec.id(), id -> {
                    Item item = itemMap.get(rec.itemId());
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("auctionId", rec.id());
                    row.put("title", item != null ? item.getTitle() : rec.itemId());
                    row.put("startingPrice", item != null ? item.getStartingPrice() : rec.currentPrice());
                    row.put("currentPrice", rec.currentPrice());
                    row.put("status", rec.status());
                    row.put("endTime", rec.endTime());
                    return row;
                });
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(byAuctionId.values());
    }

    private static List<Map<String, Object>> toFollowerDtoList(List<FollowDAO.FollowerSummary> followers) {
        List<Map<String, Object>> list = new ArrayList<>(followers.size());
        for (FollowDAO.FollowerSummary f : followers) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", f.userId());
            m.put("username", f.username());
            m.put("displayName", f.displayName());
            m.put("followedAt", "");
            list.add(m);
        }
        return list;
    }

    private static Map<String, Object> toNotificationDto(NotificationDAO.NotificationRecord n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.id());
        m.put("sellerId", n.sellerId());
        m.put("auctionId", n.auctionId());
        m.put("title", n.title());
        m.put("message", n.message());
        m.put("read", n.read());
        m.put("createdAt", n.createdAt());
        return m;
    }

    private static List<Map<String, Object>> toWalletTxDtoList(List<WalletDAO.WalletTransaction> txs) {
        List<Map<String, Object>> list = new ArrayList<>(txs.size());
        for (WalletDAO.WalletTransaction tx : txs) {
            list.add(toWalletTxDto(tx));
        }
        return list;
    }

    private static Map<String, Object> toWalletTxDto(WalletDAO.WalletTransaction tx) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("transactionId", tx.id());
        m.put("type", tx.type());
        m.put("amount", tx.amount());
        m.put("balanceAfter", tx.balanceAfter());
        m.put("note", tx.note() != null ? tx.note() : "");
        m.put("createdAt", tx.createdAt());
        return m;
    }

    public String getAuthenticatedUserId() {
        return authenticatedUser != null ? authenticatedUser.getId() : null;
    }

    public String getAuthenticatedRole() {
        return authenticatedUser != null ? authenticatedUser.getRoleName() : null;
    }

    public void clearAuthenticationState() {
        this.authenticatedUser = null;
        this.authenticatedBidder = null;
    }

    public String getClientId() {
        return clientId;
    }

    @Override
    public void close() {
        if (running.compareAndSet(true, false)) {
            broadcastManager.unregisterClient(this);
            try {
                if (socket != null && !socket.isClosed()) {
                    socket.close();
                }
            } catch (IOException ignored) {
            }
        }
    }
}