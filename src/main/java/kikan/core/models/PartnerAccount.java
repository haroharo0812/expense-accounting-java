package kikan.core.models;

import java.time.LocalDateTime;
import java.util.Objects;

/*--------------------------------------------------------------------
 * 取引先の入金元口座・名義
 *------------------------------------------------------------------*/

/**
 * 取引先が振り込んでくるときの名義。
 * <c>m_partner</c> の銀行欄は「こちらから払う先」なので、それとは別に持つ。
 */
public final class PartnerAccount {
    public int accountId;
    public String partnerCode = "";
    public String partnerName;

    /** 明細に出てくる振込依頼人名 (見たまま)。 */
    public String payerName = "";

    /** 突合に使う形 (半角カナ・法人格や空白を落としたもの)。 */
    public String normalizedName = "";

    public String bankCode;
    public String branchCode;
    public String accountType;
    public String accountNo;

    public String source = EbCodes.SourceManual;
    public int matchCount;
    public LocalDateTime lastMatchedAt;
    public boolean isActive = true;

    public String sourceName() { return EbCodes.sourceName(source); }

    public boolean hasAccount() { return accountNo != null && !accountNo.isBlank(); }

    public String accountText() {
        return hasAccount()
            ? Objects.toString(bankCode, "") + "-" + Objects.toString(branchCode, "") + " "
              + ("2".equals(accountType) ? "当座" : "普通") + " " + accountNo
            : "";
    }
}
