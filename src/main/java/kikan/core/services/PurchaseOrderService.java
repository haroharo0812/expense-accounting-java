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
 * 発注の管理。
 *
 * 承認済みの申請 (と採用した見積) を根拠に発注を確定し、検収した時点で
 * 費用計上の仕訳と債務を自動生成する。債務はそのまま既存の支払管理に流れる。
 *
 *   未発注 (DRAFT) → 発注済 (ORDERED) → 検収済 (RECEIVED) → [仕訳・債務] → 支払
 *
 * 金額は税込で保持し、消費税は明細単位で計算する。取引先が適格請求書発行事業者で
 * ない場合は経費精算と同じ経過措置の控除割合を適用し、控除できない分は費用に算入する。
 */
public final class PurchaseOrderService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final QuotationService quotation;

    public PurchaseOrderService(Database db, AuditService audit, MasterService master, QuotationService quotation) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.quotation = quotation;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT o.PurchaseOrderId, o.OrderNo, o.RequestId, gr.RequestNo, gr.Status AS RequestStatus,
                   o.QuotationId, q.QuotationNo, o.SalesQuotationId, sq.QuoteNo AS SalesQuoteNo,
                   o.PartnerCode, p.PartnerName, o.DeptCode, d.DeptName,
                   o.Title, o.OrderDate, o.DeliveryDate, o.DeliveryPlace, o.PaymentTerms,
                   o.Amount, o.TaxAmount, o.NetAmount, o.DeductibleTax, o.NonDeductibleTax, o.Status,
                   o.OrderedAt, o.OrderedByUserId, ou.UserName AS OrderedByName,
                   o.ReceivedDate, o.ReceivedByUserId, ru.UserName AS ReceivedByName, o.ReceiptNote,
                   o.JournalId, j.JournalNo, o.PayableId, pa.PayableNo, o.Remarks,
                   o.CreatedAt, o.CreatedByUserId, o.UpdatedAt, o.UpdatedByUserId, o.RowVer
            FROM dbo.t_purchase_order o
            INNER JOIN dbo.m_partner p ON p.PartnerCode = o.PartnerCode
            INNER JOIN dbo.m_department d ON d.DeptCode = o.DeptCode
            LEFT JOIN dbo.t_general_request gr ON gr.RequestId = o.RequestId
            LEFT JOIN dbo.t_quotation q ON q.QuotationId = o.QuotationId
            LEFT JOIN dbo.t_sales_quotation sq ON sq.SalesQuotationId = o.SalesQuotationId
            LEFT JOIN dbo.m_user ou ON ou.UserId = o.OrderedByUserId
            LEFT JOIN dbo.m_user ru ON ru.UserId = o.ReceivedByUserId
            LEFT JOIN dbo.t_journal j ON j.JournalId = o.JournalId
            LEFT JOIN dbo.t_payable pa ON pa.PayableId = o.PayableId""";

    private static PurchaseOrder map(Row r) throws SQLException {
        var o = new PurchaseOrder();
        o.purchaseOrderId = r.getInt("PurchaseOrderId");
        o.orderNo = r.getString("OrderNo");
        o.requestId = r.getIntOrNull("RequestId");
        o.requestNo = r.getStringOrNull("RequestNo");
        o.requestStatus = r.getStringOrNull("RequestStatus");
        o.quotationId = r.getIntOrNull("QuotationId");
        o.quotationNo = r.getStringOrNull("QuotationNo");
        o.salesQuotationId = r.getIntOrNull("SalesQuotationId");
        o.salesQuoteNo = r.getStringOrNull("SalesQuoteNo");
        o.partnerCode = r.getString("PartnerCode");
        o.partnerName = r.getStringOrNull("PartnerName");
        o.deptCode = r.getString("DeptCode");
        o.deptName = r.getStringOrNull("DeptName");
        o.title = r.getString("Title");
        o.orderDate = r.getDate("OrderDate");
        o.deliveryDate = r.getDateOrNull("DeliveryDate");
        o.deliveryPlace = r.getStringOrNull("DeliveryPlace");
        o.paymentTerms = r.getStringOrNull("PaymentTerms");
        o.amount = r.getDecimal("Amount");
        o.taxAmount = r.getDecimal("TaxAmount");
        o.netAmount = r.getDecimal("NetAmount");
        o.deductibleTax = r.getDecimal("DeductibleTax");
        o.nonDeductibleTax = r.getDecimal("NonDeductibleTax");
        o.status = r.getString("Status");
        o.orderedAt = r.getDateTimeOrNull("OrderedAt");
        o.orderedByUserId = r.getIntOrNull("OrderedByUserId");
        o.orderedByName = r.getStringOrNull("OrderedByName");
        o.receivedDate = r.getDateOrNull("ReceivedDate");
        o.receivedByUserId = r.getIntOrNull("ReceivedByUserId");
        o.receivedByName = r.getStringOrNull("ReceivedByName");
        o.receiptNote = r.getStringOrNull("ReceiptNote");
        o.journalId = r.getIntOrNull("JournalId");
        o.journalNo = r.getStringOrNull("JournalNo");
        o.payableId = r.getIntOrNull("PayableId");
        o.payableNo = r.getStringOrNull("PayableNo");
        o.remarks = r.getStringOrNull("Remarks");
        o.createdAt = r.getDateTime("CreatedAt");
        o.createdByUserId = r.getInt("CreatedByUserId");
        o.updatedAt = r.getDateTime("UpdatedAt");
        o.updatedByUserId = r.getInt("UpdatedByUserId");
        o.rowVer = r.getBytes("RowVer");
        return o;
    }

    private static PurchaseOrderLine mapLine(Row r) throws SQLException {
        var l = new PurchaseOrderLine();
        l.orderLineId = r.getInt("OrderLineId");
        l.purchaseOrderId = r.getInt("PurchaseOrderId");
        l.lineNo = r.getInt("LineNo");
        l.productCode = r.getStringOrNull("ProductCode");
        l.itemName = r.getString("ItemName");
        l.spec = r.getStringOrNull("Spec");
        l.quantity = r.getDecimal("Quantity");
        l.unitName = r.getStringOrNull("UnitName");
        l.unitPrice = r.getDecimal("UnitPrice");
        l.amount = r.getDecimal("Amount");
        l.accountCode = r.getString("AccountCode");
        l.accountName = r.getStringOrNull("AccountName");
        l.deptCode = r.getString("DeptCode");
        l.taxCode = r.getString("TaxCode");
        l.taxAmount = r.getDecimal("TaxAmount");
        l.netAmount = r.getDecimal("NetAmount");
        l.deductibleTax = r.getDecimal("DeductibleTax");
        l.nonDeductibleTax = r.getDecimal("NonDeductibleTax");
        l.remarks = r.getStringOrNull("Remarks");
        return l;
    }

    private static final String LineSelect = """

            SELECT l.OrderLineId, l.PurchaseOrderId, l.[LineNo], l.ProductCode, l.ItemName, l.Spec, l.Quantity, l.UnitName,
                   l.UnitPrice, l.Amount, l.AccountCode, a.AccountName, l.DeptCode, l.TaxCode,
                   l.TaxAmount, l.NetAmount, l.DeductibleTax, l.NonDeductibleTax, l.Remarks
            FROM dbo.t_purchase_order_line l
            INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode""";

    public PurchaseOrder get(int orderId) {
        return get(orderId, true);
    }

    public PurchaseOrder get(int orderId, boolean withLines) {
        var o = db.queryFirst(Select + " WHERE o.PurchaseOrderId = @Id;", PurchaseOrderService::map, p("@Id", orderId));
        if (o == null) return null;
        if (withLines) o.lines = listLines(orderId);
        return o;
    }

    public List<PurchaseOrderLine> listLines(int orderId) {
        return new ArrayList<>(db.query(LineSelect + " WHERE l.PurchaseOrderId = @Id ORDER BY l.[LineNo];",
                PurchaseOrderService::mapLine, p("@Id", orderId)));
    }

    public List<PurchaseOrder> listByRequest(int requestId) {
        return db.query(Select + " WHERE o.RequestId = @Id ORDER BY o.OrderDate, o.OrderNo;",
                PurchaseOrderService::map, p("@Id", requestId));
    }

    public List<PurchaseOrder> search(ProcurementFilter f) {
        return db.query(Select + """

                WHERE (@From IS NULL OR o.OrderDate >= @From)
                  AND (@To IS NULL OR o.OrderDate <= @To)
                  AND (@Status IS NULL OR o.Status = @Status)
                  AND (@Partner IS NULL OR o.PartnerCode = @Partner)
                  AND (@RequestId IS NULL OR o.RequestId = @RequestId)
                  AND (@CreatedBy IS NULL OR o.CreatedByUserId = @CreatedBy)
                  AND (@Keyword IS NULL OR o.Title LIKE @Keyword OR o.OrderNo LIKE @Keyword OR p.PartnerName LIKE @Keyword)
                ORDER BY o.OrderDate DESC, o.OrderNo DESC;""",
                PurchaseOrderService::map,
                p("@From", f.from), p("@To", f.to), p("@Status", f.status),
                p("@Partner", f.partnerCode), p("@RequestId", f.requestId),
                p("@CreatedBy", f.createdByUserId),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    /*================================================================
     * 見積からの発注作成
     *==============================================================*/

    /**
     * 採用した見積の内容を引き写した発注 (未保存) を作る。
     * 計上科目は既定値を入れておき、画面で調整する。
     */
    public PurchaseOrder createFromQuotation(User actor, int quotationId, String defaultAccountCode) {
        var q = quotation.get(quotationId);
        if (q == null) throw new BusinessException("対象の見積が見つかりません。");

        if (!Codes.QuoAdopted.equals(q.status))
            throw new BusinessException("「" + q.statusName() + "」の見積からは発注できません。先に採用してください。");

        var deptCode = actor.deptCode;
        if (q.requestId != null) {
            var d = db.queryFirst("SELECT DeptCode FROM dbo.t_general_request WHERE RequestId = @Id;",
                    r -> r.getString(0), p("@Id", q.requestId));
            if (d != null && !d.isEmpty()) deptCode = d;
        }

        var order = new PurchaseOrder();
        order.requestId = q.requestId;
        order.requestNo = q.requestNo;
        order.requestStatus = q.requestStatus;
        order.quotationId = q.quotationId;
        order.quotationNo = q.quotationNo;
        order.partnerCode = q.partnerCode;
        order.partnerName = q.partnerName;
        order.deptCode = deptCode;
        order.title = q.title;
        order.orderDate = LocalDate.now();
        order.deliveryDate = q.deliveryDays != null ? LocalDate.now().plusDays(q.deliveryDays) : null;
        order.paymentTerms = q.paymentTerms;
        order.status = Codes.PoDraft;
        order.remarks = "見積 " + q.quotationNo + " より作成";

        for (var l : q.lines) {
            var ol = new PurchaseOrderLine();
            ol.lineNo = l.lineNo;
            ol.itemName = l.itemName;
            ol.spec = l.spec;
            ol.quantity = l.quantity;
            ol.unitName = l.unitName;
            ol.unitPrice = l.unitPrice;
            ol.amount = l.amount;
            ol.accountCode = defaultAccountCode;
            ol.deptCode = deptCode;
            ol.taxCode = l.taxCode;
            ol.remarks = l.remarks;
            order.lines.add(ol);
        }

        recalculate(order);
        return order;
    }

    /*================================================================
     * 金額の再計算
     *==============================================================*/

    public void recalculate(PurchaseOrder o) {
        Map<String, TaxClass> taxes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var t : master.listTaxClasses(false)) taxes.putIfAbsent(t.taxCode, t);
        var mode = TaxCalculator.parseRounding(master.getConfig(Codes.CfgTaxRounding, "FLOOR"));
        var rate = TaxCalculator.findTransitionRate(master.listInvoiceTransitions(), o.orderDate);
        var partner = master.getPartner(o.partnerCode);
        var hasInvoiceReg = partner != null && partner.hasInvoiceReg();

        var no = 1;
        for (var line : o.lines) {
            line.lineNo = no++;
            line.amount = Dec.roundHalfUp(line.quantity.multiply(line.unitPrice), 0);

            var tax = taxes.get(line.taxCode);
            if (tax == null)
                throw new BusinessException("税区分 '" + line.taxCode + "' が存在しません。");

            var r = TaxCalculator.calculate(line.amount, tax, hasInvoiceReg, rate, mode);
            line.taxAmount = r.taxAmount();
            line.netAmount = r.netAmount();
            line.deductibleTax = r.deductibleTax();
            line.nonDeductibleTax = r.nonDeductibleTax();
        }

        o.amount = Dec.sum(o.lines, l -> l.amount);
        o.taxAmount = Dec.sum(o.lines, l -> l.taxAmount);
        o.netAmount = Dec.sum(o.lines, l -> l.netAmount);
        o.deductibleTax = Dec.sum(o.lines, l -> l.deductibleTax);
        o.nonDeductibleTax = Dec.sum(o.lines, l -> l.nonDeductibleTax);
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    /** 申請への紐づけが必須になる金額 (システム設定)。 */
    public BigDecimal requestRequiredAmount() {
        var v = master.getConfig(Codes.CfgOrderRequestRequired, "100000");
        try {
            return new BigDecimal(v.strip().replace(",", ""));
        } catch (RuntimeException ex) {
            return new BigDecimal("100000");
        }
    }

    public List<ValidationIssue> validate(PurchaseOrder o) {
        var issues = new ArrayList<ValidationIssue>();

        if (o.title == null || o.title.isBlank())
            issues.add(new ValidationIssue(true, "件名", "件名を入力してください。"));

        if (o.partnerCode == null || o.partnerCode.isBlank())
            issues.add(new ValidationIssue(true, "取引先", "発注先を選択してください。"));

        if (o.lines.isEmpty())
            issues.add(new ValidationIssue(true, "明細", "明細を1件以上入力してください。"));

        if (o.deliveryDate != null && o.deliveryDate.isBefore(o.orderDate))
            issues.add(new ValidationIssue(true, "納期", "納期は発注日以降の日付にしてください。"));

        Map<String, Account> accounts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var a : master.listAccounts(false, true)) accounts.putIfAbsent(a.accountCode, a);

        for (var l : o.lines) {
            if (l.itemName == null || l.itemName.isBlank())
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "品名を入力してください。"));
            if (l.quantity.signum() <= 0)
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "数量は 0 より大きい値にしてください。"));
            if (l.accountCode == null || l.accountCode.isBlank()) {
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "計上科目を選択してください。"));
            } else if (accounts.get(l.accountCode) instanceof Account acc) {
                if (acc.isControl)
                    issues.add(new ValidationIssue(true, "明細" + l.lineNo, "統制勘定 " + acc.accountName + " には直接計上できません。"));
                if (acc.accountType == Codes.TypeLiability || acc.accountType == Codes.TypeEquity || acc.accountType == Codes.TypeRevenue)
                    issues.add(new ValidationIssue(false, "明細" + l.lineNo, acc.accountName + " は費用・資産科目ではありません。検収仕訳の借方に計上されます。"));
            } else {
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "勘定科目 '" + l.accountCode + "' が存在しません。"));
            }
        }

        if (o.amount.signum() <= 0)
            issues.add(new ValidationIssue(true, "金額", "発注金額が 0 円です。"));

        var partner = o.partnerCode == null || o.partnerCode.isBlank() ? null : master.getPartner(o.partnerCode);
        if (partner != null && !partner.hasInvoiceReg() && o.nonDeductibleTax.signum() > 0) {
            issues.add(new ValidationIssue(false, "インボイス",
                    partner.partnerName + " は適格請求書発行事業者ではないため、消費税 " + Fmt.n0(o.nonDeductibleTax) + " 円は控除できず費用に算入されます。"));
        }

        return issues;
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    private record Cur(String status, byte[] rowVer) { }

    public int save(User actor, PurchaseOrder o) {
        if (o.purchaseOrderId != 0 && !o.isEditable())
            throw new BusinessException("ステータスが「" + o.statusName() + "」の発注は編集できません。");

        requireEditPermission(actor, o);
        recalculate(o);

        var errors = validate(o).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        return db.inTransaction(tx -> {
            if (o.purchaseOrderId == 0) {
                o.orderNo = NumberGenerator.nextOrderNo(tx, o.orderDate);
                o.status = Codes.PoDraft;

                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_purchase_order
                         (OrderNo, RequestId, QuotationId, SalesQuotationId, PartnerCode, DeptCode, Title, OrderDate, DeliveryDate,
                          DeliveryPlace, PaymentTerms, Amount, TaxAmount, NetAmount, DeductibleTax, NonDeductibleTax,
                          Status, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.PurchaseOrderId
                        VALUES (@No, @Req, @Quo, @SQuo, @Partner, @Dept, @Title, @Date, @Delivery, @Place, @Terms,
                                @Amount, @Tax, @Net, @DTax, @NDTax, @Status, @Remarks, @User, @User);""",
                        p("@No", o.orderNo), p("@Req", o.requestId), p("@Quo", o.quotationId),
                        p("@SQuo", o.salesQuotationId),
                        p("@Partner", o.partnerCode), p("@Dept", o.deptCode), p("@Title", o.title),
                        p("@Date", o.orderDate), p("@Delivery", o.deliveryDate),
                        p("@Place", o.deliveryPlace), p("@Terms", o.paymentTerms),
                        p("@Amount", o.amount), p("@Tax", o.taxAmount), p("@Net", o.netAmount),
                        p("@DTax", o.deductibleTax), p("@NDTax", o.nonDeductibleTax),
                        p("@Status", o.status), p("@Remarks", o.remarks), p("@User", actor.userId));

                o.purchaseOrderId = Conv.toInt(id);
                AuditService.log(tx, actor, "ORDER_CREATED", "ORDER", Integer.toString(o.purchaseOrderId),
                        o.orderNo + " " + (o.partnerName == null ? "" : o.partnerName) + " " + Fmt.n0(o.amount) + "円");
            } else {
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_purchase_order WITH (UPDLOCK) WHERE PurchaseOrderId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", o.purchaseOrderId));
                if (cur == null) throw new BusinessException("対象の発注が見つかりません。");

                if (!Codes.PoDraft.equals(cur.status()))
                    throw new BusinessException("ステータスが「" + Codes.orderStatusName(cur.status()) + "」に変わっています。画面を再表示してください。");

                if (o.rowVer != null && !Arrays.equals(cur.rowVer(), o.rowVer))
                    throw new BusinessException("他の利用者がこの発注を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.t_purchase_order
                        SET RequestId = @Req, QuotationId = @Quo, SalesQuotationId = @SQuo,
                            PartnerCode = @Partner, DeptCode = @Dept, Title = @Title,
                            OrderDate = @Date, DeliveryDate = @Delivery, DeliveryPlace = @Place, PaymentTerms = @Terms,
                            Amount = @Amount, TaxAmount = @Tax, NetAmount = @Net, DeductibleTax = @DTax,
                            NonDeductibleTax = @NDTax, Remarks = @Remarks,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE PurchaseOrderId = @Id;""",
                        p("@Id", o.purchaseOrderId), p("@Req", o.requestId), p("@Quo", o.quotationId),
                        p("@SQuo", o.salesQuotationId),
                        p("@Partner", o.partnerCode), p("@Dept", o.deptCode), p("@Title", o.title),
                        p("@Date", o.orderDate), p("@Delivery", o.deliveryDate),
                        p("@Place", o.deliveryPlace), p("@Terms", o.paymentTerms),
                        p("@Amount", o.amount), p("@Tax", o.taxAmount), p("@Net", o.netAmount),
                        p("@DTax", o.deductibleTax), p("@NDTax", o.nonDeductibleTax),
                        p("@Remarks", o.remarks), p("@User", actor.userId));

                Database.execute(tx,
                        "DELETE FROM dbo.t_purchase_order_line WHERE PurchaseOrderId = @Id;", p("@Id", o.purchaseOrderId));

                AuditService.log(tx, actor, "ORDER_UPDATED", "ORDER", Integer.toString(o.purchaseOrderId), o.orderNo);
            }

            for (var l : o.lines) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_purchase_order_line
                         (PurchaseOrderId, [LineNo], ProductCode, ItemName, Spec, Quantity, UnitName, UnitPrice, Amount,
                          AccountCode, DeptCode, TaxCode, TaxAmount, NetAmount, DeductibleTax, NonDeductibleTax, Remarks)
                        VALUES (@Id, @No, @Product, @Item, @Spec, @Qty, @Unit, @Price, @Amount, @Acc, @Dept, @Tax,
                                @TaxAmt, @Net, @DTax, @NDTax, @Remarks);""",
                        p("@Id", o.purchaseOrderId), p("@No", l.lineNo), p("@Product", l.productCode),
                        p("@Item", l.itemName), p("@Spec", l.spec),
                        p("@Qty", l.quantity), p("@Unit", l.unitName), p("@Price", l.unitPrice), p("@Amount", l.amount),
                        p("@Acc", l.accountCode), p("@Dept", l.deptCode == null || l.deptCode.isBlank() ? o.deptCode : l.deptCode),
                        p("@Tax", l.taxCode), p("@TaxAmt", l.taxAmount), p("@Net", l.netAmount),
                        p("@DTax", l.deductibleTax), p("@NDTax", l.nonDeductibleTax), p("@Remarks", l.remarks));
            }

            return o.purchaseOrderId;
        });
    }

    /*================================================================
     * 発注確定
     *==============================================================*/

    /**
     * 発注を確定する (未発注 → 発注済)。
     * 一定金額以上の発注は、承認済みの申請に紐づいていることを求める。
     */
    public void placeOrder(User actor, int orderId) {
        requireBuyer(actor);

        db.inTransaction(tx -> {
            var o = loadForUpdate(tx, orderId);

            if (!Codes.PoDraft.equals(o.status))
                throw new BusinessException("ステータスが「" + o.statusName() + "」の発注は確定できません。");

            if (o.amount.signum() <= 0)
                throw new BusinessException("発注金額が 0 円です。明細を確認してください。");

            var threshold = requestRequiredAmount();

            if (o.requestId != null) {
                var status = Database.queryFirst(tx,
                        "SELECT Status FROM dbo.t_general_request WHERE RequestId = @Id;",
                        r -> r.getString(0), p("@Id", o.requestId));
                if (status == null) throw new BusinessException("紐づけ先の申請が見つかりません。");

                if (!Codes.ReqApproved.equals(status))
                    throw new BusinessException(
                            "根拠となる申請が「" + Codes.requestStatusName(status) + "」です。承認済みの申請でなければ発注できません。");
            } else if (o.salesQuotationId != null) {
                // 物販 : 受注した販売見積が発注の根拠になる (仕入は受注に対する手配のため)
                var sqStatus = Database.queryFirst(tx,
                        "SELECT Status FROM dbo.t_sales_quotation WHERE SalesQuotationId = @Id;",
                        r -> r.getString(0), p("@Id", o.salesQuotationId));
                if (sqStatus == null) throw new BusinessException("紐づけ先の販売見積が見つかりません。");

                if (!Codes.SqAccepted.equals(sqStatus))
                    throw new BusinessException(
                            "根拠となる販売見積が「" + Codes.salesQuoteStatusName(sqStatus) + "」です。受注した見積からでなければ発注できません。");
            } else if (o.amount.compareTo(threshold) >= 0) {
                throw new BusinessException(
                        Fmt.n0(threshold) + " 円以上の発注には、承認済みの申請への紐づけが必要です。\n"
                                + "購買申請・稟議申請を作成して承認を得てから、発注に紐づけてください。");
            }

            if (o.quotationId != null) {
                var qStatus = Database.queryFirst(tx,
                        "SELECT Status FROM dbo.t_quotation WHERE QuotationId = @Id;",
                        r -> r.getString(0), p("@Id", o.quotationId));
                if (qStatus != null && !Codes.QuoAdopted.equals(qStatus))
                    throw new BusinessException("紐づけた見積が「" + Codes.quotationStatusName(qStatus) + "」です。採用した見積から発注してください。");
            }

            Database.execute(tx, """

                    UPDATE dbo.t_purchase_order
                    SET Status = @Status, OrderedAt = SYSDATETIME(), OrderedByUserId = @User,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE PurchaseOrderId = @Id;""",
                    p("@Id", orderId), p("@Status", Codes.PoOrdered), p("@User", actor.userId));

            AuditService.log(tx, actor, "ORDER_PLACED", "ORDER", Integer.toString(orderId),
                    o.orderNo + " を発注確定 (" + Fmt.n0(o.amount) + "円)");
        });
    }

    /** 発注確定を取り消し、未発注に戻す。 */
    public void withdrawOrder(User actor, int orderId, String reason) {
        requireBuyer(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("発注を取り消す理由を入力してください。");

        db.inTransaction(tx -> {
            var o = loadForUpdate(tx, orderId);

            if (!Codes.PoOrdered.equals(o.status))
                throw new BusinessException("ステータスが「" + o.statusName() + "」の発注は取り消せません。");

            Database.execute(tx, """

                    UPDATE dbo.t_purchase_order
                    SET Status = @Status, OrderedAt = NULL, OrderedByUserId = NULL,
                        Remarks = LEFT(ISNULL(Remarks + N' / ', N'') + @Reason, 500),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE PurchaseOrderId = @Id;""",
                    p("@Id", orderId), p("@Status", Codes.PoDraft),
                    p("@Reason", "発注取消 : " + reason.strip()), p("@User", actor.userId));

            AuditService.log(tx, actor, "ORDER_WITHDRAWN", "ORDER", Integer.toString(orderId),
                    o.orderNo + " の発注確定を取消 : " + reason.strip());
        });
    }

    /*================================================================
     * 検収 (費用計上)
     *==============================================================*/

    /**
     * 検収する。検収日を計上日として費用の仕訳を起票し、取引先への債務を登録する。
     * 支払期日は取引先の支払条件から求める。
     */
    public int receive(User actor, int orderId, LocalDate receivedDate, String note, boolean postJournal) {
        requireBuyer(actor);

        return db.inTransaction(tx -> {
            var head = loadForUpdate(tx, orderId);

            if (!Codes.PoOrdered.equals(head.status))
                throw new BusinessException("ステータスが「" + head.statusName() + "」の発注は検収できません。発注確定してから検収してください。");

            if (head.journalId != null)
                throw new BusinessException("この発注は既に検収済みです。");

            var order = get(orderId);
            if (order == null) throw new BusinessException("対象の発注が見つかりません。");
            if (order.lines.isEmpty())
                throw new BusinessException("明細がありません。");

            var date = receivedDate;
            if (date.isBefore(order.orderDate))
                throw new BusinessException("検収日は発注日以降の日付にしてください。");

            var accInputTax = MasterService.getConfig(tx, Codes.CfgAccInputTax, "1210");
            var accPayable = MasterService.getConfig(tx, Codes.CfgAccPayableOther, "2120");

            var journal = buildReceiptJournal(order, date, accInputTax, accPayable);
            var journalId = JournalService.createInternal(tx, actor, journal);

            if (postJournal) JournalService.postInternal(tx, actor, journalId);

            /*--- 債務 (取引先への未払) ---*/
            var partner = master.getPartner(order.partnerCode);
            var due = partner != null ? partner.calculateDueDate(date) : null;
            var dueDate = due != null ? due : LocalDate.of(date.getYear(), date.getMonthValue(), 1).plusMonths(2).plusDays(-1);

            var payableNo = NumberGenerator.nextPayableNo(tx, date);
            var payableId = Conv.toInt(Database.scalar(tx, """

                    INSERT INTO dbo.t_payable
                     (PayableNo, PayeeType, PayeeUserId, PayeePartnerCode, SourceType, SourceId,
                      AccountCode, DueDate, Amount, PaidAmount, Status, Description)
                    OUTPUT INSERTED.PayableId
                    VALUES (@No, @Type, NULL, @Partner, @SrcType, @SrcId, @Acc, @Due, @Amount, 0, @Status, @Desc);""",
                    p("@No", payableNo), p("@Type", Codes.PayeePartner), p("@Partner", order.partnerCode),
                    p("@SrcType", "PURCHASE_ORDER"), p("@SrcId", orderId), p("@Acc", accPayable),
                    p("@Due", dueDate), p("@Amount", order.amount), p("@Status", Codes.PayableOpen),
                    p("@Desc", "発注 " + order.orderNo + " " + order.title)));

            Database.execute(tx, """

                    UPDATE dbo.t_purchase_order
                    SET Status = @Status, ReceivedDate = @Date, ReceivedByUserId = @User, ReceiptNote = @Note,
                        JournalId = @Jid, PayableId = @Pid, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE PurchaseOrderId = @Id;""",
                    p("@Id", orderId), p("@Status", Codes.PoReceived), p("@Date", date),
                    p("@User", actor.userId), p("@Note", note), p("@Jid", journalId), p("@Pid", payableId));

            AuditService.log(tx, actor, "ORDER_RECEIVED", "ORDER", Integer.toString(orderId),
                    order.orderNo + " を検収 (計上日 " + Fmt.d(date, "yyyy/MM/dd") + ") → 仕訳 " + journal.journalNo + " / 債務 " + payableNo);

            return journalId;
        });
    }

    /** 検収時に起票する仕訳を組み立てる (画面のプレビューでも使う)。 */
    public Journal previewReceiptJournal(int orderId, LocalDate receivedDate) {
        var order = get(orderId);
        if (order == null) throw new BusinessException("対象の発注が見つかりません。");
        return buildReceiptJournal(order, receivedDate,
                master.getConfig(Codes.CfgAccInputTax, "1210"),
                master.getConfig(Codes.CfgAccPayableOther, "2120"));
    }

    private record AccDept(String accountCode, String deptCode) { }

    private static Journal buildReceiptJournal(PurchaseOrder order, LocalDate date, String accInputTax, String accPayable) {
        var journal = new Journal();
        journal.journalDate = date;
        journal.journalType = Codes.JnlNormal;
        journal.description = "発注検収 " + order.orderNo + " " + order.title + " (" + (order.partnerName == null ? "" : order.partnerName) + ")";
        journal.status = Codes.JnlDraft;
        journal.sourceType = "PURCHASE_ORDER";
        journal.sourceId = order.purchaseOrderId;

        /*--- 借方 : 費用・資産 (科目 × 部門で集約。控除できない消費税は費用に算入) ---*/
        var groups = new LinkedHashMap<AccDept, List<PurchaseOrderLine>>();
        for (var l : order.lines) groups.computeIfAbsent(new AccDept(l.accountCode, l.deptCode), k -> new ArrayList<>()).add(l);
        var keys = new ArrayList<>(groups.keySet());
        keys.sort(Comparator.comparing(AccDept::accountCode, Comparator.nullsFirst(Comparator.<String>naturalOrder()))
                .thenComparing(AccDept::deptCode, Comparator.nullsFirst(Comparator.<String>naturalOrder())));

        for (var key : keys) {
            var g = groups.get(key);
            var amount = Dec.sum(g, PurchaseOrderLine::expenseCharge);
            if (amount.signum() == 0) continue;

            var jl = new JournalLine();
            jl.drCr = Codes.Debit;
            jl.accountCode = key.accountCode();
            jl.deptCode = key.deptCode();
            jl.partnerCode = order.partnerCode;
            jl.amount = amount;
            jl.taxCode = g.stream().map(l -> l.taxCode).distinct().count() == 1 ? g.get(0).taxCode : null;
            jl.taxAmount = Dec.sum(g, l -> l.deductibleTax);
            jl.description = shorten(String.join(" / ", g.stream().map(l -> l.itemName).distinct().toList()), 200);
            journal.lines.add(jl);
        }

        /*--- 借方 : 仮払消費税等 ---*/
        if (order.deductibleTax.signum() > 0) {
            var jl = new JournalLine();
            jl.drCr = Codes.Debit;
            jl.accountCode = accInputTax;
            jl.deptCode = Codes.DeptCommon;
            jl.amount = order.deductibleTax;
            jl.description = "発注 " + order.orderNo + " 消費税";
            journal.lines.add(jl);
        }

        /*--- 貸方 : 未払金 (取引先) ---*/
        var cr = new JournalLine();
        cr.drCr = Codes.Credit;
        cr.accountCode = accPayable;
        cr.deptCode = Codes.DeptCommon;
        cr.partnerCode = order.partnerCode;
        cr.amount = Dec.sum(journal.lines, l -> l.amount);
        cr.description = (order.partnerName == null ? "" : order.partnerName) + " 発注 " + order.orderNo;
        journal.lines.add(cr);

        return journal;
    }

    private record Paid(BigDecimal paid, String status) { }

    /**
     * 検収を取り消す。仕訳が転記済みなら赤伝を作成し、未払のままの債務は取り消す。
     * 支払済み・一部支払済みの債務がある場合は取り消せない。
     */
    public void cancelReceipt(User actor, int orderId, String reason) {
        requireBuyer(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("検収を取り消す理由を入力してください。");

        db.inTransaction(tx -> {
            var o = loadForUpdate(tx, orderId);

            if (!Codes.PoReceived.equals(o.status))
                throw new BusinessException("ステータスが「" + o.statusName() + "」の発注は検収取消できません。");

            if (o.payableId != null) {
                var payableId = o.payableId;
                var paid = Database.queryFirst(tx,
                        "SELECT PaidAmount, Status FROM dbo.t_payable WITH (UPDLOCK) WHERE PayableId = @Id;",
                        r -> new Paid(r.getDecimal(0), r.getString(1)), p("@Id", payableId));

                if (paid != null) {
                    if (paid.paid().signum() > 0)
                        throw new BusinessException("この発注の債務は既に支払われています。支払を取り消してから検収取消してください。");

                    Database.execute(tx,
                            "UPDATE dbo.t_payable SET Status = @Status WHERE PayableId = @Id;",
                            p("@Status", Codes.PayableCanceled), p("@Id", payableId));
                }
            }

            final Integer[] draftJournal = {null};
            if (o.journalId != null) {
                var journalId = o.journalId;
                var status = Database.queryFirst(tx,
                        "SELECT Status FROM dbo.t_journal WHERE JournalId = @Id;", r -> r.getString(0), p("@Id", journalId));

                if (Codes.JnlPosted.equals(status)) {
                    JournalService.reverseInternal(tx, actor, journalId, LocalDate.now(),
                            "発注 " + o.orderNo + " の検収取消 : " + reason.strip());
                } else if (Codes.JnlDraft.equals(status)) {
                    // C# 版はここで仕訳を消すが、伝票側の JournalId が外部キーで参照したままのため
                    // 削除が FK 違反になる。参照を外した後 (下の UPDATE の後) に消す。
                    draftJournal[0] = journalId;
                }
            }

            Database.execute(tx, """

                    UPDATE dbo.t_purchase_order
                    SET Status = @Status, ReceivedDate = NULL, ReceivedByUserId = NULL,
                        JournalId = NULL, PayableId = NULL,
                        ReceiptNote = LEFT(ISNULL(ReceiptNote + N' / ', N'') + @Reason, 300),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE PurchaseOrderId = @Id;""",
                    p("@Id", orderId), p("@Status", Codes.PoOrdered),
                    p("@Reason", "検収取消 : " + reason.strip()), p("@User", actor.userId));

            if (draftJournal[0] != null) {
                Database.execute(tx, "DELETE FROM dbo.t_journal_line WHERE JournalId = @Id;", p("@Id", draftJournal[0]));
                Database.execute(tx, "DELETE FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", draftJournal[0]));
            }

            AuditService.log(tx, actor, "ORDER_RECEIPT_CANCELED", "ORDER", Integer.toString(orderId),
                    o.orderNo + " の検収を取消 : " + reason.strip());
        });
    }

    /*================================================================
     * 取消・削除
     *==============================================================*/

    /** 発注そのものを取り消す (検収前のみ)。 */
    public void cancel(User actor, int orderId, String reason) {
        requireBuyer(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("取消理由を入力してください。");

        db.inTransaction(tx -> {
            var o = loadForUpdate(tx, orderId);

            if (Codes.PoReceived.equals(o.status))
                throw new BusinessException("検収済みの発注は取り消せません。先に検収取消を行ってください。");
            if (Codes.PoCanceled.equals(o.status))
                throw new BusinessException("この発注は既に取消済みです。");

            Database.execute(tx, """

                    UPDATE dbo.t_purchase_order
                    SET Status = @Status, Remarks = LEFT(ISNULL(Remarks + N' / ', N'') + @Reason, 500),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE PurchaseOrderId = @Id;""",
                    p("@Id", orderId), p("@Status", Codes.PoCanceled),
                    p("@Reason", "取消 : " + reason.strip()), p("@User", actor.userId));

            AuditService.log(tx, actor, "ORDER_CANCELED", "ORDER", Integer.toString(orderId),
                    o.orderNo + " を取消 : " + reason.strip());
        });
    }

    public void delete(User actor, int orderId) {
        db.inTransaction(tx -> {
            var o = loadForUpdate(tx, orderId);
            requireEditPermission(actor, o);

            if (!(Codes.PoDraft.equals(o.status) || Codes.PoCanceled.equals(o.status)))
                throw new BusinessException("ステータスが「" + o.statusName() + "」の発注は削除できません。");

            Database.execute(tx, "DELETE FROM dbo.t_purchase_order_line WHERE PurchaseOrderId = @Id;", p("@Id", orderId));
            Database.execute(tx, "DELETE FROM dbo.t_evidence WHERE SourceType = @T AND SourceId = @Id;",
                    p("@T", EvidenceSource.PurchaseOrder), p("@Id", orderId));
            Database.execute(tx, "DELETE FROM dbo.t_purchase_order WHERE PurchaseOrderId = @Id;", p("@Id", orderId));

            AuditService.log(tx, actor, "ORDER_DELETED", "ORDER", Integer.toString(orderId), o.orderNo);
        });
    }

    /*================================================================
     * 権限・ヘルパー
     *==============================================================*/

    /** 発注確定・検収・取消は購買を担う経理とシステム管理者のみ。 */
    private static void requireBuyer(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("発注の確定・検収を行う権限がありません。経理担当者に依頼してください。");
    }

    private static void requireEditPermission(User actor, PurchaseOrder o) {
        if (o.purchaseOrderId == 0) return;
        if (o.createdByUserId == actor.userId || actor.isAccountingStaff()) return;
        throw new BusinessException("他の利用者が作成した発注は編集できません。");
    }

    private static PurchaseOrder loadForUpdate(DbTx tx, int orderId) {
        var o = Database.queryFirst(tx, """

                SELECT PurchaseOrderId, OrderNo, RequestId, QuotationId, SalesQuotationId, Status, Amount, OrderDate,
                       JournalId, PayableId, CreatedByUserId
                FROM dbo.t_purchase_order WITH (UPDLOCK) WHERE PurchaseOrderId = @Id;""", r -> {
            var x = new PurchaseOrder();
            x.purchaseOrderId = r.getInt("PurchaseOrderId");
            x.orderNo = r.getString("OrderNo");
            x.requestId = r.getIntOrNull("RequestId");
            x.quotationId = r.getIntOrNull("QuotationId");
            x.salesQuotationId = r.getIntOrNull("SalesQuotationId");
            x.status = r.getString("Status");
            x.amount = r.getDecimal("Amount");
            x.orderDate = r.getDate("OrderDate");
            x.journalId = r.getIntOrNull("JournalId");
            x.payableId = r.getIntOrNull("PayableId");
            x.createdByUserId = r.getInt("CreatedByUserId");
            return x;
        }, p("@Id", orderId));
        if (o == null) throw new BusinessException("対象の発注が見つかりません。");
        return o;
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
