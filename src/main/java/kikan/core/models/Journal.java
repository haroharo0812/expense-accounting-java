package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

public class Journal {
    public int journalId;
    public String journalNo = "";
    public int fiscalYear;
    public int periodNo;
    public LocalDate journalDate = LocalDate.now();
    public String journalType = Codes.JnlNormal;
    public String description = "";
    public BigDecimal totalDebit = BigDecimal.ZERO;
    public BigDecimal totalCredit = BigDecimal.ZERO;
    public String status = Codes.JnlDraft;

    /** 消費税の端数処理 : LINE=明細単位 (既定) / VOUCHER=伝票単位。 */
    public String taxCalcMode = TaxCodes.CalcLine;

    /** 伝票単位で計算し直したときの、明細合計との差額。 */
    public BigDecimal taxAdjustment = BigDecimal.ZERO;

    public String sourceType;
    public Integer sourceId;
    public Integer reversalOfId;
    public LocalDateTime postedAt;
    public Integer postedByUserId;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public String createdByName;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<JournalLine> lines = new ArrayList<>();

    public String typeName() {
        return Codes.journalTypeName(journalType);
    }
    public String statusName() {
        return Codes.journalStatusName(status);
    }

    public boolean isEditable() {
        return Codes.JnlDraft.equals(status);
    }
    public boolean isBalanced() {
        return Dec.eq(totalDebit, totalCredit);
    }

    public String taxCalcModeName() {
        return TaxCodes.calcModeName(taxCalcMode);
    }

    /** 明細に付いている消費税額の合計。 */
    public BigDecimal totalTax() {
        return Dec.sum(lines, l -> l.taxAmount);
    }

    /** 明細から借方・貸方合計を再計算する。 */
    public void recalculate() {
        totalDebit = Dec.sum(lines.stream().filter(l -> l.drCr == Codes.Debit).toList(), l -> l.amount);
        totalCredit = Dec.sum(lines.stream().filter(l -> l.drCr == Codes.Credit).toList(), l -> l.amount);
    }
}
