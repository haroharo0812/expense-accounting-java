package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Engineer;
import kikan.core.models.Keishin;
import kikan.core.models.KeishinBreakdown;
import kikan.core.models.KeishinWork;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 経営事項審査。完成工事高と技術職員を集計し、評点を試算する。
 * 工事経歴書などの提出用の資料も、ここから出す。
 *
 * 評点の換算表は設定で持っているため、告示が改正されても
 * 表の数値を入れ替えるだけで済む。
 */
public final class KeishinView extends ViewBase {
    private final DataGridView list = Ui.grid();
    private final DataGridView works = Ui.grid();
    private final DataGridView engineers = Ui.grid();
    private final DataGridView roster = Ui.grid();
    private final DataGridView projects = Ui.grid();
    private final DataGridView rules = Ui.grid();
    private final JLabel scores = Ui.label("", Ui.FontBase, Ui.TextMain);
    private final JLabel warning = Ui.label("", Ui.FontSub, Ui.Warning);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Keishin> rows = new ArrayList<>();
    private WPanel warnPanel;
    private String warningText = "";

    /** 注意書きを、いまの幅で折り返して出す。 */
    private void renderWarning() {
        if (warningText.isEmpty()) {
            warning.setText("");
            return;
        }
        int w = warnPanel == null || warnPanel.getWidth() <= 0 ? 1190 : warnPanel.getWidth() - 10;
        warning.setText(Ui.toHtml(warningText, w));
    }
    private Keishin current;

    public KeishinView(Session session) {
        super(session);
        var header = Ui.pageHeader("経営事項審査",
                "完成工事高と技術職員を集計し、総合評定値 P を試算します。提出用の資料も出力できます。");

        list.columns.addRange(
                Ui.col("No", "申請番号", 130),
                Ui.col("Base", "審査基準日", 110),
                Ui.col("Year", "対象年度", 90),
                Ui.col("Title", "件名", 200),
                Ui.col("P", "総合評定値 P", 110, true),
                Ui.col("Status", "状態", 80));
        list.onSelectionChanged(this::showDetail);

        var left = Ui.card("経審の申請");
        left.dock(Dock.LEFT);
        left.width(760);
        left.add(list);
        // 狭い窓では一覧の幅を半分までにして、右の内訳が潰れないようにする (右に 500 以上残る広い窓では C# と同じ 760)
        G6Layout.onLayout(this, () -> {
            var in = getInsets();
            int inner = getWidth() - in.left - in.right;
            if (inner <= 0) return;
            int w = inner >= 1260 ? 760 : Math.max(360, inner / 2);
            if (Win.widthOf(left) != w) Win.width(left, w);
        });

        /*--- 明細タブ ---*/
        works.columns.addRange(
                Ui.col("Type", "工事種別", 180),
                Ui.col("Year", "年度", 70, true),
                Ui.moneyCol("Public", "元請 (公共)", 130),
                Ui.moneyCol("Private", "元請 (民間)", 130),
                Ui.moneyCol("Sub", "下請", 130),
                Ui.moneyCol("Total", "合計", 140),
                Ui.col("Count", "件数", 60, true),
                Ui.col("Manual", "入力", 60));

        engineers.columns.addRange(
                Ui.col("Type", "工事種別", 180),
                Ui.col("Grade", "区分", 140),
                Ui.col("Count", "人数", 70, true),
                Ui.col("Unit", "1人あたり", 90, true),
                Ui.col("Total", "点数", 90, true));

        roster.columns.addRange(
                Ui.col("Name", "氏名", 140),
                Ui.col("Grade", "区分", 140),
                Ui.col("Qual", "資格", 220),
                Ui.col("Type1", "業種 (主)", 140),
                Ui.col("Type2", "業種 (従)", 140),
                Ui.col("Hire", "入社日", 100),
                Ui.col("Age", "年齢", 60, true),
                Ui.col("Cpd", "CPD", 70, true),
                Ui.col("State", "状態", 80));
        roster.onCellDoubleClick(e -> { if (e.rowIndex >= 0) editEngineer(false); });

        projects.columns.addRange(
                Ui.col("Code", "工事番号", 110),
                Ui.col("Name", "工事名", 240),
                Ui.col("Partner", "発注者", 160),
                Ui.col("Type", "工事種別", 130),
                Ui.col("Order", "元下", 60),
                Ui.col("Public", "区分", 60),
                Ui.col("Jv", "JV", 50),
                Ui.col("Site", "現場", 180),
                Ui.col("Start", "着工", 90),
                Ui.col("End", "完成", 90),
                Ui.moneyCol("Amount", "請負金額", 130),
                Ui.col("Engineer", "配置技術者", 130),
                Ui.col("Role", "区分", 100));

        rules.columns.addRange(
                Ui.col("Type", "区分", 110),
                Ui.col("Key", "キー", 70),
                Ui.col("Lower", "下限", 130, true),
                Ui.col("Upper", "上限", 130, true),
                Ui.col("Slope", "傾き", 120, true),
                Ui.col("Intercept", "切片", 100, true),
                Ui.col("Desc", "説明", 360));

        var tabs = new JTabbedPane();
        tabs.setFont(Ui.FontBase);
        Win.dock(tabs, Dock.FILL);
        tabs.addTab("完成工事高", tab(works));
        tabs.addTab("技術職員 (集計)", tab(engineers));
        tabs.addTab("技術職員名簿", tab(roster));
        tabs.addTab("工事経歴", tab(projects));
        tabs.addTab("評点の換算表", tab(rules));

        var right = Ui.card("内訳");
        right.dock(Dock.FILL);
        right.add(tabs);

        var scoreCard = Ui.card("評点");
        scoreCard.dock(Dock.BOTTOM);
        scoreCard.height(120);
        // C# 版の不具合を修正: C# は Label を位置指定なし (0, 0) で置いていたため、カードの見出し「評点」を覆っていた。
        // カードの内側 (見出しの下) いっぱいに置く。
        scores.setVerticalAlignment(SwingConstants.TOP);
        Win.dock(scores, Dock.FILL);
        scoreCard.add(scores);

        warnPanel = new WPanel().dock(Dock.BOTTOM).height(36).back(Ui.Surface);
        warning.setVerticalAlignment(SwingConstants.TOP);
        Win.dock(warning, Dock.FILL);
        warnPanel.add(warning);
        // 注意書きは窓の幅で折り返す (C# は幅 1200 固定で、狭い窓では切れていた)
        G6Layout.onLayout(warnPanel, this::renderWarning);

        add(right);
        add(left);
        add(buildBottom());
        add(warnPanel);
        add(scoreCard);
        add(header);
    }

    private static WPanel tab(JComponent content) {
        var page = new WPanel().back(Color.WHITE).padding(6);
        Win.dock(content, Dock.FILL);
        page.add(content);
        return page;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(84).back(Ui.Surface).padding(0, 8, 0, 0);

        var create = Ui.primaryButton("新規作成", 100);
        create.addActionListener(e -> create());

        var collectWorks = Ui.normalButton("完成工事高を集計", 140);
        collectWorks.addActionListener(e -> collectWorks());

        var collectEng = Ui.normalButton("技術職員を集計", 130);
        collectEng.addActionListener(e -> collectEngineers());

        var calc = Ui.primaryButton("評点を試算", 110);
        calc.addActionListener(e -> calculate());

        var addEng = Ui.normalButton("技術者を追加", 120);
        addEng.addActionListener(e -> editEngineer(true));

        var export = Ui.normalButton("帳票を出力", 110);
        export.addActionListener(e -> exportReports());

        var del = Ui.dangerButton("削除", 90);
        del.addActionListener(e -> delete());

        var x = 0;
        for (var b : new JButton[] {create, collectWorks, collectEng, calc, addEng, export, del}) {
            Win.add(bottom, b, x, 4);
            x += Win.widthOf(b) + 6;   // C# は 8。最小幅 (890) でも「削除」まで収まるよう少し詰める
        }

        Win.add(bottom, summary, 0, 44);
        return bottom;
    }

    @Override
    public void reloadData() {
        var keep = current == null ? null : current.keishinId;
        rows = session.keishin.listKeishin();
        list.rows.clear();

        for (var k : rows) {
            var i = Ui.addRow(list, k.keishinNo, Fmt.d(k.baseDate, "yyyy/MM/dd"),
                    k.fiscalYear + "年度", k.title,
                    k.scoreP.signum() == 0 ? "" : Fmt.n0(k.scoreP), k.statusName());
            list.rows.get(i).tag = k.keishinId;

            if (k.scoreP.signum() > 0) list.rows.get(i).cells("P").style().font = Ui.FontBold;
        }

        if (keep != null) {
            for (var row : list.rows) {
                if (row.tag instanceof Integer t && t.intValue() == keep) {
                    list.selectRow(row.index());
                    break;
                }
            }
        } else if (list.rows.count() > 0) {
            list.selectRow(0);
        }
        list.refresh();

        showDetail();
        loadRoster();
        loadRules();

        var provisional = session.keishin.countProvisionalRules();
        warningText = provisional > 0
                ? "評点の換算表に、告示の数値へ入れ替えていない行が " + provisional + " 件あります。"
                + "この画面で出る評点は仮の値です。申請の前に「評点の換算表」タブで最新の告示の数値へ置き換えてください。"
                : "";
        renderWarning();

        summary.setText("経審の申請 " + rows.size() + " 件 ／ 技術職員 " + roster.rows.count() + " 名");
    }

    private void showDetail() {
        current = list.currentTag() instanceof Integer id ? session.keishin.get(id) : null;

        works.rows.clear();
        engineers.rows.clear();
        projects.rows.clear();
        scores.setText("");

        if (current == null) return;
        var k = current;

        for (var w : k.works) {
            Ui.addRow(works, w.constTypeName != null ? w.constTypeName : w.constTypeCode, w.fiscalYear,
                    w.primePublicAmount, w.primePrivateAmount, w.subAmount, w.totalAmount(),
                    w.projectCount, w.isManual ? "手入力" : "自動");
        }

        for (var e : k.engineers) {
            Ui.addRow(engineers, e.constTypeName != null ? e.constTypeName : e.constTypeCode, e.gradeName(),
                    e.personCount, Fmt.n(e.unitPoint, "0.#"), Fmt.n(e.totalPoint, "0.#"));
        }

        for (var p : session.keishin.getProjectHistory(k.fiscalYear)) {
            Ui.addRow(projects, p.projectCode, p.projectName, p.partnerName == null ? "" : p.partnerName,
                    p.constTypeName == null ? "" : p.constTypeName, p.orderTypeName(), p.publicText(), p.jvText(),
                    p.siteAddress == null ? "" : p.siteAddress, Fmt.d(p.startDate, "yyyy/MM/dd"),
                    Fmt.d(p.actualEndDate, "yyyy/MM/dd"), p.contractAmount,
                    p.chiefEngineerName == null ? "" : p.chiefEngineerName, p.engineerRoleName());
        }

        renderScores(k);
    }

    private void renderScores(Keishin k) {
        if (k.scoreP.signum() == 0) {
            scores.setText("まだ試算していません。完成工事高と技術職員を集計してから「評点を試算」を押してください。");
            scores.setForeground(Ui.TextSub);
            return;
        }

        scores.setText(Ui.toHtml(
                "X1 完成工事高 " + Fmt.n0(k.scoreX1) + "　(平均完成工事高 " + Fmt.n0(k.totalSales) + " 円 / " + k.averageYears + "年平均)"
                        + "　　X2 自己資本額・利益額 " + Fmt.n0(k.scoreX2)
                        + "\r\n"
                        + "Y 経営状況 " + Fmt.n0(k.scoreY) + " (A点 " + Fmt.n(k.analysisScoreA, "0.##") + ")　　"
                        + "Z 技術力 " + Fmt.n0(k.scoreZ) + " (技術職員数値 " + Fmt.n(k.engineerPoints, "0.#") + " 点 / 元請完工高 " + Fmt.n0(k.primeSales) + " 円)　　"
                        + "W その他 " + Fmt.n0(k.scoreW)
                        + "\r\n"
                        + "総合評定値 P = 0.25×X1 + 0.15×X2 + 0.20×Y + 0.25×Z + 0.15×W = " + Fmt.n0(k.scoreP), 0));

        scores.setForeground(Ui.TextMain);
    }

    private void loadRoster() {
        roster.rows.clear();
        var baseDate = current != null ? current.baseDate : LocalDate.now();

        for (var e : session.keishin.listEngineers(false)) {
            var state = e.isRetired ? "退職" : !e.isActive ? "無効"
                    : e.isEligibleAt(baseDate) ? "対象" : "在籍6か月未満";

            var age = e.ageAt(baseDate);
            var i = Ui.addRow(roster, e.engineerName, e.gradeName(), e.qualificationName == null ? "" : e.qualificationName,
                    e.constTypeName1 == null ? "" : e.constTypeName1, e.constTypeName2 == null ? "" : e.constTypeName2,
                    Fmt.d(e.hireDate, "yyyy/MM/dd"),
                    age == null ? "" : age.toString(), Fmt.n(e.cpdUnits, "0.#"), state);

            roster.rows.get(i).tag = e.engineerId;
            if (!state.equals("対象")) roster.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
            if (e.isYoungAt(baseDate)) roster.rows.get(i).cells("Age").style().foreColor = Ui.Accent;
        }
        roster.refresh();
    }

    private void loadRules() {
        if (rules.rows.count() > 0) return;

        for (var r : session.keishin.listScoreRules()) {
            var i = Ui.addRow(rules, r.ruleType, r.ruleKey == null ? "" : r.ruleKey,
                    Fmt.n0(r.lowerBound), r.upperBound == null ? "(上限なし)" : Fmt.n0(r.upperBound),
                    Fmt.n(r.slope, "0.########"), Fmt.n(r.intercept, "0.##"), r.description == null ? "" : r.description);

            if (r.isProvisional()) rules.rows.get(i).defaultCellStyle.foreColor = Ui.Warning;
        }
        rules.refresh();
    }

    private void create() {
        var year = session.currentFiscalYear();
        var f = new KeishinCreateForm(year);
        if (f.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.keishin.create(session.currentUser(), f.fiscalYear(), f.baseDate(), f.title2())))
            reloadData();
    }

    private void collectWorks() {
        if (current == null) {
            Ui.warn(this, "経審の申請を選んでください。");
            return;
        }
        var k = current;

        var n = new int[1];
        if (tryRun(() -> n[0] = session.keishin.collectWorks(session.currentUser(), k.keishinId))) {
            Ui.info(this, "完成工事高を " + n[0] + " 件集計しました。\n"
                    + "工事マスタの「工事種別」「元請/下請」「完成年度」が入っている工事だけが対象です。");
            reloadData();
        }
    }

    private void collectEngineers() {
        if (current == null) {
            Ui.warn(this, "経審の申請を選んでください。");
            return;
        }
        var k = current;

        var n = new int[1];
        if (tryRun(() -> n[0] = session.keishin.collectEngineers(session.currentUser(), k.keishinId))) {
            Ui.info(this, "技術職員を " + n[0] + " 区分に集計しました。");
            reloadData();
        }
    }

    private void calculate() {
        if (current == null) {
            Ui.warn(this, "経審の申請を選んでください。");
            return;
        }
        var k = current;

        var b = new KeishinBreakdown[1];
        if (!tryRun(() -> b[0] = session.keishin.calculate(session.currentUser(), k.keishinId))) return;

        reloadData();

        if (b[0] != null && !b[0].notes.isEmpty())
            Ui.warn(this, String.join("\r\n" + "\r\n", b[0].notes), "試算しました");
    }

    private void editEngineer(boolean isNew) {
        Engineer target;
        if (isNew) {
            target = new Engineer();
        } else {
            if (!(roster.currentTag() instanceof Integer id)) {
                Ui.warn(this, "技術者を選んでください。");
                return;
            }
            target = session.keishin.getEngineer(id);
        }

        var f = new EngineerEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void delete() {
        if (current == null) return;
        var k = current;
        if (!Ui.confirm(this, k.keishinNo + " を削除します。")) return;

        if (tryRun(() -> session.keishin.delete(session.currentUser(), k.keishinId))) {
            current = null;
            reloadData();
        }
    }

    /** 工事経歴書・工事施工金額・技術職員名簿を CSV で出す。 */
    private void exportReports() {
        if (current == null) {
            Ui.warn(this, "経審の申請を選んでください。");
            return;
        }
        var k = current;

        var folder = FileDialogs.folder(this, "帳票の出力先フォルダを選んでください。", null);
        if (folder == null) return;
        exportReportsTo(folder, k);
    }

    private void exportReportsTo(Path folder, Keishin k) {
        var stamp = Fmt.d(LocalDate.now(), "yyyyMMdd");
        var files = new ArrayList<Path>();

        run(() -> {
            // 1. 工事経歴書 (様式第二号の元データ)
            var p1 = folder.resolve("工事経歴書_" + k.keishinNo + "_" + stamp + ".csv");
            Ui.exportGridToCsv(projects, p1);
            files.add(p1);

            // 2. 直前3年の各事業年度における工事施工金額 (様式第三号の元データ)
            var p2 = folder.resolve("工事施工金額_" + k.keishinNo + "_" + stamp + ".csv");
            writeWorkAmounts(p2, k);
            files.add(p2);

            // 3. 技術職員名簿
            var p3 = folder.resolve("技術職員名簿_" + k.keishinNo + "_" + stamp + ".csv");
            Ui.exportGridToCsv(roster, p3);
            files.add(p3);

            // 4. 評点の内訳
            var p4 = folder.resolve("経審評点内訳_" + k.keishinNo + "_" + stamp + ".csv");
            writeScores(p4, k);
            files.add(p4);
        });

        Ui.info(this, "次のファイルを出力しました。" + "\r\n"
                + files.stream().map(f -> f.getFileName().toString()).collect(Collectors.joining("\r\n"))
                + "\r\n" + "\r\n"
                + "様式そのものではなく、様式に転記するための集計データです。");
    }

    private static String num(BigDecimal v) {
        return v == null ? "0" : v.toPlainString();
    }

    private void writeWorkAmounts(Path path, Keishin k) {
        var sb = new StringBuilder();
        var years = k.targetYears();

        sb.append("直前3年の各事業年度における工事施工金額").append("\r\n");
        sb.append("審査基準日,").append(Fmt.d(k.baseDate, "yyyy/MM/dd")).append("\r\n");
        sb.append("\r\n");
        sb.append("工事種別");
        for (var y : years) sb.append(",").append(y).append("年度 元請(公共),").append(y).append("年度 元請(民間),")
                .append(y).append("年度 下請,").append(y).append("年度 合計");
        sb.append("\r\n");

        record TypeKey(String code, String name) { }
        var types = new LinkedHashSet<TypeKey>();
        for (var w : k.works) types.add(new TypeKey(w.constTypeCode, w.constTypeName));

        for (var type : types) {
            sb.append(csv(type.name() != null ? type.name() : type.code()));
            for (var y : years) {
                KeishinWork w = k.works.stream()
                        .filter(x -> Objects.equals(x.constTypeCode, type.code()) && x.fiscalYear == y)
                        .findFirst().orElse(null);
                sb.append(",").append(w == null ? "0" : num(w.primePublicAmount))
                        .append(",").append(w == null ? "0" : num(w.primePrivateAmount))
                        .append(",").append(w == null ? "0" : num(w.subAmount))
                        .append(",").append(w == null ? "0" : num(w.totalAmount()));
            }
            sb.append("\r\n");
        }

        sb.append("合計");
        for (var y : years) {
            var target = k.works.stream().filter(w -> w.fiscalYear == y).toList();
            sb.append(",").append(num(Dec.sum(target, w -> w.primePublicAmount)))
                    .append(",").append(num(Dec.sum(target, w -> w.primePrivateAmount)))
                    .append(",").append(num(Dec.sum(target, w -> w.subAmount)))
                    .append(",").append(num(Dec.sum(target, KeishinWork::totalAmount)));
        }
        sb.append("\r\n");

        write(path, sb.toString());
    }

    private void writeScores(Path path, Keishin k) {
        var sb = new StringBuilder();
        sb.append("経営事項審査 評点の内訳 (試算)").append("\r\n");
        sb.append("申請番号,").append(k.keishinNo).append("\r\n");
        sb.append("審査基準日,").append(Fmt.d(k.baseDate, "yyyy/MM/dd")).append("\r\n");
        sb.append("対象年度,").append(k.fiscalYear).append("年度").append("\r\n");
        sb.append("\r\n");
        sb.append("区分,内容,数値,評点,重み").append("\r\n");
        sb.append("X1,平均完成工事高,").append(num(k.totalSales)).append(",").append(num(k.scoreX1)).append(",0.25").append("\r\n");
        sb.append("X2,自己資本額,").append(num(k.equityAmount)).append(",").append(num(k.scoreX2)).append(",0.15").append("\r\n");
        sb.append("X2,平均利益額,").append(num(k.averageProfit)).append(",,").append("\r\n");
        sb.append("Y,経営状況分析 A点,").append(num(k.analysisScoreA)).append(",").append(num(k.scoreY)).append(",0.20").append("\r\n");
        sb.append("Z,技術職員数値,").append(num(k.engineerPoints)).append(",").append(num(k.scoreZ)).append(",0.25").append("\r\n");
        sb.append("Z,元請完成工事高,").append(num(k.primeSales)).append(",,").append("\r\n");
        sb.append("W,その他審査項目,,").append(num(k.scoreW)).append(",0.15").append("\r\n");
        sb.append("P,総合評定値,,").append(num(k.scoreP)).append(",").append("\r\n");
        sb.append("\r\n");
        sb.append("※ 評点の換算表が最新の告示と一致しているかを確認してから使用してください。").append("\r\n");

        write(path, sb.toString());
    }

    /** C# の File.WriteAllText(path, s, Encoding.UTF8) (BOM 付き)。 */
    private static void write(Path path, String text) {
        try {
            Files.writeString(path, "﻿" + text, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String csv(String s) {
        return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    /*--- テスト用 (ボタンの処理を呼ぶ) ---*/

    public void selectKeishin(int keishinId) {
        for (var r : list.rows) {
            if (r.tag instanceof Integer id && id == keishinId) {
                list.selectRow(r.index());
                return;
            }
        }
    }

    public void clickCollectWorks() { collectWorks(); }
    public void clickCollectEngineers() { collectEngineers(); }
    public void clickCalculate() { calculate(); }

    /** 「帳票を出力」をフォルダを指定して実行する。 */
    public void exportReportsForTest(Path folder) {
        if (current != null) exportReportsTo(folder, current);
    }

    public Keishin current() { return current; }
    public String scoresText() { return scores.getText(); }
    public DataGridView keishinGrid() { return list; }
}
