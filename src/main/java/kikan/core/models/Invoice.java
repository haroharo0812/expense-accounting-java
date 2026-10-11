package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import kikan.core.Dec;
import kikan.core.Fmt;

/**
 * 請求書。発行した時点で売上と売掛金を計上し、入金で消し込む。
 * 単価・金額は本システム共通の扱いに合わせて税込。
 */
public class Invoice {
    public int invoiceId;
    public String invoiceNo = "";

    public String partnerCode = "";
    public String partnerName;

    public String deptCode = "";
    public String deptName;

    public String title = "";

    /** 請求日 (= 売上の計上日)。 */
    public LocalDate invoiceDate = LocalDate.now();

    /** 入金期日。得意先の支払条件から求める。 */
    public LocalDate dueDate = LocalDate.now();

    public LocalDate periodFrom;
    public LocalDate periodTo;

    public BigDecimal amount = BigDecimal.ZERO;
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;
    public BigDecimal receivedAmount = BigDecimal.ZERO;

    /** 原価 税込合計 (物販)。商品を伴わない請求では 0。 */
    public BigDecimal costAmount = BigDecimal.ZERO;

    /** 原価 税抜合計 (物販)。 */
    public BigDecimal costNetAmount = BigDecimal.ZERO;

    /** 粗利 (税抜売上 − 税抜原価)。 */
    public BigDecimal grossProfit = BigDecimal.ZERO;

    /** 展開元の販売見積 (物販)。 */
    public Integer salesQuotationId;
    public String salesQuoteNo;

    public String status = Codes.InvDraft;

    public LocalDateTime issuedAt;
    public Integer issuedByUserId;
    public String issuedByName;

    public Integer journalId;
    public String journalNo;

    public String remarks;

    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<InvoiceLine> lines = new ArrayList<>();

    /** 粗利率 (%)。税抜売上に対する割合。原価が未設定なら 0。 */
    public BigDecimal marginRate() {
        return netAmount.signum() == 0
            ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(grossProfit.multiply(Dec.HUNDRED), netAmount), 1);
    }

    /** 原価が入っているか (物販の請求か)。 */
    public boolean hasCost() {
        return costAmount.signum() > 0;
    }

    public String statusName() {
        return Codes.invoiceStatusName(status);
    }

    /** 未発行のみ内容を変更できる。 */
    public boolean isEditable() {
        return Codes.InvDraft.equals(status);
    }

    /** 入金の消込対象になるか。 */
    public boolean isOpen() {
        return Codes.InvIssued.equals(status) || Codes.InvPartial.equals(status);
    }

    /** 未入金の残額。 */
    public BigDecimal outstandingAmount() {
        return amount.subtract(receivedAmount);
    }

    /** 入金期日を過ぎても残額があるか。 */
    public boolean isOverdue() {
        return isOpen() && dueDate != null && dueDate.isBefore(LocalDate.now());
    }

    public String periodText() {
        return periodFrom != null && periodTo != null
            ? Fmt.d(periodFrom, "yyyy/MM/dd") + " 〜 " + Fmt.d(periodTo, "yyyy/MM/dd")
            : "";
    }

    @Override
    public String toString() {
        return invoiceNo + "  " + Objects.toString(partnerName, "") + "  " + Fmt.n0(amount) + "円 (残 " + Fmt.n0(outstandingAmount()) + "円)";
    }
}
