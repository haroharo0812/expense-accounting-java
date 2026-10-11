package kikan.core.services;

import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.BiLayout;
import kikan.core.models.BiLayoutCard;
import kikan.core.models.BiMetricCatalog;
import kikan.core.models.ChartKinds;
import kikan.core.models.ColumnAligns;
import kikan.core.models.PaperSize;
import kikan.core.models.ReportCatalog;
import kikan.core.models.ReportLayout;
import kikan.core.models.ReportLayoutColumn;
import kikan.core.models.User;
import kikan.core.models.ValueFormats;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 表示レイアウトの保存と読み出し。
 *
 * BI 画面のカードの並びと、帳票の列・用紙の設定を扱う。
 * どちらも「全社の既定」と「利用者ごと」の 2 段になっていて、
 * 利用者の設定があればそちらを使う。
 *
 * どこにも設定が無ければカタログ (BiMetricCatalog / ReportCatalog) の
 * 既定を返す。だから、この表が空のままでも画面は今までどおり動く。
 */
public final class LayoutService {
    private final Database db;
    private final AuditService audit;

    public LayoutService(Database db) {
        this(db, null);
    }

    public LayoutService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * BI 画面
     *==============================================================*/

    private static final String BiSelect = """

            SELECT LayoutId, LayoutName, OwnerUserId, Description,
                   ColumnCount, CardHeight, ShowKpi, IsDefault, UpdatedAt
            FROM dbo.m_bi_layout""";

    private static BiLayout mapBi(Row r) throws SQLException {
        var l = new BiLayout();
        l.layoutId = r.getInt("LayoutId");
        l.layoutName = r.getString("LayoutName");
        l.ownerUserId = r.getIntOrNull("OwnerUserId");
        l.description = r.getStringOrNull("Description");
        l.columnCount = r.getInt("ColumnCount");
        l.cardHeight = r.getInt("CardHeight");
        l.showKpi = r.getBool("ShowKpi");
        l.isDefault = r.getBool("IsDefault");
        l.updatedAt = r.getDateTime("UpdatedAt");
        return l;
    }

    private static BiLayoutCard mapBiCard(Row r) throws SQLException {
        var c = new BiLayoutCard();
        c.cardNo = r.getInt("CardNo");
        c.metricKey = r.getString("MetricKey");
        c.title = r.getStringOrNull("Title");
        c.chartKind = r.getString("ChartKind");
        c.topN = r.getInt("TopN");
        c.columnSpan = r.getInt("ColumnSpan");
        c.showLegend = r.getBool("ShowLegend");
        c.showValue = r.getBool("ShowValue");
        c.sortMode = r.getString("SortMode");
        c.displayOrder = r.getInt("DisplayOrder");
        c.isVisible = r.getBool("IsVisible");
        return c;
    }

    /** その利用者が選べる BI レイアウト (自分のもの + 全社の既定)。 */
    public List<BiLayout> listBiLayouts(Integer userId) {
        var list = db.query(
                BiSelect + """

                WHERE OwnerUserId IS NULL OR OwnerUserId = @User
                ORDER BY CASE WHEN OwnerUserId IS NULL THEN 1 ELSE 0 END, LayoutName;""",
                LayoutService::mapBi, p("@User", userId));

        for (var l : list) l.cards = loadBiCards(l.layoutId);
        return list;
    }

    private List<BiLayoutCard> loadBiCards(int layoutId) {
        return db.query("""

                SELECT CardNo, MetricKey, Title, ChartKind, TopN, ColumnSpan,
                       ShowLegend, ShowValue, SortMode, DisplayOrder, IsVisible
                FROM dbo.m_bi_layout_card
                WHERE LayoutId = @Id
                ORDER BY DisplayOrder, CardNo;""", LayoutService::mapBiCard, p("@Id", layoutId));
    }

    public BiLayout getBiLayout(int layoutId) {
        var layout = db.queryFirst(BiSelect + " WHERE LayoutId = @Id;", LayoutService::mapBi, p("@Id", layoutId));
        if (layout != null) layout.cards = loadBiCards(layoutId);
        return layout;
    }

    /**
     * その利用者が実際に使う BI レイアウト。
     * 自分の既定 → 自分の 1 つめ → 全社の既定 → 全社の 1 つめ → カタログの既定。
     */
    public BiLayout resolveBiLayout(Integer userId) {
        var all = listBiLayouts(userId);

        var mine = all.stream().filter(l -> userId != null && Objects.equals(l.ownerUserId, userId)).toList();
        var common = all.stream().filter(l -> l.ownerUserId == null).toList();

        var chosen = mine.stream().filter(l -> l.isDefault).findFirst()
                .or(() -> mine.stream().findFirst())
                .or(() -> common.stream().filter(l -> l.isDefault).findFirst())
                .or(() -> common.stream().findFirst())
                .orElse(null);

        if (chosen != null && !chosen.cards.isEmpty()) return chosen;

        var def = new BiLayout();
        def.layoutName = "既定";
        def.cards = BiMetricCatalog.defaultCards();
        return def;
    }

    public int saveBiLayout(BiLayout layout) {
        return saveBiLayout(layout, null);
    }

    /** BI レイアウトを保存する。LayoutId が 0 なら新規。 */
    public int saveBiLayout(BiLayout layout, User user) {
        validate(layout);

        return db.inTransaction((DbTx tx) -> {
            int id;
            if (layout.layoutId == 0) {
                id = Conv.toInt(Database.scalar(tx, """

                        INSERT INTO dbo.m_bi_layout
                         (LayoutName, OwnerUserId, Description, ColumnCount, CardHeight, ShowKpi, IsDefault)
                        OUTPUT INSERTED.LayoutId
                        VALUES (@Name, @Owner, @Desc, @Cols, @Height, @Kpi, @Def);""",
                        p("@Name", layout.layoutName),
                        p("@Owner", layout.ownerUserId),
                        p("@Desc", layout.description),
                        p("@Cols", layout.columnCount),
                        p("@Height", layout.cardHeight),
                        p("@Kpi", layout.showKpi),
                        p("@Def", layout.isDefault)));
            } else {
                id = layout.layoutId;
                Database.execute(tx, """

                        UPDATE dbo.m_bi_layout
                           SET LayoutName = @Name, Description = @Desc, ColumnCount = @Cols,
                               CardHeight = @Height, ShowKpi = @Kpi, IsDefault = @Def, UpdatedAt = SYSDATETIME()
                         WHERE LayoutId = @Id;""",
                        p("@Id", id),
                        p("@Name", layout.layoutName),
                        p("@Desc", layout.description),
                        p("@Cols", layout.columnCount),
                        p("@Height", layout.cardHeight),
                        p("@Kpi", layout.showKpi),
                        p("@Def", layout.isDefault));
            }

            /* 既定は持ち主ごとに 1 つ。ほかを降ろす */
            if (layout.isDefault) {
                Database.execute(tx, """

                        UPDATE dbo.m_bi_layout SET IsDefault = 0
                         WHERE LayoutId <> @Id
                           AND ((@Owner IS NULL AND OwnerUserId IS NULL) OR OwnerUserId = @Owner);""",
                        p("@Id", id), p("@Owner", layout.ownerUserId));
            }

            /* カードは作り直す。数が減ることもあるため、消してから入れ直す */
            Database.execute(tx, "DELETE FROM dbo.m_bi_layout_card WHERE LayoutId = @Id;", p("@Id", id));

            var no = 0;
            for (var c : layout.cards) {
                no++;
                Database.execute(tx, """

                        INSERT INTO dbo.m_bi_layout_card
                         (LayoutId, CardNo, MetricKey, Title, ChartKind, TopN, ColumnSpan,
                          ShowLegend, ShowValue, SortMode, DisplayOrder, IsVisible)
                        VALUES (@Id, @No, @Metric, @Title, @Kind, @Top, @Span, @Legend, @Value, @Sort, @Order, @Vis);""",
                        p("@Id", id), p("@No", no),
                        p("@Metric", c.metricKey),
                        p("@Title", c.title == null || c.title.isBlank() ? null : c.title),
                        p("@Kind", c.chartKind),
                        p("@Top", c.topN),
                        p("@Span", c.columnSpan),
                        p("@Legend", c.showLegend),
                        p("@Value", c.showValue),
                        p("@Sort", c.sortMode),
                        p("@Order", c.displayOrder == 0 ? no * 10 : c.displayOrder),
                        p("@Vis", c.isVisible));
            }

            if (audit != null)
                audit.log(user, "BI_LAYOUT_SAVE", "m_bi_layout", String.valueOf(id),
                        layout.layoutName + " / カード " + layout.cards.stream().filter(c -> c.isVisible).count() + " 枚");
            return id;
        });
    }

    public void deleteBiLayout(int layoutId) {
        deleteBiLayout(layoutId, null);
    }

    public void deleteBiLayout(int layoutId, User user) {
        db.execute("DELETE FROM dbo.m_bi_layout WHERE LayoutId = @Id;", p("@Id", layoutId));
        if (audit != null) audit.log(user, "BI_LAYOUT_DELETE", "m_bi_layout", String.valueOf(layoutId));
    }

    private static void validate(BiLayout layout) {
        if (layout.layoutName == null || layout.layoutName.isBlank())
            throw new BusinessException("レイアウトの名前を入れてください。");

        if (layout.columnCount < 1 || layout.columnCount > 3)
            throw new BusinessException("横に並べる枚数は 1 〜 3 で指定してください。");

        if (layout.cardHeight < 140 || layout.cardHeight > 800)
            throw new BusinessException("カードの高さは 140 〜 800 で指定してください。");

        if (layout.cards.stream().noneMatch(c -> c.isVisible))
            throw new BusinessException("表示するカードが 1 枚もありません。");

        for (var c : layout.cards) {
            var metric = BiMetricCatalog.find(c.metricKey);
            if (metric == null) throw new BusinessException("知らない指標です : " + c.metricKey);

            if (!Arrays.asList(metric.allowedKinds).contains(c.chartKind))
                throw new BusinessException(
                        metric.name + " は " + ChartKinds.name(c.chartKind) + " では出せません。");

            if (c.columnSpan > layout.columnCount)
                throw new BusinessException(
                        metric.name + " の占める列数 (" + c.columnSpan + ") が、並べる枚数 (" + layout.columnCount + ") を超えています。");
        }
    }

    /*================================================================
     * 帳票
     *==============================================================*/

    private static final String ReportSelect = """

            SELECT LayoutId, ReportKey, LayoutName, OwnerUserId, Title,
                   PaperSize, Orientation, MarginTopMm, MarginBottomMm, MarginLeftMm, MarginRightMm,
                   FontSize, HeaderText, FooterText, ShowCompanyName, ShowPrintedAt, ShowPageNo,
                   RepeatHeader, ZebraStripe, GridLines, ShowTotalRow, IsDefault, UpdatedAt
            FROM dbo.m_report_layout""";

    private static ReportLayout mapReport(Row r) throws SQLException {
        var l = new ReportLayout();
        l.layoutId = r.getInt("LayoutId");
        l.reportKey = r.getString("ReportKey");
        l.layoutName = r.getString("LayoutName");
        l.ownerUserId = r.getIntOrNull("OwnerUserId");
        l.title = r.getStringOrNull("Title");
        l.paperSize = r.getString("PaperSize");
        l.orientation = r.getString("Orientation");
        l.marginTopMm = r.getInt("MarginTopMm");
        l.marginBottomMm = r.getInt("MarginBottomMm");
        l.marginLeftMm = r.getInt("MarginLeftMm");
        l.marginRightMm = r.getInt("MarginRightMm");
        l.fontSize = r.getDecimal("FontSize");
        l.headerText = r.getStringOrNull("HeaderText");
        l.footerText = r.getStringOrNull("FooterText");
        l.showCompanyName = r.getBool("ShowCompanyName");
        l.showPrintedAt = r.getBool("ShowPrintedAt");
        l.showPageNo = r.getBool("ShowPageNo");
        l.repeatHeader = r.getBool("RepeatHeader");
        l.zebraStripe = r.getBool("ZebraStripe");
        l.gridLines = r.getBool("GridLines");
        l.showTotalRow = r.getBool("ShowTotalRow");
        l.isDefault = r.getBool("IsDefault");
        l.updatedAt = r.getDateTime("UpdatedAt");
        return l;
    }

    private static ReportLayoutColumn mapReportColumn(Row r) throws SQLException {
        var c = new ReportLayoutColumn();
        c.columnKey = r.getString("ColumnKey");
        c.caption = r.getStringOrNull("Caption");
        c.displayOrder = r.getInt("DisplayOrder");
        c.widthMm = r.getDecimal("WidthMm");
        c.align = r.getString("Align");
        c.valueFormat = r.getString("ValueFormat");
        c.isVisible = r.getBool("IsVisible");
        c.isTotal = r.getBool("IsTotal");
        return c;
    }

    public List<ReportLayout> listReportLayouts(String reportKey, Integer userId) {
        var list = db.query(
                ReportSelect + """

                WHERE ReportKey = @Key
                  AND (OwnerUserId IS NULL OR OwnerUserId = @User)
                ORDER BY CASE WHEN OwnerUserId IS NULL THEN 1 ELSE 0 END, LayoutName;""",
                LayoutService::mapReport, p("@Key", reportKey), p("@User", userId));

        for (var l : list) l.columns = loadReportColumns(l.layoutId);
        return list;
    }

    private List<ReportLayoutColumn> loadReportColumns(int layoutId) {
        return db.query("""

                SELECT ColumnKey, Caption, DisplayOrder, WidthMm, Align, ValueFormat, IsVisible, IsTotal
                FROM dbo.m_report_layout_column
                WHERE LayoutId = @Id
                ORDER BY DisplayOrder, ColumnKey;""", LayoutService::mapReportColumn, p("@Id", layoutId));
    }

    public ReportLayout getReportLayout(int layoutId) {
        var layout = db.queryFirst(ReportSelect + " WHERE LayoutId = @Id;", LayoutService::mapReport, p("@Id", layoutId));
        if (layout != null) layout.columns = loadReportColumns(layoutId);
        return layout;
    }

    /**
     * その帳票で実際に使うレイアウト。
     * 自分の既定 → 自分の 1 つめ → 全社の既定 → 全社の 1 つめ → カタログの既定。
     *
     * カタログに列が増えていた場合は、保存済みのレイアウトに足して返す
     * (増えた列は隠しておく。設定画面で出せる)。
     */
    public ReportLayout resolveReportLayout(String reportKey, Integer userId) {
        var all = listReportLayouts(reportKey, userId);

        var mine = all.stream().filter(l -> userId != null && Objects.equals(l.ownerUserId, userId)).toList();
        var common = all.stream().filter(l -> l.ownerUserId == null).toList();

        var chosen = mine.stream().filter(l -> l.isDefault).findFirst()
                .or(() -> mine.stream().findFirst())
                .or(() -> common.stream().filter(l -> l.isDefault).findFirst())
                .or(() -> common.stream().findFirst())
                .orElse(null);

        if (chosen == null || chosen.columns.isEmpty())
            return ReportCatalog.defaultLayout(reportKey);

        return mergeWithCatalog(chosen);
    }

    /**
     * 保存済みのレイアウトと、いまのカタログを突き合わせる。
     *
     *   ・カタログに増えた列 → 隠した状態で足す (設定画面で出せる)
     *   ・カタログから消えた列 → 落とす (出しても値が無い)
     */
    public static ReportLayout mergeWithCatalog(ReportLayout saved) {
        var def = ReportCatalog.find(saved.reportKey);
        if (def == null) return saved;

        var merged = saved.clone();
        var known = Arrays.stream(def.columns).map(c -> c.key).collect(Collectors.toCollection(HashSet::new));

        merged.columns.removeIf(c -> !known.contains(c.columnKey));

        var maxOrder = merged.columns.isEmpty() ? 0 : merged.columns.stream().mapToInt(c -> c.displayOrder).max().orElse(0);
        for (var c : def.columns) {
            if (merged.columns.stream().anyMatch(x -> x.columnKey.equals(c.key))) continue;

            maxOrder += 10;
            var col = new ReportLayoutColumn();
            col.columnKey = c.key;
            col.caption = c.caption;
            col.displayOrder = maxOrder;
            col.widthMm = c.widthMm;
            col.align = c.align;
            col.valueFormat = c.valueFormat;
            col.isVisible = false;
            col.isTotal = c.isTotal;
            merged.columns.add(col);
        }
        return merged;
    }

    public int saveReportLayout(ReportLayout layout) {
        return saveReportLayout(layout, null);
    }

    public int saveReportLayout(ReportLayout layout, User user) {
        validateReport(layout);

        return db.inTransaction((DbTx tx) -> {
            int id;
            if (layout.layoutId == 0) {
                id = Conv.toInt(Database.scalar(tx, """

                        INSERT INTO dbo.m_report_layout
                         (ReportKey, LayoutName, OwnerUserId, Title, PaperSize, Orientation,
                          MarginTopMm, MarginBottomMm, MarginLeftMm, MarginRightMm, FontSize,
                          HeaderText, FooterText, ShowCompanyName, ShowPrintedAt, ShowPageNo,
                          RepeatHeader, ZebraStripe, GridLines, ShowTotalRow, IsDefault)
                        OUTPUT INSERTED.LayoutId
                        VALUES (@Key, @Name, @Owner, @Title, @Paper, @Orient,
                                @MT, @MB, @ML, @MR, @Font,
                                @Header, @Footer, @Comp, @Printed, @PageNo,
                                @Repeat, @Zebra, @Grid, @Total, @Def);""",
                        reportParams(layout)));
            } else {
                id = layout.layoutId;
                var ps = reportParams(layout);
                var all = Arrays.copyOf(ps, ps.length + 1);
                all[ps.length] = p("@Id", id);
                Database.execute(tx, """

                        UPDATE dbo.m_report_layout
                           SET LayoutName = @Name, Title = @Title, PaperSize = @Paper, Orientation = @Orient,
                               MarginTopMm = @MT, MarginBottomMm = @MB, MarginLeftMm = @ML, MarginRightMm = @MR,
                               FontSize = @Font, HeaderText = @Header, FooterText = @Footer,
                               ShowCompanyName = @Comp, ShowPrintedAt = @Printed, ShowPageNo = @PageNo,
                               RepeatHeader = @Repeat, ZebraStripe = @Zebra, GridLines = @Grid,
                               ShowTotalRow = @Total, IsDefault = @Def, UpdatedAt = SYSDATETIME()
                         WHERE LayoutId = @Id;""",
                        all);
            }

            if (layout.isDefault) {
                Database.execute(tx, """

                        UPDATE dbo.m_report_layout SET IsDefault = 0
                         WHERE LayoutId <> @Id AND ReportKey = @Key
                           AND ((@Owner IS NULL AND OwnerUserId IS NULL) OR OwnerUserId = @Owner);""",
                        p("@Id", id), p("@Key", layout.reportKey), p("@Owner", layout.ownerUserId));
            }

            Database.execute(tx,
                    "DELETE FROM dbo.m_report_layout_column WHERE LayoutId = @Id;", p("@Id", id));

            for (var c : layout.columns) {
                Database.execute(tx, """

                        INSERT INTO dbo.m_report_layout_column
                         (LayoutId, ColumnKey, Caption, DisplayOrder, WidthMm, Align, ValueFormat, IsVisible, IsTotal)
                        VALUES (@Id, @Key, @Caption, @Order, @Width, @Align, @Fmt, @Vis, @Total);""",
                        p("@Id", id),
                        p("@Key", c.columnKey),
                        p("@Caption", c.caption == null || c.caption.isBlank() ? null : c.caption),
                        p("@Order", c.displayOrder),
                        p("@Width", c.widthMm),
                        p("@Align", c.align),
                        p("@Fmt", c.valueFormat),
                        p("@Vis", c.isVisible),
                        p("@Total", c.isTotal));
            }

            if (audit != null)
                audit.log(user, "REPORT_LAYOUT_SAVE", "m_report_layout", String.valueOf(id),
                        ReportCatalog.nameOf(layout.reportKey) + " / " + layout.layoutName);
            return id;
        });
    }

    private static Database.Param[] reportParams(ReportLayout l) {
        return new Database.Param[] {
            p("@Key", l.reportKey),
            p("@Name", l.layoutName),
            p("@Owner", l.ownerUserId),
            p("@Title", l.title == null || l.title.isBlank() ? null : l.title),
            p("@Paper", l.paperSize),
            p("@Orient", l.orientation),
            p("@MT", l.marginTopMm),
            p("@MB", l.marginBottomMm),
            p("@ML", l.marginLeftMm),
            p("@MR", l.marginRightMm),
            p("@Font", l.fontSize),
            p("@Header", l.headerText == null || l.headerText.isBlank() ? null : l.headerText),
            p("@Footer", l.footerText == null || l.footerText.isBlank() ? null : l.footerText),
            p("@Comp", l.showCompanyName),
            p("@Printed", l.showPrintedAt),
            p("@PageNo", l.showPageNo),
            p("@Repeat", l.repeatHeader),
            p("@Zebra", l.zebraStripe),
            p("@Grid", l.gridLines),
            p("@Total", l.showTotalRow),
            p("@Def", l.isDefault),
        };
    }

    public void deleteReportLayout(int layoutId) {
        deleteReportLayout(layoutId, null);
    }

    public void deleteReportLayout(int layoutId, User user) {
        db.execute("DELETE FROM dbo.m_report_layout WHERE LayoutId = @Id;", p("@Id", layoutId));
        if (audit != null) audit.log(user, "REPORT_LAYOUT_DELETE", "m_report_layout", String.valueOf(layoutId));
    }

    private static void validateReport(ReportLayout layout) {
        if (layout.layoutName == null || layout.layoutName.isBlank())
            throw new BusinessException("レイアウトの名前を入れてください。");

        if (ReportCatalog.find(layout.reportKey) == null)
            throw new BusinessException("知らない帳票です : " + layout.reportKey);

        if (layout.columns.stream().noneMatch(c -> c.isVisible))
            throw new BusinessException("出力する列が 1 つもありません。");

        if (Arrays.stream(PaperSize.All).allMatch(x -> !x.code.equals(layout.paperSize)))
            throw new BusinessException("知らない用紙です : " + layout.paperSize);

        if (layout.fontSize.compareTo(BigDecimal.valueOf(6)) < 0 || layout.fontSize.compareTo(BigDecimal.valueOf(20)) > 0)
            throw new BusinessException("文字の大きさは 6 〜 20 pt で指定してください。");

        for (var c : layout.columns) {
            if (!Arrays.asList(ColumnAligns.All).contains(c.align))
                throw new BusinessException("知らない寄せ方です : " + c.align);

            if (!Arrays.asList(ValueFormats.All).contains(c.valueFormat))
                throw new BusinessException("知らない書式です : " + c.valueFormat);

            if (c.widthMm.compareTo(BigDecimal.valueOf(5)) < 0 || c.widthMm.compareTo(BigDecimal.valueOf(200)) > 0)
                throw new BusinessException(
                        c.effectiveCaption() + " の幅は 5 〜 200 mm で指定してください。");

            if (c.isTotal && !ValueFormats.isNumeric(c.valueFormat))
                throw new BusinessException(
                        c.effectiveCaption() + " は文字の列なので、合計できません。");
        }
    }
}
