package kikan.core.services;

import java.math.BigDecimal;

/** 全銀協 総合振込フォーマット (固定長120バイト / Shift_JIS) の1明細。 */
public final class ZenginRecord {
    public String bankCode = "";
    public String bankName = "";
    public String branchCode = "";
    public String branchName = "";
    public String accountType = "1";
    public String accountNo = "";
    public String payeeName = "";
    public BigDecimal amount = BigDecimal.ZERO;
    public String customerCode1 = "";
    public String customerCode2 = "";
}
