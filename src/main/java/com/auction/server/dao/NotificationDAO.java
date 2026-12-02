package com.auction.server.dao;

import com.auction.server.database.DBConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * NotificationDAO: Lưu trữ bền vững thông báo cho người theo dõi khi Seller đăng bán đơn hàng mới.
 */
public class NotificationDAO {

    public record NotificationRecord(
            String id,
            String userId,
            String sellerId,
            String auctionId,
            String title,
            String message,
            boolean read,
            String createdAt) {
    }

    private final DBConnection dbConnection;

    public NotificationDAO() {
        this(DBConnection.getInstance());
    }

    public NotificationDAO(DBConnection dbConnection) {
        this.dbConnection = dbConnection;
    }

    public NotificationRecord create(String userId, String sellerId, String auctionId,
                                     String title, String message) {
        String id = "NTF-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        String createdAt = LocalDateTime.now().toString();
        String sql = "INSERT INTO notifications (id, user_id, seller_id, auction_id, title, message, is_read, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, 0, ?)";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, id);
                    stmt.setString(2, userId);
                    stmt.setString(3, sellerId);
                    stmt.setString(4, auctionId);
                    stmt.setString(5, title);
                    stmt.setString(6, message);
                    stmt.setString(7, createdAt);
                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi lưu thông báo: " + e.getMessage(), e);
            }
        }
        return new NotificationRecord(id, userId, sellerId, auctionId, title, message, false, createdAt);
    }

    public List<NotificationRecord> findByUserId(String userId) {
        List<NotificationRecord> list = new ArrayList<>();
        if (userId == null || userId.isBlank()) {
            return list;
        }
        String sql = "SELECT id, user_id, seller_id, auction_id, title, message, is_read, created_at "
                + "FROM notifications WHERE user_id = ? ORDER BY created_at DESC LIMIT 100";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, userId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        while (rs.next()) {
                            list.add(new NotificationRecord(
                                    rs.getString("id"),
                                    rs.getString("user_id"),
                                    rs.getString("seller_id"),
                                    rs.getString("auction_id"),
                                    rs.getString("title"),
                                    rs.getString("message"),
                                    rs.getInt("is_read") == 1,
                                    rs.getString("created_at")));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đọc thông báo: " + e.getMessage(), e);
            }
        }
        return list;
    }

    public int countUnread(String userId) {
        if (userId == null || userId.isBlank()) {
            return 0;
        }
        String sql = "SELECT COUNT(*) FROM notifications WHERE user_id = ? AND is_read = 0";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, userId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        return rs.next() ? rs.getInt(1) : 0;
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đếm thông báo chưa đọc: " + e.getMessage(), e);
            }
        }
    }

    public void markAllRead(String userId) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        String sql = "UPDATE notifications SET is_read = 1 WHERE user_id = ? AND is_read = 0";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, userId.trim());
                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đánh dấu đã đọc thông báo: " + e.getMessage(), e);
            }
        }
    }
}
