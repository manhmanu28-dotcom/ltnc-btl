package com.auction.server.model.item;

/**
 * RifleItem: Nhóm Súng trường & Súng bắn tỉa trong CS2 (AK-47, M4A4, M4A1-S, AWP...).
 */
public class RifleItem extends Item {
    private final String weaponModel;
    private final String wearCondition;

    public RifleItem(String id, String title, String description, double startingPrice,
                     String weaponModel, String wearCondition) {
        super(id, title, description, startingPrice);
        this.weaponModel = (weaponModel != null && !weaponModel.trim().isEmpty())
                ? weaponModel.trim() : "Rifle";
        this.wearCondition = (wearCondition != null && !wearCondition.trim().isEmpty())
                ? wearCondition.trim() : "Field-Tested (FT)";
    }

    @Override
    public String getCategoryCode() {
        return "RIFLE";
    }

    @Override
    public String getGroupDisplayName() {
        return "Rifles";
    }

    @Override
    public String getSpecificDetails() {
        return String.format("Nhóm: Súng trường (%s) | Độ hao mòn: %s", weaponModel, wearCondition);
    }

    public String getWeaponModel() {
        return weaponModel;
    }

    public String getWearCondition() {
        return wearCondition;
    }
}
