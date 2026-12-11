package com.auction.client.ui;

import com.auction.client.service.AccountClientService;
import com.auction.client.service.AccountClientService.FollowerItem;
import com.auction.client.service.AccountClientService.ListedAuctionItem;
import com.auction.client.service.AccountClientService.SellerProfileSnapshot;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static com.auction.client.ui.AuctionTheme.label;

/**
 * SellerProfileDialog: Trang cá nhân Người bán nhúng trực tiếp trong cửa sổ chính (không bật cửa sổ mới).
 */
public final class SellerProfileDialog {

    private SellerProfileDialog() {
    }

    public static EmbeddedView createEmbeddedView(AccountClientService service,
                                                  String sellerId,
                                                  Consumer<String> onOpenAuction,
                                                  Runnable onBack) {
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Auction-Seller-Profile-View");
            t.setDaemon(true);
            return t;
        });

        Label nameLabel = label("Đang tải thông tin người bán…", "card-title");
        Label metaLabel = label("", "muted");
        Label bioLabel = label("", "form-hint");
        bioLabel.setWrapText(true);
        Label hotlineLabel = label("", "field-caption");
        hotlineLabel.setVisible(false);
        hotlineLabel.setManaged(false);

        Button followBtn = new Button("+ Theo dõi người bán");
        followBtn.getStyleClass().add("primary-button");
        followBtn.setVisible(false);
        followBtn.setManaged(false);

        AtomicBoolean currentlyFollowing = new AtomicBoolean(false);

        Label statusLabel = new Label("");
        statusLabel.getStyleClass().add("message");
        statusLabel.setWrapText(true);

        Label listedHeader = label("Sản phẩm đã đăng bán", "field-caption");
        VBox listedBox = new VBox(8);

        Label followersHeader = label("Người theo dõi", "field-caption");
        VBox followersBox = new VBox(6);

        VBox scrollContent = new VBox(14, listedHeader, listedBox, followersHeader, followersBox);
        scrollContent.setPadding(new Insets(4, 6, 4, 2));
        ScrollPane scrollPane = new ScrollPane(scrollContent);
        scrollPane.setFitToWidth(true);
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(scrollPane, Priority.ALWAYS);

        Consumer<SellerProfileSnapshot> render = snap -> {
            nameLabel.setText(snap.displayName() + "  (@" + snap.username() + ")");
            metaLabel.setText(String.format("Đánh giá ★ %.1f  ·  %d người theo dõi  ·  %d sản phẩm đã đăng bán",
                    snap.rating(), snap.followerCount(), snap.listedAuctions().size()));
            bioLabel.setText(snap.bio().isBlank() ? "Người bán trên sàn đấu giá trực tuyến BIDION." : snap.bio());
            boolean hasHotline = snap.phone() != null && !snap.phone().isBlank();
            hotlineLabel.setText(hasHotline ? "Hotline gian hàng: " + snap.phone() : "");
            hotlineLabel.setVisible(hasHotline);
            hotlineLabel.setManaged(hasHotline);

            currentlyFollowing.set(snap.following());
            if (!snap.self()) {
                followBtn.setVisible(true);
                followBtn.setManaged(true);
                updateFollowButton(followBtn, snap.following());
            } else {
                followBtn.setVisible(false);
                followBtn.setManaged(false);
            }

            listedHeader.setText("Sản phẩm đã đăng bán (" + snap.listedAuctions().size() + ")");
            listedBox.getChildren().clear();
            if (snap.listedAuctions().isEmpty()) {
                listedBox.getChildren().add(label("Người bán này chưa có sản phẩm nào trên sàn.", "muted"));
            } else {
                for (ListedAuctionItem item : snap.listedAuctions()) {
                    VBox left = new VBox(2,
                            label(item.title(), "field-caption"),
                            label("Giá hiện tại: " + WalletDialog.formatVnd(item.currentPrice())
                                    + "  ·  Khởi điểm: " + WalletDialog.formatVnd(item.startingPrice())
                                    + "  ·  " + item.status(), "muted"));
                    Region spacer = new Region();
                    HBox.setHgrow(spacer, Priority.ALWAYS);
                    Button viewBtn = new Button("Xem phiên →");
                    viewBtn.getStyleClass().add("ghost-button");
                    viewBtn.setOnAction(e -> {
                        if (onOpenAuction != null) {
                            onOpenAuction.accept(item.auctionId());
                        }
                    });
                    HBox card = new HBox(10, left, spacer, viewBtn);
                    card.setAlignment(Pos.CENTER_LEFT);
                    card.getStyleClass().add("notif-card");
                    listedBox.getChildren().add(card);
                }
            }

            followersHeader.setText("Danh sách người theo dõi (" + snap.followerCount() + ")");
            followersBox.getChildren().clear();
            if (snap.followers().isEmpty()) {
                followersBox.getChildren().add(label("Chưa có người theo dõi nào.", "muted"));
            } else {
                for (FollowerItem f : snap.followers()) {
                    HBox row = new HBox(8, label("• " + f.displayName(), "field-caption"),
                            label("@" + f.username(), "muted"));
                    row.setAlignment(Pos.CENTER_LEFT);
                    row.getStyleClass().add("capability-card");
                    followersBox.getChildren().add(row);
                }
            }
        };

        followBtn.setOnAction(e -> {
            boolean willFollow = !currentlyFollowing.get();
            followBtn.setDisable(true);
            Task<SellerProfileSnapshot> task = new Task<>() {
                @Override
                protected SellerProfileSnapshot call() throws Exception {
                    if (willFollow) {
                        service.followSeller(sellerId);
                    } else {
                        service.unfollowSeller(sellerId);
                    }
                    return service.getSellerProfile(sellerId);
                }
            };
            task.setOnSucceeded(ev -> {
                followBtn.setDisable(false);
                render.accept(task.getValue());
                statusLabel.getStyleClass().removeAll("message-error", "message-success");
                statusLabel.getStyleClass().add("message-success");
                statusLabel.setText(willFollow
                        ? "Đã theo dõi! Bạn sẽ nhận thông báo ngay khi người bán có sản phẩm mới được duyệt."
                        : "Đã hủy theo dõi người bán.");
            });
            task.setOnFailed(ev -> {
                followBtn.setDisable(false);
                statusLabel.getStyleClass().removeAll("message-error", "message-success");
                statusLabel.getStyleClass().add("message-error");
                statusLabel.setText("Thao tác thất bại: " + task.getException().getMessage());
            });
            executor.execute(task);
        });

        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);
        HBox topRow = new HBox(12, new VBox(4, nameLabel, metaLabel), headerSpacer, followBtn);
        topRow.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(12,
                EmbeddedView.backHeader("← Quay lại", onBack),
                label("HỒ SƠ NGƯỜI BÁN", "eyebrow"),
                topRow,
                bioLabel,
                hotlineLabel,
                statusLabel,
                scrollPane);
        card.setPadding(new Insets(22));
        card.getStyleClass().add("auth-card");

        Task<SellerProfileSnapshot> loadTask = new Task<>() {
            @Override
            protected SellerProfileSnapshot call() throws Exception {
                return service.getSellerProfile(sellerId);
            }
        };
        loadTask.setOnSucceeded(ev -> render.accept(loadTask.getValue()));
        loadTask.setOnFailed(ev -> {
            statusLabel.getStyleClass().add("message-error");
            statusLabel.setText("Không thể tải trang người bán: " + loadTask.getException().getMessage());
        });
        executor.execute(loadTask);

        return new EmbeddedView(EmbeddedView.wrapFullHeightPage(card, 940), executor::shutdownNow);
    }

    private static void updateFollowButton(Button button, boolean following) {
        button.getStyleClass().removeAll("primary-button", "ghost-button");
        if (following) {
            button.setText("✓ Đang theo dõi (Hủy)");
            button.getStyleClass().add("ghost-button");
        } else {
            button.setText("+ Theo dõi người bán");
            button.getStyleClass().add("primary-button");
        }
    }
}
