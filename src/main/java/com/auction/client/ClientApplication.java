package com.auction.client;

import com.auction.client.controller.AuctionListController;
import com.auction.client.controller.AuthenticationController;
import com.auction.client.controller.AuctionDemoController;
import com.auction.client.model.AuthenticatedSession;
import com.auction.client.service.AccountClientService;
import com.auction.client.service.ConnectionPreferences;
import com.auction.client.ui.AuctionTheme;
import com.auction.client.ui.NotificationDialog;
import com.auction.client.ui.ProfileDialog;
import com.auction.client.ui.StartupIntro;
import com.auction.client.ui.WalletDialog;
import com.auction.server.network.ServerEndpoint;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketResponse;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;
import javafx.stage.Stage;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Entry point for the JavaFX auction client. */
public class ClientApplication extends Application {

    private AuctionListController controller;
    private AuthenticationController authentication;
    private AuctionDemoController demo;
    private Stage stage;
    private ServerEndpoint initialEndpoint;
    private StartupIntro intro;
    private Timeline introExit;
    private AuthenticatedSession activeSession;
    private Consumer<SocketResponse> notificationListener;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        this.initialEndpoint = ConnectionPreferences.resolveInitialEndpoint(getParameters().getRaw());
        stage.setTitle("BIDION");
        stage.getIcons().setAll(AuctionTheme.appIcon());
        stage.setMinWidth(760);
        stage.setMinHeight(480);
        var bounds = javafx.stage.Screen.getPrimary().getVisualBounds();
        double targetW = Math.min(1260, Math.max(820, bounds.getWidth() - 48));
        double targetH = Math.min(getParameters().getRaw().contains("--preview") ? 880 : 820,
                Math.max(540, bounds.getHeight() - 48));
        intro = new StartupIntro(this::finishIntro);
        stage.setScene(new Scene(intro.getView(), targetW, targetH));
        stage.centerOnScreen();
        stage.show();
        intro.play();
    }

    private void finishIntro() {
        Parent outgoing = stage.getScene().getRoot();
        intro = null;
        showInitialScreen();
        Parent incoming = stage.getScene().getRoot();

        // Retain both pages during the handoff instead of fading into an empty scene.
        StackPane transitionRoot = new StackPane();
        transitionRoot.setStyle("-fx-background-color: #0B111E;");
        transitionRoot.setMouseTransparent(true);
        transitionRoot.addEventFilter(javafx.scene.input.KeyEvent.ANY, event -> event.consume());
        stage.getScene().setRoot(transitionRoot);
        transitionRoot.getChildren().addAll(incoming, outgoing);
        incoming.setOpacity(0);
        incoming.setScaleX(0.985);
        incoming.setScaleY(0.985);
        incoming.setTranslateY(18);
        outgoing.setMouseTransparent(true);

        Interpolator smooth = Interpolator.SPLINE(0.22, 1, 0.36, 1);
        introExit = new Timeline(new KeyFrame(Duration.millis(750),
                new KeyValue(outgoing.opacityProperty(), 0, Interpolator.EASE_BOTH),
                new KeyValue(outgoing.scaleXProperty(), 0.96, smooth),
                new KeyValue(outgoing.scaleYProperty(), 0.96, smooth),
                new KeyValue(outgoing.translateYProperty(), -12, smooth),
                new KeyValue(incoming.opacityProperty(), 1, Interpolator.EASE_BOTH),
                new KeyValue(incoming.scaleXProperty(), 1, smooth),
                new KeyValue(incoming.scaleYProperty(), 1, smooth),
                new KeyValue(incoming.translateYProperty(), 0, smooth)));
        introExit.setOnFinished(event -> {
            transitionRoot.getChildren().clear();
            stage.getScene().setRoot(incoming);
            introExit = null;
        });
        introExit.play();
    }

    private void showInitialScreen() {
        if (getParameters().getRaw().contains("--preview")) {
            showPreview();
        } else if (getParameters().getRaw().contains("--demo")) {
            showDemo();
        } else {
            showLogin();
        }
    }

    private void showLogin() {
        stage.setTitle("BIDION");
        ServerEndpoint endpoint = initialEndpoint != null
                ? initialEndpoint
                : ConnectionPreferences.loadLastEndpoint();
        authentication = new AuthenticationController(this::showAuctions, null, endpoint);
        if (stage.getScene() == null) {
            stage.setScene(new Scene(authentication.getView(), 1280, 860));
        } else {
            stage.getScene().setRoot(authentication.getView());
        }
    }

    private void showPreview() {
        if (authentication != null) {
            authentication.close();
            authentication = null;
        }
        if (controller != null) controller.close();
        controller = AuctionListController.preview();
        Button room = new Button("Trải nghiệm phòng đấu  →");
        room.getStyleClass().add("primary-button");
        room.setOnAction(event -> {
            controller.close();
            controller = null;
            showDemo();
        });
        Button back = new Button("Đăng nhập");
        back.getStyleClass().add("ghost-button");
        back.setOnAction(event -> {
            controller.close();
            controller = null;
            showLogin();
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label previewBadge = AuctionTheme.label("BẢN XEM UI · DỮ LIỆU MẪU", "feature-pill");
        HBox nav = new HBox(18, AuctionTheme.brand(), spacer, previewBadge, AuctionTheme.themeToggle(), back, room);
        nav.setAlignment(Pos.CENTER_LEFT);
        nav.getStyleClass().add("navbar");
        BorderPane root = new BorderPane(controller.getView());
        previewBadge.visibleProperty().bind(root.widthProperty().greaterThan(1200));
        previewBadge.managedProperty().bind(previewBadge.visibleProperty());
        root.setTop(nav);
        AuctionTheme.apply(root);
        stage.setTitle("BIDION · Khám phá giao diện mẫu");
        if (stage.getScene() == null) stage.setScene(new Scene(root, 1280, 920));
        else stage.getScene().setRoot(root);
    }

    private void showDemo() {
        if (authentication != null) {
            authentication.close();
            authentication = null;
        }
        demo = new AuctionDemoController(() -> {
            demo.close();
            demo = null;
            stage.setTitle("BIDION");
            showLogin();
        });
        stage.setTitle("BIDION — Demo phòng đấu giá");
        if (stage.getScene() == null) {
            stage.setScene(new Scene(demo.getView(), 1280, 860));
        } else {
            stage.getScene().setRoot(demo.getView());
        }
    }

    private void showAuctions(AuthenticatedSession session) {
        detachNotificationListener();
        this.activeSession = session;
        stage.setTitle("BIDION · Sàn đấu giá");
        this.initialEndpoint = new ServerEndpoint(session.host(), session.port());
        controller = new AuctionListController(session);
        AccountClientService accountService = new AccountClientService(session.client());

        AtomicReference<AuthenticatedSession> sessionRef = new AtomicReference<>(session);
        AtomicInteger unreadRef = new AtomicInteger(0);

        Button notifButton = new Button("Thông báo");
        notifButton.getStyleClass().add("notif-button");
        Runnable refreshNotifBadge = () -> {
            int count = unreadRef.get();
            notifButton.setText(count > 0 ? "Thông báo (" + count + ")" : "Thông báo");
            notifButton.getStyleClass().remove("notif-button-alert");
            if (count > 0) {
                notifButton.getStyleClass().add("notif-button-alert");
            }
        };
        notifButton.setOnAction(event -> NotificationDialog.show(
                stage,
                accountService,
                count -> Platform.runLater(() -> {
                    unreadRef.set(Math.max(0, count));
                    refreshNotifBadge.run();
                }),
                auctionId -> {
                    if (controller != null) {
                        controller.openAuctionById(auctionId);
                    }
                }));

        Button walletButton = new Button("Nạp / Rút tiền");
        walletButton.getStyleClass().add("wallet-chip");
        Consumer<Double> updateWalletLabel = bal -> Platform.runLater(() ->
                walletButton.setText("Ví: " + WalletDialog.formatVnd(bal) + " · Nạp/Rút"));
        walletButton.setOnAction(event -> WalletDialog.show(stage, accountService, updateWalletLabel));

        // === Ô TÀI KHOẢN GỘP DROPDOWN CÓ MŨI TÊN CHỈ XUỐNG (▾) ===
        Label avatarChip = new Label(session.username().substring(0, 1).toUpperCase());
        avatarChip.getStyleClass().addAll("account-avatar",
                session.isSellerAccount() ? "avatar-seller" : "avatar-bidder");
        Label nameChip = new Label(session.username());
        nameChip.getStyleClass().add("account-username");
        Label roleChip = new Label(session.isSellerAccount() ? "Seller" : "Bidder");
        roleChip.getStyleClass().addAll("role-tag",
                session.isSellerAccount() ? "role-tag-seller" : "role-tag-bidder");

        HBox accountGraphic = new HBox(8, avatarChip, nameChip, roleChip);
        accountGraphic.setAlignment(Pos.CENTER_LEFT);

        MenuItem profileMenuItem = new MenuItem("Hồ sơ cá nhân");
        MenuItem quickSwitchRoleItem = new MenuItem();
        MenuItem walletMenuItem = new MenuItem("Ví tiền (Nạp / Rút)");
        MenuItem logoutMenuItem = new MenuItem("Đăng xuất");
        logoutMenuItem.getStyleClass().add("menu-item-danger");

        Consumer<String> applyRoleToUi = newRole -> Platform.runLater(() -> {
            AuthenticatedSession updated = sessionRef.get().withRole(newRole);
            sessionRef.set(updated);
            activeSession = updated;
            boolean isSeller = updated.isSellerAccount();
            avatarChip.getStyleClass().removeAll("avatar-bidder", "avatar-seller");
            avatarChip.getStyleClass().add(isSeller ? "avatar-seller" : "avatar-bidder");
            roleChip.setText(isSeller ? "Seller" : "Bidder");
            roleChip.getStyleClass().removeAll("role-tag-bidder", "role-tag-seller");
            roleChip.getStyleClass().add(isSeller ? "role-tag-seller" : "role-tag-bidder");
            profileMenuItem.setText(isSeller ? "Hồ sơ Gian hàng (Seller)" : "Hồ sơ Người đấu giá (Bidder)");
            quickSwitchRoleItem.setText(isSeller
                    ? "Chuyển sang Người đấu giá (Bidder)"
                    : "Chuyển sang Người bán (Seller)");
            if (controller != null) {
                controller.updateSession(updated);
            }
        });
        applyRoleToUi.accept(session.role());

        profileMenuItem.setOnAction(event -> ProfileDialog.show(
                stage,
                accountService,
                applyRoleToUi,
                updateWalletLabel,
                auctionId -> {
                    if (controller != null) {
                        controller.openAuctionById(auctionId);
                    }
                }));

        quickSwitchRoleItem.setOnAction(event -> {
            AuthenticatedSession cur = sessionRef.get();
            String nextRole = cur.isSellerAccount() ? "BIDDER" : "SELLER";
            quickSwitchRoleItem.setDisable(true);
            Thread switchThread = new Thread(() -> {
                try {
                    var res = accountService.switchRole(nextRole);
                    applyRoleToUi.accept(res.role());
                    updateWalletLabel.accept(res.balance());
                    Platform.runLater(() -> {
                        quickSwitchRoleItem.setDisable(false);
                        if (controller != null) {
                            controller.showNotificationBanner(res.message());
                        }
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        quickSwitchRoleItem.setDisable(false);
                        Alert alert = new Alert(Alert.AlertType.WARNING, ex.getMessage());
                        alert.setTitle("Chưa thể chuyển vai trò");
                        alert.setHeaderText(null);
                        alert.initOwner(stage);
                        AuctionTheme.apply(alert.getDialogPane());
                        alert.showAndWait();
                    });
                }
            }, "Auction-Quick-Role-Switch");
            switchThread.setDaemon(true);
            switchThread.start();
        });

        walletMenuItem.setOnAction(event -> WalletDialog.show(stage, accountService, updateWalletLabel));

        logoutMenuItem.setOnAction(event -> {
            detachNotificationListener();
            activeSession = null;
            if (controller != null) {
                controller.close();
                controller = null;
            }
            if (authentication != null) {
                authentication.close();
            }
            showLogin();
        });

        MenuButton accountMenu = new MenuButton("", accountGraphic,
                profileMenuItem, quickSwitchRoleItem, walletMenuItem,
                new SeparatorMenuItem(), logoutMenuItem);
        accountMenu.getStyleClass().add("account-menu-button");

        // Lắng nghe thông báo Realtime (khi Seller đang theo dõi đăng bán sản phẩm mới)
        notificationListener = response -> {
            if (response != null && response.getAction() == ActionType.NOTIFY_UPDATE) {
                Object unreadObj = response.getData().get("unreadCount");
                int nextUnread = (unreadObj instanceof Number n) ? n.intValue() : unreadRef.incrementAndGet();
                String msg = response.getMessage();
                Platform.runLater(() -> {
                    unreadRef.set(Math.max(0, nextUnread));
                    refreshNotifBadge.run();
                    if (controller != null && msg != null) {
                        controller.showNotificationBanner(msg);
                    }
                });
            }
        };
        if (session.client() != null) {
            session.client().addRealtimeListener(notificationListener);
        }

        // Tải số dư ví & số thông báo chưa đọc ban đầu trên luồng nền
        Thread bootstrapThread = new Thread(() -> {
            try {
                var profile = accountService.getProfile();
                updateWalletLabel.accept(profile.balance());
                Platform.runLater(() -> {
                    unreadRef.set(Math.max(0, profile.unreadNotifications()));
                    refreshNotifBadge.run();
                });
            } catch (Exception ignored) {
            }
        }, "Auction-Account-Bootstrap");
        bootstrapThread.setDaemon(true);
        bootstrapThread.start();

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox navigation = new HBox(10, AuctionTheme.brand(),
                AuctionTheme.label("Sàn đấu giá", "nav-caption"), spacer,
                AuctionTheme.themeToggle(), notifButton, walletButton, accountMenu);
        navigation.setAlignment(Pos.CENTER_LEFT);
        navigation.getStyleClass().add("navbar");
        HBox accountBar = new HBox(navigation);
        HBox.setHgrow(navigation, Priority.ALWAYS);
        accountBar.getStyleClass().add("account-bar");
        BorderPane root = new BorderPane();
        root.setTop(accountBar);
        root.setCenter(controller.getView());
        AuctionTheme.apply(root);
        stage.getScene().setRoot(root);
    }

    private void detachNotificationListener() {
        if (activeSession != null && activeSession.client() != null && notificationListener != null) {
            activeSession.client().removeRealtimeListener(notificationListener);
        }
        notificationListener = null;
    }

    @Override
    public void stop() {
        detachNotificationListener();
        if (intro != null) intro.close();
        if (introExit != null) introExit.stop();
        if (demo != null) {
            demo.close();
        }
        if (controller != null) {
            controller.close();
        }
        if (authentication != null) {
            authentication.close();
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
