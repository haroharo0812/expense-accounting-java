package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.AcceptanceFilter;
import kikan.core.models.Codes;
import kikan.core.models.OrderAcceptance;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 発注書の発行と、注文請書の受領管理。
 *
 * EDI に対応できない外注先が相手でも、紙・メール・FAX で発注書を渡し、
 * 返ってきた請書を受け取った記録を残せるようにする。
 * 期限を過ぎても返ってこないものは、督促の一覧に出る。
 */
public final class OrderAcceptanceService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public OrderAcceptanceService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /** 請書の管理を始めていない発注 (C# のタプル (OrderId, OrderNo, PartnerName, Title, OrderDate, Amount))。 */
    public record PendingOrder(int orderId, String orderNo, String partnerName, String title, LocalDate orderDate, BigDecimal amount) { }

    private static final String Select = """

            SELECT a.AcceptanceId, a.PurchaseOrderId, o.OrderNo, o.PartnerCode, p.PartnerName,
                   o.Title AS OrderTitle, o.OrderDate, o.Amount AS OrderAmount,
                   a.SendMethod, a.SentDate, a.SentByUserId, a.Status, a.DueDate,
                   a.ReceivedDate, a.ReceivedByUserId, a.ReceiveMethod,
                   a.AcceptedAmount, a.AmountDiff, a.EvidenceId, a.ReminderCount, a.LastReminderAt,
                   a.Remarks, a.CreatedAt, a.CreatedByUserId, a.UpdatedAt, a.UpdatedByUserId, a.RowVer
            FROM dbo.t_order_acceptance a
            INNER JOIN dbo.t_purchase_order o ON o.PurchaseOrderId = a.PurchaseOrderId
            LEFT JOIN dbo.m_partner p ON p.PartnerCode = o.PartnerCode""";

    private static OrderAcceptance map(Row r) throws SQLException {
        var a = new OrderAcceptance();
        a.acceptanceId = r.getInt("AcceptanceId");
        a.purchaseOrderId = r.getInt("PurchaseOrderId");
        a.orderNo = r.getStringOrNull("OrderNo");
        a.partnerCode = r.getStringOrNull("PartnerCode");
        a.partnerName = r.getStringOrNull("PartnerName");
        a.orderTitle = r.getStringOrNull("OrderTitle");
        a.orderDate = r.getDateOrNull("OrderDate");
        a.orderAmount = r.getDecimal("OrderAmount");
        a.sendMethod = r.getString("SendMethod");
        a.sentDate = r.getDateOrNull("SentDate");
        a.sentByUserId = r.getIntOrNull("SentByUserId");
        a.status = r.getString("Status");
        a.dueDate = r.getDateOrNull("DueDate");
        a.receivedDate = r.getDateOrNull("ReceivedDate");
        a.receivedByUserId = r.getIntOrNull("ReceivedByUserId");
        a.receiveMethod = r.getStringOrNull("ReceiveMethod");
        a.acceptedAmount = r.getDecimal("AcceptedAmount");
        a.amountDiff = r.getDecimal("AmountDiff");
        a.evidenceId = r.getIntOrNull("EvidenceId");
        a.reminderCount = r.getInt("ReminderCount");
        a.lastReminderAt = r.getDateTimeOrNull("LastReminderAt");
        a.remarks = r.getStringOrNull("Remarks");
        a.createdAt = r.getDateTime("CreatedAt");
        a.createdByUserId = r.getInt("CreatedByUserId");
        a.updatedAt = r.getDateTime("UpdatedAt");
        a.updatedByUserId = r.getInt("UpdatedByUserId");
        a.rowVer = r.getBytes("RowVer");
        return a;
    }

    public List<OrderAcceptance> search(AcceptanceFilter f) {
        return db.query(Select + """

                WHERE (@Status IS NULL OR a.Status = @Status)
                  AND (@Partner IS NULL OR o.PartnerCode = @Partner)
                  AND (@From IS NULL OR o.OrderDate >= @From)
                  AND (@To IS NULL OR o.OrderDate <= @To)
                  AND (@OverdueOnly = 0 OR (a.Status = @Waiting AND a.DueDate IS NOT NULL AND a.DueDate < CAST(GETDATE() AS DATE)))
                ORDER BY
                  CASE WHEN a.Status = @Waiting AND a.DueDate < CAST(GETDATE() AS DATE) THEN 0 ELSE 1 END,
                  a.DueDate, a.AcceptanceId DESC;""", OrderAcceptanceService::map,
                p("@Status", f.status == null || f.status.isBlank() ? null : f.status),
                p("@Partner", f.partnerCode == null || f.partnerCode.isBlank() ? null : f.partnerCode),
                p("@From", f.from), p("@To", f.to),
                p("@OverdueOnly", f.overdueOnly), p("@Waiting", Codes.AccWaiting));
    }

    public OrderAcceptance get(int acceptanceId) {
        return db.queryFirst(Select + " WHERE a.AcceptanceId = @Id;", OrderAcceptanceService::map, p("@Id", acceptanceId));
    }

    public OrderAcceptance getByOrder(int purchaseOrderId) {
        return db.queryFirst(Select + " WHERE a.PurchaseOrderId = @Id;", OrderAcceptanceService::map, p("@Id", purchaseOrderId));
    }

    /** まだ請書の管理を始めていない、発注済みの発注。 */
    public List<PendingOrder> listOrdersWithoutAcceptance() {
        return db.query("""
                SELECT o.PurchaseOrderId, o.OrderNo, ISNULL(p.PartnerName, N'') AS PartnerName,
                       o.Title, o.OrderDate, o.Amount
                FROM dbo.t_purchase_order o
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = o.PartnerCode
                WHERE o.Status IN (N'ORDERED', N'RECEIVED')
                  AND NOT EXISTS (SELECT 1 FROM dbo.t_order_acceptance a WHERE a.PurchaseOrderId = o.PurchaseOrderId)
                ORDER BY o.OrderDate DESC;""",
                r -> new PendingOrder(r.getInt("PurchaseOrderId"),
                        r.getString("OrderNo"),
                        r.getString("PartnerName"),
                        r.getString("Title"),
                        r.getDate("OrderDate"),
                        r.getDecimal("Amount")));
    }

    /*================================================================
     * 発注書を出す
     *==============================================================*/

    public int issue(User actor, int purchaseOrderId, String sendMethod, LocalDate sentDate) {
        return issue(actor, purchaseOrderId, sendMethod, sentDate, null);
    }

    /**
     * 発注書を出したことを記録し、請書の受領待ちにする。
     * 返送期限は、発注日からの日数 (システム設定) で決める。
     */
    public int issue(User actor, int purchaseOrderId, String sendMethod, LocalDate sentDate, LocalDate dueDate) {
        record Order(String no, String status, BigDecimal amount, LocalDate orderDate) { }
        var order = db.queryFirst("""
                SELECT OrderNo, Status, Amount, OrderDate FROM dbo.t_purchase_order WHERE PurchaseOrderId = @Id;""",
                r -> new Order(r.getString("OrderNo"),
                        r.getString("Status"),
                        r.getDecimal("Amount"),
                        r.getDate("OrderDate")),
                p("@Id", purchaseOrderId));

        if (order == null || order.no() == null) throw new BusinessException("発注が見つかりません。");
        if (Codes.PoDraft.equals(order.status()))
            throw new BusinessException("発注が確定していません。先に発注を確定してください。");

        int days;
        try {
            days = Integer.parseInt(master.getConfig("ACCEPTANCE_DUE_DAYS", "14").strip());
        } catch (RuntimeException ex) {
            days = 14;
        }
        var due = dueDate != null ? dueDate : sentDate.plusDays(days);

        var existing = getByOrder(purchaseOrderId);
        if (existing != null) {
            db.execute("""
                    UPDATE dbo.t_order_acceptance
                    SET SendMethod = @Method, SentDate = @Sent, SentByUserId = @User, DueDate = @Due,
                        Status = CASE WHEN Status = @Received THEN Status ELSE @Waiting END,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE AcceptanceId = @Id;""",
                    p("@Id", existing.acceptanceId), p("@Method", sendMethod), p("@Sent", sentDate),
                    p("@Due", due), p("@User", actor.userId),
                    p("@Received", Codes.AccReceived), p("@Waiting", Codes.AccWaiting));

            audit.log(actor, "ACCEPTANCE_REISSUED", "ACCEPTANCE", String.valueOf(existing.acceptanceId),
                    order.no() + " 発注書を再発行 (" + Codes.sendMethodName(sendMethod) + ")");
            return existing.acceptanceId;
        }

        var id = Conv.toInt(db.scalar("""
                INSERT INTO dbo.t_order_acceptance
                 (PurchaseOrderId, SendMethod, SentDate, SentByUserId, Status, DueDate, CreatedByUserId, UpdatedByUserId)
                OUTPUT INSERTED.AcceptanceId
                VALUES (@Order, @Method, @Sent, @User, @Status, @Due, @User, @User);""",
                p("@Order", purchaseOrderId), p("@Method", sendMethod), p("@Sent", sentDate),
                p("@Status", Codes.AccWaiting), p("@Due", due), p("@User", actor.userId)));

        audit.log(actor, "ACCEPTANCE_ISSUED", "ACCEPTANCE", String.valueOf(id),
                order.no() + " 発注書を発行 (" + Codes.sendMethodName(sendMethod) + ") 請書期限 " + Fmt.d(due, "yyyy/MM/dd"));
        return id;
    }

    /*================================================================
     * 請書を受け取る
     *==============================================================*/

    public void receive(User actor, int acceptanceId, LocalDate receivedDate, String receiveMethod, BigDecimal acceptedAmount) {
        receive(actor, acceptanceId, receivedDate, receiveMethod, acceptedAmount, null, null);
    }

    public void receive(User actor, int acceptanceId, LocalDate receivedDate, String receiveMethod,
                        BigDecimal acceptedAmount, Integer evidenceId) {
        receive(actor, acceptanceId, receivedDate, receiveMethod, acceptedAmount, evidenceId, null);
    }

    /**
     * 請書を受領した記録を残す。
     * 請書の金額が発注額と違う場合は差額を残し、確認できるようにする。
     */
    public void receive(User actor, int acceptanceId, LocalDate receivedDate, String receiveMethod,
                        BigDecimal acceptedAmount, Integer evidenceId, String remarks) {
        var a = get(acceptanceId);
        if (a == null) throw new BusinessException("請書の記録が見つかりません。");
        if (Codes.AccReceived.equals(a.status)) throw new BusinessException("既に受領済みです。");
        if (a.sentDate != null && receivedDate.isBefore(a.sentDate))
            throw new BusinessException("受領日は発注書の送付日以降の日付にしてください。");

        var diff = acceptedAmount.subtract(a.orderAmount);

        db.execute("""
                UPDATE dbo.t_order_acceptance
                SET Status = @Status, ReceivedDate = @Date, ReceivedByUserId = @User, ReceiveMethod = @Method,
                    AcceptedAmount = @Amount, AmountDiff = @Diff, EvidenceId = @Evidence,
                    Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE AcceptanceId = @Id;""",
                p("@Id", acceptanceId), p("@Status", Codes.AccReceived), p("@Date", receivedDate),
                p("@User", actor.userId), p("@Method", receiveMethod), p("@Amount", acceptedAmount),
                p("@Diff", diff), p("@Evidence", evidenceId), p("@Remarks", remarks));

        audit.log(actor, "ACCEPTANCE_RECEIVED", "ACCEPTANCE", String.valueOf(acceptanceId),
                a.orderNo + " 請書を受領 " + Fmt.n0(acceptedAmount) + (diff.signum() == 0 ? "" : " (発注額との差 " + Fmt.n0(diff) + ")"));
    }

    /** 請書を差し戻す (金額違い・押印漏れなど)。 */
    public void reject(User actor, int acceptanceId, String reason) {
        if (reason == null || reason.isBlank()) throw new BusinessException("差戻しの理由を入力してください。");

        db.execute("""
                UPDATE dbo.t_order_acceptance
                SET Status = @Status, Remarks = ISNULL(Remarks + CHAR(13) + CHAR(10), N'') + @Reason,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE AcceptanceId = @Id;""",
                p("@Id", acceptanceId), p("@Status", Codes.AccRejected),
                p("@Reason", "[差戻] " + Fmt.d(LocalDate.now(), "yyyy/MM/dd") + " " + reason), p("@User", actor.userId));

        audit.log(actor, "ACCEPTANCE_REJECTED", "ACCEPTANCE", String.valueOf(acceptanceId), reason);
    }

    /** 請書を省略する (少額・継続取引など、社内の決まりで不要な場合)。 */
    public void waive(User actor, int acceptanceId, String reason) {
        db.execute("""
                UPDATE dbo.t_order_acceptance
                SET Status = @Status, Remarks = ISNULL(Remarks + CHAR(13) + CHAR(10), N'') + @Reason,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE AcceptanceId = @Id;""",
                p("@Id", acceptanceId), p("@Status", Codes.AccWaived),
                p("@Reason", "[省略] " + reason), p("@User", actor.userId));

        audit.log(actor, "ACCEPTANCE_WAIVED", "ACCEPTANCE", String.valueOf(acceptanceId), reason);
    }

    /** 督促した記録を残す。 */
    public void remind(User actor, int acceptanceId) {
        var a = get(acceptanceId);
        if (a == null) throw new BusinessException("請書の記録が見つかりません。");
        if (!Codes.AccWaiting.equals(a.status)) throw new BusinessException("受領待ちのものだけ督促できます。");

        db.execute("""
                UPDATE dbo.t_order_acceptance
                SET ReminderCount = ReminderCount + 1, LastReminderAt = SYSDATETIME(),
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE AcceptanceId = @Id;""", p("@Id", acceptanceId), p("@User", actor.userId));

        audit.log(actor, "ACCEPTANCE_REMINDED", "ACCEPTANCE", String.valueOf(acceptanceId),
                a.orderNo + " " + a.partnerName + " へ督促 (" + (a.reminderCount + 1) + " 回目)");
    }

    public void delete(User actor, int acceptanceId) {
        db.execute("DELETE FROM dbo.t_order_acceptance WHERE AcceptanceId = @Id;", p("@Id", acceptanceId));
        audit.log(actor, "ACCEPTANCE_DELETED", "ACCEPTANCE", String.valueOf(acceptanceId), "請書の記録を削除");
    }

    /*================================================================
     * 発注書の印刷
     *==============================================================*/

    /**
     * 発注書を印刷・PDF 化するための HTML を組み立てる。
     * EDI に対応できない相手に、そのまま渡せる形にする。
     */
    public String buildOrderSheetHtml(int purchaseOrderId) {
        record Order(String no, String title, LocalDate orderDate, LocalDate deliveryDate, String deliveryPlace,
                     String paymentTerms, BigDecimal amount, BigDecimal taxAmount, BigDecimal netAmount,
                     String remarks, String partnerName, String deptName) { }
        var order = db.queryFirst("""
                SELECT o.OrderNo, o.Title, o.OrderDate, o.DeliveryDate, o.DeliveryPlace, o.PaymentTerms,
                       o.Amount, o.TaxAmount, o.NetAmount, o.Remarks,
                       o.PartnerCode, ISNULL(p.PartnerName, N'') AS PartnerName,
                       ISNULL(d.DeptName, N'') AS DeptName
                FROM dbo.t_purchase_order o
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = o.PartnerCode
                LEFT JOIN dbo.m_department d ON d.DeptCode = o.DeptCode
                WHERE o.PurchaseOrderId = @Id;""",
                r -> new Order(
                        r.getString("OrderNo"),
                        r.getString("Title"),
                        r.getDate("OrderDate"),
                        r.getDateOrNull("DeliveryDate"),
                        r.getStringOrNull("DeliveryPlace"),
                        r.getStringOrNull("PaymentTerms"),
                        r.getDecimal("Amount"),
                        r.getDecimal("TaxAmount"),
                        r.getDecimal("NetAmount"),
                        r.getStringOrNull("Remarks"),
                        r.getString("PartnerName"),
                        r.getString("DeptName")), p("@Id", purchaseOrderId));

        if (order == null) throw new BusinessException("発注が見つかりません。");

        record Line(int no, String name, String spec, BigDecimal qty, String unit, BigDecimal price, BigDecimal amount) { }
        var lines = db.query("""
                SELECT [LineNo], ItemName, Spec, Quantity, UnitName, UnitPrice, Amount
                FROM dbo.t_purchase_order_line WHERE PurchaseOrderId = @Id ORDER BY [LineNo];""",
                r -> new Line(
                        r.getInt("LineNo"),
                        r.getString("ItemName"),
                        r.getStringOrNull("Spec"),
                        r.getDecimal("Quantity"),
                        r.getStringOrNull("UnitName"),
                        r.getDecimal("UnitPrice"),
                        r.getDecimal("Amount")), p("@Id", purchaseOrderId));

        var company = master.getConfig(Codes.CfgCompanyName, "");
        var sb = new StringBuilder();

        sb.append("""
<!DOCTYPE html><html lang="ja"><head><meta charset="UTF-8"><title>注文書</title>
<style>
 @page { size: A4; margin: 18mm 16mm; }
 body { font-family: "Yu Gothic", "Meiryo", sans-serif; font-size: 11pt; color:#111; }
 h1 { text-align:center; font-size:20pt; letter-spacing:.6em; margin:0 0 6mm; }
 .head { display:flex; justify-content:space-between; margin-bottom:6mm; }
 .to { font-size:13pt; border-bottom:1px solid #111; padding-bottom:2mm; min-width:70mm; }
 .from { text-align:right; font-size:10pt; line-height:1.7; }
 table { width:100%; border-collapse:collapse; margin:4mm 0; }
 th,td { border:1px solid #444; padding:2mm 3mm; }
 th { background:#eee; text-align:center; }
 td.num { text-align:right; }
 .total { font-size:14pt; font-weight:bold; }
 .terms th { width:28mm; text-align:left; background:#f7f7f7; }
 .sign { margin-top:10mm; border:1px solid #444; padding:4mm; }
 .sign .box { display:inline-block; width:34mm; height:22mm; border:1px solid #888; margin-left:4mm; }
 .note { font-size:9pt; color:#555; margin-top:3mm; }
</style></head><body>""");

        sb.append("<h1>注文書</h1>");
        sb.append("<div class=\"head\">");
        sb.append("<div class=\"to\">").append(esc(order.partnerName())).append(" 御中</div>");
        sb.append("<div class=\"from\">");
        sb.append("注文番号 : ").append(esc(order.no())).append("<br>");
        sb.append("注文日 : ").append(Fmt.d(order.orderDate(), "yyyy年M月d日")).append("<br>");
        sb.append(esc(company)).append("<br>").append(esc(order.deptName()));
        sb.append("</div></div>");

        sb.append("<p>下記のとおり注文いたします。</p>");
        sb.append("<p><b>件名 : ").append(esc(order.title())).append("</b></p>");

        sb.append("<table><thead><tr><th style=\"width:10mm\">No</th><th>品名</th><th>規格</th>"
                + "<th style=\"width:18mm\">数量</th><th style=\"width:14mm\">単位</th>"
                + "<th style=\"width:26mm\">単価</th><th style=\"width:30mm\">金額</th></tr></thead><tbody>");

        for (var l : lines) {
            sb.append("<tr><td class=\"num\">").append(l.no()).append("</td><td>").append(esc(l.name()))
                    .append("</td><td>").append(esc(l.spec() == null ? "" : l.spec())).append("</td>")
                    .append("<td class=\"num\">").append(Fmt.n2(l.qty())).append("</td><td>")
                    .append(esc(l.unit() == null ? "" : l.unit())).append("</td>")
                    .append("<td class=\"num\">").append(Fmt.n0(l.price())).append("</td><td class=\"num\">")
                    .append(Fmt.n0(l.amount())).append("</td></tr>");
        }

        sb.append("<tr><td colspan=\"6\" style=\"text-align:right\">税抜金額</td>"
                + "<td class=\"num\">").append(Fmt.n0(order.netAmount())).append("</td></tr>");
        sb.append("<tr><td colspan=\"6\" style=\"text-align:right\">消費税</td>"
                + "<td class=\"num\">").append(Fmt.n0(order.taxAmount())).append("</td></tr>");
        sb.append("<tr class=\"total\"><td colspan=\"6\" style=\"text-align:right\">合計金額 (税込)</td>"
                + "<td class=\"num\">").append(Fmt.n0(order.amount())).append("</td></tr>");
        sb.append("</tbody></table>");

        sb.append("<table class=\"terms\">");
        sb.append("<tr><th>納期</th><td>")
                .append(order.deliveryDate() != null ? Fmt.d(order.deliveryDate(), "yyyy年M月d日") : "別途協議")
                .append("</td></tr>");
        sb.append("<tr><th>納入場所</th><td>").append(esc(order.deliveryPlace() == null ? "貴社指定場所" : order.deliveryPlace())).append("</td></tr>");
        sb.append("<tr><th>支払条件</th><td>").append(esc(order.paymentTerms() == null ? "月末締め翌月末払い" : order.paymentTerms())).append("</td></tr>");
        if (order.remarks() != null && !order.remarks().isBlank())
            sb.append("<tr><th>備考</th><td>").append(esc(order.remarks())).append("</td></tr>");
        sb.append("</table>");

        sb.append("<div class=\"sign\">");
        sb.append("<b>注文請書</b>　上記のとおり注文をお請けいたします。");
        sb.append("<div style=\"margin-top:4mm\">");
        sb.append("受注日 : 　　　年　　月　　日　　貴社名 : ＿＿＿＿＿＿＿＿＿＿＿＿＿＿＿＿　");
        sb.append("<span class=\"box\"></span></div>");
        sb.append("</div>");

        sb.append("<p class=\"note\">この用紙の下段に押印のうえ、1 部をご返送ください。"
                + "EDI をご利用いただける場合は、電子データでの受発注も承ります。</p>");

        sb.append("</body></html>");
        return sb.toString();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /*================================================================
     * 督促
     *==============================================================*/

    /** 返送期限を過ぎている請書の件数。ダッシュボードに出す。 */
    public int countOverdue() {
        return Conv.toInt(db.scalar("""
                SELECT COUNT(*) FROM dbo.t_order_acceptance
                WHERE Status = @Waiting AND DueDate IS NOT NULL AND DueDate < CAST(GETDATE() AS DATE);""",
                p("@Waiting", Codes.AccWaiting)));
    }
}
