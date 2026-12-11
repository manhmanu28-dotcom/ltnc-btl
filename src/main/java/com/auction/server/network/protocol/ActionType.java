package com.auction.server.network.protocol;

public enum ActionType {
    REQUEST_REGISTER_OTP,
    VERIFY_REGISTER_OTP,
    REQUEST_PASSWORD_RESET_OTP,
    VERIFY_PASSWORD_RESET_OTP,
    RESET_PASSWORD,
    LOGIN,
    REGISTER,
    LOGOUT,
    PING,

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
    GET_COLLECTION,

    GET_AUCTIONS,
    GET_AUCTION_DETAIL,
    WATCH_AUCTION,
    UNWATCH_AUCTION,

    PLACE_BID,
    AUTO_BID,
    CREATE_AUCTION,
    CLOSE_AUCTION,
    CANCEL_AUCTION,
    DELETE_AUCTION,

    ADMIN_GET_PENDING_AUCTIONS,
    ADMIN_APPROVE_AUCTION,
    ADMIN_REJECT_AUCTION,
    ADMIN_GET_USERS,
    ADMIN_WARN_USER,
    ADMIN_CLEAR_WARNINGS,
    ADMIN_DELETE_USER,
    ADMIN_DELETE_AUCTION,

    NOTIFY_UPDATE,
    BID_UPDATE,
    STATUS_UPDATE,
    ERROR;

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