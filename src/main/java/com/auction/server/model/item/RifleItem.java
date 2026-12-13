package com.auction.server.model.item;

/**
 * RifleItem: Nhóm Súng trường & Súng bắn tỉa chủ lực trong CS2 (AK-47, M4A4, M4A1-S, AWP...).
 */
public class RifleItem extends Item {
    private final String weaponModel;
    private final String wearCondition;
    private final boolean statTrak;

    public RifleItem(String id, String title, String description, double startingPrice,
                     String weaponModel, String wearCondition, boolean statTrak) {
        super(id, title, description, startingPrice);
        this.weaponModel = (weaponModel != null && !weaponModel.trim().isEmpty())
                ? weaponModel.trim() : "Rifle";
        this.wearCondition = (wearCondition != null && !wearCondition.trim().isEmpty())
                ? wearCondition.trim() : "Field-Tested (FT)";
        this.statTrak = statTrak;
    }

    @Override
    public String getCategoryCode() {
        return "RIFLE";
    }

    @Override
    public double calculateInspectionFee(double tradePrice) {
        validateTradePrice(tradePrice);
        // Phí giám định Float & Sticker súng trường chủ lực: 30.000đ + 1.5% giá trị giao dịch
        return 30_000 + (tradePrice * 0.015);
    }

    @Override
    public String getSpecificDetails() {
        return String.format("Nhóm: Súng trường (%s) | Độ hao mòn: %s | StatTrak™: %s",
                weaponModel, wearCondition, statTrak ? "Có" : "Không");
    }

    public String getWeaponModel() {
        return weaponModel;
    }

    public String getWearCondition() {
        return wearCondition;
    }

    public boolean isStatTrak() {
        return statTrak;
    }
}
