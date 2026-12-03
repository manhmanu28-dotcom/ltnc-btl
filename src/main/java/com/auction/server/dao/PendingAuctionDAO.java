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
 * PendingAuctionDAO: Hàng đợi lưu các sản phẩm Seller đăng bán đang chờ Admin phê duyệt
 * trước khi hiển thị lên trang đấu giá công khai.
 */
public class PendingAuctionDAO {

    public record PendingAuctionRecord(
            String id,
            String sellerId,
            String sellerUsername,
            String title,
            String description,
            String category,
            double startingPrice,
            double minIncrement,
            int durationMinutes,
            String status,
            String reviewNote,
            String createdAt,
            String reviewedAt
    ) {
    }

    private final DBConnection dbConnection;

    public PendingAuctionDAO() {
        this(DBConnection.getInstance());
    }

    public PendingAuctionDAO(DBConnection dbConnection) {
        this.dbConnection = dbConnection;
    }

    public PendingAuctionRecord enqueue(String sellerId,
                                        String sellerUsername,
                                        String title,
                                        String description,
                                        String category,
                                        double startingPrice,
                                        double minIncrement,
                                        int durationMinutes) {
        String id = "PND-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String now = LocalDateTime.now().toString();
        String sql = "INSERT INTO pending_auctions "
                + "(id, seller_id, seller_username, title, description, category, starting_price, min_increment, "
                + "duration_minutes, status, review_note, created_at, reviewed_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', '', ?, '')";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, id);
                    stmt.setString(2, sellerId);
                    stmt.setString(3, sellerUsername);
                    stmt.setString(4, title);
                    stmt.setString(5, description != null ? description : "");
                    stmt.setString(6, category != null ? category : "ELECTRONICS");
                    stmt.setDouble(7, startingPrice);
                    stmt.setDouble(8, minIncrement);
                    stmt.setInt(9, Math.max(1, durationMinutes));
                    stmt.setString(10, now);
                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi thêm sản phẩm vào hàng đợi duyệt: " + e.getMessage(), e);
            }
        }
        return new PendingAuctionRecord(
                id, sellerId, sellerUsername, title,
                description != null ? description : "",
                category != null ? category : "ELECTRONICS",
                startingPrice, minIncrement, Math.max(1, durationMinutes),
                "PENDING", "", now, "");
    }

    public Optional<PendingAuctionRecord> findById(String pendingId) {
        if (pendingId == null || pendingId.isBlank()) {
            return Optional.empty();
        }
        String sql = "SELECT id, seller_id, seller_username, title, description, category, "
                + "starting_price, min_increment, duration_minutes, status, review_note, created_at, reviewed_at "
                + "FROM pending_auctions WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, pendingId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (rs.next()) {
                            return Optional.of(mapRow(rs));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi tìm đơn chờ duyệt: " + e.getMessage(), e);
            }
        }
        return Optional.empty();
    }

    public List<PendingAuctionRecord> findPendingQueue() {
        List<PendingAuctionRecord> list = new ArrayList<>();
        String sql = "SELECT id, seller_id, seller_username, title, description, category, "
                + "starting_price, min_increment, duration_minutes, status, review_note, created_at, reviewed_at "
                + "FROM pending_auctions WHERE status = 'PENDING' ORDER BY created_at ASC";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql);
                     ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        list.add(mapRow(rs));
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đọc hàng đợi duyệt sản phẩm: " + e.getMessage(), e);
            }
        }
        return list;
    }

    public boolean markReviewed(String pendingId, String newStatus, String reviewNote) {
        String sql = "UPDATE pending_auctions SET status = ?, review_note = ?, reviewed_at = ? "
                + "WHERE id = ? AND status = 'PENDING'";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, newStatus);
                    stmt.setString(2, reviewNote != null ? reviewNote.trim() : "");
                    stmt.setString(3, LocalDateTime.now().toString());
                    stmt.setString(4, pendingId.trim());
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi cập nhật trạng thái đơn chờ duyệt: " + e.getMessage(), e);
            }
        }
    }

    private static PendingAuctionRecord mapRow(ResultSet rs) throws SQLException {
        return new PendingAuctionRecord(
                rs.getString("id"),
                rs.getString("seller_id"),
                rs.getString("seller_username"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("category"),
                rs.getDouble("starting_price"),
                rs.getDouble("min_increment"),
                rs.getInt("duration_minutes"),
                rs.getString("status"),
                rs.getString("review_note"),
                rs.getString("created_at"),
                rs.getString("reviewed_at")
        );
    }
}
