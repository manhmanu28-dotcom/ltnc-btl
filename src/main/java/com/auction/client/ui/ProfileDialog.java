package com.auction.client.ui;

import com.auction.client.service.AccountClientService;
import com.auction.client.service.AccountClientService.FollowerItem;
import com.auction.client.service.AccountClientService.ListedAuctionItem;
import com.auction.client.service.AccountClientService.ProfileSnapshot;
import com.auction.client.service.AccountClientService.RoleSwitchResult;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static com.auction.client.ui.AuctionTheme.label;

/**
 * ProfileDialog: Trang Hồ sơ cá nhân nhúng trực tiếp trong cửa sổ chính (không mở cửa sổ mới)
 * với thanh chuyển vai trò Segmented Control (BIDDER <-> SELLER tức thời) và giao diện riêng theo vai trò.
 */
public final class ProfileDialog {

    private ProfileDialog() {
    }

    public static EmbeddedView createEmbeddedView(AccountClientService service,
                                                  Consumer<String> onRoleChanged,
                                                  Consumer<Double> onBalanceChanged,
                                                  Consumer<String> onOpenAuction,
                                                  Runnable onBack) {
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Auction-Profile-View");
            t.setDaemon(true);
            return t;
        });

        AtomicReference<ProfileSnapshot> currentSnapshot = new AtomicReference<>();

        Label avatarLabel = new Label("?");
        avatarLabel.getStyleClass().addAll("account-avatar-lg", "avatar-bidder");

        Label headerName = label("Đang tải hồ sơ…", "card-title");
        Label headerHandle = label("", "muted");
        Label rolePill = new Label("BIDDER");
        rolePill.getStyleClass().addAll("role-tag", "role-tag-bidder");

        HBox nameRow = new HBox(8, headerName, rolePill);
        nameRow.setAlignment(Pos.CENTER_LEFT);
        VBox identityBox = new VBox(2, nameRow, headerHandle);

        Button bidderSwitchBtn = new Button("Người đấu giá");
        bidderSwitchBtn.getStyleClass().add("role-switch-btn");
        Button sellerSwitchBtn = new Button("Người bán");
        sellerSwitchBtn.getStyleClass().add("role-switch-btn");

        HBox roleSwitcherTrack = new HBox(4, bidderSwitchBtn, sellerSwitchBtn);
        roleSwitcherTrack.setAlignment(Pos.CENTER);
        roleSwitcherTrack.getStyleClass().add("role-switcher-track");

        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);
        HBox headerRow = new HBox(12, avatarLabel, identityBox, headerSpacer, roleSwitcherTrack);
        headerRow.setAlignment(Pos.CENTER_LEFT);

        Label stat1Title = label("—", "eyebrow");
        Label stat1Value = label("—", "card-title");
        VBox stat1 = new VBox(4, stat1Title, stat1Value);
        stat1.getStyleClass().add("summary-tile");
        HBox.setHgrow(stat1, Priority.ALWAYS);

        Label stat2Title = label("—", "eyebrow");
        Label stat2Value = label("—", "card-title");
        VBox stat2 = new VBox(4, stat2Title, stat2Value);
        stat2.getStyleClass().add("summary-tile");
        HBox.setHgrow(stat2, Priority.ALWAYS);

        Label stat3Title = label("—", "eyebrow");
        Label stat3Value = label("—", "card-title");
        VBox stat3 = new VBox(4, stat3Title, stat3Value);
        stat3.getStyleClass().add("summary-tile");
        HBox.setHgrow(stat3, Priority.ALWAYS);

        HBox statsRow = new HBox(10, stat1, stat2, stat3);

        Label statusLabel = new Label("");
        statusLabel.getStyleClass().add("message");
        statusLabel.setWrapText(true);

        Label displayNameCaption = label("Tên hiển thị", "field-caption");
        TextField displayNameField = new TextField();
        Label emailCaption = label("Email", "field-caption");
        TextField emailField = new TextField();
        Label phoneCaption = label("Số điện thoại", "field-caption");
        TextField phoneField = new TextField();
        Label bioCaption = label("Giới thiệu", "field-caption");
        TextArea bioArea = new TextArea();
        bioArea.setPrefRowCount(3);
        bioArea.setWrapText(true);

        Button saveProfileBtn = new Button("Lưu thay đổi");
        saveProfileBtn.getStyleClass().add("primary-button");

        VBox infoTabContent = new VBox(10,
                displayNameCaption, displayNameField,
                emailCaption, emailField,
                phoneCaption, phoneField,
                bioCaption, bioArea);
        infoTabContent.setPadding(new Insets(16));
        ScrollPane infoFormScroll = new ScrollPane(infoTabContent);
        infoFormScroll.setFitToWidth(true);
        infoFormScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(infoFormScroll, Priority.ALWAYS);
        VBox infoTabRoot = new VBox(8, infoFormScroll, saveProfileBtn);
        infoTabRoot.setPadding(new Insets(4));
        saveProfileBtn.setMaxWidth(Double.MAX_VALUE);

        VBox roleSpecificContainer = new VBox(12);
        roleSpecificContainer.setPadding(new Insets(16));
        ScrollPane roleSpecificScroll = new ScrollPane(roleSpecificContainer);
        roleSpecificScroll.setFitToWidth(true);
        roleSpecificScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        Tab infoTab = new Tab("Hồ sơ cá nhân", infoTabRoot);
        Tab roleSpecificTab = new Tab("Hoạt động", roleSpecificScroll);

        TabPane tabs = new TabPane(infoTab, roleSpecificTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);

        Consumer<ProfileSnapshot> renderProfile = profile -> {
            currentSnapshot.set(profile);
            boolean isSeller = "SELLER".equalsIgnoreCase(profile.role());
            boolean isAdmin = "ADMIN".equalsIgnoreCase(profile.role());

            String initial = profile.displayName().isBlank()
                    ? profile.username().substring(0, 1).toUpperCase()
                    : profile.displayName().substring(0, 1).toUpperCase();
            avatarLabel.setText(initial);
            avatarLabel.getStyleClass().removeAll("avatar-bidder", "avatar-seller", "avatar-admin");
            avatarLabel.getStyleClass().add(isAdmin ? "avatar-admin" : (isSeller ? "avatar-seller" : "avatar-bidder"));

            headerName.setText(profile.displayName());
            headerHandle.setText("@" + profile.username() + "  ·  " + profile.email());

            rolePill.setText(isAdmin ? "ADMIN" : (isSeller ? "NGƯỜI BÁN" : "NGƯỜI ĐẤU GIÁ"));
            rolePill.getStyleClass().removeAll("role-tag-bidder", "role-tag-seller", "role-tag-admin");
            rolePill.getStyleClass().add(isAdmin ? "role-tag-admin" : (isSeller ? "role-tag-seller" : "role-tag-bidder"));

            bidderSwitchBtn.getStyleClass().removeAll("role-switch-btn-active", "role-switch-btn-seller-active");
            sellerSwitchBtn.getStyleClass().removeAll("role-switch-btn-active", "role-switch-btn-seller-active");
            if (isSeller) {
                sellerSwitchBtn.getStyleClass().add("role-switch-btn-seller-active");
            } else {
                bidderSwitchBtn.getStyleClass().add("role-switch-btn-active");
            }
            roleSwitcherTrack.setVisible(!isAdmin);
            roleSwitcherTrack.setManaged(!isAdmin);

            displayNameField.setText(profile.displayName());
            emailField.setText(profile.email());
            phoneField.setText(profile.phone());
            bioArea.setText(profile.bio());

            roleSpecificContainer.getChildren().clear();

            if (isAdmin) {
                stat1Title.setText("QUYỀN HẠN");
                stat1Value.setText("Quản trị toàn sàn");
                stat2Title.setText("CHỨC NĂNG");
                stat2Value.setText("Duyệt & Xử phạt");
                stat3Title.setText("CẢNH BÁO");
                stat3Value.setText("7 ngày / 2 lần xóa");

                infoTab.setText("Hồ sơ Quản trị viên");
                roleSpecificTab.setText("Quyền Quản trị viên");
                VBox adminCap = new VBox(6,
                        label("Quyền quản trị hệ thống BIDION", "field-caption"),
                        label("• Kiểm duyệt hàng đợi sản phẩm đăng bán của Seller trước khi hiển thị lên sàn.\n"
                                + "• Gửi cảnh báo vi phạm có hiệu lực 7 ngày tới Seller/Bidder (tái phạm lần 2 tự động xóa vĩnh viễn).\n"
                                + "• Xóa vĩnh viễn tài khoản vi phạm khỏi hệ thống.", "form-hint"));
                adminCap.getStyleClass().add("capability-card");
                roleSpecificContainer.getChildren().add(adminCap);
            } else if (isSeller) {
                stat1Title.setText("ĐIỂM UY TÍN");
                stat1Value.setText(String.format("★ %.1f / 5.0", profile.rating()));
                stat2Title.setText("NGƯỜI THEO DÕI");
                stat2Value.setText(profile.followerCount() + " người");
                stat3Title.setText("ĐÃ ĐĂNG BÁN");
                stat3Value.setText(profile.listedAuctions().size() + " phiên");

                infoTab.setText("Hồ sơ Gian hàng");
                displayNameCaption.setText("Tên gian hàng / Người bán");
                displayNameField.setPromptText("Ví dụ: Manh Skins Store");
                emailCaption.setText("Email liên hệ khách hàng");
                phoneCaption.setText("Hotline gian hàng");
                phoneField.setPromptText("Số điện thoại hỗ trợ người mua");
                bioCaption.setText("Giới thiệu gian hàng & chính sách giao dịch");
                bioArea.setPromptText("Mô tả nguồn gốc sản phẩm, cam kết uy tín, thời gian giao dịch…");
                saveProfileBtn.setText("Lưu hồ sơ Người bán");

                roleSpecificTab.setText("Gian hàng & Người theo dõi (" + profile.followerCount() + ")");
                roleSpecificContainer.getChildren().add(
                        label("Người đang theo dõi gian hàng (" + profile.followerCount() + ")", "field-caption"));
                if (profile.followers().isEmpty()) {
                    roleSpecificContainer.getChildren().add(
                            label("Chưa có người theo dõi. Khi có người theo dõi, họ sẽ nhận thông báo tức thời mỗi khi đơn bán của bạn được duyệt.", "muted"));
                } else {
                    for (FollowerItem f : profile.followers()) {
                        HBox row = new HBox(8, label("• " + f.displayName(), "field-caption"),
                                label("@" + f.username(), "muted"));
                        row.setAlignment(Pos.CENTER_LEFT);
                        row.getStyleClass().add("capability-card");
                        roleSpecificContainer.getChildren().add(row);
                    }
                }

                roleSpecificContainer.getChildren().add(
                        label("Sản phẩm bạn đã đăng bán (" + profile.listedAuctions().size() + ")", "field-caption"));
                if (profile.listedAuctions().isEmpty()) {
                    roleSpecificContainer.getChildren().add(
                            label("Bạn chưa có sản phẩm nào đã được duyệt lên sàn.", "muted"));
                } else {
                    for (ListedAuctionItem item : profile.listedAuctions()) {
                        VBox left = new VBox(2,
                                label(item.title(), "field-caption"),
                                label("Giá hiện tại: " + WalletDialog.formatVnd(item.currentPrice())
                                        + "  ·  Trạng thái: " + item.status(), "muted"));
                        Region spacer = new Region();
                        HBox.setHgrow(spacer, Priority.ALWAYS);
                        Button openBtn = new Button("Xem phiên →");
                        openBtn.getStyleClass().add("ghost-button");
                        openBtn.setOnAction(e -> {
                            if (onOpenAuction != null) {
                                onOpenAuction.accept(item.auctionId());
                            }
                        });
                        HBox row = new HBox(10, left, spacer, openBtn);
                        row.setAlignment(Pos.CENTER_LEFT);
                        row.getStyleClass().add("notif-card");
                        roleSpecificContainer.getChildren().add(row);
                    }
                }
            } else {
                stat1Title.setText("TỔNG SỐ DƯ VÍ");
                stat1Value.setText(WalletDialog.formatVnd(profile.balance()));
                stat2Title.setText("KHẢ DỤNG ĐẶT GIÁ");
                stat2Value.setText(WalletDialog.formatVnd(profile.availableBalance()));
                stat3Title.setText("ĐANG PHONG TỎA");
                stat3Value.setText(WalletDialog.formatVnd(profile.heldBalance()));

                infoTab.setText("Hồ sơ Người đấu giá");
                displayNameCaption.setText("Tên hiển thị khi tham gia đấu giá");
                displayNameField.setPromptText("Tên hiển thị của bạn trên bảng xếp hạng");
                emailCaption.setText("Email nhận xác nhận & thông báo");
                phoneCaption.setText("Số điện thoại liên hệ nhận hàng");
                phoneField.setPromptText("Số điện thoại cá nhân");
                bioCaption.setText("Ghi chú / Sở thích sưu tầm");
                bioArea.setPromptText("Các dòng skin, sản phẩm bạn quan tâm…");
                saveProfileBtn.setText("Lưu hồ sơ Người đấu giá");

                roleSpecificTab.setText("Đặc quyền Người đấu giá");

                VBox cap1 = new VBox(4,
                        label("Đặt giá trực tiếp & Đấu giá tự động (Auto-Bid)", "field-caption"),
                        label("Tham gia trả giá realtime trong mọi phiên đang mở với cơ chế chống đặt giá phút chót (Anti-Sniping).", "form-hint"));
                cap1.getStyleClass().add("capability-card");

                VBox cap2 = new VBox(4,
                        label("Theo dõi Người bán & Nhận thông báo tức thời", "field-caption"),
                        label("Nhấn vào tên người bán trên bất kỳ sản phẩm nào để theo dõi và nhận thông báo ngay lập tức khi đơn bán mới của họ được duyệt.", "form-hint"));
                cap2.getStyleClass().add("capability-card");

                VBox cap3 = new VBox(4,
                        label("Ký quỹ an toàn & Chuyển đổi linh hoạt", "field-caption"),
                        label("Số dư trong ví được bảo toàn tuyệt đối khi chuyển sang chế độ Người bán (miễn không có phiên đang dẫn đầu bị phong tỏa).", "form-hint"));
                cap3.getStyleClass().add("capability-card");

                roleSpecificContainer.getChildren().addAll(
                        label("Quyền hạn hiện tại của chế độ Người đấu giá (BIDDER)", "field-caption"),
                        cap1, cap2, cap3);
            }

            if (onBalanceChanged != null) {
                onBalanceChanged.accept(profile.balance());
            }
        };

        Consumer<String> switchRoleAction = targetRole -> {
            ProfileSnapshot current = currentSnapshot.get();
            if (current == null || targetRole.equalsIgnoreCase(current.role())) {
                return;
            }
            bidderSwitchBtn.setDisable(true);
            sellerSwitchBtn.setDisable(true);
            setStatus(statusLabel, "Đang chuyển đổi chế độ tài khoản…", true);

            Task<ProfileSnapshot> task = new Task<>() {
                @Override
                protected ProfileSnapshot call() throws Exception {
                    RoleSwitchResult res = service.switchRole(targetRole);
                    if (onRoleChanged != null) {
                        onRoleChanged.accept(res.role());
                    }
                    if (onBalanceChanged != null) {
                        onBalanceChanged.accept(res.balance());
                    }
                    return service.getProfile();
                }
            };
            task.setOnSucceeded(ev -> {
                bidderSwitchBtn.setDisable(false);
                sellerSwitchBtn.setDisable(false);
                renderProfile.accept(task.getValue());
                String labelMode = "SELLER".equalsIgnoreCase(targetRole)
                        ? "Người bán (SELLER)" : "Người đấu giá (BIDDER)";
                setStatus(statusLabel, "Đã chuyển sang chế độ " + labelMode + " thành công!", true);
            });
            task.setOnFailed(ev -> {
                bidderSwitchBtn.setDisable(false);
                sellerSwitchBtn.setDisable(false);
                setStatus(statusLabel, "Không thể chuyển chế độ: " + task.getException().getMessage(), false);
            });
            executor.execute(task);
        };

        bidderSwitchBtn.setOnAction(e -> switchRoleAction.accept("BIDDER"));
        sellerSwitchBtn.setOnAction(e -> switchRoleAction.accept("SELLER"));

        saveProfileBtn.setOnAction(e -> {
            saveProfileBtn.setDisable(true);
            setStatus(statusLabel, "Đang lưu thay đổi…", true);
            Task<ProfileSnapshot> task = new Task<>() {
                @Override
                protected ProfileSnapshot call() throws Exception {
                    service.updateProfile(
                            displayNameField.getText().trim(),
                            emailField.getText().trim(),
                            phoneField.getText().trim(),
                            bioArea.getText().trim());
                    return service.getProfile();
                }
            };
            task.setOnSucceeded(ev -> {
                saveProfileBtn.setDisable(false);
                renderProfile.accept(task.getValue());
                setStatus(statusLabel, "Đã cập nhật hồ sơ thành công!", true);
            });
            task.setOnFailed(ev -> {
                saveProfileBtn.setDisable(false);
                setStatus(statusLabel, "Cập nhật thất bại: " + task.getException().getMessage(), false);
            });
            executor.execute(task);
        });

        VBox card = new VBox(14,
                EmbeddedView.backHeader("← Quay lại sàn đấu giá", onBack),
                headerRow,
                statsRow,
                tabs,
                statusLabel);
        card.setPadding(new Insets(22));
        card.getStyleClass().add("auth-card");

        Task<ProfileSnapshot> loadTask = new Task<>() {
            @Override
            protected ProfileSnapshot call() throws Exception {
                return service.getProfile();
            }
        };
        loadTask.setOnSucceeded(ev -> renderProfile.accept(loadTask.getValue()));
        loadTask.setOnFailed(ev -> setStatus(statusLabel, "Không thể tải hồ sơ: " + loadTask.getException().getMessage(), false));
        executor.execute(loadTask);

        return new EmbeddedView(EmbeddedView.wrapFullHeightPage(card, 940), executor::shutdownNow);
    }

    private static void setStatus(Label label, String text, boolean success) {
        label.getStyleClass().removeAll("message-error", "message-success");
        label.setText(text);
        if (text != null && !text.isBlank()) {
            label.getStyleClass().add(success ? "message-success" : "message-error");
        }
    }
}
