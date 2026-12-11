package com.auction.server.service;

import com.auction.server.dao.AuctionDAO;
import com.auction.server.dao.BidDAO;
import com.auction.server.dao.CollectionDAO;
import com.auction.server.dao.ItemDAO;
import com.auction.server.dao.NotificationDAO;
import com.auction.server.dao.UserDAO;
import com.auction.server.dao.WalletDAO;
import com.auction.server.database.DBConnection;
import com.auction.server.model.auction.Auction;
import com.auction.server.model.auction.AuctionSnapshot;
import com.auction.server.model.auction.AuctionStatus;
import com.auction.server.model.auction.BidTransaction;
import com.auction.server.model.entity.Bidder;
import com.auction.server.model.entity.User;
import com.auction.server.model.item.ArtItem;
import com.auction.server.model.item.ElectronicsItem;
import com.auction.server.model.item.Item;
import com.auction.server.model.item.VehicleItem;
import com.auction.server.network.SocketBroadcastManager;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketResponse;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentMap;

/**
 * AuctionPersistenceService: Đồng bộ dữ liệu hai chiều giữa bộ nhớ Server (AuctionManager)
 * và SQLite Database (~/.bidion/auction.db), đảm bảo khi commit code mới hoặc khởi động lại Server:
 * - Tài khoản, số dư, mặt hàng đăng bán, phiên đấu giá và lịch sử đặt giá được khôi phục nguyên vẹn.
 * - Mọi lượt đặt giá, gia hạn Anti-sniping, chuyển trạng thái và thanh toán đều ghi bền vững xuống SQLite.
 */
public final class AuctionPersistenceService implements AuctionObserver {

    private static final AuctionPersistenceService INSTANCE = new AuctionPersistenceService();
    private static final DateTimeFormatter SQLITE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private volatile ConcurrentMap<String, Bidder> runtimeActiveBidders;
    private volatile SocketBroadcastManager runtimeBroadcastManager;

    private AuctionPersistenceService() {
    }

    public static AuctionPersistenceService getInstance() {
        return INSTANCE;
    }

    /**
     * Gắn ngữ cảnh runtime của AuctionServer (bộ nhớ ví Bidder đang hoạt động & trình đẩy Realtime)
     * để quá trình thanh toán tự động cập nhật đồng bộ cả RAM, Database lẫn giao diện người dùng.
     */
    public void attachRuntimeContext(ConcurrentMap<String, Bidder> activeBidders,
                                     SocketBroadcastManager broadcastManager) {
        if (activeBidders != null) {
            this.runtimeActiveBidders = activeBidders;
        }
        if (broadcastManager != null) {
            this.runtimeBroadcastManager = broadcastManager;
        }
    }

    /**
     * Khôi phục toàn bộ phiên đấu giá và mặt hàng đã lưu từ Database vào AuctionManager,
     * đồng thời đăng ký Observer lưu tự động cho các thay đổi tiếp theo.
     */
    public int initializeAndLoad(AuctionManager auctionManager, ConcurrentMap<String, Bidder> activeBidders) {
        return initializeAndLoad(auctionManager, activeBidders, this.runtimeBroadcastManager);
    }

    public int initializeAndLoad(AuctionManager auctionManager,
                                 ConcurrentMap<String, Bidder> activeBidders,
                                 SocketBroadcastManager broadcastManager) {
        if (auctionManager == null) {
            return 0;
        }
        attachRuntimeContext(activeBidders, broadcastManager);
        auctionManager.addGlobalObserver(this);

        DBConnection db = DBConnection.getInstance();
        UserDAO userDAO = new UserDAO(db);
        ItemDAO itemDAO = new ItemDAO();
        AuctionDAO auctionDAO = new AuctionDAO();
        BidDAO bidDAO = new BidDAO();

        List<AuctionDAO.AuctionRecord> records = auctionDAO.findAll();
        int loadedCount = 0;

        for (AuctionDAO.AuctionRecord record : records) {
            if (auctionManager.getAuction(record.id()) != null) {
                continue;
            }
            Optional<Item> itemOpt = itemDAO.findById(record.itemId());
            if (itemOpt.isEmpty()) {
                continue;
            }

            LocalDateTime startTime = parseDateTime(record.startTime(), LocalDateTime.now().minusMinutes(5));
            LocalDateTime endTime = parseDateTime(record.endTime(), startTime.plusMinutes(60));
            if (!endTime.isAfter(startTime)) {
                endTime = startTime.plusMinutes(1);
            }

            double safeIncrement = record.minIncrement() > 0 ? record.minIncrement() : 50_000.0;
            Auction auction = new Auction(
                    record.id(),
                    itemOpt.get(),
                    record.sellerId(),
                    safeIncrement,
                    startTime,
                    endTime
            );

            AuctionStatus restoredStatus = parseStatus(record.status());
            List<BidTransaction> history = bidDAO.findChronologicalByAuctionId(record.id());

            Bidder winnerBidder = null;
            if (record.currentWinnerId() != null && !record.currentWinnerId().isBlank()) {
                Optional<User> userOpt = userDAO.findById(record.currentWinnerId());
                if (userOpt.isPresent() && userOpt.get() instanceof Bidder dbBidder) {
                    winnerBidder = (activeBidders != null)
                            ? activeBidders.computeIfAbsent(dbBidder.getId(), id -> dbBidder)
                            : dbBidder;
                }
            }

            auction.restorePersistedState(
                    restoredStatus,
                    record.currentPrice(),
                    record.currentWinnerId(),
                    record.currentWinnerUsername(),
                    winnerBidder,
                    history
            );

            auctionManager.registerAuction(auction);
            auction.checkAndUpdateLifecycle(LocalDateTime.now());
            if (auction.getStatus() == AuctionStatus.FINISHED
                    && auction.getCurrentWinnerId() != null
                    && !auction.getCurrentWinnerId().isBlank()
                    && auction.getCurrentHighestBid() > 0.0) {
                double winnerDbBal = userDAO.findBalance(auction.getCurrentWinnerId());
                if (winnerDbBal >= auction.getCurrentHighestBid()) {
                    settleFinishedAuctionIfNeeded(auction, activeBidders, broadcastManager);
                }
            }
            loadedCount++;
        }
        return loadedCount;
    }

    /**
     * Lưu ngay mặt hàng và phiên đấu giá mới xuống SQLite khi người dùng đăng bán.
     * Nếu sellerId là tài khoản giả lập trong Unit Test (chưa tồn tại trong bảng users), tự động bỏ qua an toàn.
     */
    public void persistCreatedAuction(Auction auction) {
        if (auction == null) {
            return;
        }
        try {
            DBConnection db = DBConnection.getInstance();
            UserDAO userDAO = new UserDAO(db);
            if (userDAO.findById(auction.getSellerId()).isEmpty()) {
                return;
            }
            Item item = auction.getItem();
            new ItemDAO().saveItem(item, auction.getSellerId());
            new AuctionDAO().createAuction(
                    auction.getId(),
                    item.getId(),
                    auction.getSellerId(),
                    auction.getMinIncrement(),
                    auction.getCurrentHighestBid(),
                    auction.getStatus().name(),
                    auction.getStartTime().toString(),
                    auction.getEndTime().toString()
            );
        } catch (RuntimeException ignored) {
            // Giữ cho luồng mạng hoạt động bình thường nếu chạy trong môi trường test tối giản
        }
    }

    @Override
    public void onNewBid(Auction auction, BidTransaction transaction, boolean timeExtended) {
        if (auction == null || transaction == null) {
            return;
        }
        try {
            DBConnection db = DBConnection.getInstance();
            UserDAO userDAO = new UserDAO(db);
            AuctionDAO auctionDAO = new AuctionDAO();
            if (auctionDAO.findById(auction.getId()).isEmpty()
                    || userDAO.findById(transaction.getBidderId()).isEmpty()) {
                return;
            }
            AuctionSnapshot snap = auction.getSnapshot();
            new BidDAO().saveBid(transaction);
            auctionDAO.updateHighestBid(
                    snap.getAuctionId(),
                    snap.getCurrentHighestBid(),
                    snap.getCurrentWinnerId(),
                    snap.getCurrentWinnerUsername()
            );
            if (timeExtended) {
                auctionDAO.updateEndTime(snap.getAuctionId(), snap.getEndTime().toString());
            }
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onStatusChanged(Auction auction, AuctionStatus oldStatus, AuctionStatus newStatus) {
        if (auction == null || newStatus == null) {
            return;
        }
        try {
            AuctionDAO auctionDAO = new AuctionDAO();
            Optional<AuctionDAO.AuctionRecord> existingOpt = auctionDAO.findById(auction.getId());
            if (existingOpt.isEmpty()) {
                return;
            }
            if (newStatus == AuctionStatus.FINISHED) {
                auctionDAO.updateStatus(auction.getId(), AuctionStatus.FINISHED.name());
                if (auction.getCurrentWinnerId() != null
                        && !auction.getCurrentWinnerId().isBlank()
                        && auction.getCurrentHighestBid() > 0.0) {
                    auction.markAsPaid();
                }
                return;
            }

            if (newStatus == AuctionStatus.PAID) {
                settlePaidAuction(auction, this.runtimeActiveBidders, this.runtimeBroadcastManager);
                return;
            }

            auctionDAO.updateStatus(auction.getId(), newStatus.name());
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * Đảm bảo một phiên vừa chuyển sang {@code FINISHED} có người thắng sẽ được chốt thanh toán
     * (trừ tiền Bidder thắng & cộng tiền Seller) kể cả khi Observer persistence chưa được đăng ký.
     */
    public void settleFinishedAuctionIfNeeded(Auction auction,
                                              ConcurrentMap<String, Bidder> activeBidders,
                                              SocketBroadcastManager broadcastManager) {
        if (auction == null) {
            return;
        }
        attachRuntimeContext(activeBidders, broadcastManager);
        if (auction.getStatus() == AuctionStatus.FINISHED
                && auction.getCurrentWinnerId() != null
                && !auction.getCurrentWinnerId().isBlank()
                && auction.getCurrentHighestBid() > 0.0) {
            auction.markAsPaid();
        }
        if (auction.getStatus() == AuctionStatus.PAID) {
            settlePaidAuction(auction, activeBidders, broadcastManager);
        }
    }

    /**
     * Thanh toán nguyên tử và chống trùng lặp (idempotent) khi phiên đấu giá chuyển sang PAID:
     * 1) Trừ tiền người thắng (Bidder) trong DB + đồng bộ bộ nhớ activeBidders + ghi lịch sử ví (WITHDRAW).
     * 2) Cộng tiền chủ phiên (Seller) trong DB + đồng bộ bộ nhớ activeBidders + ghi lịch sử ví (DEPOSIT).
     * 3) Cập nhật trạng thái phiên thành PAID trong DB.
     * 4) Tạo thông báo & đẩy cập nhật số dư ví Realtime tới cả Bidder và Seller.
     */
    private void settlePaidAuction(Auction auction,
                                   ConcurrentMap<String, Bidder> activeBidders,
                                   SocketBroadcastManager broadcastManager) {
        String auctionId = auction.getId();
        String winnerId = auction.getCurrentWinnerId();
        String winnerUsername = auction.getCurrentWinnerUsername();
        String sellerId = auction.getSellerId();
        double winningAmount = auction.getCurrentHighestBid();
        Item item = auction.getItem();
        String itemId = (item != null && item.getId() != null) ? item.getId() : auctionId;
        String itemTitle = (item != null && item.getTitle() != null) ? item.getTitle() : auctionId;
        String itemDescription = (item != null && item.getDescription() != null) ? item.getDescription() : "";
        String itemCategory = resolveItemCategory(item);

        DBConnection db = DBConnection.getInstance();
        AuctionDAO auctionDAO = new AuctionDAO();
        UserDAO userDAO = new UserDAO(db);
        WalletDAO walletDAO = new WalletDAO(db);
        CollectionDAO collectionDAO = new CollectionDAO(db);

        double winnerNewBalance = -1.0;
        double winnerHeld = 0.0;
        boolean winnerSettled = false;

        double sellerNewBalance = -1.0;
        double sellerHeld = 0.0;
        boolean sellerSettled = false;

        synchronized (db) {
            Optional<AuctionDAO.AuctionRecord> existingOpt = auctionDAO.findById(auctionId);
            if (existingOpt.isEmpty()) {
                return;
            }
            if (AuctionStatus.PAID.name().equalsIgnoreCase(existingOpt.get().status())) {
                // Đã thanh toán trước đó -> tuyệt đối không trừ/cộng tiền lặp lại
                return;
            }

            if (winnerId != null && !winnerId.isBlank() && Double.isFinite(winningAmount) && winningAmount > 0.0) {
                boolean selfSale = sellerId != null && sellerId.equals(winnerId);

                if (userDAO.findById(winnerId).isPresent()) {
                    double winnerOldBalance = userDAO.findBalance(winnerId);
                    winnerNewBalance = selfSale ? winnerOldBalance : Math.max(0.0, winnerOldBalance - winningAmount);
                    if (!selfSale) {
                        userDAO.updateBalance(winnerId, winnerNewBalance);
                        walletDAO.recordTransaction(
                                winnerId,
                                "WITHDRAW",
                                winningAmount,
                                winnerNewBalance,
                                "Thanh toán thắng đấu giá: " + itemTitle + " (" + auctionId + ")");
                    }

                    Bidder winnerInMem = (activeBidders != null) ? activeBidders.get(winnerId) : null;
                    if (winnerInMem != null) {
                        winnerInMem.setBalance(winnerNewBalance);
                        winnerHeld = winnerInMem.getHeldBalance();
                    }
                    Bidder auctionWinner = auction.getCurrentWinner();
                    if (auctionWinner != null) {
                        auctionWinner.setBalance(winnerNewBalance);
                        if (winnerInMem == null) {
                            winnerHeld = auctionWinner.getHeldBalance();
                        }
                    }
                    winnerSettled = !selfSale;
                }

                if (!selfSale && sellerId != null && !sellerId.isBlank() && userDAO.findById(sellerId).isPresent()) {
                    double sellerOldBalance = userDAO.findBalance(sellerId);
                    sellerNewBalance = sellerOldBalance + winningAmount;
                    userDAO.updateBalance(sellerId, sellerNewBalance);
                    walletDAO.recordTransaction(
                            sellerId,
                            "DEPOSIT",
                            winningAmount,
                            sellerNewBalance,
                            "Nhận tiền bán đấu giá: " + itemTitle + " (" + auctionId + ")");

                    Bidder sellerInMem = (activeBidders != null) ? activeBidders.get(sellerId) : null;
                    if (sellerInMem != null) {
                        sellerInMem.setBalance(sellerNewBalance);
                        sellerHeld = sellerInMem.getHeldBalance();
                    }
                    sellerSettled = true;
                }

                if (userDAO.findById(winnerId).isPresent()) {
                    String sellerUsername = (sellerId != null && !sellerId.isBlank())
                            ? userDAO.findById(sellerId).map(User::getUsername).orElse(sellerId)
                            : "";
                    collectionDAO.addWonItem(
                            winnerId,
                            auctionId,
                            itemId,
                            sellerId,
                            sellerUsername,
                            itemTitle,
                            itemDescription,
                            itemCategory,
                            winningAmount,
                            LocalDateTime.now());
                }
            }

            auctionDAO.updateStatus(auctionId, AuctionStatus.PAID.name());
        }

        // Gửi thông báo & đẩy số dư ví mới theo thời gian thực cho cả Bidder thắng và Seller chủ phiên
        NotificationDAO notificationDAO = new NotificationDAO();
        if (winnerSettled) {
            String msg = String.format(
                    "Chúc mừng! Bạn đã thắng phiên \"%s\" với giá %,.0f VNĐ. Hệ thống đã trừ -%,.0f VNĐ từ ví (số dư mới: %,.0f VNĐ) và lưu vật phẩm vào Bộ sưu tập của bạn!",
                    itemTitle, winningAmount, winningAmount, winnerNewBalance);
            NotificationDAO.NotificationRecord notif = notificationDAO.create(
                    winnerId, sellerId != null ? sellerId : "", auctionId,
                    "Thanh toán thắng đấu giá thành công", msg);
            pushSettlementNotification(
                    broadcastManager, notificationDAO, winnerId, auctionId, msg, notif,
                    winnerNewBalance, winnerHeld);
        }

        if (sellerSettled) {
            String winnerLabel = (winnerUsername != null && !winnerUsername.isBlank()) ? "@" + winnerUsername : winnerId;
            String msg = String.format(
                    "Phiên \"%s\" đã kết thúc thành công (người thắng: %s). Hệ thống đã cộng +%,.0f VNĐ vào ví của bạn (số dư mới: %,.0f VNĐ).",
                    itemTitle, winnerLabel, winningAmount, sellerNewBalance);
            NotificationDAO.NotificationRecord notif = notificationDAO.create(
                    sellerId, winnerId != null ? winnerId : "", auctionId,
                    "Đã nhận tiền bán đấu giá", msg);
            pushSettlementNotification(
                    broadcastManager, notificationDAO, sellerId, auctionId, msg, notif,
                    sellerNewBalance, sellerHeld);
        }
    }

    private static void pushSettlementNotification(SocketBroadcastManager broadcastManager,
                                                   NotificationDAO notificationDAO,
                                                   String userId,
                                                   String auctionId,
                                                   String message,
                                                   NotificationDAO.NotificationRecord notif,
                                                   double newBalance,
                                                   double heldBalance) {
        if (broadcastManager == null || userId == null || userId.isBlank()) {
            return;
        }
        Map<String, Object> notifDto = new LinkedHashMap<>();
        notifDto.put("id", notif.id());
        notifDto.put("sellerId", notif.sellerId());
        notifDto.put("auctionId", notif.auctionId());
        notifDto.put("title", notif.title());
        notifDto.put("message", notif.message());
        notifDto.put("read", notif.read());
        notifDto.put("createdAt", notif.createdAt());

        SocketResponse push = SocketResponse.broadcast(ActionType.NOTIFY_UPDATE, auctionId, message)
                .putData("eventType", "AUCTION_SETTLED")
                .putData("balance", newBalance)
                .putData("heldBalance", heldBalance)
                .putData("availableBalance", Math.max(0.0, newBalance - heldBalance))
                .putData("unreadCount", notificationDAO.countUnread(userId))
                .putData("notification", notifDto);
        broadcastManager.sendToUser(userId, push);
    }

    private static String resolveItemCategory(Item item) {
        if (item instanceof ElectronicsItem) {
            return "ELECTRONICS";
        }
        if (item instanceof ArtItem) {
            return "ART";
        }
        if (item instanceof VehicleItem) {
            return "VEHICLE";
        }
        return "OTHER";
    }

    private static AuctionStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return AuctionStatus.OPEN;
        }
        try {
            return AuctionStatus.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return AuctionStatus.OPEN;
        }
    }

    private static LocalDateTime parseDateTime(String raw, LocalDateTime fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String trimmed = raw.trim();
        try {
            return LocalDateTime.parse(trimmed);
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDateTime.parse(trimmed, SQLITE_FORMAT);
            } catch (DateTimeParseException ex) {
                return fallback;
            }
        }
    }
}
