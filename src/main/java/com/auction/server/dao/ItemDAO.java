package com.auction.server.dao;

import com.auction.server.database.DBConnection;
import com.auction.server.model.item.Item;
import com.auction.server.model.item.ItemFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * ItemDAO: Quản lý lưu trữ và truy vấn bảng `items` (tương thích SQLite, PostgreSQL, MySQL).
 * Áp dụng đa hình {@link Item} & {@link ItemFactory} cho 4 nhóm vật phẩm CS2 (RIFLE, PISTOL, KNIFE, GLOVE).
 */
public class ItemDAO {

    /** Lưu một mặt hàng mới xuống bảng `items`. */
    public boolean saveItem(Item item, String sellerId) {
        if (item == null || sellerId == null || sellerId.trim().isEmpty()) {
            return false;
        }
        DBConnection db = DBConnection.getInstance();
        String sql = switch (db.getDialect()) {
            case POSTGRESQL -> "INSERT INTO items (id, seller_id, title, description, starting_price, category, extra_attributes) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING";
            case MYSQL -> "INSERT IGNORE INTO items (id, seller_id, title, description, starting_price, category, extra_attributes) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?)";
            case SQLITE -> "INSERT OR IGNORE INTO items (id, seller_id, title, description, starting_price, category, extra_attributes) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?)";
        };
        synchronized (db) {
            try {
                Connection conn = db.getConnection();
                return executeInsert(conn, sql, item, sellerId.trim(), item.getCategoryCode());
            } catch (SQLException e) {
                // Tương thích ngược nếu file SQLite cục bộ cũ vẫn giữ CHECK constraint thế hệ trước
                if (db.getDialect() == DBConnection.Dialect.SQLITE
                        && e.getMessage() != null && e.getMessage().contains("category")) {
                    try {
                        return executeInsert(db.getConnection(), sql, item, sellerId.trim(), "OTHER");
                    } catch (SQLException retryEx) {
                        System.err.println("[ItemDAO] Lỗi khi lưu mặt hàng (fallback): " + retryEx.getMessage());
                        return false;
                    }
                }
                System.err.println("[ItemDAO] Lỗi khi lưu mặt hàng: " + e.getMessage());
                return false;
            }
        }
    }

    private boolean executeInsert(Connection conn, String sql, Item item, String sellerId, String category)
            throws SQLException {
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, item.getId());
            pstmt.setString(2, sellerId);
            pstmt.setString(3, item.getTitle());
            pstmt.setString(4, item.getDescription());
            pstmt.setDouble(5, item.getStartingPrice());
            pstmt.setString(6, category);
            pstmt.setString(7, item.getSpecificDetails());
            return pstmt.executeUpdate() > 0;
        }
    }

    /** Tìm mặt hàng theo ID. */
    public Optional<Item> findById(String itemId) {
        String sql = "SELECT id, title, description, starting_price, category FROM items WHERE id = ?";
        DBConnection db = DBConnection.getInstance();
        synchronized (db) {
            try {
                Connection conn = db.getConnection();
                try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
                    pstmt.setString(1, itemId);
                    try (ResultSet rs = pstmt.executeQuery()) {
                        if (rs.next()) {
                            return Optional.of(mapRow(rs));
                        }
                    }
                }
            } catch (SQLException e) {
                System.err.println("[ItemDAO] Lỗi khi tìm mặt hàng theo ID: " + e.getMessage());
            }
        }
        return Optional.empty();
    }

    /** Lấy danh sách mặt hàng theo người bán (sellerId). */
    public List<Item> findBySellerId(String sellerId) {
        List<Item> result = new ArrayList<>();
        String sql = "SELECT id, title, description, starting_price, category FROM items "
                + "WHERE seller_id = ? ORDER BY created_at DESC";
        DBConnection db = DBConnection.getInstance();
        synchronized (db) {
            try {
                Connection conn = db.getConnection();
                try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
                    pstmt.setString(1, sellerId);
                    try (ResultSet rs = pstmt.executeQuery()) {
                        while (rs.next()) {
                            result.add(mapRow(rs));
                        }
                    }
                }
            } catch (SQLException e) {
                System.err.println("[ItemDAO] Lỗi khi lấy danh sách mặt hàng theo Seller: " + e.getMessage());
            }
        }
        return result;
    }

    private Item mapRow(ResultSet rs) throws SQLException {
        String id = rs.getString("id");
        String title = rs.getString("title");
        String description = rs.getString("description");
        double startingPrice = rs.getDouble("starting_price");
        String category = rs.getString("category");

        ItemFactory.ItemType type = ItemFactory.resolveType(category, title, description);
        return ItemFactory.createItem(type, id, title, description, startingPrice, Collections.emptyMap());
    }
}
