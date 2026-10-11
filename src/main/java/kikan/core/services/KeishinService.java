package kikan.core.services;

import kikan.core.Dec;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.ConstructionType;
import kikan.core.models.Engineer;
import kikan.core.models.Keishin;
import kikan.core.models.KeishinBreakdown;
import kikan.core.models.KeishinEngineer;
import kikan.core.models.KeishinProjectRow;
import kikan.core.models.KeishinScoreRule;
import kikan.core.models.KeishinWork;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 経営事項審査。
 *
 * 完成工事高は工事マスタから、技術職員数は技術職員名簿から集める。
 * 評点の計算式は m_keishin_score_rule に持たせてあり、告示が改正されても
 * 表の数値を入れ替えるだけで済む。
 *
 * ※ 出てくる評点は「試算」である。実際の申請に使う前に、
 *   換算表の数値が最新の告示と合っているかを必ず確かめること。
 */
public final class KeishinService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public KeishinService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 許可業種
     *==============================================================*/

    public List<ConstructionType> listConstructionTypes() {
        return listConstructionTypes(false);
    }

    public List<ConstructionType> listConstructionTypes(boolean licensedOnly) {
        return db.query("""
                SELECT ConstTypeCode, ConstTypeName, ShortName, IsGeneral, IsLicensed, IsSpecific,
                       LicenseNo, LicenseDate, DisplayOrder, IsActive
                FROM dbo.m_construction_type
                WHERE IsActive = 1 AND (@LicensedOnly = 0 OR IsLicensed = 1)
                ORDER BY DisplayOrder;""",
                r -> {
                    var t = new ConstructionType();
                    t.constTypeCode = r.getString("ConstTypeCode");
                    t.constTypeName = r.getString("ConstTypeName");
                    t.shortName = r.getString("ShortName");
                    t.isGeneral = r.getBool("IsGeneral");
                    t.isLicensed = r.getBool("IsLicensed");
                    t.isSpecific = r.getBool("IsSpecific");
                    t.licenseNo = r.getStringOrNull("LicenseNo");
                    t.licenseDate = r.getDateOrNull("LicenseDate");
                    t.displayOrder = r.getInt("DisplayOrder");
                    t.isActive = r.getBool("IsActive");
                    return t;
                }, p("@LicensedOnly", licensedOnly));
    }

    public void saveConstructionType(User actor, ConstructionType t) {
        db.execute("""
                UPDATE dbo.m_construction_type
                SET IsLicensed = @Licensed, IsSpecific = @Specific, LicenseNo = @No, LicenseDate = @Date
                WHERE ConstTypeCode = @Code;""",
                p("@Code", t.constTypeCode), p("@Licensed", t.isLicensed), p("@Specific", t.isSpecific),
                p("@No", t.licenseNo), p("@Date", t.licenseDate));

        audit.log(actor, "KEISHIN_TYPE_SAVE", "CONST_TYPE", t.constTypeCode,
                t.constTypeName + " 許可=" + t.licenseText());
    }

    /*================================================================
     * 技術職員名簿
     *==============================================================*/

    private static final String EngineerSelect = """

            SELECT e.EngineerId, e.EmployeeCode, e.EngineerName, e.EngineerKana, e.BirthDate, e.HireDate,
                   e.GradeCode, e.QualificationName, e.ConstTypeCode1, e.ConstTypeCode2,
                   t1.ConstTypeName AS TypeName1, t2.ConstTypeName AS TypeName2,
                   e.CpdUnits, e.IsRetired, e.Remarks, e.IsActive, e.RowVer
            FROM dbo.m_engineer e
            LEFT JOIN dbo.m_construction_type t1 ON t1.ConstTypeCode = e.ConstTypeCode1
            LEFT JOIN dbo.m_construction_type t2 ON t2.ConstTypeCode = e.ConstTypeCode2""";

    private static Engineer mapEngineer(Row r) throws SQLException {
        var e = new Engineer();
        e.engineerId = r.getInt("EngineerId");
        e.employeeCode = r.getStringOrNull("EmployeeCode");
        e.engineerName = r.getString("EngineerName");
        e.engineerKana = r.getStringOrNull("EngineerKana");
        e.birthDate = r.getDateOrNull("BirthDate");
        e.hireDate = r.getDateOrNull("HireDate");
        e.gradeCode = r.getString("GradeCode");
        e.qualificationName = r.getStringOrNull("QualificationName");
        e.constTypeCode1 = r.getStringOrNull("ConstTypeCode1");
        e.constTypeCode2 = r.getStringOrNull("ConstTypeCode2");
        e.constTypeName1 = r.getStringOrNull("TypeName1");
        e.constTypeName2 = r.getStringOrNull("TypeName2");
        e.cpdUnits = r.getDecimal("CpdUnits");
        e.isRetired = r.getBool("IsRetired");
        e.remarks = r.getStringOrNull("Remarks");
        e.isActive = r.getBool("IsActive");
        e.rowVer = r.getBytes("RowVer");
        return e;
    }

    public List<Engineer> listEngineers() {
        return listEngineers(true);
    }

    public List<Engineer> listEngineers(boolean activeOnly) {
        return db.query(EngineerSelect + """

                WHERE (@ActiveOnly = 0 OR (e.IsActive = 1 AND e.IsRetired = 0))
                ORDER BY e.EngineerName;""", KeishinService::mapEngineer, p("@ActiveOnly", activeOnly));
    }

    public Engineer getEngineer(int id) {
        return db.queryFirst(EngineerSelect + " WHERE e.EngineerId = @Id;", KeishinService::mapEngineer, p("@Id", id));
    }

    public int saveEngineer(User actor, Engineer e) {
        if (e.engineerName == null || e.engineerName.isBlank())
            throw new BusinessException("氏名を入力してください。");
        if (e.constTypeCode1 != null && e.constTypeCode1.equals(e.constTypeCode2))
            throw new BusinessException("評価対象の業種は、主と従で別の業種を指定してください。");

        var ps = new Database.Param[] {
            p("@Id", e.engineerId),
            p("@Emp", e.employeeCode == null || e.employeeCode.isBlank() ? null : e.employeeCode),
            p("@Name", e.engineerName),
            p("@Kana", e.engineerKana),
            p("@Birth", e.birthDate),
            p("@Hire", e.hireDate),
            p("@Grade", e.gradeCode),
            p("@Qual", e.qualificationName),
            p("@T1", e.constTypeCode1 == null || e.constTypeCode1.isBlank() ? null : e.constTypeCode1),
            p("@T2", e.constTypeCode2 == null || e.constTypeCode2.isBlank() ? null : e.constTypeCode2),
            p("@Cpd", e.cpdUnits),
            p("@Retired", e.isRetired),
            p("@Remarks", e.remarks),
            p("@Active", e.isActive),
        };

        if (e.engineerId > 0) {
            db.execute("""
                    UPDATE dbo.m_engineer
                    SET EmployeeCode = @Emp, EngineerName = @Name, EngineerKana = @Kana, BirthDate = @Birth,
                        HireDate = @Hire, GradeCode = @Grade, QualificationName = @Qual,
                        ConstTypeCode1 = @T1, ConstTypeCode2 = @T2, CpdUnits = @Cpd,
                        IsRetired = @Retired, Remarks = @Remarks, IsActive = @Active, UpdatedAt = SYSDATETIME()
                    WHERE EngineerId = @Id;""", ps);
        } else {
            e.engineerId = Conv.toInt(db.scalar("""
                    INSERT INTO dbo.m_engineer
                     (EmployeeCode, EngineerName, EngineerKana, BirthDate, HireDate, GradeCode, QualificationName,
                      ConstTypeCode1, ConstTypeCode2, CpdUnits, IsRetired, Remarks, IsActive)
                    OUTPUT INSERTED.EngineerId
                    VALUES (@Emp, @Name, @Kana, @Birth, @Hire, @Grade, @Qual, @T1, @T2, @Cpd, @Retired, @Remarks, @Active);""", ps));
        }

        audit.log(actor, "ENGINEER_SAVE", "ENGINEER", String.valueOf(e.engineerId),
                e.engineerName + " " + e.gradeName());
        return e.engineerId;
    }

    public void deleteEngineer(User actor, int id) {
        var used = Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM dbo.m_project WHERE ChiefEngineerId = @Id;", p("@Id", id)));
        if (used > 0)
            throw new BusinessException("この技術者は " + used + " 件の工事に配置されています。削除ではなく退職の印を付けてください。");

        db.execute("DELETE FROM dbo.m_engineer WHERE EngineerId = @Id;", p("@Id", id));
        audit.log(actor, "ENGINEER_DELETE", "ENGINEER", String.valueOf(id), "技術者を削除");
    }

    /*================================================================
     * 評点の換算表
     *==============================================================*/

    public List<KeishinScoreRule> listScoreRules() {
        return listScoreRules(null);
    }

    public List<KeishinScoreRule> listScoreRules(String ruleType) {
        return db.query("""
                SELECT ScoreRuleId, RuleType, RuleKey, LowerBound, UpperBound, Slope, Intercept,
                       MinScore, MaxScore, Description, IsActive
                FROM dbo.m_keishin_score_rule
                WHERE IsActive = 1 AND (@Type IS NULL OR RuleType = @Type)
                ORDER BY RuleType, RuleKey, LowerBound;""",
                r -> {
                    var x = new KeishinScoreRule();
                    x.scoreRuleId = r.getInt("ScoreRuleId");
                    x.ruleType = r.getString("RuleType");
                    x.ruleKey = r.getStringOrNull("RuleKey");
                    x.lowerBound = r.getDecimal("LowerBound");
                    x.upperBound = r.getDecimalOrNull("UpperBound");
                    x.slope = r.getDecimal("Slope");
                    x.intercept = r.getDecimal("Intercept");
                    x.minScore = r.getDecimalOrNull("MinScore");
                    x.maxScore = r.getDecimalOrNull("MaxScore");
                    x.description = r.getStringOrNull("Description");
                    x.isActive = r.getBool("IsActive");
                    return x;
                }, p("@Type", ruleType));
    }

    public void saveScoreRule(User actor, KeishinScoreRule rule) {
        db.execute("""
                UPDATE dbo.m_keishin_score_rule
                SET LowerBound = @Lo, UpperBound = @Hi, Slope = @Slope, Intercept = @Int,
                    MinScore = @Min, MaxScore = @Max, Description = @Desc
                WHERE ScoreRuleId = @Id;""",
                p("@Id", rule.scoreRuleId), p("@Lo", rule.lowerBound), p("@Hi", rule.upperBound),
                p("@Slope", rule.slope), p("@Int", rule.intercept),
                p("@Min", rule.minScore), p("@Max", rule.maxScore), p("@Desc", rule.description));

        audit.log(actor, "KEISHIN_RULE_SAVE", "KEISHIN_RULE", String.valueOf(rule.scoreRuleId),
                rule.ruleType + " " + (rule.description == null ? "" : rule.description));
    }

    /** 換算表のうち、告示の数値に入れ替えていないものの件数。 */
    public int countProvisionalRules() {
        return Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM dbo.m_keishin_score_rule WHERE IsActive = 1 AND Description LIKE N'%仮置き%';"));
    }

    /** 区分ごとの一次式を当てはめる。該当がなければ 0。 */
    private BigDecimal applyRule(List<KeishinScoreRule> rules, String ruleType, BigDecimal value) {
        return applyRule(rules, ruleType, value, null);
    }

    private BigDecimal applyRule(List<KeishinScoreRule> rules, String ruleType, BigDecimal value, String key) {
        var band = rules.stream()
                .filter(r -> Objects.equals(r.ruleType, ruleType) && (key == null || Objects.equals(r.ruleKey, key)))
                .filter(r -> r.contains(value))
                .findFirst().orElse(null);

        // 上限を超えている場合は最後の区分を使う
        if (band == null) {
            band = rules.stream()
                    .filter(r -> Objects.equals(r.ruleType, ruleType) && (key == null || Objects.equals(r.ruleKey, key)))
                    .sorted(Comparator.comparing((KeishinScoreRule r) -> r.lowerBound).reversed())
                    .findFirst().orElse(null);
        }

        return band == null ? BigDecimal.ZERO : band.apply(value);
    }

    /*================================================================
     * 経審の申請
     *==============================================================*/

    private static final String KeishinSelect = """

            SELECT KeishinId, KeishinNo, BaseDate, FiscalYear, Title, Status, AverageYears,
                   TotalSales, ScoreX1, EquityAmount, AverageProfit, ScoreX2,
                   AnalysisScoreA, ScoreY, AnalysisAgency, AnalysisDate,
                   EngineerPoints, PrimeSales, ScoreZ, ScoreW,
                   HasHealthInsurance, HasPensionInsurance, HasEmploymentInsurance, HasRetirementPlan,
                   HasLegalWelfare, HasIso9001, HasIso14001, HasEcoAction21,
                   YoungEngineerRate, ViolationCount, ScoreP, CalculatedAt, Remarks,
                   CreatedAt, CreatedByUserId, UpdatedAt, UpdatedByUserId, RowVer
            FROM dbo.t_keishin""";

    private static Keishin mapKeishin(Row r) throws SQLException {
        var k = new Keishin();
        k.keishinId = r.getInt("KeishinId");
        k.keishinNo = r.getString("KeishinNo");
        k.baseDate = r.getDate("BaseDate");
        k.fiscalYear = r.getInt("FiscalYear");
        k.title = r.getString("Title");
        k.status = r.getString("Status");
        k.averageYears = r.getByte("AverageYears");
        k.totalSales = r.getDecimal("TotalSales");
        k.scoreX1 = r.getDecimal("ScoreX1");
        k.equityAmount = r.getDecimal("EquityAmount");
        k.averageProfit = r.getDecimal("AverageProfit");
        k.scoreX2 = r.getDecimal("ScoreX2");
        k.analysisScoreA = r.getDecimal("AnalysisScoreA");
        k.scoreY = r.getDecimal("ScoreY");
        k.analysisAgency = r.getStringOrNull("AnalysisAgency");
        k.analysisDate = r.getDateOrNull("AnalysisDate");
        k.engineerPoints = r.getDecimal("EngineerPoints");
        k.primeSales = r.getDecimal("PrimeSales");
        k.scoreZ = r.getDecimal("ScoreZ");
        k.scoreW = r.getDecimal("ScoreW");
        k.hasHealthInsurance = r.getBool("HasHealthInsurance");
        k.hasPensionInsurance = r.getBool("HasPensionInsurance");
        k.hasEmploymentInsurance = r.getBool("HasEmploymentInsurance");
        k.hasRetirementPlan = r.getBool("HasRetirementPlan");
        k.hasLegalWelfare = r.getBool("HasLegalWelfare");
        k.hasIso9001 = r.getBool("HasIso9001");
        k.hasIso14001 = r.getBool("HasIso14001");
        k.hasEcoAction21 = r.getBool("HasEcoAction21");
        k.youngEngineerRate = r.getDecimal("YoungEngineerRate");
        k.violationCount = r.getInt("ViolationCount");
        k.scoreP = r.getDecimal("ScoreP");
        k.calculatedAt = r.getDateTimeOrNull("CalculatedAt");
        k.remarks = r.getStringOrNull("Remarks");
        k.createdAt = r.getDateTime("CreatedAt");
        k.createdByUserId = r.getInt("CreatedByUserId");
        k.updatedAt = r.getDateTime("UpdatedAt");
        k.updatedByUserId = r.getInt("UpdatedByUserId");
        k.rowVer = r.getBytes("RowVer");
        return k;
    }

    public List<Keishin> listKeishin() {
        return db.query(KeishinSelect + " ORDER BY BaseDate DESC, KeishinId DESC;", KeishinService::mapKeishin);
    }

    public Keishin get(int id) {
        var k = db.queryFirst(KeishinSelect + " WHERE KeishinId = @Id;", KeishinService::mapKeishin, p("@Id", id));
        if (k == null) return null;
        k.works = listWorks(id);
        k.engineers = listKeishinEngineers(id);
        return k;
    }

    public List<KeishinWork> listWorks(int keishinId) {
        return db.query("""
                SELECT w.KeishinWorkId, w.KeishinId, w.ConstTypeCode, t.ConstTypeName, w.FiscalYear,
                       w.PrimePublicAmount, w.PrimePrivateAmount, w.SubAmount, w.ProjectCount, w.IsManual
                FROM dbo.t_keishin_work w
                INNER JOIN dbo.m_construction_type t ON t.ConstTypeCode = w.ConstTypeCode
                WHERE w.KeishinId = @Id
                ORDER BY t.DisplayOrder, w.FiscalYear DESC;""",
                r -> {
                    var w = new KeishinWork();
                    w.keishinWorkId = r.getInt("KeishinWorkId");
                    w.keishinId = r.getInt("KeishinId");
                    w.constTypeCode = r.getString("ConstTypeCode");
                    w.constTypeName = r.getStringOrNull("ConstTypeName");
                    w.fiscalYear = r.getInt("FiscalYear");
                    w.primePublicAmount = r.getDecimal("PrimePublicAmount");
                    w.primePrivateAmount = r.getDecimal("PrimePrivateAmount");
                    w.subAmount = r.getDecimal("SubAmount");
                    w.projectCount = r.getInt("ProjectCount");
                    w.isManual = r.getBool("IsManual");
                    return w;
                }, p("@Id", keishinId));
    }

    public List<KeishinEngineer> listKeishinEngineers(int keishinId) {
        return db.query("""
                SELECT e.KeishinEngineerId, e.KeishinId, e.ConstTypeCode, t.ConstTypeName,
                       e.GradeCode, e.PersonCount, e.UnitPoint, e.TotalPoint
                FROM dbo.t_keishin_engineer e
                INNER JOIN dbo.m_construction_type t ON t.ConstTypeCode = e.ConstTypeCode
                WHERE e.KeishinId = @Id
                ORDER BY t.DisplayOrder, e.GradeCode;""",
                r -> {
                    var e = new KeishinEngineer();
                    e.keishinEngineerId = r.getInt("KeishinEngineerId");
                    e.keishinId = r.getInt("KeishinId");
                    e.constTypeCode = r.getString("ConstTypeCode");
                    e.constTypeName = r.getStringOrNull("ConstTypeName");
                    e.gradeCode = r.getString("GradeCode");
                    e.personCount = r.getInt("PersonCount");
                    e.unitPoint = r.getDecimal("UnitPoint");
                    e.totalPoint = r.getDecimal("TotalPoint");
                    return e;
                }, p("@Id", keishinId));
    }

    public int create(User actor, int fiscalYear, LocalDate baseDate, String title) {
        return db.inTransaction(tx -> {
            var no = NumberGenerator.nextKeishinNo(tx, baseDate);

            var id = Conv.toInt(Database.scalar(tx, """
                    INSERT INTO dbo.t_keishin (KeishinNo, BaseDate, FiscalYear, Title, Status, CreatedByUserId, UpdatedByUserId)
                    OUTPUT INSERTED.KeishinId
                    VALUES (@No, @Date, @Year, @Title, @Status, @User, @User);""",
                    p("@No", no), p("@Date", baseDate), p("@Year", fiscalYear),
                    p("@Title", title), p("@Status", Codes.KsnDraft), p("@User", actor.userId)));

            AuditService.log(tx, actor, "KEISHIN_CREATED", "KEISHIN", String.valueOf(id), no + " " + title);
            return id;
        });
    }

    public void delete(User actor, int id) {
        var k = get(id);
        if (k == null) throw new BusinessException("経審が見つかりません。");
        if (Codes.KsnSubmitted.equals(k.status))
            throw new BusinessException("提出済みの経審は削除できません。");

        db.execute("DELETE FROM dbo.t_keishin WHERE KeishinId = @Id;", p("@Id", id));
        audit.log(actor, "KEISHIN_DELETED", "KEISHIN", String.valueOf(id), k.keishinNo);
    }

    public void save(User actor, Keishin k) {
        if (!k.isEditable()) throw new BusinessException("提出済みの経審は変更できません。");

        db.execute("""
                UPDATE dbo.t_keishin
                SET Title = @Title, BaseDate = @Date, FiscalYear = @Year, AverageYears = @Avg,
                    EquityAmount = @Equity, AverageProfit = @Profit,
                    AnalysisScoreA = @A, AnalysisAgency = @Agency, AnalysisDate = @AnalysisDate,
                    HasHealthInsurance = @W1, HasPensionInsurance = @W2, HasEmploymentInsurance = @W3,
                    HasRetirementPlan = @W4, HasLegalWelfare = @W5, HasIso9001 = @W6,
                    HasIso14001 = @W7, HasEcoAction21 = @W8, ViolationCount = @W10,
                    Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE KeishinId = @Id;""",
                p("@Id", k.keishinId), p("@Title", k.title), p("@Date", k.baseDate),
                p("@Year", k.fiscalYear), p("@Avg", k.averageYears),
                p("@Equity", k.equityAmount), p("@Profit", k.averageProfit),
                p("@A", k.analysisScoreA), p("@Agency", k.analysisAgency), p("@AnalysisDate", k.analysisDate),
                p("@W1", k.hasHealthInsurance), p("@W2", k.hasPensionInsurance),
                p("@W3", k.hasEmploymentInsurance), p("@W4", k.hasRetirementPlan),
                p("@W5", k.hasLegalWelfare), p("@W6", k.hasIso9001),
                p("@W7", k.hasIso14001), p("@W8", k.hasEcoAction21), p("@W10", k.violationCount),
                p("@Remarks", k.remarks), p("@User", actor.userId));

        audit.log(actor, "KEISHIN_SAVED", "KEISHIN", String.valueOf(k.keishinId), k.title);
    }

    public void submit(User actor, int id) {
        var k = get(id);
        if (k == null) throw new BusinessException("経審が見つかりません。");
        if (Codes.KsnDraft.equals(k.status)) throw new BusinessException("先に評点を試算してください。");

        db.execute("UPDATE dbo.t_keishin SET Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User WHERE KeishinId = @Id;",
                p("@Id", id), p("@Status", Codes.KsnSubmitted), p("@User", actor.userId));
        audit.log(actor, "KEISHIN_SUBMITTED", "KEISHIN", String.valueOf(id), k.keishinNo);
    }

    /*================================================================
     * 完成工事高の集計
     *==============================================================*/

    /** 業種と年度の組 (C# のタプル (string Type, int Year))。 */
    private record TypeYear(String type, int year) { }

    /**
     * 工事マスタから、業種別・年度別の完成工事高を集計して取り込む。
     *
     * 対象は「完成した工事」で、経審の対象に印が付いているもの。
     * JV の工事は自社の出資比率をかけた額を計上する。
     * 手で直した行 (IsManual) は上書きしない。
     */
    public int collectWorks(User actor, int keishinId) {
        var k = get(keishinId);
        if (k == null) throw new BusinessException("経審が見つかりません。");
        if (!k.isEditable()) throw new BusinessException("提出済みの経審は変更できません。");

        var years = k.targetYears();

        record WorkRow(String type, int year, String orderType, boolean isPublic, BigDecimal amount, int count) { }
        var rows = db.query("""
                SELECT p.ConstTypeCode,
                       p.CompletionFiscalYear AS Y,
                       p.OrderType, p.IsPublicWork,
                       SUM(p.ContractAmount * (CASE WHEN p.IsJv = 1 THEN p.JvShareRate ELSE 100 END) / 100.0) AS Amount,
                       COUNT(*) AS Cnt
                FROM dbo.m_project p
                WHERE p.IsKeishinTarget = 1
                  AND p.ConstTypeCode IS NOT NULL
                  AND p.CompletionFiscalYear IS NOT NULL
                  AND p.Status IN (N'DONE', N'CLOSED')
                  AND p.CompletionFiscalYear IN (SELECT CAST(value AS INT) FROM STRING_SPLIT(@Years, ','))
                GROUP BY p.ConstTypeCode, p.CompletionFiscalYear, p.OrderType, p.IsPublicWork;""",
                r -> new WorkRow(r.getString("ConstTypeCode"),
                        r.getInt("Y"),
                        r.getString("OrderType"),
                        r.getBool("IsPublicWork"),
                        r.getDecimal("Amount"),
                        r.getInt("Cnt")),
                p("@Years", years.stream().map(String::valueOf).collect(Collectors.joining(","))));

        var manual = new HashSet<TypeYear>();
        for (var w : listWorks(keishinId)) {
            if (w.isManual) manual.add(new TypeYear(w.constTypeCode, w.fiscalYear));
        }

        return db.inTransaction(tx -> {
            Database.execute(tx,
                    "DELETE FROM dbo.t_keishin_work WHERE KeishinId = @Id AND IsManual = 0;",
                    p("@Id", keishinId));

            var agg = new LinkedHashMap<TypeYear, KeishinWork>();

            for (var r : rows) {
                if (manual.contains(new TypeYear(r.type(), r.year()))) continue;

                var key = new TypeYear(r.type(), r.year());
                var w = agg.get(key);
                if (w == null) {
                    w = new KeishinWork();
                    w.keishinId = keishinId;
                    w.constTypeCode = r.type();
                    w.fiscalYear = r.year();
                    agg.put(key, w);
                }

                if (Codes.OrderPrime.equals(r.orderType())) {
                    if (r.isPublic()) w.primePublicAmount = w.primePublicAmount.add(r.amount());
                    else w.primePrivateAmount = w.primePrivateAmount.add(r.amount());
                } else {
                    w.subAmount = w.subAmount.add(r.amount());
                }
                w.projectCount += r.count();
            }

            for (var w : agg.values()) {
                Database.execute(tx, """
                        INSERT INTO dbo.t_keishin_work
                         (KeishinId, ConstTypeCode, FiscalYear, PrimePublicAmount, PrimePrivateAmount, SubAmount, ProjectCount, IsManual)
                        VALUES (@Id, @Type, @Year, @Pub, @Pri, @Sub, @Cnt, 0);""",
                        p("@Id", keishinId), p("@Type", w.constTypeCode), p("@Year", w.fiscalYear),
                        p("@Pub", Dec.roundHalfUp(w.primePublicAmount, 0)),
                        p("@Pri", Dec.roundHalfUp(w.primePrivateAmount, 0)),
                        p("@Sub", Dec.roundHalfUp(w.subAmount, 0)),
                        p("@Cnt", w.projectCount));
            }

            AuditService.log(tx, actor, "KEISHIN_WORKS_COLLECTED", "KEISHIN", String.valueOf(keishinId),
                    "完成工事高を " + agg.size() + " 件集計");
            return agg.size();
        });
    }

    public void saveWork(User actor, KeishinWork w) {
        db.execute("""
                MERGE dbo.t_keishin_work WITH (HOLDLOCK) AS t
                USING (SELECT @Id AS KeishinId, @Type AS ConstTypeCode, @Year AS FiscalYear) AS s
                    ON t.KeishinId = s.KeishinId AND t.ConstTypeCode = s.ConstTypeCode AND t.FiscalYear = s.FiscalYear
                WHEN MATCHED THEN UPDATE SET
                    PrimePublicAmount = @Pub, PrimePrivateAmount = @Pri, SubAmount = @Sub, IsManual = 1
                WHEN NOT MATCHED THEN INSERT
                    (KeishinId, ConstTypeCode, FiscalYear, PrimePublicAmount, PrimePrivateAmount, SubAmount, IsManual)
                    VALUES (@Id, @Type, @Year, @Pub, @Pri, @Sub, 1);""",
                p("@Id", w.keishinId), p("@Type", w.constTypeCode), p("@Year", w.fiscalYear),
                p("@Pub", w.primePublicAmount), p("@Pri", w.primePrivateAmount), p("@Sub", w.subAmount));

        audit.log(actor, "KEISHIN_WORK_SAVED", "KEISHIN", String.valueOf(w.keishinId),
                w.constTypeCode + " " + w.fiscalYear + "年度 を手入力");
    }

    /** 技術職員名簿から、業種別・区分別の人数と点数を集計する。 */
    public int collectEngineers(User actor, int keishinId) {
        var k = get(keishinId);
        if (k == null) throw new BusinessException("経審が見つかりません。");
        if (!k.isEditable()) throw new BusinessException("提出済みの経審は変更できません。");

        var rules = listScoreRules(Codes.RuleEngineer);
        var engineers = listEngineers().stream().filter(e -> e.isEligibleAt(k.baseDate)).toList();

        record TypeGrade(String type, String grade) { }
        var agg = new LinkedHashMap<TypeGrade, Integer>();
        for (var e : engineers) {
            for (var type : e.constTypes()) {
                var key = new TypeGrade(type, e.gradeCode);
                agg.put(key, agg.getOrDefault(key, 0) + 1);
            }
        }

        return db.inTransaction(tx -> {
            Database.execute(tx, "DELETE FROM dbo.t_keishin_engineer WHERE KeishinId = @Id;",
                    p("@Id", keishinId));

            for (var entry : agg.entrySet()) {
                var type = entry.getKey().type();
                var grade = entry.getKey().grade();
                var count = entry.getValue();
                var unit = rules.stream().filter(r -> Objects.equals(r.ruleKey, grade)).map(r -> r.intercept)
                        .findFirst().orElse(BigDecimal.ONE);
                Database.execute(tx, """
                        INSERT INTO dbo.t_keishin_engineer (KeishinId, ConstTypeCode, GradeCode, PersonCount, UnitPoint, TotalPoint)
                        VALUES (@Id, @Type, @Grade, @Cnt, @Unit, @Total);""",
                        p("@Id", keishinId), p("@Type", type), p("@Grade", grade),
                        p("@Cnt", count), p("@Unit", unit), p("@Total", unit.multiply(BigDecimal.valueOf(count))));
            }

            // 若年技術者の比率も一緒に入れておく
            var young = engineers.stream().filter(e -> e.isYoungAt(k.baseDate)).count();
            var rate = engineers.isEmpty() ? BigDecimal.ZERO
                    : Dec.round(Dec.div(BigDecimal.valueOf(young).multiply(Dec.HUNDRED), BigDecimal.valueOf(engineers.size())), 4);

            Database.execute(tx,
                    "UPDATE dbo.t_keishin SET YoungEngineerRate = @Rate WHERE KeishinId = @Id;",
                    p("@Id", keishinId), p("@Rate", rate));

            AuditService.log(tx, actor, "KEISHIN_ENGINEERS_COLLECTED", "KEISHIN", String.valueOf(keishinId),
                    "技術職員 " + engineers.size() + " 名 / 区分 " + agg.size() + " 件");
            return agg.size();
        });
    }

    /*================================================================
     * 評点の計算
     *==============================================================*/

    /**
     * X1 / X2 / Y / Z / W から総合評定値 P を求める。
     *
     *   P = 0.25 X1 + 0.15 X2 + 0.20 Y + 0.25 Z + 0.15 W
     *
     * 金額は千円単位で換算表に当てる。
     */
    public KeishinBreakdown calculate(User actor, int keishinId) {
        var k = get(keishinId);
        if (k == null) throw new BusinessException("経審が見つかりません。");
        if (!k.isEditable()) throw new BusinessException("提出済みの経審は変更できません。");

        var rules = listScoreRules();
        var b = new KeishinBreakdown();

        /*--- X1 : 完成工事高 (平均) ---*/
        var avgYears = new HashSet<>(k.averageTargetYears());
        var target = k.works.stream().filter(w -> avgYears.contains(w.fiscalYear)).toList();
        var divisor = BigDecimal.valueOf(Math.max(1, k.averageYears));
        var totalSales = Dec.div(Dec.sum(target, KeishinWork::totalAmount), divisor);
        var primeSales = Dec.div(Dec.sum(target, KeishinWork::primeAmount), divisor);

        b.x1 = applyRule(rules, Codes.RuleX1Sales, toThousand(totalSales));

        /*--- X2 : 自己資本額と平均利益額 ---*/
        var x2Capital = applyRule(rules, Codes.RuleX2Capital, toThousand(k.equityAmount));
        var x2Profit = applyRule(rules, Codes.RuleX2Profit, toThousand(k.averageProfit));
        b.x2 = Dec.roundHalfUp(Dec.div(x2Capital.add(x2Profit), BigDecimal.valueOf(2)), 0);

        /*--- Y : 経営状況分析 ---*/
        b.y = applyRule(rules, Codes.RuleYScore, k.analysisScoreA);
        if (k.analysisScoreA.signum() == 0)
            b.notes.add("経営状況分析の A 点が入っていません。登録経営状況分析機関の通知書の値を入れてください。");

        /*--- Z : 技術力 ---*/
        var engineerPoints = Dec.sum(k.engineers, e -> e.totalPoint);
        var zEngineer = applyRule(rules, Codes.RuleZEngineer, engineerPoints);
        var zSales = applyRule(rules, Codes.RuleZSales, toThousand(primeSales));
        b.z = Dec.roundHalfUp(zEngineer.multiply(new BigDecimal("0.8")).add(zSales.multiply(new BigDecimal("0.2"))), 0);

        /*--- W : その他審査項目 ---*/
        var w = BigDecimal.ZERO;

        if (!k.hasHealthInsurance) w = w.add(item(rules, "HEALTH"));
        if (!k.hasPensionInsurance) w = w.add(item(rules, "PENSION"));
        if (!k.hasEmploymentInsurance) w = w.add(item(rules, "EMPLOYMENT"));
        if (k.hasRetirementPlan) w = w.add(item(rules, "RETIREMENT"));
        if (k.hasLegalWelfare) w = w.add(item(rules, "WELFARE"));
        if (k.hasIso9001) w = w.add(item(rules, "ISO9001"));
        if (k.hasIso14001) w = w.add(item(rules, "ISO14001"));
        if (k.hasEcoAction21) w = w.add(item(rules, "ECOACTION"));
        if (k.youngEngineerRate.compareTo(BigDecimal.valueOf(15)) >= 0) w = w.add(item(rules, "YOUNG"));
        if (k.violationCount > 0) w = w.add(item(rules, "VIOLATION").multiply(BigDecimal.valueOf(k.violationCount)));

        var scale = item(rules, "SCALE");
        b.w = Dec.roundHalfUp(w.multiply(scale.signum() == 0 ? BigDecimal.ONE : scale), 0);

        /*--- P : 総合評定値 ---*/
        b.p = Dec.roundHalfUp(
                new BigDecimal("0.25").multiply(b.x1)
                        .add(new BigDecimal("0.15").multiply(b.x2))
                        .add(new BigDecimal("0.20").multiply(b.y))
                        .add(new BigDecimal("0.25").multiply(b.z))
                        .add(new BigDecimal("0.15").multiply(b.w)),
                0);

        var provisional = countProvisionalRules();
        if (provisional > 0)
            b.notes.add("評点の換算表に、告示の数値へ入れ替えていない行が " + provisional + " 件あります。"
                    + "この試算はそのまま申請には使えません。");

        db.execute("""
                UPDATE dbo.t_keishin
                SET TotalSales = @Sales, ScoreX1 = @X1, ScoreX2 = @X2, ScoreY = @Y,
                    EngineerPoints = @EP, PrimeSales = @PS, ScoreZ = @Z, ScoreW = @W, ScoreP = @P,
                    Status = @Status, CalculatedAt = SYSDATETIME(), UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE KeishinId = @Id;""",
                p("@Id", keishinId), p("@Sales", Dec.roundHalfUp(totalSales, 0)),
                p("@X1", b.x1), p("@X2", b.x2), p("@Y", b.y),
                p("@EP", engineerPoints), p("@PS", Dec.roundHalfUp(primeSales, 0)),
                p("@Z", b.z), p("@W", b.w), p("@P", b.p),
                p("@Status", Codes.KsnCalculated), p("@User", actor.userId));

        audit.log(actor, "KEISHIN_CALCULATED", "KEISHIN", String.valueOf(keishinId),
                "P=" + b.p.toPlainString() + " (X1=" + b.x1.toPlainString() + " X2=" + b.x2.toPlainString()
                        + " Y=" + b.y.toPlainString() + " Z=" + b.z.toPlainString() + " W=" + b.w.toPlainString() + ")");

        return b;
    }

    /** W の加点・減点 1 項目 (C# のローカル関数 Item)。 */
    private static BigDecimal item(List<KeishinScoreRule> rules, String key) {
        return rules.stream()
                .filter(r -> Codes.RuleWItem.equals(r.ruleType) && Objects.equals(r.ruleKey, key))
                .map(r -> r.intercept)
                .findFirst().orElse(BigDecimal.ZERO);
    }

    private static BigDecimal toThousand(BigDecimal yen) {
        return Dec.roundHalfUp(Dec.div(yen, BigDecimal.valueOf(1000)), 0);
    }

    /*================================================================
     * 帳票
     *==============================================================*/

    /** 工事経歴書 (様式第二号) の元になる工事の一覧。 */
    public List<KeishinProjectRow> getProjectHistory(int fiscalYear) {
        return getProjectHistory(fiscalYear, null);
    }

    public List<KeishinProjectRow> getProjectHistory(int fiscalYear, String constTypeCode) {
        return db.query("""
                SELECT p.ProjectCode, p.ProjectName, pt.PartnerName, p.ConstTypeCode, ct.ConstTypeName,
                       p.OrderType, p.IsPublicWork, p.IsJv, p.SiteAddress, p.StartDate, p.ActualEndDate,
                       p.ContractAmount * (CASE WHEN p.IsJv = 1 THEN p.JvShareRate ELSE 100 END) / 100.0 AS Amount,
                       p.CompletionFiscalYear, e.EngineerName, p.EngineerRole
                FROM dbo.m_project p
                LEFT JOIN dbo.m_partner pt ON pt.PartnerCode = p.PartnerCode
                LEFT JOIN dbo.m_construction_type ct ON ct.ConstTypeCode = p.ConstTypeCode
                LEFT JOIN dbo.m_engineer e ON e.EngineerId = p.ChiefEngineerId
                WHERE p.IsKeishinTarget = 1
                  AND p.Status IN (N'DONE', N'CLOSED')
                  AND (@Year = 0 OR p.CompletionFiscalYear = @Year)
                  AND (@Type IS NULL OR p.ConstTypeCode = @Type)
                ORDER BY p.ContractAmount DESC;""",
                r -> {
                    var x = new KeishinProjectRow();
                    x.projectCode = r.getString("ProjectCode");
                    x.projectName = r.getString("ProjectName");
                    x.partnerName = r.getStringOrNull("PartnerName");
                    x.constTypeCode = r.getStringOrNull("ConstTypeCode");
                    x.constTypeName = r.getStringOrNull("ConstTypeName");
                    x.orderType = r.getString("OrderType");
                    x.isPublicWork = r.getBool("IsPublicWork");
                    x.isJv = r.getBool("IsJv");
                    x.siteAddress = r.getStringOrNull("SiteAddress");
                    x.startDate = r.getDateOrNull("StartDate");
                    x.actualEndDate = r.getDateOrNull("ActualEndDate");
                    x.contractAmount = r.getDecimal("Amount");
                    x.completionFiscalYear = r.getIntOrNull("CompletionFiscalYear");
                    x.chiefEngineerName = r.getStringOrNull("EngineerName");
                    x.engineerRole = r.getStringOrNull("EngineerRole");
                    return x;
                }, p("@Year", fiscalYear), p("@Type", constTypeCode));
    }
}
