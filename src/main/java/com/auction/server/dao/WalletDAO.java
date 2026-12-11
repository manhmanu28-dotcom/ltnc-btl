package com.auction.server.dao;

import com.auction.server.database.DBConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * WalletDAO: Lưu trữ và truy vấn lịch sử giao dịch nạp / rút tiền (`wallet_transactions`).
 */
public class WalletDAO {

    public record WalletTransaction(
            String id,
            String userId,
            String type,
            double amount,
            double balanceAfter,
            String note,
            String createdAt) {
        public WalletTransaction(String id, String userId, String type, double amount, double balanceAfter, String createdAt) {
            this(id, userId, type, amount, balanceAfter, "", createdAt);
        }
    }

    private static final DateTimeFormatter TX_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private final DBConnection dbConnection;

    public WalletDAO() {
        this(DBConnection.getInstance());
    }

    public WalletDAO(DBConnection dbConnection) {
        this.dbConnection = dbConnection;
    }

    public WalletTransaction recordTransaction(String userId, String type, double amount, double balanceAfter) {
        return recordTransaction(userId, type, amount, balanceAfter, "");
    }

    public WalletTransaction recordTransaction(String userId, String type, double amount, double balanceAfter, String note) {
        String id = "TXN-" + LocalDateTime.now().format(TX_DATE) + "-"
                + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String safeNote = note != null ? note.trim() : "";
        String createdAt = LocalDateTime.now().toString();
        String sql = "INSERT INTO wallet_transactions (id, user_id, type, amount, balance_after, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?)";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, id);
                    stmt.setString(2, userId);
                    stmt.setString(3, type);
                    stmt.setDouble(4, amount);
                    stmt.setDouble(5, balanceAfter);
                    stmt.setString(6, createdAt);
                    stmt.executeUpdate();
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi lưu lịch sử giao dịch ví: " + e.getMessage(), e);
            }
        }
        return new WalletTransaction(id, userId, type, amount, balanceAfter, safeNote, createdAt);
    }

    public List<WalletTransaction> findByUserId(String userId) {
        List<WalletTransaction> list = new ArrayList<>();
        if (userId == null || userId.isBlank()) {
            return list;
        }
        String sql = "SELECT id, user_id, type, amount, balance_after, created_at "
                + "FROM wallet_transactions WHERE user_id = ? ORDER BY created_at DESC LIMIT 200";
        synchronized (dbConnection) {
            try {
                Connection conn = dbConnection.getConnection();
                try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                    stmt.setString(1, userId.trim());
                    try (ResultSet rs = stmt.executeQuery()) {
                        while (rs.next()) {
                            list.add(new WalletTransaction(
                                    rs.getString("id"),
                                    rs.getString("user_id"),
                                    rs.getString("type"),
                                    rs.getDouble("amount"),
                                    rs.getDouble("balance_after"),
                                    "",
                                    rs.getString("created_at")));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new RuntimeException("Lỗi đọc lịch sử giao dịch ví: " + e.getMessage(), e);
            }
        }
        return list;
    }
}
