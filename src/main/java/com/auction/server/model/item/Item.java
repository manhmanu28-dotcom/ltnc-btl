package com.auction.server.model.item;

import com.auction.server.model.entity.BaseEntity;

/**
 * Item: Lớp trừu tượng gốc cho mọi vật phẩm đấu giá CS2 trên sàn BIDION (Abstraction & Polymorphism).
 * Phân cấp thành 4 lớp con khớp đúng 4 nhóm trong {@code SkinCatalog.GROUPS}:
 * - {@link RifleItem}  : Nhóm Rifles (AK-47, M4A4, M4A1-S, AWP...)
 * - {@link PistolItem} : Nhóm Pistols (USP-S, Glock-18, Desert Eagle, P250...)
 * - {@link KnifeItem}  : Nhóm Knives (Karambit, Butterfly Knife, M9 Bayonet...)
 * - {@link GloveItem}  : Nhóm Gloves (Sport Gloves, Specialist Gloves...)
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

    // --- CÁC PHƯƠNG THỨC ĐA HÌNH (Polymorphism) ---

    /**
     * Mã phân loại vật phẩm CS2 lưu xuống CSDL và truyền qua JSON (RIFLE, PISTOL, KNIFE, GLOVE).
     */
    public abstract String getCategoryCode();

    /**
     * Tên nhóm hiển thị khớp với {@code SkinCatalog.GROUPS} (Rifles, Pistols, Knives, Gloves).
     */
    public abstract String getGroupDisplayName();

    /**
     * Trả về thông tin đặc thù thật có trên sàn (nhóm vũ khí, tên vũ khí, độ hao mòn)
     * để lưu cột {@code extra_attributes} trong {@code ItemDAO} và hiển thị qua {@link #printInfo()}.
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
