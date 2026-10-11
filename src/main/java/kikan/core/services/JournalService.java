package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.FiscalPeriod;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.TaxClass;
import kikan.core.models.TaxCodes;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/** 仕訳の登録・修正・転記・取消。 */
public final class JournalService {
    private final Database db;
    private final AuditService audit;

    public JournalService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String JournalSelect = """

            SELECT j.JournalId, j.JournalNo, j.FiscalYear, j.PeriodNo, j.JournalDate, j.JournalType,
                   j.Description, j.TotalDebit, j.TotalCredit, j.Status, j.TaxCalcMode, j.TaxAdjustment,
                   j.SourceType, j.SourceId,
                   j.ReversalOfId, j.PostedAt, j.PostedByUserId, j.CreatedAt, j.CreatedByUserId,
                   u.UserName AS CreatedByName, j.UpdatedAt, j.UpdatedByUserId, j.RowVer
            FROM dbo.t_journal j
            LEFT JOIN dbo.m_user u ON u.UserId = j.CreatedByUserId""";

    private static Journal mapJournal(Row r) throws SQLException {
        var j = new Journal();
        j.journalId = r.getInt("JournalId");
        j.journalNo = r.getString("JournalNo");
        j.fiscalYear = r.getInt("FiscalYear");
        j.periodNo = r.getInt("PeriodNo");
        j.journalDate = r.getDate("JournalDate");
        j.journalType = r.getString("JournalType");
        j.description = r.getString("Description");
        j.totalDebit = r.getDecimal("TotalDebit");
        j.totalCredit = r.getDecimal("TotalCredit");
        j.status = r.getString("Status");
        j.taxCalcMode = r.getString("TaxCalcMode");
        j.taxAdjustment = r.getDecimal("TaxAdjustment");
        j.sourceType = r.getStringOrNull("SourceType");
        j.sourceId = r.getIntOrNull("SourceId");
        j.reversalOfId = r.getIntOrNull("ReversalOfId");
        j.postedAt = r.getDateTimeOrNull("PostedAt");
        j.postedByUserId = r.getIntOrNull("PostedByUserId");
        j.createdAt = r.getDateTime("CreatedAt");
        j.createdByUserId = r.getInt("CreatedByUserId");
        j.createdByName = r.getStringOrNull("CreatedByName");
        j.updatedAt = r.getDateTime("UpdatedAt");
        j.updatedByUserId = r.getInt("UpdatedByUserId");
        j.rowVer = r.getBytes("RowVer");
        return j;
    }

    private static JournalLine mapLine(Row r) throws SQLException {
        var l = new JournalLine();
        l.journalLineId = r.getInt("JournalLineId");
        l.journalId = r.getInt("JournalId");
        l.lineNo = r.getInt("LineNo");
        l.drCr = r.getChar("DrCr");
        l.accountCode = r.getString("AccountCode");
        l.accountName = r.getStringOrNull("AccountName");
        l.deptCode = r.getString("DeptCode");
        l.deptName = r.getStringOrNull("DeptName");
        l.partnerCode = r.getStringOrNull("PartnerCode");
        l.partnerName = r.getStringOrNull("PartnerName");
        l.projectId = r.getIntOrNull("ProjectId");
        l.projectCode = r.getStringOrNull("ProjectCode");
        l.projectName = r.getStringOrNull("ProjectName");
        l.amount = r.getDecimal("Amount");
        l.taxCode = r.getStringOrNull("TaxCode");
        l.taxAmount = r.getDecimal("TaxAmount");
        l.description = r.getStringOrNull("Description");
        return l;
    }

    private static final String LineSelect = """

            SELECT l.JournalLineId, l.JournalId, l.[LineNo], l.DrCr, l.AccountCode, a.AccountName,
                   l.DeptCode, d.DeptName, l.PartnerCode, p.PartnerName,
                   l.ProjectId, pj.ProjectCode, pj.ProjectName,
                   l.Amount, l.TaxCode, l.TaxAmount, l.Description
            FROM dbo.t_journal_line l
            INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
            LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
            LEFT JOIN dbo.m_project pj ON pj.ProjectId = l.ProjectId
            LEFT JOIN dbo.m_partner p ON p.PartnerCode = l.PartnerCode""";

    public Journal get(int journalId) {
        var j = db.queryFirst(JournalSelect + " WHERE j.JournalId = @Id;", JournalService::mapJournal, p("@Id", journalId));
        if (j == null) return null;
        j.lines = db.query(LineSelect + " WHERE l.JournalId = @Id ORDER BY l.[LineNo];",
                JournalService::mapLine, p("@Id", journalId));
        return j;
    }

    public List<Journal> search(LocalDate from, LocalDate to, String status, String journalType, String keyword) {
        return db.query(JournalSelect + """

                WHERE j.JournalDate >= @From AND j.JournalDate <= @To
                  AND (@Status IS NULL OR j.Status = @Status)
                  AND (@Type IS NULL OR j.JournalType = @Type)
                  AND (@Kw IS NULL OR j.Description LIKE @Kw OR j.JournalNo LIKE @Kw)
                ORDER BY j.JournalDate DESC, j.JournalId DESC;""", JournalService::mapJournal,
                p("@From", from), p("@To", to),
                p("@Status", status == null || status.isBlank() ? null : status),
                p("@Type", journalType == null || journalType.isBlank() ? null : journalType),
                p("@Kw", keyword == null || keyword.isBlank() ? null : "%" + keyword + "%"));
    }

    /*================================================================
     * 期間チェック
     *==============================================================*/

    /** 指定日に仕訳を登録できるかを検証し、対象の会計期間を返す。 */
    public static FiscalPeriod ensureOpenPeriod(DbTx tx, LocalDate date, boolean allowAdjustPeriod) {
        var period = MasterService.findPeriodByDate(tx, date);
        if (period == null)
            throw new BusinessException(Fmt.d(date, "yyyy/MM/dd") + " を含む会計期間が登録されていません。会計期間マスタを確認してください。");

        var yearStatus = Database.scalar(tx,
                "SELECT Status FROM dbo.m_fiscal_year WHERE FiscalYear = @Y;", p("@Y", period.fiscalYear)) instanceof String s ? s : null;

        if (Codes.YearClosed.equals(yearStatus))
            throw new BusinessException(period.fiscalYear + "年度は決算が確定しているため、仕訳を登録・変更できません。");

        if (period.isClosed()) {
            if (!allowAdjustPeriod)
                throw new BusinessException(period.displayName() + " は月次締めが完了しているため、仕訳を登録・変更できません。");
        }

        return period;
    }

    public static FiscalPeriod ensureOpenPeriod(DbTx tx, LocalDate date) {
        return ensureOpenPeriod(tx, date, false);
    }

    private static boolean isAdjustType(String type, boolean includeCarry) {
        return Codes.JnlAdjust.equals(type) || Codes.JnlTransfer.equals(type) || (includeCarry && Codes.JnlCarry.equals(type));
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    /** 新規仕訳を登録する (未転記)。戻り値は JournalId。 */
    public int create(User actor, Journal j) {
        requireAccounting(actor);
        return db.inTransaction((DbTx tx) -> createInternal(tx, actor, j));
    }

    /** 既存トランザクション内での仕訳作成。経費精算・支払からの自動起票で使う。 */
    public static int createInternal(DbTx tx, User actor, Journal j) {
        validate(tx, j);

        var period = ensureOpenPeriod(tx, j.journalDate, isAdjustType(j.journalType, true));
        j.fiscalYear = period.fiscalYear;
        j.periodNo = isAdjustType(j.journalType, true) ? 13 : period.periodNo;

        // 決算整理期間 (13) の存在確認
        if (j.periodNo == 13) {
            var exists = Database.scalar(tx,
                    "SELECT 1 FROM dbo.m_fiscal_period WHERE FiscalYear = @Y AND PeriodNo = 13;", p("@Y", j.fiscalYear));
            if (exists == null)
                throw new BusinessException(j.fiscalYear + "年度の決算整理期間 (第13期間) が登録されていません。");
        }

        j.recalculate();
        if (j.journalNo == null || j.journalNo.isBlank())
            j.journalNo = NumberGenerator.nextJournalNo(tx, j.journalDate);

        var id = Database.scalar(tx, """

                INSERT INTO dbo.t_journal
                 (JournalNo, FiscalYear, PeriodNo, JournalDate, JournalType, Description,
                  TotalDebit, TotalCredit, Status, TaxCalcMode, TaxAdjustment, SourceType, SourceId, ReversalOfId,
                  CreatedByUserId, UpdatedByUserId)
                OUTPUT INSERTED.JournalId
                VALUES (@No, @Fy, @Pn, @Date, @Type, @Desc, @Dr, @Cr, @Status, @TaxMode, @TaxAdj,
                        @SrcType, @SrcId, @RevOf, @User, @User);""",
                p("@No", j.journalNo), p("@Fy", j.fiscalYear), p("@Pn", j.periodNo),
                p("@Date", j.journalDate), p("@Type", j.journalType), p("@Desc", j.description),
                p("@Dr", j.totalDebit), p("@Cr", j.totalCredit), p("@Status", j.status),
                p("@TaxMode", j.taxCalcMode == null || j.taxCalcMode.isBlank() ? TaxCodes.CalcLine : j.taxCalcMode),
                p("@TaxAdj", j.taxAdjustment),
                p("@SrcType", j.sourceType), p("@SrcId", j.sourceId), p("@RevOf", j.reversalOfId),
                p("@User", actor.userId));

        j.journalId = Conv.toInt(id);
        insertLines(tx, j);

        AuditService.log(tx, actor, "JOURNAL_CREATED", "JOURNAL", Integer.toString(j.journalId),
                j.journalNo + " " + j.description + " " + Fmt.n0(j.totalDebit) + "円");
        return j.journalId;
    }

    private record RowState(String status, byte[] rowVer) { }

    /** 未転記の仕訳を更新する。 */
    public void update(User actor, Journal j) {
        requireAccounting(actor);

        db.inTransaction(tx -> {
            var current = Database.queryFirst(tx,
                    "SELECT Status, RowVer FROM dbo.t_journal WITH (UPDLOCK) WHERE JournalId = @Id;",
                    r -> new RowState(r.getString(0), r.getBytes(1)), p("@Id", j.journalId));
            if (current == null) throw new BusinessException("対象の仕訳が見つかりません。");

            if (!Codes.JnlDraft.equals(current.status()))
                throw new BusinessException("転記済み、または取消済みの仕訳は変更できません。取消 (赤伝) を作成してください。");

            if (j.rowVer != null && !Arrays.equals(current.rowVer(), j.rowVer))
                throw new BusinessException("他の利用者がこの仕訳を更新しました。画面を再表示してからやり直してください。");

            validate(tx, j);
            var period = ensureOpenPeriod(tx, j.journalDate, isAdjustType(j.journalType, false));
            j.fiscalYear = period.fiscalYear;
            j.periodNo = isAdjustType(j.journalType, false) ? 13 : period.periodNo;
            j.recalculate();

            Database.execute(tx, """

                    UPDATE dbo.t_journal
                    SET FiscalYear = @Fy, PeriodNo = @Pn, JournalDate = @Date, JournalType = @Type,
                        Description = @Desc, TotalDebit = @Dr, TotalCredit = @Cr,
                        TaxCalcMode = @TaxMode, TaxAdjustment = @TaxAdj,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE JournalId = @Id;""",
                    p("@Id", j.journalId), p("@Fy", j.fiscalYear), p("@Pn", j.periodNo),
                    p("@Date", j.journalDate), p("@Type", j.journalType), p("@Desc", j.description),
                    p("@Dr", j.totalDebit), p("@Cr", j.totalCredit),
                    p("@TaxMode", j.taxCalcMode == null || j.taxCalcMode.isBlank() ? TaxCodes.CalcLine : j.taxCalcMode),
                    p("@TaxAdj", j.taxAdjustment),
                    p("@User", actor.userId));

            Database.execute(tx, "DELETE FROM dbo.t_journal_line WHERE JournalId = @Id;", p("@Id", j.journalId));
            insertLines(tx, j);

            AuditService.log(tx, actor, "JOURNAL_UPDATED", "JOURNAL", Integer.toString(j.journalId), j.journalNo);
        });
    }

    private static void insertLines(DbTx tx, Journal j) {
        var no = 1;
        for (var l : j.lines) {
            l.lineNo = no++;
            Database.execute(tx, """

                    INSERT INTO dbo.t_journal_line
                     (JournalId, [LineNo], DrCr, AccountCode, DeptCode, PartnerCode, ProjectId,
                      Amount, TaxCode, TaxAmount, Description)
                    VALUES (@J, @No, @DrCr, @Acc, @Dept, @Partner, @Project, @Amount, @Tax, @TaxAmt, @Desc);""",
                    p("@J", j.journalId), p("@No", l.lineNo), p("@DrCr", String.valueOf(l.drCr)),
                    p("@Project", l.projectId),
                    p("@Acc", l.accountCode), p("@Dept", l.deptCode == null || l.deptCode.isBlank() ? Codes.DeptCommon : l.deptCode),
                    p("@Partner", l.partnerCode == null || l.partnerCode.isBlank() ? null : l.partnerCode),
                    p("@Amount", l.amount), p("@Tax", l.taxCode == null || l.taxCode.isBlank() ? null : l.taxCode),
                    p("@TaxAmt", l.taxAmount), p("@Desc", l.description));
        }
    }

    /*================================================================
     * 検証
     *==============================================================*/

    private record AccountCheck(String code, String name, boolean isControl, boolean isActive, boolean requiresPartner) { }

    public static void validate(DbTx tx, Journal j) {
        if (j.description == null || j.description.isBlank())
            throw new BusinessException("摘要を入力してください。");

        var lines = new ArrayList<>(j.lines.stream().filter(l -> l.amount.signum() != 0).toList());
        if (lines.size() < 2)
            throw new BusinessException("仕訳明細は借方・貸方あわせて2行以上必要です。");

        if (lines.stream().anyMatch(l -> l.amount.signum() < 0))
            throw new BusinessException("金額にマイナスは入力できません。貸借を入れ替えて入力してください。");

        if (lines.stream().noneMatch(l -> l.drCr == Codes.Debit) || lines.stream().noneMatch(l -> l.drCr == Codes.Credit))
            throw new BusinessException("借方・貸方の両方に明細が必要です。");

        var dr = Dec.sum(lines.stream().filter(l -> l.drCr == Codes.Debit).toList(), l -> l.amount);
        var cr = Dec.sum(lines.stream().filter(l -> l.drCr == Codes.Credit).toList(), l -> l.amount);
        if (dr.compareTo(cr) != 0)
            throw new BusinessException("借方合計 " + Fmt.n0(dr) + " 円と貸方合計 " + Fmt.n0(cr) + " 円が一致していません。(差額 "
                    + Fmt.n0(dr.subtract(cr)) + " 円)");

        j.lines = lines;

        for (var l : lines) {
            var acc = Database.queryFirst(tx, """

                    SELECT AccountCode, AccountName, IsControl, IsActive, RequiresPartner
                    FROM dbo.m_account WHERE AccountCode = @C;""",
                    r -> new AccountCheck(r.getString(0), r.getString(1), r.getBool(2), r.getBool(3), r.getBool(4)),
                    p("@C", l.accountCode));

            if (acc == null)
                throw new BusinessException("勘定科目 '" + l.accountCode + "' が存在しません。");
            if (!acc.isActive())
                throw new BusinessException("勘定科目 '" + acc.code() + " " + acc.name() + "' は使用停止です。");
            if (acc.isControl())
                throw new BusinessException("勘定科目 '" + acc.code() + " " + acc.name() + "' は集計専用のため、直接仕訳できません。");
            if (acc.requiresPartner() && (l.partnerCode == null || l.partnerCode.isBlank()))
                throw new BusinessException("勘定科目 '" + acc.code() + " " + acc.name() + "' は取引先の指定が必要です。");
        }
    }

    /*================================================================
     * 転記・取消
     *==============================================================*/

    /** 仕訳を転記する。 */
    public void post(User actor, int journalId) {
        requireAccounting(actor);
        db.inTransaction(tx -> { postInternal(tx, actor, journalId); });
    }

    private record PostInfo(int id, String no, LocalDate date, String type, String status, BigDecimal dr, BigDecimal cr) { }

    public static void postInternal(DbTx tx, User actor, int journalId) {
        var j = Database.queryFirst(tx, """

                SELECT JournalId, JournalNo, JournalDate, JournalType, Status, TotalDebit, TotalCredit
                FROM dbo.t_journal WITH (UPDLOCK) WHERE JournalId = @Id;""",
                r -> new PostInfo(r.getInt(0), r.getString(1), r.getDate(2), r.getString(3), r.getString(4),
                        r.getDecimal(5), r.getDecimal(6)),
                p("@Id", journalId));
        if (j == null) throw new BusinessException("対象の仕訳が見つかりません。");

        if (Codes.JnlPosted.equals(j.status())) throw new BusinessException("仕訳 " + j.no() + " は既に転記済みです。");
        if (Codes.JnlReversed.equals(j.status())) throw new BusinessException("仕訳 " + j.no() + " は取消済みです。");
        if (j.dr().compareTo(j.cr()) != 0) throw new BusinessException("仕訳 " + j.no() + " の貸借が一致していません。");

        ensureOpenPeriod(tx, j.date(), isAdjustType(j.type(), true));

        Database.execute(tx, """

                UPDATE dbo.t_journal
                SET Status = @Posted, PostedAt = SYSDATETIME(), PostedByUserId = @User,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE JournalId = @Id;""",
                p("@Posted", Codes.JnlPosted), p("@User", actor.userId), p("@Id", journalId));

        AuditService.log(tx, actor, "JOURNAL_POSTED", "JOURNAL", Integer.toString(journalId), j.no());
    }

    /** C# の (List&lt;int&gt; Posted, List&lt;string&gt; Errors)。 */
    public record PostManyResult(List<Integer> posted, List<String> errors) { }

    /** 複数仕訳の一括転記。転記できたJournalIdの一覧と、失敗理由を返す。 */
    public PostManyResult postMany(User actor, Iterable<Integer> journalIds) {
        requireAccounting(actor);
        var posted = new ArrayList<Integer>();
        var errors = new ArrayList<String>();

        for (var id : journalIds) {
            try {
                db.inTransaction(tx -> { postInternal(tx, actor, id); });
                posted.add(id);
            } catch (BusinessException ex) {
                errors.add("仕訳ID " + id + ": " + ex.getMessage());
            }
        }
        return new PostManyResult(posted, errors);
    }

    /**
     * 転記済み仕訳を取消す。元仕訳の貸借を反転した赤伝を作成して転記し、
     * 元仕訳のステータスを REVERSED にする。
     */
    public int reverse(User actor, int journalId, LocalDate reverseDate, String reason) {
        requireAccounting(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("取消理由を入力してください。");

        return db.inTransaction((DbTx tx) -> reverseInternal(tx, actor, journalId, reverseDate, reason));
    }

    /**
     * 既存のトランザクションの中で赤伝を作成する。
     * 元の仕訳と符号を反転した明細を作り、作成と同時に転記して元の仕訳を取消済みにする。
     */
    public static int reverseInternal(DbTx tx, User actor, int journalId, LocalDate reverseDate, String reason) {
        var src = Database.queryFirst(tx, JournalSelect + " WHERE j.JournalId = @Id;",
                JournalService::mapJournal, p("@Id", journalId));
        if (src == null) throw new BusinessException("対象の仕訳が見つかりません。");

        if (!Codes.JnlPosted.equals(src.status))
            throw new BusinessException("転記済みの仕訳のみ取消できます。未転記の仕訳は修正または削除してください。");

        var already = Database.scalar(tx,
                "SELECT 1 FROM dbo.t_journal WHERE ReversalOfId = @Id;", p("@Id", journalId));
        if (already != null)
            throw new BusinessException("この仕訳は既に取消済みです。");

        src.lines = Database.query(tx, LineSelect + " WHERE l.JournalId = @Id ORDER BY l.[LineNo];",
                JournalService::mapLine, p("@Id", journalId));

        var rev = new Journal();
        rev.journalDate = reverseDate;
        rev.journalType = src.journalType;
        rev.description = "【取消】" + src.journalNo + " " + src.description + " / 理由: " + reason;
        rev.status = Codes.JnlPosted;
        rev.sourceType = src.sourceType;
        rev.sourceId = src.sourceId;
        rev.reversalOfId = src.journalId;
        rev.lines = new ArrayList<>(src.lines.stream().map(l -> {
            var c = l.clone();
            c.journalLineId = 0;
            c.drCr = l.drCr == Codes.Debit ? Codes.Credit : Codes.Debit;
            c.taxAmount = l.taxAmount.negate();
            return c;
        }).toList());

        // 反転仕訳は作成と同時に転記する
        rev.recalculate();
        var newId = createInternal(tx, actor, rev);
        Database.execute(tx, """

                UPDATE dbo.t_journal
                SET Status = @Posted, PostedAt = SYSDATETIME(), PostedByUserId = @User
                WHERE JournalId = @Id;""",
                p("@Posted", Codes.JnlPosted), p("@User", actor.userId), p("@Id", newId));

        Database.execute(tx, """

                UPDATE dbo.t_journal
                SET Status = @Reversed, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE JournalId = @Id;""",
                p("@Reversed", Codes.JnlReversed), p("@User", actor.userId), p("@Id", journalId));

        AuditService.log(tx, actor, "JOURNAL_REVERSED", "JOURNAL", Integer.toString(journalId),
                src.journalNo + " → 赤伝ID " + newId + " / 理由: " + reason);

        return newId;
    }

    /*================================================================
     * 伝票単位の消費税計算
     *==============================================================*/

    /**
     * 仕訳の消費税を伝票単位で計算し直す (保存はしない)。
     * 画面で差額を見せてから適用するために、計算だけを行う版。
     */
    public VoucherTaxResult previewVoucherTax(Journal journal) {
        return VoucherTaxCalculator.calculate(journal, loadTaxClasses(), false);
    }

    /** 仕訳の消費税を伝票単位で計算し直し、明細の税額に反映する。 */
    public VoucherTaxResult applyVoucherTax(Journal journal) {
        return VoucherTaxCalculator.calculate(journal, loadTaxClasses(), true);
    }

    /** 明細単位の計算に戻す。 */
    public VoucherTaxResult resetLineTax(Journal journal) {
        return VoucherTaxCalculator.reset(journal, loadTaxClasses());
    }

    /** 税区分を読み込む (税計算だけに使うので、マスタ サービスには依存させない)。 */
    private Map<String, TaxClass> loadTaxClasses() {
        var list = db.query("""

                SELECT TaxCode, TaxName, TaxType, TaxRate, NationalRate, IsIncluded, IsDeductible, DisplayOrder, IsActive
                FROM dbo.m_tax_class;""", r -> {
            var t = new TaxClass();
            t.taxCode = r.getString("TaxCode");
            t.taxName = r.getString("TaxName");
            t.taxType = r.getByte("TaxType");
            t.taxRate = r.getDecimal("TaxRate");
            t.nationalRate = r.getDecimal("NationalRate");
            t.isIncluded = r.getBool("IsIncluded");
            t.isDeductible = r.getBool("IsDeductible");
            t.displayOrder = r.getInt("DisplayOrder");
            t.isActive = r.getBool("IsActive");
            return t;
        });
        var map = new TreeMap<String, TaxClass>(String.CASE_INSENSITIVE_ORDER);
        for (var t : list) {
            if (map.containsKey(t.taxCode)) throw new IllegalArgumentException("同じキーの項目が既に追加されています: " + t.taxCode);
            map.put(t.taxCode, t);
        }
        return map;
    }

    private record DeleteInfo(String status, String no) { }

    /** 未転記の仕訳を削除する。 */
    public void delete(User actor, int journalId) {
        requireAccounting(actor);

        db.inTransaction(tx -> {
            var info = Database.queryFirst(tx,
                    "SELECT Status, JournalNo, SourceType FROM dbo.t_journal WITH (UPDLOCK) WHERE JournalId = @Id;",
                    r -> new DeleteInfo(r.getString(0), r.getString(1)),
                    p("@Id", journalId));
            if (info == null) throw new BusinessException("対象の仕訳が見つかりません。");

            if (!Codes.JnlDraft.equals(info.status()))
                throw new BusinessException("未転記の仕訳のみ削除できます。");

            var linked = Database.scalar(tx,
                    "SELECT 1 FROM dbo.t_expense_request WHERE JournalId = @Id;", p("@Id", journalId));
            if (linked != null)
                throw new BusinessException("経費精算に紐づく仕訳です。経費精算側で仕訳の取消を行ってください。");

            Database.execute(tx, "DELETE FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", journalId));
            AuditService.log(tx, actor, "JOURNAL_DELETED", "JOURNAL", Integer.toString(journalId), info.no());
        });
    }

    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("仕訳を操作する権限がありません。経理担当者に依頼してください。");
    }
}
