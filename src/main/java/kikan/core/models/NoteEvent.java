package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 証書に起きたこと。受取・振出から決済までを 1 行ずつ残す。
 */
public final class NoteEvent {
    public int noteEventId;
    public int noteId;
    public int eventNo;
    public String eventType = "";
    public LocalDate eventDate = LocalDate.now();
    public BigDecimal amount = BigDecimal.ZERO;

    /** 割引料・ファクタリング手数料。 */
    public BigDecimal feeAmount = BigDecimal.ZERO;

    public String counterPartnerCode;
    public String counterPartnerName;
    public String bankAccountCode;
    public String bankAccountName;

    /** ジャンプ後の期日。 */
    public LocalDate newDueDate;

    public Integer journalId;
    public String journalNo;
    public LocalDateTime createdAt;
    public String createdByName;
    public String remarks;

    public String eventTypeName() { return Codes.noteEventName(eventType); }

    /** 手数料を引いたあとの手取り。 */
    public BigDecimal netAmount() { return amount.subtract(feeAmount); }
}
