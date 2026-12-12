package com.auction.server.model.item;

import com.auction.server.model.entity.BaseEntity;

/**
 * Item: Mặt hàng đấu giá trên sàn BIDION (Kế thừa từ BaseEntity).
 */
public class Item extends BaseEntity {
    private String title;
    private String description;
    private double startingPrice;

    public Item(String id, String title, String description, double startingPrice) {
        super(id);
        setTitle(title);
        setDescription(description);
        setStartingPrice(startingPrice);
    }

    public String getSpecificDetails() {
        return (description != null && !description.isEmpty()) ? description : "Vật phẩm đấu giá CS2";
    }

    @Override
    public String printInfo() {
        return String.format("Item[ID=%s, Tên='%s', Giá khởi điểm=%,.0f VNĐ, Chi tiết={%s}]",
                getId(), title, startingPrice, getSpecificDetails());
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
