package com.auction.server.dao;

import com.auction.server.database.DBConnection;
import com.auction.server.model.entity.Admin;
import com.auction.server.model.entity.Bidder;
import com.auction.server.model.entity.Seller;
import com.auction.server.model.entity.User;
import com.auction.server.util.PasswordUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * UserDAO: Tầng truy xuất dữ liệu người dùng (Yêu cầu 3.4 & Thành viên 4).
 * Tương thích đồng thời SQLite, PostgreSQL (Neon/Supabase) và MySQL (TiDB Cloud/Aiven).
 */
public class UserDAO {

    /**
     * Bản ghi tóm tắt đầy đủ phục vụ màn hình Quản trị Admin trong 1 truy vấn SQL duy nhất
     * (tránh lỗi N+1 query khi đọc balance và trạng thái khóa từng người dùng).
     */
    public record AdminUserSummary(
            String userId,
            String username,
            String displayName,
            String email,
            String role,
            double balance,
            boolean locked
    ) {
    }

    private final DBConnection dbConnection;

    public UserDAO() {
        this(DBConnection.getInstance());
    }

    public UserDAO(DBConnection dbConnection) {
        this.dbConnection = dbConnection;
    }

    /**
     * Lưu thông tin người dùng mới hoặc cập nhật người dùng hiện có vào Database.
     */
    public boolean save(User user) {
        return writeUser(user, true);
    }

    /** Chỉ tạo mới; tên tài khoản trùng sẽ bị từ chối, không ghi đè người dùng cũ. */
    public boolean create(User user) {
        return writeUser(user, false);
    }

    private boolean writeUser(User user, boolean replace) {
        if (user == null) {
            throw new IllegalArgumentException("User không được null!");
        }

        String sql = buildWriteUserSql(dbConnection.getDialect(), replace);
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, user.getId());
                    stmt.setString(2, user.getUsername());
                    stmt.setString(3, user.getPasswordHash());
                    stmt.setString(4, user.getEmail());
                    stmt.setString(5, user.getDisplayName());
                    stmt.setString(6, user.getBio());
                    stmt.setString(7, user.getPhone());
                    stmt.setString(8, user.getRoleName());

                    if (user instanceof Bidder bidder) {
                        stmt.setDouble(9, bidder.getBalance());
                        stmt.setDouble(10, 5.0);
                    } else if (user instanceof Seller seller) {
                        stmt.setDouble(9, 0.0);
                        stmt.setDouble(10, seller.getRating());
                    } else {
                        stmt.setDouble(9, 0.0);
                        stmt.setDouble(10, 5.0);
                    }

                    stmt.setInt(11, 0);
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi lưu người dùng vào Database: " + e.getMessage(), e);
            }
        }
    }

    static String buildWriteUserSql(DBConnection.Dialect dialect, boolean replace) {
        if (!replace) {
            return "INSERT INTO users (id, username, password_hash, email, display_name, bio, phone, role, balance, rating, is_locked) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        }
        if (dialect == DBConnection.Dialect.MYSQL) {
            return "INSERT INTO users (id, username, password_hash, email, display_name, bio, phone, role, balance, rating, is_locked) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE "
                    + "username = VALUES(username), "
                    + "password_hash = VALUES(password_hash), "
                    + "email = VALUES(email), "
                    + "display_name = VALUES(display_name), "
                    + "bio = VALUES(bio), "
                    + "phone = VALUES(phone), "
                    + "role = VALUES(role), "
                    + "balance = VALUES(balance), "
                    + "rating = VALUES(rating)";
        }
        // SQLite & PostgreSQL đều hỗ trợ chuẩn ON CONFLICT(id) DO UPDATE (không kích hoạt ON DELETE CASCADE)
        return "INSERT INTO users (id, username, password_hash, email, display_name, bio, phone, role, balance, rating, is_locked) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(id) DO UPDATE SET "
                + "username = excluded.username, "
                + "password_hash = excluded.password_hash, "
                + "email = excluded.email, "
                + "display_name = excluded.display_name, "
                + "bio = excluded.bio, "
                + "phone = excluded.phone, "
                + "role = excluded.role, "
                + "balance = excluded.balance, "
                + "rating = excluded.rating";
    }

    /**
     * Tìm người dùng theo ID.
     */
    public Optional<User> findById(String id) {
        if (id == null || id.trim().isEmpty()) {
            return Optional.empty();
        }

        String sql = "SELECT * FROM users WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, id.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (rs.next()) {
                            return Optional.of(mapResultSetToUser(rs));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi tìm kiếm người dùng theo ID: " + e.getMessage(), e);
            }
        }
        return Optional.empty();
    }

    /**
     * Tìm người dùng theo username.
     */
    public Optional<User> findByUsername(String username) {
        if (username == null || username.trim().isEmpty()) {
            return Optional.empty();
        }

        String sql = "SELECT * FROM users WHERE username = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, username.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (rs.next()) {
                            return Optional.of(mapResultSetToUser(rs));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi tìm kiếm người dùng theo username: " + e.getMessage(), e);
            }
        }
        return Optional.empty();
    }

    /**
     * Tìm người dùng theo địa chỉ email (không phân biệt hoa thường, phục vụ Quên mật khẩu).
     */
    public Optional<User> findByEmail(String email) {
        if (email == null || email.trim().isEmpty()) {
            return Optional.empty();
        }
        String sql = "SELECT * FROM users WHERE LOWER(email) = LOWER(?) ORDER BY created_at DESC LIMIT 1";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, email.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (rs.next()) {
                            return Optional.of(mapResultSetToUser(rs));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi tìm kiếm người dùng theo email: " + e.getMessage(), e);
            }
        }
        return Optional.empty();
    }

    /**
     * Cập nhật mật khẩu mới (đã hash PBKDF2) cho tài khoản sau khi xác minh OTP quên mật khẩu.
     */
    public boolean updatePasswordHash(String userId, String newPasswordHash) {
        if (userId == null || userId.isBlank() || newPasswordHash == null || newPasswordHash.isBlank()) {
            return false;
        }
        String sql = "UPDATE users SET password_hash = ? WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, newPasswordHash);
                    stmt.setString(2, userId.trim());
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi cập nhật mật khẩu mới: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Lấy toàn bộ danh sách người dùng trong hệ thống (phục vụ Admin Dashboard).
     */
    public List<User> findAll() {
        List<User> list = new ArrayList<>();
        String sql = "SELECT * FROM users ORDER BY created_at DESC";

        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (Statement stmt = conn.createStatement();
                     ResultSet rs = stmt.executeQuery(sql)) {
                    while (rs.next()) {
                        list.add(mapResultSetToUser(rs));
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi truy vấn toàn bộ người dùng: " + e.getMessage(), e);
            }
        }
        return list;
    }

    /**
     * Lấy toàn bộ bản ghi tóm tắt tài khoản cho màn hình Admin trong 1 câu truy vấn duy nhất.
     */
    public List<AdminUserSummary> findAllAdminSummaries() {
        List<AdminUserSummary> list = new ArrayList<>();
        String sql = "SELECT id, username, display_name, email, role, balance, is_locked "
                + "FROM users ORDER BY created_at DESC";

        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (Statement stmt = conn.createStatement();
                     ResultSet rs = stmt.executeQuery(sql)) {
                    while (rs.next()) {
                        String id = rs.getString("id");
                        String username = rs.getString("username");
                        String displayName = readOptionalString(rs, "display_name", username);
                        String email = readOptionalString(rs, "email", "");
                        String role = readOptionalString(rs, "role", "BIDDER");
                        double balance = Math.max(0.0, rs.getDouble("balance"));
                        boolean locked = rs.getInt("is_locked") == 1;
                        list.add(new AdminUserSummary(id, username, displayName, email, role, balance, locked));
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi truy vấn danh sách tóm tắt người dùng: " + e.getMessage(), e);
            }
        }
        return list;
    }

    /**
     * Nạp hàng loạt username theo tập userId trong 1 truy vấn SQL duy nhất (loại bỏ N+1 query ở GET_AUCTIONS).
     */
    public Map<String, String> findUsernamesByIds(Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Set<String> uniqueIds = new LinkedHashSet<>();
        for (String id : userIds) {
            if (id != null && !id.isBlank()) {
                uniqueIds.add(id.trim());
            }
        }
        if (uniqueIds.isEmpty()) {
            return Collections.emptyMap();
        }

        String placeholders = String.join(", ", Collections.nCopies(uniqueIds.size(), "?"));
        String sql = "SELECT id, username FROM users WHERE id IN (" + placeholders + ")";
        Map<String, String> result = new LinkedHashMap<>();

        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    int idx = 1;
                    for (String id : uniqueIds) {
                        stmt.setString(idx++, id);
                    }
                    try (ResultSet rs = stmt.executeQuery()) {
                        while (rs.next()) {
                            String id = rs.getString("id");
                            String username = rs.getString("username");
                            if (id != null && username != null) {
                                result.put(id, username);
                            }
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi truy vấn hàng loạt tên người dùng: " + e.getMessage(), e);
            }
        }
        return result;
    }

    /**
     * Xác thực thông tin đăng nhập với mật khẩu thô và hash mã hóa trong DB.
     */
    public Optional<User> authenticate(String username, String rawPassword) {
        Optional<User> userOpt = findByUsername(username);
        if (userOpt.isEmpty()) {
            return Optional.empty();
        }

        User user = userOpt.get();
        if (isUserLocked(user.getId())) {
            throw new IllegalStateException("Tài khoản '" + username + "' đã bị Khóa bởi Quản trị viên!");
        }

        if (PasswordUtil.verifyPassword(rawPassword, user.getPasswordHash())) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    /**
     * Cập nhật số dư cho người dùng (áp dụng chung cho ví BIDDER và SELLER).
     */
    public boolean updateBalance(String userId, double newBalance) {
        String sql = "UPDATE users SET balance = ? WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setDouble(1, Math.max(0, newBalance));
                    stmt.setString(2, userId);
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi cập nhật số dư người dùng: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Đọc số dư ví hiện tại của người dùng từ CSDL (bảo toàn qua mọi lần đổi vai trò).
     */
    public double findBalance(String userId) {
        if (userId == null || userId.isBlank()) {
            return 0.0;
        }
        String sql = "SELECT balance FROM users WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, userId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (rs.next()) {
                            return Math.max(0.0, rs.getDouble("balance"));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi truy vấn số dư ví: " + e.getMessage(), e);
            }
        }
        return 0.0;
    }

    /**
     * Cập nhật thông tin hồ sơ cá nhân của người dùng.
     */
    public boolean updateProfile(String userId, String displayName, String bio, String phone, String email) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        String sql = "UPDATE users SET display_name = ?, bio = ?, phone = ?, email = ? WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, displayName != null ? displayName.trim() : "");
                    stmt.setString(2, bio != null ? bio.trim() : "");
                    stmt.setString(3, phone != null ? phone.trim() : "");
                    stmt.setString(4, email != null ? email.trim() : "");
                    stmt.setString(5, userId.trim());
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi cập nhật hồ sơ cá nhân: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Chuyển đổi vai trò người dùng giữa BIDDER và SELLER (không cho phép tự nâng lên ADMIN).
     */
    public boolean updateRole(String userId, String newRole) {
        if (userId == null || userId.isBlank() || newRole == null) {
            return false;
        }
        String normalized = newRole.trim().toUpperCase();
        if (!"BIDDER".equals(normalized) && !"SELLER".equals(normalized)) {
            throw new IllegalArgumentException("Chỉ cho phép chuyển đổi giữa vai trò BIDDER và SELLER.");
        }
        String sql = "UPDATE users SET role = ? WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, normalized);
                    stmt.setString(2, userId.trim());
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi chuyển đổi vai trò người dùng: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Cập nhật điểm uy tín cho Seller.
     */
    public boolean updateRating(String sellerId, double rating) {
        String sql = "UPDATE users SET rating = ? WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setDouble(1, Math.max(0.0, Math.min(5.0, rating)));
                    stmt.setString(2, sellerId);
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi cập nhật rating Seller: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Khóa hoặc Mở khóa tài khoản người dùng (Admin moderation).
     */
    public boolean setUserLocked(String userId, boolean locked) {
        String sql = "UPDATE users SET is_locked = ? WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setInt(1, locked ? 1 : 0);
                    stmt.setString(2, userId);
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi thiết lập trạng thái khóa người dùng: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Kiểm tra xem người dùng có đang bị khóa hay không.
     */
    public boolean isUserLocked(String userId) {
        String sql = "SELECT is_locked FROM users WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, userId);
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (rs.next()) {
                            return rs.getInt("is_locked") == 1;
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi kiểm tra trạng thái khóa người dùng: " + e.getMessage(), e);
            }
        }
        return false;
    }

    /**
     * Xóa người dùng theo ID.
     */
    public boolean delete(String id) {
        String sql = "DELETE FROM users WHERE id = ?";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, id);
                    return stmt.executeUpdate() > 0;
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi xóa người dùng: " + e.getMessage(), e);
            }
        }
    }

    /**
     * Ánh xạ ResultSet thành đối tượng kế thừa cụ thể của User (Polymorphic Mapping).
     */
    private User mapResultSetToUser(ResultSet rs) throws SQLException {
        String id = rs.getString("id");
        String username = rs.getString("username");
        String passwordHash = rs.getString("password_hash");
        String email = rs.getString("email");
        String role = rs.getString("role");
        double balance = rs.getDouble("balance");
        double rating = rs.getDouble("rating");

        User mapped;
        if ("ADMIN".equalsIgnoreCase(role)) {
            mapped = new Admin(id, username, passwordHash, email);
        } else if ("SELLER".equalsIgnoreCase(role)) {
            Seller seller = new Seller(id, username, passwordHash, email);
            seller.setRating(rating);
            mapped = seller;
        } else {
            mapped = new Bidder(id, username, passwordHash, email, balance);
        }
        mapped.setDisplayName(readOptionalString(rs, "display_name", username));
        mapped.setBio(readOptionalString(rs, "bio", ""));
        mapped.setPhone(readOptionalString(rs, "phone", ""));
        return mapped;
    }

    private static String readOptionalString(ResultSet rs, String column, String fallback) {
        try {
            String value = rs.getString(column);
            return value == null ? fallback : value;
        } catch (SQLException ignored) {
            return fallback;
        }
    }
}
