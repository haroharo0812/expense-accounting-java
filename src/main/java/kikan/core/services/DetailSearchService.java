package kikan.core.services;

import kikan.core.Dec;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.DetailBreakdownRow;
import kikan.core.models.DetailFilter;
import kikan.core.models.DetailResult;
import kikan.core.models.DetailRow;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 明細の横断検索。
 *
 * 伝票の「明細行」を、種類をまたいで 1 つの形に揃えて探す。
 *   仕訳明細 / 経費明細 / 請求明細 / 発注明細 / 入金充当 / 支払充当 / 証書
 *
 * 集計画面からのドリルダウン先にもなる。
 * 「試算表の交際費 120,000 円」を押したら、その 120,000 円を作っている
 * 仕訳明細がそのまま出る、という使い方をする。
 *
 * ---------------------------------------------------------------
 * 作りの方針
 *
 *   ・種類ごとに SELECT を 1 本ずつ書き、UNION ALL でつなぐ
 *   ・列は全部そろえる (足りないものは NULL)
 *   ・絞り込みは、つないだあとに 1 回だけ掛ける
 *
 * 種類ごとに WHERE を書き分けると、条件を 1 つ足すたびに
 * 7 か所直すことになり、必ず食い違う。
 * ---------------------------------------------------------------
 */
public final class DetailSearchService {
    private final Database db;

    public DetailSearchService(Database db) {
        this.db = db;
    }

    /** DetailFilter の上限の既定値。ドリルダウンで「指定なし」と見分けるのに使う。 */
    private static final int DefaultLimit = new DetailFilter().limit;

    /** 件数と合計 (C# のタプル (int Count, decimal TotalAmount))。 */
    public record CountResult(int count, BigDecimal totalAmount) { }

    /*================================================================
     * 種類ごとの SELECT
     *
     * 返す列は必ずこの 16 列。順番も同じにする (UNION ALL のため)。
     *   SourceType SourceId LineId LineNo SlipNo SlipDate
     *   AccountCode DeptCode PartnerCode ProjectId
     *   Amount TaxAmount Quantity UnitPrice Status Description
     *==============================================================*/

    private static final Map<String, String> Parts = new LinkedHashMap<>();

    static {
        Parts.put(Codes.SrcJournal, """

                SELECT N'JOURNAL' AS SourceType, j.JournalId AS SourceId, l.JournalLineId AS LineId,
                       l.[LineNo], j.JournalNo AS SlipNo, j.JournalDate AS SlipDate,
                       l.AccountCode, l.DeptCode, l.PartnerCode, l.ProjectId,
                       CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE -l.Amount END AS Amount,
                       l.TaxAmount, NULL AS Quantity, NULL AS UnitPrice,
                       j.Status,
                       ISNULL(l.Description, j.Description) AS Description
                FROM dbo.t_journal_line l
                JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                WHERE (@JnlFilter = 0
                       OR (j.JournalType <> @Carry AND (@IncludeTransfer = 1 OR j.JournalType <> @Transfer)))
                  AND (@Fy IS NULL OR (j.FiscalYear = @Fy AND j.PeriodNo BETWEEN @FromP AND @ToP))""");

        Parts.put(Codes.SrcExpense, """

                SELECT N'EXPENSE', r.RequestId, l.LineId,
                       NULL, r.RequestNo, l.ExpenseDate,
                       l.AccountCode, l.DeptCode, l.PartnerCode, l.ProjectId,
                       l.Amount, l.TaxAmount, NULL, NULL,
                       r.Status,
                       ISNULL(l.Description, r.Title)
                FROM dbo.t_expense_line l
                JOIN dbo.t_expense_request r ON r.RequestId = l.RequestId""");

        Parts.put(Codes.SrcInvoice, """

                SELECT N'INVOICE', i.InvoiceId, l.InvoiceLineId,
                       NULL, i.InvoiceNo, i.InvoiceDate,
                       l.AccountCode, ISNULL(l.DeptCode, i.DeptCode), i.PartnerCode, i.ProjectId,
                       l.Amount, l.TaxAmount, l.Quantity, l.UnitPrice,
                       i.Status,
                       ISNULL(NULLIF(l.ItemName, N''), i.Title)
                FROM dbo.t_invoice_line l
                JOIN dbo.t_invoice i ON i.InvoiceId = l.InvoiceId""");

        Parts.put(Codes.SrcOrder, """

                SELECT N'ORDER', o.PurchaseOrderId, l.OrderLineId,
                       NULL, o.OrderNo, o.OrderDate,
                       l.AccountCode, ISNULL(l.DeptCode, o.DeptCode), o.PartnerCode, o.ProjectId,
                       l.Amount, l.TaxAmount, l.Quantity, l.UnitPrice,
                       o.Status,
                       ISNULL(NULLIF(l.ItemName, N''), o.Title)
                FROM dbo.t_purchase_order_line l
                JOIN dbo.t_purchase_order o ON o.PurchaseOrderId = l.PurchaseOrderId""");

        Parts.put(Codes.SrcReceipt, """

                SELECT N'RECEIPT', rc.ReceiptId, d.ReceiptDetailId,
                       NULL, rc.ReceiptNo, rc.ReceiptDate,
                       rc.DepositAccountCode, NULL, rc.PartnerCode, NULL,
                       d.AppliedAmount, 0, NULL, NULL,
                       rc.Status,
                       i.InvoiceNo
                FROM dbo.t_receipt_detail d
                JOIN dbo.t_receipt rc ON rc.ReceiptId = d.ReceiptId
                LEFT JOIN dbo.t_invoice i ON i.InvoiceId = d.InvoiceId""");

        Parts.put(Codes.SrcPayment, """

                SELECT N'PAYMENT', pm.PaymentId, d.PaymentDetailId,
                       NULL, pm.PaymentNo, pm.PaymentDate,
                       pm.PayFromAccount, NULL, pa.PayeePartnerCode, NULL,
                       d.Amount, 0, NULL, NULL,
                       pm.Status,
                       pa.PayableNo
                FROM dbo.t_payment_detail d
                JOIN dbo.t_payment pm ON pm.PaymentId = d.PaymentId
                LEFT JOIN dbo.t_payable pa ON pa.PayableId = d.PayableId""");

        Parts.put(Codes.SrcNote, """

                SELECT N'NOTE', n.NoteId, n.NoteId,
                       NULL, n.NoteNo, n.IssueDate,
                       n.CustodyAccountCode, NULL, n.PartnerCode, NULL,
                       CASE WHEN n.NoteKind = N'RECEIVABLE' THEN n.Amount ELSE -n.Amount END,
                       0, NULL, NULL,
                       n.Status,
                       ISNULL(n.Remarks, n.DraftNo)
                FROM dbo.t_note n""");
    }

    /*================================================================
     * 絞り込み
     *
     * つないだ結果に対して 1 回だけ掛ける。
     * 使わない条件は NULL を渡せば素通しになる。
     *==============================================================*/

    private static final String Filter = """

            WHERE (@From IS NULL OR x.SlipDate >= @From OR (@Fy IS NOT NULL AND x.SourceType = N'JOURNAL'))
              AND (@To   IS NULL OR x.SlipDate <= @To   OR (@Fy IS NOT NULL AND x.SourceType = N'JOURNAL'))
              AND (@Account IS NULL OR x.AccountCode = @Account)
              AND (@AccountFrom IS NULL OR x.AccountCode >= @AccountFrom)
              AND (@AccountTo   IS NULL OR x.AccountCode <= @AccountTo)
              AND (@Dept IS NULL OR x.DeptCode = @Dept)
              AND (@Partner IS NULL OR x.PartnerCode = @Partner)
              AND (@Project IS NULL OR x.ProjectId = @Project)
              AND (@MinAmount IS NULL OR ABS(x.Amount) >= @MinAmount)
              AND (@MaxAmount IS NULL OR ABS(x.Amount) <= @MaxAmount)
              AND (@Status IS NULL OR x.Status = @Status)
              AND (@Kw IS NULL OR x.Description LIKE @Kw OR x.SlipNo LIKE @Kw)""";

    /**
     * 仕訳の種類の絞り込み。集計 (試算表など) からのドリルダウンで、集計と同じ仕訳だけを出すために使う。
     * null なら絞らない (明細検索の画面はすべての仕訳を探す)。
     *
     * @param includeTransfer 損益振替 (TRANSFER) を含めるか。次期繰越 (CARRY) は集計と同じく常に除く。
     */
    private record JournalTypes(boolean includeTransfer) { }

    private static Database.Param[] buildParams(DetailFilter f) {
        return buildParams(f, null);
    }

    private static Database.Param[] buildParams(DetailFilter f, JournalTypes types) {
        return new Database.Param[] {
            p("@JnlFilter", types == null ? 0 : 1),
            p("@Carry", Codes.JnlCarry),
            p("@Transfer", Codes.JnlTransfer),
            p("@IncludeTransfer", types != null && types.includeTransfer() ? 1 : 0),
            /* 会計期間で探すときは、仕訳を日付でなく期間番号 (FiscalYear / PeriodNo) で絞る。試算表と同じ決め方。
               不具合を修正: 第 13 期間 (決算整理) の仕訳は日付が期中のこともあり (期末日と同じ日付のことも)、
               日付の範囲で探すと「第 1〜12 期間」に第 13 期間の決算振替まで入り、「第 13 期間」だけでは拾えず、
               試算表 (期間番号で集計) と合わなかった。仕訳以外の伝票は、これまでどおり日付の範囲で探す。 */
            p("@Fy", f.fiscalYear),
            p("@FromP", f.fiscalYear == null ? null : periodFrom(f)),
            p("@ToP", f.fiscalYear == null ? null : periodTo(f)),
            p("@From", f.from),
            p("@To", f.to),
            p("@Account", f.accountCode),
            p("@AccountFrom", f.accountFrom),
            p("@AccountTo", f.accountTo),
            p("@Dept", f.deptCode),
            p("@Partner", f.partnerCode),
            p("@Project", f.projectId),
            p("@MinAmount", f.minAmount),
            p("@MaxAmount", f.maxAmount),
            p("@Status", f.status),
            p("@Kw", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword + "%"),
        };
    }

    /** 会計期間の始まり (指定が無ければ第 1 期間)。resolvePeriod と同じ決め方。 */
    private static int periodFrom(DetailFilter f) {
        return f.fromPeriod != null ? f.fromPeriod : 1;
    }

    /** 会計期間の終わり (指定が無ければ始まりと同じ、それも無ければ第 12 期間)。resolvePeriod と同じ決め方。 */
    private static int periodTo(DetailFilter f) {
        return f.toPeriod != null ? f.toPeriod : f.fromPeriod != null ? f.fromPeriod : 12;
    }

    /** 探す種類を決める。指定がなければ全部。 */
    private static List<String> pickSources(List<String> sources) {
        var list = (sources == null ? List.<String>of() : sources).stream()
                .filter(Parts::containsKey)
                .distinct()
                .collect(Collectors.toCollection(ArrayList::new));

        if (list.isEmpty()) list = new ArrayList<>(Parts.keySet());
        return list;
    }

    private static String union(List<String> sources) {
        var parts = new ArrayList<String>();
        /* 列の名前は先頭の SELECT (仕訳) にしか付けていない。仕訳を探さないときは
           名前の無い列ができて「'x' の列 1 に列名が指定されませんでした」になるため、
           0 行の仕訳を先頭に置いて名前だけを借りる。(C# 版にもある不具合を Java 版で直したもの) */
        if (!sources.isEmpty() && !Codes.SrcJournal.equals(sources.getFirst()))
            parts.add(Parts.get(Codes.SrcJournal) + "\n  AND 1 = 0");   // 仕訳の SELECT は WHERE を持つので AND で足す
        for (var s : sources) parts.add(Parts.get(s));
        return String.join("\nUNION ALL\n", parts);
    }

    private static DetailRow mapRow(Row r) throws SQLException {
        var x = new DetailRow();
        x.sourceType = r.getString("SourceType");
        x.sourceId = r.getInt("SourceId");
        x.lineId = r.getIntOrNull("LineId");
        x.lineNo = r.getIntOrNull("LineNo");
        x.slipNo = r.getString("SlipNo");
        x.slipDate = r.getDate("SlipDate");
        x.accountCode = r.getStringOrNull("AccountCode");
        x.accountName = r.getStringOrNull("AccountName");
        x.deptCode = r.getStringOrNull("DeptCode");
        x.deptName = r.getStringOrNull("DeptName");
        x.partnerCode = r.getStringOrNull("PartnerCode");
        x.partnerName = r.getStringOrNull("PartnerName");
        x.projectId = r.getIntOrNull("ProjectId");
        x.projectName = r.getStringOrNull("ProjectName");
        x.amount = r.getDecimal("Amount");
        x.taxAmount = r.getDecimal("TaxAmount");
        x.quantity = r.getDecimalOrNull("Quantity");
        x.unitPrice = r.getDecimalOrNull("UnitPrice");
        x.status = r.getStringOrNull("Status");
        x.description = r.getStringOrNull("Description");
        return x;
    }

    /*================================================================
     * 検索
     *==============================================================*/

    /**
     * 明細を探す。
     * 件数が多くなりうるので上限を必ず掛け、「もっとある」ことは HasMore で返す。
     */
    public DetailResult search(DetailFilter f) {
        return search(f, null);
    }

    private DetailResult search(DetailFilter f, JournalTypes types) {
        /* 集計から降りてきたときは、会計期間を日付の範囲に直す */
        resolvePeriod(f);

        var sources = pickSources(f.sources);
        var limit = Math.clamp(f.limit <= 0 ? 500 : f.limit, 1, 5000);

        var rows = db.query("\n"
                + "SELECT TOP (" + (limit + 1) + ")\n"
                + "       x.SourceType, x.SourceId, x.LineId, x.[LineNo], x.SlipNo, x.SlipDate,\n"
                + "       x.AccountCode, x.DeptCode, x.PartnerCode, x.ProjectId,\n"
                + "       x.Amount, x.TaxAmount, x.Quantity, x.UnitPrice, x.Status,\n"
                + "       a.AccountName, d.DeptName, p.PartnerName, pj.ProjectName,\n"
                + "       x.Description\n"
                + "FROM (\n"
                + union(sources) + "\n"
                + ") AS x\n"
                + "LEFT JOIN dbo.m_account a ON a.AccountCode = x.AccountCode\n"
                + "LEFT JOIN dbo.m_department d ON d.DeptCode = x.DeptCode\n"
                + "LEFT JOIN dbo.m_partner p ON p.PartnerCode = x.PartnerCode\n"
                + "LEFT JOIN dbo.m_project pj ON pj.ProjectId = x.ProjectId\n"
                + Filter + "\n"
                + "ORDER BY x.SlipDate DESC, x.SourceType, x.SourceId DESC, x.[LineNo];",
                DetailSearchService::mapRow, buildParams(f, types));

        var hasMore = rows.size() > limit;
        if (hasMore) rows = new ArrayList<>(rows.subList(0, limit));

        var result = new DetailResult();
        result.rows = rows;
        result.hasMore = hasMore;
        result.limit = limit;
        result.totalAmount = Dec.sum(rows, r -> r.amount);
        result.rangeFrom = f.from;
        result.rangeTo = f.to;
        return result;
    }

    /**
     * 件数と合計だけを先に出す。
     * 「この条件だと 8 万件あります」と伝えて、絞ってもらうために使う。
     */
    public CountResult count(DetailFilter f) {
        resolvePeriod(f);
        var sources = pickSources(f.sources);

        return db.queryFirst("\n"
                + "SELECT COUNT(*) AS Cnt, ISNULL(SUM(x.Amount), 0) AS Total\n"
                + "FROM (\n"
                + union(sources) + "\n"
                + ") AS x\n"
                + Filter + ";",
                reader -> new CountResult(reader.getInt("Cnt"), reader.getDecimal("Total")),
                buildParams(f));
    }

    /** 種類ごとの件数と金額。絞り込みの目安に出す。 */
    public List<DetailBreakdownRow> breakdown(DetailFilter f) {
        resolvePeriod(f);
        var sources = pickSources(f.sources);

        return db.query("\n"
                + "SELECT x.SourceType, COUNT(*) AS Cnt, ISNULL(SUM(x.Amount), 0) AS Total\n"
                + "FROM (\n"
                + union(sources) + "\n"
                + ") AS x\n"
                + Filter + "\n"
                + "GROUP BY x.SourceType\n"
                + "ORDER BY COUNT(*) DESC;", r -> {
            var x = new DetailBreakdownRow();
            x.sourceType = r.getString("SourceType");
            x.count = r.getInt("Cnt");
            x.totalAmount = r.getDecimal("Total");
            return x;
        }, buildParams(f));
    }

    /**
     * 集計の 1 マスから、その数字を作っている明細へ降りる。
     *
     *   試算表・財務諸表   : 科目 (+ 部門) で絞る
     *   予実対比・管理会計 : 同上
     *
     * どれも仕訳明細を見るため、既定の対象は仕訳だけにしてある。
     * 経費や請求まで含めると、同じ金額が二重に見えてしまうため。
     */
    public DetailResult drillDown(DetailFilter f) {
        return drillDown(f, true);
    }

    /**
     * 集計の 1 マスから明細へ降りる (仕訳の種類を集計と揃える)。
     *
     * C# 版の不具合を修正: 試算表は次期繰越 (CARRY) を常に除き、「決算振替を含む」を外すと
     * 損益振替 (TRANSFER) も除くのに、ドリルダウンはどちらも除かなかったため、第 13 期間を含む
     * 損益科目などで「集計との差」が出ていた。仕訳明細は集計と同じ条件で絞る。
     *
     * @param includeTransfer 損益振替 (TRANSFER) を含めるか (試算表の「決算振替を含む」と同じ)。
     */
    public DetailResult drillDown(DetailFilter f, boolean includeTransfer) {
        if (f.sources.isEmpty()) f.sources.add(Codes.SrcJournal);
        /* C# 版の不具合を修正: DetailFilter の上限は最初から 500 なので「0 以下なら 1000」は
           一度も効かなかった。上限に手を付けていない (既定の 500 のまま / 0 以下) なら 1000 にする。 */
        if (f.limit <= 0 || f.limit == DefaultLimit) f.limit = 1000;
        return search(f, new JournalTypes(includeTransfer));
    }


    /** 期間の範囲 (C# のタプル (Start, End))。 */
    private record Range(LocalDate start, LocalDate end) { }

    /**
     * 会計期間 (第 n 期) が指定されていれば、実際の日付の範囲に直す。
     * 画面側が会計カレンダーを知らなくて済むようにするため、ここで変換する。
     */
    private void resolvePeriod(DetailFilter f) {
        if (f.fiscalYear == null) return;
        int fy = f.fiscalYear;

        var from = f.fromPeriod != null ? f.fromPeriod : 1;
        var to = f.toPeriod != null ? f.toPeriod : f.fromPeriod != null ? f.fromPeriod : 12;

        var range = db.queryFirst("""

                SELECT MIN(StartDate) AS StartDate, MAX(EndDate) AS EndDate
                FROM dbo.m_fiscal_period
                WHERE FiscalYear = @Fy AND PeriodNo BETWEEN @From AND @To;""",
                r -> new Range(r.getDateOrNull("StartDate"), r.getDateOrNull("EndDate")),
                p("@Fy", fy), p("@From", from), p("@To", to));

        if (range == null || range.start() == null)
            throw new BusinessException(fy + " 年度の第 " + from + "〜" + to + " 期間が登録されていません。");

        f.from = range.start();
        f.to = range.end();
    }
}
