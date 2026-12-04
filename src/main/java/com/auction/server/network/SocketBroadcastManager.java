package com.auction.server.network;

import com.auction.server.model.auction.Auction;
import com.auction.server.model.auction.AuctionStatus;
import com.auction.server.model.auction.BidTransaction;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.JsonProtocolUtil;
import com.auction.server.network.protocol.SocketResponse;
import com.auction.server.service.AuctionObserver;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * SocketBroadcastManager: Quản lý Realtime Update qua Socket theo mẫu thiết kế Observer nâng cao
 * (Yêu cầu 3.2.4, 3.6 & Nhiệm vụ Thành viên 2).
 *
 * Đặc điểm kỹ thuật:
 * - Cài đặt giao diện AuctionObserver để lắng nghe sự kiện trực tiếp từ Auction / AuctionManager.
 * - Quản lý danh sách các Client đang mở xem từng phiên đấu giá cụ thể (Room/Topic Subscription)
 *   cũng như danh sách seluruh Client đang kết nối.
 * - Khi có bid mới hợp lệ, gia hạn Anti-sniping hoặc chuyển trạng thái phiên, Server lập tức đẩy (Push/Broadcast)
 *   gói tin JSON xuống các Client liên quan mà KHÔNG SỬ DỤNG POLLING LIÊN TỤC.
 * - Đảm bảo Thread-safe tuyệt đối khi nhiều luồng vừa thêm/xóa Client vừa duyệt danh sách gửi tin
 *   nhờ ConcurrentHashMap và CopyOnWriteArraySet.
 */
public class SocketBroadcastManager implements AuctionObserver {

    // Danh sách tất cả các Client đang kết nối tới Server
    private final Set<ClientHandler> connectedClients;

    // Bản đồ ánh xạ: auctionId -> Tập hợp các Client đang mở xem trực tiếp phiên đấu giá đó
    private final Map<String, Set<ClientHandler>> auctionWatchers;

    // Khóa đồng bộ khi chuyển phiên đăng nhập duy nhất trên mỗi tài khoản (chống race condition)
    private final Object sessionLock = new Object();

    public SocketBroadcastManager() {
        this.connectedClients = new CopyOnWriteArraySet<>();
        this.auctionWatchers = new ConcurrentHashMap<>();
    }

    // =========================================================================
    // 1. QUẢN LÝ ĐĂNG KÝ THEO DÕI PHIÊN (THREAD-SAFE SUBSCRIPTION MANAGEMENT)
    // =========================================================================

    /**
     * Đăng ký một kết nối Client mới khi vừa kết nối tới Server.
     */
    public void registerClient(ClientHandler client) {
        if (client != null) {
            this.connectedClients.add(client);
        }
    }

    /**
     * Hủy đăng ký kết nối Client khi ngắt kết nối và dọn dẹp khỏi mọi phòng đấu giá.
     */
    public void unregisterClient(ClientHandler client) {
        if (client == null) {
            return;
        }
        this.connectedClients.remove(client);
        for (Set<ClientHandler> watchers : this.auctionWatchers.values()) {
            watchers.remove(client);
        }
    }

    /**
     * Đăng ký cho một Client theo dõi trực tiếp (Watch) một phiên đấu giá cụ thể.
     */
    public void watchAuction(String auctionId, ClientHandler client) {
        if (auctionId == null || auctionId.trim().isEmpty() || client == null) {
            return;
        }
        this.connectedClients.add(client);
        this.auctionWatchers
                .computeIfAbsent(auctionId.trim(), k -> new CopyOnWriteArraySet<>())
                .add(client);
    }

    /**
     * Hủy theo dõi một phiên đấu giá cụ thể khi Client rời màn hình phòng đấu giá.
     */
    public void unwatchAuction(String auctionId, ClientHandler client) {
        if (auctionId == null || client == null) {
            return;
        }
        Set<ClientHandler> watchers = this.auctionWatchers.get(auctionId.trim());
        if (watchers != null) {
            watchers.remove(client);
        }
    }

    public int getWatcherCount(String auctionId) {
        if (auctionId == null) {
            return 0;
        }
        Set<ClientHandler> watchers = this.auctionWatchers.get(auctionId.trim());
        return (watchers != null) ? watchers.size() : 0;
    }

    public int getConnectedClientCount() {
        return this.connectedClients.size();
    }

    // =========================================================================
    // 2. OBSERVER CALLBACKS: PHÁT REALTIME UPDATE KHI CÓ BID MỚI / ĐỔI TRẠNG THÁI
    // =========================================================================

    @Override
    public void onNewBid(Auction auction, BidTransaction transaction, boolean timeExtended) {
        String message = timeExtended
                ? String.format("Có lượt đặt giá mới %,.0f VNĐ từ %s! Phiên đấu giá được gia hạn Anti-sniping đến %s.",
                transaction.getAmount(), transaction.getBidderUsername(), auction.getEndTime())
                : String.format("Có lượt đặt giá mới %,.0f VNĐ từ %s!",
                transaction.getAmount(), transaction.getBidderUsername());

        SocketResponse broadcastMsg = SocketResponse.broadcast(ActionType.BID_UPDATE, auction.getId(), message)
                .putData("eventType", "NEW_BID")
                .putData("timeExtended", timeExtended)
                .putData("newEndTime", auction.getEndTime().toString())
                .putData("currentHighestBid", auction.getCurrentHighestBid())
                .putData("minimumNextBid", auction.getMinimumNextBid())
                .putData("currentWinnerId", auction.getCurrentWinnerId())
                .putData("currentWinnerUsername", auction.getCurrentWinnerUsername())
                .putData("transaction", JsonProtocolUtil.toBidTransactionDto(transaction))
                .putData("auction", JsonProtocolUtil.toAuctionDto(auction, false));

        broadcastToAuction(auction.getId(), broadcastMsg);
    }

    @Override
    public void onStatusChanged(Auction auction, AuctionStatus oldStatus, AuctionStatus newStatus) {
        String message = String.format("Phiên đấu giá [%s] chuyển trạng thái từ %s sang %s.",
                auction.getId(), oldStatus, newStatus);

        SocketResponse broadcastMsg = SocketResponse.broadcast(ActionType.STATUS_UPDATE, auction.getId(), message)
                .putData("eventType", "STATUS_CHANGED")
                .putData("oldStatus", oldStatus != null ? oldStatus.name() : null)
                .putData("newStatus", newStatus.name())
                .putData("currentHighestBid", auction.getCurrentHighestBid())
                .putData("currentWinnerId", auction.getCurrentWinnerId())
                .putData("currentWinnerUsername", auction.getCurrentWinnerUsername())
                .putData("auction", JsonProtocolUtil.toAuctionDto(auction, false));

        broadcastToAuction(auction.getId(), broadcastMsg);
    }

    // =========================================================================
    // 3. CƠ CHẾ PHÁT GÓI TIN AN TOÀN ĐA LUỒNG (THREAD-SAFE DISPATCH)
    // =========================================================================

    /**
     * Gửi bản tin Realtime tới các Client đang xem phiên đấu giá chỉ định
     * (Nếu một Client đang ở màn hình danh sách chung nhưng chưa vào phòng cụ thể,
     * vẫn nhận được thông báo nếu chưa có watcher riêng hoặc gửi cho tất cả watcher của phiên).
     */
    public void broadcastToAuction(String auctionId, SocketResponse response) {
        if (response == null) {
            return;
        }
        String jsonLine = response.toJson();
        Set<ClientHandler> watchers = (auctionId != null) ? this.auctionWatchers.get(auctionId.trim()) : null;

        if (watchers != null && !watchers.isEmpty()) {
            for (ClientHandler client : watchers) {
                if (!client.sendJsonLine(jsonLine)) {
                    unregisterClient(client);
                }
            }
        } else {
            // Nếu chưa phân phòng cụ thể, phát cho tất cả các Client đang kết nối
            broadcastToAll(jsonLine);
        }
    }

    /**
     * Phát bản tin JSON tới toàn bộ Client đang kết nối trên hệ thống.
     */
    public void broadcastToAll(String jsonLine) {
        for (ClientHandler client : this.connectedClients) {
            if (!client.sendJsonLine(jsonLine)) {
                unregisterClient(client);
            }
        }
    }

    /**
     * Đẩy bản tin Realtime trực tiếp đến tất cả phiên kết nối đang đăng nhập của một người dùng cụ thể
     * (ví dụ: thông báo tức thời cho người theo dõi khi Seller đăng sản phẩm mới).
     */
    public void sendToUser(String userId, SocketResponse response) {
        if (userId == null || userId.isBlank() || response == null) {
            return;
        }
        String jsonLine = response.toJson();
        for (ClientHandler client : this.connectedClients) {
            if (userId.equals(client.getAuthenticatedUserId())) {
                if (!client.sendJsonLine(jsonLine)) {
                    unregisterClient(client);
                }
            }
        }
    }

    /**
     * Đẩy bản tin Realtime tới tất cả phiên đang đăng nhập thuộc một vai trò (ví dụ: ADMIN).
     */
    public void sendToRole(String role, SocketResponse response) {
        if (role == null || role.isBlank() || response == null) {
            return;
        }
        String jsonLine = response.toJson();
        for (ClientHandler client : this.connectedClients) {
            if (role.equalsIgnoreCase(client.getAuthenticatedRole())) {
                if (!client.sendJsonLine(jsonLine)) {
                    unregisterClient(client);
                }
            }
        }
    }

    /**
     * Khóa dùng để đồng bộ hóa đăng nhập 1 thiết bị / 1 phiên duy nhất cho mỗi tài khoản.
     */
    public Object getSessionLock() {
        return sessionLock;
    }

    /**
     * Hủy trạng thái đăng nhập trên mọi kết nối đang hoạt động của một người dùng (khi bị Admin xóa tài khoản).
     */
    public void forceLogoutUser(String userId) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        synchronized (sessionLock) {
            for (ClientHandler client : this.connectedClients) {
                if (userId.equals(client.getAuthenticatedUserId())) {
                    client.clearAuthenticationState();
                    removeClientFromAllWatchers(client);
                }
            }
        }
    }

    /**
     * Khi một thiết bị mới đăng nhập vào cùng một tài khoản, lập tức gửi thông báo SESSION_REPLACED
     * và ép đăng xuất (xóa trạng thái xác thực + rời mọi phòng theo dõi) tất cả các thiết bị cũ.
     *
     * @return Số phiên thiết bị cũ đã bị ép đăng xuất.
     */
    public int replaceExistingUserSessions(String userId, ClientHandler newSession, String reason) {
        if (userId == null || userId.isBlank()) {
            return 0;
        }
        String notice = (reason == null || reason.isBlank())
                ? "Tài khoản của bạn vừa được đăng nhập trên một thiết bị khác. Phiên làm việc trên thiết bị này đã bị đăng xuất tự động."
                : reason;
        SocketResponse kickResponse = SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, "", notice)
                .putData("eventType", "SESSION_REPLACED")
                .putData("reason", notice);
        String jsonLine = kickResponse.toJson();

        int replaced = 0;
        synchronized (sessionLock) {
            for (ClientHandler client : this.connectedClients) {
                if (client == newSession) {
                    continue;
                }
                if (userId.equals(client.getAuthenticatedUserId())) {
                    if (!client.sendJsonLine(jsonLine)) {
                        unregisterClient(client);
                    }
                    client.clearAuthenticationState();
                    removeClientFromAllWatchers(client);
                    replaced++;
                }
            }
        }
        return replaced;
    }

    private void removeClientFromAllWatchers(ClientHandler client) {
        for (Set<ClientHandler> watchers : this.auctionWatchers.values()) {
            watchers.remove(client);
        }
    }
}

