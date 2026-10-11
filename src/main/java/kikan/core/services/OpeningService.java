package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.OpeningAccountLine;
import kikan.core.models.OpeningBatch;
import kikan.core.models.OpeningCheckResult;
import kikan.core.models.OpeningCheckRow;
import kikan.core.models.OpeningDetail;
import kikan.core.models.OpeningLotLine;
import kikan.core.models.OpeningNoteLine;
import kikan.core.models.OpeningPartnerLine;
import kikan.core.models.OpeningProjectLine;
import kikan.core.models.OpeningStockLine;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;

import static kikan.core.data.Database.p;

/**
 * 導入開始前の残高登録。
 *
 * 前のシステムから移ってくるときに、使い始める日の朝の残高を入れる。
 *
 *   科目 × 部門の残高 ── 補助明細 ┬ 売掛金 (取引先別)
 *                                  ├ 買掛金 (取引先別)
 *                                  ├ 在庫   (品目別)
 *                                  ├ 手形・でんさい (証書別)
 *                                  ├ 工事   (実行予算・累計原価・出来高)
 *                                  └ 製造ロット (材料費・労務費・経費)
 *
 * 確定すると
 *   ・科目 × 部門の残高を t_opening_balance へ入れる (試算表がここを読む)
 *   ・在庫の明細を t_inventory / t_store_stock へ反映する
 * 確定する前に、補助明細の合計と科目残高が合っているかを検算する。
 */
public final class OpeningService {
    private final Database db;
    private final AuditService audit;

    public OpeningService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * 設定
     *==============================================================*/

    private String config(String key, String fallback) {
        var v = db.queryFirst("SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @Key;",
                r -> r.getStringOrNull(0), p("@Key", key));
        return v != null && !v.isEmpty() ? v : fallback;
    }

    /** 科目残高と補助明細の差として許す金額。 */
    public BigDecimal tolerance() {
        try {
            return new BigDecimal(config(Codes.CfgOpeningTolerance, "0").strip().replace(",", "")).abs();
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /** 合わないときに確定を止めるか。 */
    public boolean strict() {
        return "1".equals(config(Codes.CfgOpeningStrict, "1"));
    }

    /*================================================================
     * 登録のまとまり
     *==============================================================*/

    private static final String BatchSelect = """

            SELECT b.OpeningId, b.OpeningNo, b.Title, b.FiscalYear, b.OpeningDate, b.Status,
                   b.FixedAt, uf.UserName AS FixedByName, b.Remarks, b.CreatedAt, uc.UserName AS CreatedByName
            FROM dbo.t_opening_batch b
            LEFT JOIN dbo.m_user uf ON uf.UserId = b.FixedByUserId
            LEFT JOIN dbo.m_user uc ON uc.UserId = b.CreatedByUserId""";

    private static OpeningBatch mapBatch(Row r) throws SQLException {
        var b = new OpeningBatch();
        b.openingId = r.getInt("OpeningId");
        b.openingNo = r.getString("OpeningNo");
        b.title = r.getString("Title");
        b.fiscalYear = r.getInt("FiscalYear");
        b.openingDate = r.getDate("OpeningDate");
        b.status = r.getString("Status");
        b.fixedAt = r.getDateTimeOrNull("FixedAt");
        b.fixedByName = r.getStringOrNull("FixedByName");
        b.remarks = r.getStringOrNull("Remarks");
        b.createdAt = r.getDateTime("CreatedAt");
        b.createdByName = r.getStringOrNull("CreatedByName");
        return b;
    }

    public List<OpeningBatch> listBatches() {
        return db.query(BatchSelect + """

                ORDER BY b.FiscalYear DESC, b.OpeningId DESC;""", OpeningService::mapBatch);
    }

    public OpeningBatch getBatch(int openingId) {
        return db.queryFirst(BatchSelect + " WHERE b.OpeningId = @Id;", OpeningService::mapBatch, p("@Id", openingId));
    }

    public int createBatch(User actor, int fiscalYear, LocalDate openingDate, String title, String remarks) {
        if (!(Codes.RoleAccounting.equals(actor.roleCode) || Codes.RoleAdmin.equals(actor.roleCode)))
            throw new BusinessException("導入残高を登録できるのは経理またはシステム管理者です。");
        if (title == null || title.isBlank()) throw new BusinessException("名称を入力してください。");
        if (fiscalYear < 1900 || fiscalYear > 2999) throw new BusinessException("年度を正しく入力してください。");

        var fixedCount = Conv.toInt(db.scalar("""

                SELECT COUNT(*) FROM dbo.t_opening_batch WHERE FiscalYear = @Year AND Status = @Fixed;""",
                p("@Year", fiscalYear), p("@Fixed", Codes.OpeningFixed)));

        // 同じ年度で確定したものが 2 つあると、どちらが期首残高か決まらない
        if (fixedCount > 0)
            throw new BusinessException(fiscalYear + " 年度の導入残高は既に確定しています。");

        return db.inTransaction(tx -> {
            var no = NumberGenerator.nextByPrefix(tx, "OPN", openingDate);
            var id = Conv.toInt(Database.scalar(tx, """

                    INSERT INTO dbo.t_opening_batch
                     (OpeningNo, Title, FiscalYear, OpeningDate, Status, Remarks, CreatedByUserId)
                    OUTPUT INSERTED.OpeningId
                    VALUES (@No, @Title, @Year, @Date, @Status, @Remarks, @User);""",
                    p("@No", no), p("@Title", title.strip()), p("@Year", fiscalYear),
                    p("@Date", openingDate), p("@Status", Codes.OpeningDraft),
                    p("@Remarks", remarks), p("@User", actor.userId)));

            AuditService.log(tx, actor, "OPENING_CREATED", "OPENING", Integer.toString(id),
                    no + " " + title + " (" + fiscalYear + " 年度 / 基準日 " + Fmt.d(openingDate, "yyyy-MM-dd") + ")");
            return id;
        });
    }

    public void updateBatch(User actor, OpeningBatch b) {
        var current = getBatch(b.openingId);
        if (current == null) throw new BusinessException("導入残高が見つかりません。");
        if (!current.isEditable()) throw new BusinessException("確定した導入残高は変更できません。");

        db.execute("""

                UPDATE dbo.t_opening_batch
                SET Title = @Title, OpeningDate = @Date, Remarks = @Remarks, UpdatedAt = SYSDATETIME()
                WHERE OpeningId = @Id;""",
                p("@Id", b.openingId), p("@Title", b.title.strip()),
                p("@Date", b.openingDate), p("@Remarks", b.remarks));

        audit.log(actor, "OPENING_UPDATED", "OPENING", Integer.toString(b.openingId), b.title);
    }

    public void deleteBatch(User actor, int openingId) {
        var b = getBatch(openingId);
        if (b == null) throw new BusinessException("導入残高が見つかりません。");
        if (!b.isEditable()) throw new BusinessException("確定した導入残高は削除できません。");

        // 明細は外部キーの ON DELETE CASCADE で一緒に消える
        db.execute("DELETE FROM dbo.t_opening_batch WHERE OpeningId = @Id;", p("@Id", openingId));
        audit.log(actor, "OPENING_DELETED", "OPENING", Integer.toString(openingId), b.openingNo);
    }

    private OpeningBatch requireEditable(int openingId) {
        var b = getBatch(openingId);
        if (b == null) throw new BusinessException("導入残高が見つかりません。");
        if (!b.isEditable()) throw new BusinessException("確定した導入残高は変更できません。");
        return b;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nameOr(String name, String code) {
        return name != null ? name : code;
    }

    /*================================================================
     * 科目 × 部門の残高
     *==============================================================*/

    public List<OpeningAccountLine> listAccounts(int openingId) {
        return db.query("""

                SELECT l.LineId, l.OpeningId, l.[LineNo], l.AccountCode, a.AccountName,
                       l.DeptCode, d.DeptName, l.DebitAmount, l.CreditAmount, l.Remarks
                FROM dbo.t_opening_account l
                LEFT JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
                LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
                WHERE l.OpeningId = @Id
                ORDER BY l.AccountCode, l.DeptCode;""",
                r -> {
                    var x = new OpeningAccountLine();
                    x.lineId = r.getInt("LineId");
                    x.openingId = r.getInt("OpeningId");
                    x.lineNo = r.getInt("LineNo");
                    x.accountCode = r.getString("AccountCode");
                    x.accountName = r.getStringOrNull("AccountName");
                    x.deptCode = r.getString("DeptCode");
                    x.deptName = r.getStringOrNull("DeptName");
                    x.debitAmount = r.getDecimal("DebitAmount");
                    x.creditAmount = r.getDecimal("CreditAmount");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", openingId));
    }

    /** 科目残高をまとめて置き換える。 */
    public void saveAccounts(User actor, int openingId, List<OpeningAccountLine> lines) {
        requireEditable(openingId);
        var list = new ArrayList<>(lines);

        for (var l : list) {
            if (blank(l.accountCode)) throw new BusinessException("科目を選んでいない行があります。");
            if (blank(l.deptCode)) throw new BusinessException("部門を選んでいない行があります。");
            if (l.debitAmount.signum() < 0 || l.creditAmount.signum() < 0) throw new BusinessException("金額に負の値は入力できません。");
            if (l.debitAmount.signum() != 0 && l.creditAmount.signum() != 0)
                throw new BusinessException(
                        nameOr(l.accountName, l.accountCode) + " : 借方と貸方の両方には入力できません。どちらか一方にしてください。");
        }

        // 同じ科目 × 部門が 2 行あると、どちらが正しいか決まらない
        var duplicated = duplicates(list, l -> l.accountCode + "/" + l.deptCode);
        if (!duplicated.isEmpty())
            throw new BusinessException("同じ科目と部門の行が重複しています : " + String.join(", ", duplicated));

        replaceLines(actor, openingId, "dbo.t_opening_account", list.size(), tx -> {
            var no = 0;
            for (var l : list) {
                no++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_opening_account
                         (OpeningId, [LineNo], AccountCode, DeptCode, DebitAmount, CreditAmount, Remarks)
                        VALUES (@Id, @No, @Account, @Dept, @Dr, @Cr, @Remarks);""",
                        p("@Id", openingId), p("@No", no), p("@Account", l.accountCode), p("@Dept", l.deptCode),
                        p("@Dr", l.debitAmount), p("@Cr", l.creditAmount), p("@Remarks", l.remarks));
            }
        }, "OPENING_ACCOUNTS_SAVED");
    }

    /** 2 件以上ある鍵 (C# の GroupBy(...).Where(g => g.Count() > 1).Select(g => g.Key))。出てきた順。 */
    private static <T> List<String> duplicates(List<T> list, Function<T, String> key) {
        var counts = new LinkedHashMap<String, Integer>();
        for (var x : list) counts.merge(key.apply(x), 1, Integer::sum);
        var result = new ArrayList<String>();
        for (var e : counts.entrySet()) if (e.getValue() > 1) result.add(e.getKey());
        return result;
    }

    /*================================================================
     * 売掛金 / 買掛金
     *==============================================================*/

    public List<OpeningPartnerLine> listReceivables(int openingId) {
        return listPartner(openingId, Codes.OpeningAr);
    }

    public List<OpeningPartnerLine> listPayables(int openingId) {
        return listPartner(openingId, Codes.OpeningAp);
    }

    private List<OpeningPartnerLine> listPartner(int openingId, String section) {
        var isAr = Codes.OpeningAr.equals(section);
        var table = isAr ? "dbo.t_opening_ar" : "dbo.t_opening_ap";
        var docNo = isAr ? "InvoiceNo" : "BillNo";
        var docDate = isAr ? "InvoiceDate" : "BillDate";

        return db.query("\n"
                + "SELECT l.LineId, l.OpeningId, l.[LineNo], l.PartnerCode, p.PartnerName,\n"
                + "       l." + docNo + " AS DocumentNo, l." + docDate + " AS DocumentDate, l.DueDate,\n"
                + "       l.AccountCode, a.AccountName, l.DeptCode, d.DeptName, l.Amount, l.Remarks\n"
                + "FROM " + table + " l\n"
                + "LEFT JOIN dbo.m_partner p ON p.PartnerCode = l.PartnerCode\n"
                + "LEFT JOIN dbo.m_account a ON a.AccountCode = l.AccountCode\n"
                + "LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode\n"
                + "WHERE l.OpeningId = @Id\n"
                + "ORDER BY l.[LineNo];",
                r -> {
                    var x = new OpeningPartnerLine();
                    x.lineId = r.getInt("LineId");
                    x.openingId = r.getInt("OpeningId");
                    x.lineNo = r.getInt("LineNo");
                    x.section = section;
                    x.partnerCode = r.getString("PartnerCode");
                    x.partnerName = r.getStringOrNull("PartnerName");
                    x.documentNo = r.getStringOrNull("DocumentNo");
                    x.documentDate = r.getDateOrNull("DocumentDate");
                    x.dueDate = r.getDateOrNull("DueDate");
                    x.accountCode = r.getString("AccountCode");
                    x.accountName = r.getStringOrNull("AccountName");
                    x.deptCode = r.getString("DeptCode");
                    x.deptName = r.getStringOrNull("DeptName");
                    x.amount = r.getDecimal("Amount");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", openingId));
    }

    public void savePartnerLines(User actor, int openingId, String section, List<OpeningPartnerLine> lines) {
        requireEditable(openingId);
        var list = new ArrayList<>(lines);
        var isAr = Codes.OpeningAr.equals(section);
        var table = isAr ? "dbo.t_opening_ar" : "dbo.t_opening_ap";
        var docNo = isAr ? "InvoiceNo" : "BillNo";
        var docDate = isAr ? "InvoiceDate" : "BillDate";

        for (var l : list) {
            if (blank(l.partnerCode)) throw new BusinessException("取引先を選んでいない行があります。");
            if (blank(l.accountCode)) throw new BusinessException("科目を選んでいない行があります。");
            if (blank(l.deptCode)) throw new BusinessException("部門を選んでいない行があります。");
            if (l.amount.signum() <= 0)
                throw new BusinessException(nameOr(l.partnerName, l.partnerCode) + " : 金額は 0 より大きい値にしてください。");
        }

        replaceLines(actor, openingId, table, list.size(), tx -> {
            var no = 0;
            for (var l : list) {
                no++;
                Database.execute(tx, "\n"
                        + "INSERT INTO " + table + "\n"
                        + " (OpeningId, [LineNo], PartnerCode, " + docNo + ", " + docDate + ", DueDate, AccountCode, DeptCode, Amount, Remarks)\n"
                        + "VALUES (@Id, @No, @Partner, @DocNo, @DocDate, @Due, @Account, @Dept, @Amount, @Remarks);",
                        p("@Id", openingId), p("@No", no), p("@Partner", l.partnerCode),
                        p("@DocNo", l.documentNo), p("@DocDate", l.documentDate), p("@Due", l.dueDate),
                        p("@Account", l.accountCode), p("@Dept", l.deptCode),
                        p("@Amount", l.amount), p("@Remarks", l.remarks));
            }
        }, isAr ? "OPENING_AR_SAVED" : "OPENING_AP_SAVED");
    }

    /*================================================================
     * 在庫
     *==============================================================*/

    public List<OpeningStockLine> listStocks(int openingId) {
        return db.query("""

                SELECT l.LineId, l.OpeningId, l.[LineNo], l.ProductCode, p.ProductName, l.StockState,
                       l.StoreCode, s.StoreName, l.Quantity, l.UnitCost, l.Amount,
                       l.AccountCode, a.AccountName, l.DeptCode, d.DeptName, l.Remarks
                FROM dbo.t_opening_stock l
                LEFT JOIN dbo.m_product p ON p.ProductCode = l.ProductCode
                LEFT JOIN dbo.m_store s ON s.StoreCode = l.StoreCode
                LEFT JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
                LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
                WHERE l.OpeningId = @Id
                ORDER BY l.[LineNo];""",
                r -> {
                    var x = new OpeningStockLine();
                    x.lineId = r.getInt("LineId");
                    x.openingId = r.getInt("OpeningId");
                    x.lineNo = r.getInt("LineNo");
                    x.productCode = r.getString("ProductCode");
                    x.productName = r.getStringOrNull("ProductName");
                    x.stockState = r.getString("StockState");
                    x.storeCode = r.getStringOrNull("StoreCode");
                    x.storeName = r.getStringOrNull("StoreName");
                    x.quantity = r.getDecimal("Quantity");
                    x.unitCost = r.getDecimal("UnitCost");
                    x.amount = r.getDecimal("Amount");
                    x.accountCode = r.getString("AccountCode");
                    x.accountName = r.getStringOrNull("AccountName");
                    x.deptCode = r.getString("DeptCode");
                    x.deptName = r.getStringOrNull("DeptName");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", openingId));
    }

    public void saveStocks(User actor, int openingId, List<OpeningStockLine> lines) {
        requireEditable(openingId);
        var list = new ArrayList<>(lines);

        for (var l : list) {
            if (blank(l.productCode)) throw new BusinessException("品目を選んでいない行があります。");
            if (blank(l.deptCode)) throw new BusinessException("部門を選んでいない行があります。");
            if (l.quantity.signum() <= 0)
                throw new BusinessException(nameOr(l.productName, l.productCode) + " : 数量は 0 より大きい値にしてください。");
            if (l.unitCost.signum() < 0)
                throw new BusinessException(nameOr(l.productName, l.productCode) + " : 単価に負の値は入力できません。");

            // 金額を入れていなければ数量 × 単価で埋める。
            // 入れてあるなら、そちらを優先する (端数処理が前のシステムと違うことがある)
            if (l.amount.signum() == 0) l.amount = l.calculatedAmount();
        }

        replaceLines(actor, openingId, "dbo.t_opening_stock", list.size(), tx -> {
            var no = 0;
            for (var l : list) {
                no++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_opening_stock
                         (OpeningId, [LineNo], ProductCode, StockState, StoreCode, Quantity, UnitCost, Amount,
                          AccountCode, DeptCode, Remarks)
                        VALUES (@Id, @No, @Product, @State, @Store, @Qty, @Cost, @Amount, @Account, @Dept, @Remarks);""",
                        p("@Id", openingId), p("@No", no), p("@Product", l.productCode),
                        p("@State", l.stockState),
                        p("@Store", blank(l.storeCode) ? null : l.storeCode),
                        p("@Qty", l.quantity), p("@Cost", l.unitCost), p("@Amount", l.amount),
                        p("@Account", l.accountCode), p("@Dept", l.deptCode), p("@Remarks", l.remarks));
            }
        }, "OPENING_STOCK_SAVED");
    }

    /*================================================================
     * 手形・でんさい
     *==============================================================*/

    public List<OpeningNoteLine> listNotes(int openingId) {
        return db.query("""

                SELECT l.LineId, l.OpeningId, l.[LineNo], l.NoteDirection, l.NoteType, l.NoteNo,
                       l.PartnerCode, p.PartnerName, l.IssueDate, l.DueDate, l.BankName,
                       l.AccountCode, a.AccountName, l.DeptCode, d.DeptName, l.Amount, l.Remarks
                FROM dbo.t_opening_note l
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = l.PartnerCode
                LEFT JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
                LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
                WHERE l.OpeningId = @Id
                ORDER BY l.DueDate, l.[LineNo];""",
                r -> {
                    var x = new OpeningNoteLine();
                    x.lineId = r.getInt("LineId");
                    x.openingId = r.getInt("OpeningId");
                    x.lineNo = r.getInt("LineNo");
                    x.noteDirection = r.getString("NoteDirection");
                    x.noteType = r.getString("NoteType");
                    x.noteNo = r.getString("NoteNo");
                    x.partnerCode = r.getString("PartnerCode");
                    x.partnerName = r.getStringOrNull("PartnerName");
                    x.issueDate = r.getDateOrNull("IssueDate");
                    x.dueDate = r.getDate("DueDate");
                    x.bankName = r.getStringOrNull("BankName");
                    x.accountCode = r.getString("AccountCode");
                    x.accountName = r.getStringOrNull("AccountName");
                    x.deptCode = r.getString("DeptCode");
                    x.deptName = r.getStringOrNull("DeptName");
                    x.amount = r.getDecimal("Amount");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", openingId));
    }

    public void saveNotes(User actor, int openingId, List<OpeningNoteLine> lines) {
        var batch = requireEditable(openingId);
        var list = new ArrayList<>(lines);

        for (var l : list) {
            if (blank(l.noteNo)) throw new BusinessException("証書番号を入力していない行があります。");
            if (blank(l.partnerCode)) throw new BusinessException("取引先を選んでいない行があります。");
            if (blank(l.deptCode)) throw new BusinessException("部門を選んでいない行があります。");
            if (l.amount.signum() <= 0) throw new BusinessException(l.noteNo + " : 金額は 0 より大きい値にしてください。");

            // 期日が基準日より前の手形は、もう決済されているはず。
            // 残っているなら不渡りなので、そのまま入れさせず気づかせる
            if (l.dueDate.isBefore(batch.openingDate))
                throw new BusinessException(
                        l.noteNo + " : 期日 " + Fmt.d(l.dueDate, "yyyy-MM-dd") + " が基準日 " + Fmt.d(batch.openingDate, "yyyy-MM-dd") + " より前です。"
                        + "決済済みなら残高に含めず、不渡りなら不渡手形の科目で登録してください。");
        }

        // C# は (NoteDirection, NoteNo) で束ね、NoteNo を並べる
        var groups = new LinkedHashMap<List<String>, Integer>();
        for (var l : list) groups.merge(java.util.Arrays.asList(l.noteDirection, l.noteNo), 1, Integer::sum);
        var duplicated = new ArrayList<String>();
        for (var e : groups.entrySet()) if (e.getValue() > 1) duplicated.add(e.getKey().get(1));
        if (!duplicated.isEmpty())
            throw new BusinessException("同じ証書番号の行が重複しています : " + String.join(", ", duplicated));

        replaceLines(actor, openingId, "dbo.t_opening_note", list.size(), tx -> {
            var no = 0;
            for (var l : list) {
                no++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_opening_note
                         (OpeningId, [LineNo], NoteDirection, NoteType, NoteNo, PartnerCode, IssueDate, DueDate,
                          BankName, AccountCode, DeptCode, Amount, Remarks)
                        VALUES (@Id, @No, @Dir, @Type, @NoteNo, @Partner, @Issue, @Due, @Bank, @Account, @Dept, @Amount, @Remarks);""",
                        p("@Id", openingId), p("@No", no), p("@Dir", l.noteDirection), p("@Type", l.noteType),
                        p("@NoteNo", l.noteNo.strip()), p("@Partner", l.partnerCode),
                        p("@Issue", l.issueDate), p("@Due", l.dueDate), p("@Bank", l.bankName),
                        p("@Account", l.accountCode), p("@Dept", l.deptCode),
                        p("@Amount", l.amount), p("@Remarks", l.remarks));
            }
        }, "OPENING_NOTE_SAVED");
    }

    /*================================================================
     * 進行中の工事
     *==============================================================*/

    public List<OpeningProjectLine> listProjects(int openingId) {
        return db.query("""

                SELECT l.LineId, l.OpeningId, l.[LineNo], l.ProjectCode, l.ProjectName,
                       l.PartnerCode, p.PartnerName, l.ConstTypeCode, c.ConstTypeName,
                       l.StartDate, l.EndDate, l.ContractAmount, l.BudgetAmount, l.CostToDate,
                       l.ProgressAmount, l.BilledAmount, l.AccountCode, l.DeptCode, d.DeptName, l.Remarks
                FROM dbo.t_opening_project l
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = l.PartnerCode
                LEFT JOIN dbo.m_construction_type c ON c.ConstTypeCode = l.ConstTypeCode
                LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
                WHERE l.OpeningId = @Id
                ORDER BY l.[LineNo];""",
                r -> {
                    var x = new OpeningProjectLine();
                    x.lineId = r.getInt("LineId");
                    x.openingId = r.getInt("OpeningId");
                    x.lineNo = r.getInt("LineNo");
                    x.projectCode = r.getString("ProjectCode");
                    x.projectName = r.getString("ProjectName");
                    x.partnerCode = r.getStringOrNull("PartnerCode");
                    x.partnerName = r.getStringOrNull("PartnerName");
                    x.constTypeCode = r.getStringOrNull("ConstTypeCode");
                    x.constTypeName = r.getStringOrNull("ConstTypeName");
                    x.startDate = r.getDateOrNull("StartDate");
                    x.endDate = r.getDateOrNull("EndDate");
                    x.contractAmount = r.getDecimal("ContractAmount");
                    x.budgetAmount = r.getDecimal("BudgetAmount");
                    x.costToDate = r.getDecimal("CostToDate");
                    x.progressAmount = r.getDecimal("ProgressAmount");
                    x.billedAmount = r.getDecimal("BilledAmount");
                    x.accountCode = r.getString("AccountCode");
                    x.deptCode = r.getString("DeptCode");
                    x.deptName = r.getStringOrNull("DeptName");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", openingId));
    }

    public void saveProjects(User actor, int openingId, List<OpeningProjectLine> lines) {
        requireEditable(openingId);
        var list = new ArrayList<>(lines);

        for (var l : list) {
            if (blank(l.projectCode)) throw new BusinessException("工事コードを入力していない行があります。");
            if (blank(l.projectName)) throw new BusinessException(l.projectCode + " : 工事名を入力してください。");
            if (blank(l.deptCode)) throw new BusinessException(l.projectCode + " : 部門を選んでください。");
            if (l.contractAmount.signum() < 0 || l.budgetAmount.signum() < 0 || l.costToDate.signum() < 0
                    || l.progressAmount.signum() < 0 || l.billedAmount.signum() < 0)
                throw new BusinessException(l.projectCode + " : 金額に負の値は入力できません。");

            // 請求した額が出来高を超えているのは前受。
            // ここで気づかせないと、移行後の売掛金が過大になる
            if (l.billedAmount.compareTo(l.progressAmount) > 0)
                throw new BusinessException(
                        l.projectCode + " : 請求済額 " + Fmt.n0(l.billedAmount) + " が出来高 " + Fmt.n0(l.progressAmount) + " を超えています。"
                        + "前受金は工事の残高ではなく、科目残高 (未成工事受入金) で登録してください。");

            if (l.contractAmount.signum() > 0 && l.progressAmount.compareTo(l.contractAmount) > 0)
                throw new BusinessException(
                        l.projectCode + " : 出来高 " + Fmt.n0(l.progressAmount) + " が受注金額 " + Fmt.n0(l.contractAmount) + " を超えています。");
        }

        var duplicated = duplicates(list, l -> l.projectCode);
        if (!duplicated.isEmpty())
            throw new BusinessException("同じ工事コードの行が重複しています : " + String.join(", ", duplicated));

        replaceLines(actor, openingId, "dbo.t_opening_project", list.size(), tx -> {
            var no = 0;
            for (var l : list) {
                no++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_opening_project
                         (OpeningId, [LineNo], ProjectCode, ProjectName, PartnerCode, ConstTypeCode,
                          StartDate, EndDate, ContractAmount, BudgetAmount, CostToDate, ProgressAmount, BilledAmount,
                          AccountCode, DeptCode, Remarks)
                        VALUES (@Id, @No, @Code, @Name, @Partner, @Type, @Start, @End,
                                @Contract, @Budget, @Cost, @Progress, @Billed, @Account, @Dept, @Remarks);""",
                        p("@Id", openingId), p("@No", no), p("@Code", l.projectCode.strip()),
                        p("@Name", l.projectName.strip()),
                        p("@Partner", blank(l.partnerCode) ? null : l.partnerCode),
                        p("@Type", blank(l.constTypeCode) ? null : l.constTypeCode),
                        p("@Start", l.startDate), p("@End", l.endDate),
                        p("@Contract", l.contractAmount), p("@Budget", l.budgetAmount),
                        p("@Cost", l.costToDate), p("@Progress", l.progressAmount), p("@Billed", l.billedAmount),
                        p("@Account", l.accountCode), p("@Dept", l.deptCode), p("@Remarks", l.remarks));
            }
        }, "OPENING_PROJECT_SAVED");
    }

    /*================================================================
     * 仕掛の製造ロット
     *==============================================================*/

    public List<OpeningLotLine> listLots(int openingId) {
        return db.query("""

                SELECT l.LineId, l.OpeningId, l.[LineNo], l.LotNo, l.ProductCode, p.ProductName,
                       l.PlannedQty, l.CompletedQty, l.MaterialCost, l.LaborCost, l.OverheadCost,
                       l.StartDate, l.PlanDate, l.AccountCode, l.DeptCode, d.DeptName, l.Remarks
                FROM dbo.t_opening_lot l
                LEFT JOIN dbo.m_product p ON p.ProductCode = l.ProductCode
                LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
                WHERE l.OpeningId = @Id
                ORDER BY l.[LineNo];""",
                r -> {
                    var x = new OpeningLotLine();
                    x.lineId = r.getInt("LineId");
                    x.openingId = r.getInt("OpeningId");
                    x.lineNo = r.getInt("LineNo");
                    x.lotNo = r.getString("LotNo");
                    x.productCode = r.getString("ProductCode");
                    x.productName = r.getStringOrNull("ProductName");
                    x.plannedQty = r.getDecimal("PlannedQty");
                    x.completedQty = r.getDecimal("CompletedQty");
                    x.materialCost = r.getDecimal("MaterialCost");
                    x.laborCost = r.getDecimal("LaborCost");
                    x.overheadCost = r.getDecimal("OverheadCost");
                    x.startDate = r.getDateOrNull("StartDate");
                    x.planDate = r.getDateOrNull("PlanDate");
                    x.accountCode = r.getString("AccountCode");
                    x.deptCode = r.getString("DeptCode");
                    x.deptName = r.getStringOrNull("DeptName");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", openingId));
    }

    public void saveLots(User actor, int openingId, List<OpeningLotLine> lines) {
        requireEditable(openingId);
        var list = new ArrayList<>(lines);

        for (var l : list) {
            if (blank(l.lotNo)) throw new BusinessException("ロット番号を入力していない行があります。");
            if (blank(l.productCode)) throw new BusinessException(l.lotNo + " : 品目を選んでください。");
            if (blank(l.deptCode)) throw new BusinessException(l.lotNo + " : 部門を選んでください。");
            if (l.plannedQty.signum() <= 0) throw new BusinessException(l.lotNo + " : 計画数は 0 より大きい値にしてください。");
            if (l.completedQty.signum() < 0) throw new BusinessException(l.lotNo + " : 完成数に負の値は入力できません。");
            if (l.completedQty.compareTo(l.plannedQty) > 0)
                throw new BusinessException(l.lotNo + " : 完成数が計画数を超えています。");
            if (l.materialCost.signum() < 0 || l.laborCost.signum() < 0 || l.overheadCost.signum() < 0)
                throw new BusinessException(l.lotNo + " : 原価に負の値は入力できません。");
            if (l.totalCost().signum() == 0)
                throw new BusinessException(l.lotNo + " : 材料費・労務費・経費のいずれかを入力してください。");
        }

        var duplicated = duplicates(list, l -> l.lotNo);
        if (!duplicated.isEmpty())
            throw new BusinessException("同じロット番号の行が重複しています : " + String.join(", ", duplicated));

        replaceLines(actor, openingId, "dbo.t_opening_lot", list.size(), tx -> {
            var no = 0;
            for (var l : list) {
                no++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_opening_lot
                         (OpeningId, [LineNo], LotNo, ProductCode, PlannedQty, CompletedQty,
                          MaterialCost, LaborCost, OverheadCost, StartDate, PlanDate, AccountCode, DeptCode, Remarks)
                        VALUES (@Id, @No, @LotNo, @Product, @Planned, @Completed,
                                @Material, @Labor, @Overhead, @Start, @Plan, @Account, @Dept, @Remarks);""",
                        p("@Id", openingId), p("@No", no), p("@LotNo", l.lotNo.strip()),
                        p("@Product", l.productCode), p("@Planned", l.plannedQty), p("@Completed", l.completedQty),
                        p("@Material", l.materialCost), p("@Labor", l.laborCost), p("@Overhead", l.overheadCost),
                        p("@Start", l.startDate), p("@Plan", l.planDate),
                        p("@Account", l.accountCode), p("@Dept", l.deptCode), p("@Remarks", l.remarks));
            }
        }, "OPENING_LOT_SAVED");
    }

    /*----------------------------------------------------------------
     * 明細をまとめて入れ替える共通処理
     *--------------------------------------------------------------*/

    private void replaceLines(User actor, int openingId, String table, int count,
                              Consumer<DbTx> insert, String auditAction) {
        db.inTransaction(tx -> {
            Database.execute(tx, "DELETE FROM " + table + " WHERE OpeningId = @Id;", p("@Id", openingId));
            insert.accept(tx);
            AuditService.log(tx, actor, auditAction, "OPENING", Integer.toString(openingId), count + " 行");
        });
    }

    /*================================================================
     * まとめて読む
     *==============================================================*/

    public OpeningDetail getDetail(int openingId) {
        var batch = getBatch(openingId);
        if (batch == null) throw new BusinessException("導入残高が見つかりません。");
        var d = new OpeningDetail();
        d.batch = batch;
        d.accounts = listAccounts(openingId);
        d.receivables = listReceivables(openingId);
        d.payables = listPayables(openingId);
        d.stocks = listStocks(openingId);
        d.notes = listNotes(openingId);
        d.projects = listProjects(openingId);
        d.lots = listLots(openingId);
        return d;
    }

    /*================================================================
     * 検算
     *==============================================================*/

    /** 科目の向き (C# のタプル (Code, Credit))。 */
    private record Side(String code, boolean credit) { }

    /**
     * 科目残高と補助明細を突き合わせる。
     *
     * 科目残高は「借方 − 貸方」で持っている。
     * 補助明細は残高の額 (プラス) で持っているので、
     * 負債側の科目 (買掛金・支払手形) は符号を合わせてから比べる。
     */
    public OpeningCheckResult check(int openingId) {
        var detail = getDetail(openingId);
        var result = new OpeningCheckResult();
        result.tolerance = tolerance();
        result.strict = strict();
        result.totalDebit = Dec.sum(detail.accounts, a -> a.debitAmount);
        result.totalCredit = Dec.sum(detail.accounts, a -> a.creditAmount);

        /* 科目ごとの残高。借方科目は借方 − 貸方、貸方科目は貸方 − 借方 で
           「残高としてのプラス」になる。どちら側の科目かは m_account.NormalBalance が持つ。
           買掛金や支払手形は貸方科目なので、符号を合わせないと
           補助明細 (いつもプラスで入れる) と比べたときに必ず食い違う */
        var isCredit = new TreeMap<String, Boolean>(String.CASE_INSENSITIVE_ORDER);
        for (var x : db.query(
                "SELECT AccountCode, NormalBalance FROM dbo.m_account;",
                r -> new Side(r.getString("AccountCode"), r.getChar("NormalBalance") == Codes.Credit))) {
            if (isCredit.containsKey(x.code())) throw new IllegalArgumentException("同じ科目コードがあります: " + x.code());
            isCredit.put(x.code(), x.credit());
        }

        Function<String, BigDecimal> accountBalance = accountCode -> {
            var net = Dec.sum(detail.accounts.stream()
                    .filter(a -> a.accountCode != null && a.accountCode.equalsIgnoreCase(accountCode))
                    .toList(), OpeningAccountLine::netAmount);
            return Boolean.TRUE.equals(isCredit.get(accountCode)) ? net.negate() : net;
        };

        addCheck(result, accountBalance, Codes.OpeningAr, group(detail.receivables, l -> l.accountCode, l -> l.amount));
        addCheck(result, accountBalance, Codes.OpeningAp, group(detail.payables, l -> l.accountCode, l -> l.amount));
        addCheck(result, accountBalance, Codes.OpeningStock, group(detail.stocks, l -> l.accountCode, l -> l.amount));
        addCheck(result, accountBalance, Codes.OpeningNote, group(detail.notes, l -> l.accountCode, l -> l.amount));
        addCheck(result, accountBalance, Codes.OpeningProject, group(detail.projects, l -> l.accountCode, l -> l.costToDate));
        addCheck(result, accountBalance, Codes.OpeningLot, group(detail.lots, l -> l.accountCode, OpeningLotLine::totalCost));

        return result;
    }

    /** C# の GroupBy(key, element)。鍵は最初に出てきた順。 */
    private static <T> Map<String, List<BigDecimal>> group(List<T> list, Function<T, String> key, Function<T, BigDecimal> value) {
        var map = new LinkedHashMap<String, List<BigDecimal>>();
        for (var x : list) map.computeIfAbsent(key.apply(x), k -> new ArrayList<>()).add(value.apply(x));
        return map;
    }

    private void addCheck(OpeningCheckResult result, Function<String, BigDecimal> accountBalance,
                          String section, Map<String, List<BigDecimal>> groups) {
        for (var g : groups.entrySet()) {
            var row = new OpeningCheckRow();
            row.section = section;
            row.accountCode = g.getKey();
            row.accountName = accountName(g.getKey());
            row.accountAmount = accountBalance.apply(g.getKey());
            row.detailAmount = Dec.sum(g.getValue());
            row.detailCount = g.getValue().size();
            result.rows.add(row);
        }
    }

    private String accountName(String accountCode) {
        var v = db.queryFirst("SELECT AccountName FROM dbo.m_account WHERE AccountCode = @Code;",
                r -> r.getString(0), p("@Code", accountCode));
        return v != null ? v : accountCode;
    }

    /*================================================================
     * 確定
     *==============================================================*/

    /**
     * 導入残高を確定する。
     *   ・科目 × 部門の残高を t_opening_balance へ入れる (試算表がここを読む)
     *   ・在庫の明細を t_inventory / t_store_stock へ反映する
     *
     * 検算に通らないときは止める (設定 OPENING_STRICT が 0 なら注意だけ)。
     */
    public OpeningCheckResult fix(User actor, int openingId) {
        if (!(Codes.RoleAccounting.equals(actor.roleCode) || Codes.RoleAdmin.equals(actor.roleCode)))
            throw new BusinessException("導入残高を確定できるのは経理またはシステム管理者です。");

        var batch = requireEditable(openingId);
        var check = check(openingId);

        if (!check.isBalanced())
            throw new BusinessException(
                    "貸借が " + Fmt.n0(check.balanceDiff().abs()) + " 円ずれています。借方 " + Fmt.n0(check.totalDebit)
                    + " / 貸方 " + Fmt.n0(check.totalCredit));

        if (check.strict && !check.mismatched().isEmpty()) {
            var detail = String.join(" / ", check.mismatched().stream().map(
                    m -> m.sectionName() + " " + m.accountName + " 科目 " + Fmt.n0(m.accountAmount) + " ≠ 明細 " + Fmt.n0(m.detailAmount))
                    .toList());
            throw new BusinessException("科目残高と補助明細が合いません。" + detail);
        }

        var accounts = listAccounts(openingId);
        if (accounts.isEmpty()) throw new BusinessException("科目残高が 1 行もありません。");

        var stocks = listStocks(openingId);

        db.inTransaction(tx -> {
            /* その年度の期首残高を置き換える。
               前に入れたものが残っていると、足し合わさって倍になる */
            Database.execute(tx,
                    "DELETE FROM dbo.t_opening_balance WHERE FiscalYear = @Year;",
                    p("@Year", batch.fiscalYear));

            for (var a : accounts) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_opening_balance (FiscalYear, AccountCode, DeptCode, DebitAmount, CreditAmount)
                        VALUES (@Year, @Account, @Dept, @Dr, @Cr);""",
                        p("@Year", batch.fiscalYear), p("@Account", a.accountCode), p("@Dept", a.deptCode),
                        p("@Dr", a.debitAmount), p("@Cr", a.creditAmount));
            }

            /* 在庫は数量が要る。金額だけでは、次の出庫で単価が出ない */
            for (var s : stocks) {
                if (blank(s.storeCode)) {
                    Database.execute(tx, """

                            MERGE dbo.t_inventory WITH (HOLDLOCK) AS t
                            USING (SELECT @Product AS ProductCode, @State AS StockState) AS s
                                ON t.ProductCode = s.ProductCode AND t.StockState = s.StockState
                            WHEN MATCHED THEN UPDATE SET
                                Quantity = @Qty, UnitCost = @Cost, Amount = @Amount, UpdatedAt = SYSDATETIME()
                            WHEN NOT MATCHED THEN INSERT (ProductCode, StockState, Quantity, UnitCost, Amount)
                                VALUES (@Product, @State, @Qty, @Cost, @Amount);""",
                            p("@Product", s.productCode), p("@State", s.stockState),
                            p("@Qty", s.quantity), p("@Cost", s.unitCost), p("@Amount", s.amount));
                } else {
                    /* 店舗在庫は消化率の分母 (投入数) も一緒に入れる。
                       入れないと、移行直後の消化率が 0 ÷ 0 で出せない */
                    Database.execute(tx, """

                            MERGE dbo.t_store_stock WITH (HOLDLOCK) AS t
                            USING (SELECT @Store AS StoreCode, @Product AS ProductCode) AS s
                                ON t.StoreCode = s.StoreCode AND t.ProductCode = s.ProductCode
                            WHEN MATCHED THEN UPDATE SET
                                Quantity = @Qty, UnitCost = @Cost, Amount = @Amount,
                                ReceivedQty = @Qty, FirstReceivedAt = @Date, UpdatedAt = SYSDATETIME()
                            WHEN NOT MATCHED THEN INSERT
                                (StoreCode, ProductCode, Quantity, UnitCost, Amount, ReceivedQty, FirstReceivedAt)
                                VALUES (@Store, @Product, @Qty, @Cost, @Amount, @Qty, @Date);""",
                            p("@Store", s.storeCode), p("@Product", s.productCode),
                            p("@Qty", s.quantity), p("@Cost", s.unitCost), p("@Amount", s.amount),
                            p("@Date", batch.openingDate));
                }
            }

            Database.execute(tx, """

                    UPDATE dbo.t_opening_batch
                    SET Status = @Status, FixedAt = SYSDATETIME(), FixedByUserId = @User, UpdatedAt = SYSDATETIME()
                    WHERE OpeningId = @Id;""",
                    p("@Id", openingId), p("@Status", Codes.OpeningFixed), p("@User", actor.userId));

            AuditService.log(tx, actor, "OPENING_FIXED", "OPENING", Integer.toString(openingId),
                    batch.openingNo + " " + batch.fiscalYear + " 年度 科目 " + accounts.size() + " 行 / 在庫 " + stocks.size() + " 行");
        });

        return check;
    }

    /** 確定を取り消す。期首残高と在庫の反映は元に戻せないため、注意を返す。 */
    public void unfix(User actor, int openingId, String reason) {
        if (!Codes.RoleAdmin.equals(actor.roleCode))
            throw new BusinessException("確定の取り消しはシステム管理者だけが行えます。");
        if (blank(reason))
            throw new BusinessException("取り消しの理由を入力してください。");

        var batch = getBatch(openingId);
        if (batch == null) throw new BusinessException("導入残高が見つかりません。");
        if (batch.isEditable()) throw new BusinessException("まだ確定していません。");

        db.inTransaction(tx -> {
            // 期首残高は消す。在庫は動かさない。
            // 使い始めたあとの入出庫が乗っているので、戻すと帳簿と現物が合わなくなる
            Database.execute(tx,
                    "DELETE FROM dbo.t_opening_balance WHERE FiscalYear = @Year;",
                    p("@Year", batch.fiscalYear));

            Database.execute(tx, """

                    UPDATE dbo.t_opening_batch
                    SET Status = @Status, FixedAt = NULL, FixedByUserId = NULL, UpdatedAt = SYSDATETIME()
                    WHERE OpeningId = @Id;""", p("@Id", openingId), p("@Status", Codes.OpeningDraft));

            AuditService.log(tx, actor, "OPENING_UNFIXED", "OPENING", Integer.toString(openingId),
                    batch.openingNo + " : " + reason.strip() + " (在庫の反映は戻していません)");
        });
    }
}
