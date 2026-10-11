package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Fmt;

/**
 * 販売計画を生産計画へ展開したときの、商品ごとの計算内訳。
 *
 * 「計画数そのまま」を作ると作りすぎになる。
 * いま持っている在庫を引き、安全在庫を足したものが正味の所要量になる。
 * 画面にこの内訳を出さないと、なぜその数になったのかが分からない。
 */
public final class SalesPlanNetLine {
    public String productCode = "";
    public String productName;
    public String targetMonth = "";

    /** 販売計画の合計数 (全店ぶん)。 */
    public BigDecimal planQty = BigDecimal.ZERO;
    /** 本部 (倉庫) の在庫。 */
    public BigDecimal warehouseQty = BigDecimal.ZERO;
    /** 店舗にある在庫の合計。 */
    public BigDecimal storeQty = BigDecimal.ZERO;
    /** 安全在庫 (商品マスタ)。 */
    public BigDecimal safetyStock = BigDecimal.ZERO;
    /** ロットの単位。端数はこの単位へ切り上げる。 */
    public BigDecimal lotSize = BigDecimal.ZERO;

    /** 在庫を引いて安全在庫を足した、丸める前の数。 */
    public BigDecimal rawNetQty = BigDecimal.ZERO;
    /** 実際に生産計画へ渡す数。 */
    public BigDecimal netQty = BigDecimal.ZERO;

    /** 作らなくてよいと判断した行か。 */
    public boolean isCovered() { return netQty.signum() <= 0; }

    public String reason() {
        return isCovered() ? "在庫でまかなえる"
            : "計画 " + Fmt.n0(planQty) + " − 在庫 " + Fmt.n0(warehouseQty.add(storeQty)) + " + 安全在庫 " + Fmt.n0(safetyStock);
    }

    @Override
    public String toString() {
        return (productName != null ? productName : productCode) + " " + targetMonth + " " + Fmt.n0(netQty);
    }
}
