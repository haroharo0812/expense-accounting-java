package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Invoice;
import kikan.core.models.InvoiceLine;
import kikan.core.models.PurchaseOrder;
import kikan.core.models.PurchaseOrderLine;
import kikan.core.models.SalesFilter;
import kikan.core.models.SalesProfitRow;
import kikan.core.models.SalesQuotation;
import kikan.core.models.SalesQuotationLine;
import kikan.core.models.TaxClass;
import kikan.core.models.TaxCodes;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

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
 * 販売見積の管理 (物販)。
 *
 * 得意先に出す見積を作り、明細ごとに「いくらで売るか」と「どこからいくらで仕入れるか」を
 * 並べて持たせる。これにより見積の段階で粗利が分かる。
 *
 * <pre>
 *   販売見積 → 受注 ─┬─→ 発注 (仕入先ごとに分割して作成) → 検収で原価が確定
 *                    └─→ 請求 (売上)                      → 入金で売上が確定
 * </pre>
 *
 * 金額は本システム共通の扱いに合わせて税込で保持し、粗利は税抜どうしで比較する。
 */
public final class SalesQuotationService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final ProductService product;

    public SalesQuotationService(Database db, AuditService audit, MasterService master, ProductService product) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.product = product;
    }

    /** 見積から作られた発注・請求の 1 件 (C# のタプル (Id, No, Status, Amount))。 */
    public record LinkedDoc(int id, String no, String status, BigDecimal amount) { }

    /** ListLinked の戻り値 (C# のタプル (Orders, Invoices))。 */
    public record Linked(List<LinkedDoc> orders, List<LinkedDoc> invoices) { }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT q.SalesQuotationId, q.QuoteNo, q.PartnerCode, p.PartnerName, q.DeptCode, d.DeptName,
                   q.Title, q.QuoteDate, q.ExpiryDate, q.DeliveryDate, q.DeliveryPlace, q.PaymentTerms,
                   q.Amount, q.TaxAmount, q.NetAmount, q.CostAmount, q.CostNetAmount, q.GrossProfit,
                   q.Status, q.DecidedAt, q.DecidedByUserId, du.UserName AS DecidedByName,
                   q.ResultReason, q.Remarks,
                   q.CreatedAt, q.CreatedByUserId, cu.UserName AS CreatedByName,
                   q.UpdatedAt, q.UpdatedByUserId, q.RowVer
            FROM dbo.t_sales_quotation q
            INNER JOIN dbo.m_partner p ON p.PartnerCode = q.PartnerCode
            INNER JOIN dbo.m_department d ON d.DeptCode = q.DeptCode
            LEFT JOIN dbo.m_user du ON du.UserId = q.DecidedByUserId
            LEFT JOIN dbo.m_user cu ON cu.UserId = q.CreatedByUserId""";

    private static SalesQuotation map(Row r) throws SQLException {
        var x = new SalesQuotation();
        x.salesQuotationId = r.getInt("SalesQuotationId");
        x.quoteNo = r.getString("QuoteNo");
        x.partnerCode = r.getString("PartnerCode");
        x.partnerName = r.getStringOrNull("PartnerName");
        x.deptCode = r.getString("DeptCode");
        x.deptName = r.getStringOrNull("DeptName");
        x.title = r.getString("Title");
        x.quoteDate = r.getDate("QuoteDate");
        x.expiryDate = r.getDateOrNull("ExpiryDate");
        x.deliveryDate = r.getDateOrNull("DeliveryDate");
        x.deliveryPlace = r.getStringOrNull("DeliveryPlace");
        x.paymentTerms = r.getStringOrNull("PaymentTerms");
        x.amount = r.getDecimal("Amount");
        x.taxAmount = r.getDecimal("TaxAmount");
        x.netAmount = r.getDecimal("NetAmount");
        x.costAmount = r.getDecimal("CostAmount");
        x.costNetAmount = r.getDecimal("CostNetAmount");
        x.grossProfit = r.getDecimal("GrossProfit");
        x.status = r.getString("Status");
        x.decidedAt = r.getDateTimeOrNull("DecidedAt");
        x.decidedByUserId = r.getIntOrNull("DecidedByUserId");
        x.decidedByName = r.getStringOrNull("DecidedByName");
        x.resultReason = r.getStringOrNull("ResultReason");
        x.remarks = r.getStringOrNull("Remarks");
        x.createdAt = r.getDateTime("CreatedAt");
        x.createdByUserId = r.getInt("CreatedByUserId");
        x.createdByName = r.getStringOrNull("CreatedByName");
        x.updatedAt = r.getDateTime("UpdatedAt");
        x.updatedByUserId = r.getInt("UpdatedByUserId");
        x.rowVer = r.getBytes("RowVer");
        return x;
    }

    private static final String LineSelect = """

            SELECT l.SalesQuotationLineId, l.SalesQuotationId, l.[LineNo], l.ProductCode, l.ItemName, l.Spec,
                   l.Quantity, l.UnitName, l.UnitPrice, l.Amount, l.TaxCode, l.TaxAmount, l.NetAmount,
                   l.SupplierPartnerCode, sp.PartnerName AS SupplierName,
                   l.CostUnitPrice, l.CostAmount, l.CostTaxAmount, l.CostNetAmount,
                   l.AccountCode, l.DeptCode, l.Remarks
            FROM dbo.t_sales_quotation_line l
            LEFT JOIN dbo.m_partner sp ON sp.PartnerCode = l.SupplierPartnerCode""";

    private static SalesQuotationLine mapLine(Row r) throws SQLException {
        var x = new SalesQuotationLine();
        x.salesQuotationLineId = r.getInt("SalesQuotationLineId");
        x.salesQuotationId = r.getInt("SalesQuotationId");
        x.lineNo = r.getInt("LineNo");
        x.productCode = r.getStringOrNull("ProductCode");
        x.itemName = r.getString("ItemName");
        x.spec = r.getStringOrNull("Spec");
        x.quantity = r.getDecimal("Quantity");
        x.unitName = r.getStringOrNull("UnitName");
        x.unitPrice = r.getDecimal("UnitPrice");
        x.amount = r.getDecimal("Amount");
        x.taxCode = r.getString("TaxCode");
        x.taxAmount = r.getDecimal("TaxAmount");
        x.netAmount = r.getDecimal("NetAmount");
        x.supplierPartnerCode = r.getStringOrNull("SupplierPartnerCode");
        x.supplierName = r.getStringOrNull("SupplierName");
        x.costUnitPrice = r.getDecimal("CostUnitPrice");
        x.costAmount = r.getDecimal("CostAmount");
        x.costTaxAmount = r.getDecimal("CostTaxAmount");
        x.costNetAmount = r.getDecimal("CostNetAmount");
        x.accountCode = r.getString("AccountCode");
        x.deptCode = r.getString("DeptCode");
        x.remarks = r.getStringOrNull("Remarks");
        return x;
    }

    public SalesQuotation get(int id, boolean withLines) {
        var q = db.queryFirst(Select + " WHERE q.SalesQuotationId = @Id;", SalesQuotationService::map, p("@Id", id));
        if (q == null) return null;
        if (withLines) q.lines = listLines(id);
        return q;
    }

    public SalesQuotation get(int id) {
        return get(id, true);
    }

    public List<SalesQuotationLine> listLines(int id) {
        return db.query(LineSelect + " WHERE l.SalesQuotationId = @Id ORDER BY l.[LineNo];", SalesQuotationService::mapLine, p("@Id", id));
    }

    private static String likeKeyword(String keyword) {
        return keyword == null || keyword.isBlank() ? null : "%" + keyword.strip() + "%";
    }

    public List<SalesQuotation> search(SalesFilter f) {
        return db.query(Select + """

                WHERE (@From IS NULL OR q.QuoteDate >= @From)
                  AND (@To IS NULL OR q.QuoteDate <= @To)
                  AND (@Status IS NULL OR q.Status = @Status)
                  AND (@Partner IS NULL OR q.PartnerCode = @Partner)
                  AND (@Dept IS NULL OR q.DeptCode = @Dept)
                  AND (@CreatedBy IS NULL OR q.CreatedByUserId = @CreatedBy)
                  AND (@Keyword IS NULL OR q.Title LIKE @Keyword OR q.QuoteNo LIKE @Keyword OR p.PartnerName LIKE @Keyword)
                ORDER BY q.QuoteDate DESC, q.QuoteNo DESC;""",
                SalesQuotationService::map,
                p("@From", f.from), p("@To", f.to), p("@Status", f.status),
                p("@Partner", f.partnerCode), p("@Dept", f.deptCode), p("@CreatedBy", f.createdByUserId),
                p("@Keyword", likeKeyword(f.keyword)));
    }

    /** 予定粗利と実績粗利の対比 (粗利管理画面)。 */
    public List<SalesProfitRow> listProfit(SalesFilter f) {
        return db.query("""

                SELECT SalesQuotationId, QuoteNo, PartnerCode, PartnerName, DeptCode, Title, QuoteDate, Status,
                       PlanSalesNet, PlanCostNet, PlanGrossProfit,
                       ActualSalesNet, ActualCostNet, ActualGrossProfit, InvoiceCount, OrderCount
                FROM dbo.v_sales_profit
                WHERE (@From IS NULL OR QuoteDate >= @From)
                  AND (@To IS NULL OR QuoteDate <= @To)
                  AND (@Status IS NULL OR Status = @Status)
                  AND (@Partner IS NULL OR PartnerCode = @Partner)
                  AND (@Dept IS NULL OR DeptCode = @Dept)
                  AND (@Keyword IS NULL OR Title LIKE @Keyword OR QuoteNo LIKE @Keyword OR PartnerName LIKE @Keyword)
                ORDER BY QuoteDate DESC, QuoteNo DESC;""",
                r -> {
                    var x = new SalesProfitRow();
                    x.salesQuotationId = r.getInt("SalesQuotationId");
                    x.quoteNo = r.getString("QuoteNo");
                    x.partnerCode = r.getString("PartnerCode");
                    x.partnerName = r.getString("PartnerName");
                    x.deptCode = r.getString("DeptCode");
                    x.title = r.getString("Title");
                    x.quoteDate = r.getDate("QuoteDate");
                    x.status = r.getString("Status");
                    x.planSalesNet = r.getDecimal("PlanSalesNet");
                    x.planCostNet = r.getDecimal("PlanCostNet");
                    x.planGrossProfit = r.getDecimal("PlanGrossProfit");
                    x.actualSalesNet = r.getDecimal("ActualSalesNet");
                    x.actualCostNet = r.getDecimal("ActualCostNet");
                    x.actualGrossProfit = r.getDecimal("ActualGrossProfit");
                    x.invoiceCount = r.getInt("InvoiceCount");
                    x.orderCount = r.getInt("OrderCount");
                    return x;
                },
                p("@From", f.from), p("@To", f.to), p("@Status", f.status),
                p("@Partner", f.partnerCode), p("@Dept", f.deptCode),
                p("@Keyword", likeKeyword(f.keyword)));
    }

    /*================================================================
     * 商品からの明細作成
     *==============================================================*/

    /**
     * 商品マスタの内容を明細に写す。
     * 売価・原価・仕入先は、指定がなければ商品マスタの標準値と既定の仕入先を使う。
     */
    public SalesQuotationLine buildLine(String productCode, BigDecimal quantity, String deptCode, String supplierPartnerCode) {
        var p = product.get(productCode);
        if (p == null) throw new BusinessException("商品 '" + productCode + "' が見つかりません。");

        var supplier = supplierPartnerCode == null
                ? p.primarySupplier()
                : p.suppliers.stream().filter(s -> s.partnerCode != null && s.partnerCode.equalsIgnoreCase(supplierPartnerCode))
                        .findFirst().orElse(null);

        // 単品は仕入先の単価、セット品・加工品は構成品の積み上げを原価にする
        var cost = p.isComposite()
                ? product.calculateCost(productCode).totalCost()
                : supplier != null ? supplier.purchasePrice : p.standardCost;

        var line = new SalesQuotationLine();
        line.productCode = p.productCode;
        line.itemName = p.productName;
        line.spec = p.spec;
        line.quantity = quantity.signum() <= 0 ? BigDecimal.ONE : quantity;
        line.unitName = p.unitName;
        line.unitPrice = p.standardPrice;
        line.taxCode = p.taxCode;
        line.supplierPartnerCode = p.isComposite() ? null : supplier == null ? null : supplier.partnerCode;
        line.supplierName = p.isComposite() ? null : supplier == null ? null : supplier.partnerName;
        line.costUnitPrice = cost;
        line.accountCode = p.salesAccountCode;
        line.deptCode = deptCode;
        return line;
    }

    public SalesQuotationLine buildLine(String productCode, BigDecimal quantity, String deptCode) {
        return buildLine(productCode, quantity, deptCode, null);
    }

    /*================================================================
     * 金額と粗利の再計算
     *==============================================================*/

    /**
     * 明細の売価・原価から税額と税抜額を求め、ヘッダの合計と粗利に反映する。
     *
     * 売上の消費税は仕入税額控除の対象ではないので経過措置を考えない。
     * 原価側は仕入先が適格請求書発行事業者でない場合、控除できない消費税が原価に乗るため、
     * 経費精算・発注と同じ規則で税抜額 (= 原価) を求める。
     */
    public void recalculate(SalesQuotation q) {
        var taxes = new TreeMap<String, TaxClass>(String.CASE_INSENSITIVE_ORDER);
        for (var t : master.listTaxClasses(false)) {
            if (taxes.containsKey(t.taxCode)) throw new IllegalArgumentException("同じキーが既にあります: " + t.taxCode);
            taxes.put(t.taxCode, t);
        }
        var mode = TaxCalculator.parseRounding(master.getConfig(Codes.CfgTaxRounding, "FLOOR"));
        var transitions = master.listInvoiceTransitions();
        var transitionRate = TaxCalculator.findTransitionRate(transitions, q.quoteDate);

        var no = 1;
        for (var line : q.lines) {
            line.lineNo = no++;
            line.amount = Dec.roundHalfUp(line.quantity.multiply(line.unitPrice));
            line.costAmount = Dec.roundHalfUp(line.quantity.multiply(line.costUnitPrice));

            var tax = line.taxCode == null ? null : taxes.get(line.taxCode);
            if (tax == null)
                throw new BusinessException("税区分 '" + line.taxCode + "' が存在しません。");

            var sales = TaxCalculator.calculate(line.amount, tax, true, BigDecimal.ONE, mode);
            line.taxAmount = sales.taxAmount();
            line.netAmount = sales.netAmount();

            if (line.costAmount.signum() == 0) {
                line.costTaxAmount = BigDecimal.ZERO;
                line.costNetAmount = BigDecimal.ZERO;
                continue;
            }

            var supplierHasReg = true;
            if (line.supplierPartnerCode != null) {
                var partner = master.getPartner(line.supplierPartnerCode);
                supplierHasReg = partner == null || partner.hasInvoiceReg();
            }

            var purchaseTax = purchaseTaxFor(taxes, line.taxCode);
            var cost = TaxCalculator.calculate(line.costAmount, purchaseTax, supplierHasReg, transitionRate, mode);

            line.costTaxAmount = cost.deductibleTax();
            // 控除できない消費税は原価に含める (経費精算・発注と同じ扱い)
            line.costNetAmount = cost.expenseCharge();
        }

        q.amount = Dec.sum(q.lines, l -> l.amount);
        q.taxAmount = Dec.sum(q.lines, l -> l.taxAmount);
        q.netAmount = Dec.sum(q.lines, l -> l.netAmount);
        q.costAmount = Dec.sum(q.lines, l -> l.costAmount);
        q.costNetAmount = Dec.sum(q.lines, l -> l.costNetAmount);
        q.grossProfit = q.netAmount.subtract(q.costNetAmount);
    }

    /** 売上の税区分と同じ税率の課税仕入区分。原価の税抜額を求めるのに使う。 */
    private static TaxClass purchaseTaxFor(Map<String, TaxClass> taxes, String salesTaxCode) {
        var sales = taxes.get(salesTaxCode);
        if (sales == null) return new TaxClass();

        return taxes.values().stream()
                .filter(t -> t.taxType == TaxCodes.TypePurchase && t.taxRate.compareTo(sales.taxRate) == 0)
                .sorted(Comparator.comparing((TaxClass t) -> t.taxCode))
                .findFirst().orElse(sales);
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    public List<ValidationIssue> validate(SalesQuotation q) {
        var issues = new ArrayList<ValidationIssue>();

        if (q.title == null || q.title.isBlank())
            issues.add(new ValidationIssue(true, "件名", "件名を入力してください。"));

        if (q.partnerCode == null || q.partnerCode.isBlank())
            issues.add(new ValidationIssue(true, "得意先", "得意先を選択してください。"));

        if (q.deptCode == null || q.deptCode.isBlank())
            issues.add(new ValidationIssue(true, "部門", "部門を選択してください。"));

        if (q.lines.isEmpty())
            issues.add(new ValidationIssue(true, "明細", "明細を1件以上入力してください。"));

        if (q.expiryDate != null && q.expiryDate.isBefore(q.quoteDate))
            issues.add(new ValidationIssue(true, "有効期限", "有効期限は見積日以降の日付にしてください。"));

        if (q.deliveryDate != null && q.deliveryDate.isBefore(q.quoteDate))
            issues.add(new ValidationIssue(false, "納品予定日", "納品予定日が見積日より前になっています。"));

        for (var l : q.lines) {
            if (l.itemName == null || l.itemName.isBlank())
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "品名を入力してください。"));
            if (l.quantity.signum() <= 0)
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "数量は 0 より大きい値にしてください。"));
            if (l.unitPrice.signum() < 0 || l.costUnitPrice.signum() < 0)
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "単価に負の値は入力できません。"));

            if (l.costUnitPrice.signum() > 0 && (l.supplierPartnerCode == null || l.supplierPartnerCode.isBlank()))
                issues.add(new ValidationIssue(false, "明細" + l.lineNo,
                        "仕入先が未指定です。発注へ展開するときはこの明細が対象外になります。"));

            if (l.netAmount.signum() > 0 && l.grossProfit().signum() < 0)
                issues.add(new ValidationIssue(false, "明細" + l.lineNo,
                        l.itemName + " が逆ざやです (粗利 " + Fmt.n0(l.grossProfit()) + " 円)。"));
        }

        if (q.amount.signum() <= 0)
            issues.add(new ValidationIssue(false, "金額", "見積金額が 0 円です。内容を確認してください。"));

        var target = parseDecimal(master.getConfig(Codes.CfgTargetMarginRate, "0"));
        if (target.signum() > 0 && q.netAmount.signum() > 0 && q.marginRate().compareTo(target) < 0) {
            issues.add(new ValidationIssue(false, "粗利",
                    "粗利率 " + Fmt.n(q.marginRate(), "0.#") + "% が目標の " + Fmt.n(target, "0.#") + "% を下回っています。"));
        }

        return issues;
    }

    private static BigDecimal parseDecimal(String s) {
        if (s == null) return BigDecimal.ZERO;
        try {
            return new BigDecimal(s.strip().replace(",", ""));
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*================================================================
     * 登録・更新・削除
     *==============================================================*/

    public int save(User actor, SalesQuotation q) {
        if (q.salesQuotationId != 0 && !q.isEditable())
            throw new BusinessException("ステータスが「" + q.statusName() + "」の見積は編集できません。");

        recalculate(q);

        var errors = validate(q).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        return db.inTransaction((DbTx tx) -> {
            var ps = new ArrayList<>(List.of(
                    p("@Partner", q.partnerCode), p("@Dept", q.deptCode), p("@Title", q.title),
                    p("@Date", q.quoteDate), p("@Expiry", q.expiryDate),
                    p("@Delivery", q.deliveryDate), p("@Place", q.deliveryPlace), p("@Terms", q.paymentTerms),
                    p("@Amount", q.amount), p("@Tax", q.taxAmount), p("@Net", q.netAmount),
                    p("@Cost", q.costAmount), p("@CostNet", q.costNetAmount), p("@Gp", q.grossProfit),
                    p("@Remarks", q.remarks), p("@User", actor.userId)));

            if (q.salesQuotationId == 0) {
                q.quoteNo = NumberGenerator.nextSalesQuoteNo(tx, q.quoteDate);
                if (q.status == null || q.status.isBlank()) q.status = Codes.SqDraft;

                ps.add(p("@No", q.quoteNo));
                ps.add(p("@Status", q.status));
                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_sales_quotation
                         (QuoteNo, PartnerCode, DeptCode, Title, QuoteDate, ExpiryDate, DeliveryDate, DeliveryPlace,
                          PaymentTerms, Amount, TaxAmount, NetAmount, CostAmount, CostNetAmount, GrossProfit,
                          Status, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.SalesQuotationId
                        VALUES (@No, @Partner, @Dept, @Title, @Date, @Expiry, @Delivery, @Place, @Terms,
                                @Amount, @Tax, @Net, @Cost, @CostNet, @Gp, @Status, @Remarks, @User, @User);""",
                        ps.toArray(Database.Param[]::new));

                q.salesQuotationId = Conv.toInt(id);
                AuditService.log(tx, actor, "SALES_QUOTE_CREATED", "SALES_QUOTE",
                        String.valueOf(q.salesQuotationId),
                        q.quoteNo + " " + (q.partnerName == null ? "" : q.partnerName) + " 売価 " + Fmt.n0(q.amount)
                                + "円 / 粗利 " + Fmt.n0(q.grossProfit) + "円");
            } else {
                record Cur(String status, byte[] rowVer) { }
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_sales_quotation WITH (UPDLOCK) WHERE SalesQuotationId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", q.salesQuotationId));
                if (cur == null) throw new BusinessException("対象の見積が見つかりません。");

                if (!(Codes.SqDraft.equals(cur.status()) || Codes.SqSubmitted.equals(cur.status())))
                    throw new BusinessException(
                            "ステータスが「" + Codes.salesQuoteStatusName(cur.status()) + "」に変わっています。画面を再表示してください。");

                if (q.rowVer != null && !Arrays.equals(cur.rowVer(), q.rowVer))
                    throw new BusinessException("他の利用者がこの見積を更新しました。画面を再表示してからやり直してください。");

                ps.add(p("@Id", q.salesQuotationId));
                Database.execute(tx, """

                        UPDATE dbo.t_sales_quotation
                        SET PartnerCode = @Partner, DeptCode = @Dept, Title = @Title, QuoteDate = @Date,
                            ExpiryDate = @Expiry, DeliveryDate = @Delivery, DeliveryPlace = @Place, PaymentTerms = @Terms,
                            Amount = @Amount, TaxAmount = @Tax, NetAmount = @Net,
                            CostAmount = @Cost, CostNetAmount = @CostNet, GrossProfit = @Gp,
                            Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE SalesQuotationId = @Id;""",
                        ps.toArray(Database.Param[]::new));

                Database.execute(tx,
                        "DELETE FROM dbo.t_sales_quotation_line WHERE SalesQuotationId = @Id;",
                        p("@Id", q.salesQuotationId));

                AuditService.log(tx, actor, "SALES_QUOTE_UPDATED", "SALES_QUOTE",
                        String.valueOf(q.salesQuotationId), q.quoteNo);
            }

            for (var l : q.lines) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_sales_quotation_line
                         (SalesQuotationId, [LineNo], ProductCode, ItemName, Spec, Quantity, UnitName, UnitPrice, Amount,
                          TaxCode, TaxAmount, NetAmount, SupplierPartnerCode, CostUnitPrice, CostAmount, CostTaxAmount,
                          CostNetAmount, AccountCode, DeptCode, Remarks)
                        VALUES (@Id, @No, @Product, @Item, @Spec, @Qty, @Unit, @Price, @Amount,
                                @Tax, @TaxAmt, @Net, @Supplier, @CPrice, @CAmount, @CTax, @CNet, @Acc, @Dept, @Remarks);""",
                        p("@Id", q.salesQuotationId), p("@No", l.lineNo), p("@Product", nullIfBlank(l.productCode)),
                        p("@Item", l.itemName), p("@Spec", l.spec), p("@Qty", l.quantity), p("@Unit", l.unitName),
                        p("@Price", l.unitPrice), p("@Amount", l.amount), p("@Tax", l.taxCode),
                        p("@TaxAmt", l.taxAmount), p("@Net", l.netAmount),
                        p("@Supplier", nullIfBlank(l.supplierPartnerCode)), p("@CPrice", l.costUnitPrice),
                        p("@CAmount", l.costAmount), p("@CTax", l.costTaxAmount), p("@CNet", l.costNetAmount),
                        p("@Acc", l.accountCode),
                        p("@Dept", l.deptCode == null || l.deptCode.isBlank() ? q.deptCode : l.deptCode),
                        p("@Remarks", l.remarks));
            }

            return q.salesQuotationId;
        });
    }

    public void delete(User actor, int id) {
        db.inTransaction((DbTx tx) -> {
            var q = loadForUpdate(tx, id);

            if (Codes.SqAccepted.equals(q.status))
                throw new BusinessException("受注済みの見積は削除できません。先に受注を取り消してください。");

            var used = countLinked(tx, id);

            if (used > 0)
                throw new BusinessException("この見積から発注・請求が " + used + " 件作られています。先にそちらを取り消してください。");

            Database.execute(tx, "DELETE FROM dbo.t_sales_quotation WHERE SalesQuotationId = @Id;", p("@Id", id));
            AuditService.log(tx, actor, "SALES_QUOTE_DELETED", "SALES_QUOTE", String.valueOf(id), q.quoteNo);
        });
    }

    private static int countLinked(DbTx tx, int id) {
        return Conv.toInt(Database.scalar(tx, """

                SELECT (SELECT COUNT(*) FROM dbo.t_purchase_order WHERE SalesQuotationId = @Id AND Status <> N'CANCELED')
                     + (SELECT COUNT(*) FROM dbo.t_invoice WHERE SalesQuotationId = @Id AND Status <> N'CANCELED');""",
                p("@Id", id)));
    }

    /*================================================================
     * 状態遷移
     *==============================================================*/

    /** 得意先へ提出したことを記録する。 */
    public void submit(User actor, int id) {
        db.inTransaction((DbTx tx) -> {
            var q = loadForUpdate(tx, id);

            if (!Codes.SqDraft.equals(q.status))
                throw new BusinessException("ステータスが「" + q.statusName() + "」の見積は提出できません。");

            setStatus(tx, actor, id, Codes.SqSubmitted, null, false);
            AuditService.log(tx, actor, "SALES_QUOTE_SUBMITTED", "SALES_QUOTE", String.valueOf(id), q.quoteNo);
        });
    }

    /** 受注する。以後は発注・請求へ展開できる。 */
    public void accept(User actor, int id, String note) {
        db.inTransaction((DbTx tx) -> {
            var q = loadForUpdate(tx, id);

            if (Codes.SqAccepted.equals(q.status))
                throw new BusinessException("この見積は既に受注済みです。");
            if (Codes.SqCanceled.equals(q.status))
                throw new BusinessException("取消済みの見積は受注できません。");

            if (q.expiryDate != null && q.expiryDate.isBefore(LocalDate.now()) && (note == null || note.isBlank()))
                throw new BusinessException("有効期限が切れています。受注する場合は理由を入力してください。");

            setStatus(tx, actor, id, Codes.SqAccepted, note, true);
            AuditService.log(tx, actor, "SALES_QUOTE_ACCEPTED", "SALES_QUOTE", String.valueOf(id),
                    q.quoteNo + " を受注 (粗利 " + Fmt.n0(q.grossProfit) + "円)");
        });
    }

    /** 失注にする。理由を必ず残す (次の見積の材料にするため)。 */
    public void lose(User actor, int id, String reason) {
        if (reason == null || reason.isBlank())
            throw new BusinessException("失注の理由を入力してください。");

        db.inTransaction((DbTx tx) -> {
            var q = loadForUpdate(tx, id);

            if (Codes.SqAccepted.equals(q.status))
                throw new BusinessException("受注済みの見積は失注にできません。先に受注を取り消してください。");

            setStatus(tx, actor, id, Codes.SqLost, reason.strip(), true);
            AuditService.log(tx, actor, "SALES_QUOTE_LOST", "SALES_QUOTE", String.valueOf(id),
                    q.quoteNo + " を失注 : " + reason.strip());
        });
    }

    /** 受注・失注の判断を取り消し、提出済みに戻す。 */
    public void resetDecision(User actor, int id) {
        db.inTransaction((DbTx tx) -> {
            var q = loadForUpdate(tx, id);

            if (Codes.SqDraft.equals(q.status) || Codes.SqSubmitted.equals(q.status))
                throw new BusinessException("この見積はまだ受注・失注が決まっていません。");

            var used = countLinked(tx, id);

            if (used > 0)
                throw new BusinessException("この見積から発注・請求が " + used + " 件作られています。先にそちらを取り消してください。");

            setStatus(tx, actor, id, Codes.SqSubmitted, null, false);
            AuditService.log(tx, actor, "SALES_QUOTE_DECISION_RESET", "SALES_QUOTE", String.valueOf(id), q.quoteNo);
        });
    }

    public void cancel(User actor, int id, String reason) {
        if (reason == null || reason.isBlank())
            throw new BusinessException("取消の理由を入力してください。");

        db.inTransaction((DbTx tx) -> {
            var q = loadForUpdate(tx, id);

            if (Codes.SqCanceled.equals(q.status))
                throw new BusinessException("この見積は既に取り消されています。");

            setStatus(tx, actor, id, Codes.SqCanceled, reason.strip(), true);
            AuditService.log(tx, actor, "SALES_QUOTE_CANCELED", "SALES_QUOTE", String.valueOf(id),
                    q.quoteNo + " : " + reason.strip());
        });
    }

    private static void setStatus(DbTx tx, User actor, int id, String status, String reason, boolean decided) {
        Database.execute(tx, """

                UPDATE dbo.t_sales_quotation
                SET Status = @Status,
                    DecidedAt = CASE WHEN @Decided = 1 THEN SYSDATETIME() ELSE NULL END,
                    DecidedByUserId = CASE WHEN @Decided = 1 THEN @User ELSE NULL END,
                    ResultReason = @Reason,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE SalesQuotationId = @Id;""",
                p("@Id", id), p("@Status", status), p("@Reason", reason),
                p("@Decided", decided), p("@User", actor.userId));
    }

    /*================================================================
     * 発注・請求への展開
     *==============================================================*/

    /**
     * 受注した見積から発注 (下書き) を作る。
     * 仕入先ごとに 1 件ずつ作るため、複数の仕入先から引く見積は複数の発注になる。
     * 仕入先が未指定の明細と、原価が 0 の明細は対象外。
     */
    public List<PurchaseOrder> buildOrders(int id) {
        var q = get(id);
        if (q == null) throw new BusinessException("対象の見積が見つかりません。");

        if (!Codes.SqAccepted.equals(q.status))
            throw new BusinessException("ステータスが「" + q.statusName() + "」の見積からは発注を作れません。受注してから作成してください。");

        var targets = expandForPurchase(q);

        if (targets.isEmpty())
            throw new BusinessException("仕入先と仕入単価が入力された明細がありません。");

        var purchaseTax = master.getConfig(Codes.CfgProductPurchaseTax, "T10");
        var cogs = master.getConfig(Codes.CfgAccCogs, "5120");

        var orders = new ArrayList<PurchaseOrder>();

        // 仕入先ごとにまとめる (大文字小文字を区別しない。最初に出た綴りをキーにする)
        var canon = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        var groups = new LinkedHashMap<String, List<SalesQuotationLine>>();
        for (var l : targets) {
            var key = canon.computeIfAbsent(l.supplierPartnerCode, k -> k);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(l);
        }

        var today = LocalDate.now();
        for (var group : groups.entrySet()) {
            var partner = master.getPartner(group.getKey());
            var order = new PurchaseOrder();
            order.salesQuotationId = q.salesQuotationId;
            order.salesQuoteNo = q.quoteNo;
            order.partnerCode = group.getKey();
            order.partnerName = partner == null ? null : partner.partnerName;
            order.deptCode = q.deptCode;
            order.title = q.quoteNo + " " + q.title;
            order.orderDate = today;
            // 見積の希望納期が既に過ぎている場合は引き継がない。
            // 発注日より前の納期は指定できないため (未定として発注者が入れ直す)。
            order.deliveryDate = q.deliveryDate != null && !q.deliveryDate.isBefore(today)
                    ? q.deliveryDate
                    : null;
            order.deliveryPlace = q.deliveryPlace;
            order.status = Codes.PoDraft;
            order.remarks = "販売見積 " + q.quoteNo + " (" + (q.partnerName == null ? "" : q.partnerName) + ") から作成";

            var no = 1;
            for (var l : group.getValue()) {
                var ol = new PurchaseOrderLine();
                ol.lineNo = no++;
                ol.productCode = l.productCode;
                ol.itemName = l.itemName;
                ol.spec = l.spec;
                ol.quantity = l.quantity;
                ol.unitName = l.unitName;
                ol.unitPrice = l.costUnitPrice;
                ol.accountCode = cogs;
                ol.deptCode = l.deptCode == null || l.deptCode.isBlank() ? q.deptCode : l.deptCode;
                ol.taxCode = purchaseTax;
                ol.remarks = l.remarks != null ? l.remarks : "見積明細 " + l.lineNo;
                order.lines.add(ol);
            }

            orders.add(order);
        }

        return orders;
    }

    /**
     * 発注に展開できる形に明細をならす。
     *
     * セット品・加工品はそのままでは買えないため、構成品に分解して仕入先を割り当てる
     * (加工費は自社の手間なので発注には含めない)。
     * 仕入先も仕入単価も決まらない明細は対象外として落とす。
     */
    private List<SalesQuotationLine> expandForPurchase(SalesQuotation q) {
        var result = new ArrayList<SalesQuotationLine>();

        for (var line : q.lines) {
            var prod = line.productCode == null ? null : product.get(line.productCode);

            if (prod == null || !prod.isComposite()) {
                if (line.supplierPartnerCode != null && !line.supplierPartnerCode.isBlank() && line.costAmount.signum() > 0)
                    result.add(line);
                continue;
            }

            // セット品・加工品 : 構成品ごとに、その商品の既定の仕入先へ発注する
            for (var c : prod.components) {
                var child = product.get(c.childProductCode);
                var supplier = child == null ? null : child.primarySupplier();
                if (child == null || supplier == null) continue;

                var x = new SalesQuotationLine();
                x.lineNo = line.lineNo;
                x.productCode = child.productCode;
                x.itemName = child.productName;
                x.spec = child.spec;
                x.quantity = line.quantity.multiply(c.quantity);
                x.unitName = child.unitName;
                x.supplierPartnerCode = supplier.partnerCode;
                x.costUnitPrice = supplier.purchasePrice;
                x.costAmount = line.quantity.multiply(c.quantity).multiply(supplier.purchasePrice);
                x.deptCode = line.deptCode;
                x.remarks = prod.productName + " の構成品";
                result.add(x);
            }
        }

        return result;
    }

    /**
     * 受注した見積から請求書 (未発行) を作る。
     * 売価をそのまま請求明細にし、原価も一緒に持たせて請求単位でも粗利が分かるようにする。
     */
    public Invoice buildInvoice(int id) {
        var q = get(id);
        if (q == null) throw new BusinessException("対象の見積が見つかりません。");

        if (!Codes.SqAccepted.equals(q.status))
            throw new BusinessException("ステータスが「" + q.statusName() + "」の見積からは請求書を作れません。受注してから作成してください。");

        if (q.lines.isEmpty())
            throw new BusinessException("明細がありません。");

        var partner = master.getPartner(q.partnerCode);
        var invoiceDate = LocalDate.now();

        var inv = new Invoice();
        inv.salesQuotationId = q.salesQuotationId;
        inv.salesQuoteNo = q.quoteNo;
        inv.partnerCode = q.partnerCode;
        inv.partnerName = q.partnerName;
        inv.deptCode = q.deptCode;
        inv.deptName = q.deptName;
        inv.title = q.title;
        inv.invoiceDate = invoiceDate;
        var due = partner == null ? null : partner.calculateDueDate(invoiceDate);
        inv.dueDate = due != null ? due : invoiceDate.plusMonths(1);
        inv.status = Codes.InvDraft;
        inv.remarks = "販売見積 " + q.quoteNo + " から作成";

        var no = 1;
        for (var l : q.lines) {
            var il = new InvoiceLine();
            il.lineNo = no++;
            il.productCode = l.productCode;
            il.itemName = l.itemName;
            il.spec = l.spec;
            il.quantity = l.quantity;
            il.unitName = l.unitName;
            il.unitPrice = l.unitPrice;
            il.costUnitPrice = l.costUnitPrice;
            il.accountCode = l.accountCode;
            il.deptCode = l.deptCode == null || l.deptCode.isBlank() ? q.deptCode : l.deptCode;
            il.taxCode = l.taxCode;
            il.remarks = l.remarks;
            inv.lines.add(il);
        }

        return inv;
    }

    /** この見積から作られた発注と請求 (画面で一覧表示するため)。 */
    public Linked listLinked(int id) {
        var orders = db.query("""

                SELECT PurchaseOrderId, OrderNo, Status, Amount
                FROM dbo.t_purchase_order WHERE SalesQuotationId = @Id ORDER BY OrderNo;""",
                r -> new LinkedDoc(r.getInt(0), r.getString(1), r.getString(2), r.getDecimal(3)), p("@Id", id));

        var invoices = db.query("""

                SELECT InvoiceId, InvoiceNo, Status, Amount
                FROM dbo.t_invoice WHERE SalesQuotationId = @Id ORDER BY InvoiceNo;""",
                r -> new LinkedDoc(r.getInt(0), r.getString(1), r.getString(2), r.getDecimal(3)), p("@Id", id));

        return new Linked(orders, invoices);
    }

    /*================================================================
     * 補助
     *==============================================================*/

    private static SalesQuotation loadForUpdate(DbTx tx, int id) {
        var q = Database.queryFirst(tx, """

                SELECT SalesQuotationId, QuoteNo, Status, GrossProfit, ExpiryDate
                FROM dbo.t_sales_quotation WITH (UPDLOCK) WHERE SalesQuotationId = @Id;""",
                r -> {
                    var x = new SalesQuotation();
                    x.salesQuotationId = r.getInt(0);
                    x.quoteNo = r.getString(1);
                    x.status = r.getString(2);
                    x.grossProfit = r.getDecimal(3);
                    x.expiryDate = r.isDBNull(4) ? null : r.getDate(4);
                    return x;
                }, p("@Id", id));
        if (q == null) throw new BusinessException("対象の見積が見つかりません。");
        return q;
    }

    private static Object nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** 新規作成用の見積 (既定値入り)。 */
    public SalesQuotation createNew(User actor) {
        var x = new SalesQuotation();
        x.quoteDate = LocalDate.now();
        x.expiryDate = LocalDate.now().plusDays(30);
        x.deptCode = actor.deptCode;
        x.status = Codes.SqDraft;
        return x;
    }
}
