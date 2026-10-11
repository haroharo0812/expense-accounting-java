package kikan.core.services;

import java.time.LocalDate;

/** 全銀協 総合振込フォーマットのヘッダ情報。 */
public final class ZenginHeader {
    public String requestorCode = "";
    public String requestorName = "";
    public LocalDate transferDate = LocalDate.now();
    public String bankCode = "";
    public String bankName = "";
    public String branchCode = "";
    public String branchName = "";
    public String accountType = "1";
    public String accountNo = "";
}
