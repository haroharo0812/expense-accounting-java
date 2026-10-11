package kikan.core.models;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Objects;

/**
 * 帳票の一覧。Key は画面が出力するときに渡すもので、
 * 列の Key は画面の DataGridView の列名と同じにしてある
 * (同じ名前で突き合わせて値を取り出すため)。
 */
public final class ReportCatalog {
    private ReportCatalog() { }

    private static ReportColumnDef text(String key, String caption, int w, boolean hidden) {
        return col(key, caption, BigDecimal.valueOf(w), ColumnAligns.Left, ValueFormats.Text, false, hidden);
    }

    private static ReportColumnDef text(String key, String caption, int w) {
        return text(key, caption, w, false);
    }

    /** C# のオブジェクト初期化子 (new() { Key = ..., ... }) の代わり。 */
    private static ReportColumnDef col(String key, String caption, BigDecimal w, String align, String valueFormat,
        boolean isTotal, boolean hidden) {
        var c = new ReportColumnDef();
        c.key = key;
        c.caption = caption;
        c.widthMm = w;
        c.align = align;
        c.valueFormat = valueFormat;
        c.isTotal = isTotal;
        c.hiddenByDefault = hidden;
        return c;
    }

    private static ReportColumnDef date(String key, String caption, int w, boolean hidden) {
        return col(key, caption, BigDecimal.valueOf(w), ColumnAligns.Center, ValueFormats.Date, false, hidden);
    }

    private static ReportColumnDef date(String key, String caption) {
        return date(key, caption, 22, false);
    }

    private static ReportColumnDef money(String key, String caption, int w, boolean total, boolean hidden) {
        return col(key, caption, BigDecimal.valueOf(w), ColumnAligns.Right, ValueFormats.Money, total, hidden);
    }

    private static ReportColumnDef money(String key, String caption, int w) {
        return money(key, caption, w, true, false);
    }

    private static ReportColumnDef money(String key, String caption) {
        return money(key, caption, 26, true, false);
    }

    private static ReportColumnDef num(String key, String caption, int w, boolean total, boolean hidden) {
        return col(key, caption, BigDecimal.valueOf(w), ColumnAligns.Right, ValueFormats.Number, total, hidden);
    }

    private static ReportColumnDef rate(String key, String caption, int w, boolean hidden) {
        return col(key, caption, BigDecimal.valueOf(w), ColumnAligns.Right, ValueFormats.Percent, false, hidden);
    }

    private static ReportColumnDef rate(String key, String caption) {
        return rate(key, caption, 18, false);
    }

    public static final String TrialBalance = "rep.trial";
    public static final String Ledger = "rep.ledger";
    public static final String ProfitAndLoss = "rep.pl";
    public static final String BalanceSheet = "rep.bs";
    public static final String ExpenseList = "rep.expense";
    public static final String InvoiceList = "rep.invoice";
    public static final String JournalList = "rep.journal";
    public static final String DueSchedule = "rep.duesched";
    public static final String NoteList = "rep.note";
    public static final String DetailSearch = "rep.detail";

    public static final ReportDef[] All = {
        def(TrialBalance, "合計残高試算表", "会計帳票",
            "勘定科目ごとの前期繰越・当期間・累計・残高。",
            "LANDSCAPE",
            text("AccountCode", "コード", 16),
            text("AccountName", "勘定科目", 42),
            text("Type", "区分", 16),
            money("OpeningDebit", "前期繰越 借方"),
            money("OpeningCredit", "前期繰越 貸方"),
            money("PeriodDebit", "当期間 借方"),
            money("PeriodCredit", "当期間 貸方"),
            money("TotalDebit", "累計 借方", 26, true, true),
            money("TotalCredit", "累計 貸方", 26, true, true),
            money("BalanceDebit", "残高 借方"),
            money("BalanceCredit", "残高 貸方")),
        def(Ledger, "総勘定元帳", "会計帳票",
            "勘定科目 1 つぶんの、日付順の増減と残高。",
            "LANDSCAPE",
            date("Date", "計上日"),
            text("JournalNo", "仕訳番号", 30),
            text("CounterAccount", "相手勘定", 40),
            text("Dept", "部門", 24),
            text("Partner", "取引先", 32),
            text("Description", "摘要", 44),
            money("Debit", "借方"),
            money("Credit", "貸方"),
            money("Balance", "残高", 28, false, false)),
        def(ProfitAndLoss, "損益計算書", "会計帳票",
            "収益と費用の区分ごとの金額。",
            "PORTRAIT",
            text("Label", "科目", 110),
            money("Amount", "金額", 40, false, false),
            text("Code", "コード", 20, true)),
        def(BalanceSheet, "貸借対照表", "会計帳票",
            "資産・負債・純資産の区分ごとの金額。",
            "PORTRAIT",
            text("Label", "科目", 110),
            money("Amount", "金額", 40, false, false),
            text("Code", "コード", 20, true)),
        def(ExpenseList, "経費申請一覧", "申請",
            "経費精算の申請を、状態や期間で絞って並べたもの。",
            "LANDSCAPE",
            text("RequestNo", "申請番号", 30),
            date("RequestDate", "申請日"),
            text("Applicant", "申請者", 24),
            text("Dept", "部門", 24),
            text("Title", "件名", 55),
            text("Method", "支払方法", 22),
            money("TotalAmount", "税込金額"),
            text("Status", "状態", 20),
            text("Step", "現在の承認", 30, true),
            text("JournalNo", "仕訳番号", 30, true)),
        def(InvoiceList, "請求一覧", "販売",
            "発行した請求書と、入金済・残額。",
            "LANDSCAPE",
            text("InvoiceNo", "請求番号", 30),
            text("Partner", "得意先", 40),
            text("Title", "件名", 48),
            date("InvoiceDate", "請求日"),
            date("DueDate", "入金期日"),
            money("Amount", "請求額 (税込)", 28),
            money("Received", "入金済"),
            money("Outstanding", "残額"),
            text("Dept", "計上部門", 24, true),
            text("Journal", "仕訳", 28, true),
            text("Status", "状態", 18)),
        def(JournalList, "仕訳一覧", "会計帳票",
            "仕訳の見出しと、借方・貸方の合計。",
            "LANDSCAPE",
            text("JournalNo", "仕訳番号", 32),
            date("JournalDate", "計上日"),
            text("Period", "会計期間", 22),
            text("Type", "種別", 22),
            text("Description", "摘要", 70),
            money("TotalDebit", "借方合計"),
            money("TotalCredit", "貸方合計"),
            text("Status", "状態", 18),
            text("CreatedBy", "作成者", 24, true)),
        def(DueSchedule, "期日管理・資金繰り", "会計帳票",
            "月別・週別の入金と支払、残高の見込み。",
            "PORTRAIT",
            text("Bucket", "期", 30),
            num("InCount", "入金件数", 16, true, false),
            money("InAmount", "入金"),
            num("OutCount", "支払件数", 16, true, false),
            money("OutAmount", "支払"),
            money("NetAmount", "差引"),
            money("Balance", "残高の見込み", 30, false, false)),
        def(NoteList, "手形・債権一覧", "会計帳票",
            "受取手形・支払手形・でんさいの 1 枚ごとの明細。",
            "LANDSCAPE",
            text("NoteNo", "番号", 30),
            text("Kind", "区分", 14),
            text("Instrument", "種類", 24),
            text("Partner", "取引先", 40),
            text("DraftNo", "手形番号", 26, true),
            date("IssueDate", "振出日"),
            date("DueDate", "期日"),
            money("Amount", "金額"),
            text("Status", "状態", 20),
            text("JournalNo", "発生仕訳", 28, true)),
        def(DetailSearch, "明細検索", "帳票",
            "7 種類の伝票明細を横断して探した結果。",
            "LANDSCAPE",
            date("SlipDate", "日付"),
            text("SourceType", "種類", 22),
            text("SlipNo", "伝票番号", 30),
            text("Account", "科目", 32),
            text("Dept", "部門", 24),
            text("Partner", "取引先", 36),
            money("Amount", "金額"),
            money("TaxAmount", "消費税", 22),
            text("Description", "摘要", 50)),
    };

    /** C# のオブジェクト初期化子 (new() { Key = ..., ... }) の代わり。 */
    private static ReportDef def(String key, String name, String category, String description, String orientation,
        ReportColumnDef... columns) {
        var d = new ReportDef();
        d.key = key;
        d.name = name;
        d.category = category;
        d.description = description;
        d.defaultOrientation = orientation;
        d.columns = columns;
        return d;
    }

    public static ReportDef find(String key) {
        return Arrays.stream(All).filter(r -> Objects.equals(r.key, key)).findFirst().orElse(null);
    }

    public static String nameOf(String key) {
        var r = find(key);
        return r != null && r.name != null ? r.name : key;
    }

    /** その帳票の、何も設定していないときのレイアウト。 */
    public static ReportLayout defaultLayout(String reportKey) {
        var def = find(reportKey);
        var layout = new ReportLayout();
        layout.reportKey = reportKey;
        layout.layoutName = "既定";
        layout.orientation = def != null && def.defaultOrientation != null ? def.defaultOrientation : "PORTRAIT";
        layout.isDefault = true;

        int order = 0;
        for (var c : def != null && def.columns != null ? def.columns : new ReportColumnDef[0]) {
            order += 10;
            var col = new ReportLayoutColumn();
            col.columnKey = c.key;
            col.caption = c.caption;
            col.displayOrder = order;
            col.widthMm = c.widthMm;
            col.align = c.align;
            col.valueFormat = c.valueFormat;
            col.isVisible = !c.hiddenByDefault;
            col.isTotal = c.isTotal;
            layout.columns.add(col);
        }
        return layout;
    }
}
