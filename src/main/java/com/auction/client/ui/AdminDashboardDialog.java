package com.auction.client.ui;

import com.auction.client.service.AccountClientService;
import com.auction.client.service.AccountClientService.AdminAuctionItem;
import com.auction.client.service.AccountClientService.AdminUserItem;
import com.auction.client.service.AccountClientService.AdminWarnResult;
import com.auction.client.service.AccountClientService.PendingAuctionItem;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.auction.client.ui.AuctionTheme.label;

/**
 * AdminDashboardDialog: Trung tâm quản trị Admin nhúng trực tiếp trong cửa sổ chính (không bật cửa sổ mới,
 * mọi thao tác từ chối / cảnh báo 7 ngày / xóa vĩnh viễn đều xác nhận gọn ngay trong thẻ).
 */
public final class AdminDashboardDialog {

    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private AdminDashboardDialog() {
    }

    public static EmbeddedView createEmbeddedView(AccountClientService service,
                                                  Runnable onMarketplaceChanged,
                                                  Runnable onBack) {
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Auction-Admin-Dashboard");
            t.setDaemon(true);
            return t;
        });

        Label statusLabel = new Label("Đang tải dữ liệu quản trị…");
        statusLabel.getStyleClass().add("message");
        statusLabel.setWrapText(true);

        VBox queueListBox = new VBox(10);
        queueListBox.setPadding(new Insets(14));
        ScrollPane queueScroll = new ScrollPane(queueListBox);
        queueScroll.setFitToWidth(true);
        queueScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        VBox usersListBox = new VBox(10);
        usersListBox.setPadding(new Insets(14));
        ScrollPane usersScroll = new ScrollPane(usersListBox);
        usersScroll.setFitToWidth(true);
        usersScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        VBox auctionsListBox = new VBox(10);
        auctionsListBox.setPadding(new Insets(14));
        ScrollPane auctionsScroll = new ScrollPane(auctionsListBox);
        auctionsScroll.setFitToWidth(true);
        auctionsScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        Tab queueTab = new Tab("Hàng đợi duyệt sản phẩm (0)", queueScroll);
        Tab auctionsTab = new Tab("Quản lý phiên đấu giá (0)", auctionsScroll);
        Tab usersTab = new Tab("Người dùng & Cảnh báo (0)", usersScroll);
        TabPane tabs = new TabPane(queueTab, auctionsTab, usersTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);

        final Runnable[] reloadAll = new Runnable[1];

        reloadAll[0] = () -> {
            setStatus(statusLabel, "Đang đồng bộ hàng đợi, phiên đấu giá và danh sách tài khoản…", true);
            Task<AdminPayload> task = new Task<>() {
                @Override
                protected AdminPayload call() throws Exception {
                    List<PendingAuctionItem> pending = List.of();
                    List<AdminAuctionItem> auctions = List.of();
                    List<AdminUserItem> users = List.of();
                    List<String> errors = new ArrayList<>();

                    try {
                        pending = service.getPendingAuctions();
                    } catch (Exception ex) {
                        errors.add("Hàng đợi duyệt (" + safeErr(ex) + ")");
                    }
                    try {
                        auctions = service.getAllAuctionsForAdmin();
                    } catch (Exception ex) {
                        errors.add("Phiên đấu giá (" + safeErr(ex) + ")");
                    }
                    try {
                        users = service.getAdminUsers();
                    } catch (Exception ex) {
                        errors.add("Người dùng (" + safeErr(ex) + ")");
                    }

                    if (errors.size() == 3) {
                        throw new IOException(String.join("; ", errors));
                    }
                    return new AdminPayload(pending, auctions, users, errors);
                }
            };
            task.setOnSucceeded(ev -> {
                AdminPayload payload = task.getValue();
                renderPendingQueue(queueListBox, queueTab, payload.pending(), service, executor,
                        statusLabel, reloadAll[0], onMarketplaceChanged);
                renderAuctions(auctionsListBox, auctionsTab, payload.auctions(), service, executor,
                        statusLabel, reloadAll[0], onMarketplaceChanged);
                renderUsers(usersListBox, usersTab, payload.users(), service, executor,
                        statusLabel, reloadAll[0]);
                if (payload.sectionErrors().isEmpty()) {
                    setStatus(statusLabel,
                            "Đã cập nhật: " + payload.pending().size() + " đơn chờ duyệt · "
                                    + payload.auctions().size() + " phiên đấu giá · "
                                    + payload.users().stream().filter(u -> !"ADMIN".equalsIgnoreCase(u.role())).count()
                                    + " tài khoản người dùng.",
                            true);
                } else {
                    setStatus(statusLabel,
                            "Đã tải một phần dữ liệu Admin. Mục gặp lỗi: " + String.join(" | ", payload.sectionErrors()),
                            false);
                }
            });
            task.setOnFailed(ev -> {
                String rawMsg = task.getException() != null && task.getException().getMessage() != null
                        ? task.getException().getMessage() : "Lỗi kết nối máy chủ.";
                if (rawMsg.contains("ADMIN_") || rawMsg.contains("không được hỗ trợ")) {
                    setStatus(statusLabel,
                            "Server công khai hiện đang chạy phiên bản cũ chưa cập nhật API Quản trị (" + rawMsg
                                    + "). Vui lòng Redeploy dịch vụ trên Railway từ nhánh main mới nhất để đồng bộ toàn bộ chức năng Admin.",
                            false);
                } else {
                    setStatus(statusLabel, "Không thể tải dữ liệu Admin: " + rawMsg, false);
                }
            });
            executor.execute(task);
        };

        Button refreshBtn = new Button("Làm mới");
        refreshBtn.getStyleClass().add("secondary-button");
        refreshBtn.setOnAction(e -> reloadAll[0].run());

        VBox card = new VBox(12,
                EmbeddedView.backHeader("← Quay lại sàn đấu giá", onBack, refreshBtn),
                label("QUẢN TRỊ HỆ THỐNG BIDION", "eyebrow"),
                label("Kiểm duyệt đơn bán & Quản lý vi phạm", "card-title"),
                tabs,
                statusLabel);
        card.setPadding(new Insets(22));
        card.getStyleClass().add("auth-card");

        reloadAll[0].run();
        return new EmbeddedView(EmbeddedView.wrapFullHeightPage(card, 1080), executor::shutdownNow);
    }

    private static void renderPendingQueue(VBox container,
                                           Tab tab,
                                           List<PendingAuctionItem> items,
                                           AccountClientService service,
                                           ExecutorService executor,
                                           Label statusLabel,
                                           Runnable reloadAll,
                                           Runnable onMarketplaceChanged) {
        tab.setText("Hàng đợi duyệt sản phẩm (" + items.size() + ")");
        container.getChildren().clear();
        if (items.isEmpty()) {
            container.getChildren().add(label("Hiện không có sản phẩm nào đang chờ duyệt.", "muted"));
            return;
        }
        for (PendingAuctionItem item : items) {
            Label title = label(item.title(), "field-caption");
            Label meta = label(
                    "Người bán: @" + item.sellerUsername()
                            + "  ·  Danh mục: " + item.category()
                            + "  ·  Khởi điểm: " + WalletDialog.formatVnd(item.startingPrice())
                            + "  ·  Bước giá: " + WalletDialog.formatVnd(item.minIncrement())
                            + "  ·  " + item.durationMinutes() + " phút",
                    "muted");
            meta.setWrapText(true);
            Label desc = label(item.description().isBlank() ? "(Không có mô tả chi tiết)" : item.description(), "form-hint");
            desc.setWrapText(true);
            Label time = label("Mã chờ duyệt: " + item.pendingId() + "  ·  Gửi lúc: " + formatDateTime(item.createdAt()), "muted");

            VBox info = new VBox(4, title, meta, desc, time);
            HBox.setHgrow(info, Priority.ALWAYS);

            // Thanh nhập lý do từ chối ngay trong thẻ (không bật popup mới)
            TextField rejectReasonField = new TextField("Nội dung sản phẩm chưa đạt tiêu chuẩn kiểm duyệt.");
            HBox.setHgrow(rejectReasonField, Priority.ALWAYS);
            Button confirmRejectBtn = new Button("Xác nhận từ chối");
            confirmRejectBtn.getStyleClass().add("danger-button");
            Button cancelRejectBtn = new Button("Hủy");
            cancelRejectBtn.getStyleClass().add("ghost-button");
            HBox rejectBar = new HBox(8, rejectReasonField, confirmRejectBtn, cancelRejectBtn);
            rejectBar.setAlignment(Pos.CENTER_LEFT);
            rejectBar.setVisible(false);
            rejectBar.setManaged(false);

            Button approveBtn = new Button("✓ Duyệt mở bán");
            approveBtn.getStyleClass().add("primary-button");
            Button rejectBtn = new Button("✕ Từ chối");
            rejectBtn.getStyleClass().add("danger-button");

            approveBtn.setOnAction(e -> {
                approveBtn.setDisable(true);
                rejectBtn.setDisable(true);
                setStatus(statusLabel, "Đang phê duyệt sản phẩm \"" + item.title() + "\"…", true);
                Task<String> task = new Task<>() {
                    @Override
                    protected String call() throws Exception {
                        return service.approvePendingAuction(item.pendingId());
                    }
                };
                task.setOnSucceeded(ev -> {
                    setStatus(statusLabel, task.getValue(), true);
                    if (onMarketplaceChanged != null) {
                        onMarketplaceChanged.run();
                    }
                    reloadAll.run();
                });
                task.setOnFailed(ev -> {
                    approveBtn.setDisable(false);
                    rejectBtn.setDisable(false);
                    setStatus(statusLabel, "Duyệt thất bại: " + task.getException().getMessage(), false);
                });
                executor.execute(task);
            });

            rejectBtn.setOnAction(e -> {
                boolean next = !rejectBar.isVisible();
                rejectBar.setVisible(next);
                rejectBar.setManaged(next);
                if (next) {
                    rejectReasonField.requestFocus();
                }
            });
            cancelRejectBtn.setOnAction(e -> {
                rejectBar.setVisible(false);
                rejectBar.setManaged(false);
            });
            confirmRejectBtn.setOnAction(e -> {
                confirmRejectBtn.setDisable(true);
                approveBtn.setDisable(true);
                Task<String> task = new Task<>() {
                    @Override
                    protected String call() throws Exception {
                        return service.rejectPendingAuction(item.pendingId(), rejectReasonField.getText().trim());
                    }
                };
                task.setOnSucceeded(ev -> {
                    setStatus(statusLabel, task.getValue(), true);
                    reloadAll.run();
                });
                task.setOnFailed(ev -> {
                    confirmRejectBtn.setDisable(false);
                    approveBtn.setDisable(false);
                    setStatus(statusLabel, "Từ chối thất bại: " + task.getException().getMessage(), false);
                });
                executor.execute(task);
            });

            VBox actions = new VBox(8, approveBtn, rejectBtn);
            actions.setAlignment(Pos.CENTER_RIGHT);
            approveBtn.setMaxWidth(Double.MAX_VALUE);
            rejectBtn.setMaxWidth(Double.MAX_VALUE);

            HBox mainRow = new HBox(14, info, actions);
            mainRow.setAlignment(Pos.CENTER_LEFT);

            VBox card = new VBox(10, mainRow, rejectBar);
            card.getStyleClass().add("notif-card");
            container.getChildren().add(card);
        }
    }

    private static void renderUsers(VBox container,
                                    Tab tab,
                                    List<AdminUserItem> allUsers,
                                    AccountClientService service,
                                    ExecutorService executor,
                                    Label statusLabel,
                                    Runnable reloadAll) {
        List<AdminUserItem> nonAdmins = allUsers.stream()
                .filter(u -> !"ADMIN".equalsIgnoreCase(u.role()))
                .toList();
        tab.setText("Người dùng & Cảnh báo (" + nonAdmins.size() + ")");
        container.getChildren().clear();
        if (nonAdmins.isEmpty()) {
            container.getChildren().add(label("Chưa có tài khoản Bidder hoặc Seller nào trong hệ thống.", "muted"));
            return;
        }
        for (AdminUserItem user : nonAdmins) {
            boolean isSeller = "SELLER".equalsIgnoreCase(user.role());
            Label roleTag = new Label(isSeller ? "SELLER" : "BIDDER");
            roleTag.getStyleClass().addAll("role-tag", isSeller ? "role-tag-seller" : "role-tag-bidder");

            HBox titleRow = new HBox(8, label(user.displayName() + "  (@" + user.username() + ")", "field-caption"), roleTag);
            titleRow.setAlignment(Pos.CENTER_LEFT);

            Label meta = label("Email: " + user.email() + "  ·  Số dư ví: " + WalletDialog.formatVnd(user.balance()), "muted");

            Label warnStatus;
            if (user.activeWarnings() > 0) {
                warnStatus = new Label("⚠ Đang chịu cảnh báo 1/2 (Hạn đến " + formatDateTime(user.warningExpiresAt())
                        + ") · Lý do: " + user.latestWarningReason() + " · Vi phạm lần 2 sẽ XÓA VĨNH VIỄN!");
                warnStatus.getStyleClass().add("warning-pill");
                warnStatus.setWrapText(true);
            } else {
                warnStatus = label("Trạng thái: Không có cảnh báo trong 7 ngày gần nhất (0/2)", "form-hint");
            }

            VBox info = new VBox(4, titleRow, meta, warnStatus);
            HBox.setHgrow(info, Priority.ALWAYS);

            // Thanh nhập cảnh báo ngay trong thẻ (không mở cửa sổ mới)
            TextField warnReasonField = new TextField();
            warnReasonField.setPromptText(user.activeWarnings() > 0
                    ? "Nhập lý do vi phạm lần 2 (sẽ XÓA TÀI KHOẢN VĨNH VIỄN)…"
                    : "Nhập lý do cảnh báo (thời hạn 7 ngày; lần 2 xóa vĩnh viễn)…");
            HBox.setHgrow(warnReasonField, Priority.ALWAYS);
            Button sendWarnBtn = new Button(user.activeWarnings() > 0 ? "Xác nhận XÓA (Lần 2)" : "Gửi cảnh báo");
            sendWarnBtn.getStyleClass().add(user.activeWarnings() > 0 ? "danger-button" : "primary-button");
            Button cancelWarnBtn = new Button("Hủy");
            cancelWarnBtn.getStyleClass().add("ghost-button");
            HBox warnBar = new HBox(8, warnReasonField, sendWarnBtn, cancelWarnBtn);
            warnBar.setAlignment(Pos.CENTER_LEFT);
            warnBar.setVisible(false);
            warnBar.setManaged(false);

            // Thanh xác nhận xóa tài khoản ngay trong thẻ (không mở cửa sổ mới)
            Label delConfirmText = label("Xác nhận XÓA VĨNH VIỄN @" + user.username() + "?", "message-error");
            Region delSpacer = new Region();
            HBox.setHgrow(delSpacer, Priority.ALWAYS);
            Button confirmDelBtn = new Button("Xóa vĩnh viễn");
            confirmDelBtn.getStyleClass().add("danger-button");
            Button cancelDelBtn = new Button("Hủy");
            cancelDelBtn.getStyleClass().add("ghost-button");
            HBox deleteBar = new HBox(8, delConfirmText, delSpacer, confirmDelBtn, cancelDelBtn);
            deleteBar.setAlignment(Pos.CENTER_LEFT);
            deleteBar.setVisible(false);
            deleteBar.setManaged(false);

            Button warnBtn = new Button(user.activeWarnings() > 0 ? "⚠ Cảnh báo lần 2 (Xóa TK)" : "⚠ Cảnh báo (7 ngày)");
            warnBtn.getStyleClass().add("secondary-button");
            Button deleteBtn = new Button("Xóa tài khoản");
            deleteBtn.getStyleClass().add("danger-button");

            warnBtn.setOnAction(e -> {
                deleteBar.setVisible(false);
                deleteBar.setManaged(false);
                boolean next = !warnBar.isVisible();
                warnBar.setVisible(next);
                warnBar.setManaged(next);
                if (next) {
                    warnReasonField.requestFocus();
                }
            });
            cancelWarnBtn.setOnAction(e -> {
                warnBar.setVisible(false);
                warnBar.setManaged(false);
            });
            sendWarnBtn.setOnAction(e -> {
                String reason = warnReasonField.getText().trim();
                if (reason.isEmpty()) {
                    setStatus(statusLabel, "Vui lòng nhập lý do cảnh báo trước khi gửi.", false);
                    warnReasonField.requestFocus();
                    return;
                }
                sendWarnBtn.setDisable(true);
                Task<AdminWarnResult> task = new Task<>() {
                    @Override
                    protected AdminWarnResult call() throws Exception {
                        return service.warnUser(user.userId(), reason);
                    }
                };
                task.setOnSucceeded(ev -> {
                    setStatus(statusLabel, task.getValue().message(), true);
                    reloadAll.run();
                });
                task.setOnFailed(ev -> {
                    sendWarnBtn.setDisable(false);
                    setStatus(statusLabel, "Cảnh báo thất bại: " + task.getException().getMessage(), false);
                });
                executor.execute(task);
            });

            deleteBtn.setOnAction(e -> {
                warnBar.setVisible(false);
                warnBar.setManaged(false);
                boolean next = !deleteBar.isVisible();
                deleteBar.setVisible(next);
                deleteBar.setManaged(next);
            });
            cancelDelBtn.setOnAction(e -> {
                deleteBar.setVisible(false);
                deleteBar.setManaged(false);
            });
            confirmDelBtn.setOnAction(e -> {
                confirmDelBtn.setDisable(true);
                Task<String> task = new Task<>() {
                    @Override
                    protected String call() throws Exception {
                        return service.deleteUser(user.userId(), "Quản trị viên xóa tài khoản trực tiếp.");
                    }
                };
                task.setOnSucceeded(ev -> {
                    setStatus(statusLabel, task.getValue(), true);
                    reloadAll.run();
                });
                task.setOnFailed(ev -> {
                    confirmDelBtn.setDisable(false);
                    setStatus(statusLabel, "Xóa thất bại: " + task.getException().getMessage(), false);
                });
                executor.execute(task);
            });

            VBox actions = new VBox(8, warnBtn);
            if (user.activeWarnings() > 0) {
                Button clearWarnBtn = new Button("✓ Gỡ cảnh báo");
                clearWarnBtn.getStyleClass().add("ghost-button");
                clearWarnBtn.setMaxWidth(Double.MAX_VALUE);
                clearWarnBtn.setOnAction(e -> {
                    clearWarnBtn.setDisable(true);
                    setStatus(statusLabel, "Đang gỡ bỏ cảnh báo cho @" + user.username() + "…", true);
                    Task<String> task = new Task<>() {
                        @Override
                        protected String call() throws Exception {
                            return service.clearUserWarnings(user.userId());
                        }
                    };
                    task.setOnSucceeded(ev -> {
                        setStatus(statusLabel, task.getValue(), true);
                        reloadAll.run();
                    });
                    task.setOnFailed(ev -> {
                        clearWarnBtn.setDisable(false);
                        setStatus(statusLabel, "Gỡ cảnh báo thất bại: " + task.getException().getMessage(), false);
                    });
                    executor.execute(task);
                });
                actions.getChildren().add(clearWarnBtn);
            }
            actions.getChildren().add(deleteBtn);
            actions.setAlignment(Pos.CENTER_RIGHT);
            warnBtn.setMaxWidth(Double.MAX_VALUE);
            deleteBtn.setMaxWidth(Double.MAX_VALUE);

            HBox mainRow = new HBox(14, info, actions);
            mainRow.setAlignment(Pos.CENTER_LEFT);

            VBox card = new VBox(10, mainRow, warnBar, deleteBar);
            card.getStyleClass().add("notif-card");
            container.getChildren().add(card);
        }
    }

    private static void renderAuctions(VBox container,
                                       Tab tab,
                                       List<AdminAuctionItem> auctions,
                                       AccountClientService service,
                                       ExecutorService executor,
                                       Label statusLabel,
                                       Runnable reloadAll,
                                       Runnable onMarketplaceChanged) {
        tab.setText("Quản lý phiên đấu giá (" + auctions.size() + ")");
        container.getChildren().clear();
        if (auctions.isEmpty()) {
            container.getChildren().add(label("Hiện chưa có phiên đấu giá nào trên sàn.", "muted"));
            return;
        }
        for (AdminAuctionItem auction : auctions) {
            Label title = label(auction.title(), "field-caption");
            Label meta = label(
                    "Mã phiên: " + auction.auctionId()
                            + "  ·  Người bán: @" + auction.sellerUsername()
                            + "  ·  Giá hiện tại: " + WalletDialog.formatVnd(auction.currentPrice())
                            + "  ·  Trạng thái: " + auction.status(),
                    "muted");
            meta.setWrapText(true);

            VBox info = new VBox(4, title, meta);
            HBox.setHgrow(info, Priority.ALWAYS);

            // Thanh xác nhận xóa phiên ngay trong thẻ (không bật cửa sổ mới)
            TextField reasonField = new TextField("Quản trị viên gỡ bỏ phiên đấu giá vi phạm / không hợp lệ.");
            HBox.setHgrow(reasonField, Priority.ALWAYS);
            Button confirmDeleteBtn = new Button("Xác nhận xóa phiên");
            confirmDeleteBtn.getStyleClass().add("danger-button");
            Button cancelDeleteBtn = new Button("Hủy");
            cancelDeleteBtn.getStyleClass().add("ghost-button");
            HBox deleteBar = new HBox(8, reasonField, confirmDeleteBtn, cancelDeleteBtn);
            deleteBar.setAlignment(Pos.CENTER_LEFT);
            deleteBar.setVisible(false);
            deleteBar.setManaged(false);

            Button deleteBtn = new Button("Xóa phiên");
            deleteBtn.getStyleClass().add("danger-button");
            deleteBtn.setOnAction(e -> {
                boolean next = !deleteBar.isVisible();
                deleteBar.setVisible(next);
                deleteBar.setManaged(next);
                if (next) {
                    reasonField.requestFocus();
                }
            });
            cancelDeleteBtn.setOnAction(e -> {
                deleteBar.setVisible(false);
                deleteBar.setManaged(false);
            });
            confirmDeleteBtn.setOnAction(e -> {
                confirmDeleteBtn.setDisable(true);
                deleteBtn.setDisable(true);
                setStatus(statusLabel, "Đang xóa phiên \"" + auction.title() + "\"…", true);
                Task<String> task = new Task<>() {
                    @Override
                    protected String call() throws Exception {
                        return service.deleteAuction(auction.auctionId(), reasonField.getText().trim());
                    }
                };
                task.setOnSucceeded(ev -> {
                    setStatus(statusLabel, task.getValue(), true);
                    if (onMarketplaceChanged != null) {
                        onMarketplaceChanged.run();
                    }
                    reloadAll.run();
                });
                task.setOnFailed(ev -> {
                    confirmDeleteBtn.setDisable(false);
                    deleteBtn.setDisable(false);
                    setStatus(statusLabel, "Xóa phiên thất bại: " + task.getException().getMessage(), false);
                });
                executor.execute(task);
            });

            HBox mainRow = new HBox(14, info, deleteBtn);
            mainRow.setAlignment(Pos.CENTER_LEFT);

            VBox card = new VBox(10, mainRow, deleteBar);
            card.getStyleClass().add("notif-card");
            container.getChildren().add(card);
        }
    }

    private static String formatDateTime(String iso) {
        if (iso == null || iso.isBlank()) {
            return "—";
        }
        try {
            return LocalDateTime.parse(iso).format(DISPLAY_TIME);
        } catch (Exception e) {
            return iso.replace('T', ' ').substring(0, Math.min(16, iso.length()));
        }
    }

    private static void setStatus(Label label, String text, boolean success) {
        label.getStyleClass().removeAll("message-error", "message-success");
        label.setText(text);
        if (text != null && !text.isBlank()) {
            label.getStyleClass().add(success ? "message-success" : "message-error");
        }
    }

    private static String safeErr(Exception ex) {
        return (ex != null && ex.getMessage() != null && !ex.getMessage().isBlank())
                ? ex.getMessage()
                : "Lỗi kết nối máy chủ";
    }

    private record AdminPayload(
            List<PendingAuctionItem> pending,
            List<AdminAuctionItem> auctions,
            List<AdminUserItem> users,
            List<String> sectionErrors) {
    }
}
