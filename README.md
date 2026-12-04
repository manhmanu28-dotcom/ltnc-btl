# BIDION — Nền Tảng Đấu Giá Trực Tuyến Thời Gian Thực

> **Bài tập lớn môn Lập trình Nâng cao (LTNC)**  
> Hệ thống đấu giá trực tuyến đa người dùng theo kiến trúc **Client–Server (JavaFX 17 + TCP Socket / JSON + SQLite / Cloud PostgreSQL / MySQL)**, tích hợp **xác minh Email OTP 3 bước** cho đăng ký & quên mật khẩu (SMTP thuần JDK 17 qua STARTTLS/SSL), quản lý hồ sơ & chuyển đổi vai trò **`BIDDER` ↔ `SELLER`** chuyên nghiệp, **trang cá nhân Người bán + theo dõi + thông báo tức thời (Realtime Push)**, **Ví tiền Nạp / Rút** với sổ giao dịch 3 cột & cơ chế ký quỹ (Escrow Hold), **hệ thống Quản trị Admin (`BIDION`) với hàng đợi duyệt sản phẩm Seller, cảnh báo vi phạm thời hạn 7 ngày (vi phạm lần 2 tự xóa vĩnh viễn), gỡ cảnh báo, xóa phiên đấu giá hoàn cọc và xóa tài khoản**, đồng bộ luồng `ReentrantLock`, đấu giá tự động `PriorityQueue`, chống đặt giá phút chót (Anti-sniping), **kiến trúc giao diện 1 cửa sổ duy nhất (`EmbeddedView` SPA)** và giao diện **BIDION** chuyển đổi Sáng / **Tối phong cách CS2 Tactical Dark** mượt mà toàn màn hình.

---

## Xem thử giao diện trên máy (Chế độ Demo & Preview)

Khi chỉ muốn trải nghiệm giao diện mà chưa cần mở Server hay tạo tài khoản:

Từ thư mục gốc dự án (`ltnc-btl/`), chạy một trong hai chế độ sau bằng PowerShell:

```powershell
# Mở phòng đấu giá mẫu (Demo): đặt giá, mô phỏng đối thủ, thử Anti-sniping 10 giây cuối & biểu đồ LineChart
powershell -ExecutionPolicy Bypass -File .\run.ps1 Demo

# Mở bản xem trước sàn giao dịch (Preview): xem danh mục skin, banner khuyến mãi, đổi theme Sáng/Tối
powershell -ExecutionPolicy Bypass -File .\run.ps1 Preview
```

*(Hoặc dùng Maven: `mvn javafx:run "-Djavafx.args=--demo"` / `mvn javafx:run "-Djavafx.args=--preview"`.)*

- Chế độ **Demo** mở phiên mẫu 3 phút (`AUC-DEMO-01`, giá khởi điểm `5.000.000 ₫`, bước giá `500.000 ₫`) với đồng hồ đếm ngược, biểu đồ đường **Diễn biến giá** (`LineChart`), nút **Mô phỏng người khác trả giá**, **Thử 10 giây cuối** (+60 giây Anti-sniping) và **Chơi lại**.
- Dữ liệu Demo/Preview chỉ chạy cục bộ trên màn hình, không kết nối Server và không ghi vào cơ sở dữ liệu.

---

## Mục lục

1. [Giới thiệu sản phẩm](#1-giới-thiệu-sản-phẩm)
2. [Tính năng nổi bật](#2-tính-năng-nổi-bật)
3. [Kiến trúc hệ thống & Công nghệ](#3-kiến-trúc-hệ-thống--công-nghệ)
4. [Cấu trúc thư mục dự án](#4-cấu-trúc-thư-mục-dự-án)
5. [Sơ đồ lớp (Class Diagram) từng module](#5-sơ-đồ-lớp-class-diagram-từng-module)
   - [5.1. Core Domain & Concurrency Engine (`server.model`, `server.service`)](#51-core-domain--concurrency-engine-servermodel-serverservice)
   - [5.2. Hạ tầng Mạng, Giao thức, OTP & Lưu trữ (`server.network`, `server.dao`, `server.database`)](#52-hạ-tầng-mạng-giao-thức-otp--lưu-trữ-servernetwork-serverdao-serverdatabase)
   - [5.3. Ứng dụng Desktop JavaFX (`client`)](#53-ứng-dụng-desktop-javafx-client)
6. [Danh sách Giao thức Socket JSON (`ActionType`)](#6-danh-sách-giao-thức-socket-json-actiontype)
7. [Hướng dẫn cài đặt & Chạy ứng dụng](#7-hướng-dẫn-cài-đặt--chạy-ứng-dụng)
8. [Kịch bản kiểm thử luồng nghiệp vụ](#8-kịch-bản-kiểm-thử-luồng-nghiệp-vụ)
9. [Kiểm thử tự động (Automated Testing)](#9-kiểm-thử-tự-động-automated-testing)

---

## 1. Giới thiệu sản phẩm

**BIDION** là ứng dụng đấu giá trực tuyến (tập trung trải nghiệm sàn đấu giá vật phẩm / CS2 Skins) cho phép nhiều người dùng đăng ký xác minh email qua OTP, quản lý ví tiền nạp/rút, chuyển đổi linh hoạt giữa vai trò **Người đấu giá (`BIDDER`)** và **Người bán (`SELLER`)**, theo dõi Người bán để nhận thông báo đơn hàng mới tức thời, và tham gia đấu giá cạnh tranh theo thời gian thực. Dự án xây dựng trên nền tảng **Java 17 & Apache Maven**, tách biệt hai khối chính:

- `com.auction.server`: Máy chủ đa luồng (`AuctionServer` + `ThreadPoolExecutor`), mô hình OOP Domain (`BaseEntity`, `User`, `Item`, `Auction`), Concurrency Engine (`ReentrantLock` + Escrow Hold), State Machine, Auto-Bidding (`PriorityQueue`), Anti-sniping, Observer Realtime Broadcast (theo phòng đấu giá, theo vai trò `sendToRole`, đẩy trực tiếp theo `userId` và cưỡng chế đăng xuất `forceLogoutUser`), dịch vụ gửi/xác minh Email OTP đa người dùng (`EmailOtpService`, `SmtpEmailSender`), tài khoản Admin mặc định (`BIDION`), và tầng lưu trữ đa hệ CSDL (`DBConnection` hỗ trợ SQLite, Cloud PostgreSQL, Cloud MySQL + tự nâng cấp schema, cùng bộ DAO `UserDAO`, `ItemDAO`, `AuctionDAO`, `BidDAO`, `FollowDAO`, `NotificationDAO`, `WalletDAO`, `PendingAuctionDAO`, `WarningDAO` và `AuctionPersistenceService`).
- `com.auction.client`: Ứng dụng Desktop đa nền tảng **JavaFX 17** theo kiến trúc **1 cửa sổ duy nhất (`EmbeddedView` SPA — không bật cửa sổ popup mới)** với màn hình khởi động (`StartupIntro`), đăng nhập / đăng ký 3 bước OTP / quên mật khẩu 3 bước OTP (`AuthenticationController`), thanh tài khoản gộp Dropdown kèm nút Quản trị Admin / Thông báo / Ví tiền (`ClientApplication`), sàn khám phá & form đăng bán nhúng (`AuctionListController`, `SkinCatalog`, `SkinPicker`, `SkinPromoBanner`), phòng đấu giá trực tiếp nhúng (`AuctionRoomController`), các màn hình chức năng nhúng (`AdminDashboardDialog`, `ProfileDialog`, `SellerProfileDialog`, `NotificationDialog`, `WalletDialog`), và hiệu ứng chuyển chủ đề Sáng / **Tối CS2 Tactical Dark** mượt toàn màn hình (`ThemeTransition`).

### Phân quyền người dùng (`User` Hierarchy)

Hệ thống áp dụng kế thừa và đa hình từ lớp trừu tượng `User` (`getRoleName()`, `canBid()`, `canCreateAuction()`), đồng thời cho phép người dùng chuyển đổi an toàn giữa `BIDDER` và `SELLER` ngay trong ứng dụng (cấm tự nâng lên `ADMIN`):

| Vai trò | Lớp đại diện | Mô tả quyền hạn |
| :--- | :--- | :--- |
| `BIDDER` | `Bidder` | Được phép tham gia đặt giá thủ công & Auto-Bid (`canBid() = true`), theo dõi Người bán và nhận thông báo tức thời, nạp/rút ví với cơ chế phong tỏa ký quỹ (`heldBalance`). **Không được đăng bán sản phẩm (`canCreateAuction() = false`)** và không được tự đặt giá vào phiên của chính mình. Tài khoản đăng ký mới mặc định là `BIDDER`. |
| `SELLER` | `Seller` | Được phép gửi đơn đăng bán sản phẩm (`canCreateAuction() = true`) vào **hàng đợi chờ Admin duyệt**, có điểm uy tín (`rating` từ `0.0` đến `5.0`), quản lý gian hàng, danh sách người theo dõi và lịch sử sản phẩm đã đăng bán. **Không được tham gia đặt giá (`canBid() = false`)**. |
| `ADMIN` | `Admin` | Quản trị toàn hệ thống (tài khoản mặc định: **`BIDION`** / mật khẩu **`123`**): phê duyệt hoặc từ chối đơn đăng bán của Seller trong hàng đợi; quản lý & xóa phiên đấu giá đang mở (tự động giải phóng tiền cọc cho Bidder và gỡ realtime trên toàn sàn); gửi cảnh báo vi phạm có thời hạn **1 tuần / 7 ngày** cho Seller & Bidder (vi phạm lần 2 trong hạn tự động **xóa tài khoản vĩnh viễn**); gỡ bỏ cảnh báo cho người dùng; xóa trực tiếp tài khoản người dùng; giám sát phòng đấu giá ở chế độ chỉ đọc. |

### Danh sách thành viên nhóm

| STT | Họ và Tên | Mã sinh viên | Vai trò | Nhiệm vụ chính |
| :---: | :--- | :---: | :---: | :--- |
| 1 | **Trần Hữu Mạnh** | 25024231 | Nhóm trưởng | Core Architecture & Concurrency Engine |
| 2 | **Đặng Văn Nhật Nam** | 25020716 | Thành viên | Client Core & Realtime Live Bidding GUI |
| 3 | **Bùi Tuấn Dũng** | 25020500 | Thành viên | Data Persistence, Admin GUI & QA / CI-CD |
| 4 | **Nguyễn Hoàng Việt** | 25020863 | Thành viên | Networking, Protocol & Bidding Algorithms |

---

## 2. Tính năng nổi bật

- **Đăng ký 3 bước & Quên mật khẩu 3 bước xác minh Email bằng OTP (đa người dùng song song):**
  - **Đăng ký (`Email → OTP → Thiết lập mật khẩu`)**:
    1. Người dùng nhập địa chỉ email cá nhân (`REQUEST_REGISTER_OTP`) → Server sinh mã OTP 6 chữ số ngẫu nhiên an toàn (`SecureRandom`) và gửi trực tiếp đến đúng email đó qua SMTP thật (`SmtpEmailSender` thuần JDK 17 hỗ trợ `STARTTLS` cổng 587 / `SSL` cổng 465).
    2. Nhập chính xác mã OTP 6 chữ số (`VERIFY_REGISTER_OTP`, hiệu lực 5 phút, tối đa 5 lần thử sai, cooldown gửi lại 30 giây). Sai mã bị chặn ngay tại bước 2; đúng mã mới cấp `verificationToken` dùng 1 lần để qua bước 3.
    3. Thiết lập **Tên đăng nhập**, **Mật khẩu**, **Xác nhận mật khẩu** (`REGISTER`) để hoàn tất tạo tài khoản.
  - **Quên mật khẩu (`Email → OTP → Đặt mật khẩu mới`)**:
    - Tách biệt hoàn toàn mục đích OTP (`Purpose.RESET_PASSWORD` so với `Purpose.REGISTER`), gồm 3 bước `REQUEST_PASSWORD_RESET_OTP` → `VERIFY_PASSWORD_RESET_OTP` → `RESET_PASSWORD`, chỉ đổi được mật khẩu khi xác minh đúng OTP gửi về email đã đăng ký.
  - **Bảo mật 1 phiên duy nhất (Ép đăng xuất khi có 2 thiết bị cùng đăng nhập 1 tài khoản)**:
    - Khi thiết bị thứ 2 đăng nhập thành công vào một tài khoản đang hoạt động trên thiết bị thứ 1, Server tự động đồng bộ qua `SocketBroadcastManager.replaceExistingUserSessions(...)`, lập tức đẩy thông báo Realtime `NOTIFY_UPDATE` (`eventType="SESSION_REPLACED"`), tước quyền xác thực & gỡ mọi phòng theo dõi của thiết bị cũ. Thiết bị cũ tự động đăng xuất ngay về màn hình đăng nhập kèm thông báo rõ ràng.
  - Băm mật khẩu bằng **PBKDF2-HMAC-SHA256** (`600.000` vòng lặp + salt ngẫu nhiên 16 byte) tại `PasswordUtil`; chặn đăng nhập khi tài khoản bị khóa (`is_locked = 1`).
- **Hồ sơ cá nhân, Chuyển đổi vai trò chuyên nghiệp (`BIDDER` ↔ `SELLER`) & Giao diện riêng theo vai trò:**
  - **Ô tài khoản gộp Dropdown trên thanh điều hướng** (`MenuButton` có avatar chữ cái, tên, nhãn vai trò, mũi tên tam giác chỉ xuống `▾` và mục **Đăng xuất chữ màu đỏ** nổi bật) cho phép truy cập nhanh Hồ sơ, chuyển nhanh vai trò 1 chạm, mở Ví tiền hoặc Đăng xuất.
  - **Bộ chuyển đổi vai trò dạng Segmented Control (`[ Người đấu giá | Người bán ]`)** trong `ProfileDialog` chuyển đổi tức thời (bảo toàn 100% số dư ví; tự động chặn chuyển `BIDDER → SELLER` nếu đang có tiền bị phong tỏa trong phiên dẫn đầu).
  - **Hiển thị thông tin khác nhau theo từng vai trò**:
    - *Bidder*: thống kê Tổng số dư / Khả dụng / Đang phong tỏa, form hồ sơ người mua, tab Đặc quyền Người đấu giá.
    - *Seller*: thống kê Điểm uy tín / Người theo dõi / Đã đăng bán, form hồ sơ gian hàng, tab Gian hàng & danh sách Người theo dõi + lịch sử phiên đã đăng bán.
- **Hệ thống Quản trị Admin (`BIDION` / `123`), Hàng đợi duyệt sản phẩm & Kiểm duyệt người dùng:**
  - **Hàng đợi phê duyệt đơn đăng bán (`pending_auctions` / `PendingAuctionDAO`)**: Khi `SELLER` gửi yêu cầu đăng bán (`CREATE_AUCTION`), sản phẩm **không hiển thị ngay lên sàn** mà được chuyển vào hàng đợi trạng thái `PENDING` và thông báo tức thời tới Admin (`sendToRole("ADMIN", ...)`). Chỉ khi Admin bấm **Duyệt mở bán** (`ADMIN_APPROVE_AUCTION`), phiên đấu giá mới chính thức lên sàn, thông báo cho Seller và đẩy tin mới tới toàn bộ người theo dõi Seller. Nếu không đạt chuẩn, Admin có thể **Từ chối** (`ADMIN_REJECT_AUCTION`) kèm lý do gửi thẳng cho Seller.
  - **Quản lý & Xóa phiên đấu giá (`ADMIN_DELETE_AUCTION`)**: Trong tab **Quản lý phiên đấu giá** của `AdminDashboardDialog`, Admin có thể xem mọi phiên trên sàn và xóa trực tiếp (có bước xác nhận inline ngay trên dòng). Khi xóa, Server tự động hủy phiên để **hoàn trả toàn bộ tiền cọc đang phong tỏa (`heldBalance`) cho Bidder**, xóa dữ liệu khỏi `AuctionManager` & CSDL, gửi thông báo kèm lý do cho Seller và phát sóng `STATUS_UPDATE` (`eventType="AUCTION_DELETED"`) để mọi Client gỡ phiên khỏi sàn ngay lập tức.
  - **Cảnh báo vi phạm thời hạn 1 tuần (`user_warnings` / `WarningDAO`, `ADMIN_WARN_USER`)**: Admin có thể gửi cảnh báo kèm lý do tới bất kỳ `SELLER` hoặc `BIDDER` nào. Cảnh báo lần 1 có hiệu lực **7 ngày (1 tuần)**, hiển thị banner cảnh báo nổi bật và gửi thông báo realtime ghi rõ: *"Nếu tiếp tục vi phạm lần 2 trong thời hạn 1 tuần, tài khoản sẽ bị XÓA VĨNH VIỄN"*. Nếu tái phạm lần 2 trong hạn 7 ngày, hệ thống tự động **xóa tài khoản vĩnh viễn**, đá khỏi phiên đăng nhập đang mở (`forceLogoutUser`) và hiển thị thông báo trên màn hình đăng nhập.
  - **Gỡ cảnh báo (`ADMIN_CLEAR_WARNINGS`) & Xóa tài khoản trực tiếp (`ADMIN_DELETE_USER`)**: Admin có nút **✓ Gỡ cảnh báo** để xóa cảnh báo đang hiệu lực (reset mốc vi phạm về `0/2` và báo realtime cho người dùng), cũng như nút **Xóa vĩnh viễn** tài khoản vi phạm (có bảo vệ chống tự xóa Admin).
- **Trang cá nhân Người bán (Seller Profile), Theo dõi & Thông báo tức thời (Realtime Push):**
  - Nhấn vào liên kết tên Người bán trên thẻ sản phẩm hoặc trong phòng đấu giá để mở màn hình trang cá nhân Seller (`SellerProfileDialog`): xem tiểu sử, điểm uy tín, số lượng & danh sách người theo dõi, toàn bộ sản phẩm người đó đã đăng bán (bấm *Xem phiên →* để mở ngay) và nút **Theo dõi / Hủy theo dõi**.
  - Khi sản phẩm của một `SELLER` được Admin duyệt mở bán (`ADMIN_APPROVE_AUCTION`), Server lập tức lưu bản ghi vào bảng `notifications` (`NotificationDAO`) và đẩy bản tin Realtime `NOTIFY_UPDATE` trực tiếp tới mọi tài khoản đang theo dõi Seller đó qua `SocketBroadcastManager.sendToUser(...)`.
  - Mục **Thông báo** trên thanh điều hướng tự động cập nhật số chưa đọc ngay lập tức, làm nổi bật tin mới, hỗ trợ đánh dấu đã đọc và nhảy thẳng vào phòng đấu giá của sản phẩm mới đăng bán.
- **Ví tiền Nạp / Rút & Bảng lịch sử giao dịch 3 cột:**
  - Nút **Ví tiền · Nạp/Rút** ngay trên thanh điều hướng hiển thị số dư hiện tại và mở `WalletDialog`.
  - Hỗ trợ nạp tiền (`DEPOSIT`) và rút tiền (`WITHDRAW`) với các mức chọn nhanh (`+500k`, `+1M`, `+5M`, `+10M`); tự động chặn rút vượt quá **số dư khả dụng** (bảo vệ tiền đang phong tỏa ký quỹ).
  - **Bảng lịch sử giao dịch 3 cột**:
    1. **Mã giao dịch** (`TXN-yyyyMMdd-XXXXXX`)
    2. **Biến động số tiền**: hiển thị `+... VNĐ` **màu xanh lá** khi nạp và `-... VNĐ` **màu đỏ** khi rút
    3. **Số dư sau giao dịch**
- **Lưu trữ bền vững Đa hệ CSDL (SQLite / Cloud PostgreSQL / Cloud MySQL) & Tự khôi phục:**
  - `DBConnection` hỗ trợ kết nối **Cloud PostgreSQL** (Neon/Supabase), **Cloud MySQL** (TiDB/Aiven) qua `AUCTION_DB_URL` / `db.properties`, hoặc fallback về **SQLite bền vững** tại `~/.bidion/auction.db` (ngoài thư mục Git nên không bao giờ mất dữ liệu khi pull/clone).
  - Tự động khởi tạo schema và nâng cấp cột mới (`ensureMigratedColumns`) an toàn cho các CSDL đã tồn tại.
  - `AuctionPersistenceService` đồng bộ hai chiều với các DAO: tự động lưu và khôi phục toàn bộ tài khoản, sản phẩm, phiên đấu giá, lượt đặt giá, Anti-sniping, người theo dõi, thông báo và lịch sử ví.
- **Core OOP, Concurrency Engine & Thuật toán nâng cao:**
  - Cây kế thừa `BaseEntity` → `User` (`Bidder`, `Seller`, `Admin`) và `Item` (`ElectronicsItem`, `ArtItem`, `VehicleItem`) kèm `ItemFactory` (`EnumMap` registry).
  - Mỗi phiên `Auction` khóa bằng `ReentrantLock(true)` (FIFO) độc lập, kết hợp **Escrow Hold** trên `Bidder` (`tryHold`, `releaseHold`, `settleHold`) và bản chụp bất biến `AuctionSnapshot`.
  - State Machine chuẩn `OPEN` → `RUNNING` → `FINISHED` → `PAID` / `CANCELED` với `ScheduledExecutorService`, **Auto-Bidding (`PriorityQueue<AutoBidConfig>`)** có fallback khi hết số dư khả dụng, và **Anti-sniping** tự động gia hạn thêm `60 giây`.
- **Giao diện BIDION JavaFX 17 — Kiến trúc 1 cửa sổ duy nhất (Single-Window SPA) & Chủ đề Tối CS2 Tactical Dark:**
  - **Không bao giờ bật cửa sổ popup mới (`EmbeddedView`)**: Toàn bộ màn hình — Sàn đấu giá, Phòng đấu giá trực tiếp, Form đăng bán skin (`SkinPicker`), Bảng điều khiển Admin (`AdminDashboardDialog`), Hồ sơ cá nhân (`ProfileDialog`), Trang Seller (`SellerProfileDialog`), Ví tiền (`WalletDialog`) và Thông báo (`NotificationDialog`) — đều điều hướng mượt mà ngay bên trong **1 cửa sổ ứng dụng duy nhất** kèm nút quay lại sàn đấu giá, tự căn chỉnh kích thước theo `Screen.getPrimary().getVisualBounds()`.
  - **Chủ đề Tối CS2 Tactical Dark (`auction.css`)**: Tinh chỉnh bảng màu tối sâu, cân bằng độ tương phản phù hợp sàn đấu giá skin CS2 chuyên nghiệp (nền chính `#0B0E14`, thẻ bề mặt `#121722`, vùng nhập liệu & nút phụ `#18202F`, viền `#232D40` / `#324059`, điểm nhấn xanh thép `#5C9BFF` & hổ phách cảnh báo `#F5B041`, khung trưng bày skin nền tối làm nổi bật chi tiết vũ khí), kết hợp hiệu ứng chuyển đổi **Sáng / Tối** cross-fade toàn màn hình (`ThemeTransition`) và intro khởi động `StartupIntro`.
  - Phòng đấu giá trực tiếp ẩn khu vực đặt giá đối với Seller & Admin (chế độ chỉ đọc), hiển thị đồng hồ đếm ngược, nút đặt giá nhanh (+1/+2/+5 bước) và biểu đồ `LineChart` diễn biến giá thời gian thực.

---

## 3. Kiến trúc hệ thống & Công nghệ

```mermaid
flowchart LR
    subgraph ClientApp["Client (JavaFX 17 - Single-Window SPA)"]
        Intro["StartupIntro & ThemeTransition (Light / CS2 Dark)"]
        AuthUI["AuthenticationController (3-Step OTP Register & Forgot Password)"]
        NavBar["Navbar: Admin, Notifications, Wallet, Account Dropdown"]
        MarketUI["AuctionListController & Embedded SkinPicker"]
        RoomUI["AuctionRoomController (Embedded Live Room + LineChart)"]
        Views["EmbeddedView Pages: AdminDashboard, Profile, SellerProfile, Wallet, Notification"]
        NetClient["AuctionSocketClient (Listener Thread)"]
        AuthUI --> NetClient
        NavBar --> Views
        Views --> NetClient
        MarketUI --> RoomUI
        MarketUI --> NetClient
        RoomUI --> NetClient
    end

    subgraph ServerApp["Server (Java 17 - AuctionServer)"]
        Host["ServerApplication / HostedServerManager"]
        Pool["ThreadPoolExecutor + ClientHandler"]
        AuthSvc["AuthenticationService (Default Admin BIDION) + EmailOtpService"]
        Mailer["SmtpEmailSender (JDK 17 STARTTLS/SSL)"]
        Service["AuctionManager"]
        Core["Auction (ReentrantLock + PriorityQueue + Snapshot)"]
        Obs["SocketBroadcastManager (Room + Role + User Push + ForceLogout)"]
        Persist["AuctionPersistenceService (Observer)"]
        DAO["UserDAO / ItemDAO / AuctionDAO / BidDAO / FollowDAO / NotificationDAO / WalletDAO / PendingAuctionDAO / WarningDAO"]
        DBConn["DBConnection (SQLite / PostgreSQL / MySQL)"]

        Host --> Pool
        Pool --> AuthSvc
        AuthSvc --> Mailer
        Pool --> Service
        Service --> Core
        Core --> Obs
        Core --> Persist
        Obs --> Pool
        Persist --> DAO
        AuthSvc --> DAO
        Pool --> DAO
        DAO --> DBConn
    end

    DB[("SQLite (~/.bidion/auction.db) / Cloud PostgreSQL / MySQL")]
    SMTP[("SMTP Mail Server (Gmail / Brevo / Resend)")]

    NetClient <-->|"TCP Socket / Single-line JSON"| Pool
    Mailer -->|"SMTP STARTTLS/SSL"| SMTP
    DBConn <-->|"JDBC"| DB
```

| Thành phần | Công nghệ / Thư viện | Phiên bản |
| :--- | :--- | :--- |
| Ngôn ngữ & Build | Java (JDK 17+), Apache Maven (`pom.xml`) | Java 17 |
| Giao diện Desktop | JavaFX (`javafx-controls`, `javafx-fxml`) | `17.0.8` |
| Hạ tầng Mạng & JSON | Java `ServerSocket` / `Socket`, `DatagramSocket` (UDP), `HttpClient`, `JsonProtocolUtil` & `gson` | Gson `2.10.1` |
| Gửi Email OTP | Thuần JDK 17 (`Socket` + `SSLSocketFactory` STARTTLS/SSL, `AUTH LOGIN`, UTF-8 MIME Base64) | JDK 17 Standard |
| Cơ sở dữ liệu | SQLite (`sqlite-jdbc 3.45.1.0`), PostgreSQL (`postgresql 42.7.4`), MySQL (`mysql-connector-j 8.4.0`) | Multi-dialect JDBC |
| Bảo mật mật khẩu | `PBKDF2WithHmacSHA256` (`javax.crypto.SecretKeyFactory`) + `SecureRandom` OTP | JDK 17 Standard |
| Kiểm thử & CI/CD | JUnit Jupiter (`junit-jupiter`), Maven Surefire `3.2.2`, GitHub Actions | JUnit `5.10.0` |

---

## 4. Cấu trúc thư mục dự án

```text
ltnc-btl/
├── .github/
│   ├── ISSUE_TEMPLATE/                  # Mẫu tạo Issue (bug_report, feature_request)
│   ├── workflows/ci.yml                 # GitHub Actions: mvn -B clean test
│   └── pull_request_template.md         # Mẫu kiểm duyệt Pull Request
├── docs/                                # Tài liệu đặc tả Authentication & Demo
├── auction-server.properties            # Địa chỉ máy chủ mặc định cho Client
├── db.properties.example                # Mẫu cấu hình Cloud DB (PostgreSQL / MySQL)
├── mail.properties.example              # Mẫu cấu hình SMTP gửi mã OTP qua email
├── pom.xml                              # Cấu hình Maven, JavaFX, SQLite, PostgreSQL, MySQL, Gson, JUnit 5
├── run.ps1                              # Script PowerShell chạy Server / Client / Demo / Preview
├── CONTRIBUTING.md                      # Quy tắc làm việc nhóm, đặt nhánh & commit
├── NHIEMVU.md                           # Bảng phân công nhiệm vụ và barem chấm điểm
├── README.md                            # Tài liệu giới thiệu & hướng dẫn dự án
└── src/
    ├── database/schema.sql              # Schema: users, items, auctions, bid_transactions, seller_followers, notifications, wallet_transactions, pending_auctions, user_warnings
    ├── main/
    │   ├── java/com/auction/
    │   │   ├── client/
    │   │   │   ├── ClientApplication.java
    │   │   │   ├── controller/          # AuthenticationController, AuctionListController, AuctionRoomController, AuctionDemoController
    │   │   │   ├── model/               # AuthenticatedSession, AuctionSummary, AuctionRoomSnapshot, SkinDefinition
    │   │   │   ├── service/             # AuthenticationClientService, AccountClientService, AuctionListService, AuctionRoomService, ConnectionPreferences, SkinCatalog
    │   │   │   └── ui/                  # AuctionTheme, StartupIntro, ThemeTransition, ThemePausable, ButtonMotion, PasswordInput, EmbeddedView,
    │   │   │                            # AdminDashboardDialog, ProfileDialog, SellerProfileDialog, NotificationDialog, WalletDialog,
    │   │   │                            # ServerBrowserDialog, ProductArtwork, SkinPicker, SkinPromoBanner, SkinShowcase
    │   │   └── server/
    │   │       ├── ServerApplication.java
    │   │       ├── dao/                 # UserDAO, ItemDAO, AuctionDAO, BidDAO, FollowDAO, NotificationDAO, WalletDAO, PendingAuctionDAO, WarningDAO
    │   │       ├── database/            # DBConnection (Singleton, SQLite/PostgreSQL/MySQL, Auto-Migration)
    │   │       ├── exception/           # AuctionException, InvalidBidException, AuctionClosedException, InvalidStateTransitionException
    │   │       ├── model/
    │   │       │   ├── entity/          # BaseEntity, User, Bidder, Seller, Admin
    │   │       │   ├── item/            # Item, ElectronicsItem, ArtItem, VehicleItem, ItemFactory
    │   │       │   └── auction/         # Auction, AuctionStatus, AuctionSnapshot, BidTransaction, AutoBidConfig
    │   │       ├── network/             # AuctionServer, ClientHandler, SocketBroadcastManager, AuctionSocketClient,
    │   │       │   │                    # HostedServerManager, LanDiscoveryService, GlobalServerRegistry, PublicTunnelService,
    │   │       │   │                    # NetworkAddressUtil, ServerDirectoryEntry, ServerEndpoint
    │   │       │   └── protocol/        # ActionType, SocketRequest, SocketResponse, JsonProtocolUtil
    │   │       ├── service/             # AuctionManager, AuctionObserver, AuctionPersistenceService, AuthenticationService,
    │   │       │                        # EmailOtpService, EmailSender, SmtpEmailSender
    │   │       └── util/                # PasswordUtil
    │   └── resources/com/auction/client/
    │       ├── auction.css              # Stylesheet giao diện Sáng / Tối, Dropdown, Segmented Switcher, Wallet & Notification
    │       ├── skin-catalog.json        # Dữ liệu danh mục CS2 Skins
    │       ├── branding/                # Logo & Wordmark BIDION
    │       └── images/                  # Ảnh showcase & thư mục ảnh catalog/
    └── test/java/com/auction/
        ├── client/                      # AuctionListServiceTest, AuctionRoomCountdownTest, AuctionRoomServiceTest, AuthenticationFlowTest, SkinCatalogTest
        └── server/                      # AccountWalletSocialTest, AuctionConcurrencyTest, PersistenceDAOTest, SharedServerConnectivityTest, SocketNetworkAndAlgorithmTest
```

---

## 5. Sơ đồ lớp (Class Diagram) từng module

### 5.1. Core Domain & Concurrency Engine (`server.model`, `server.service`)

```mermaid
classDiagram
    class BaseEntity {
        <<abstract>>
        -String id
        -LocalDateTime createdAt
        +printInfo()* String
    }

    class User {
        <<abstract>>
        -String username
        -String passwordHash
        -String email
        -String displayName
        -String bio
        -String phone
        +getRoleName()* String
        +canBid()* boolean
        +canCreateAuction()* boolean
    }

    class Bidder {
        -double balance
        -double heldBalance
        +tryHold(double) boolean
        +releaseHold(double) void
        +settleHold(double) void
        +getAvailableBalance() double
    }

    class Seller {
        -double rating
    }

    class Admin

    class Item {
        <<abstract>>
        -String title
        -String description
        -double startingPrice
        +calculateShippingFee(double)* double
        +getSpecificDetails()* String
    }

    class ElectronicsItem {
        -int warrantyMonths
        -String brand
    }

    class ArtItem {
        -String artistName
        -boolean hasCertificate
    }

    class VehicleItem {
        -int mileage
        -int manufactureYear
    }

    class ItemFactory {
        +createItem(ItemType, ...) Item
    }

    class Auction {
        -ReentrantLock lock
        -AuctionStatus status
        -double currentHighestBid
        -PriorityQueue~AutoBidConfig~ autoBidQueue
        +placeBid(Bidder, double) BidTransaction
        +registerAutoBid(Bidder, double, double) AutoBidConfig
        +checkAndUpdateLifecycle(LocalDateTime) void
        +restorePersistedState(...) void
        +getSnapshot() AuctionSnapshot
    }

    class AuctionStatus {
        <<enumeration>>
        OPEN
        RUNNING
        FINISHED
        PAID
        CANCELED
        +canTransitionTo(AuctionStatus) boolean
    }

    class BidTransaction {
        -String auctionId
        -String bidderId
        -double amount
        -boolean autoBid
    }

    class AutoBidConfig {
        -Bidder bidder
        -double maxBid
        -double increment
        +compareTo(AutoBidConfig) int
    }

    class AuctionSnapshot {
        -String auctionId
        -AuctionStatus status
        -double currentHighestBid
        -String currentWinnerId
    }

    class AuctionManager {
        <<Singleton>>
        -Map~String, Auction~ auctionRegistry
        -ScheduledExecutorService lifecycleScheduler
        +getInstance() AuctionManager
        +registerAuction(Auction) void
        +placeBid(String, Bidder, double) BidTransaction
        +tickLifecycle(LocalDateTime) void
    }

    class AuctionObserver {
        <<interface>>
        +onNewBid(Auction, BidTransaction, boolean) void
        +onStatusChanged(Auction, AuctionStatus, AuctionStatus) void
    }

    class AuctionPersistenceService {
        <<Singleton>>
        +initializeAndLoad(AuctionManager, Map) int
        +persistCreatedAuction(Auction) void
    }

    BaseEntity <|-- User
    BaseEntity <|-- Item
    BaseEntity <|-- Auction
    BaseEntity <|-- BidTransaction
    User <|-- Bidder
    User <|-- Seller
    User <|-- Admin
    Item <|-- ElectronicsItem
    Item <|-- ArtItem
    Item <|-- VehicleItem
    ItemFactory ..> Item : creates
    Auction *-- Item
    Auction *-- AuctionStatus
    Auction *-- BidTransaction
    Auction *-- AutoBidConfig
    Auction ..> AuctionSnapshot : creates
    Auction o-- AuctionObserver
    AuctionManager o-- Auction
    AuctionManager ..|> AuctionObserver : forwards
    AuctionPersistenceService ..|> AuctionObserver
```

### 5.2. Hạ tầng Mạng, Giao thức, OTP & Lưu trữ (`server.network`, `server.dao`, `server.database`)

```mermaid
classDiagram
    class AuctionServer {
        -ServerSocket serverSocket
        -ExecutorService clientThreadPool
        -ConcurrentMap~String, Bidder~ activeBidders
        +start() void
        +stop() void
    }

    class ClientHandler {
        -Socket socket
        -User authenticatedUser
        -Bidder authenticatedBidder
        +processJsonMessage(String) SocketResponse
        +dispatchRequest(SocketRequest) SocketResponse
        +sendJsonLine(String) boolean
    }

    class SocketBroadcastManager {
        -Set~ClientHandler~ connectedClients
        -Map~String, Set~ClientHandler~~ auctionWatchers
        +watchAuction(String, ClientHandler) void
        +broadcastToAuction(String, SocketResponse) void
        +sendToUser(String, SocketResponse) void
        +sendToRole(String, SocketResponse) void
        +forceLogoutUser(String) void
        +replaceExistingUserSessions(String, ClientHandler, String) int
    }

    class AuctionSocketClient {
        -Map~String, CompletableFuture~ pendingRequests
        -List~Consumer~ realtimeListeners
        +connect() void
        +sendRequest(SocketRequest) SocketResponse
    }

    class AuthenticationService {
        +ensureDefaultAdminAccount() void
        +requestRegistrationOtp(String) void
        +verifyRegistrationOtp(String, String) String
        +register(String, String, String, String, String) User
        +login(String, String) User
        +requestPasswordResetOtp(String) void
        +verifyPasswordResetOtp(String, String) String
        +resetPassword(String, String, String) String
    }

    class EmailOtpService {
        <<Singleton>>
        +requestRegistrationOtp(String) void
        +requestPasswordResetOtp(String, String) void
        +verifyOtpAndIssueToken(Purpose, String, String) String
        +consumeVerificationToken(Purpose, String, String) void
    }

    class EmailSender {
        <<interface>>
        +sendOtpEmail(String, String, String) void
    }

    class SmtpEmailSender {
        +sendOtpEmail(String, String, String) void
        +sendPasswordResetOtpEmail(String, String, String) void
    }

    class DBConnection {
        <<Singleton>>
        +getInstance() DBConnection
        +getConnection() Connection
        +initSchema() void
        +getDialect() Dialect
    }

    AuctionServer *-- SocketBroadcastManager
    AuctionServer ..> ClientHandler : spawns
    ClientHandler --> AuctionManager
    ClientHandler --> SocketBroadcastManager
    ClientHandler ..> AuthenticationService
    ClientHandler ..> AuctionPersistenceService
    AuthenticationService ..> EmailOtpService
    AuthenticationService ..> UserDAO
    EmailOtpService --> EmailSender
    SmtpEmailSender ..|> EmailSender
    UserDAO --> DBConnection
    ItemDAO --> DBConnection
    AuctionDAO --> DBConnection
    BidDAO --> DBConnection
    FollowDAO --> DBConnection
    NotificationDAO --> DBConnection
    WalletDAO --> DBConnection
    PendingAuctionDAO --> DBConnection
    WarningDAO --> DBConnection
```

### 5.3. Ứng dụng Desktop JavaFX (`client`)

```mermaid
classDiagram
    class ClientApplication {
        -Stage stage
        -AuthenticatedSession activeSession
        +start(Stage) void
        +main(String[]) void
    }

    class AuthenticationController {
        -AuthenticationClientService service
        +getView() Parent
    }

    class AuctionListController {
        -TableView~AuctionSummary~ auctionTable
        -AuctionListService auctionService
        -AuctionRoomController roomController
        +updateSession(AuthenticatedSession) void
        +openAuctionById(String) void
        +openSellerProfile(String) void
        +getView() Parent
    }

    class AuctionRoomController {
        -AuctionRoomService service
        -XYChart.Series series
        +getView() Parent
    }

    class AccountClientService {
        +getProfile() ProfileSnapshot
        +updateProfile(...) String
        +switchRole(String) RoleSwitchResult
        +getSellerProfile(String) SellerProfileSnapshot
        +followSeller(String) SocketResponse
        +getNotifications() NotificationFeed
        +getWallet() WalletSnapshot
        +deposit(double, String) WalletSnapshot
        +withdraw(double, String) WalletSnapshot
        +getPendingAuctions() List~PendingAuctionItem~
        +approvePendingAuction(String) String
        +rejectPendingAuction(String, String) String
        +getAdminUsers() List~AdminUserItem~
        +warnUser(String, String) AdminWarnResult
        +clearUserWarnings(String) String
        +deleteUser(String, String) String
        +getAllAuctionsForAdmin() List~AdminAuctionItem~
        +deleteAuction(String, String) String
    }

    class EmbeddedView
    class AdminDashboardDialog
    class ProfileDialog
    class SellerProfileDialog
    class NotificationDialog
    class WalletDialog

    ClientApplication --> StartupIntro
    ClientApplication --> AuthenticationController
    ClientApplication --> AuctionListController
    ClientApplication --> EmbeddedView
    ClientApplication ..> AdminDashboardDialog
    ClientApplication ..> ProfileDialog
    ClientApplication ..> NotificationDialog
    ClientApplication ..> WalletDialog
    ClientApplication --> AccountClientService
    AuctionListController --> AuctionRoomController
    AuctionListController ..> SellerProfileDialog
    AuctionRoomController ..> SellerProfileDialog
    AuctionRoomController --> AuctionRoomService
    AuctionRoomService --> AuctionSocketClient
    AccountClientService --> AuctionSocketClient
```

---

## 6. Danh sách Giao thức Socket JSON (`ActionType`)

Client và Server trao đổi các bản tin **JSON 1 dòng (Single-line JSON)** qua TCP Socket (cổng mặc định `8888`).

| `ActionType` | Hướng truyền | Mô tả chức năng |
| :--- | :--- | :--- |
| `PING` | Client → Server | Kiểm tra kết nối, Server trả về `PONG`, `clientId`, `auctionCount`, `connectedClients`, `protocolVersion` và `supportedActions`. |
| `REQUEST_REGISTER_OTP` | Client → Server | Đăng ký Bước 1: gửi mã OTP 6 chữ số đến đúng email người dùng nhập. |
| `VERIFY_REGISTER_OTP` | Client → Server | Đăng ký Bước 2: xác minh chính xác mã OTP, cấp `verificationToken` dùng 1 lần để qua bước đặt mật khẩu. |
| `REGISTER` | Client → Server | Đăng ký Bước 3: thiết lập `username`, `password` kèm `email` & `verificationToken` (hoặc `otpCode`) để tạo tài khoản. |
| `REQUEST_PASSWORD_RESET_OTP` | Client → Server | Quên mật khẩu Bước 1: kiểm tra email tài khoản và gửi mã OTP khôi phục 6 chữ số. |
| `VERIFY_PASSWORD_RESET_OTP` | Client → Server | Quên mật khẩu Bước 2: xác minh OTP khôi phục và cấp `resetToken` dùng 1 lần. |
| `RESET_PASSWORD` | Client → Server | Quên mật khẩu Bước 3: cập nhật `newPassword` (hash PBKDF2) với `email` & `resetToken`. |
| `LOGIN` | Client → Server | Đăng nhập bằng `username`, `password`; tự động ép đăng xuất thiết bị cũ đang đăng nhập cùng tài khoản (`SESSION_REPLACED`), trả về thông tin người dùng, vai trò, số dư ví, `unreadNotifications` và `replacedSessions`. |
| `LOGOUT` | Client → Server | Đăng xuất khỏi phiên làm việc hiện tại. |
| `GET_PROFILE` | Client → Server | Lấy hồ sơ cá nhân, vai trò, số dư ví, người theo dõi, danh sách sản phẩm đã đăng bán & số thông báo chưa đọc. |
| `UPDATE_PROFILE` | Client → Server | Cập nhật `displayName`, `email`, `phone`, `bio` của người dùng hiện tại. |
| `SWITCH_ROLE` | Client → Server | Chuyển đổi vai trò giữa `BIDDER` và `SELLER` (bảo toàn số dư ví; chặn nếu đang bị phong tỏa tiền đặt giá). |
| `GET_SELLER_PROFILE` | Client → Server | Lấy trang cá nhân của một Seller: thông tin, điểm uy tín, danh sách người theo dõi, trạng thái theo dõi và toàn bộ phiên đã đăng bán. |
| `FOLLOW_SELLER` | Client → Server | Theo dõi một Seller để nhận thông báo tức thời khi họ đăng sản phẩm mới. |
| `UNFOLLOW_SELLER` | Client → Server | Hủy theo dõi một Seller. |
| `GET_NOTIFICATIONS` | Client → Server | Lấy danh sách thông báo và số thông báo chưa đọc của người dùng hiện tại. |
| `MARK_NOTIFICATIONS_READ` | Client → Server | Đánh dấu toàn bộ thông báo của người dùng là đã đọc. |
| `GET_WALLET` | Client → Server | Lấy tổng số dư, số dư khả dụng, tiền đang phong tỏa và lịch sử giao dịch nạp/rút. |
| `DEPOSIT` | Client → Server | Nạp tiền vào ví, cập nhật CSDL + bộ nhớ và ghi sổ giao dịch (`TXN-...`, `DEPOSIT`). |
| `WITHDRAW` | Client → Server | Rút tiền từ ví (chặn rút vượt quá số dư khả dụng), ghi sổ giao dịch (`TXN-...`, `WITHDRAW`). |
| `GET_AUCTIONS` | Client → Server | Lấy toàn bộ danh sách phiên (kèm `sellerId`, `sellerUsername`) hoặc lọc theo `status`. |
| `GET_AUCTION_DETAIL` | Client → Server | Lấy chi tiết một phiên đấu giá kèm `bidHistory`. |
| `WATCH_AUCTION` | Client → Server | Đăng ký nhận cập nhật Realtime cho một `auctionId`. |
| `UNWATCH_AUCTION` | Client → Server | Hủy theo dõi cập nhật Realtime cho một `auctionId`. |
| `PLACE_BID` | Client → Server | Đặt giá thủ công (`auctionId`, `amount`, chỉ dành cho `BIDDER`); tự động kích hoạt Auto-Bid, Anti-sniping & lưu CSDL. |
| `AUTO_BID` | Client → Server | Đăng ký đấu giá tự động (`auctionId`, `maxBid`, `increment`, chỉ dành cho `BIDDER`). |
| `CREATE_AUCTION` | Client → Server | Gửi đơn đăng bán sản phẩm mới (chỉ dành cho `SELLER`) vào hàng đợi `pending_auctions` (trạng thái `PENDING`) chờ Admin xét duyệt và đẩy thông báo tới Admin. |
| `CANCEL_AUCTION` | Client → Server | Hủy phiên đấu giá, hoàn tiền tạm giữ và cập nhật trạng thái trong CSDL. |
| `ADMIN_GET_PENDING_AUCTIONS` | Client → Server | *(Chỉ Admin)* Lấy danh sách các đơn đăng bán sản phẩm đang chờ duyệt trong hàng đợi `pending_auctions`. |
| `ADMIN_APPROVE_AUCTION` | Client → Server | *(Chỉ Admin)* Phê duyệt đơn chờ duyệt: tạo `Auction` qua `ItemFactory`, đăng lên sàn, phát `STATUS_UPDATE` (`AUCTION_CREATED`), thông báo cho Seller và toàn bộ người theo dõi Seller. |
| `ADMIN_REJECT_AUCTION` | Client → Server | *(Chỉ Admin)* Từ chối đơn chờ duyệt kèm lý do và gửi thông báo realtime cho Seller. |
| `ADMIN_GET_USERS` | Client → Server | *(Chỉ Admin)* Lấy danh sách toàn bộ tài khoản (vai trò, số dư ví, trạng thái khóa, số cảnh báo hiệu lực trong 7 ngày, hạn cảnh báo & lý do gần nhất). |
| `ADMIN_WARN_USER` | Client → Server | *(Chỉ Admin)* Gửi cảnh báo vi phạm hiệu lực **7 ngày (1 tuần)** tới Seller/Bidder (ghi rõ tái phạm lần 2 sẽ xóa vĩnh viễn); nếu đang có cảnh báo hiệu lực, tự động **xóa vĩnh viễn tài khoản** và ngắt kết nối tức thời. |
| `ADMIN_CLEAR_WARNINGS` | Client → Server | *(Chỉ Admin)* Gỡ bỏ toàn bộ cảnh báo vi phạm của người dùng, đưa trạng thái về `0/2` và gửi thông báo realtime `WARNING_CLEARED`. |
| `ADMIN_DELETE_USER` | Client → Server | *(Chỉ Admin)* Xóa vĩnh viễn tài khoản người dùng (bảo vệ không cho xóa Admin), gửi thông báo `ACCOUNT_DELETED` và đá khỏi phiên đang đăng nhập. |
| `ADMIN_DELETE_AUCTION` | Client → Server | *(Chỉ Admin)* Xóa phiên đấu giá khỏi sàn: tự động hủy phiên để hoàn trả tiền cọc đang phong tỏa (`heldBalance`) cho Bidder, xóa khỏi CSDL, báo cho Seller và broadcast `STATUS_UPDATE` (`AUCTION_DELETED`). |
| `BID_UPDATE` | Server → Client | Realtime Push khi có lượt đặt giá mới (kèm `timeExtended`, `newEndTime`, `transaction`). |
| `STATUS_UPDATE` | Server → Client | Realtime Push khi phiên đổi trạng thái, có phiên mới được Admin duyệt mở bán (`AUCTION_CREATED`) hoặc bị Admin xóa (`AUCTION_DELETED`). |
| `NOTIFY_UPDATE` | Server → Client | Realtime Push thông báo trực tiếp tới người dùng: sản phẩm mới từ Seller theo dõi, đơn chờ duyệt mới cho Admin (`PENDING_AUCTION_SUBMITTED`), kết quả duyệt/từ chối, cảnh báo 7 ngày (`ADMIN_WARNING`), gỡ cảnh báo (`WARNING_CLEARED`), xóa tài khoản (`ACCOUNT_DELETED`) hoặc ép đăng xuất khi có thiết bị khác đăng nhập (`SESSION_REPLACED`). |
| `ERROR` | Server → Client | Phản hồi lỗi khi bản tin thiếu `action` hoặc dữ liệu không hợp lệ (luôn giữ nguyên `requestId`). |

Ví dụ bản tin `PLACE_BID` (Client → Server):

```json
{"requestId":"REQ-A1B2C3D4","action":"PLACE_BID","userId":"BIDDER-01","auctionId":"AUC-001","timestamp":"2026-11-27T09:20:00","payload":{"amount":15500000.0}}
```

---

## 7. Hướng dẫn cài đặt & Chạy ứng dụng

**Yêu cầu môi trường:** **JDK 17+** (khuyến nghị JDK 17 hoặc JDK 21) và các thư viện đã được tải trong Maven cache (`~/.m2/repository`, hoặc có Maven để tự tải).

### Bước 1: Cấu hình SMTP gửi email OTP (trên máy chạy Server)

1. Sao chép file mẫu `mail.properties.example` thành `mail.properties` (cùng thư mục gốc dự án hoặc `~/.bidion/mail.properties`; file `mail.properties` đã nằm trong `.gitignore`):
   ```properties
   smtp.host=smtp.gmail.com
   smtp.port=587
   smtp.user=your-email@gmail.com
   smtp.password=your-16-char-app-password
   smtp.from=your-email@gmail.com
   smtp.ssl=false
   ```
   *(Nếu dùng Gmail: bật Xác minh 2 bước và tạo **App Password 16 ký tự** tại `myaccount.google.com/apppasswords`. Hộp thư này là hộp thư gửi của Server để phát mã OTP tới email cá nhân của mọi người dùng đăng ký/khôi phục mật khẩu.)*
2. Khi triển khai Server trên Cloud (Railway/Render), thiết lập các biến môi trường:
   `AUCTION_SMTP_HOST`, `AUCTION_SMTP_PORT`, `AUCTION_SMTP_USER`, `AUCTION_SMTP_PASSWORD`, `AUCTION_SMTP_FROM`.

### Bước 2: Chạy Client kết nối trực tiếp Server công khai bằng `run.ps1` (khuyến nghị trên Windows)

Hệ thống đã **loại bỏ chế độ server cục bộ mặc định** và hợp nhất kết nối vào **1 máy chủ công khai duy nhất** (cấu hình trong `auction-server.properties`, mặc định `mainline.proxy.rlwy.net:55437`). Mở PowerShell tại thư mục `ltnc-btl/`:

- **Chạy Client (kết nối thẳng Server công khai — không cần chạy Server trên máy cá nhân):**

```powershell
# Chạy Client kết nối trực tiếp Server công khai trong auction-server.properties
powershell -ExecutionPolicy Bypass -File .\run.ps1 -Mode Client

# (Tùy chọn) Trỏ Client sang một địa chỉ Server công khai khác
powershell -ExecutionPolicy Bypass -File .\run.ps1 -Mode Client -Server <public-host>:<port>
```

- **Chạy Server ở chế độ công khai (`--public`, nếu muốn tự host 1 máy chủ công khai qua Pinggy SSH Tunnel hoặc deploy Docker/Railway):**

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 -Mode Server -Public
```

- **Chạy chế độ Demo / Preview:**

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 Demo
powershell -ExecutionPolicy Bypass -File .\run.ps1 Preview
```

### Cách 2: Chạy bằng Maven

```bash
# Chạy JavaFX Client
mvn javafx:run

# Chạy Client ở chế độ Demo hoặc Preview
mvn javafx:run "-Djavafx.args=--demo"
mvn javafx:run "-Djavafx.args=--preview"
```

### Lưu ý về dữ liệu, Cloud Server & tài khoản Admin mặc định

- **Chạy chung trên 1 Server công khai duy nhất (Railway Cloud Deployment):** Toàn bộ Client kết nối trực tiếp đến `auction-server.properties` (`mainline.proxy.rlwy.net:55437`). Sau khi merge code mới vào nhánh `main`, hãy đảm bảo dịch vụ trên Railway đã **Redeploy** bản build mới nhất từ `Dockerfile` (cùng các biến môi trường `AUCTION_SMTP_*`) để toàn bộ tính năng Admin, OTP và ép đăng xuất đa thiết bị đồng bộ 100%.
- **Tài khoản Admin mặc định:** Server tự động khởi tạo sẵn tài khoản Quản trị viên **`BIDION`** (mật khẩu **`123`**) khi khởi động để duyệt hàng đợi sản phẩm và kiểm duyệt người dùng/phiên đấu giá.
- **Dữ liệu bền vững & Cloud DB:** Hệ thống ưu tiên kết nối Cloud PostgreSQL/MySQL nếu có `AUCTION_DB_URL` hoặc file cục bộ `db.properties` (xem mẫu `db.properties.example`). Nếu không, dữ liệu được lưu cố định ngoài thư mục Git tại `C:\Users\<TenUser>\.bidion\auction.db`, nên commit/pull/clone mới sẽ không mất dữ liệu.
- **Lỗi JavaFX trong IDE:** Nếu bấm Run trực tiếp `ClientApplication.java` bị báo `Error: JavaFX runtime components are missing`, hãy chạy bằng `.\run.ps1 Client`, Maven `javafx:run`, hoặc thêm `--module-path` + `--add-modules javafx.controls,javafx.fxml` vào Run Configuration.

---

## 8. Kịch bản kiểm thử luồng nghiệp vụ

1. **Đăng ký 3 bước OTP & Quên mật khẩu 3 bước OTP:**
   - Mở Client → **Tạo tài khoản** → nhập Email thật (Bước 1) → nhập chính xác mã OTP 6 chữ số từ hộp thư (Bước 2) → thiết lập Tên đăng nhập & Mật khẩu (Bước 3) → đăng nhập.
   - Thử bấm **Quên mật khẩu?** tại màn hình đăng nhập → nhập email tài khoản → xác minh OTP → đặt mật khẩu mới và đăng nhập lại bằng mật khẩu mới.
2. **Quản lý Ví tiền Nạp / Rút & Bảng lịch sử 3 cột:**
   - Sau khi đăng nhập, bấm nút **Ví · Nạp/Rút** trên thanh điều hướng → thử nạp tiền (`+... VNĐ` xanh lá) và rút tiền (`-... VNĐ` đỏ) → kiểm tra 3 cột (`Mã giao dịch`, `Biến động số tiền`, `Số dư sau giao dịch`) và cơ chế chặn rút vượt số dư khả dụng khi đang đặt giá.
3. **Chuyển đổi vai trò `BIDDER ↔ SELLER`, Hàng đợi duyệt Admin, Trang cá nhân Seller & Thông báo tức thời:**
   - Mở 3 phiên Client (Seller, Bidder, Admin `BIDION` / `123`):
     - Tài khoản Seller bấm **+ Đăng bán sản phẩm** (mở ngay trong cùng 1 cửa sổ) → gửi sản phẩm → xác nhận sản phẩm **chưa xuất hiện trên sàn** mà vào hàng đợi Admin.
     - Tài khoản Admin mở **Quản trị Admin** (ngay trong cùng 1 cửa sổ) → tab **Hàng đợi duyệt sản phẩm** → bấm **✓ Duyệt mở bán** → sản phẩm lập tức hiện trên sàn và Bidder đang theo dõi Seller nhận thông báo tức thời tại nút **Thông báo**.
4. **Kiểm duyệt Admin — Cảnh báo 7 ngày, Gỡ cảnh báo, Xóa phiên hoàn cọc & Xóa tài khoản:**
   - Tại tab **Người dùng & Cảnh báo**: gửi cảnh báo lần 1 tới một Seller/Bidder → kiểm tra banner & thông báo ghi rõ thời hạn **1 tuần** và cảnh báo tái phạm lần 2 bị **XÓA VĨNH VIỄN**.
   - Bấm **✓ Gỡ cảnh báo** → xác nhận số cảnh báo quay về `0/2` và người dùng nhận thông báo đã gỡ. Thử cảnh báo lại 2 lần liên tiếp trong hạn 7 ngày → lần 2 tự động xóa vĩnh viễn tài khoản và đá ra màn hình đăng nhập.
   - Tại tab **Quản lý phiên đấu giá**: xóa một phiên đang có Bidder đặt giá → xác nhận phiên biến mất realtime khỏi sàn của mọi Client và tiền cọc (`heldBalance`) của Bidder được giải phóng hoàn toàn.
5. **Ép đăng xuất khi có 2 thiết bị cùng đăng nhập 1 tài khoản (`SESSION_REPLACED`):**
   - Đăng nhập tài khoản bất kỳ trên thiết bị/cửa sổ 1 → mở thiết bị/cửa sổ 2 đăng nhập cùng tài khoản đó → thiết bị 1 lập tức bị đăng xuất tự động về màn hình đăng nhập kèm thông báo đỏ ghi rõ tài khoản vừa đăng nhập ở thiết bị khác, trong khi thiết bị 2 tiếp tục sử dụng bình thường.

---

## 9. Kiểm thử tự động (Automated Testing)

Hệ thống sử dụng **JUnit 5 (`junit-jupiter 5.10.0`)** và GitHub Actions CI ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)):

| Bộ kiểm thử | Số test | Phạm vi kiểm chứng |
| :--- | :---: | :--- |
| [`AuctionConcurrencyTest`](src/test/java/com/auction/server/AuctionConcurrencyTest.java) | 12 | Đa hình OOP & `ItemFactory`, State Machine (`OPEN → RUNNING → FINISHED → PAID / CANCELED`), 50 luồng đặt cùng mức giá, 100 luồng cạnh tranh, Anti-sniping, Auto-Bid `PriorityQueue` & fallback khi hết số dư, Escrow Hold đa phiên, 80-thread stress test đa phiên, `AuctionSnapshot`, chặn `NaN`/`Infinity` và cô lập lỗi Lifecycle Monitor. |
| [`SharedServerConnectivityTest`](src/test/java/com/auction/server/SharedServerConnectivityTest.java) | 9 | Parse `ServerEndpoint`, trích xuất URL Pinggy/ngrok từ log tunnel, UDP LAN Discovery & khử trùng lặp card mạng ảo, `GlobalServerRegistry` (ONLINE/OFFLINE), gộp 3 nguồn Server, `HostedServerManager` và đồng bộ realtime giữa 2 Client chung 1 Server (qua hàng đợi duyệt Admin). |
| [`AccountWalletSocialTest`](src/test/java/com/auction/server/AccountWalletSocialTest.java) | 10 | Đăng ký 3 bước Email → OTP → Mật khẩu (kể cả 5 người dùng song song), hồ sơ & chuyển vai trò `BIDDER ↔ SELLER`, Seller Profile + theo dõi + `NOTIFY_UPDATE` tức thời, Ví Nạp/Rút 3 cột & Escrow Hold, Quên mật khẩu 3 bước OTP, Hàng đợi duyệt Admin (`BIDION/123`), Cảnh báo 7 ngày (lần 2 xóa vĩnh viễn) & xóa tài khoản trực tiếp, Gỡ cảnh báo reset mốc vi phạm, Xóa phiên đấu giá giải phóng tiền cọc + broadcast `AUCTION_DELETED`, và Ép đăng xuất thiết bị cũ khi 2 thiết bị cùng đăng nhập 1 tài khoản (`SESSION_REPLACED`). |
| [`PersistenceDAOTest`](src/test/java/com/auction/server/PersistenceDAOTest.java) | 6 | CRUD & đa hình `ItemDAO`, `AuctionDAO`, `BidDAO`, hỗ trợ đa hệ CSDL SQLite/PostgreSQL/MySQL, kiểm chứng `UserDAO.save()` không kích hoạt `ON DELETE CASCADE`, tự động gộp DB cũ và khôi phục nguyên vẹn sau khởi động lại Server. |
| [`AuthenticationFlowTest`](src/test/java/com/auction/client/AuthenticationFlowTest.java) | 6 | Đăng ký xác minh OTP email bắt buộc (chặn thiếu/sai OTP), đăng nhập bền vững qua khởi động lại Server & SQLite, chặn trùng tài khoản, validate đầu vào, khóa tài khoản bởi Admin, chặn bỏ qua đăng nhập hoặc đặt giá sau `LOGOUT`. |
| [`SocketNetworkAndAlgorithmTest`](src/test/java/com/auction/server/SocketNetworkAndAlgorithmTest.java) | 5 | Serialize/Deserialize JSON 1 dòng, điều phối `ClientHandler` (`LOGIN`, `PLACE_BID`, `AUTO_BID`, bắt lỗi), End-to-End `AuctionServer` & Realtime Broadcast, giữ nguyên `requestId` khi nhận action không hỗ trợ và xử lý timeout/ERROR sạch từ server cũ. |
| [`AuctionRoomServiceTest`](src/test/java/com/auction/client/AuctionRoomServiceTest.java) | 4 | Kết nối phòng đấu giá trực tiếp, đồng bộ `WATCH_AUCTION`, gửi `PLACE_BID` và nhận `BID_UPDATE` / `STATUS_UPDATE` thời gian thực. |
| [`AuctionListServiceTest`](src/test/java/com/auction/client/AuctionListServiceTest.java) | 3 | Tải danh sách phiên từ `AuctionServer` thật, xử lý danh sách rỗng và thử lại sau lỗi kết nối. |
| [`SkinCatalogTest`](src/test/java/com/auction/client/SkinCatalogTest.java) | 3 | Nạp `skin-catalog.json`, tìm kiếm theo tên/nhóm và kiểm tra đường dẫn ảnh tài nguyên. |
| [`AuctionRoomCountdownTest`](src/test/java/com/auction/client/AuctionRoomCountdownTest.java) | 2 | Tính toán thời gian đếm ngược chính xác theo `AuctionRoomSnapshot`. |

Chạy toàn bộ **60 Unit/Integration Test** bằng Maven:

```bash
mvn -B clean test
```

---

## Quy định làm việc nhóm

Tất cả thành viên trong nhóm vui lòng tuân thủ quy trình nhánh, Conventional Commits và Pull Request tại **[CONTRIBUTING.md](CONTRIBUTING.md)**.
