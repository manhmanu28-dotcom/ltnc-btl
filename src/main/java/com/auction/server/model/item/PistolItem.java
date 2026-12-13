package com.auction.server.model.item;

/**
 * PistolItem: Nhóm Súng lục trong CS2 (USP-S, Glock-18, Desert Eagle, P250, R8 Revolver...).
 */
public class PistolItem extends Item {
    private final String weaponModel;
    private final String wearCondition;

    public PistolItem(String id, String title, String description, double startingPrice,
                      String weaponModel, String wearCondition) {
        super(id, title, description, startingPrice);
        this.weaponModel = (weaponModel != null && !weaponModel.trim().isEmpty())
                ? weaponModel.trim() : "Pistol";
        this.wearCondition = (wearCondition != null && !wearCondition.trim().isEmpty())
                ? wearCondition.trim() : "Field-Tested (FT)";
    }

    @Override
    public String getCategoryCode() {
        return "PISTOL";
    }

    @Override
    public double calculateInspectionFee(double tradePrice) {
        validateTradePrice(tradePrice);
        // Phí giám định Float cơ bản cho súng lục: 15.000đ + 1.0% giá trị giao dịch
        return 15_000 + (tradePrice * 0.01);
    }

    @Override
    public String getSpecificDetails() {
        return String.format("Nhóm: Súng lục (%s) | Độ hao mòn: %s", weaponModel, wearCondition);
    }

    public String getWeaponModel() {
        return weaponModel;
    }

    public String getWearCondition() {
        return wearCondition;
    }
}
