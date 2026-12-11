package com.auction.server.dao;

import com.auction.server.database.DBConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * CollectionDAO: Quản lý bảng {@code user_collections} — lưu trữ bền vững toàn bộ vật phẩm
 * mà người đấu giá (Bidder) đã chiến thắng, tương thích SQLite / PostgreSQL (Neon) / MySQL.
 */
public class CollectionDAO {

    public record CollectionItemRecord(
            String id,
            String ownerId,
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

    private final DBConnection dbConnection;

    public CollectionDAO() {
        this(DBConnection.getInstance());
    }

    public CollectionDAO(DBConnection dbConnection) {
        this.dbConnection = dbConnection;
    }

    /**
     * Lưu vật phẩm vừa thắng cuộc vào bộ sưu tập của Bidder (chống trùng lặp theo {@code auction_id}).
     */
    public Optional<CollectionItemRecord> addWonItem(String ownerId,
                                                     String auctionId,
                                                     String itemId,
                                                     String sellerId,
                                                     String sellerUsername,
                                                     String title,
                                                     String description,
                                                     String category,
                                                     double winningPrice,
                                                     LocalDateTime wonAt) {
        if (ownerId == null || ownerId.isBlank() || auctionId == null || auctionId.isBlank()) {
            return Optional.empty();
        }
        String id = "COL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String safeOwnerId = ownerId.trim();
        String safeAuctionId = auctionId.trim();
        String safeItemId = (itemId != null && !itemId.isBlank()) ? itemId.trim() : safeAuctionId;
        String safeSellerId = sellerId != null ? sellerId.trim() : "";
        String safeSellerUsername = sellerUsername != null ? sellerUsername.trim() : "";
        String safeTitle = (title != null && !title.isBlank()) ? title.trim() : safeAuctionId;
        String safeDescription = description != null ? description.trim() : "";
        String safeCategory = (category != null && !category.isBlank()) ? category.trim().toUpperCase() : "ELECTRONICS";
        double safePrice = (Double.isFinite(winningPrice) && winningPrice >= 0.0) ? winningPrice : 0.0;
        String safeWonAt = (wonAt != null ? wonAt : LocalDateTime.now()).toString();

        String sql = buildInsertSql(dbConnection.getDialect());
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, id);
                    stmt.setString(2, safeOwnerId);
                    stmt.setString(3, safeAuctionId);
                    stmt.setString(4, safeItemId);
                    stmt.setString(5, safeSellerId);
                    stmt.setString(6, safeSellerUsername);
                    stmt.setString(7, safeTitle);
                    stmt.setString(8, safeDescription);
                    stmt.setString(9, safeCategory);
                    stmt.setDouble(10, safePrice);
                    stmt.setString(11, safeWonAt);
                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi lưu vật phẩm thắng đấu giá vào bộ sưu tập: " + e.getMessage(), e);
            }
        }
        return Optional.of(new CollectionItemRecord(
                id, safeOwnerId, safeAuctionId, safeItemId, safeSellerId, safeSellerUsername,
                safeTitle, safeDescription, safeCategory, safePrice, safeWonAt));
    }

    /**
     * Đồng bộ ngược (idempotent) các phiên đã thanh toán ({@code PAID}) trong quá khứ mà người dùng đã thắng
     * nhưng chưa được ghi vào {@code user_collections}.
     */
    public int backfillFromPaidAuctionsForOwner(String ownerId) {
        if (ownerId == null || ownerId.isBlank()) {
            return 0;
        }
        String querySql = "SELECT a.id AS auction_id, a.item_id, a.seller_id, a.current_price, a.end_time, "
                + "i.title, i.description, i.category, u.username AS seller_username "
                + "FROM auctions a "
                + "JOIN items i ON i.id = a.item_id "
                + "LEFT JOIN users u ON u.id = a.seller_id "
                + "WHERE a.current_winner_id = ? AND a.status = 'PAID' "
                + "AND NOT EXISTS (SELECT 1 FROM user_collections c WHERE c.auction_id = a.id)";
        String insertSql = buildInsertSql(dbConnection.getDialect());
        int inserted = 0;

        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                List<CollectionItemRecord> missing = new ArrayList<>();
                try (PreparedStatement query = conn.prepareStatement(querySql)) {
                    query.setString(1, ownerId.trim());
                    try (ResultSet rs = query.executeQuery()) {
                        while (rs.next()) {
                            String auctionId = rs.getString("auction_id");
                            String itemId = rs.getString("item_id");
                            String sellerId = rs.getString("seller_id");
                            String sellerUsername = rs.getString("seller_username");
                            String title = rs.getString("title");
                            String description = rs.getString("description");
                            String category = rs.getString("category");
                            double price = rs.getDouble("current_price");
                            String wonAt = rs.getString("end_time");
                            missing.add(new CollectionItemRecord(
                                    "COL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                                    ownerId.trim(),
                                    auctionId,
                                    itemId != null ? itemId : auctionId,
                                    sellerId != null ? sellerId : "",
                                    sellerUsername != null ? sellerUsername : "",
                                    title != null ? title : auctionId,
                                    description != null ? description : "",
                                    category != null ? category : "ELECTRONICS",
                                    Math.max(0.0, price),
                                    (wonAt != null && !wonAt.isBlank()) ? wonAt : LocalDateTime.now().toString()));
                        }
                    }
                }
                if (!missing.isEmpty()) {
                    try (PreparedStatement ins = conn.prepareStatement(insertSql)) {
                        for (CollectionItemRecord rec : missing) {
                            ins.setString(1, rec.id());
                            ins.setString(2, rec.ownerId());
                            ins.setString(3, rec.auctionId());
                            ins.setString(4, rec.itemId());
                            ins.setString(5, rec.sellerId());
                            ins.setString(6, rec.sellerUsername());
                            ins.setString(7, rec.title());
                            ins.setString(8, rec.description());
                            ins.setString(9, rec.category());
                            ins.setDouble(10, rec.winningPrice());
                            ins.setString(11, rec.wonAt());
                            inserted += ins.executeUpdate();
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đồng bộ bộ sưu tập từ lịch sử phiên đấu giá: " + e.getMessage(), e);
            }
        }
        return inserted;
    }

    /**
     * Lấy toàn bộ vật phẩm trong bộ sưu tập của một người dùng (mới thắng nhất trước).
     */
    public List<CollectionItemRecord> findByOwnerId(String ownerId) {
        List<CollectionItemRecord> list = new ArrayList<>();
        if (ownerId == null || ownerId.isBlank()) {
            return list;
        }
        String sql = "SELECT id, owner_id, auction_id, item_id, seller_id, seller_username, "
                + "title, description, category, winning_price, won_at "
                + "FROM user_collections WHERE owner_id = ? ORDER BY won_at DESC";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, ownerId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        while (rs.next()) {
                            list.add(new CollectionItemRecord(
                                    rs.getString("id"),
                                    rs.getString("owner_id"),
                                    rs.getString("auction_id"),
                                    rs.getString("item_id"),
                                    nullToEmpty(rs.getString("seller_id")),
                                    nullToEmpty(rs.getString("seller_username")),
                                    nullToEmpty(rs.getString("title")),
                                    nullToEmpty(rs.getString("description")),
                                    nullToEmpty(rs.getString("category")),
                                    Math.max(0.0, rs.getDouble("winning_price")),
                                    nullToEmpty(rs.getString("won_at"))
                            ));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đọc bộ sưu tập vật phẩm: " + e.getMessage(), e);
            }
        }
        return list;
    }

    public int countByOwnerId(String ownerId) {
        if (ownerId == null || ownerId.isBlank()) {
            return 0;
        }
        String sql = "SELECT COUNT(*) FROM user_collections WHERE owner_id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, ownerId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (rs.next()) {
                            return Math.max(0, rs.getInt(1));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đếm số vật phẩm trong bộ sưu tập: " + e.getMessage(), e);
            }
        }
        return 0;
    }

    private static String buildInsertSql(DBConnection.Dialect dialect) {
        if (dialect == DBConnection.Dialect.MYSQL) {
            return "INSERT IGNORE INTO user_collections "
                    + "(id, owner_id, auction_id, item_id, seller_id, seller_username, title, description, category, winning_price, won_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        }
        if (dialect == DBConnection.Dialect.SQLITE) {
            return "INSERT OR IGNORE INTO user_collections "
                    + "(id, owner_id, auction_id, item_id, seller_id, seller_username, title, description, category, winning_price, won_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        }
        return "INSERT INTO user_collections "
                + "(id, owner_id, auction_id, item_id, seller_id, seller_username, title, description, category, winning_price, won_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(auction_id) DO NOTHING";
    }

    private static String nullToEmpty(String value) {
        return value != null ? value : "";
    }
}
