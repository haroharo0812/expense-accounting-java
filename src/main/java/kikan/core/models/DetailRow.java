package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 明細検索で返る 1 行。
 *
 * 仕訳・経費・請求・発注・入金充当・支払充当・証書 —— 種類が違っても
 * この 1 つの形に揃えて返す。揃えないと、画面で種類ごとに
 * 出し分けることになり、列が合わなくなる。
 */
public final class DetailRow {
    public String sourceType = "";
    public int sourceId;
    public Integer lineId;
    public Integer lineNo;
    public String slipNo = "";
    public LocalDate slipDate;

    public String accountCode;
    public String accountName;
    public String deptCode;
    public String deptName;
    public String partnerCode;
    public String partnerName;
    public Integer projectId;
    public String projectName;

    /** 仕訳は借方を正、貸方を負にしてある。 */
    public BigDecimal amount = BigDecimal.ZERO;

    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal quantity;
    public BigDecimal unitPrice;
    public String status;
    public String description;

    /** (C# では [JsonIgnore]) */
    public String sourceTypeName() { return Codes.detailSourceName(sourceType); }
}
