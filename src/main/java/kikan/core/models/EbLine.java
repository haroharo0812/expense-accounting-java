package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 読み取った明細 1 行と、突合の結果。 */
public final class EbLine {
    public int lineId;
    public int importId;
    public int lineNo;
    public String rawLine;

    public LocalDate valueDate;
    public LocalDate startDate;
    public String inOut;
    public BigDecimal amount = BigDecimal.ZERO;
    public String tranType;
    public String payerName;
    public String normalizedName;
    public String remitBankName;
    public String remitBranchName;

    /** 振込元の口座。ファイルに入っていれば名義と併せて判定に使う。 */
    public String payerBankCode;
    public String payerBranchCode;
    public String payerAccountNo;
    public String remarks;
    public String refNo;

    public String matchStatus = EbCodes.MatchUnknown;
    public String partnerCode;
    public String partnerName;
    public Integer matchedAccountId;
    public String matchReason;
    public Integer receiptId;
    public String receiptNo;
    public LocalDateTime confirmedAt;
    public Integer confirmedByUserId;

    /**
     * 表示用の状態。
     * 入金伝票を消すと結び付きだけが外れるので、
     * 「入金済」のまま伝票が無い状態にならないよう、確定に戻して見せる。
     */
    public String matchStatusName() {
        return EbCodes.MatchDone.equals(matchStatus) && receiptId == null
            ? EbCodes.matchStatusName(EbCodes.MatchConfirmed)
            : EbCodes.matchStatusName(matchStatus);
    }

    /**
     * 入金伝票をまだ作っていない、相手の決まった行。
     * 一度作った伝票を消した行も、ここに戻ってくる (作り直せる)。
     */
    public boolean canCreateReceipt() {
        return receiptId == null
            && (EbCodes.MatchAuto.equals(matchStatus) || EbCodes.MatchConfirmed.equals(matchStatus)
                || EbCodes.MatchDone.equals(matchStatus))
            && partnerCode != null && !partnerCode.isEmpty()
            && amount.signum() > 0;
    }

    public boolean isUnknown() { return EbCodes.MatchUnknown.equals(matchStatus); }
}
