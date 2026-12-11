package com.auction.client.ui;

import com.auction.client.service.AccountClientService;
import com.auction.client.service.AccountClientService.CollectionItem;
import com.auction.client.service.AccountClientService.CollectionSnapshot;
import com.auction.client.service.SkinCatalog;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.TilePane;
import javafx.scene.layout.VBox;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static com.auction.client.ui.AuctionTheme.label;

/**
 * CollectionDialog: Trang Bộ sưu tập vật phẩm mà Bidder đã chiến thắng, nhúng trực tiếp
 * trong cửa sổ chính với ảnh skin độ phân giải cao, tìm kiếm, sắp xếp và khung xem chi tiết.
 */
public final class CollectionDialog {

    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private CollectionDialog() {
    }

    public static EmbeddedView createEmbeddedView(AccountClientService service,
                                                  Consumer<String> onOpenAuction,
                                                  Runnable onBack) {
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Auction-Collection-View");
            t.setDaemon(true);
            return t;
        });

        AtomicReference<List<CollectionItem>> allItemsRef = new AtomicReference<>(List.of());

        Label totalCountValue = label("—", "card-title");
        Label totalValueLabel = label("—", "card-title");
        Label topItemValue = label("—", "muted");
        topItemValue.setWrapText(true);

        VBox countTile = new VBox(4, label("TỔNG VẬT PHẨM", "eyebrow"), totalCountValue);
        countTile.getStyleClass().add("summary-tile");
        HBox.setHgrow(countTile, Priority.ALWAYS);

        VBox valueTile = new VBox(4, label("TỔNG GIÁ TRỊ SỞ HỮU", "eyebrow"), totalValueLabel);
        valueTile.getStyleClass().add("summary-tile");
        HBox.setHgrow(valueTile, Priority.ALWAYS);

        VBox topTile = new VBox(4, label("VẬT PHẨM GIÁ TRỊ NHẤT", "eyebrow"), topItemValue);
        topTile.getStyleClass().add("summary-tile");
        HBox.setHgrow(topTile, Priority.ALWAYS);

        HBox summaryRow = new HBox(12, countTile, valueTile, topTile);

        TextField searchField = new TextField();
        searchField.setPromptText("Tìm theo tên vật phẩm, người bán, mô tả hoặc mã phiên…");
        HBox.setHgrow(searchField, Priority.ALWAYS);

        ComboBox<String> sortBox = new ComboBox<>();
        sortBox.getItems().addAll(
                "Mới thắng gần nhất",
                "Giá trị cao nhất",
                "Giá trị thấp nhất",
                "Tên A → Z");
        sortBox.getSelectionModel().selectFirst();

        Button refreshBtn = new Button("Làm mới");
        refreshBtn.getStyleClass().add("secondary-button");

        HBox filterBar = new HBox(10, searchField, sortBox, refreshBtn);
        filterBar.setAlignment(Pos.CENTER_LEFT);

        Label statusLabel = new Label("Đang tải bộ sưu tập của bạn…");
        statusLabel.getStyleClass().add("message");
        statusLabel.setWrapText(true);

        // Khung xem chi tiết vật phẩm (mở mượt ngay trong trang khi bấm "Xem chi tiết")
        VBox detailPanel = new VBox(12);
        detailPanel.getStyleClass().add("notif-card");
        detailPanel.setPadding(new Insets(16));
        detailPanel.setVisible(false);
        detailPanel.setManaged(false);

        Consumer<CollectionItem> showItemDetail = item -> {
            detailPanel.getChildren().clear();
            if (item == null) {
                detailPanel.setVisible(false);
                detailPanel.setManaged(false);
                return;
            }

            StackPane previewArt = buildArtwork(item.title(), 0, 320, 190);
            previewArt.setMinWidth(280);
            previewArt.setPrefWidth(320);

            Label ownedBadge = label("ĐÃ SỞ HỮU · THẮNG ĐẤU GIÁ", "product-badge");
            ownedBadge.getStyleClass().add("status-running");

            Label titleLbl = label(item.title(), "card-title");
            titleLbl.setWrapText(true);

            Label priceLbl = label(WalletDialog.formatVnd(item.winningPrice()), "product-price");

            String sellerDisplay = (item.sellerUsername() != null && !item.sellerUsername().isBlank())
                    ? "@" + item.sellerUsername()
                    : (item.sellerId() != null && !item.sellerId().isBlank() ? item.sellerId() : "Người bán");
            Label metaLbl = label(
                    "Người bán: " + sellerDisplay
                            + "  ·  Thời gian thắng: " + formatDateTime(item.wonAt())
                            + "  ·  Mã phiên: " + item.auctionId()
                            + "  ·  Mã lưu kho: " + item.id(),
                    "muted");
            metaLbl.setWrapText(true);

            String descText = (item.description() != null && !item.description().isBlank())
                    ? item.description()
                    : "Vật phẩm chính hãng đã được xác nhận thanh toán và chuyển quyền sở hữu vào kho cá nhân của bạn.";
            Label descLbl = label(descText, "subtitle");
            descLbl.setWrapText(true);

            Button openAuctionBtn = new Button("Xem phiên đấu giá gốc →");
            openAuctionBtn.getStyleClass().add("secondary-button");
            openAuctionBtn.setOnAction(e -> {
                if (onOpenAuction != null && item.auctionId() != null && !item.auctionId().isBlank()) {
                    onOpenAuction.accept(item.auctionId());
                }
            });

            Button closeDetailBtn = new Button("Đóng chi tiết");
            closeDetailBtn.getStyleClass().add("ghost-button");
            closeDetailBtn.setOnAction(e -> {
                detailPanel.setVisible(false);
                detailPanel.setManaged(false);
            });

            HBox detailActions = new HBox(10, openAuctionBtn, closeDetailBtn);
            detailActions.setAlignment(Pos.CENTER_LEFT);

            VBox infoCol = new VBox(8, ownedBadge, titleLbl, priceLbl, metaLbl, descLbl, detailActions);
            HBox.setHgrow(infoCol, Priority.ALWAYS);

            HBox detailLayout = new HBox(18, previewArt, infoCol);
            detailLayout.setAlignment(Pos.CENTER_LEFT);

            detailPanel.getChildren().addAll(label("CHI TIẾT VẬT PHẨM TRONG BỘ SƯU TẬP", "eyebrow"), detailLayout);
            detailPanel.setVisible(true);
            detailPanel.setManaged(true);
        };

        TilePane grid = new TilePane();
        grid.setHgap(16);
        grid.setVgap(16);
        grid.setPrefTileWidth(272);
        grid.setTileAlignment(Pos.TOP_LEFT);

        VBox emptyBox = new VBox(12);
        emptyBox.setAlignment(Pos.CENTER);
        emptyBox.setPadding(new Insets(36, 20, 36, 20));
        emptyBox.getStyleClass().add("notif-card");
        Label emptyTitle = label("Chưa có vật phẩm nào trong bộ sưu tập", "card-title");
        Label emptyHint = label(
                "Khi bạn chiến thắng bất kỳ phiên đấu giá nào, vật phẩm sẽ tự động được lưu vĩnh viễn tại đây để bạn chiêm ngưỡng bất cứ lúc nào.",
                "muted");
        emptyHint.setWrapText(true);
        Button exploreBtn = new Button("Khám phá sàn đấu giá →");
        exploreBtn.getStyleClass().add("primary-button");
        exploreBtn.setOnAction(e -> {
            if (onBack != null) {
                onBack.run();
            }
        });
        emptyBox.getChildren().addAll(emptyTitle, emptyHint, exploreBtn);
        emptyBox.setVisible(false);
        emptyBox.setManaged(false);

        StackPane contentStack = new StackPane(grid, emptyBox);
        contentStack.setAlignment(Pos.TOP_LEFT);

        ScrollPane gridScroll = new ScrollPane(contentStack);
        gridScroll.setFitToWidth(true);
        gridScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        gridScroll.setMinHeight(320);
        VBox.setVgrow(gridScroll, Priority.ALWAYS);

        Runnable renderGrid = () -> {
            List<CollectionItem> source = allItemsRef.get();
            String query = searchField.getText() != null ? searchField.getText().trim().toLowerCase(Locale.ROOT) : "";
            List<CollectionItem> filtered = new ArrayList<>();
            for (CollectionItem item : source) {
                if (query.isEmpty()
                        || item.title().toLowerCase(Locale.ROOT).contains(query)
                        || item.description().toLowerCase(Locale.ROOT).contains(query)
                        || item.auctionId().toLowerCase(Locale.ROOT).contains(query)
                        || item.sellerUsername().toLowerCase(Locale.ROOT).contains(query)) {
                    filtered.add(item);
                }
            }

            String sortMode = sortBox.getValue();
            if ("Giá trị cao nhất".equals(sortMode)) {
                filtered.sort(Comparator.comparingDouble(CollectionItem::winningPrice).reversed());
            } else if ("Giá trị thấp nhất".equals(sortMode)) {
                filtered.sort(Comparator.comparingDouble(CollectionItem::winningPrice));
            } else if ("Tên A → Z".equals(sortMode)) {
                filtered.sort(Comparator.comparing(item -> item.title().toLowerCase(Locale.ROOT)));
            } else {
                filtered.sort(Comparator.comparing(CollectionItem::wonAt).reversed());
            }

            grid.getChildren().clear();
            if (filtered.isEmpty()) {
                emptyTitle.setText(source.isEmpty()
                        ? "Chưa có vật phẩm nào trong bộ sưu tập"
                        : "Không tìm thấy vật phẩm phù hợp");
                emptyHint.setText(source.isEmpty()
                        ? "Khi bạn chiến thắng bất kỳ phiên đấu giá nào, vật phẩm sẽ tự động được lưu vĩnh viễn tại đây để bạn chiêm ngưỡng bất cứ lúc nào."
                        : "Thử thay đổi từ khóa tìm kiếm để xem toàn bộ vật phẩm bạn đang sở hữu.");
                exploreBtn.setVisible(source.isEmpty());
                exploreBtn.setManaged(source.isEmpty());
                emptyBox.setVisible(true);
                emptyBox.setManaged(true);
                return;
            }

            emptyBox.setVisible(false);
            emptyBox.setManaged(false);

            int idx = 0;
            for (CollectionItem item : filtered) {
                StackPane art = buildArtwork(item.title(), idx++, 248, 150);

                Label badge = label("ĐÃ SỞ HỮU", "product-badge");
                badge.getStyleClass().add("status-running");

                Label title = label(item.title(), "product-title");
                title.setWrapText(true);
                title.setMinHeight(44);

                Label priceLabel = label(WalletDialog.formatVnd(item.winningPrice()), "product-price");

                String sellerText = (item.sellerUsername() != null && !item.sellerUsername().isBlank())
                        ? "Từ @" + item.sellerUsername()
                        : "Mã phiên: " + item.auctionId();
                Label meta = label(sellerText + " · " + formatDateTime(item.wonAt()), "form-hint");
                meta.setWrapText(true);

                Button inspectBtn = new Button("Xem chi tiết");
                inspectBtn.getStyleClass().add("secondary-button");
                inspectBtn.setMaxWidth(Double.MAX_VALUE);
                inspectBtn.setOnAction(e -> showItemDetail.accept(item));

                VBox details = new VBox(8, badge, title, label("Giá thắng cuộc", "muted"), priceLabel, meta, inspectBtn);
                details.getStyleClass().add("product-details");

                VBox card = new VBox(art, details);
                card.prefWidthProperty().bind(grid.prefTileWidthProperty());
                card.maxWidthProperty().bind(grid.prefTileWidthProperty());
                card.getStyleClass().add("product-card");
                card.setStyle("-fx-cursor: hand;");
                card.setOnMouseClicked(e -> showItemDetail.accept(item));
                grid.getChildren().add(card);
            }
        };

        searchField.textProperty().addListener((obs, oldVal, newVal) -> renderGrid.run());
        sortBox.valueProperty().addListener((obs, oldVal, newVal) -> renderGrid.run());

        Runnable loadCollection = () -> {
            refreshBtn.setDisable(true);
            setStatus(statusLabel, "Đang tải bộ sưu tập vật phẩm của bạn…", true);
            Task<CollectionSnapshot> task = new Task<>() {
                @Override
                protected CollectionSnapshot call() throws Exception {
                    return service.getCollection();
                }
            };
            task.setOnSucceeded(e -> {
                refreshBtn.setDisable(false);
                CollectionSnapshot snap = task.getValue();
                List<CollectionItem> items = snap.items() != null ? snap.items() : List.of();
                allItemsRef.set(items);

                totalCountValue.setText(items.size() + " vật phẩm");
                totalValueLabel.setText(WalletDialog.formatVnd(snap.totalValue()));
                CollectionItem highest = items.stream()
                        .max(Comparator.comparingDouble(CollectionItem::winningPrice))
                        .orElse(null);
                if (highest != null) {
                    topItemValue.setText(highest.title() + " (" + WalletDialog.formatVnd(highest.winningPrice()) + ")");
                } else {
                    topItemValue.setText("Chưa có vật phẩm");
                }
                statusLabel.setText("");
                renderGrid.run();
            });
            task.setOnFailed(e -> {
                refreshBtn.setDisable(false);
                String msg = task.getException() != null && task.getException().getMessage() != null
                        ? task.getException().getMessage()
                        : "Không thể kết nối máy chủ.";
                setStatus(statusLabel, "Không thể tải bộ sưu tập: " + msg, false);
            });
            executor.execute(task);
        };

        refreshBtn.setOnAction(e -> loadCollection.run());

        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);
        HBox topHeader = new HBox(12, EmbeddedView.backHeader("← Quay lại sàn đấu giá", onBack));
        topHeader.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(14,
                topHeader,
                label("KHO VẬT PHẨM CÁ NHÂN", "eyebrow"),
                label("Bộ sưu tập vật phẩm đã thắng", "card-title"),
                summaryRow,
                filterBar,
                statusLabel,
                detailPanel,
                gridScroll);
        card.setPadding(new Insets(22));
        card.getStyleClass().add("auth-card");

        loadCollection.run();
        return new EmbeddedView(EmbeddedView.wrapFullHeightPage(card, 1140), executor::shutdownNow);
    }

    private static StackPane buildArtwork(String title, int colorIndex, double width, double height) {
        StackPane artwork = new StackPane();
        artwork.getStyleClass().addAll("product-art", "product-art-" + (Math.abs(colorIndex) % 3));
        var catalogSkin = SkinCatalog.findByTitle(title);
        if (catalogSkin.isPresent()) {
            artwork.getChildren().add(SkinPicker.image(catalogSkin.get(), width, height));
        } else {
            artwork.getChildren().add(ProductArtwork.create(title != null ? title : "Vật phẩm"));
        }
        return artwork;
    }

    private static String formatDateTime(String iso) {
        if (iso == null || iso.isBlank()) {
            return "—";
        }
        try {
            return LocalDateTime.parse(iso.trim()).format(DISPLAY_TIME);
        } catch (Exception e) {
            String normalized = iso.replace('T', ' ');
            return normalized.substring(0, Math.min(16, normalized.length()));
        }
    }

    private static void setStatus(Label label, String text, boolean success) {
        label.getStyleClass().removeAll("message-error", "message-success");
        label.setText(text);
        if (text != null && !text.isBlank()) {
            label.getStyleClass().add(success ? "message-success" : "message-error");
        }
    }
}
