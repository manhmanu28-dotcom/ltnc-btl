package com.auction.server.network.protocol;

/**
 * ActionType: Định nghĩa danh mục các loại bản tin giao tiếp giữa Client và Server
 * theo giao thức JSON qua Socket (Yêu cầu 3.4 & Nhiệm vụ Thành viên 2).
 */
public enum ActionType {
    // 1. Nhóm bản tin xác thực & phiên làm việc
    REQUEST_REGISTER_OTP,
    VERIFY_REGISTER_OTP,
    REQUEST_PASSWORD_RESET_OTP,
    VERIFY_PASSWORD_RESET_OTP,
    RESET_PASSWORD,
    LOGIN,
    REGISTER,
    LOGOUT,
    PING,

    // 2. Nhóm bản tin hồ sơ cá nhân, vai trò, theo dõi Seller, thông báo & ví tiền
    GET_PROFILE,
    UPDATE_PROFILE,
    SWITCH_ROLE,
    GET_SELLER_PROFILE,
    FOLLOW_SELLER,
    UNFOLLOW_SELLER,
    GET_NOTIFICATIONS,
    MARK_NOTIFICATIONS_READ,
    GET_WALLET,
    DEPOSIT,
    WITHDRAW,

    // 3. Nhóm bản tin truy vấn & theo dõi phiên đấu giá (Observer)
    GET_AUCTIONS,
    GET_AUCTION_DETAIL,
    WATCH_AUCTION,
    UNWATCH_AUCTION,

    // 4. Nhóm bản tin nghiệp vụ đấu giá (Bidder & Seller)
    PLACE_BID,
    AUTO_BID,
    CREATE_AUCTION,
    CANCEL_AUCTION,
    DELETE_AUCTION,

    // 5. Nhóm bản tin quản trị Admin (duyệt hàng đợi sản phẩm, cảnh báo 7 ngày, gỡ cảnh báo, xóa phiên, xóa tài khoản)
    ADMIN_GET_PENDING_AUCTIONS,
    ADMIN_APPROVE_AUCTION,
    ADMIN_REJECT_AUCTION,
    ADMIN_GET_USERS,
    ADMIN_WARN_USER,
    ADMIN_CLEAR_WARNINGS,
    ADMIN_DELETE_USER,
    ADMIN_DELETE_AUCTION,

    // 6. Nhóm bản tin Realtime Broadcast từ Server đẩy về Client (không dùng polling)
    NOTIFY_UPDATE,
    BID_UPDATE,
    STATUS_UPDATE,
    ERROR;

    /**
     * Chuyển đổi chuỗi sang ActionType an toàn, không phân biệt hoa thường.
     */
    public static ActionType fromString(String value) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("ActionType không được để trống!");
        }
        try {
            return ActionType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Hành động không hợp lệ hoặc không được hỗ trợ: " + value, e);
        }
    }
}

