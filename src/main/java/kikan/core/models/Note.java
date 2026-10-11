package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 証書 1 枚 — 手形・電子記録債権 (でんさい)・ファクタリング・小切手。
 *
 * 受け取ったもの (NoteReceivable) と振り出したもの (NotePayable) を
 * 同じ形で持つ。違いは向きと、載せる勘定科目だけ。
 */
public final class Note {
    public int noteId;
    public String noteNo = "";
    public String noteKind = Codes.NoteReceivable;
    public String instrumentType = Codes.InstBill;
    public String partnerCode = "";
    public String partnerName;

    /** 手形番号・記録番号。券面に書かれているもの。 */
    public String draftNo;

    public LocalDate issueDate = LocalDate.now();
    public LocalDate dueDate = LocalDate.now();
    public BigDecimal amount = BigDecimal.ZERO;
    public String status = Codes.NoteHeld;

    /*--- 手形の券面 ---*/
    public String drawerName;
    public String payerBankName;
    public String payerBranchName;

    /*--- 勘定 ---*/
    public String custodyAccountCode = "";
    public String custodyAccountName;
    public String settleAccountCode;
    public LocalDate settledDate;

    /*--- どこから生まれたか ---*/
    public String sourceType;
    public Integer sourceId;

    public Integer journalId;
    public String journalNo;
    public String remarks;

    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;

    public List<NoteEvent> events = new ArrayList<>();
    public List<NoteApplication> applications = new ArrayList<>();

    /*--- 表示用 (保存しない。C# では [JsonIgnore]) ---*/

    public String kindName() { return Codes.noteKindName(noteKind); }

    public String instrumentName() { return Codes.instrumentName(instrumentType); }

    public String statusName() { return Codes.noteStatusName(status); }

    /** 受け取ったものか。 */
    public boolean isReceivable() { return Codes.NoteReceivable.equals(noteKind); }

    /** まだ手元にあり、動かせる状態か。 */
    public boolean isOpen() { return Codes.NoteHeld.equals(status); }

    /** 期日を過ぎても決済されていない。 */
    public boolean isOverdue() { return isOpen() && dueDate.isBefore(LocalDate.now()); }

    /** 期日までの日数。過ぎていれば負。 */
    public int daysToDue() { return (int) ChronoUnit.DAYS.between(LocalDate.now(), dueDate); }

    /** 振出日から期日までの日数 (サイト)。 */
    public int siteDays() { return (int) ChronoUnit.DAYS.between(issueDate, dueDate); }
}
