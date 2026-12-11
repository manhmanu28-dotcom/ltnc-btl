package com.auction.client.service;

import com.auction.server.network.AuctionSocketClient;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * AccountClientService: Giao tiếp Socket cho hồ sơ cá nhân, đổi vai trò (BIDDER/SELLER),
 * trang cá nhân Seller, theo dõi người bán, thông báo và ví tiền (Nạp/Rút).
 */
public class AccountClientService {

    public record FollowerItem(String userId, String username, String displayName, String followedAt) {
    }

    public record ListedAuctionItem(
            String auctionId,
            String title,
            double startingPrice,
            double currentPrice,
            String status,
            String endTime
    ) {
    }

    public record ProfileSnapshot(
            String userId,
            String username,
            String displayName,
            String email,
            String bio,
            String phone,
            String role,
            boolean canBid,
            boolean canCreateAuction,
            double balance,
            double availableBalance,
            double heldBalance,
            double rating,
            int followerCount,
            List<FollowerItem> followers,
            List<ListedAuctionItem> listedAuctions,
            int unreadNotifications
    ) {
    }

    public record SellerProfileSnapshot(
            String sellerId,
            String username,
            String displayName,
            String bio,
            String phone,
            String role,
            double rating,
            boolean self,
            boolean following,
            int followerCount,
            List<FollowerItem> followers,
            List<ListedAuctionItem> listedAuctions
    ) {
    }

    public record NotificationItem(
            String id,
            String sellerId,
            String auctionId,
            String title,
            String message,
            boolean read,
            String createdAt
    ) {
    }

    public record NotificationFeed(int unreadCount, List<NotificationItem> items) {
    }

    public record WalletTransactionItem(
            String transactionId,
            String type,
            double amount,
            double balanceAfter,
            String note,
            String createdAt
    ) {
        public boolean isDeposit() {
            return "DEPOSIT".equalsIgnoreCase(type);
        }
    }

    public record WalletSnapshot(
            double balance,
            double availableBalance,
            double heldBalance,
            List<WalletTransactionItem> transactions,
            String message
    ) {
    }

    public record CollectionItem(
            String id,
            String auctionId,
            String itemId,
            String sellerId,
            String sellerUsername,
            String title,
            String description,
            String category,
            double winningPrice,
            String wonAt
    ) {
    }

    public record CollectionSnapshot(
            int total,
            double totalValue,
            List<CollectionItem> items
    ) {
    }

    public record RoleSwitchResult(
            String role,
            boolean canBid,
            boolean canCreateAuction,
            double balance,
            double availableBalance,
            double heldBalance,
            String message
    ) {
    }

    public record PendingAuctionItem(
            String pendingId,
            String sellerId,
            String sellerUsername,
            String title,
            String description,
            String category,
            double startingPrice,
            double minIncrement,
            int durationMinutes,
            String status,
            String createdAt
    ) {
    }

    public record AdminUserItem(
            String userId,
            String username,
            String displayName,
            String email,
            String role,
            double balance,
            boolean locked,
            int activeWarnings,
            String warningExpiresAt,
            String latestWarningReason
    ) {
    }

    public record AdminWarnResult(String actionTaken, boolean deleted, String message) {
    }

    public record AdminAuctionItem(
            String auctionId,
            String title,
            String sellerId,
            String sellerUsername,
            double currentPrice,
            String status,
            String endTime
    ) {
    }

    private final AuctionSocketClient client;

    public AccountClientService(AuctionSocketClient client) {
        this.client = client;
    }

    public ProfileSnapshot getProfile() throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.GET_PROFILE));
        Map<String, Object> d = resp.getData();
        return new ProfileSnapshot(
                str(d.get("userId"), ""),
                str(d.get("username"), ""),
                str(d.get("displayName"), str(d.get("username"), "")),
                str(d.get("email"), ""),
                str(d.get("bio"), ""),
                str(d.get("phone"), ""),
                str(d.get("role"), "BIDDER"),
                bool(d.get("canBid"), true),
                bool(d.get("canCreateAuction"), false),
                dbl(d.get("balance")),
                dbl(d.get("availableBalance")),
                dbl(d.get("heldBalance")),
                dbl(d.get("rating"), 5.0),
                integer(d.get("followerCount")),
                parseFollowers(d.get("followers")),
                parseListedAuctions(d.get("listedAuctions")),
                integer(d.get("unreadNotifications"))
        );
    }

    public String updateProfile(String displayName, String email, String phone, String bio) throws IOException {
        SocketRequest req = SocketRequest.of(ActionType.UPDATE_PROFILE)
                .putPayload("displayName", displayName)
                .putPayload("email", email)
                .putPayload("phone", phone)
                .putPayload("bio", bio);
        return sendAndRequireOk(req).getMessage();
    }

    public RoleSwitchResult switchRole(String targetRole) throws IOException {
        SocketRequest req = SocketRequest.of(ActionType.SWITCH_ROLE)
                .putPayload("role", targetRole);
        SocketResponse resp = sendAndRequireOk(req);
        Map<String, Object> d = resp.getData();
        return new RoleSwitchResult(
                str(d.get("role"), targetRole),
                bool(d.get("canBid"), "BIDDER".equalsIgnoreCase(targetRole)),
                bool(d.get("canCreateAuction"), "SELLER".equalsIgnoreCase(targetRole)),
                dbl(d.get("balance")),
                dbl(d.get("availableBalance")),
                dbl(d.get("heldBalance")),
                resp.getMessage()
        );
    }

    public SellerProfileSnapshot getSellerProfile(String sellerId) throws IOException {
        SocketRequest req = SocketRequest.of(ActionType.GET_SELLER_PROFILE)
                .putPayload("sellerId", sellerId);
        SocketResponse resp = sendAndRequireOk(req);
        Map<String, Object> d = resp.getData();
        return new SellerProfileSnapshot(
                str(d.get("sellerId"), sellerId),
                str(d.get("username"), sellerId),
                str(d.get("displayName"), str(d.get("username"), sellerId)),
                str(d.get("bio"), ""),
                str(d.get("phone"), ""),
                str(d.get("role"), "SELLER"),
                dbl(d.get("rating"), 5.0),
                bool(d.get("isSelf"), false),
                bool(d.get("following"), false),
                integer(d.get("followerCount")),
                parseFollowers(d.get("followers")),
                parseListedAuctions(d.get("listedAuctions"))
        );
    }

    public SocketResponse followSeller(String sellerId) throws IOException {
        return sendAndRequireOk(SocketRequest.of(ActionType.FOLLOW_SELLER)
                .putPayload("sellerId", sellerId));
    }

    public SocketResponse unfollowSeller(String sellerId) throws IOException {
        return sendAndRequireOk(SocketRequest.of(ActionType.UNFOLLOW_SELLER)
                .putPayload("sellerId", sellerId));
    }

    public NotificationFeed getNotifications() throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.GET_NOTIFICATIONS));
        Map<String, Object> d = resp.getData();
        return new NotificationFeed(
                integer(d.get("unreadCount")),
                parseNotifications(d.get("notifications"))
        );
    }

    public void markAllNotificationsRead() throws IOException {
        sendAndRequireOk(SocketRequest.of(ActionType.MARK_NOTIFICATIONS_READ));
    }

    public WalletSnapshot getWallet() throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.GET_WALLET));
        return toWalletSnapshot(resp);
    }

    public WalletSnapshot deposit(double amount, String note) throws IOException {
        SocketRequest req = SocketRequest.of(ActionType.DEPOSIT)
                .putPayload("amount", amount)
                .putPayload("note", note != null ? note : "");
        return toWalletSnapshot(sendAndRequireOk(req));
    }

    public WalletSnapshot withdraw(double amount, String note) throws IOException {
        SocketRequest req = SocketRequest.of(ActionType.WITHDRAW)
                .putPayload("amount", amount)
                .putPayload("note", note != null ? note : "");
        return toWalletSnapshot(sendAndRequireOk(req));
    }

    // === BỘ SƯU TẬP VẬT PHẨM ĐÃ THẮNG ===

    @SuppressWarnings("unchecked")
    public CollectionSnapshot getCollection() throws IOException {
        SocketResponse resp;
        try {
            resp = sendAndRequireOk(
                    SocketRequest.of(ActionType.GET_COLLECTION),
                    AuctionSocketClient.EXTENDED_REQUEST_TIMEOUT_MS);
        } catch (IOException error) {
            String message = error.getMessage();
            if (message != null && message.contains("GET_COLLECTION")
                    && (message.contains("không được hỗ trợ") || message.contains("chưa được hỗ trợ"))) {
                throw new IOException("Máy chủ đang chạy bản cũ chưa hỗ trợ tính năng Bộ sưu tập. "
                        + "Hãy push code mới và Redeploy Server trên Railway để sử dụng tính năng này.", error);
            }
            throw error;
        }
        List<CollectionItem> list = new ArrayList<>();
        Object raw = resp.getData().get("items");
        if (raw instanceof List<?> items) {
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    list.add(new CollectionItem(
                            str(m.get("id"), ""),
                            str(m.get("auctionId"), ""),
                            str(m.get("itemId"), ""),
                            str(m.get("sellerId"), ""),
                            str(m.get("sellerUsername"), ""),
                            str(m.get("title"), ""),
                            str(m.get("description"), ""),
                            str(m.get("category"), "ELECTRONICS"),
                            dbl(m.get("winningPrice")),
                            str(m.get("wonAt"), "")
                    ));
                }
            }
        }
        int total = integer(resp.getData().get("total"));
        if (total <= 0) {
            total = list.size();
        }
        double totalValue = dbl(resp.getData().get("totalValue"));
        return new CollectionSnapshot(total, totalValue, list);
    }

    // === QUẢN TRỊ ADMIN ===

    @SuppressWarnings("unchecked")
    public List<PendingAuctionItem> getPendingAuctions() throws IOException {
        SocketResponse resp = sendAndRequireOk(
                SocketRequest.of(ActionType.ADMIN_GET_PENDING_AUCTIONS),
                AuctionSocketClient.EXTENDED_REQUEST_TIMEOUT_MS);
        List<PendingAuctionItem> list = new ArrayList<>();
        Object raw = resp.getData().get("pendingAuctions");
        if (raw instanceof List<?> items) {
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    list.add(new PendingAuctionItem(
                            str(m.get("pendingId"), ""),
                            str(m.get("sellerId"), ""),
                            str(m.get("sellerUsername"), ""),
                            str(m.get("title"), ""),
                            str(m.get("description"), ""),
                            str(m.get("category"), "ELECTRONICS"),
                            dbl(m.get("startingPrice")),
                            dbl(m.get("minIncrement")),
                            integer(m.get("durationMinutes")),
                            str(m.get("status"), "PENDING"),
                            str(m.get("createdAt"), "")
                    ));
                }
            }
        }
        return list;
    }

    public String approvePendingAuction(String pendingId) throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.ADMIN_APPROVE_AUCTION)
                .putPayload("pendingId", pendingId));
        return resp.getMessage();
    }

    public String rejectPendingAuction(String pendingId, String reason) throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.ADMIN_REJECT_AUCTION)
                .putPayload("pendingId", pendingId)
                .putPayload("reason", reason != null ? reason : ""));
        return resp.getMessage();
    }

    @SuppressWarnings("unchecked")
    public List<AdminUserItem> getAdminUsers() throws IOException {
        SocketResponse resp = sendAndRequireOk(
                SocketRequest.of(ActionType.ADMIN_GET_USERS),
                AuctionSocketClient.EXTENDED_REQUEST_TIMEOUT_MS);
        List<AdminUserItem> list = new ArrayList<>();
        Object raw = resp.getData().get("users");
        if (raw instanceof List<?> items) {
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    list.add(new AdminUserItem(
                            str(m.get("userId"), ""),
                            str(m.get("username"), ""),
                            str(m.get("displayName"), str(m.get("username"), "")),
                            str(m.get("email"), ""),
                            str(m.get("role"), "BIDDER"),
                            dbl(m.get("balance")),
                            bool(m.get("locked"), false),
                            integer(m.get("activeWarnings")),
                            str(m.get("warningExpiresAt"), ""),
                            str(m.get("latestWarningReason"), "")
                    ));
                }
            }
        }
        return list;
    }

    public AdminWarnResult warnUser(String userId, String reason) throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.ADMIN_WARN_USER)
                .putPayload("userId", userId)
                .putPayload("reason", reason));
        return new AdminWarnResult(
                str(resp.getData().get("actionTaken"), "WARNED"),
                bool(resp.getData().get("deleted"), false),
                resp.getMessage()
        );
    }

    public String deleteUser(String userId, String reason) throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.ADMIN_DELETE_USER)
                .putPayload("userId", userId)
                .putPayload("reason", reason != null ? reason : ""));
        return resp.getMessage();
    }

    public String clearUserWarnings(String userId) throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.ADMIN_CLEAR_WARNINGS)
                .putPayload("userId", userId));
        return resp.getMessage();
    }

    @SuppressWarnings("unchecked")
    public List<AdminAuctionItem> getAllAuctionsForAdmin() throws IOException {
        SocketResponse resp = sendAndRequireOk(
                SocketRequest.of(ActionType.GET_AUCTIONS),
                AuctionSocketClient.EXTENDED_REQUEST_TIMEOUT_MS);
        List<AdminAuctionItem> list = new ArrayList<>();
        Object raw = resp.getData().get("auctions");
        if (raw instanceof List<?> items) {
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    String title = str(m.get("auctionId"), "");
                    if (m.get("item") instanceof Map<?, ?> itemMap && itemMap.get("title") != null) {
                        title = String.valueOf(itemMap.get("title"));
                    }
                    list.add(new AdminAuctionItem(
                            str(m.get("auctionId"), ""),
                            title,
                            str(m.get("sellerId"), ""),
                            str(m.get("sellerUsername"), str(m.get("sellerId"), "")),
                            dbl(m.get("currentHighestBid")),
                            str(m.get("status"), "OPEN"),
                            str(m.get("endTime"), "")
                    ));
                }
            }
        }
        return list;
    }

    public String deleteAuction(String auctionId, String reason) throws IOException {
        SocketResponse resp = sendAndRequireOk(SocketRequest.of(ActionType.ADMIN_DELETE_AUCTION)
                .putPayload("auctionId", auctionId)
                .putPayload("reason", reason != null ? reason : ""));
        return resp.getMessage();
    }

    public String deleteOwnAuction(String auctionId) throws IOException {
        try {
            return sendAndRequireOk(SocketRequest.of(ActionType.DELETE_AUCTION)
                    .putPayload("auctionId", auctionId)).getMessage();
        } catch (IOException error) {
            String message = error.getMessage();
            if (message != null && message.contains("DELETE_AUCTION")
                    && (message.contains("không được hỗ trợ") || message.contains("chưa được hỗ trợ"))) {
                throw new IOException("Máy chủ đang chạy bản cũ, chưa có tính năng xóa phiên của người bán. "
                        + "Cần triển khai mã server mới lên Railway rồi kết nối lại; "
                        + "chạy lại UI sẽ không cập nhật máy chủ.", error);
            }
            throw error;
        }
    }

    private WalletSnapshot toWalletSnapshot(SocketResponse resp) {
        Map<String, Object> d = resp.getData();
        return new WalletSnapshot(
                dbl(d.get("balance")),
                dbl(d.get("availableBalance")),
                dbl(d.get("heldBalance")),
                parseWalletTransactions(d.get("transactions")),
                resp.getMessage()
        );
    }

    private SocketResponse sendAndRequireOk(SocketRequest request) throws IOException {
        if (client == null || !client.isConnected()) {
            throw new IOException("Kết nối máy chủ không khả dụng. Vui lòng đăng nhập lại.");
        }
        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    private SocketResponse sendAndRequireOk(SocketRequest request, long timeoutMillis) throws IOException {
        if (client == null || !client.isConnected()) {
            throw new IOException("Kết nối máy chủ không khả dụng. Vui lòng đăng nhập lại.");
        }
        SocketResponse response = client.sendRequest(request, timeoutMillis);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    @SuppressWarnings("unchecked")
    private static List<FollowerItem> parseFollowers(Object raw) {
        List<FollowerItem> list = new ArrayList<>();
        if (raw instanceof List<?> items) {
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    list.add(new FollowerItem(
                            str(m.get("userId"), ""),
                            str(m.get("username"), ""),
                            str(m.get("displayName"), str(m.get("username"), "")),
                            str(m.get("followedAt"), "")
                    ));
                }
            }
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    private static List<ListedAuctionItem> parseListedAuctions(Object raw) {
        List<ListedAuctionItem> list = new ArrayList<>();
        if (raw instanceof List<?> items) {
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    list.add(new ListedAuctionItem(
                            str(m.get("auctionId"), ""),
                            str(m.get("title"), ""),
                            dbl(m.get("startingPrice")),
                            dbl(m.get("currentPrice")),
                            str(m.get("status"), "OPEN"),
                            str(m.get("endTime"), "")
                    ));
                }
            }
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    private static List<NotificationItem> parseNotifications(Object raw) {
        List<NotificationItem> list = new ArrayList<>();
        if (raw instanceof List<?> items) {
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    list.add(new NotificationItem(
                            str(m.get("id"), ""),
                            str(m.get("sellerId"), ""),
                            str(m.get("auctionId"), ""),
                            str(m.get("title"), ""),
                            str(m.get("message"), ""),
                            bool(m.get("read"), false),
                            str(m.get("createdAt"), "")
                    ));
                }
            }
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    private static List<WalletTransactionItem> parseWalletTransactions(Object raw) {
        List<WalletTransactionItem> list = new ArrayList<>();
        if (raw instanceof List<?> items) {
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> map) {
                    Map<String, Object> m = (Map<String, Object>) map;
                    list.add(new WalletTransactionItem(
                            str(m.get("transactionId"), ""),
                            str(m.get("type"), "DEPOSIT"),
                            dbl(m.get("amount")),
                            dbl(m.get("balanceAfter")),
                            str(m.get("note"), ""),
                            str(m.get("createdAt"), "")
                    ));
                }
            }
        }
        return list;
    }

    private static String str(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private static double dbl(Object value) {
        return dbl(value, 0.0);
    }

    private static double dbl(Object value, double fallback) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        if (value != null) {
            try {
                return Double.parseDouble(String.valueOf(value));
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static int integer(Object value) {
        return (int) Math.round(dbl(value, 0.0));
    }

    private static boolean bool(Object value, boolean fallback) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value != null) {
            return Boolean.parseBoolean(String.valueOf(value));
        }
        return fallback;
    }
}
