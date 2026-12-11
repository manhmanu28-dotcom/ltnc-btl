package com.auction.client;

import com.auction.client.controller.AuctionListController;
import com.auction.client.controller.AuthenticationController;
import com.auction.client.controller.AuctionDemoController;
import com.auction.client.model.AuthenticatedSession;
import com.auction.client.service.AccountClientService;
import com.auction.client.service.ConnectionPreferences;
import com.auction.client.ui.AdminDashboardDialog;
import com.auction.client.ui.AuctionTheme;
import com.auction.client.ui.CollectionDialog;
import com.auction.client.ui.EmbeddedView;
import com.auction.client.ui.NotificationDialog;
import com.auction.client.ui.NotificationPopover;
import com.auction.client.ui.ProfileDialog;
import com.auction.client.ui.SellerProfileDialog;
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
    private EmbeddedView activeEmbeddedPage;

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
        disposeActiveEmbeddedPage();
        this.activeSession = session;
        stage.setTitle("BIDION · Sàn đấu giá");
        this.initialEndpoint = new ServerEndpoint(session.host(), session.port());
        controller = new AuctionListController(session);
        AccountClientService accountService = new AccountClientService(session.client());

        AtomicReference<AuthenticatedSession> sessionRef = new AtomicReference<>(session);
        AtomicInteger unreadRef = new AtomicInteger(0);

        BorderPane root = new BorderPane();

        // Thanh thông báo cảnh báo / lỗi nổi ngay bên trong cửa sổ chính (không bật popup OS mới)
        Label inlineBannerText = new Label("");
        inlineBannerText.setWrapText(true);
        HBox.setHgrow(inlineBannerText, Priority.ALWAYS);
        Button inlineBannerClose = new Button("✕");
        inlineBannerClose.getStyleClass().add("ghost-button");
        HBox inlineBanner = new HBox(10, inlineBannerText, inlineBannerClose);
        inlineBanner.setAlignment(Pos.CENTER_LEFT);
        inlineBanner.getStyleClass().add("warning-pill");
        inlineBanner.setVisible(false);
        inlineBanner.setManaged(false);
        inlineBannerClose.setOnAction(e -> {
            inlineBanner.setVisible(false);
            inlineBanner.setManaged(false);
        });
        Consumer<String> showInlineWarningBanner = text -> {
            inlineBannerText.setText(text);
            inlineBanner.setVisible(true);
            inlineBanner.setManaged(true);
        };

        Runnable showMarketplace = () -> {
            disposeActiveEmbeddedPage();
            if (controller != null) {
                controller.returnToMarketplace();
                root.setCenter(controller.getView());
            }
            stage.setTitle("BIDION · Sàn đấu giá");
        };

        java.util.function.BiConsumer<String, EmbeddedView> showEmbeddedPage = (pageTitle, page) -> {
            disposeActiveEmbeddedPage();
            activeEmbeddedPage = page;
            root.setCenter(page.node());
            stage.setTitle(pageTitle);
        };

        Consumer<String> openAuctionInPlace = auctionId -> {
            disposeActiveEmbeddedPage();
            if (controller != null) {
                root.setCenter(controller.getView());
                controller.openAuctionById(auctionId);
            }
        };

        Consumer<String> openSellerInPlace = sellerId -> showEmbeddedPage.accept(
                "BIDION · Hồ sơ Người bán",
                SellerProfileDialog.createEmbeddedView(
                        accountService,
                        sellerId,
                        openAuctionInPlace,
                        showMarketplace));
        controller.setOnOpenSellerProfile(openSellerInPlace);

        javafx.scene.shape.SVGPath bellIcon = new javafx.scene.shape.SVGPath();
        bellIcon.setContent("M12 22c1.1 0 1.99-.9 1.99-2h-3.98c0 1.1.89 2 1.99 2zm6-6v-5c0-3.07-1.63-5.64-4.5-6.32V4a1.5 1.5 0 0 0-3 0v.68C7.64 5.36 6 7.92 6 11v5l-2 2v1h16v-1z");
        bellIcon.getStyleClass().add("notif-icon");
        Button notifButton = new Button();
        notifButton.setGraphic(bellIcon);
        notifButton.setAccessibleText("Thông báo");
        var notifTooltip = new javafx.scene.control.Tooltip("Thông báo");
        notifButton.setTooltip(notifTooltip);
        notifButton.getStyleClass().add("notif-button");
        Runnable refreshNotifBadge = () -> {
            int count = unreadRef.get();
            notifTooltip.setText(count > 0 ? "Thông báo (" + count + " chưa đọc)" : "Thông báo");
            notifButton.getStyleClass().remove("notif-button-alert");
            if (count > 0) {
                notifButton.getStyleClass().add("notif-button-alert");
            }
        };
        notifButton.setOnAction(event -> NotificationPopover.toggle(
                notifButton,
                accountService,
                count -> Platform.runLater(() -> {
                    unreadRef.set(Math.max(0, count));
                    refreshNotifBadge.run();
                }),
                openAuctionInPlace,
                () -> showEmbeddedPage.accept(
                        "BIDION · Thông báo",
                        NotificationDialog.createEmbeddedView(
                                accountService,
                                count -> Platform.runLater(() -> {
                                    unreadRef.set(Math.max(0, count));
                                    refreshNotifBadge.run();
                                }),
                                openAuctionInPlace,
                                showMarketplace))));

        boolean initialAdmin = session.isAdminAccount();

        Runnable openAdminConsole = () -> showEmbeddedPage.accept(
                "BIDION · Quản trị Admin",
                AdminDashboardDialog.createEmbeddedView(
                        accountService,
                        () -> {
                            if (controller != null) {
                                controller.refreshAuctions();
                            }
                        },
                        showMarketplace));

        Button adminConsoleButton = new Button("Quản trị Admin");
        adminConsoleButton.getStyleClass().add("admin-nav-button");
        adminConsoleButton.setVisible(initialAdmin);
        adminConsoleButton.setManaged(initialAdmin);
        adminConsoleButton.setOnAction(event -> openAdminConsole.run());

        Label walletTitle = new Label("Ví");
        walletTitle.getStyleClass().add("wallet-title");
        Label walletDetails = new Label();
        walletDetails.getStyleClass().add("wallet-detail-label");
        walletDetails.setMinWidth(0);
        walletDetails.setPrefWidth(0);
        walletDetails.setMaxWidth(240);
        javafx.scene.shape.Rectangle walletDetailsClip = new javafx.scene.shape.Rectangle();
        walletDetailsClip.widthProperty().bind(walletDetails.widthProperty());
        walletDetailsClip.heightProperty().bind(walletDetails.heightProperty());
        walletDetails.setClip(walletDetailsClip);
        HBox walletGraphic = new HBox(0, walletTitle, walletDetails);
        walletGraphic.setAlignment(Pos.CENTER_LEFT);
        Button walletButton = new Button();
        walletButton.setGraphic(walletGraphic);
        walletButton.getStyleClass().add("wallet-chip");
        walletButton.setVisible(!initialAdmin);
        walletButton.setManaged(!initialAdmin);
        walletButton.setAccessibleText("Ví tiền. Di chuột để xem số dư và nạp hoặc rút tiền.");
        var walletBalance = new AtomicReference<>(0.0);
        Timeline walletExpandAnimation = new Timeline();
        Runnable animateWalletDetails = () -> {
            walletExpandAnimation.stop();
            double width = 0;
            double opacity = 0;
            if (walletButton.isHover()) {
                walletDetails.setText(" · " + WalletDialog.formatVnd(walletBalance.get()) + " · Nạp / Rút");
                width = Math.min(240, Math.max(130, new javafx.scene.text.Text(walletDetails.getText())
                        .getLayoutBounds().getWidth() + 8));
                opacity = 1;
            }
            walletExpandAnimation.getKeyFrames().setAll(new KeyFrame(Duration.millis(240),
                    new KeyValue(walletDetails.prefWidthProperty(), width, Interpolator.EASE_BOTH),
                    new KeyValue(walletDetails.opacityProperty(), opacity, Interpolator.EASE_BOTH)));
            walletExpandAnimation.play();
        };
        walletButton.setOnMouseEntered(event -> animateWalletDetails.run());
        walletButton.setOnMouseExited(event -> animateWalletDetails.run());
        Consumer<Double> updateWalletLabel = bal -> Platform.runLater(() -> {
            walletBalance.set(bal);
            if (walletButton.isHover()) animateWalletDetails.run();
        });
        Runnable openWalletView = () -> showEmbeddedPage.accept(
                "BIDION · Ví tiền (Nạp / Rút)",
                WalletDialog.createEmbeddedView(accountService, updateWalletLabel, showMarketplace));
        walletButton.setOnAction(event -> openWalletView.run());

        // === Ô TÀI KHOẢN GỘP DROPDOWN CÓ MŨI TÊN CHỈ XUỐNG (▾) ===
        Label avatarChip = new Label(session.username().substring(0, 1).toUpperCase());
        avatarChip.getStyleClass().addAll("account-avatar",
                initialAdmin ? "avatar-admin" : (session.isSellerAccount() ? "avatar-seller" : "avatar-bidder"));
        Label nameChip = new Label(session.username());
        nameChip.getStyleClass().add("account-username");
        Label roleChip = new Label(initialAdmin ? "Admin" : (session.isSellerAccount() ? "Seller" : "Bidder"));
        roleChip.getStyleClass().addAll("role-tag",
                initialAdmin ? "role-tag-admin" : (session.isSellerAccount() ? "role-tag-seller" : "role-tag-bidder"));

        HBox accountGraphic = new HBox(8, avatarChip, nameChip, roleChip);
        accountGraphic.setAlignment(Pos.CENTER_LEFT);

        MenuItem profileMenuItem = new MenuItem("Hồ sơ cá nhân");
        MenuItem quickSwitchRoleItem = new MenuItem();
        MenuItem collectionMenuItem = new MenuItem("Bộ sưu tập vật phẩm");
        MenuItem walletMenuItem = new MenuItem("Ví tiền (Nạp / Rút)");
        MenuItem adminMenuItem = new MenuItem("Bảng điều khiển Admin");
        MenuItem logoutMenuItem = new MenuItem("Đăng xuất");
        logoutMenuItem.getStyleClass().add("menu-item-danger");

        Consumer<String> applyRoleToUi = newRole -> Platform.runLater(() -> {
            AuthenticatedSession updated = sessionRef.get().withRole(newRole);
            sessionRef.set(updated);
            activeSession = updated;
            boolean isAdmin = updated.isAdminAccount();
            boolean isSeller = updated.isSellerAccount();
            avatarChip.getStyleClass().removeAll("avatar-bidder", "avatar-seller", "avatar-admin");
            avatarChip.getStyleClass().add(isAdmin ? "avatar-admin" : (isSeller ? "avatar-seller" : "avatar-bidder"));
            roleChip.setText(isAdmin ? "Admin" : (isSeller ? "Seller" : "Bidder"));
            roleChip.getStyleClass().removeAll("role-tag-bidder", "role-tag-seller", "role-tag-admin");
            roleChip.getStyleClass().add(isAdmin ? "role-tag-admin" : (isSeller ? "role-tag-seller" : "role-tag-bidder"));
            profileMenuItem.setText(isAdmin ? "Hồ sơ Quản trị viên"
                    : (isSeller ? "Hồ sơ Gian hàng (Seller)" : "Hồ sơ Người đấu giá (Bidder)"));
            quickSwitchRoleItem.setText(isSeller
                    ? "Chuyển sang Người đấu giá (Bidder)"
                    : "Chuyển sang Người bán (Seller)");
            if (controller != null) {
                controller.updateSession(updated);
            }
        });
        applyRoleToUi.accept(session.role());

        adminMenuItem.setOnAction(event -> openAdminConsole.run());

        profileMenuItem.setOnAction(event -> showEmbeddedPage.accept(
                "BIDION · Hồ sơ tài khoản",
                ProfileDialog.createEmbeddedView(
                        accountService,
                        applyRoleToUi,
                        updateWalletLabel,
                        openAuctionInPlace,
                        showMarketplace)));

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
                        showInlineWarningBanner.accept("Chưa thể chuyển vai trò: " + ex.getMessage());
                    });
                }
            }, "Auction-Quick-Role-Switch");
            switchThread.setDaemon(true);
            switchThread.start();
        });

        Runnable openCollectionView = () -> showEmbeddedPage.accept(
                "BIDION · Bộ sưu tập vật phẩm",
                CollectionDialog.createEmbeddedView(accountService, openAuctionInPlace, showMarketplace));
        collectionMenuItem.setOnAction(event -> openCollectionView.run());

        walletMenuItem.setOnAction(event -> openWalletView.run());

        Runnable performLogout = () -> {
            detachNotificationListener();
            disposeActiveEmbeddedPage();
            activeSession = null;
            if (controller != null) {
                controller.close();
                controller = null;
            }
            if (authentication != null) {
                authentication.close();
            }
            showLogin();
        };
        logoutMenuItem.setOnAction(event -> performLogout.run());

        MenuButton accountMenu = initialAdmin
                ? new MenuButton("", accountGraphic, adminMenuItem, profileMenuItem, new SeparatorMenuItem(), logoutMenuItem)
                : new MenuButton("", accountGraphic, profileMenuItem, quickSwitchRoleItem, collectionMenuItem, walletMenuItem, new SeparatorMenuItem(), logoutMenuItem);
        accountMenu.getStyleClass().add("account-menu-button");

        // Lắng nghe thông báo Realtime ngay trong cùng cửa sổ chính
        notificationListener = response -> {
            if (response != null && response.getAction() == ActionType.NOTIFY_UPDATE) {
                String eventType = response.getData().get("eventType") != null
                        ? String.valueOf(response.getData().get("eventType")) : "";
                Object unreadObj = response.getData().get("unreadCount");
                int nextUnread = (unreadObj instanceof Number n) ? n.intValue() : unreadRef.incrementAndGet();
                Object balanceObj = response.getData().get("balance");
                Double updatedBalance = (balanceObj instanceof Number n) ? n.doubleValue() : null;
                String msg = response.getMessage();
                Platform.runLater(() -> {
                    if ("ACCOUNT_DELETED".equals(eventType) || "SESSION_REPLACED".equals(eventType)) {
                        performLogout.run();
                        if (authentication != null && msg != null) {
                            authentication.showExternalNotice(msg);
                        }
                        return;
                    }
                    if (updatedBalance != null) {
                        updateWalletLabel.accept(updatedBalance);
                    }
                    unreadRef.set(Math.max(0, nextUnread));
                    refreshNotifBadge.run();
                    if (controller != null && msg != null) {
                        controller.showNotificationBanner(msg);
                    }
                    if ("ADMIN_WARNING".equals(eventType) && msg != null) {
                        showInlineWarningBanner.accept("⚠ " + msg);
                    } else if ("WARNING_CLEARED".equals(eventType)) {
                        inlineBanner.setVisible(false);
                        inlineBanner.setManaged(false);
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

        Button marketHomeBtn = new Button("Sàn đấu giá");
        marketHomeBtn.getStyleClass().add("ghost-button");
        marketHomeBtn.setOnAction(event -> showMarketplace.run());

        Button collectionNavBtn = new Button("Bộ sưu tập");
        collectionNavBtn.getStyleClass().add("ghost-button");
        collectionNavBtn.setVisible(!initialAdmin);
        collectionNavBtn.setManaged(!initialAdmin);
        collectionNavBtn.setOnAction(event -> openCollectionView.run());

        HBox brandBox = AuctionTheme.brand();
        brandBox.setStyle("-fx-cursor: hand;");
        brandBox.setOnMouseClicked(event -> showMarketplace.run());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox navigation = new HBox(10, brandBox, marketHomeBtn, collectionNavBtn, spacer,
                AuctionTheme.themeToggle(), adminConsoleButton, notifButton, walletButton, accountMenu);
        navigation.setAlignment(Pos.CENTER_LEFT);
        navigation.getStyleClass().add("navbar");
        HBox accountBar = new HBox(navigation);
        HBox.setHgrow(navigation, Priority.ALWAYS);
        accountBar.getStyleClass().add("account-bar");

        javafx.scene.layout.VBox topStack = new javafx.scene.layout.VBox(6, accountBar, inlineBanner);
        javafx.scene.layout.VBox.setMargin(inlineBanner, new javafx.geometry.Insets(0, 18, 0, 18));

        root.setTop(topStack);
        root.setCenter(controller.getView());
        AuctionTheme.apply(root);
        stage.getScene().setRoot(root);
    }

    private void disposeActiveEmbeddedPage() {
        if (activeEmbeddedPage != null) {
            activeEmbeddedPage.dispose();
            activeEmbeddedPage = null;
        }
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
        disposeActiveEmbeddedPage();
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
        // Dùng khử răng cưa grayscale thay cho LCD ClearType mặc định trên Windows
        // để các font Google Fonts (Be Vietnam Pro, Space Grotesk, JetBrains Mono) mịn nét.
        System.setProperty("prism.lcdtext", "false");
        launch(args);
    }
}
