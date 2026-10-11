package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import kikan.core.Dec;

/**
 * 販売見積 (得意先向け)。
 *
 * 明細ごとに「売価」と「原価 (どの仕入先からいくらで引くか)」を並べて持たせ、
 * 見積の時点で粗利が分かるようにする。受注したら発注と請求へ展開できる。
 */
public final class SalesQuotation {
    public int salesQuotationId;
    public String quoteNo = "";
    public String partnerCode = "";
    public String partnerName;
    public String deptCode = "";
    public String deptName;
    public String title = "";
    public LocalDate quoteDate = LocalDate.now();
    public LocalDate expiryDate;
    public LocalDate deliveryDate;
    public String deliveryPlace;
    public String paymentTerms;

    public BigDecimal amount = BigDecimal.ZERO;          // 売価 税込
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;       // 売価 税抜
    public BigDecimal costAmount = BigDecimal.ZERO;      // 原価 税込
    public BigDecimal costNetAmount = BigDecimal.ZERO;   // 原価 税抜
    public BigDecimal grossProfit = BigDecimal.ZERO;     // 税抜売上 − 税抜原価

    public String status = Codes.SqDraft;
    public LocalDateTime decidedAt;
    public Integer decidedByUserId;
    public String decidedByName;
    public String resultReason;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public String createdByName;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<SalesQuotationLine> lines = new ArrayList<>();

    public String statusName() { return Codes.salesQuoteStatusName(status); }

    public boolean isEditable() { return Codes.SqDraft.equals(status) || Codes.SqSubmitted.equals(status); }

    public boolean isExpired() {
        return expiryDate != null && expiryDate.isBefore(LocalDate.now())
            && (Codes.SqDraft.equals(status) || Codes.SqSubmitted.equals(status));
    }

    /** 粗利率 (%)。税抜売上に対する割合。 */
    public BigDecimal marginRate() {
        return netAmount.signum() == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(grossProfit.multiply(Dec.HUNDRED), netAmount), 1);
    }

    /** 明細に登場する仕入先 (発注はこの単位で分かれる)。 */
    public List<String> supplierCodes() {
        var seen = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        var list = new ArrayList<String>();
        for (var l : lines) {
            if (l.supplierPartnerCode == null || l.supplierPartnerCode.isBlank()) continue;
            if (seen.add(l.supplierPartnerCode)) list.add(l.supplierPartnerCode);
        }
        return list;
    }
}
