package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/*====================================================================
 * 予算
 *==================================================================*/

/**
 * 予算。年度 × 部門で 1 件持ち、明細は勘定科目ごとに 12 か月分を横に並べる。
 * 部門 {@code *} は、どの部門にも配賦しない全社共通の予算を表す。
 */
public class Budget {
    public int budgetId;
    public int fiscalYear = LocalDate.now().getYear();
    public String deptCode = Codes.DeptCommon;
    public String deptName;
    public String title = "";
    public String status = Codes.BudgetDraft;
    public BigDecimal totalAmount = BigDecimal.ZERO;
    public String remarks;
    public LocalDateTime fixedAt;
    public Integer fixedByUserId;
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;
    public byte[] rowVer;

    public List<BudgetLine> lines = new ArrayList<>();

    public String statusName() {
        return Codes.budgetStatusName(status);
    }
    public boolean isFixed() {
        return Codes.BudgetFixed.equals(status);
    }

    /** 確定した予算は編集しない。組み替えるときは解除してから直す。 */
    public boolean isEditable() {
        return !isFixed();
    }

    /** 収益の予算 (売上高・完成工事高など)。 */
    public BigDecimal revenueTotal() {
        return Dec.sum(lines.stream().filter(BudgetLine::isRevenue).toList(), l -> l.totalAmount);
    }

    /** 費用の予算。 */
    public BigDecimal expenseTotal() {
        return Dec.sum(lines.stream().filter(BudgetLine::isExpense).toList(), l -> l.totalAmount);
    }

    /** 予算上の利益 (収益 − 費用)。 */
    public BigDecimal profitTotal() {
        return revenueTotal().subtract(expenseTotal());
    }

    @Override
    public String toString() {
        return title;
    }
}
