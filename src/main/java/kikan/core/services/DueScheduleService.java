package kikan.core.services;

import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.DueFilter;
import kikan.core.models.DueInstrumentRow;
import kikan.core.models.DuePartnerRow;
import kikan.core.models.DueScheduleRow;
import kikan.core.models.DueSummaryRow;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 期日管理・資金繰り。
 *
 * 入金 (請求書・受取証書) と支払 (債務・支払証書) の期日を 1 つに並べ、
 * 「いつ、いくら出入りするか」を見えるようにする。
 *
 * 明細はビュー v_due_schedule が持っている。
 * ここは、そのビューを期間・単位 (月/週) でまとめ直すだけ。
 * 集計と明細で条件がずれないよう、どちらも同じ WHERE を通す。
 */
public final class DueScheduleService {
    private final Database db;

    public DueScheduleService(Database db) {
        this.db = db;
    }

    /** 期日の明細 1 行ぶん。集計もドリルダウンも、この形で返す。 */
    private static final String DueSelect = """

            SELECT d.Direction, d.SourceType, d.SourceId, d.SourceNo, d.DueDate,
                   d.PartnerCode, d.InstrumentType, d.Amount,
                   p.PartnerName,
                   d.Description
            FROM dbo.v_due_schedule d
            LEFT JOIN dbo.m_partner p ON p.PartnerCode = d.PartnerCode""";

    /** 集計と明細で同じ条件を使うため、1 か所に置く。 */
    private static final String DueWhere = """

            WHERE (@From IS NULL OR d.DueDate >= @From)
              AND (@To   IS NULL OR d.DueDate <= @To)
              AND (@Dir  IS NULL OR d.Direction = @Dir)
              AND (@Partner IS NULL OR d.PartnerCode = @Partner)
              AND (@Inst IS NULL OR d.InstrumentType = @Inst)""";

    private static Database.Param[] params(DueFilter f) {
        return new Database.Param[] {
            p("@From", f.from),
            p("@To", f.to),
            p("@Dir", f.direction),
            p("@Partner", f.partnerCode),
            p("@Inst", f.instrumentType),
        };
    }

    private static DueScheduleRow mapRow(Row r) throws SQLException {
        var x = new DueScheduleRow();
        x.direction = r.getString("Direction");
        x.sourceType = r.getString("SourceType");
        x.sourceId = r.getInt("SourceId");
        x.sourceNo = r.getString("SourceNo");
        x.dueDate = r.getDate("DueDate");
        x.partnerCode = r.getStringOrNull("PartnerCode");
        x.partnerName = r.getStringOrNull("PartnerName");
        x.instrumentType = r.getString("InstrumentType");
        x.amount = r.getDecimal("Amount");
        x.description = r.getStringOrNull("Description");
        return x;
    }

    /** 期日の一覧 (明細)。集計からのドリルダウン先にもなる。 */
    public List<DueScheduleRow> list(DueFilter f) {
        return db.query(DueSelect + DueWhere + "\nORDER BY d.DueDate, d.Direction DESC, d.SourceNo;",
                DueScheduleService::mapRow, params(f));
    }

    /**
     * 月別 / 週別のまとめ。
     * ビューには期日が来ていないものしか入っていないため、これは予定であって実績ではない。
     */
    public List<DueSummaryRow> summary(DueFilter f) {
        var unit = "WEEK".equals(f.unit) ? "WEEK" : "MONTH";

        /* 期の切り出し方だけが違うので、その部分を差し替える。
           週は DATEFIRST に左右されないよう、基準日からの日数で月曜に丸める。 */
        var bucket = unit.equals("WEEK")
                ? "CONVERT(DATE, DATEADD(DAY, -((DATEDIFF(DAY, '19000101', d.DueDate)) % 7), d.DueDate))"
                : "DATEFROMPARTS(YEAR(d.DueDate), MONTH(d.DueDate), 1)";

        var rows = db.query("\n"
                + "SELECT " + bucket + " AS Bucket,\n"
                + "       SUM(CASE WHEN d.Direction = N'IN'  THEN d.Amount ELSE 0 END) AS InAmount,\n"
                + "       SUM(CASE WHEN d.Direction = N'OUT' THEN d.Amount ELSE 0 END) AS OutAmount,\n"
                + "       SUM(CASE WHEN d.Direction = N'IN'  THEN 1 ELSE 0 END) AS InCount,\n"
                + "       SUM(CASE WHEN d.Direction = N'OUT' THEN 1 ELSE 0 END) AS OutCount\n"
                + "FROM dbo.v_due_schedule d\n"
                + DueWhere + "\n"
                + "GROUP BY " + bucket + "\n"
                + "ORDER BY Bucket;", r -> {
            var x = new DueSummaryRow();
            x.bucket = r.getDate("Bucket");
            x.unit = unit;
            x.inAmount = r.getDecimal("InAmount");
            x.outAmount = r.getDecimal("OutAmount");
            x.inCount = r.getInt("InCount");
            x.outCount = r.getInt("OutCount");
            return x;
        }, params(f));

        /* 残高の推移は、並べ直したあとでないと出せないのでここで足す */
        var running = f.openingBalance;
        for (var row : rows) {
            running = running.add(row.netAmount());
            row.balance = running;
        }

        return rows;
    }

    /** 取引先ごとのまとめ。誰からいくら入り、誰へいくら出るか。 */
    public List<DuePartnerRow> byPartner(DueFilter f) {
        return db.query("\n"
                + "SELECT d.PartnerCode,\n"
                + "       MAX(p.PartnerName) AS PartnerName,\n"
                + "       SUM(CASE WHEN d.Direction = N'IN'  THEN d.Amount ELSE 0 END) AS InAmount,\n"
                + "       SUM(CASE WHEN d.Direction = N'OUT' THEN d.Amount ELSE 0 END) AS OutAmount,\n"
                + "       MIN(d.DueDate) AS NextDueDate,\n"
                + "       COUNT(*) AS Cnt\n"
                + "FROM dbo.v_due_schedule d\n"
                + "LEFT JOIN dbo.m_partner p ON p.PartnerCode = d.PartnerCode\n"
                + DueWhere + "\n"
                + "GROUP BY d.PartnerCode\n"
                + "ORDER BY SUM(d.Amount) DESC;", r -> {
            var x = new DuePartnerRow();
            x.partnerCode = r.getStringOrNull("PartnerCode");
            var name = r.getStringOrNull("PartnerName");
            x.partnerName = name != null ? name : "(取引先なし)";
            x.inAmount = r.getDecimal("InAmount");
            x.outAmount = r.getDecimal("OutAmount");
            x.nextDueDate = r.getDate("NextDueDate");
            x.count = r.getInt("Cnt");
            return x;
        }, params(f));
    }

    /** 決済手段ごとのまとめ。振込と手形の比率を見るのに使う。 */
    public List<DueInstrumentRow> byInstrument(DueFilter f) {
        return db.query("\n"
                + "SELECT d.Direction, d.InstrumentType, SUM(d.Amount) AS Amount, COUNT(*) AS Cnt\n"
                + "FROM dbo.v_due_schedule d\n"
                + DueWhere + "\n"
                + "GROUP BY d.Direction, d.InstrumentType\n"
                + "ORDER BY d.Direction DESC, SUM(d.Amount) DESC;", r -> {
            var x = new DueInstrumentRow();
            x.direction = r.getString("Direction");
            x.instrumentType = r.getString("InstrumentType");
            x.amount = r.getDecimal("Amount");
            x.count = r.getInt("Cnt");
            return x;
        }, params(f));
    }

    /**
     * 期日が近いもの・過ぎたもの。画面の上に出す注意書きに使う。
     */
    public List<DueScheduleRow> alerts(LocalDate asOf) {
        return alerts(asOf, 14);
    }

    /**
     * 期日が近いもの・過ぎたもの。画面の上に出す注意書きに使う。
     */
    public List<DueScheduleRow> alerts(LocalDate asOf, int alertDays) {
        return db.query(DueSelect + """

                WHERE d.DueDate <= DATEADD(DAY, @Days, @AsOf)
                ORDER BY d.DueDate, d.Direction DESC;""",
                DueScheduleService::mapRow, p("@AsOf", asOf), p("@Days", alertDays));
    }
}
