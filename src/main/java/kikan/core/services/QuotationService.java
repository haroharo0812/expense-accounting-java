package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.*;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/**
 * 見積の管理。
 *
 * 購買・稟議などの申請に対して取引先ごとの見積を登録し、比較したうえで 1 件を採用する。
 * 採用した見積は発注の根拠となり、同じ申請の他の見積は自動的に不採用になる。
 *
 * 金額は本システム共通の扱いに合わせて税込で保持し、消費税は明細単位で計算する。
 * 取引先が適格請求書発行事業者でない場合は、経費精算と同じ経過措置の控除割合を適用する。
 */
public final class QuotationService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public QuotationService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT q.QuotationId, q.QuotationNo, q.RequestId, gr.RequestNo, gr.Title AS RequestTitle,
                   gr.Status AS RequestStatus, q.PartnerCode, p.PartnerName, q.PartnerQuoteNo, q.Title,
                   q.QuotationDate, q.ValidUntil, q.DeliveryDays, q.PaymentTerms,
                   q.Amount, q.TaxAmount, q.NetAmount, q.Status, q.DecidedAt, q.DecidedByUserId,
                   du.UserName AS DecidedByName, q.DecisionReason, q.Remarks,
                   q.CreatedAt, q.CreatedByUserId, q.UpdatedAt, q.UpdatedByUserId, q.RowVer
            FROM dbo.t_quotation q
            INNER JOIN dbo.m_partner p ON p.PartnerCode = q.PartnerCode
            LEFT JOIN dbo.t_general_request gr ON gr.RequestId = q.RequestId
            LEFT JOIN dbo.m_user du ON du.UserId = q.DecidedByUserId""";

    private static Quotation map(Row r) throws SQLException {
        var q = new Quotation();
        q.quotationId = r.getInt("QuotationId");
        q.quotationNo = r.getString("QuotationNo");
        q.requestId = r.getIntOrNull("RequestId");
        q.requestNo = r.getStringOrNull("RequestNo");
        q.requestTitle = r.getStringOrNull("RequestTitle");
        q.requestStatus = r.getStringOrNull("RequestStatus");
        q.partnerCode = r.getString("PartnerCode");
        q.partnerName = r.getStringOrNull("PartnerName");
        q.partnerQuoteNo = r.getStringOrNull("PartnerQuoteNo");
        q.title = r.getString("Title");
        q.quotationDate = r.getDate("QuotationDate");
        q.validUntil = r.getDateOrNull("ValidUntil");
        q.deliveryDays = r.getIntOrNull("DeliveryDays");
        q.paymentTerms = r.getStringOrNull("PaymentTerms");
        q.amount = r.getDecimal("Amount");
        q.taxAmount = r.getDecimal("TaxAmount");
        q.netAmount = r.getDecimal("NetAmount");
        q.status = r.getString("Status");
        q.decidedAt = r.getDateTimeOrNull("DecidedAt");
        q.decidedByUserId = r.getIntOrNull("DecidedByUserId");
        q.decidedByName = r.getStringOrNull("DecidedByName");
        q.decisionReason = r.getStringOrNull("DecisionReason");
        q.remarks = r.getStringOrNull("Remarks");
        q.createdAt = r.getDateTime("CreatedAt");
        q.createdByUserId = r.getInt("CreatedByUserId");
        q.updatedAt = r.getDateTime("UpdatedAt");
        q.updatedByUserId = r.getInt("UpdatedByUserId");
        q.rowVer = r.getBytes("RowVer");
        return q;
    }

    private static QuotationLine mapLine(Row r) throws SQLException {
        var l = new QuotationLine();
        l.quotationLineId = r.getInt("QuotationLineId");
        l.quotationId = r.getInt("QuotationId");
        l.lineNo = r.getInt("LineNo");
        l.itemName = r.getString("ItemName");
        l.spec = r.getStringOrNull("Spec");
        l.quantity = r.getDecimal("Quantity");
        l.unitName = r.getStringOrNull("UnitName");
        l.unitPrice = r.getDecimal("UnitPrice");
        l.amount = r.getDecimal("Amount");
        l.taxCode = r.getString("TaxCode");
        l.taxAmount = r.getDecimal("TaxAmount");
        l.netAmount = r.getDecimal("NetAmount");
        l.remarks = r.getStringOrNull("Remarks");
        return l;
    }

    public Quotation get(int quotationId) {
        return get(quotationId, true);
    }

    public Quotation get(int quotationId, boolean withLines) {
        var q = db.queryFirst(Select + " WHERE q.QuotationId = @Id;", QuotationService::map, p("@Id", quotationId));
        if (q == null) return null;
        if (withLines) q.lines = listLines(quotationId);
        return q;
    }

    public List<QuotationLine> listLines(int quotationId) {
        return new ArrayList<>(db.query("""

                SELECT QuotationLineId, QuotationId, [LineNo], ItemName, Spec, Quantity, UnitName,
                       UnitPrice, Amount, TaxCode, TaxAmount, NetAmount, Remarks
                FROM dbo.t_quotation_line WHERE QuotationId = @Id ORDER BY [LineNo];""",
                QuotationService::mapLine, p("@Id", quotationId)));
    }

    /** 1つの申請に紐づく見積の一覧 (比較表示用)。 */
    public List<Quotation> listByRequest(int requestId) {
        return db.query(Select + """

                WHERE q.RequestId = @Id
                ORDER BY CASE q.Status WHEN N'ADOPTED' THEN 0 ELSE 1 END, q.Amount, q.QuotationNo;""",
                QuotationService::map, p("@Id", requestId));
    }

    public List<Quotation> search(ProcurementFilter f) {
        return db.query(Select + """

                WHERE (@From IS NULL OR q.QuotationDate >= @From)
                  AND (@To IS NULL OR q.QuotationDate <= @To)
                  AND (@Status IS NULL OR q.Status = @Status)
                  AND (@Partner IS NULL OR q.PartnerCode = @Partner)
                  AND (@RequestId IS NULL OR q.RequestId = @RequestId)
                  AND (@CreatedBy IS NULL OR q.CreatedByUserId = @CreatedBy)
                  AND (@Keyword IS NULL OR q.Title LIKE @Keyword OR q.QuotationNo LIKE @Keyword
                       OR q.PartnerQuoteNo LIKE @Keyword OR p.PartnerName LIKE @Keyword)
                ORDER BY q.QuotationDate DESC, q.QuotationNo DESC;""",
                QuotationService::map,
                p("@From", f.from), p("@To", f.to), p("@Status", f.status),
                p("@Partner", f.partnerCode), p("@RequestId", f.requestId),
                p("@CreatedBy", f.createdByUserId),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    /*================================================================
     * 金額の再計算
     *==============================================================*/

    /**
     * 明細の税込金額 (数量 × 単価) と消費税を計算し、ヘッダの合計に反映する。
     * 取引先が適格請求書発行事業者でない場合は経過措置の控除割合を適用する。
     */
    public void recalculate(Quotation q) {
        Map<String, TaxClass> taxes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var t : master.listTaxClasses(false)) taxes.putIfAbsent(t.taxCode, t);
        var mode = TaxCalculator.parseRounding(master.getConfig(Codes.CfgTaxRounding, "FLOOR"));
        var transitions = master.listInvoiceTransitions();
        var rate = TaxCalculator.findTransitionRate(transitions, q.quotationDate);
        var partner = master.getPartner(q.partnerCode);
        var hasInvoiceReg = partner != null && partner.hasInvoiceReg();

        var no = 1;
        for (var line : q.lines) {
            line.lineNo = no++;
            line.amount = Dec.roundHalfUp(line.quantity.multiply(line.unitPrice), 0);

            var tax = taxes.get(line.taxCode);
            if (tax == null)
                throw new BusinessException("税区分 '" + line.taxCode + "' が存在しません。");

            var r = TaxCalculator.calculate(line.amount, tax, hasInvoiceReg, rate, mode);
            line.taxAmount = r.taxAmount();
            line.netAmount = r.netAmount();
        }

        q.amount = Dec.sum(q.lines, l -> l.amount);
        q.taxAmount = Dec.sum(q.lines, l -> l.taxAmount);
        q.netAmount = Dec.sum(q.lines, l -> l.netAmount);
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    public List<ValidationIssue> validate(Quotation q) {
        var issues = new ArrayList<ValidationIssue>();

        if (q.title == null || q.title.isBlank())
            issues.add(new ValidationIssue(true, "件名", "件名を入力してください。"));

        if (q.partnerCode == null || q.partnerCode.isBlank())
            issues.add(new ValidationIssue(true, "取引先", "見積の提出元となる取引先を選択してください。"));

        if (q.lines.isEmpty())
            issues.add(new ValidationIssue(true, "明細", "明細を1件以上入力してください。"));

        if (q.validUntil != null && q.validUntil.isBefore(q.quotationDate))
            issues.add(new ValidationIssue(true, "有効期限", "有効期限は見積日以降の日付にしてください。"));

        for (var l : q.lines) {
            if (l.itemName == null || l.itemName.isBlank())
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "品名を入力してください。"));
            if (l.quantity.signum() <= 0)
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "数量は 0 より大きい値にしてください。"));
            if (l.unitPrice.signum() < 0)
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "単価に負の値は入力できません。"));
        }

        if (q.amount.signum() <= 0)
            issues.add(new ValidationIssue(false, "金額", "見積金額が 0 円です。内容を確認してください。"));

        var partner = q.partnerCode == null || q.partnerCode.isBlank() ? null : master.getPartner(q.partnerCode);
        if (partner != null && !partner.hasInvoiceReg()) {
            issues.add(new ValidationIssue(false, "インボイス",
                    partner.partnerName + " は適格請求書発行事業者として登録されていません。仕入税額控除は経過措置の割合が適用されます。"));
        }

        return issues;
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    private record Cur(String status, byte[] rowVer) { }

    public int save(User actor, Quotation q) {
        if (q.quotationId != 0 && !q.isEditable())
            throw new BusinessException("ステータスが「" + q.statusName() + "」の見積は編集できません。");

        requireEditPermission(actor, q);
        recalculate(q);

        var errors = validate(q).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        return db.inTransaction(tx -> {
            if (q.requestId != null) {
                var exists = Database.scalar(tx,
                        "SELECT 1 FROM dbo.t_general_request WHERE RequestId = @Id;", p("@Id", q.requestId));
                if (exists == null)
                    throw new BusinessException("紐づけ先の申請が見つかりません。");
            }

            if (q.quotationId == 0) {
                q.quotationNo = NumberGenerator.nextQuotationNo(tx, q.quotationDate);
                if (q.status == null || q.status.isBlank()) q.status = Codes.QuoDraft;

                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_quotation
                         (QuotationNo, RequestId, PartnerCode, PartnerQuoteNo, Title, QuotationDate, ValidUntil,
                          DeliveryDays, PaymentTerms, Amount, TaxAmount, NetAmount, Status, Remarks,
                          CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.QuotationId
                        VALUES (@No, @Req, @Partner, @PQNo, @Title, @Date, @Valid, @Days, @Terms,
                                @Amount, @Tax, @Net, @Status, @Remarks, @User, @User);""",
                        p("@No", q.quotationNo), p("@Req", q.requestId), p("@Partner", q.partnerCode),
                        p("@PQNo", q.partnerQuoteNo), p("@Title", q.title), p("@Date", q.quotationDate),
                        p("@Valid", q.validUntil), p("@Days", q.deliveryDays), p("@Terms", q.paymentTerms),
                        p("@Amount", q.amount), p("@Tax", q.taxAmount), p("@Net", q.netAmount),
                        p("@Status", q.status), p("@Remarks", q.remarks), p("@User", actor.userId));

                q.quotationId = Conv.toInt(id);
                AuditService.log(tx, actor, "QUOTATION_CREATED", "QUOTATION", Integer.toString(q.quotationId),
                        q.quotationNo + " " + (q.partnerName == null ? "" : q.partnerName) + " " + Fmt.n0(q.amount) + "円");
            } else {
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_quotation WITH (UPDLOCK) WHERE QuotationId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", q.quotationId));
                if (cur == null) throw new BusinessException("対象の見積が見つかりません。");

                if (!(Codes.QuoDraft.equals(cur.status()) || Codes.QuoReceived.equals(cur.status())))
                    throw new BusinessException("ステータスが「" + Codes.quotationStatusName(cur.status()) + "」に変わっています。画面を再表示してください。");

                if (q.rowVer != null && !Arrays.equals(cur.rowVer(), q.rowVer))
                    throw new BusinessException("他の利用者がこの見積を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.t_quotation
                        SET RequestId = @Req, PartnerCode = @Partner, PartnerQuoteNo = @PQNo, Title = @Title,
                            QuotationDate = @Date, ValidUntil = @Valid, DeliveryDays = @Days, PaymentTerms = @Terms,
                            Amount = @Amount, TaxAmount = @Tax, NetAmount = @Net, Status = @Status, Remarks = @Remarks,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE QuotationId = @Id;""",
                        p("@Id", q.quotationId), p("@Req", q.requestId), p("@Partner", q.partnerCode),
                        p("@PQNo", q.partnerQuoteNo), p("@Title", q.title), p("@Date", q.quotationDate),
                        p("@Valid", q.validUntil), p("@Days", q.deliveryDays), p("@Terms", q.paymentTerms),
                        p("@Amount", q.amount), p("@Tax", q.taxAmount), p("@Net", q.netAmount),
                        p("@Status", q.status), p("@Remarks", q.remarks), p("@User", actor.userId));

                Database.execute(tx,
                        "DELETE FROM dbo.t_quotation_line WHERE QuotationId = @Id;", p("@Id", q.quotationId));

                AuditService.log(tx, actor, "QUOTATION_UPDATED", "QUOTATION", Integer.toString(q.quotationId), q.quotationNo);
            }

            for (var l : q.lines) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_quotation_line
                         (QuotationId, [LineNo], ItemName, Spec, Quantity, UnitName, UnitPrice, Amount,
                          TaxCode, TaxAmount, NetAmount, Remarks)
                        VALUES (@Id, @No, @Item, @Spec, @Qty, @Unit, @Price, @Amount, @Tax, @TaxAmt, @Net, @Remarks);""",
                        p("@Id", q.quotationId), p("@No", l.lineNo), p("@Item", l.itemName), p("@Spec", l.spec),
                        p("@Qty", l.quantity), p("@Unit", l.unitName), p("@Price", l.unitPrice),
                        p("@Amount", l.amount), p("@Tax", l.taxCode), p("@TaxAmt", l.taxAmount),
                        p("@Net", l.netAmount), p("@Remarks", l.remarks));
            }

            return q.quotationId;
        });
    }

    /*================================================================
     * 採用 / 不採用
     *==============================================================*/

    /**
     * 見積を採用する。同じ申請に紐づく他の見積は自動的に不採用にする。
     * 申請に紐づかない見積は、単独で採用できる。
     */
    public void adopt(User actor, int quotationId, String reason) {
        db.inTransaction(tx -> {
            var q = loadForUpdate(tx, quotationId);
            requireDecidePermission(actor, q);

            if (Codes.QuoAdopted.equals(q.status))
                throw new BusinessException("この見積は既に採用済みです。");

            if (q.isExpired() && !confirmed(reason))
                throw new BusinessException("有効期限が切れています。採用する場合は理由を入力してください。");

            Database.execute(tx, """

                    UPDATE dbo.t_quotation
                    SET Status = @Status, DecidedAt = SYSDATETIME(), DecidedByUserId = @User, DecisionReason = @Reason,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE QuotationId = @Id;""",
                    p("@Id", quotationId), p("@Status", Codes.QuoAdopted),
                    p("@User", actor.userId), p("@Reason", nullIfBlank(reason)));

            var others = 0;
            if (q.requestId != null) {
                others = Database.execute(tx, """

                        UPDATE dbo.t_quotation
                        SET Status = @Rejected, DecidedAt = SYSDATETIME(), DecidedByUserId = @User,
                            DecisionReason = ISNULL(DecisionReason, @Auto),
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE RequestId = @Req AND QuotationId <> @Id AND Status <> @Rejected;""",
                        p("@Req", q.requestId), p("@Id", quotationId), p("@Rejected", Codes.QuoRejected),
                        p("@User", actor.userId), p("@Auto", q.quotationNo + " を採用したため"));
            }

            AuditService.log(tx, actor, "QUOTATION_ADOPTED", "QUOTATION", Integer.toString(quotationId),
                    q.quotationNo + " を採用 (他 " + others + " 件を不採用)");
        });
    }

    /** 見積を不採用にする。 */
    public void reject(User actor, int quotationId, String reason) {
        if (reason == null || reason.isBlank())
            throw new BusinessException("不採用の理由を入力してください。");

        db.inTransaction(tx -> {
            var q = loadForUpdate(tx, quotationId);
            requireDecidePermission(actor, q);

            if (Codes.QuoRejected.equals(q.status))
                throw new BusinessException("この見積は既に不採用です。");

            var used = Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_purchase_order WHERE QuotationId = @Id AND Status <> @Canceled;",
                    p("@Id", quotationId), p("@Canceled", Codes.PoCanceled));
            if (Conv.toInt(used) > 0)
                throw new BusinessException("この見積から発注が作成されています。先に発注を取り消してください。");

            Database.execute(tx, """

                    UPDATE dbo.t_quotation
                    SET Status = @Status, DecidedAt = SYSDATETIME(), DecidedByUserId = @User, DecisionReason = @Reason,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE QuotationId = @Id;""",
                    p("@Id", quotationId), p("@Status", Codes.QuoRejected),
                    p("@User", actor.userId), p("@Reason", reason.strip()));

            AuditService.log(tx, actor, "QUOTATION_REJECTED", "QUOTATION", Integer.toString(quotationId),
                    q.quotationNo + " を不採用 : " + reason.strip());
        });
    }

    /** 採用・不採用の判断を取り消し、入手済みに戻す。 */
    public void resetDecision(User actor, int quotationId) {
        db.inTransaction(tx -> {
            var q = loadForUpdate(tx, quotationId);
            requireDecidePermission(actor, q);

            if (Codes.QuoDraft.equals(q.status) || Codes.QuoReceived.equals(q.status))
                throw new BusinessException("この見積はまだ採用・不採用が決まっていません。");

            var used = Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_purchase_order WHERE QuotationId = @Id AND Status <> @Canceled;",
                    p("@Id", quotationId), p("@Canceled", Codes.PoCanceled));
            if (Conv.toInt(used) > 0)
                throw new BusinessException("この見積から発注が作成されています。先に発注を取り消してください。");

            Database.execute(tx, """

                    UPDATE dbo.t_quotation
                    SET Status = @Status, DecidedAt = NULL, DecidedByUserId = NULL, DecisionReason = NULL,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE QuotationId = @Id;""",
                    p("@Id", quotationId), p("@Status", Codes.QuoReceived), p("@User", actor.userId));

            AuditService.log(tx, actor, "QUOTATION_DECISION_RESET", "QUOTATION", Integer.toString(quotationId), q.quotationNo);
        });
    }

    public void delete(User actor, int quotationId) {
        db.inTransaction(tx -> {
            var q = loadForUpdate(tx, quotationId);
            requireEditPermission(actor, q);

            if (!q.isEditable())
                throw new BusinessException("ステータスが「" + q.statusName() + "」の見積は削除できません。先に判断を取り消してください。");

            var used = Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_purchase_order WHERE QuotationId = @Id;", p("@Id", quotationId));
            if (Conv.toInt(used) > 0)
                throw new BusinessException("この見積を参照している発注があるため削除できません。");

            Database.execute(tx, "DELETE FROM dbo.t_quotation_line WHERE QuotationId = @Id;", p("@Id", quotationId));
            Database.execute(tx, "DELETE FROM dbo.t_evidence WHERE SourceType = @T AND SourceId = @Id;",
                    p("@T", EvidenceSource.Quotation), p("@Id", quotationId));
            Database.execute(tx, "DELETE FROM dbo.t_quotation WHERE QuotationId = @Id;", p("@Id", quotationId));

            AuditService.log(tx, actor, "QUOTATION_DELETED", "QUOTATION", Integer.toString(quotationId), q.quotationNo);
        });
    }

    /*================================================================
     * 権限
     *==============================================================*/

    /** 登録した本人、経理、システム管理者が編集できる。 */
    private static void requireEditPermission(User actor, Quotation q) {
        if (q.quotationId == 0) return;
        if (q.createdByUserId == actor.userId || actor.isAccountingStaff()) return;
        throw new BusinessException("他の利用者が登録した見積は編集できません。");
    }

    /** 採用・不採用の判断は、登録者・部門長・経理・役員・管理者が行える。 */
    private static void requireDecidePermission(User actor, Quotation q) {
        if (q.createdByUserId == actor.userId) return;
        switch (actor.roleCode) {
            case Codes.RoleManager, Codes.RoleAccounting, Codes.RoleExecutive, Codes.RoleAdmin -> {
                return;
            }
            default -> { }
        }
        throw new BusinessException("見積の採用・不採用を決める権限がありません。");
    }

    private static Quotation loadForUpdate(DbTx tx, int quotationId) {
        var q = Database.queryFirst(tx, """

                SELECT QuotationId, QuotationNo, RequestId, Status, ValidUntil, CreatedByUserId
                FROM dbo.t_quotation WITH (UPDLOCK) WHERE QuotationId = @Id;""", r -> {
            var x = new Quotation();
            x.quotationId = r.getInt("QuotationId");
            x.quotationNo = r.getString("QuotationNo");
            x.requestId = r.getIntOrNull("RequestId");
            x.status = r.getString("Status");
            x.validUntil = r.getDateOrNull("ValidUntil");
            x.createdByUserId = r.getInt("CreatedByUserId");
            return x;
        }, p("@Id", quotationId));
        if (q == null) throw new BusinessException("対象の見積が見つかりません。");
        return q;
    }

    private static boolean confirmed(String reason) {
        return reason != null && !reason.isBlank();
    }

    private static String nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
