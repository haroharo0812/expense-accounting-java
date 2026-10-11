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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/**
 * 請求業務。得意先への請求書を作成し、発行した時点で売上と売掛金を計上する。
 *
 *   未発行 (DRAFT) → 発行 (ISSUED) → 一部入金 (PARTIAL) → 入金済 (PAID)
 *
 * 発行の仕訳 :
 *   借) 売掛金        税込合計
 *       貸) 売上高    税抜額 (売上科目 × 部門で集約)
 *       貸) 仮受消費税等  消費税
 *
 * 金額は税込で保持し、消費税は明細単位で計算する (経費・購買と同じ規則)。
 */
public final class InvoiceService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public InvoiceService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT i.InvoiceId, i.InvoiceNo, i.PartnerCode, p.PartnerName, i.DeptCode, d.DeptName,
                   i.Title, i.InvoiceDate, i.DueDate, i.PeriodFrom, i.PeriodTo,
                   i.Amount, i.TaxAmount, i.NetAmount, i.ReceivedAmount,
                   i.CostAmount, i.CostNetAmount, i.GrossProfit, i.SalesQuotationId, sq.QuoteNo AS SalesQuoteNo,
                   i.Status,
                   i.IssuedAt, i.IssuedByUserId, iu.UserName AS IssuedByName,
                   i.JournalId, j.JournalNo, i.Remarks,
                   i.CreatedAt, i.CreatedByUserId, i.UpdatedAt, i.UpdatedByUserId, i.RowVer
            FROM dbo.t_invoice i
            INNER JOIN dbo.m_partner p ON p.PartnerCode = i.PartnerCode
            INNER JOIN dbo.m_department d ON d.DeptCode = i.DeptCode
            LEFT JOIN dbo.m_user iu ON iu.UserId = i.IssuedByUserId
            LEFT JOIN dbo.t_journal j ON j.JournalId = i.JournalId
            LEFT JOIN dbo.t_sales_quotation sq ON sq.SalesQuotationId = i.SalesQuotationId""";

    private static Invoice map(Row r) throws SQLException {
        var i = new Invoice();
        i.invoiceId = r.getInt("InvoiceId");
        i.invoiceNo = r.getString("InvoiceNo");
        i.partnerCode = r.getString("PartnerCode");
        i.partnerName = r.getStringOrNull("PartnerName");
        i.deptCode = r.getString("DeptCode");
        i.deptName = r.getStringOrNull("DeptName");
        i.title = r.getString("Title");
        i.invoiceDate = r.getDate("InvoiceDate");
        i.dueDate = r.getDate("DueDate");
        i.periodFrom = r.getDateOrNull("PeriodFrom");
        i.periodTo = r.getDateOrNull("PeriodTo");
        i.amount = r.getDecimal("Amount");
        i.taxAmount = r.getDecimal("TaxAmount");
        i.netAmount = r.getDecimal("NetAmount");
        i.receivedAmount = r.getDecimal("ReceivedAmount");
        i.costAmount = r.getDecimal("CostAmount");
        i.costNetAmount = r.getDecimal("CostNetAmount");
        i.grossProfit = r.getDecimal("GrossProfit");
        i.salesQuotationId = r.getIntOrNull("SalesQuotationId");
        i.salesQuoteNo = r.getStringOrNull("SalesQuoteNo");
        i.status = r.getString("Status");
        i.issuedAt = r.getDateTimeOrNull("IssuedAt");
        i.issuedByUserId = r.getIntOrNull("IssuedByUserId");
        i.issuedByName = r.getStringOrNull("IssuedByName");
        i.journalId = r.getIntOrNull("JournalId");
        i.journalNo = r.getStringOrNull("JournalNo");
        i.remarks = r.getStringOrNull("Remarks");
        i.createdAt = r.getDateTime("CreatedAt");
        i.createdByUserId = r.getInt("CreatedByUserId");
        i.updatedAt = r.getDateTime("UpdatedAt");
        i.updatedByUserId = r.getInt("UpdatedByUserId");
        i.rowVer = r.getBytes("RowVer");
        return i;
    }

    private static InvoiceLine mapLine(Row r) throws SQLException {
        var l = new InvoiceLine();
        l.invoiceLineId = r.getInt("InvoiceLineId");
        l.invoiceId = r.getInt("InvoiceId");
        l.lineNo = r.getInt("LineNo");
        l.productCode = r.getStringOrNull("ProductCode");
        l.itemName = r.getString("ItemName");
        l.spec = r.getStringOrNull("Spec");
        l.quantity = r.getDecimal("Quantity");
        l.unitName = r.getStringOrNull("UnitName");
        l.unitPrice = r.getDecimal("UnitPrice");
        l.amount = r.getDecimal("Amount");
        l.costUnitPrice = r.getDecimal("CostUnitPrice");
        l.costAmount = r.getDecimal("CostAmount");
        l.costNetAmount = r.getDecimal("CostNetAmount");
        l.accountCode = r.getString("AccountCode");
        l.accountName = r.getStringOrNull("AccountName");
        l.deptCode = r.getString("DeptCode");
        l.taxCode = r.getString("TaxCode");
        l.taxAmount = r.getDecimal("TaxAmount");
        l.netAmount = r.getDecimal("NetAmount");
        l.remarks = r.getStringOrNull("Remarks");
        return l;
    }

    private static final String LineSelect = """

            SELECT l.InvoiceLineId, l.InvoiceId, l.[LineNo], l.ProductCode, l.ItemName, l.Spec,
                   l.Quantity, l.UnitName, l.UnitPrice, l.Amount,
                   l.CostUnitPrice, l.CostAmount, l.CostNetAmount,
                   l.AccountCode, a.AccountName, l.DeptCode, l.TaxCode,
                   l.TaxAmount, l.NetAmount, l.Remarks
            FROM dbo.t_invoice_line l
            INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode""";

    public Invoice get(int invoiceId) {
        return get(invoiceId, true);
    }

    public Invoice get(int invoiceId, boolean withLines) {
        var i = db.queryFirst(Select + " WHERE i.InvoiceId = @Id;", InvoiceService::map, p("@Id", invoiceId));
        if (i == null) return null;
        if (withLines) i.lines = listLines(invoiceId);
        return i;
    }

    public List<InvoiceLine> listLines(int invoiceId) {
        return new ArrayList<>(db.query(LineSelect + " WHERE l.InvoiceId = @Id ORDER BY l.[LineNo];",
                InvoiceService::mapLine, p("@Id", invoiceId)));
    }

    public List<Invoice> search(BillingFilter f) {
        return db.query(Select + """

                WHERE (@From IS NULL OR i.InvoiceDate >= @From)
                  AND (@To IS NULL OR i.InvoiceDate <= @To)
                  AND (@Status IS NULL OR i.Status = @Status)
                  AND (@Partner IS NULL OR i.PartnerCode = @Partner)
                  AND (@OpenOnly = 0 OR i.Status IN (N'ISSUED', N'PARTIAL'))
                  AND (@OverdueOnly = 0 OR (i.Status IN (N'ISSUED', N'PARTIAL') AND i.DueDate < CAST(SYSDATETIME() AS DATE)))
                  AND (@Keyword IS NULL OR i.Title LIKE @Keyword OR i.InvoiceNo LIKE @Keyword OR p.PartnerName LIKE @Keyword)
                ORDER BY i.InvoiceDate DESC, i.InvoiceNo DESC;""",
                InvoiceService::map,
                p("@From", f.from), p("@To", f.to), p("@Status", f.status),
                p("@Partner", f.partnerCode), p("@OpenOnly", f.openOnly), p("@OverdueOnly", f.overdueOnly),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    /** 指定した得意先の未入金の請求書 (入金の消込対象)。 */
    public List<Invoice> listOpenByPartner(String partnerCode) {
        return db.query(Select + """

                WHERE i.PartnerCode = @P AND i.Status IN (N'ISSUED', N'PARTIAL')
                ORDER BY i.DueDate, i.InvoiceNo;""", InvoiceService::map, p("@P", partnerCode));
    }

    /*================================================================
     * 金額の再計算
     *==============================================================*/

    /** 明細の税込金額 (数量 × 単価) と消費税を計算し、ヘッダの合計に反映する。 */
    public void recalculate(Invoice inv) {
        Map<String, TaxClass> taxes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var t : master.listTaxClasses(false)) taxes.putIfAbsent(t.taxCode, t);
        var mode = TaxCalculator.parseRounding(master.getConfig(Codes.CfgTaxRounding, "FLOOR"));

        var no = 1;
        for (var line : inv.lines) {
            line.lineNo = no++;
            line.amount = Dec.roundHalfUp(line.quantity.multiply(line.unitPrice), 0);

            var tax = taxes.get(line.taxCode);
            if (tax == null)
                throw new BusinessException("税区分 '" + line.taxCode + "' が存在しません。");

            // 売上の消費税は仕入税額控除の対象ではないため、税額と税抜額だけを使う
            var r = TaxCalculator.calculate(line.amount, tax, true, BigDecimal.ONE, mode);
            line.taxAmount = r.taxAmount();
            line.netAmount = r.netAmount();
        }

        inv.amount = Dec.sum(inv.lines, l -> l.amount);
        inv.taxAmount = Dec.sum(inv.lines, l -> l.taxAmount);
        inv.netAmount = Dec.sum(inv.lines, l -> l.netAmount);

        // 物販の請求は原価も持たせて粗利を出す。原価が入っていない明細は 0 のまま
        for (var line : inv.lines) {
            line.costAmount = Dec.roundHalfUp(line.quantity.multiply(line.costUnitPrice), 0);

            if (line.costAmount.signum() == 0) {
                line.costNetAmount = BigDecimal.ZERO;
                continue;
            }

            var purchaseTax = resolvePurchaseTax(taxes, line.taxCode);
            var cr = TaxCalculator.calculate(line.costAmount, purchaseTax, true, BigDecimal.ONE, mode);
            line.costNetAmount = cr.netAmount();
        }

        inv.costAmount = Dec.sum(inv.lines, l -> l.costAmount);
        inv.costNetAmount = Dec.sum(inv.lines, l -> l.costNetAmount);
        inv.grossProfit = inv.netAmount.subtract(inv.costNetAmount);
    }

    /**
     * 原価の税抜額を求めるための税区分。売上の税区分と同じ税率の課税仕入区分を使う。
     * 見つからなければ売上の区分をそのまま使う (税率が同じなら税抜額は変わらない)。
     */
    private static TaxClass resolvePurchaseTax(Map<String, TaxClass> taxes, String salesTaxCode) {
        var sales = taxes.get(salesTaxCode);
        if (sales == null) return new TaxClass();

        return taxes.values().stream()
                .filter(t -> t.taxType == TaxCodes.TypePurchase && t.taxRate.compareTo(sales.taxRate) == 0)
                .sorted(Comparator.comparing(t -> t.taxCode))
                .findFirst().orElse(sales);
    }

    /** 得意先の支払条件から入金期日を求める。 */
    public LocalDate calculateDueDate(String partnerCode, LocalDate invoiceDate) {
        var partner = partnerCode == null || partnerCode.isBlank() ? null : master.getPartner(partnerCode);
        var due = partner != null ? partner.calculateDueDate(invoiceDate) : null;
        return due != null ? due
                : LocalDate.of(invoiceDate.getYear(), invoiceDate.getMonthValue(), 1).plusMonths(2).plusDays(-1);
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    public List<ValidationIssue> validate(Invoice inv) {
        var issues = new ArrayList<ValidationIssue>();

        if (inv.title == null || inv.title.isBlank())
            issues.add(new ValidationIssue(true, "件名", "件名を入力してください。"));

        if (inv.partnerCode == null || inv.partnerCode.isBlank())
            issues.add(new ValidationIssue(true, "得意先", "請求先の得意先を選択してください。"));

        if (inv.lines.isEmpty())
            issues.add(new ValidationIssue(true, "明細", "明細を1件以上入力してください。"));

        if (inv.dueDate.isBefore(inv.invoiceDate))
            issues.add(new ValidationIssue(true, "入金期日", "入金期日は請求日以降の日付にしてください。"));

        if (inv.periodFrom != null && inv.periodTo != null && inv.periodTo.isBefore(inv.periodFrom))
            issues.add(new ValidationIssue(true, "請求対象期間", "終了日は開始日以降の日付にしてください。"));

        Map<String, Account> accounts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var a : master.listAccounts(false, true)) accounts.putIfAbsent(a.accountCode, a);

        for (var l : inv.lines) {
            if (l.itemName == null || l.itemName.isBlank())
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "品名を入力してください。"));
            if (l.quantity.signum() <= 0)
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "数量は 0 より大きい値にしてください。"));

            if (l.accountCode == null || l.accountCode.isBlank()) {
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "売上科目を選択してください。"));
            } else if (accounts.get(l.accountCode) instanceof Account acc) {
                if (acc.isControl)
                    issues.add(new ValidationIssue(true, "明細" + l.lineNo, "統制勘定 " + acc.accountName + " には直接計上できません。"));
                if (acc.accountType != Codes.TypeRevenue)
                    issues.add(new ValidationIssue(false, "明細" + l.lineNo, acc.accountName + " は収益科目ではありません。売上仕訳の貸方に計上されます。"));
            } else {
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "勘定科目 '" + l.accountCode + "' が存在しません。"));
            }
        }

        if (inv.amount.signum() <= 0)
            issues.add(new ValidationIssue(true, "金額", "請求金額が 0 円です。"));

        return issues;
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    private record Cur(String status, byte[] rowVer) { }

    public int save(User actor, Invoice inv) {
        if (inv.invoiceId != 0 && !inv.isEditable())
            throw new BusinessException("ステータスが「" + inv.statusName() + "」の請求書は編集できません。");

        requireEditPermission(actor, inv);
        recalculate(inv);

        var errors = validate(inv).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        return db.inTransaction(tx -> {
            if (inv.invoiceId == 0) {
                inv.invoiceNo = NumberGenerator.nextInvoiceNo(tx, inv.invoiceDate);
                inv.status = Codes.InvDraft;

                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_invoice
                         (InvoiceNo, SalesQuotationId, PartnerCode, DeptCode, Title, InvoiceDate, DueDate, PeriodFrom, PeriodTo,
                          Amount, TaxAmount, NetAmount, ReceivedAmount, CostAmount, CostNetAmount, GrossProfit,
                          Status, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.InvoiceId
                        VALUES (@No, @Quote, @Partner, @Dept, @Title, @Date, @Due, @From, @To,
                                @Amount, @Tax, @Net, 0, @Cost, @CostNet, @Gp, @Status, @Remarks, @User, @User);""",
                        p("@No", inv.invoiceNo), p("@Quote", inv.salesQuotationId),
                        p("@Partner", inv.partnerCode), p("@Dept", inv.deptCode),
                        p("@Title", inv.title), p("@Date", inv.invoiceDate), p("@Due", inv.dueDate),
                        p("@From", inv.periodFrom), p("@To", inv.periodTo),
                        p("@Amount", inv.amount), p("@Tax", inv.taxAmount), p("@Net", inv.netAmount),
                        p("@Cost", inv.costAmount), p("@CostNet", inv.costNetAmount), p("@Gp", inv.grossProfit),
                        p("@Status", inv.status), p("@Remarks", inv.remarks), p("@User", actor.userId));

                inv.invoiceId = Conv.toInt(id);
                AuditService.log(tx, actor, "INVOICE_CREATED", "INVOICE", Integer.toString(inv.invoiceId),
                        inv.invoiceNo + " " + (inv.partnerName == null ? "" : inv.partnerName) + " " + Fmt.n0(inv.amount) + "円");
            } else {
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_invoice WITH (UPDLOCK) WHERE InvoiceId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", inv.invoiceId));
                if (cur == null) throw new BusinessException("対象の請求書が見つかりません。");

                if (!Codes.InvDraft.equals(cur.status()))
                    throw new BusinessException("ステータスが「" + Codes.invoiceStatusName(cur.status()) + "」に変わっています。画面を再表示してください。");

                if (inv.rowVer != null && !Arrays.equals(cur.rowVer(), inv.rowVer))
                    throw new BusinessException("他の利用者がこの請求書を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.t_invoice
                        SET SalesQuotationId = @Quote, PartnerCode = @Partner, DeptCode = @Dept, Title = @Title,
                            InvoiceDate = @Date, DueDate = @Due,
                            PeriodFrom = @From, PeriodTo = @To, Amount = @Amount, TaxAmount = @Tax, NetAmount = @Net,
                            CostAmount = @Cost, CostNetAmount = @CostNet, GrossProfit = @Gp,
                            Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE InvoiceId = @Id;""",
                        p("@Id", inv.invoiceId), p("@Quote", inv.salesQuotationId),
                        p("@Partner", inv.partnerCode), p("@Dept", inv.deptCode),
                        p("@Title", inv.title), p("@Date", inv.invoiceDate), p("@Due", inv.dueDate),
                        p("@From", inv.periodFrom), p("@To", inv.periodTo),
                        p("@Amount", inv.amount), p("@Tax", inv.taxAmount), p("@Net", inv.netAmount),
                        p("@Cost", inv.costAmount), p("@CostNet", inv.costNetAmount), p("@Gp", inv.grossProfit),
                        p("@Remarks", inv.remarks), p("@User", actor.userId));

                Database.execute(tx,
                        "DELETE FROM dbo.t_invoice_line WHERE InvoiceId = @Id;", p("@Id", inv.invoiceId));

                AuditService.log(tx, actor, "INVOICE_UPDATED", "INVOICE", Integer.toString(inv.invoiceId), inv.invoiceNo);
            }

            for (var l : inv.lines) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_invoice_line
                         (InvoiceId, [LineNo], ProductCode, ItemName, Spec, Quantity, UnitName, UnitPrice, Amount,
                          CostUnitPrice, CostAmount, CostNetAmount,
                          AccountCode, DeptCode, TaxCode, TaxAmount, NetAmount, Remarks)
                        VALUES (@Id, @No, @Product, @Item, @Spec, @Qty, @Unit, @Price, @Amount,
                                @CPrice, @CAmount, @CNet, @Acc, @Dept, @Tax, @TaxAmt, @Net, @Remarks);""",
                        p("@Id", inv.invoiceId), p("@No", l.lineNo), p("@Product", l.productCode),
                        p("@Item", l.itemName), p("@Spec", l.spec),
                        p("@Qty", l.quantity), p("@Unit", l.unitName), p("@Price", l.unitPrice), p("@Amount", l.amount),
                        p("@CPrice", l.costUnitPrice), p("@CAmount", l.costAmount), p("@CNet", l.costNetAmount),
                        p("@Acc", l.accountCode),
                        p("@Dept", l.deptCode == null || l.deptCode.isBlank() ? inv.deptCode : l.deptCode),
                        p("@Tax", l.taxCode), p("@TaxAmt", l.taxAmount), p("@Net", l.netAmount), p("@Remarks", l.remarks));
            }

            return inv.invoiceId;
        });
    }

    /*================================================================
     * 発行 (売上・売掛金の計上)
     *==============================================================*/

    /** 請求書を発行し、売上と売掛金の仕訳を起票する。 */
    public int issue(User actor, int invoiceId, boolean postJournal) {
        requireAccounting(actor);

        return db.inTransaction(tx -> {
            var head = loadForUpdate(tx, invoiceId);

            if (!Codes.InvDraft.equals(head.status))
                throw new BusinessException("ステータスが「" + head.statusName() + "」の請求書は発行できません。");
            if (head.journalId != null)
                throw new BusinessException("この請求書は既に発行されています。");

            var inv = get(invoiceId);
            if (inv == null) throw new BusinessException("対象の請求書が見つかりません。");
            if (inv.lines.isEmpty())
                throw new BusinessException("明細がありません。");

            var accReceivable = MasterService.getConfig(tx, Codes.CfgAccReceivable, "1140");
            var accOutputTax = MasterService.getConfig(tx, Codes.CfgAccOutputTax, "2210");

            var journal = buildSalesJournal(inv, accReceivable, accOutputTax);
            var journalId = JournalService.createInternal(tx, actor, journal);

            if (postJournal) JournalService.postInternal(tx, actor, journalId);

            Database.execute(tx, """

                    UPDATE dbo.t_invoice
                    SET Status = @Status, IssuedAt = SYSDATETIME(), IssuedByUserId = @User, JournalId = @Jid,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE InvoiceId = @Id;""",
                    p("@Id", invoiceId), p("@Status", Codes.InvIssued), p("@User", actor.userId), p("@Jid", journalId));

            AuditService.log(tx, actor, "INVOICE_ISSUED", "INVOICE", Integer.toString(invoiceId),
                    inv.invoiceNo + " " + (inv.partnerName == null ? "" : inv.partnerName) + " " + Fmt.n0(inv.amount)
                            + "円 → 仕訳 " + journal.journalNo);

            return journalId;
        });
    }

    /** 発行時に起票する仕訳 (画面のプレビューにも使う)。 */
    public Journal previewSalesJournal(int invoiceId) {
        var inv = get(invoiceId);
        if (inv == null) throw new BusinessException("対象の請求書が見つかりません。");
        return buildSalesJournal(inv,
                master.getConfig(Codes.CfgAccReceivable, "1140"),
                master.getConfig(Codes.CfgAccOutputTax, "2210"));
    }

    private record AccDept(String accountCode, String deptCode) { }

    private static Journal buildSalesJournal(Invoice inv, String accReceivable, String accOutputTax) {
        var partnerName = inv.partnerName == null ? "" : inv.partnerName;
        var journal = new Journal();
        journal.journalDate = inv.invoiceDate;
        journal.journalType = Codes.JnlNormal;
        journal.description = "売上計上 " + inv.invoiceNo + " " + inv.title + " (" + partnerName + ")";
        journal.status = Codes.JnlDraft;
        journal.sourceType = "INVOICE";
        journal.sourceId = inv.invoiceId;

        /*--- 借方 : 売掛金 (税込) ---*/
        var dr = new JournalLine();
        dr.drCr = Codes.Debit;
        dr.accountCode = accReceivable;
        dr.deptCode = Codes.DeptCommon;
        dr.partnerCode = inv.partnerCode;
        dr.amount = inv.amount;
        dr.description = partnerName + " 請求 " + inv.invoiceNo;
        journal.lines.add(dr);

        /*--- 貸方 : 売上 (売上科目 × 部門で集約) ---*/
        var groups = new LinkedHashMap<AccDept, List<InvoiceLine>>();
        for (var l : inv.lines) groups.computeIfAbsent(new AccDept(l.accountCode, l.deptCode), k -> new ArrayList<>()).add(l);
        var keys = new ArrayList<>(groups.keySet());
        keys.sort(Comparator.comparing(AccDept::accountCode, Comparator.nullsFirst(Comparator.<String>naturalOrder()))
                .thenComparing(AccDept::deptCode, Comparator.nullsFirst(Comparator.<String>naturalOrder())));

        for (var key : keys) {
            var g = groups.get(key);
            var amount = Dec.sum(g, l -> l.netAmount);
            if (amount.signum() == 0) continue;

            var jl = new JournalLine();
            jl.drCr = Codes.Credit;
            jl.accountCode = key.accountCode();
            jl.deptCode = key.deptCode();
            jl.partnerCode = inv.partnerCode;
            jl.amount = amount;
            jl.taxCode = g.stream().map(l -> l.taxCode).distinct().count() == 1 ? g.get(0).taxCode : null;
            jl.taxAmount = Dec.sum(g, l -> l.taxAmount);
            jl.description = shorten(String.join(" / ", g.stream().map(l -> l.itemName).distinct().toList()), 200);
            journal.lines.add(jl);
        }

        /*--- 貸方 : 仮受消費税等 ---*/
        if (inv.taxAmount.signum() > 0) {
            var jl = new JournalLine();
            jl.drCr = Codes.Credit;
            jl.accountCode = accOutputTax;
            jl.deptCode = Codes.DeptCommon;
            jl.amount = inv.taxAmount;
            jl.description = "請求 " + inv.invoiceNo + " 消費税";
            journal.lines.add(jl);
        }

        return journal;
    }

    /** 発行を取り消して未発行に戻す。入金がある場合は取り消せない。 */
    public void cancelIssue(User actor, int invoiceId, String reason) {
        requireAccounting(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("発行を取り消す理由を入力してください。");

        db.inTransaction(tx -> {
            var inv = loadForUpdate(tx, invoiceId);

            if (!(Codes.InvIssued.equals(inv.status) || Codes.InvPartial.equals(inv.status)))
                throw new BusinessException("ステータスが「" + inv.statusName() + "」の請求書は発行取消できません。");

            if (inv.receivedAmount.signum() > 0)
                throw new BusinessException("この請求書には入金があります。先に入金を取り消してください。");

            final Integer[] draftJournal = {null};
            if (inv.journalId != null) {
                var journalId = inv.journalId;
                var status = Database.queryFirst(tx,
                        "SELECT Status FROM dbo.t_journal WHERE JournalId = @Id;", r -> r.getString(0), p("@Id", journalId));

                if (Codes.JnlPosted.equals(status)) {
                    JournalService.reverseInternal(tx, actor, journalId, LocalDate.now(),
                            "請求 " + inv.invoiceNo + " の発行取消 : " + reason.strip());
                } else if (Codes.JnlDraft.equals(status)) {
                    // C# 版はここで仕訳を消すが、伝票側の JournalId が外部キーで参照したままのため
                    // 削除が FK 違反になる。参照を外した後 (下の UPDATE の後) に消す。
                    draftJournal[0] = journalId;
                }
            }

            Database.execute(tx, """

                    UPDATE dbo.t_invoice
                    SET Status = @Status, IssuedAt = NULL, IssuedByUserId = NULL, JournalId = NULL,
                        Remarks = LEFT(ISNULL(Remarks + N' / ', N'') + @Reason, 500),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE InvoiceId = @Id;""",
                    p("@Id", invoiceId), p("@Status", Codes.InvDraft),
                    p("@Reason", "発行取消 : " + reason.strip()), p("@User", actor.userId));

            if (draftJournal[0] != null) {
                Database.execute(tx, "DELETE FROM dbo.t_journal_line WHERE JournalId = @Id;", p("@Id", draftJournal[0]));
                Database.execute(tx, "DELETE FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", draftJournal[0]));
            }

            AuditService.log(tx, actor, "INVOICE_ISSUE_CANCELED", "INVOICE", Integer.toString(invoiceId),
                    inv.invoiceNo + " の発行を取消 : " + reason.strip());
        });
    }

    /** 請求そのものを取り消す (未発行のみ)。 */
    public void cancel(User actor, int invoiceId, String reason) {
        if (reason == null || reason.isBlank())
            throw new BusinessException("取消理由を入力してください。");

        db.inTransaction(tx -> {
            var inv = loadForUpdate(tx, invoiceId);
            requireEditPermission(actor, inv);

            if (!Codes.InvDraft.equals(inv.status))
                throw new BusinessException("ステータスが「" + inv.statusName() + "」の請求書は取り消せません。先に発行取消を行ってください。");

            Database.execute(tx, """

                    UPDATE dbo.t_invoice
                    SET Status = @Status, Remarks = LEFT(ISNULL(Remarks + N' / ', N'') + @Reason, 500),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE InvoiceId = @Id;""",
                    p("@Id", invoiceId), p("@Status", Codes.InvCanceled),
                    p("@Reason", "取消 : " + reason.strip()), p("@User", actor.userId));

            AuditService.log(tx, actor, "INVOICE_CANCELED", "INVOICE", Integer.toString(invoiceId),
                    inv.invoiceNo + " を取消 : " + reason.strip());
        });
    }

    public void delete(User actor, int invoiceId) {
        db.inTransaction(tx -> {
            var inv = loadForUpdate(tx, invoiceId);
            requireEditPermission(actor, inv);

            if (!(Codes.InvDraft.equals(inv.status) || Codes.InvCanceled.equals(inv.status)))
                throw new BusinessException("ステータスが「" + inv.statusName() + "」の請求書は削除できません。");

            Database.execute(tx, "DELETE FROM dbo.t_invoice_line WHERE InvoiceId = @Id;", p("@Id", invoiceId));
            Database.execute(tx, "DELETE FROM dbo.t_evidence WHERE SourceType = @T AND SourceId = @Id;",
                    p("@T", EvidenceSource.Invoice), p("@Id", invoiceId));
            Database.execute(tx, "DELETE FROM dbo.t_invoice WHERE InvoiceId = @Id;", p("@Id", invoiceId));

            AuditService.log(tx, actor, "INVOICE_DELETED", "INVOICE", Integer.toString(invoiceId), inv.invoiceNo);
        });
    }

    /*================================================================
     * 権限・ヘルパー
     *==============================================================*/

    /** 発行・発行取消は経理とシステム管理者のみ。 */
    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("請求書を発行する権限がありません。経理担当者に依頼してください。");
    }

    /** 作成した本人・経理・システム管理者が編集できる。 */
    private static void requireEditPermission(User actor, Invoice inv) {
        if (inv.invoiceId == 0) return;
        if (inv.createdByUserId == actor.userId || actor.isAccountingStaff()) return;
        throw new BusinessException("他の利用者が作成した請求書は編集できません。");
    }

    private static Invoice loadForUpdate(DbTx tx, int invoiceId) {
        var inv = Database.queryFirst(tx, """

                SELECT InvoiceId, InvoiceNo, Status, Amount, ReceivedAmount, JournalId, CreatedByUserId
                FROM dbo.t_invoice WITH (UPDLOCK) WHERE InvoiceId = @Id;""", r -> {
            var x = new Invoice();
            x.invoiceId = r.getInt("InvoiceId");
            x.invoiceNo = r.getString("InvoiceNo");
            x.status = r.getString("Status");
            x.amount = r.getDecimal("Amount");
            x.receivedAmount = r.getDecimal("ReceivedAmount");
            x.journalId = r.getIntOrNull("JournalId");
            x.createdByUserId = r.getInt("CreatedByUserId");
            return x;
        }, p("@Id", invoiceId));
        if (inv == null) throw new BusinessException("対象の請求書が見つかりません。");
        return inv;
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
