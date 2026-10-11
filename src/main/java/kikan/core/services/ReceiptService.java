package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.*;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/**
 * 入金業務。得意先からの入金を登録し、発行済みの請求書に充当して売掛金を消し込む。
 *
 * 確定時の仕訳 :
 *   借) 普通預金 等      実際の入金額
 *   借) 支払手数料       先方が差し引いた振込手数料 (税抜 + 控除対象外)
 *   借) 仮払消費税等     手数料の控除対象消費税
 *       貸) 売掛金       充当した合計
 *       貸) 仮受金       充当しきれなかった額 (過入金)
 */
public final class ReceiptService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final InvoiceService invoice;

    public ReceiptService(Database db, AuditService audit, MasterService master, InvoiceService invoice) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.invoice = invoice;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT r.ReceiptId, r.ReceiptNo, r.PartnerCode, p.PartnerName, r.ReceiptDate,
                   r.DepositAccountCode, a.AccountName AS DepositAccountName,
                   r.Amount, r.FeeAmount, r.Status, r.JournalId, j.JournalNo,
                   r.ConfirmedAt, r.ConfirmedByUserId, cu.UserName AS ConfirmedByName, r.Remarks,
                   r.CreatedAt, r.CreatedByUserId, r.UpdatedAt, r.UpdatedByUserId, r.RowVer
            FROM dbo.t_receipt r
            INNER JOIN dbo.m_partner p ON p.PartnerCode = r.PartnerCode
            INNER JOIN dbo.m_account a ON a.AccountCode = r.DepositAccountCode
            LEFT JOIN dbo.t_journal j ON j.JournalId = r.JournalId
            LEFT JOIN dbo.m_user cu ON cu.UserId = r.ConfirmedByUserId""";

    private static Receipt map(Row r) throws SQLException {
        var x = new Receipt();
        x.receiptId = r.getInt("ReceiptId");
        x.receiptNo = r.getString("ReceiptNo");
        x.partnerCode = r.getString("PartnerCode");
        x.partnerName = r.getStringOrNull("PartnerName");
        x.receiptDate = r.getDate("ReceiptDate");
        x.depositAccountCode = r.getString("DepositAccountCode");
        x.depositAccountName = r.getStringOrNull("DepositAccountName");
        x.amount = r.getDecimal("Amount");
        x.feeAmount = r.getDecimal("FeeAmount");
        x.status = r.getString("Status");
        x.journalId = r.getIntOrNull("JournalId");
        x.journalNo = r.getStringOrNull("JournalNo");
        x.confirmedAt = r.getDateTimeOrNull("ConfirmedAt");
        x.confirmedByUserId = r.getIntOrNull("ConfirmedByUserId");
        x.confirmedByName = r.getStringOrNull("ConfirmedByName");
        x.remarks = r.getStringOrNull("Remarks");
        x.createdAt = r.getDateTime("CreatedAt");
        x.createdByUserId = r.getInt("CreatedByUserId");
        x.updatedAt = r.getDateTime("UpdatedAt");
        x.updatedByUserId = r.getInt("UpdatedByUserId");
        x.rowVer = r.getBytes("RowVer");
        return x;
    }

    public Receipt get(int receiptId) {
        return get(receiptId, true);
    }

    public Receipt get(int receiptId, boolean withDetails) {
        var r = db.queryFirst(Select + " WHERE r.ReceiptId = @Id;", ReceiptService::map, p("@Id", receiptId));
        if (r == null) return null;
        if (withDetails) r.details = listDetails(receiptId);
        return r;
    }

    public List<ReceiptDetail> listDetails(int receiptId) {
        return new ArrayList<>(db.query("""

                SELECT d.ReceiptDetailId, d.ReceiptId, d.InvoiceId, d.AppliedAmount,
                       i.InvoiceNo, i.Title, i.InvoiceDate, i.DueDate, i.Amount,
                       /* 確定済みの入金は請求書の入金済額に反映されているため、自分の充当分を差し引く */
                       i.ReceivedAmount - CASE WHEN r.Status = N'CONFIRMED' THEN d.AppliedAmount ELSE 0 END AS AlreadyReceived
                FROM dbo.t_receipt_detail d
                INNER JOIN dbo.t_receipt r ON r.ReceiptId = d.ReceiptId
                INNER JOIN dbo.t_invoice i ON i.InvoiceId = d.InvoiceId
                WHERE d.ReceiptId = @Id
                ORDER BY i.DueDate, i.InvoiceNo;""", r -> {
            var d = new ReceiptDetail();
            d.receiptDetailId = r.getInt("ReceiptDetailId");
            d.receiptId = r.getInt("ReceiptId");
            d.invoiceId = r.getInt("InvoiceId");
            d.appliedAmount = r.getDecimal("AppliedAmount");
            d.invoiceNo = r.getStringOrNull("InvoiceNo");
            d.invoiceTitle = r.getStringOrNull("Title");
            d.invoiceDate = r.getDateOrNull("InvoiceDate");
            d.dueDate = r.getDateOrNull("DueDate");
            d.invoiceAmount = r.getDecimal("Amount");
            d.alreadyReceived = r.getDecimal("AlreadyReceived");
            return d;
        }, p("@Id", receiptId)));
    }

    public List<Receipt> search(BillingFilter f) {
        return db.query(Select + """

                WHERE (@From IS NULL OR r.ReceiptDate >= @From)
                  AND (@To IS NULL OR r.ReceiptDate <= @To)
                  AND (@Status IS NULL OR r.Status = @Status)
                  AND (@Partner IS NULL OR r.PartnerCode = @Partner)
                  AND (@Keyword IS NULL OR r.ReceiptNo LIKE @Keyword OR p.PartnerName LIKE @Keyword OR r.Remarks LIKE @Keyword)
                ORDER BY r.ReceiptDate DESC, r.ReceiptNo DESC;""",
                ReceiptService::map,
                p("@From", f.from), p("@To", f.to), p("@Status", f.status),
                p("@Partner", f.partnerCode),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    /**
     * 得意先の未入金の請求書を、消込の候補として並べる。
     * 期日の古い順に、入金額を自動で割り当てる。
     */
    public List<ReceiptDetail> buildCandidates(String partnerCode, BigDecimal available) {
        return buildCandidates(partnerCode, available, null);
    }

    /**
     * 入金額を、未入金の請求書へ古い順に充当した案を作る。
     *
     * reserved には「まだ確定していない入金が、
     * その請求書に対して既に押さえている額」を渡せる。
     * 請求書の入金済額は確定した入金しか数えないため、
     * 渡さないと同じ請求書を二重に充当した案ができてしまう。
     */
    public List<ReceiptDetail> buildCandidates(String partnerCode, BigDecimal available, Map<Integer, BigDecimal> reserved) {
        var remaining = available;
        var list = new ArrayList<ReceiptDetail>();

        for (var inv : invoice.listOpenByPartner(partnerCode)) {
            var outstanding = inv.outstandingAmount();
            if (reserved != null && reserved.get(inv.invoiceId) instanceof BigDecimal taken)
                outstanding = outstanding.subtract(taken);

            if (outstanding.signum() <= 0) continue;

            var applied = Dec.min(remaining, outstanding);
            if (applied.signum() < 0) applied = BigDecimal.ZERO;
            remaining = remaining.subtract(applied);

            var d = new ReceiptDetail();
            d.invoiceId = inv.invoiceId;
            d.invoiceNo = inv.invoiceNo;
            d.invoiceTitle = inv.title;
            d.invoiceDate = inv.invoiceDate;
            d.dueDate = inv.dueDate;
            d.invoiceAmount = inv.amount;
            d.alreadyReceived = inv.receivedAmount;
            d.appliedAmount = applied;
            list.add(d);
        }

        return list;
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    public List<ValidationIssue> validate(Receipt receipt) {
        var issues = new ArrayList<ValidationIssue>();

        if (receipt.partnerCode == null || receipt.partnerCode.isBlank())
            issues.add(new ValidationIssue(true, "得意先", "入金元の得意先を選択してください。"));

        if (receipt.amount.signum() <= 0)
            issues.add(new ValidationIssue(true, "入金額", "入金額は 0 より大きい値にしてください。"));

        if (receipt.feeAmount.signum() < 0)
            issues.add(new ValidationIssue(true, "振込手数料", "振込手数料に負の値は入力できません。"));

        if (receipt.depositAccountCode == null || receipt.depositAccountCode.isBlank())
            issues.add(new ValidationIssue(true, "入金口座", "入金先の口座科目を選択してください。"));

        var applied = receipt.details.stream().filter(d -> d.appliedAmount.signum() > 0).toList();

        if (applied.isEmpty()) {
            issues.add(new ValidationIssue(false, "消込",
                    "充当する請求書がありません。入金額の全額が仮受金に計上されます。"));
        }

        if (receipt.appliedTotal().compareTo(receipt.availableAmount()) > 0) {
            issues.add(new ValidationIssue(true, "消込",
                    "充当額の合計 " + Fmt.n0(receipt.appliedTotal()) + " 円が、入金額と手数料の合計 "
                            + Fmt.n0(receipt.availableAmount()) + " 円を超えています。"));
        }

        // 残額は画面の表示値ではなく、請求書の実データで判定する
        for (var d : applied) {
            var inv = invoice.get(d.invoiceId, false);
            if (inv == null) {
                issues.add(new ValidationIssue(true, "消込", "充当先の請求書が見つかりません。"));
                continue;
            }

            if (!inv.isOpen()) {
                issues.add(new ValidationIssue(true, inv.invoiceNo,
                        "ステータスが「" + inv.statusName() + "」のため消し込めません。"));
                continue;
            }

            if (d.appliedAmount.compareTo(inv.outstandingAmount()) > 0) {
                issues.add(new ValidationIssue(true, inv.invoiceNo,
                        "充当額 " + Fmt.n0(d.appliedAmount) + " 円が残額 " + Fmt.n0(inv.outstandingAmount()) + " 円を超えています。"));
            }
        }

        if (receipt.suspenseAmount().signum() > 0) {
            issues.add(new ValidationIssue(false, "過入金",
                    "充当しきれない " + Fmt.n0(receipt.suspenseAmount()) + " 円は仮受金に計上されます。"));
        }

        return issues;
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    private record Cur(String status, byte[] rowVer) { }

    public int save(User actor, Receipt receipt) {
        requireAccounting(actor);

        if (receipt.receiptId != 0 && !receipt.isEditable())
            throw new BusinessException("ステータスが「" + receipt.statusName() + "」の入金は編集できません。");

        var errors = validate(receipt).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        return db.inTransaction(tx -> {
            if (receipt.receiptId == 0) {
                receipt.receiptNo = NumberGenerator.nextReceiptNo(tx, receipt.receiptDate);
                receipt.status = Codes.RcpDraft;

                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_receipt
                         (ReceiptNo, PartnerCode, ReceiptDate, DepositAccountCode, Amount, FeeAmount, Status,
                          Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.ReceiptId
                        VALUES (@No, @Partner, @Date, @Acc, @Amount, @Fee, @Status, @Remarks, @User, @User);""",
                        p("@No", receipt.receiptNo), p("@Partner", receipt.partnerCode),
                        p("@Date", receipt.receiptDate), p("@Acc", receipt.depositAccountCode),
                        p("@Amount", receipt.amount), p("@Fee", receipt.feeAmount),
                        p("@Status", receipt.status), p("@Remarks", receipt.remarks), p("@User", actor.userId));

                receipt.receiptId = Conv.toInt(id);
                AuditService.log(tx, actor, "RECEIPT_CREATED", "RECEIPT", Integer.toString(receipt.receiptId),
                        receipt.receiptNo + " " + (receipt.partnerName == null ? "" : receipt.partnerName) + " " + Fmt.n0(receipt.amount) + "円");
            } else {
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_receipt WITH (UPDLOCK) WHERE ReceiptId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", receipt.receiptId));
                if (cur == null) throw new BusinessException("対象の入金が見つかりません。");

                if (!Codes.RcpDraft.equals(cur.status()))
                    throw new BusinessException("ステータスが「" + Codes.receiptStatusName(cur.status()) + "」に変わっています。画面を再表示してください。");

                if (receipt.rowVer != null && !Arrays.equals(cur.rowVer(), receipt.rowVer))
                    throw new BusinessException("他の利用者がこの入金を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.t_receipt
                        SET PartnerCode = @Partner, ReceiptDate = @Date, DepositAccountCode = @Acc,
                            Amount = @Amount, FeeAmount = @Fee, Remarks = @Remarks,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE ReceiptId = @Id;""",
                        p("@Id", receipt.receiptId), p("@Partner", receipt.partnerCode),
                        p("@Date", receipt.receiptDate), p("@Acc", receipt.depositAccountCode),
                        p("@Amount", receipt.amount), p("@Fee", receipt.feeAmount),
                        p("@Remarks", receipt.remarks), p("@User", actor.userId));

                Database.execute(tx,
                        "DELETE FROM dbo.t_receipt_detail WHERE ReceiptId = @Id;", p("@Id", receipt.receiptId));

                AuditService.log(tx, actor, "RECEIPT_UPDATED", "RECEIPT", Integer.toString(receipt.receiptId), receipt.receiptNo);
            }

            for (var d : receipt.details) {
                if (d.appliedAmount.signum() <= 0) continue;
                Database.execute(tx, """

                        INSERT INTO dbo.t_receipt_detail (ReceiptId, InvoiceId, AppliedAmount)
                        VALUES (@R, @I, @A);""",
                        p("@R", receipt.receiptId), p("@I", d.invoiceId), p("@A", d.appliedAmount));
            }

            return receipt.receiptId;
        });
    }

    /*================================================================
     * 確定 (消込と仕訳)
     *==============================================================*/

    private record InvLock(String no, String status, BigDecimal amount, BigDecimal received) { }

    /** 入金を確定し、売掛金を消し込んで仕訳を起票する。 */
    public int confirm(User actor, int receiptId, boolean postJournal) {
        requireAccounting(actor);

        return db.inTransaction(tx -> {
            var head = loadForUpdate(tx, receiptId);

            if (!Codes.RcpDraft.equals(head.status))
                throw new BusinessException("ステータスが「" + head.statusName() + "」の入金は確定できません。");

            var receipt = get(receiptId);
            if (receipt == null) throw new BusinessException("対象の入金が見つかりません。");

            /*--- 請求書ごとに残額を確認しながら消し込む ---*/
            for (var d : receipt.details) {
                var inv = Database.queryFirst(tx, """

                        SELECT InvoiceNo, Status, Amount, ReceivedAmount
                        FROM dbo.t_invoice WITH (UPDLOCK) WHERE InvoiceId = @Id;""",
                        r -> new InvLock(r.getString(0), r.getString(1), r.getDecimal(2), r.getDecimal(3)),
                        p("@Id", d.invoiceId));
                if (inv == null) throw new BusinessException("充当先の請求書が見つかりません。");

                if (!(Codes.InvIssued.equals(inv.status()) || Codes.InvPartial.equals(inv.status())))
                    throw new BusinessException(inv.no() + " : ステータスが「" + Codes.invoiceStatusName(inv.status()) + "」のため消し込めません。");

                var outstanding = inv.amount().subtract(inv.received());
                if (d.appliedAmount.compareTo(outstanding) > 0)
                    throw new BusinessException(inv.no() + " : 充当額 " + Fmt.n0(d.appliedAmount) + " 円が残額 " + Fmt.n0(outstanding) + " 円を超えています。");

                var received = inv.received().add(d.appliedAmount);
                var status = received.compareTo(inv.amount()) >= 0 ? Codes.InvPaid : Codes.InvPartial;

                Database.execute(tx, """

                        UPDATE dbo.t_invoice
                        SET ReceivedAmount = @Received, Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE InvoiceId = @Id;""",
                        p("@Id", d.invoiceId), p("@Received", received), p("@Status", status), p("@User", actor.userId));
            }

            /*--- 仕訳 ---*/
            var journal = buildReceiptJournal(receipt);
            var journalId = JournalService.createInternal(tx, actor, journal);
            if (postJournal) JournalService.postInternal(tx, actor, journalId);

            Database.execute(tx, """

                    UPDATE dbo.t_receipt
                    SET Status = @Status, JournalId = @Jid, ConfirmedAt = SYSDATETIME(), ConfirmedByUserId = @User,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE ReceiptId = @Id;""",
                    p("@Id", receiptId), p("@Status", Codes.RcpConfirmed), p("@Jid", journalId), p("@User", actor.userId));

            AuditService.log(tx, actor, "RECEIPT_CONFIRMED", "RECEIPT", Integer.toString(receiptId),
                    receipt.receiptNo + " " + Fmt.n0(receipt.amount) + "円 / 消込 " + receipt.details.size() + " 件 → 仕訳 " + journal.journalNo);

            return journalId;
        });
    }

    /** 確定時に起票する仕訳 (画面のプレビューにも使う)。 */
    public Journal previewReceiptJournal(Receipt receipt) {
        return buildReceiptJournal(receipt);
    }

    private Journal buildReceiptJournal(Receipt receipt) {
        var accReceivable = master.getConfig(Codes.CfgAccReceivable, "1140");
        var accFee = master.getConfig(Codes.CfgAccBankFee, "6290");
        var accInputTax = master.getConfig(Codes.CfgAccInputTax, "1210");
        var accSuspense = master.getConfig(Codes.CfgAccSuspenseReceipt, "2150");
        var partnerName = receipt.partnerName == null ? "" : receipt.partnerName;

        var journal = new Journal();
        journal.journalDate = receipt.receiptDate;
        journal.journalType = Codes.JnlNormal;
        journal.description = "入金 " + receipt.receiptNo + " " + partnerName;
        journal.status = Codes.JnlDraft;
        journal.sourceType = "RECEIPT";
        journal.sourceId = receipt.receiptId;

        /*--- 借方 : 入金口座 ---*/
        var dr = new JournalLine();
        dr.drCr = Codes.Debit;
        dr.accountCode = receipt.depositAccountCode;
        dr.deptCode = Codes.DeptCommon;
        dr.amount = receipt.amount;
        dr.description = partnerName + " 入金";
        journal.lines.add(dr);

        /*--- 借方 : 振込手数料 (税抜 + 控除対象外) と仮払消費税 ---*/
        if (receipt.feeAmount.signum() > 0) {
            Map<String, TaxClass> taxes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (var t : master.listTaxClasses(false)) taxes.putIfAbsent(t.taxCode, t);
            var mode = TaxCalculator.parseRounding(master.getConfig(Codes.CfgTaxRounding, "FLOOR"));

            // 振込手数料は金融機関からの課税仕入れ。適格請求書があるものとして扱う
            var feeTax = taxes.get("T10");
            var fee = feeTax == null
                    ? new TaxResult(receipt.feeAmount, BigDecimal.ZERO, receipt.feeAmount, BigDecimal.ZERO, BigDecimal.ZERO)
                    : TaxCalculator.calculate(receipt.feeAmount, feeTax, true, BigDecimal.ONE, mode);

            var fl = new JournalLine();
            fl.drCr = Codes.Debit;
            fl.accountCode = accFee;
            fl.deptCode = Codes.DeptCommon;
            fl.amount = fee.expenseCharge();
            fl.taxCode = feeTax == null ? null : feeTax.taxCode;
            fl.taxAmount = fee.deductibleTax();
            fl.description = "振込手数料 (" + partnerName + " 負担分の当社控除)";
            journal.lines.add(fl);

            if (fee.deductibleTax().signum() > 0) {
                var tl = new JournalLine();
                tl.drCr = Codes.Debit;
                tl.accountCode = accInputTax;
                tl.deptCode = Codes.DeptCommon;
                tl.amount = fee.deductibleTax();
                tl.description = "入金 " + receipt.receiptNo + " 手数料消費税";
                journal.lines.add(tl);
            }
        }

        /*--- 貸方 : 売掛金 ---*/
        var applied = receipt.appliedTotal();
        if (applied.signum() > 0) {
            var cl = new JournalLine();
            cl.drCr = Codes.Credit;
            cl.accountCode = accReceivable;
            cl.deptCode = Codes.DeptCommon;
            cl.partnerCode = receipt.partnerCode;
            cl.amount = applied;
            cl.description = partnerName + " 売掛金の消込";
            journal.lines.add(cl);
        }

        /*--- 貸方 : 仮受金 (過入金) ---*/
        var suspense = receipt.suspenseAmount();
        if (suspense.signum() > 0) {
            var sl = new JournalLine();
            sl.drCr = Codes.Credit;
            sl.accountCode = accSuspense;
            sl.deptCode = Codes.DeptCommon;
            sl.partnerCode = receipt.partnerCode;
            sl.amount = suspense;
            sl.description = partnerName + " 過入金 (充当先未定)";
            journal.lines.add(sl);
        }

        return journal;
    }

    private record InvAmt(String no, BigDecimal amount, BigDecimal received) { }

    /** 入金の確定を取り消し、消込と仕訳を戻す。 */
    public void cancelConfirm(User actor, int receiptId, String reason) {
        requireAccounting(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("確定を取り消す理由を入力してください。");

        db.inTransaction(tx -> {
            var head = loadForUpdate(tx, receiptId);

            if (!Codes.RcpConfirmed.equals(head.status))
                throw new BusinessException("ステータスが「" + head.statusName() + "」の入金は取り消せません。");

            for (var d : listDetails(receiptId)) {
                var inv = Database.queryFirst(tx, """

                        SELECT InvoiceNo, Amount, ReceivedAmount FROM dbo.t_invoice WITH (UPDLOCK) WHERE InvoiceId = @Id;""",
                        r -> new InvAmt(r.getString(0), r.getDecimal(1), r.getDecimal(2)),
                        p("@Id", d.invoiceId));
                if (inv == null) continue;

                var received = inv.received().subtract(d.appliedAmount);
                if (received.signum() < 0) received = BigDecimal.ZERO;
                var status = received.signum() <= 0 ? Codes.InvIssued
                        : received.compareTo(inv.amount()) >= 0 ? Codes.InvPaid
                        : Codes.InvPartial;

                Database.execute(tx, """

                        UPDATE dbo.t_invoice
                        SET ReceivedAmount = @Received, Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE InvoiceId = @Id;""",
                        p("@Id", d.invoiceId), p("@Received", received), p("@Status", status), p("@User", actor.userId));
            }

            final Integer[] draftJournal = {null};
            if (head.journalId != null) {
                var journalId = head.journalId;
                var status = Database.queryFirst(tx,
                        "SELECT Status FROM dbo.t_journal WHERE JournalId = @Id;", r -> r.getString(0), p("@Id", journalId));

                if (Codes.JnlPosted.equals(status)) {
                    JournalService.reverseInternal(tx, actor, journalId, LocalDate.now(),
                            "入金 " + head.receiptNo + " の確定取消 : " + reason.strip());
                } else if (Codes.JnlDraft.equals(status)) {
                    // C# 版はここで仕訳を消すが、伝票側の JournalId が外部キーで参照したままのため
                    // 削除が FK 違反になる。参照を外した後 (下の UPDATE の後) に消す。
                    draftJournal[0] = journalId;
                }
            }

            Database.execute(tx, """

                    UPDATE dbo.t_receipt
                    SET Status = @Status, JournalId = NULL, ConfirmedAt = NULL, ConfirmedByUserId = NULL,
                        Remarks = LEFT(ISNULL(Remarks + N' / ', N'') + @Reason, 500),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE ReceiptId = @Id;""",
                    p("@Id", receiptId), p("@Status", Codes.RcpDraft),
                    p("@Reason", "確定取消 : " + reason.strip()), p("@User", actor.userId));

            if (draftJournal[0] != null) {
                Database.execute(tx, "DELETE FROM dbo.t_journal_line WHERE JournalId = @Id;", p("@Id", draftJournal[0]));
                Database.execute(tx, "DELETE FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", draftJournal[0]));
            }

            AuditService.log(tx, actor, "RECEIPT_CONFIRM_CANCELED", "RECEIPT", Integer.toString(receiptId),
                    head.receiptNo + " の確定を取消 : " + reason.strip());
        });
    }

    public void delete(User actor, int receiptId) {
        requireAccounting(actor);

        db.inTransaction(tx -> {
            var head = loadForUpdate(tx, receiptId);

            if (!Codes.RcpDraft.equals(head.status))
                throw new BusinessException("ステータスが「" + head.statusName() + "」の入金は削除できません。先に確定を取り消してください。");

            Database.execute(tx, "DELETE FROM dbo.t_receipt_detail WHERE ReceiptId = @Id;", p("@Id", receiptId));
            Database.execute(tx, "DELETE FROM dbo.t_receipt WHERE ReceiptId = @Id;", p("@Id", receiptId));

            AuditService.log(tx, actor, "RECEIPT_DELETED", "RECEIPT", Integer.toString(receiptId), head.receiptNo);
        });
    }

    /*================================================================
     * 権限・ヘルパー
     *==============================================================*/

    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("入金を登録・確定する権限がありません。経理担当者に依頼してください。");
    }

    private static Receipt loadForUpdate(DbTx tx, int receiptId) {
        var x = Database.queryFirst(tx, """

                SELECT ReceiptId, ReceiptNo, Status, Amount, FeeAmount, JournalId, CreatedByUserId
                FROM dbo.t_receipt WITH (UPDLOCK) WHERE ReceiptId = @Id;""", r -> {
            var h = new Receipt();
            h.receiptId = r.getInt("ReceiptId");
            h.receiptNo = r.getString("ReceiptNo");
            h.status = r.getString("Status");
            h.amount = r.getDecimal("Amount");
            h.feeAmount = r.getDecimal("FeeAmount");
            h.journalId = r.getIntOrNull("JournalId");
            h.createdByUserId = r.getInt("CreatedByUserId");
            return h;
        }, p("@Id", receiptId));
        if (x == null) throw new BusinessException("対象の入金が見つかりません。");
        return x;
    }
}
