-- =========================================================================
-- SCHEMA CSDL HỆ THỐNG ĐẤU GIÁ TRỰC TUYẾN (ONLINE AUCTION SYSTEM)
-- Quản trị dữ liệu bền vững (Data Persistence) - SQLite / MySQL
-- =========================================================================

PRAGMA foreign_keys = ON;

-- 1. Bảng người dùng (users)
-- Hỗ trợ đa hình: BIDDER (số dư balance), SELLER (điểm uy tín rating), ADMIN (quyền quản trị)
CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    username TEXT UNIQUE NOT NULL,
    password_hash TEXT NOT NULL,
    email TEXT,
    role TEXT CHECK(role IN ('BIDDER', 'SELLER', 'ADMIN')) NOT NULL,
    balance REAL DEFAULT 0.0,
    rating REAL DEFAULT 5.0,
    is_locked INTEGER DEFAULT 0,
    display_name TEXT,
    bio TEXT,
    phone TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 2. Bảng sản phẩm đấu giá (items)
-- Áp dụng Factory Method Pattern & tính đa hình qua category và extra_attributes (JSON)
CREATE TABLE IF NOT EXISTS items (
    id TEXT PRIMARY KEY,
    seller_id TEXT NOT NULL,
    title TEXT NOT NULL,
    description TEXT,
    starting_price REAL NOT NULL CHECK(starting_price >= 0),
    category TEXT CHECK(category IN ('RIFLE', 'PISTOL', 'KNIFE', 'GLOVE', 'ELECTRONICS', 'ART', 'VEHICLE', 'OTHER')) NOT NULL,
    extra_attributes TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (seller_id) REFERENCES users(id) ON DELETE CASCADE
);

-- 3. Bảng phiên đấu giá (auctions)
-- Điều khiển vòng đời: OPEN -> RUNNING -> FINISHED -> PAID / CANCELED
CREATE TABLE IF NOT EXISTS auctions (
    id TEXT PRIMARY KEY,
    item_id TEXT NOT NULL,
    seller_id TEXT NOT NULL,
    min_increment REAL NOT NULL DEFAULT 50000.0,
    current_price REAL NOT NULL,
    current_winner_id TEXT,
    current_winner_username TEXT,
    status TEXT CHECK(status IN ('OPEN', 'RUNNING', 'FINISHED', 'PAID', 'CANCELED')) DEFAULT 'OPEN',
    start_time TIMESTAMP NOT NULL,
    end_time TIMESTAMP NOT NULL,
    anti_sniping_trigger INTEGER DEFAULT 30,
    anti_sniping_extend INTEGER DEFAULT 60,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (item_id) REFERENCES items(id) ON DELETE CASCADE,
    FOREIGN KEY (seller_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (current_winner_id) REFERENCES users(id) ON DELETE SET NULL
);

-- 4. Bảng lịch sử các lượt đặt giá (bid_transactions)
-- Lưu trữ chi tiết tất cả giao dịch đặt giá theo thứ tự thời gian
CREATE TABLE IF NOT EXISTS bid_transactions (
    id TEXT PRIMARY KEY,
    auction_id TEXT NOT NULL,
    bidder_id TEXT NOT NULL,
    bidder_username TEXT NOT NULL,
    bid_amount REAL NOT NULL,
    bid_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (auction_id) REFERENCES auctions(id) ON DELETE CASCADE,
    FOREIGN KEY (bidder_id) REFERENCES users(id) ON DELETE CASCADE
);

-- 5. Bảng theo dõi Seller (seller_followers)
CREATE TABLE IF NOT EXISTS seller_followers (
    follower_id TEXT NOT NULL,
    seller_id TEXT NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (follower_id, seller_id),
    FOREIGN KEY (follower_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (seller_id) REFERENCES users(id) ON DELETE CASCADE
);

-- 6. Bảng thông báo cho người dùng (notifications)
CREATE TABLE IF NOT EXISTS notifications (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    seller_id TEXT,
    auction_id TEXT,
    title TEXT NOT NULL,
    message TEXT NOT NULL,
    is_read INTEGER DEFAULT 0,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

-- 7. Bảng lịch sử nạp / rút tiền (wallet_transactions)
CREATE TABLE IF NOT EXISTS wallet_transactions (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    type TEXT CHECK(type IN ('DEPOSIT', 'WITHDRAW')) NOT NULL,
    amount REAL NOT NULL CHECK(amount > 0),
    balance_after REAL NOT NULL CHECK(balance_after >= 0),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

-- 8. Bảng hàng đợi sản phẩm chờ Admin phê duyệt (pending_auctions)
CREATE TABLE IF NOT EXISTS pending_auctions (
    id TEXT PRIMARY KEY,
    seller_id TEXT NOT NULL,
    seller_username TEXT NOT NULL,
    title TEXT NOT NULL,
    description TEXT DEFAULT '',
    category TEXT NOT NULL DEFAULT 'RIFLE',
    starting_price REAL NOT NULL CHECK(starting_price >= 0),
    min_increment REAL NOT NULL DEFAULT 50000.0,
    duration_minutes INTEGER NOT NULL DEFAULT 60,
    status TEXT CHECK(status IN ('PENDING', 'APPROVED', 'REJECTED')) NOT NULL DEFAULT 'PENDING',
    review_note TEXT DEFAULT '',
    created_at TEXT NOT NULL,
    reviewed_at TEXT DEFAULT '',
    FOREIGN KEY (seller_id) REFERENCES users(id) ON DELETE CASCADE
);

-- 9. Bảng cảnh báo vi phạm cho Seller & Bidder (thời hạn 7 ngày, tái phạm lần 2 xóa tài khoản vĩnh viễn)
CREATE TABLE IF NOT EXISTS user_warnings (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    admin_id TEXT NOT NULL,
    reason TEXT NOT NULL,
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

-- 10. Bảng bộ sưu tập vật phẩm Bidder đã chiến thắng (user_collections)
CREATE TABLE IF NOT EXISTS user_collections (
    id TEXT PRIMARY KEY,
    owner_id TEXT NOT NULL,
    auction_id TEXT NOT NULL UNIQUE,
    item_id TEXT NOT NULL,
    seller_id TEXT,
    seller_username TEXT DEFAULT '',
    title TEXT NOT NULL,
    description TEXT DEFAULT '',
    category TEXT NOT NULL DEFAULT 'RIFLE',
    winning_price REAL NOT NULL CHECK(winning_price >= 0),
    won_at TEXT NOT NULL,
    FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
);

-- Chỉ mục tối ưu tốc độ truy vấn
CREATE INDEX IF NOT EXISTS idx_auctions_status ON auctions(status);
CREATE INDEX IF NOT EXISTS idx_auctions_seller ON auctions(seller_id);
CREATE INDEX IF NOT EXISTS idx_bids_auction ON bid_transactions(auction_id);
CREATE INDEX IF NOT EXISTS idx_bids_bidder ON bid_transactions(bidder_id);
CREATE INDEX IF NOT EXISTS idx_followers_seller ON seller_followers(seller_id);
CREATE INDEX IF NOT EXISTS idx_notifications_user ON notifications(user_id);
CREATE INDEX IF NOT EXISTS idx_wallet_user ON wallet_transactions(user_id);
CREATE INDEX IF NOT EXISTS idx_pending_auctions_status ON pending_auctions(status);
CREATE INDEX IF NOT EXISTS idx_user_warnings_user ON user_warnings(user_id);
CREATE INDEX IF NOT EXISTS idx_user_collections_owner ON user_collections(owner_id);
