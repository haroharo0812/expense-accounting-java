package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import kikan.core.Dec;

/** 店舗売上・消化率の画面が使うひとまとまり。 */
public final class SellThroughResult {
    public LocalDate from;
    public LocalDate to;
    public BigDecimal warnPercent = new BigDecimal("60");

    public List<SellThroughRow> byStore = new ArrayList<>();
    public List<SellThroughRow> byProduct = new ArrayList<>();

    public BigDecimal totalSales() { return Dec.sum(byStore, r -> r.salesAmount); }
    public BigDecimal totalCost() { return Dec.sum(byStore, r -> r.costAmount); }
    public BigDecimal totalProfit() { return totalSales().subtract(totalCost()); }
    public BigDecimal totalStock() { return Dec.sum(byStore, r -> r.stockAmount); }

    public BigDecimal totalMarginRate() {
        var sales = totalSales();
        return sales.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(totalProfit().multiply(Dec.HUNDRED), sales), 1);
    }

    public BigDecimal totalReceived() { return Dec.sum(byStore, r -> r.receivedQty); }
    public BigDecimal totalSold() { return Dec.sum(byStore, r -> r.soldQty); }

    public BigDecimal totalSellThrough() {
        var received = totalReceived();
        return received.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(totalSold().multiply(Dec.HUNDRED), received), 1);
    }

    /** 消化率が基準を下回っている商品。次の生産計画で減らす対象になる。 */
    public List<SellThroughRow> slowProducts() {
        return byProduct.stream().filter(r -> r.isWarning(warnPercent))
            .sorted(Comparator.comparing(SellThroughRow::sellThroughRate))
            .collect(Collectors.toCollection(ArrayList::new));
    }
}
