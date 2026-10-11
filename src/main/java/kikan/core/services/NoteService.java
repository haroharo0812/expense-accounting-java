package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.Note;
import kikan.core.models.NoteApplication;
import kikan.core.models.NoteEvent;
import kikan.core.models.NoteFilter;
import kikan.core.models.NoteTarget;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 期日管理 — 手形・電子記録債権 (でんさい)・ファクタリング。
 *
 * 振込以外の決済手段を「証書」として 1 枚ずつ持ち、
 * 受け取ってから期日が来るまでの移り変わりを記録する。
 *
 *   受取 : 受取 → (裏書 / 割引 / 譲渡) → 決済 or 不渡
 *   支払 : 振出 →                        決済
 *
 * 動くたびに必ず仕訳を作る。仕訳を作らないのは
 * 「期日の延期 (ジャンプ)」だけで、これは金額が動かないため。
 *
 * 状態は t_note.Status、履歴は t_note_event に持つ。
 * 「いま何が起きているか」は Status、「どうしてそうなったか」は履歴、という分担。
 */
public final class NoteService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public NoteService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 読み取り
     *==============================================================*/

    private static final String NoteSelect = """

            SELECT n.NoteId, n.NoteNo, n.NoteKind, n.InstrumentType, n.PartnerCode,
                   n.DraftNo, n.IssueDate, n.DueDate, n.Amount, n.Status,
                   n.DrawerName, n.PayerBankName, n.PayerBranchName,
                   n.CustodyAccountCode, n.SettleAccountCode, n.SettledDate,
                   n.SourceType, n.SourceId, n.JournalId, n.CreatedAt, n.UpdatedAt,
                   p.PartnerName, a.AccountName AS CustodyAccountName, j.JournalNo,
                   n.Remarks
            FROM dbo.t_note n
            LEFT JOIN dbo.m_partner p ON p.PartnerCode = n.PartnerCode
            LEFT JOIN dbo.m_account a ON a.AccountCode = n.CustodyAccountCode
            LEFT JOIN dbo.t_journal j ON j.JournalId = n.JournalId""";

    private static Note mapNote(Row r) throws SQLException {
        var n = new Note();
        n.noteId = r.getInt("NoteId");
        n.noteNo = r.getString("NoteNo");
        n.noteKind = r.getString("NoteKind");
        n.instrumentType = r.getString("InstrumentType");
        n.partnerCode = r.getString("PartnerCode");
        n.partnerName = r.getStringOrNull("PartnerName");
        n.draftNo = r.getStringOrNull("DraftNo");
        n.issueDate = r.getDate("IssueDate");
        n.dueDate = r.getDate("DueDate");
        n.amount = r.getDecimal("Amount");
        n.status = r.getString("Status");
        n.drawerName = r.getStringOrNull("DrawerName");
        n.payerBankName = r.getStringOrNull("PayerBankName");
        n.payerBranchName = r.getStringOrNull("PayerBranchName");
        n.custodyAccountCode = r.getString("CustodyAccountCode");
        n.custodyAccountName = r.getStringOrNull("CustodyAccountName");
        n.settleAccountCode = r.getStringOrNull("SettleAccountCode");
        n.settledDate = r.getDateOrNull("SettledDate");
        n.sourceType = r.getStringOrNull("SourceType");
        n.sourceId = r.getIntOrNull("SourceId");
        n.journalId = r.getIntOrNull("JournalId");
        n.journalNo = r.getStringOrNull("JournalNo");
        n.createdAt = r.getDateTime("CreatedAt");
        n.updatedAt = r.getDateTime("UpdatedAt");
        n.remarks = r.getStringOrNull("Remarks");
        return n;
    }

    /** 証書の検索。 */
    public List<Note> search(NoteFilter f) {
        var sql = NoteSelect + """

                WHERE (@Kind IS NULL OR n.NoteKind = @Kind)
                  AND (@Inst IS NULL OR n.InstrumentType = @Inst)
                  AND (@Status IS NULL OR n.Status = @Status)
                  AND (@Partner IS NULL OR n.PartnerCode = @Partner)
                  AND (@From IS NULL OR n.DueDate >= @From)
                  AND (@To IS NULL OR n.DueDate <= @To)
                  AND (@Open = 0 OR n.Status = @Held)
                  AND (@Kw IS NULL OR n.NoteNo LIKE @Kw OR n.DraftNo LIKE @Kw
                       OR n.DrawerName LIKE @Kw OR n.Remarks LIKE @Kw)
                ORDER BY n.DueDate, n.NoteId;""";

        return db.query(sql, NoteService::mapNote,
                p("@Kind", f.noteKind),
                p("@Inst", f.instrumentType),
                p("@Status", f.status),
                p("@Partner", f.partnerCode),
                p("@From", f.dueFrom),
                p("@To", f.dueTo),
                p("@Open", f.openOnly ? 1 : 0),
                p("@Held", Codes.NoteHeld),
                p("@Kw", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword + "%"));
    }

    /** 1 枚を、履歴と消し込みごと取得する。 */
    public Note get(int noteId) {
        var note = db.queryFirst(NoteSelect + " WHERE n.NoteId = @Id;", NoteService::mapNote, p("@Id", noteId));
        if (note == null) return null;

        note.events = listEvents(noteId);
        note.applications = listApplications(noteId);
        return note;
    }

    /** その証書に起きたこと。 */
    public List<NoteEvent> listEvents(int noteId) {
        return db.query("""

                SELECT e.NoteEventId, e.NoteId, e.[EventNo], e.EventType, e.EventDate, e.Amount, e.FeeAmount,
                       e.CounterPartnerCode, e.BankAccountCode, e.NewDueDate, e.JournalId, e.CreatedAt,
                       p.PartnerName AS CounterPartnerName, a.AccountName AS BankAccountName,
                       j.JournalNo, u.UserName AS CreatedByName,
                       e.Remarks
                FROM dbo.t_note_event e
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = e.CounterPartnerCode
                LEFT JOIN dbo.m_account a ON a.AccountCode = e.BankAccountCode
                LEFT JOIN dbo.t_journal j ON j.JournalId = e.JournalId
                LEFT JOIN dbo.m_user u ON u.UserId = e.CreatedByUserId
                WHERE e.NoteId = @Id
                ORDER BY e.[EventNo];""", r -> {
            var e = new NoteEvent();
            e.noteEventId = r.getInt("NoteEventId");
            e.noteId = r.getInt("NoteId");
            e.eventNo = r.getInt("EventNo");
            e.eventType = r.getString("EventType");
            e.eventDate = r.getDate("EventDate");
            e.amount = r.getDecimal("Amount");
            e.feeAmount = r.getDecimal("FeeAmount");
            e.counterPartnerCode = r.getStringOrNull("CounterPartnerCode");
            e.counterPartnerName = r.getStringOrNull("CounterPartnerName");
            e.bankAccountCode = r.getStringOrNull("BankAccountCode");
            e.bankAccountName = r.getStringOrNull("BankAccountName");
            e.newDueDate = r.getDateOrNull("NewDueDate");
            e.journalId = r.getIntOrNull("JournalId");
            e.journalNo = r.getStringOrNull("JournalNo");
            e.createdAt = r.getDateTime("CreatedAt");
            e.createdByName = r.getStringOrNull("CreatedByName");
            e.remarks = r.getStringOrNull("Remarks");
            return e;
        }, p("@Id", noteId));
    }

    /** その証書で消し込んだ請求書・債務。 */
    public List<NoteApplication> listApplications(int noteId) {
        return db.query("""

                SELECT ap.NoteAppId, ap.NoteId, ap.TargetType, ap.TargetId, ap.AppliedAmount,
                       CASE ap.TargetType WHEN N'INVOICE' THEN i.InvoiceNo ELSE pa.PayableNo END AS TargetNo,
                       CASE ap.TargetType WHEN N'INVOICE' THEN i.DueDate  ELSE pa.DueDate  END AS TargetDueDate,
                       CASE ap.TargetType WHEN N'INVOICE' THEN i.Title    ELSE pa.Description END AS TargetTitle
                FROM dbo.t_note_application ap
                LEFT JOIN dbo.t_invoice i ON ap.TargetType = N'INVOICE' AND i.InvoiceId = ap.TargetId
                LEFT JOIN dbo.t_payable pa ON ap.TargetType = N'PAYABLE' AND pa.PayableId = ap.TargetId
                WHERE ap.NoteId = @Id
                ORDER BY ap.NoteAppId;""", r -> {
            var a = new NoteApplication();
            a.noteAppId = r.getInt("NoteAppId");
            a.noteId = r.getInt("NoteId");
            a.targetType = r.getString("TargetType");
            a.targetId = r.getInt("TargetId");
            a.appliedAmount = r.getDecimal("AppliedAmount");
            a.targetNo = r.getStringOrNull("TargetNo");
            a.targetDueDate = r.getDateOrNull("TargetDueDate");
            a.targetTitle = r.getStringOrNull("TargetTitle");
            return a;
        }, p("@Id", noteId));
    }

    /** 手形で回収できる請求書 (未回収のもの)。 */
    public List<NoteTarget> openInvoices() {
        return openInvoices(null);
    }

    /** 手形で回収できる請求書 (未回収のもの)。 */
    public List<NoteTarget> openInvoices(String partnerCode) {
        return db.query("""

                SELECT i.InvoiceId, i.InvoiceNo, i.PartnerCode, i.DueDate,
                       i.Amount, i.ReceivedAmount, p.PartnerName, i.Title
                FROM dbo.t_invoice i
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = i.PartnerCode
                WHERE i.Status IN (N'ISSUED', N'PARTIAL')
                  AND i.Amount > i.ReceivedAmount
                  AND (@Partner IS NULL OR i.PartnerCode = @Partner)
                ORDER BY i.DueDate, i.InvoiceId;""", r -> {
            var t = new NoteTarget();
            t.targetType = Codes.NoteTargetInvoice;
            t.targetId = r.getInt("InvoiceId");
            t.targetNo = r.getString("InvoiceNo");
            t.partnerCode = r.getString("PartnerCode");
            t.partnerName = r.getStringOrNull("PartnerName");
            t.dueDate = r.getDate("DueDate");
            t.amount = r.getDecimal("Amount");
            t.settledAmount = r.getDecimal("ReceivedAmount");
            t.title = r.getStringOrNull("Title");
            return t;
        }, p("@Partner", partnerCode));
    }

    /** 手形で支払える債務 (未払のもの)。 */
    public List<NoteTarget> openPayables() {
        return openPayables(null);
    }

    /** 手形で支払える債務 (未払のもの)。 */
    public List<NoteTarget> openPayables(String partnerCode) {
        return db.query("""

                SELECT pa.PayableId, pa.PayableNo, pa.PayeePartnerCode, pa.DueDate,
                       pa.Amount, pa.PaidAmount, p.PartnerName, pa.Description
                FROM dbo.t_payable pa
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = pa.PayeePartnerCode
                WHERE pa.Status IN (N'OPEN', N'PARTIAL')
                  AND pa.Amount > pa.PaidAmount
                  AND pa.PayeeType = N'PARTNER'
                  AND (@Partner IS NULL OR pa.PayeePartnerCode = @Partner)
                ORDER BY pa.DueDate, pa.PayableId;""", r -> {
            var t = new NoteTarget();
            t.targetType = Codes.NoteTargetPayable;
            t.targetId = r.getInt("PayableId");
            t.targetNo = r.getString("PayableNo");
            var pc = r.getStringOrNull("PayeePartnerCode");
            t.partnerCode = pc == null ? "" : pc;
            t.partnerName = r.getStringOrNull("PartnerName");
            t.dueDate = r.getDate("DueDate");
            t.amount = r.getDecimal("Amount");
            t.settledAmount = r.getDecimal("PaidAmount");
            t.title = r.getStringOrNull("Description");
            return t;
        }, p("@Partner", partnerCode));
    }

    /** まもなく期日、とみなす日数。 */
    public int alertDays() {
        var v = master.getConfig(Codes.CfgNoteAlertDays, "14");
        try {
            var n = Integer.parseInt(v == null ? "" : v.trim());
            return n > 0 ? n : 14;
        } catch (NumberFormatException ex) {
            return 14;
        }
    }

    /*================================================================
     * 書き込み
     *
     * どれも「読み直す → 状態を見る → 仕訳を作る → 状態を移す → 履歴を残す」
     * の順で書いてある。更新系はこの形で揃えている。
     *==============================================================*/

    /**
     * 受取証書の登録。請求書の消し込みも同時に行う。
     * 仕訳は 借 受取手形 / 貸 売掛金。
     */
    public int receive(User actor, Note note, List<NoteApplication> applications) {
        requireAccounting(actor);
        validate(note, Codes.NoteReceivable);

        var apps = applications.stream()
                .filter(a -> a.targetId > 0 && a.appliedAmount.signum() > 0)
                .toList();

        var applied = Dec.sum(apps, a -> a.appliedAmount);
        if (applied.compareTo(note.amount) > 0)
            throw new BusinessException(
                    "消し込む合計 " + Fmt.n0(applied) + " 円が、券面額 " + Fmt.n0(note.amount) + " 円を超えています。");

        return db.inTransaction(tx -> {
            var acc = loadAccounts(tx);
            var custody = custodyAccount(acc, Codes.NoteReceivable, note.instrumentType);
            var partnerName = partnerName(tx, note.partnerCode);

            for (var a : apps) applyInvoice(tx, actor, a);

            var label = partnerName + " " + Codes.instrumentName(note.instrumentType) + "受取";
            var j = new Journal();
            j.journalDate = note.issueDate;
            j.journalType = Codes.JnlNormal;
            j.description = label;
            j.status = Codes.JnlDraft;
            j.sourceType = "NOTE";
            j.lines.add(line(Codes.Debit, custody, note.amount, note.partnerCode, label));
            j.lines.add(line(Codes.Credit, acc.receivable(), note.amount, note.partnerCode, label));
            var journalId = JournalService.createInternal(tx, actor, j);
            JournalService.postInternal(tx, actor, journalId);

            note.custodyAccountCode = custody;
            note.status = Codes.NoteHeld;
            note.journalId = journalId;
            var noteId = insertNote(tx, actor, note);

            for (var a : apps) insertApplication(tx, noteId, Codes.NoteTargetInvoice, a);

            var e = new NoteEvent();
            e.eventType = Codes.NoteEvReceive;
            e.eventDate = note.issueDate;
            e.amount = note.amount;
            e.journalId = journalId;
            e.remarks = note.remarks;
            addEvent(tx, actor, noteId, e);

            auditNote(tx, actor, "NOTE_RECEIVED", noteId, label + " " + Fmt.n0(note.amount) + "円");
            return noteId;
        });
    }

    /**
     * 支払証書の振出。債務の消し込みも同時に行う。
     * 仕訳は 借 買掛金・未払金 / 貸 支払手形。
     */
    public int issue(User actor, Note note, List<NoteApplication> applications) {
        requireAccounting(actor);
        validate(note, Codes.NotePayable);

        var apps = applications.stream()
                .filter(a -> a.targetId > 0 && a.appliedAmount.signum() > 0)
                .toList();

        var applied = Dec.sum(apps, a -> a.appliedAmount);
        if (applied.compareTo(note.amount) > 0)
            throw new BusinessException(
                    "消し込む合計 " + Fmt.n0(applied) + " 円が、券面額 " + Fmt.n0(note.amount) + " 円を超えています。");

        return db.inTransaction(tx -> {
            var acc = loadAccounts(tx);
            var custody = custodyAccount(acc, Codes.NotePayable, note.instrumentType);
            var partnerName = partnerName(tx, note.partnerCode);

            /* 相手勘定は債務側に合わせる (買掛金か未払金か) */
            var payableAccount = acc.payableOther();
            for (var a : apps) {
                var code = applyPayable(tx, a);
                if (code != null && !code.isEmpty()) payableAccount = code;
            }

            var label = partnerName + " " + Codes.instrumentName(note.instrumentType) + "振出";
            var j = new Journal();
            j.journalDate = note.issueDate;
            j.journalType = Codes.JnlNormal;
            j.description = label;
            j.status = Codes.JnlDraft;
            j.sourceType = "NOTE";
            j.lines.add(line(Codes.Debit, payableAccount, note.amount, note.partnerCode, label));
            j.lines.add(line(Codes.Credit, custody, note.amount, note.partnerCode, label));
            var journalId = JournalService.createInternal(tx, actor, j);
            JournalService.postInternal(tx, actor, journalId);

            note.custodyAccountCode = custody;
            note.status = Codes.NoteHeld;
            note.journalId = journalId;
            var noteId = insertNote(tx, actor, note);

            for (var a : apps) insertApplication(tx, noteId, Codes.NoteTargetPayable, a);

            var e = new NoteEvent();
            e.eventType = Codes.NoteEvIssue;
            e.eventDate = note.issueDate;
            e.amount = note.amount;
            e.journalId = journalId;
            e.remarks = note.remarks;
            addEvent(tx, actor, noteId, e);

            auditNote(tx, actor, "NOTE_ISSUED", noteId, label + " " + Fmt.n0(note.amount) + "円");
            return noteId;
        });
    }

    /**
     * 裏書譲渡。受け取った手形を、そのまま支払に回す。
     * 仕訳は 借 買掛金 / 貸 受取手形。
     */
    public void endorse(User actor, int noteId, LocalDate eventDate,
                        String counterPartnerCode, Integer payableId, String remarks) {
        requireAccounting(actor);
        if (counterPartnerCode == null || counterPartnerCode.isBlank())
            throw new BusinessException("裏書の相手先を選んでください。");

        db.inTransaction(tx -> {
            var note = lock(tx, noteId, Codes.NoteReceivable, "裏書");
            var acc = loadAccounts(tx);
            var counterName = partnerName(tx, counterPartnerCode);

            var payableAccount = acc.payableOther();
            if (payableId != null) {
                var app = new NoteApplication();
                app.targetId = payableId;
                app.appliedAmount = note.amount;
                var code = applyPayable(tx, app);
                if (code != null && !code.isEmpty()) payableAccount = code;
            }

            var label = note.noteNo + " " + counterName + " へ裏書譲渡";
            var j = new Journal();
            j.journalDate = eventDate;
            j.journalType = Codes.JnlNormal;
            j.description = label;
            j.status = Codes.JnlDraft;
            j.sourceType = "NOTE";
            j.sourceId = noteId;
            j.lines.add(line(Codes.Debit, payableAccount, note.amount, counterPartnerCode, label));
            j.lines.add(line(Codes.Credit, note.custodyAccountCode, note.amount, note.partnerCode, label));
            var journalId = JournalService.createInternal(tx, actor, j);
            JournalService.postInternal(tx, actor, journalId);

            setStatus(tx, actor, noteId, Codes.NoteEndorsed);
            var e = new NoteEvent();
            e.eventType = Codes.NoteEvEndorse;
            e.eventDate = eventDate;
            e.amount = note.amount;
            e.counterPartnerCode = counterPartnerCode;
            e.journalId = journalId;
            e.remarks = remarks;
            addEvent(tx, actor, noteId, e);

            auditNote(tx, actor, "NOTE_ENDORSED", noteId, label);
        });
    }

    /**
     * 割引。銀行に持ち込んで、期日前に現金化する。
     * 仕訳は 借 当座預金 (券面 - 割引料) / 借 手形売却損 / 貸 受取手形。
     */
    public void discount(User actor, int noteId, LocalDate eventDate,
                         String bankAccountCode, BigDecimal feeAmount, String remarks) {
        sellInternal(actor, noteId, eventDate, bankAccountCode, feeAmount, null, remarks,
                Codes.NoteDiscounted, Codes.NoteEvDiscount, "割引", "割引料");
    }

    /**
     * ファクタリング。債権を譲渡して期日前に資金化する。
     * 会計上の動きは割引と同じ形で、相手先と手数料の名前が変わるだけ。
     */
    public void factor(User actor, int noteId, LocalDate eventDate,
                       String bankAccountCode, BigDecimal feeAmount,
                       String counterPartnerCode, String remarks) {
        sellInternal(actor, noteId, eventDate, bankAccountCode, feeAmount, counterPartnerCode,
                remarks, Codes.NoteFactored, Codes.NoteEvFactor,
                "債権譲渡 (ファクタリング)", "手数料");
    }

    /** 割引とファクタリングは仕訳の形が同じなので、1 つにまとめる。 */
    private void sellInternal(User actor, int noteId, LocalDate eventDate,
                              String bankAccountCode, BigDecimal feeAmount,
                              String counterPartnerCode, String remarks,
                              String newStatus, String eventType, String label, String feeLabel) {
        requireAccounting(actor);
        var fee = Dec.max(BigDecimal.ZERO, Dec.roundHalfUp(feeAmount, 0));

        db.inTransaction(tx -> {
            var note = lock(tx, noteId, Codes.NoteReceivable, label);
            var acc = loadAccounts(tx);
            var bank = bankAccountCode == null || bankAccountCode.isBlank() ? acc.bank() : bankAccountCode;

            if (fee.compareTo(note.amount) >= 0)
                throw new BusinessException(feeLabel + "が券面額以上になっています。");

            var desc = note.noteNo + " " + label;
            var journal = new Journal();
            journal.journalDate = eventDate;
            journal.journalType = Codes.JnlNormal;
            journal.description = desc;
            journal.status = Codes.JnlDraft;
            journal.sourceType = "NOTE";
            journal.sourceId = noteId;
            journal.lines.add(line(Codes.Debit, bank, note.amount.subtract(fee), null, desc));
            if (fee.signum() > 0)
                journal.lines.add(line(Codes.Debit, acc.saleLoss(), fee, null, desc + " " + feeLabel));
            journal.lines.add(
                    line(Codes.Credit, note.custodyAccountCode, note.amount, note.partnerCode, desc));

            var journalId = JournalService.createInternal(tx, actor, journal);
            JournalService.postInternal(tx, actor, journalId);

            setStatus(tx, actor, noteId, newStatus);
            var e = new NoteEvent();
            e.eventType = eventType;
            e.eventDate = eventDate;
            e.amount = note.amount;
            e.feeAmount = fee;
            e.bankAccountCode = bank;
            e.counterPartnerCode = counterPartnerCode;
            e.journalId = journalId;
            e.remarks = remarks;
            addEvent(tx, actor, noteId, e);

            auditNote(tx, actor, "NOTE_" + eventType, noteId, desc + " " + feeLabel + " " + Fmt.n0(fee) + "円");
        });
    }

    /**
     * 期日の決済。
     *   受取 : 借 当座預金 / 貸 受取手形
     *   支払 : 借 支払手形 / 貸 当座預金
     */
    public void settle(User actor, int noteId, LocalDate eventDate,
                       String bankAccountCode, String remarks) {
        requireAccounting(actor);

        db.inTransaction(tx -> {
            var note = lock(tx, noteId, null, "決済");
            var acc = loadAccounts(tx);
            var bank = bankAccountCode == null || bankAccountCode.isBlank() ? acc.bank() : bankAccountCode;

            var label = note.noteNo + " 期日決済";
            var journal = new Journal();
            journal.journalDate = eventDate;
            journal.journalType = Codes.JnlNormal;
            journal.description = label;
            journal.status = Codes.JnlDraft;
            journal.sourceType = "NOTE";
            journal.sourceId = noteId;

            if (note.isReceivable()) {
                journal.lines.add(line(Codes.Debit, bank, note.amount, null, label));
                journal.lines.add(line(Codes.Credit, note.custodyAccountCode, note.amount,
                        note.partnerCode, label));
            } else {
                journal.lines.add(line(Codes.Debit, note.custodyAccountCode, note.amount,
                        note.partnerCode, label));
                journal.lines.add(line(Codes.Credit, bank, note.amount, null, label));
            }

            var journalId = JournalService.createInternal(tx, actor, journal);
            JournalService.postInternal(tx, actor, journalId);

            Database.execute(tx, """

                    UPDATE dbo.t_note
                    SET Status = @Status, SettleAccountCode = @Acc, SettledDate = @Date,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE NoteId = @Id;""",
                    p("@Id", noteId), p("@Status", Codes.NoteSettled), p("@Acc", bank),
                    p("@Date", eventDate), p("@User", actor.userId));

            var e = new NoteEvent();
            e.eventType = Codes.NoteEvSettle;
            e.eventDate = eventDate;
            e.amount = note.amount;
            e.bankAccountCode = bank;
            e.journalId = journalId;
            e.remarks = remarks;
            addEvent(tx, actor, noteId, e);

            auditNote(tx, actor, "NOTE_SETTLED", noteId, label + " " + Fmt.n0(note.amount) + "円");
        });
    }

    /**
     * 不渡り。受取手形を不渡手形へ振り替える。
     * 仕訳は 借 不渡手形 / 貸 受取手形。
     */
    public void dishonor(User actor, int noteId, LocalDate eventDate, String remarks) {
        requireAccounting(actor);

        db.inTransaction(tx -> {
            var note = lock(tx, noteId, Codes.NoteReceivable, "不渡");
            var acc = loadAccounts(tx);

            var label = note.noteNo + " 不渡";
            var j = new Journal();
            j.journalDate = eventDate;
            j.journalType = Codes.JnlNormal;
            j.description = label;
            j.status = Codes.JnlDraft;
            j.sourceType = "NOTE";
            j.sourceId = noteId;
            j.lines.add(line(Codes.Debit, acc.dishonored(), note.amount, note.partnerCode, label));
            j.lines.add(line(Codes.Credit, note.custodyAccountCode, note.amount, note.partnerCode, label));
            var journalId = JournalService.createInternal(tx, actor, j);
            JournalService.postInternal(tx, actor, journalId);

            setStatus(tx, actor, noteId, Codes.NoteDishonored);
            var e = new NoteEvent();
            e.eventType = Codes.NoteEvDishonor;
            e.eventDate = eventDate;
            e.amount = note.amount;
            e.journalId = journalId;
            e.remarks = remarks;
            addEvent(tx, actor, noteId, e);

            auditNote(tx, actor, "NOTE_DISHONORED", noteId, label);
        });
    }

    /**
     * 期日の延期 (ジャンプ)。
     * 券面の金額は動かないため、仕訳は作らない。期日だけを書き換える。
     */
    public void jump(User actor, int noteId, LocalDate eventDate, LocalDate newDueDate, String remarks) {
        requireAccounting(actor);

        db.inTransaction(tx -> {
            var note = lock(tx, noteId, null, "期日の延期");
            if (!newDueDate.isAfter(note.dueDate))
                throw new BusinessException("新しい期日は、いまの期日より後にしてください。");

            Database.execute(tx, """

                    UPDATE dbo.t_note
                    SET DueDate = @Due, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE NoteId = @Id;""",
                    p("@Id", noteId), p("@Due", newDueDate), p("@User", actor.userId));

            var e = new NoteEvent();
            e.eventType = Codes.NoteEvJump;
            e.eventDate = eventDate;
            e.amount = note.amount;
            e.newDueDate = newDueDate;
            e.remarks = remarks;
            addEvent(tx, actor, noteId, e);

            auditNote(tx, actor, "NOTE_JUMPED", noteId,
                    note.noteNo + " 期日 " + Fmt.d(note.dueDate, "yyyy-MM-dd") + " → " + Fmt.d(newDueDate, "yyyy-MM-dd"));
        });
    }

    /** 取り消しで戻す消し込み 1 件 (C# のタプル (Type, Id, Amount))。 */
    private record AppRow(String type, int id, BigDecimal amount) { }

    /**
     * 取り消し。発生の仕訳を赤伝で戻し、消し込みも元に戻す。
     * 状態が動いた (裏書・割引・決済した) ものは取り消せない。
     */
    public void cancel(User actor, int noteId, String reason) {
        requireAccounting(actor);

        db.inTransaction(tx -> {
            var note = lock(tx, noteId, null, "取り消し");

            var moved = Conv.toInt(Database.scalar(tx, """

                    SELECT COUNT(*) FROM dbo.t_note_event
                    WHERE NoteId = @Id AND EventType NOT IN (@Recv, @Issue);""",
                    p("@Id", noteId), p("@Recv", Codes.NoteEvReceive), p("@Issue", Codes.NoteEvIssue)));

            if (moved > 0)
                throw new BusinessException(
                        "裏書・割引・決済などを行ったあとの証書は取り消せません。\n" +
                        "取り消す場合は、その操作を戻す仕訳を手で入れてください。");

            /*--- 消し込みを戻す ---*/
            var apps = Database.query(tx,
                    "SELECT TargetType, TargetId, AppliedAmount FROM dbo.t_note_application WHERE NoteId = @Id;",
                    r -> new AppRow(r.getString("TargetType"), r.getInt("TargetId"), r.getDecimal("AppliedAmount")),
                    p("@Id", noteId));

            for (var a : apps) {
                if (Codes.NoteTargetInvoice.equals(a.type())) {
                    Database.execute(tx, """

                            UPDATE dbo.t_invoice
                            SET ReceivedAmount = ReceivedAmount - @Amount,
                                Status = CASE WHEN ReceivedAmount - @Amount <= 0 THEN N'ISSUED' ELSE N'PARTIAL' END,
                                UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                            WHERE InvoiceId = @Id;""", p("@Id", a.id()), p("@Amount", a.amount()), p("@User", actor.userId));
                } else {
                    Database.execute(tx, """

                            UPDATE dbo.t_payable
                            SET PaidAmount = PaidAmount - @Amount,
                                Status = CASE WHEN PaidAmount - @Amount <= 0 THEN N'OPEN' ELSE N'PARTIAL' END
                            WHERE PayableId = @Id;""", p("@Id", a.id()), p("@Amount", a.amount()));
                }
            }

            Database.execute(tx,
                    "DELETE FROM dbo.t_note_application WHERE NoteId = @Id;", p("@Id", noteId));

            /*--- 発生の仕訳を赤伝で戻す ---*/
            if (note.journalId != null) {
                JournalService.reverseInternal(tx, actor, note.journalId, LocalDate.now(),
                        reason != null ? reason : note.noteNo + " の取り消し");
            }

            setStatus(tx, actor, noteId, Codes.NoteCanceled);
            auditNote(tx, actor, "NOTE_CANCELED", noteId,
                    note.noteNo + " " + (reason == null || reason.isBlank() ? "" : "理由: " + reason));
        });
    }

    /*================================================================
     * 内側の道具
     *==============================================================*/

    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("この操作は経理または管理者だけが行えます。");
    }

    private static void validate(Note note, String expectedKind) {
        note.noteKind = expectedKind;

        if (note.amount.signum() <= 0) throw new BusinessException("金額を入れてください。");
        if (note.partnerCode == null || note.partnerCode.isBlank())
            throw new BusinessException("取引先を選んでください。");
        if (note.dueDate.isBefore(note.issueDate))
            throw new BusinessException("支払期日は、振出日以降にしてください。");

        var inst = note.instrumentType;
        if (!(Codes.InstBill.equals(inst) || Codes.InstDensai.equals(inst)
                || Codes.InstFactoring.equals(inst) || Codes.InstCheck.equals(inst)))
            throw new BusinessException("証書の種類が正しくありません。");
    }

    /** 仕訳に使う勘定科目。設定から引く。 */
    private record NoteAccounts(
            String noteReceivable, String notePayable,
            String densaiReceivable, String densaiPayable,
            String dishonored, String saleLoss,
            String receivable, String payableOther, String bank) { }

    private static NoteAccounts loadAccounts(DbTx tx) {
        return new NoteAccounts(
                MasterService.getConfig(tx, Codes.CfgAccNoteReceivable, "1145"),
                MasterService.getConfig(tx, Codes.CfgAccNotePayable, "2105"),
                MasterService.getConfig(tx, Codes.CfgAccDensaiReceivable, "1147"),
                MasterService.getConfig(tx, Codes.CfgAccDensaiPayable, "2106"),
                MasterService.getConfig(tx, Codes.CfgAccNoteDishonored, "1146"),
                MasterService.getConfig(tx, Codes.CfgAccNoteSaleLoss, "7120"),
                MasterService.getConfig(tx, Codes.CfgAccReceivable, "1140"),
                MasterService.getConfig(tx, Codes.CfgAccPayableOther, "2120"),
                MasterService.getConfig(tx, Codes.CfgAccBank, "1120"));
    }

    /** その証書を載せる勘定科目。でんさいは手形と分けている。 */
    private static String custodyAccount(NoteAccounts acc, String kind, String instrument) {
        return Codes.NoteReceivable.equals(kind)
                ? (Codes.InstDensai.equals(instrument) ? acc.densaiReceivable() : acc.noteReceivable())
                : (Codes.InstDensai.equals(instrument) ? acc.densaiPayable() : acc.notePayable());
    }

    private static String partnerName(DbTx tx, String code) {
        var v = Database.scalar(tx,
                "SELECT PartnerName FROM dbo.m_partner WHERE PartnerCode = @Code;",
                p("@Code", code));
        return v instanceof String s ? s : code;
    }

    /** 更新のために 1 枚を読み、動かせる状態かを確かめる。 */
    private static Note lock(DbTx tx, int noteId, String expectedKind, String operation) {
        var note = Database.queryFirst(tx, """

                SELECT NoteId, NoteNo, NoteKind, InstrumentType, PartnerCode, DueDate, Amount, Status,
                       CustodyAccountCode, JournalId
                FROM dbo.t_note WITH (UPDLOCK) WHERE NoteId = @Id;""", r -> {
            var n = new Note();
            n.noteId = r.getInt("NoteId");
            n.noteNo = r.getString("NoteNo");
            n.noteKind = r.getString("NoteKind");
            n.instrumentType = r.getString("InstrumentType");
            n.partnerCode = r.getString("PartnerCode");
            n.dueDate = r.getDate("DueDate");
            n.amount = r.getDecimal("Amount");
            n.status = r.getString("Status");
            n.custodyAccountCode = r.getString("CustodyAccountCode");
            n.journalId = r.getIntOrNull("JournalId");
            return n;
        }, p("@Id", noteId));
        if (note == null) throw new BusinessException("対象の証書が見つかりません。");

        if (!Codes.NoteHeld.equals(note.status))
            throw new BusinessException(
                    note.noteNo + " : 状態が「" + note.statusName() + "」のため、" + operation + "はできません。");

        if (expectedKind != null && !note.noteKind.equals(expectedKind))
            throw new BusinessException(
                    note.noteNo + " : " + Codes.noteKindName(expectedKind) + "の証書でないため、" + operation + "はできません。");

        return note;
    }

    private static int insertNote(DbTx tx, User actor, Note n) {
        var prefix = Codes.NoteReceivable.equals(n.noteKind) ? "NTR" : "NTP";
        var noteNo = NumberGenerator.nextByPrefix(tx, prefix, n.issueDate, 4);

        return Conv.toInt(Database.scalar(tx, """

                INSERT INTO dbo.t_note
                 (NoteNo, NoteKind, InstrumentType, PartnerCode, DraftNo, IssueDate, DueDate, Amount, Status,
                  DrawerName, PayerBankName, PayerBranchName, CustodyAccountCode,
                  SourceType, SourceId, JournalId, Remarks, CreatedByUserId, UpdatedByUserId)
                OUTPUT INSERTED.NoteId
                VALUES (@No, @Kind, @Inst, @Partner, @Draft, @Issue, @Due, @Amount, @Status,
                        @Drawer, @Bank, @Branch, @Custody,
                        @SrcType, @SrcId, @Journal, @Remarks, @User, @User);""",
                p("@No", noteNo), p("@Kind", n.noteKind), p("@Inst", n.instrumentType),
                p("@Partner", n.partnerCode), p("@Draft", n.draftNo),
                p("@Issue", n.issueDate), p("@Due", n.dueDate),
                p("@Amount", n.amount), p("@Status", n.status),
                p("@Drawer", n.drawerName), p("@Bank", n.payerBankName), p("@Branch", n.payerBranchName),
                p("@Custody", n.custodyAccountCode),
                p("@SrcType", n.sourceType), p("@SrcId", n.sourceId), p("@Journal", n.journalId),
                p("@Remarks", n.remarks), p("@User", actor.userId)));
    }

    private static void insertApplication(DbTx tx, int noteId, String targetType, NoteApplication a) {
        Database.execute(tx, """

                INSERT INTO dbo.t_note_application (NoteId, TargetType, TargetId, AppliedAmount)
                VALUES (@Note, @Type, @Target, @Amount);""",
                p("@Note", noteId), p("@Type", targetType),
                p("@Target", a.targetId), p("@Amount", a.appliedAmount));
    }

    private static void setStatus(DbTx tx, User actor, int noteId, String status) {
        Database.execute(tx, """

                UPDATE dbo.t_note
                SET Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE NoteId = @Id;""", p("@Id", noteId), p("@Status", status), p("@User", actor.userId));
    }

    private static void addEvent(DbTx tx, User actor, int noteId, NoteEvent e) {
        var no = Conv.toInt(Database.scalar(tx,
                "SELECT ISNULL(MAX([EventNo]), 0) + 1 FROM dbo.t_note_event WHERE NoteId = @Id;",
                p("@Id", noteId)));

        Database.execute(tx, """

                INSERT INTO dbo.t_note_event
                 (NoteId, [EventNo], EventType, EventDate, Amount, FeeAmount,
                  CounterPartnerCode, BankAccountCode, NewDueDate, JournalId, Remarks, CreatedByUserId)
                VALUES (@Note, @No, @Type, @Date, @Amount, @Fee,
                        @Counter, @Bank, @NewDue, @Journal, @Remarks, @User);""",
                p("@Note", noteId), p("@No", no), p("@Type", e.eventType), p("@Date", e.eventDate),
                p("@Amount", e.amount), p("@Fee", e.feeAmount),
                p("@Counter", e.counterPartnerCode), p("@Bank", e.bankAccountCode),
                p("@NewDue", e.newDueDate), p("@Journal", e.journalId),
                p("@Remarks", e.remarks), p("@User", actor.userId));
    }

    /** 消し込む請求書 (C# のタプル (No, Status, Amount, Received))。 */
    private record InvRow(String no, String status, BigDecimal amount, BigDecimal received) { }

    /** 請求書を消し込む。残額を確かめてから更新する。 */
    private static void applyInvoice(DbTx tx, User actor, NoteApplication a) {
        var inv = Database.queryFirst(tx, """

                SELECT InvoiceNo, Status, Amount, ReceivedAmount
                FROM dbo.t_invoice WITH (UPDLOCK) WHERE InvoiceId = @Id;""",
                r -> new InvRow(r.getString("InvoiceNo"), r.getString("Status"),
                        r.getDecimal("Amount"), r.getDecimal("ReceivedAmount")),
                p("@Id", a.targetId));

        if (inv == null || inv.no() == null) throw new BusinessException("消し込む請求書が見つかりません。");
        if (!("ISSUED".equals(inv.status()) || "PARTIAL".equals(inv.status())))
            throw new BusinessException(inv.no() + " : この請求書は消し込めない状態です。");

        var outstanding = inv.amount().subtract(inv.received());
        if (a.appliedAmount.compareTo(outstanding) > 0)
            throw new BusinessException(
                    inv.no() + " : 消し込む額 " + Fmt.n0(a.appliedAmount) + " 円が残額 " + Fmt.n0(outstanding) + " 円を超えています。");

        var received = inv.received().add(a.appliedAmount);
        Database.execute(tx, """

                UPDATE dbo.t_invoice
                SET ReceivedAmount = @Recv, Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE InvoiceId = @Id;""",
                p("@Id", a.targetId), p("@Recv", received), p("@User", actor.userId),
                p("@Status", received.compareTo(inv.amount()) >= 0 ? "PAID" : "PARTIAL"));
    }

    /** 消し込む債務 (C# のタプル (No, Status, Amount, Paid, Account))。 */
    private record PayRow(String no, String status, BigDecimal amount, BigDecimal paid, String account) { }

    /** 債務を消し込む。相手勘定 (買掛金 / 未払金) を返す。 */
    private static String applyPayable(DbTx tx, NoteApplication a) {
        var pa = Database.queryFirst(tx, """

                SELECT PayableNo, Status, Amount, PaidAmount, AccountCode
                FROM dbo.t_payable WITH (UPDLOCK) WHERE PayableId = @Id;""",
                r -> new PayRow(r.getString("PayableNo"), r.getString("Status"),
                        r.getDecimal("Amount"), r.getDecimal("PaidAmount"), r.getString("AccountCode")),
                p("@Id", a.targetId));

        if (pa == null || pa.no() == null) throw new BusinessException("消し込む債務が見つかりません。");
        if (!("OPEN".equals(pa.status()) || "PARTIAL".equals(pa.status())))
            throw new BusinessException(pa.no() + " : この債務は消し込めない状態です。");

        var outstanding = pa.amount().subtract(pa.paid());
        if (a.appliedAmount.compareTo(outstanding) > 0)
            throw new BusinessException(
                    pa.no() + " : 消し込む額 " + Fmt.n0(a.appliedAmount) + " 円が残額 " + Fmt.n0(outstanding) + " 円を超えています。");

        var paid = pa.paid().add(a.appliedAmount);
        Database.execute(tx, """

                UPDATE dbo.t_payable SET PaidAmount = @Paid, Status = @Status WHERE PayableId = @Id;""",
                p("@Id", a.targetId), p("@Paid", paid),
                p("@Status", paid.compareTo(pa.amount()) >= 0 ? "PAID" : "PARTIAL"));

        return pa.account();
    }

    /** 仕訳の 1 行。資金の動きだけなので税区分は付けない。 */
    private static JournalLine line(char drCr, String accountCode, BigDecimal amount,
                                    String partnerCode, String description) {
        var l = new JournalLine();
        l.drCr = drCr;
        l.accountCode = accountCode;
        l.deptCode = Codes.DeptCommon;
        l.partnerCode = partnerCode;
        l.amount = amount;
        l.taxCode = null;
        l.taxAmount = BigDecimal.ZERO;
        l.description = description.length() > 200 ? description.substring(0, 200) : description;
        return l;
    }

    /**
     * 証書の操作を監査ログに残す。
     * AuditService は対象種別を引数で受けるが、ここでは常に NOTE。
     * 記録できないこと自体は業務を止める理由にしないので、握って進める。
     */
    private static void auditNote(DbTx tx, User actor, String eventType, int noteId, String detail) {
        try {
            Database.execute(tx, """

                    INSERT INTO dbo.t_audit_log (UserId, LoginId, EventType, TargetType, TargetId, Detail)
                    VALUES (@UserId, @LoginId, @EventType, N'NOTE', @TargetId, @Detail);""",
                    p("@UserId", actor.userId), p("@LoginId", actor.loginId),
                    p("@EventType", eventType), p("@TargetId", Integer.toString(noteId)),
                    p("@Detail", detail.length() > 2000 ? detail.substring(0, 2000) : detail));
        } catch (Exception ex) {
            /* 監査ログが書けないことで業務を止めない */
        }
    }
}
