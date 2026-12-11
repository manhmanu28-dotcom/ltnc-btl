package com.auction.server.dao;

import com.auction.server.database.DBConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * WarningDAO: Quản lý cảnh báo vi phạm của Admin dành cho Seller và Bidder.
 * Mỗi cảnh báo có hiệu lực đúng 7 ngày (1 tuần). Nếu người dùng tiếp tục vi phạm
 * trong thời gian cảnh báo còn hiệu lực (lần 2), tài khoản sẽ bị xóa vĩnh viễn.
 */
public class WarningDAO {

    public static final int WARNING_DURATION_DAYS = 7;

    public record WarningRecord(
            String id,
            String userId,
            String adminId,
            String reason,
            String createdAt,
            String expiresAt
    ) {
        public boolean isActiveAt(LocalDateTime now) {
            try {
                return LocalDateTime.parse(expiresAt).isAfter(now);
            } catch (DateTimeParseException ignored) {
                return false;
            }
        }
    }

    private final DBConnection dbConnection;

    public WarningDAO() {
        this(DBConnection.getInstance());
    }

    public WarningDAO(DBConnection dbConnection) {
        this.dbConnection = dbConnection;
    }

    public WarningRecord createWarning(String userId, String adminId, String reason, LocalDateTime now) {
        LocalDateTime issuedAt = now != null ? now : LocalDateTime.now();
        LocalDateTime expiresAt = issuedAt.plusDays(WARNING_DURATION_DAYS);
        String id = "WRN-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String sql = "INSERT INTO user_warnings (id, user_id, admin_id, reason, created_at, expires_at) "
                + "VALUES (?, ?, ?, ?, ?, ?)";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, id);
                    stmt.setString(2, userId.trim());
                    stmt.setString(3, adminId.trim());
                    stmt.setString(4, reason != null ? reason.trim() : "");
                    stmt.setString(5, issuedAt.toString());
                    stmt.setString(6, expiresAt.toString());
                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi lưu cảnh báo vi phạm: " + e.getMessage(), e);
            }
        }
        return new WarningRecord(id, userId.trim(), adminId.trim(),
                reason != null ? reason.trim() : "", issuedAt.toString(), expiresAt.toString());
    }

    public List<WarningRecord> findActiveWarnings(String userId, LocalDateTime now) {
        List<WarningRecord> active = new ArrayList<>();
        if (userId == null || userId.isBlank()) {
            return active;
        }
        LocalDateTime ref = now != null ? now : LocalDateTime.now();
        String sql = "SELECT id, user_id, admin_id, reason, created_at, expires_at "
                + "FROM user_warnings WHERE user_id = ? ORDER BY created_at DESC";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, userId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        while (rs.next()) {
                            WarningRecord rec = new WarningRecord(
                                    rs.getString("id"),
                                    rs.getString("user_id"),
                                    rs.getString("admin_id"),
                                    rs.getString("reason"),
                                    rs.getString("created_at"),
                                    rs.getString("expires_at")
                            );
                            if (rec.isActiveAt(ref)) {
                                active.add(rec);
                            }
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi truy vấn cảnh báo người dùng: " + e.getMessage(), e);
            }
        }
        return active;
    }

    /**
     * Nạp toàn bộ cảnh báo đang còn hiệu lực của mọi người dùng trong 1 câu truy vấn duy nhất
     * và gom theo {@code userId} (giữ thứ tự mới nhất trước, phục vụ màn hình Admin không bị N+1 query).
     */
    public Map<String, List<WarningRecord>> findAllActiveWarningsGrouped(LocalDateTime now) {
        Map<String, List<WarningRecord>> grouped = new LinkedHashMap<>();
        LocalDateTime ref = now != null ? now : LocalDateTime.now();
        String sql = "SELECT id, user_id, admin_id, reason, created_at, expires_at "
                + "FROM user_warnings ORDER BY created_at DESC";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql);
                     ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        WarningRecord rec = new WarningRecord(
                                rs.getString("id"),
                                rs.getString("user_id"),
                                rs.getString("admin_id"),
                                rs.getString("reason"),
                                rs.getString("created_at"),
                                rs.getString("expires_at")
                        );
                        if (rec.isActiveAt(ref) && rec.userId() != null) {
                            grouped.computeIfAbsent(rec.userId(), k -> new ArrayList<>()).add(rec);
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi truy vấn danh sách cảnh báo đang hiệu lực: " + e.getMessage(), e);
            }
        }
        return grouped;
    }

    public int countActiveWarnings(String userId) {
        return findActiveWarnings(userId, LocalDateTime.now()).size();
    }

    /**
     * Xóa toàn bộ cảnh báo vi phạm của một người dùng (quyền Quản trị viên gỡ cảnh báo).
     */
    public int clearWarningsForUser(String userId) {
        if (userId == null || userId.isBlank()) {
            return 0;
        }
        String sql = "DELETE FROM user_warnings WHERE user_id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, userId.trim());
                    return stmt.executeUpdate();
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi xóa cảnh báo người dùng: " + e.getMessage(), e);
            }
        }
    }
}
