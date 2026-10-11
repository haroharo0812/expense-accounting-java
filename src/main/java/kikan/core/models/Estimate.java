package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import kikan.core.Dec;

/** 積算書。 */
public final class Estimate {
    public int estimateId;
    public String estimateNo = "";
    public Integer projectId;
    public String projectCode;
    public String projectName;
    public String partnerCode;
    public String partnerName;
    public String deptCode = "";
    public String deptName;
    public String title = "";
    public String constTypeCode;
    public String constTypeName;
    public String siteAddress;
    public LocalDate estimateDate = LocalDate.now();
    public String status = Codes.EstDraft;

    /*--- 直接工事費 (明細から集計) ---*/
    public BigDecimal materialCost = BigDecimal.ZERO;
    public BigDecimal laborCost = BigDecimal.ZERO;
    public BigDecimal subconCost = BigDecimal.ZERO;
    public BigDecimal machineCost = BigDecimal.ZERO;
    public BigDecimal otherCost = BigDecimal.ZERO;
    public BigDecimal directCost = BigDecimal.ZERO;

    /*--- 諸経費 ---*/
    public BigDecimal commonTempRate = BigDecimal.ZERO;
    public BigDecimal commonTempCost = BigDecimal.ZERO;
    public BigDecimal siteMgmtRate = BigDecimal.ZERO;
    public BigDecimal siteMgmtCost = BigDecimal.ZERO;
    public BigDecimal generalAdminRate = BigDecimal.ZERO;
    public BigDecimal generalAdminCost = BigDecimal.ZERO;

    /*--- 工事価格 ---*/
    public BigDecimal netAmount = BigDecimal.ZERO;
    public String taxCode;
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal totalAmount = BigDecimal.ZERO;
    public BigDecimal quotedAmount = BigDecimal.ZERO;

    public Integer salesQuotationId;
    public Integer projectBudgetId;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<EstimateLine> lines = new ArrayList<>();

    public String statusName() { return Codes.estimateStatusName(status); }
    public boolean isEditable() { return Codes.EstDraft.equals(status); }

    /** 純工事費 = 直接工事費 + 共通仮設費。 */
    public BigDecimal netConstructionCost() { return directCost.add(commonTempCost); }

    /** 工事原価 = 純工事費 + 現場管理費。 */
    public BigDecimal constructionCost() { return netConstructionCost().add(siteMgmtCost); }

    /** 提出金額 (値引き後)。0 なら工事費そのまま。 */
    public BigDecimal submitAmount() { return quotedAmount.signum() > 0 ? quotedAmount : totalAmount; }

    /** 値引額。 */
    public BigDecimal discount() { return quotedAmount.signum() > 0 ? totalAmount.subtract(quotedAmount) : BigDecimal.ZERO; }

    /** 予定粗利 (提出金額 − 工事原価。いずれも税抜換算)。 */
    public BigDecimal grossProfit() { return netAmount.subtract(constructionCost()); }

    public BigDecimal grossMarginRate() {
        return netAmount.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(grossProfit().multiply(Dec.HUNDRED), netAmount), 1);
    }

    /**
     * 明細から金額を積み上げ、諸経費と工事価格を求め直す。
     *
     *   直接工事費 ─ 共通仮設費 ─ 現場管理費 ─ 一般管理費等 ─ 工事価格
     *
     * 共通仮設費は直接工事費に対する率、現場管理費は純工事費に対する率、
     * 一般管理費等は工事原価に対する率で計算する。
     */
    public void recalculate(BigDecimal taxRate) {
        for (var l : lines) {
            if (l.itemLevel >= 3) l.amount = Dec.roundHalfUp(l.quantity.multiply(l.unitPrice), 0);
        }

        var detail = lines.stream().filter(l -> l.itemLevel >= 3).toList();

        materialCost = Dec.sum(detail.stream().filter(l -> Codes.CostMaterial.equals(l.costType)).toList(), l -> l.amount);
        laborCost = Dec.sum(detail.stream().filter(l -> Codes.CostLabor.equals(l.costType)).toList(), l -> l.amount);
        subconCost = Dec.sum(detail.stream().filter(l -> Codes.CostSubcon.equals(l.costType)).toList(), l -> l.amount);
        machineCost = Dec.sum(detail.stream().filter(l -> Codes.CostMachine.equals(l.costType)).toList(), l -> l.amount);
        otherCost = Dec.sum(detail.stream().filter(l -> Codes.CostExpense.equals(l.costType)).toList(), l -> l.amount);
        directCost = materialCost.add(laborCost).add(subconCost).add(machineCost).add(otherCost);

        commonTempCost = Dec.roundHalfUp(Dec.div(directCost.multiply(commonTempRate), Dec.HUNDRED), 0);
        siteMgmtCost = Dec.roundHalfUp(Dec.div(netConstructionCost().multiply(siteMgmtRate), Dec.HUNDRED), 0);
        generalAdminCost = Dec.roundHalfUp(Dec.div(constructionCost().multiply(generalAdminRate), Dec.HUNDRED), 0);

        netAmount = constructionCost().add(generalAdminCost);
        taxAmount = Dec.roundHalfUp(netAmount.multiply(taxRate), 0);
        totalAmount = netAmount.add(taxAmount);

        // 上位の階層には配下の合計を入れる
        rollUp();
    }

    /** 大科目・中科目に、その配下の細目の合計を入れる。 */
    private void rollUp() {
        var ordered = lines.stream().sorted(Comparator.comparingInt(l -> l.lineNo)).toList();

        for (var i = 0; i < ordered.size(); i++) {
            var head = ordered.get(i);
            if (head.itemLevel >= 3) continue;

            var sum = BigDecimal.ZERO;
            for (var j = i + 1; j < ordered.size(); j++) {
                if (ordered.get(j).itemLevel <= head.itemLevel) break;
                if (ordered.get(j).itemLevel >= 3) sum = sum.add(ordered.get(j).amount);
            }
            head.amount = sum;
        }
    }
}
