package com.auction.server.model.item;

import com.auction.server.model.entity.BaseEntity;

/**
 * Item: Lớp trừu tượng gốc cho mọi vật phẩm đấu giá CS2 trên sàn BIDION (Abstraction & Polymorphism).
 * Phân cấp thành 4 lớp con theo đúng 4 nhóm vũ khí/vật phẩm trong kho CS2:
 * - RifleItem  : Súng trường & Súng bắn tỉa (AK-47, M4A4, M4A1-S, AWP...)
 * - PistolItem : Súng lục (USP-S, Glock-18, Desert Eagle, P250...)
 * - KnifeItem  : Dao cận chiến hạng hiếm ★ (Karambit, Butterfly Knife, M9 Bayonet...)
 * - GloveItem  : Găng tay hạng hiếm ★ (Sport Gloves, Specialist Gloves...)
 */
public abstract class Item extends BaseEntity {
    private String title;
    private String description;
    private double startingPrice;

    public Item(String id, String title, String description, double startingPrice) {
        super(id);
        setTitle(title);
        setDescription(description);
        setStartingPrice(startingPrice);
    }

    protected static void validateTradePrice(double tradePrice) {
        if (!Double.isFinite(tradePrice) || tradePrice < 0.0) {
            throw new IllegalArgumentException("Giá trị giao dịch để tính phí giám định phải là số hữu hạn không âm!");
        }
    }

    // --- CÁC PHƯƠNG THỨC ĐA HÌNH (Polymorphism) ---

    /**
     * Mã phân loại vật phẩm CS2 lưu xuống CSDL và truyền qua JSON (RIFLE, PISTOL, KNIFE, GLOVE).
     */
    public abstract String getCategoryCode();

    /**
     * Mỗi hạng mục skin CS2 có mức phí giám định Float/Pattern & bảo hiểm ký quỹ giao dịch khác nhau:
     * - PistolItem : Phí cơ bản thấp cho súng phụ.
     * - RifleItem  : Phí giám định Float & độ nguyên vẹn Sticker cho súng chủ lực.
     * - GloveItem  : Phí giám định bề mặt & bảo hiểm ký quỹ vật phẩm hiếm ★.
     * - KnifeItem  : Phí giám định Pattern Index / Doppler / Fade cao cấp cho dao hiếm ★.
     */
    public abstract double calculateInspectionFee(double tradePrice);

    /**
     * Trả về thông tin đặc thù của từng nhóm vật phẩm CS2 để hiển thị và ghi nhận hồ sơ sản phẩm.
     */
    public abstract String getSpecificDetails();

    @Override
    public String printInfo() {
        return String.format("Item[ID=%s, Nhóm=%s, Tên='%s', Giá khởi điểm=%,.0f VNĐ, Chi tiết={%s}]",
                getId(), getCategoryCode(), title, startingPrice, getSpecificDetails());
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        if (title == null || title.trim().isEmpty()) {
            throw new IllegalArgumentException("Tên sản phẩm (title) không được để trống!");
        }
        this.title = title.trim();
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = (description != null) ? description.trim() : "";
    }

    public double getStartingPrice() {
        return startingPrice;
    }

    public void setStartingPrice(double startingPrice) {
        if (!Double.isFinite(startingPrice) || startingPrice < 0.0) {
            throw new IllegalArgumentException("Giá khởi điểm phải là số hữu hạn không âm!");
        }
        this.startingPrice = startingPrice;
    }
}
