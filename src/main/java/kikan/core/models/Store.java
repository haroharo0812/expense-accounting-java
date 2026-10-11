package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/*==================================================================
 * 製造小売 (SPA) の入れ物
 *
 *   作ったものを自分の店で売る形。
 *   製造 (ロット・生産計画) と物販 (商品・粗利) の間を繋ぐ。
 *================================================================*/

/** 店舗。 */
public final class Store {
    public String storeCode = "";
    public String storeName = "";
    public String storeKana;
    public String storeType = Codes.StoreDirect;
    public String deptCode;
    public String deptName;
    public String areaName;
    public BigDecimal floorSpace;
    public LocalDate openDate;
    public LocalDate closeDate;
    public String remarks;
    public int displayOrder;
    public boolean isActive = true;

    public String storeTypeName() { return Codes.storeTypeName(storeType); }

    /** 閉店済みか。閉店した店に出荷させないための判定。 */
    public boolean isClosedOn(LocalDate date) { return closeDate != null && date.isAfter(closeDate); }

    @Override
    public String toString() { return storeCode + " " + storeName; }
}
