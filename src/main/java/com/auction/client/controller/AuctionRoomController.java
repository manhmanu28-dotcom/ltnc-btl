package com.auction.client.controller;

import com.auction.client.model.AuthenticatedSession;
import com.auction.client.model.AuctionRoomSnapshot;
import com.auction.client.service.AuctionRoomService;
import com.auction.client.service.SkinCatalog;
import com.auction.client.ui.AuctionTheme;
import com.auction.client.ui.PriceChartSupport;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.util.Duration;
import java.text.NumberFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import static com.auction.client.ui.AuctionTheme.label;

public final class AuctionRoomController implements AutoCloseable {
    private final BorderPane view = new BorderPane();
    private final AuthenticatedSession session;
    private final AuctionRoomService service;
    private final NumberFormat money = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("vi-VN"));
    private final Label title = label("Đang tải sản phẩm…", "market-title");
    private final Label description = label("", "muted");
    private final Label status = label("Đang tải phiên…", "status-running");
    private final Label connection = label("Đang đăng ký theo dõi phiên…", "form-hint");
    private final Label price = label("—", "demo-price");
    private final Label leader = label("", "muted");
    private final Label countdown = label("—", "demo-clock");
    private final Label rules = label("", "form-hint");
    private final Label feedback = label("Giá đặt sẽ được server kiểm tra trước khi chấp nhận.", "muted");
    private final Label bidCount = label("0 lượt trả giá", "muted");
    private final TextField amount = new TextField();
    private final Button submit = new Button("Đặt giá ngay");
    private final TextField autoBidMax = new TextField();
    private final Button autoBidSubmit = new Button("Bật Auto-Bid");
    private final Button stopAuctionButton = new Button("Dừng phiên & Chốt giá ngay");
    private final Button sellerProfileButton = new Button("Xem trang người bán & Theo dõi →");
    private final HBox increments = new HBox(8);
    private final VBox bidControls = new VBox(12);
    private final VBox history = new VBox(8);
    private final StackPane artwork = new StackPane();
    private final PriceChartSupport.TimeAxis timeAxis = PriceChartSupport.createTimeAxis();
    private final XYChart.Series<Number, Number> series = new XYChart.Series<>();
    private final Timeline timer;
    private ParallelTransition entrance;
    private AuctionRoomSnapshot snapshot;
    private boolean busy;
    private boolean ready;
    private boolean closed;
    private String imageTitle;

    public AuctionRoomController(AuthenticatedSession session, String auctionId, Runnable onExit) {
        this(session, auctionId, onExit, null);
    }

    public AuctionRoomController(AuthenticatedSession session, String auctionId,
                                 Runnable onExit,
                                 java.util.function.Consumer<String> onOpenSellerProfile) {
        this.session = session;
        service = new AuctionRoomService(session.client(), auctionId,
                value -> Platform.runLater(() -> { if (!closed) apply(value); }),
                error -> Platform.runLater(() -> {
                    if (closed) return;
                    ready = false;
                    connection.setText("Không thể đồng bộ phiên. Bấm Đồng bộ lại để thử.");
                    feedback.setText(error.getMessage());
                    updateControls();
                }));
        Button back = new Button("← Quay lại sàn đấu giá");
        back.getStyleClass().add("ghost-button");
        back.setOnAction(event -> onExit.run());
        Button refresh = new Button("Đồng bộ lại");
        refresh.getStyleClass().add("secondary-button");
        refresh.setOnAction(event -> service.refresh());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox nav = new HBox(12, back, label("PHIÊN / " + auctionId, "eyebrow"), spacer, refresh);
        nav.setAlignment(Pos.CENTER_LEFT);
        nav.getStyleClass().addAll("navbar", "live-room-header");

        title.setWrapText(true);
        description.setWrapText(true);
        artwork.getStyleClass().add("demo-artwork");
        artwork.setMinHeight(180);
        artwork.setPrefHeight(230);
        sellerProfileButton.getStyleClass().add("seller-link-button");
        sellerProfileButton.setVisible(false);
        sellerProfileButton.setManaged(false);
        sellerProfileButton.setOnAction(event -> {
            if (snapshot != null && !snapshot.sellerId().isBlank() && onOpenSellerProfile != null) {
                onOpenSellerProfile.accept(snapshot.sellerId());
            }
        });
        VBox details = new VBox(12, label("Thông tin sản phẩm", "ticket-title"), description, sellerProfileButton);
        details.getStyleClass().add("demo-card");
        VBox left = new VBox(14, status, title, artwork, buildChart(), details);
        left.setMinWidth(0);
        VBox right = buildBidding();
        right.setMinWidth(0);
        GridPane columns = new GridPane();
        columns.setHgap(20);
        ColumnConstraints main = new ColumnConstraints();
        main.setPercentWidth(58);
        ColumnConstraints side = new ColumnConstraints();
        side.setPercentWidth(42);
        columns.getColumnConstraints().addAll(main, side);
        columns.add(left, 0, 0);
        columns.add(right, 1, 0);
        view.widthProperty().addListener((observable, before, width) -> {
            boolean compact = width.doubleValue() < 860;
            main.setPercentWidth(compact ? 100 : 58);
            side.setPercentWidth(compact ? 0 : 42);
            GridPane.setColumnIndex(right, compact ? 0 : 1);
            GridPane.setRowIndex(right, compact ? 1 : 0);
            columns.setVgap(compact ? 18 : 0);
        });
        connection.setWrapText(true);
        VBox content = new VBox(14, connection, columns);
        content.setMaxWidth(1240);
        content.getStyleClass().addAll("demo-content", "live-room-content");
        StackPane centeredWrapper = new StackPane(content);
        StackPane.setAlignment(content, Pos.TOP_CENTER);
        ScrollPane scroll = new ScrollPane(centeredWrapper);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("auth-scroll");
        view.setTop(nav);
        view.setCenter(scroll);
        view.getStyleClass().addAll("demo-page", "live-room-page");
        AuctionTheme.apply(view);
        timer = new Timeline(new KeyFrame(Duration.millis(100), event -> tick()));
        timer.setCycleCount(Timeline.INDEFINITE);
        timer.play();
        updateControls();
        service.start();
    }

    private VBox buildChart() {
        NumberAxis x = timeAxis.axis();
        NumberAxis y = new NumberAxis();
        y.setLabel("Giá (triệu đồng)");
        y.setForceZeroInRange(false);
        y.setMinorTickVisible(false);
        LineChart<Number, Number> chart = new LineChart<>(x, y);
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        chart.setHorizontalZeroLineVisible(false);
        chart.setVerticalZeroLineVisible(false);
        chart.setMinWidth(0);
        chart.setMinHeight(220);
        chart.setPrefHeight(240);
        chart.getData().add(series);
        chart.getStyleClass().add("demo-price-chart");
        VBox card = new VBox(8, label("Diễn biến giá", "ticket-title"), chart);
        card.setMinWidth(0);
        card.getStyleClass().add("demo-card");
        return card;
    }

    private VBox buildBidding() {
        amount.setPromptText("Nhập số tiền bằng đồng, ví dụ 5500000");
        amount.setAccessibleText("Giá muốn đặt, đơn vị đồng");
        amount.setOnAction(event -> placeBid());
        for (int steps : new int[]{1, 2, 5}) {
            Button quick = new Button("+" + steps + " bước");
            quick.getStyleClass().add("secondary-button");
            quick.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(quick, Priority.ALWAYS);
            quick.setOnAction(event -> {
                if (snapshot != null) amount.setText(input(Math.max(snapshot.minimumNextBid(),
                        snapshot.highest() + steps * snapshot.increment())));
            });
            increments.getChildren().add(quick);
        }
        submit.getStyleClass().add("primary-button");
        submit.setMaxWidth(Double.MAX_VALUE);
        submit.setOnAction(event -> placeBid());

        autoBidMax.setPromptText("Giá trần tối đa, ví dụ 12000000");
        autoBidMax.setAccessibleText("Mức giá tối đa Auto-Bid được phép đặt, đơn vị đồng");
        autoBidMax.setOnAction(event -> registerAutoBid());
        autoBidSubmit.getStyleClass().add("secondary-button");
        autoBidSubmit.setMaxWidth(Double.MAX_VALUE);
        autoBidSubmit.setOnAction(event -> registerAutoBid());

        stopAuctionButton.getStyleClass().add("primary-button");
        stopAuctionButton.setStyle("-fx-background-color: #d97706; -fx-text-fill: white;");
        stopAuctionButton.setMaxWidth(Double.MAX_VALUE);
        stopAuctionButton.setVisible(false);
        stopAuctionButton.setManaged(false);
        stopAuctionButton.setOnAction(event -> stopAuctionEarly());

        rules.setWrapText(true);
        leader.setWrapText(true);
        feedback.setWrapText(true);
        Label autoBidHint = label("Auto-Bid tự nâng giá theo bước giá của phiên, không vượt quá giá trần.", "form-hint");
        autoBidHint.setWrapText(true);
        bidControls.getChildren().setAll(amount, increments, submit,
                new Separator(), label("ĐẤU GIÁ TỰ ĐỘNG", "eyebrow"), autoBidMax, autoBidHint, autoBidSubmit);
        VBox bid = new VBox(12, label("THỜI GIAN CÒN LẠI", "eyebrow"), countdown,
                new Separator(), label("GIÁ CAO NHẤT HIỆN TẠI", "eyebrow"), price,
                leader, rules, bidControls, stopAuctionButton, feedback);
        bid.getStyleClass().add("demo-card");
        ScrollPane historyScroll = new ScrollPane(history);
        historyScroll.setFitToWidth(true);
        historyScroll.setPrefHeight(240);
        historyScroll.getStyleClass().add("auth-scroll");
        VBox activity = new VBox(10, label("Lịch sử trả giá", "ticket-title"), bidCount, historyScroll);
        activity.getStyleClass().add("demo-card");
        return new VBox(14, bid, activity);
    }

    private void apply(AuctionRoomSnapshot value) {
        boolean outbid = snapshot != null && session.username().equals(snapshot.winner())
                && !session.username().equals(value.winner());
        boolean changedPrice = snapshot == null || snapshot.minimumNextBid() != value.minimumNextBid();
        snapshot = value;
        ready = true;
        title.setText(value.title());
        description.setText(value.description());
        boolean hasSeller = value.sellerId() != null && !value.sellerId().isBlank();
        sellerProfileButton.setVisible(hasSeller);
        sellerProfileButton.setManaged(hasSeller);
        price.setText(money.format(value.highest()));
        leader.setText(value.winner().isBlank() ? "Chưa có người trả giá"
                : "Đang dẫn đầu: " + value.winner() + (session.username().equals(value.winner()) ? " (Bạn)" : ""));
        rules.setText("Khởi điểm: " + money.format(value.startingPrice()) + "\nBước giá: "
                + money.format(value.increment()) + "\nGiá tối thiểu tiếp theo: " + money.format(value.minimumNextBid()));
        status.setText(switch (value.status()) {
            case "RUNNING" -> "● ĐANG ĐẤU GIÁ";
            case "OPEN" -> "● CHƯA BẮT ĐẦU";
            case "FINISHED" -> "● ĐÃ KẾT THÚC";
            case "PAID" -> "● ĐÃ THANH TOÁN";
            case "CANCELED" -> "● ĐÃ HỦY";
            default -> value.status();
        });
        connection.setText("● Đã kết nối · Đang nhận cập nhật trực tiếp từ server");
        if (changedPrice) amount.setText(input(value.minimumNextBid()));
        if (outbid) feedback.setText("Có người vừa vượt giá bạn. Giá đã được cập nhật.");
        if ("FINISHED".equals(value.status()) || "PAID".equals(value.status())) {
            feedback.setText(value.winner().isBlank() ? "Phiên kết thúc, chưa có người thắng."
                    : "Người thắng: " + value.winner() + " · " + money.format(value.highest()));
        } else if ("CANCELED".equals(value.status())) {
            feedback.setText("Phiên đấu giá đã bị hủy.");
        } else if (isSellerView()) {
            feedback.setText(sellerNoticeText());
        }
        renderHistory(value);
        if (!value.title().equals(imageTitle)) {
            imageTitle = value.title();
            artwork.getChildren().setAll(label("SẢN PHẨM ĐẤU GIÁ", "eyebrow"));
            SkinCatalog.findByTitle(value.title()).ifPresent(skin -> {
                var resource = getClass().getResource(skin.imagePath());
                if (resource == null) return;
                ImageView image = new ImageView(new Image(resource.toExternalForm()));
                image.setPreserveRatio(true);
                image.setManaged(false);
                image.fitWidthProperty().bind(artwork.widthProperty().subtract(32));
                image.setFitHeight(230);
                image.layoutXProperty().bind(javafx.beans.binding.Bindings.createDoubleBinding(
                        () -> (artwork.getWidth() - image.getBoundsInLocal().getWidth()) / 2,
                        artwork.widthProperty(), image.boundsInLocalProperty()));
                image.layoutYProperty().bind(javafx.beans.binding.Bindings.createDoubleBinding(
                        () -> (artwork.getHeight() - image.getBoundsInLocal().getHeight()) / 2,
                        artwork.heightProperty(), image.boundsInLocalProperty()));
                artwork.getChildren().setAll(image);
            });
        }
        tick();
    }

    private void renderHistory(AuctionRoomSnapshot value) {
        history.getChildren().clear();
        series.getData().clear();

        List<AuctionRoomSnapshot.Bid> bids = value.bids();
        LocalDateTime baseTime = bids.isEmpty()
                ? (value.serverTime() != null ? value.serverTime() : LocalDateTime.now())
                : bids.get(0).time();
        boolean multiDay = !bids.isEmpty()
                && Math.abs(java.time.Duration.between(baseTime, bids.get(bids.size() - 1).time()).toHours()) >= 24;
        timeAxis.reset(baseTime, multiDay);

        series.getData().add(PriceChartSupport.createPoint(
                0.0,
                value.startingPrice(),
                "Giá khởi điểm · " + money.format(value.startingPrice())
                        + "\n" + baseTime.format(PriceChartSupport.TIME_FORMAT)));

        for (var bid : bids) {
            double offset = timeAxis.offsetSeconds(bid.time());
            String tip = bid.bidder() + " · " + money.format(bid.amount())
                    + "\n" + bid.time().format(DateTimeFormatter.ofPattern("dd/MM HH:mm:ss"));
            series.getData().add(PriceChartSupport.createPoint(offset, bid.amount(), tip));

            Label row = label(bid.bidder() + " · " + money.format(bid.amount()) + "\n"
                    + bid.time().format(DateTimeFormatter.ofPattern("dd/MM HH:mm:ss")), "demo-bid-row");
            row.setWrapText(true);
            history.getChildren().add(0, row);
        }
        bidCount.setText(bids.size() + " lượt trả giá");
        if (bids.isEmpty()) history.getChildren().add(label("Chưa có lượt trả giá.", "muted"));
    }

    private void placeBid() {
        if (isSellerView() || submit.isDisabled() || snapshot == null) return;
        double value;
        try {
            String text = amount.getText().strip();
            if (!text.matches("[0-9]+(\\.[0-9]{1,2})?")) throw new IllegalArgumentException();
            value = Double.parseDouble(text);
            if (!Double.isFinite(value) || value < snapshot.minimumNextBid()) throw new IllegalArgumentException();
        } catch (IllegalArgumentException error) {
            feedback.setText("Nhập số tiền bằng chữ số, tối thiểu " + money.format(snapshot.minimumNextBid()) + ".");
            return;
        }
        busy = true;
        updateControls();
        feedback.setText("Đang chờ server xác nhận giá…");
        service.placeBid(value).whenComplete((message, error) -> Platform.runLater(() -> {
            if (closed) return;
            busy = false;
            if (error != null) {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                feedback.setText(cause.getMessage());
                service.refresh();
            } else if (snapshot != null && "RUNNING".equals(snapshot.status())) {
                feedback.setText(message + (session.username().equals(snapshot.winner())
                        ? " Bạn đang dẫn đầu." : " Giá mới nhất đã được đồng bộ."));
            }
            updateControls();
        }));
    }

    private void registerAutoBid() {
        if (isSellerView() || autoBidSubmit.isDisabled() || snapshot == null) return;
        double maxBid;
        try {
            String text = autoBidMax.getText().strip();
            if (!text.matches("[0-9]+(\\.[0-9]{1,2})?")) throw new IllegalArgumentException();
            maxBid = Double.parseDouble(text);
            if (!Double.isFinite(maxBid) || maxBid < snapshot.minimumNextBid()) throw new IllegalArgumentException();
        } catch (IllegalArgumentException error) {
            feedback.setText("Giá trần phải là số hợp lệ và ít nhất " + money.format(snapshot.minimumNextBid()) + ".");
            return;
        }
        busy = true;
        updateControls();
        feedback.setText("Đang đăng ký Auto-Bid với giá trần " + money.format(maxBid) + "…");
        service.registerAutoBid(maxBid, snapshot.increment()).whenComplete((message, error) -> Platform.runLater(() -> {
            if (closed) return;
            busy = false;
            if (error != null) {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                feedback.setText(cause.getMessage());
                service.refresh();
            } else {
                feedback.setText(message + " Giá trần: " + money.format(maxBid) + ".");
            }
            updateControls();
        }));
    }

    private void stopAuctionEarly() {
        if (!isOwnAuction() || stopAuctionButton.isDisabled() || snapshot == null) return;

        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Xác nhận dừng phiên đấu giá");
        confirm.setHeaderText("Bạn chắc chắn muốn dừng phiên \"" + snapshot.title() + "\" ngay bây giờ?");
        confirm.setContentText(snapshot.winner().isBlank()
                ? "Phiên hiện chưa có người trả giá và sẽ kết thúc ngay lập tức mà không có người thắng."
                : "Phiên sẽ kết thúc ngay lập tức và chốt người thắng cuộc là "
                        + snapshot.winner() + " với mức giá " + money.format(snapshot.highest()) + ".");

        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }

        busy = true;
        updateControls();
        feedback.setText("Đang gửi yêu cầu dừng phiên tới server…");
        service.closeAuction().whenComplete((message, error) -> Platform.runLater(() -> {
            if (closed) return;
            busy = false;
            if (error != null) {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                feedback.setText(cause.getMessage());
                service.refresh();
            } else {
                feedback.setText(message);
            }
            updateControls();
        }));
    }

    private long remainingSeconds() {
        if (snapshot == null) return 0;
        return snapshot.remainingSeconds(System.nanoTime());
    }

    private void tick() {
        if (snapshot != null) {
            long seconds = remainingSeconds();
            countdown.setText(String.format("%02d : %02d : %02d", seconds / 3600, seconds / 60 % 60, seconds % 60));
            if (seconds == 0 && "RUNNING".equals(snapshot.status())) {
                connection.setText("Đang chờ server xác nhận kết thúc hoặc gia hạn phiên…");
            }
        }
        if (!session.client().isConnected()) {
            ready = false;
            connection.setText("● Mất kết nối server. Rời phòng và đăng nhập lại để kết nối.");
        }
        updateControls();
    }

    private boolean isOwnAuction() {
        return session != null && snapshot != null
                && !session.userId().isBlank()
                && !snapshot.sellerId().isBlank()
                && session.userId().equals(snapshot.sellerId());
    }

    private boolean isSellerView() {
        return (session != null && (session.isSellerAccount() || session.isAdminAccount())) || isOwnAuction();
    }

    private String sellerNoticeText() {
        if (session != null && session.isAdminAccount()) {
            return "Tài khoản Quản trị viên (Admin) chỉ giám sát phiên đấu giá, không tham gia đặt giá.";
        }
        return isOwnAuction()
                ? "Bạn là người bán của phiên đấu giá này nên chỉ có thể theo dõi diễn biến giá."
                : "Tài khoản Người bán (Seller) chỉ có thể theo dõi phiên, không thể tham gia đặt giá.";
    }

    private void updateControls() {
        boolean hideBidding = isSellerView();
        bidControls.setVisible(!hideBidding);
        bidControls.setManaged(!hideBidding);

        boolean canStopOwnAuction = isOwnAuction()
                && snapshot != null
                && "RUNNING".equals(snapshot.status());
        stopAuctionButton.setVisible(canStopOwnAuction);
        stopAuctionButton.setManaged(canStopOwnAuction);
        stopAuctionButton.setDisable(!canStopOwnAuction || !ready || busy || !session.client().isConnected());
        stopAuctionButton.setText(busy ? "Đang dừng phiên…" : "Dừng phiên & Chốt giá ngay");

        if (hideBidding && (snapshot == null || "RUNNING".equals(snapshot.status()) || "OPEN".equals(snapshot.status()))) {
            feedback.setText(sellerNoticeText());
        }
        boolean disabled = hideBidding || !ready || busy || !session.client().isConnected() || snapshot == null
                || !"RUNNING".equals(snapshot.status()) || remainingSeconds() == 0;
        submit.setDisable(disabled);
        autoBidSubmit.setDisable(disabled);
        amount.setDisable(disabled);
        autoBidMax.setDisable(disabled);
        increments.setDisable(disabled);
        submit.setText(busy ? "Đang gửi giá…" : "Đặt giá ngay");
        autoBidSubmit.setText(busy ? "Đang đăng ký…" : "Bật Auto-Bid");
    }

    private String input(double value) { return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString(); }
    public Parent getView() { return view; }

    public void playEntrance() {
        if (closed) return;
        if (entrance != null) entrance.stop();
        FadeTransition header = new FadeTransition(Duration.millis(220), view.getTop());
        header.setFromValue(0);
        header.setToValue(1);
        FadeTransition content = new FadeTransition(Duration.millis(320), view.getCenter());
        content.setFromValue(0);
        content.setToValue(1);
        TranslateTransition slide = new TranslateTransition(Duration.millis(320), view.getCenter());
        slide.setFromY(14);
        slide.setToY(0);
        slide.setInterpolator(Interpolator.EASE_OUT);
        entrance = new ParallelTransition(header, content, slide);
        entrance.play();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (entrance != null) entrance.stop();
        timer.stop();
        service.close();
    }
}
