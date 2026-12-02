package com.auction.server.dao;

import com.auction.server.database.DBConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * FollowDAO: Quản lý quan hệ theo dõi giữa người dùng (follower) và Seller (seller_followers).
 * Tương thích đồng thời SQLite, PostgreSQL và MySQL.
 */
public class FollowDAO {

    public record FollowerSummary(String userId, String username, String displayName) {
    }

    private final DBConnection dbConnection;

    public FollowDAO() {
        this(DBConnection.getInstance());
    }

    public FollowDAO(DBConnection dbConnection) {
        this.dbConnection = dbConnection;
    }

    public boolean follow(String followerId, String sellerId) {
        if (followerId == null || sellerId == null
                || followerId.isBlank() || sellerId.isBlank()
                || followerId.trim().equals(sellerId.trim())) {
            return false;
        }
        String sql = buildInsertIgnoreSql(dbConnection.getDialect());
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, followerId.trim());
                    stmt.setString(2, sellerId.trim());
                    stmt.executeUpdate();
                    return true;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi theo dõi người bán: " + e.getMessage(), e);
            }
        }
    }

    private static String buildInsertIgnoreSql(DBConnection.Dialect dialect) {
        if (dialect == DBConnection.Dialect.MYSQL) {
            return "INSERT IGNORE INTO seller_followers (follower_id, seller_id) VALUES (?, ?)";
        }
        if (dialect == DBConnection.Dialect.POSTGRESQL) {
            return "INSERT INTO seller_followers (follower_id, seller_id) VALUES (?, ?) ON CONFLICT DO NOTHING";
        }
        return "INSERT OR IGNORE INTO seller_followers (follower_id, seller_id) VALUES (?, ?)";
    }

    public boolean unfollow(String followerId, String sellerId) {
        if (followerId == null || sellerId == null) {
            return false;
        }
        String sql = "DELETE FROM seller_followers WHERE follower_id = ? AND seller_id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, followerId.trim());
                    stmt.setString(2, sellerId.trim());
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi bỏ theo dõi người bán: " + e.getMessage(), e);
            }
        }
    }

    public boolean isFollowing(String followerId, String sellerId) {
        if (followerId == null || sellerId == null || followerId.isBlank() || sellerId.isBlank()) {
            return false;
        }
        String sql = "SELECT 1 FROM seller_followers WHERE follower_id = ? AND seller_id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, followerId.trim());
                    stmt.setString(2, sellerId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        return rs.next();
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi kiểm tra theo dõi: " + e.getMessage(), e);
            }
        }
    }

    public int countFollowers(String sellerId) {
        if (sellerId == null || sellerId.isBlank()) {
            return 0;
        }
        String sql = "SELECT COUNT(*) FROM seller_followers WHERE seller_id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, sellerId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        return rs.next() ? rs.getInt(1) : 0;
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đếm người theo dõi: " + e.getMessage(), e);
            }
        }
    }

    public List<String> findFollowerIds(String sellerId) {
        List<String> ids = new ArrayList<>();
        if (sellerId == null || sellerId.isBlank()) {
            return ids;
        }
        String sql = "SELECT follower_id FROM seller_followers WHERE seller_id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, sellerId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        while (rs.next()) {
                            ids.add(rs.getString("follower_id"));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi lấy danh sách ID người theo dõi: " + e.getMessage(), e);
            }
        }
        return ids;
    }

    public List<FollowerSummary> findFollowers(String sellerId) {
        List<FollowerSummary> followers = new ArrayList<>();
        if (sellerId == null || sellerId.isBlank()) {
            return followers;
        }
        String sql = "SELECT u.id, u.username, u.display_name "
                + "FROM seller_followers f "
                + "JOIN users u ON u.id = f.follower_id "
                + "WHERE f.seller_id = ? "
                + "ORDER BY f.created_at DESC";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, sellerId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        while (rs.next()) {
                            String id = rs.getString("id");
                            String username = rs.getString("username");
                            String displayName = rs.getString("display_name");
                            followers.add(new FollowerSummary(
                                    id,
                                    username,
                                    (displayName != null && !displayName.isBlank()) ? displayName : username));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi lấy danh sách người theo dõi: " + e.getMessage(), e);
            }
        }
        return followers;
    }
}
