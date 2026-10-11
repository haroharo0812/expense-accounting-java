package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.EbCodes;
import kikan.core.models.EbFormat;
import kikan.core.models.EbImport;
import kikan.core.models.EbLine;
import kikan.core.models.PartnerAccount;
import kikan.core.services.EbFileReader;
import kikan.core.services.NetParse;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * EB 入金取込。
 *
 * 銀行の入出金明細を読み込み、振込依頼人名から取引先を突き止めて入金にする。
 *
 * <pre>
 *   取込   : ファイルを選ぶ → 入金の行だけを取り込み、名義で自動判定する
 *   不明   : 相手の分からない行に、似ている取引先を候補として出す
 *   名義   : 一度確定した名義を覚えておく一覧 (次回から自動で一致する)
 * </pre>
 */
public final class EbImportView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();

    final ComboBox format = Ui.combo(240);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();

    final DataGridView imports = Ui.grid();
    final DataGridView lines = Ui.grid();
    final DataGridView unknown = Ui.grid();
    final DataGridView accounts = Ui.grid();

    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel lineSummary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<EbImport> importRows = new ArrayList<>();
    private List<EbLine> lineRows = new ArrayList<>();
    private List<EbLine> unknownRows = new ArrayList<>();
    private List<PartnerAccount> accountRows = new ArrayList<>();

    public EbImportView(Session session) {
        super(session);

        var header = Ui.pageHeader("EB 入金取込",
                "銀行の入出金明細を取り込み、振込依頼人名から取引先を突き止めて入金にします。"
                + "一度確定した名義は覚えるので、次回からは自動で一致します。");

        tabs.setFont(Ui.FontBase);
        Win.dock(tabs, Dock.FILL);

        buildGrids();

        addTab("取込", buildImportTab());
        addTab("不明一覧", buildUnknownTab());
        addTab("登録済みの名義", buildAccountTab());

        add(tabs);
        add(buildFilter());
        add(header);

        from.setValue(LocalDate.now().plusMonths(-3));
        to.setValue(LocalDate.now());
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private void addTab(String title, JComponent content) {
        var page = new WPanel().back(Color.WHITE).padding(8);
        Win.dock(content, Dock.FILL);
        page.add(content);
        tabs.addTab(title, page);
    }

    /**
     * 上の絞り込みの帯。C# は座標で横一列に並べていたが、メイン画面が最小のとき右端
     * (取込日の終わり・[表示]・件数) が切れるため、幅が足りなければ 2 段目へ折り返す。
     * 並び・間隔は C# と同じ。
     */
    private WPanel buildFilter() {
        var panel = new G4Layout.WrapFlow(58);
        panel.back(Color.WHITE).padding(12, 6, 12, 6).dock(Dock.TOP);
        panel.border(Ui.Border);

        // 縦の位置は C# の座標 (文字 14・入力 10・ボタン 9) に合わせ、横は C# の間隔 (幅 + 余白) にする
        java.util.function.BiConsumer<JComponent, int[]> add = (c, gapTop) -> {
            Win.margin(c, gapTop[0], gapTop[1], 0, 4);
            panel.add(c);
        };

        add.accept(Ui.caption("取込形式"), new int[] {2, 8});
        add.accept(format, new int[] {8, 4});

        var importBtn = Ui.primaryButton("ファイルを選んで取込", 170);
        importBtn.addActionListener(e -> importFile());
        add.accept(importBtn, new int[] {14, 3});

        var sample = Ui.normalButton("見本を作る", 110);
        sample.addActionListener(e -> makeSample());
        add.accept(sample, new int[] {10, 3});

        // 取込日〜[表示] はひとまとまりで折り返す (「〜」だけが行末に残らないように)
        var dates = new FlowPanel().wrap(false).transparent();
        java.util.function.BiConsumer<JComponent, int[]> addDate = (c, gapTop) -> {
            Win.margin(c, gapTop[0], gapTop[1], 0, 0);
            dates.add(c);
        };
        addDate.accept(Ui.caption("取込日"), new int[] {0, 5});
        addDate.accept(from, new int[] {8, 1});
        addDate.accept(Ui.value("〜"), new int[] {8, 5});
        addDate.accept(to, new int[] {8, 1});

        var show = Ui.normalButton("表示", 80);
        show.addActionListener(e -> reloadData());
        addDate.accept(show, new int[] {8, 0});
        add.accept(dates, new int[] {10, 3});

        add.accept(summary, new int[] {24, 10});

        return panel;
    }

    private void buildGrids() {
        imports.columns.addRange(
                Ui.col("ImportNo", "取込番号", 130),
                Ui.col("ImportedAt", "取込日時", 130),
                Ui.col("FormatName", "形式", 180),
                Ui.col("FileName", "ファイル", 200),
                Ui.col("SelfAccount", "入金先の口座", 220),
                Ui.col("Count", "件数", 60, true),
                Ui.moneyCol("Amount", "金額", 130),
                Ui.col("Breakdown", "内訳", 240),
                Ui.col("Status", "状態", 80));
        imports.onSelectionChanged(this::loadLines);

        setupLineGrid(lines);
        setupLineGrid(unknown);

        accounts.columns.addRange(
                Ui.col("PartnerCode", "取引先", 90),
                Ui.col("PartnerName", "取引先名", 220),
                Ui.col("PayerName", "振込依頼人名", 220),
                Ui.col("Normalized", "突合に使う形", 200),
                Ui.col("Account", "口座", 180),
                Ui.col("Source", "出どころ", 100),
                Ui.col("MatchCount", "一致回数", 80, true),
                Ui.col("LastMatchedAt", "最後に一致", 110));
        accounts.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) editAccount(false);
        });
    }

    private void setupLineGrid(DataGridView g) {
        g.columns.addRange(
                Ui.col("LineNo", "行", 46, true),
                Ui.col("ValueDate", "勘定日", 92),
                Ui.moneyCol("Amount", "入金額", 120),
                Ui.col("PayerName", "振込依頼人名", 220),
                Ui.col("RemitBank", "仕向銀行", 150),
                Ui.col("Status", "判定", 80),
                Ui.col("Partner", "取引先", 200),
                Ui.col("Reason", "根拠", 280),
                Ui.col("ReceiptNo", "入金伝票", 130));
        g.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) confirmSelected(g);
        });
    }

    private JComponent buildImportTab() {
        var panel = new WPanel().back(Color.WHITE);

        var top = Ui.card("取込の履歴");
        Win.dock(top, Dock.TOP);
        // C# は 230。メイン画面が最小のとき下の「明細」が見えなくなるため少し低くする
        Win.height(top, 170);
        top.add(imports);

        var bottom = Ui.card("明細");
        Win.dock(bottom, Dock.FILL);
        bottom.add(lines);

        panel.add(bottom);
        panel.add(buildLineActions(lines, true));
        panel.add(top);
        return panel;
    }

    private JComponent buildUnknownTab() {
        var panel = new WPanel().back(Color.WHITE);

        var card = Ui.card("相手の分からない入金");
        Win.dock(card, Dock.FILL);
        card.add(unknown);

        var note = noteLabel("取込をまたいで、まだ取引先の決まっていない入金を並べます。"
                + "行を選んで [取引先を選ぶ] を押すと、似ている取引先が候補で出ます。");

        panel.add(card);
        panel.add(buildLineActions(unknown, false));
        panel.add(note);
        return panel;
    }

    /** C# の Label { Dock = Top, Height = 34 } (幅に合わせて折り返す)。 */
    private static JLabel noteLabel(String text) {
        var note = Ui.label(Ui.toHtml(text, 0), Ui.FontBase, Ui.TextSub);
        note.setVerticalAlignment(SwingConstants.TOP);
        Win.dock(note, Dock.TOP);
        Win.height(note, 34);
        return note;
    }

    private JComponent buildAccountTab() {
        var panel = new WPanel().back(Color.WHITE);

        var card = Ui.card("取引先ごとの振込依頼人名");
        Win.dock(card, Dock.FILL);
        card.add(accounts);

        var bar = new WPanel().dock(Dock.BOTTOM).height(46).back(Color.WHITE).padding(0, 8, 0, 0);

        var addBtn = Ui.primaryButton("追加", 90);
        addBtn.addActionListener(e -> editAccount(true));

        var edit = Ui.normalButton("編集", 90);
        edit.addActionListener(e -> editAccount(false));

        var del = Ui.normalButton("削除", 90);
        del.addActionListener(e -> deleteAccount());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Color.WHITE);
        flow.addAll(addBtn, edit, del);
        bar.add(flow);

        var note = noteLabel("不明一覧で取引先を確定すると、その名義がここに自動で登録されます (出どころ = 取込で学習)。"
                + "あらかじめ分かっている名義は、ここで先に登録しておけます。");

        panel.add(card);
        panel.add(bar);
        panel.add(note);
        return panel;
    }

    private WPanel buildLineActions(DataGridView grid, boolean withReceipt) {

        var confirm = Ui.primaryButton("取引先を選ぶ", 130);
        confirm.addActionListener(e -> confirmSelected(grid));

        var ignore = Ui.normalButton("対象外にする", 120);
        ignore.addActionListener(e -> ignoreSelected(grid));

        var reset = Ui.normalButton("判定を戻す", 110);
        reset.addActionListener(e -> resetSelected(grid));

        var controls = new ArrayList<JButton>(List.of(confirm, ignore, reset));

        if (withReceipt) {
            var one = Ui.normalButton("入金を作る", 110);
            one.addActionListener(e -> createReceipt(grid));

            var all = Ui.normalButton("まとめて入金を作る", 160);
            all.addActionListener(e -> createReceipts());

            var cancel = Ui.normalButton("入金を取り消す", 130);
            cancel.addActionListener(e -> cancelReceipt(grid));

            var open = Ui.normalButton("入金を開く", 110);
            open.addActionListener(e -> openReceipt(grid));

            controls.addAll(List.of(one, all, cancel, open));
        }

        /* ボタンが 7 つ並ぶと横幅をほぼ使い切る。C# は説明を右端の固定幅に置いていたため、
           狭い画面ではボタンが切れ、説明も隠れていた。入りきらなければ次の段へ回す */
        var panel = G4Layout.bottomBar(Color.WHITE, withReceipt ? lineSummary : null, controls.toArray(new JButton[0]));

        return panel;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        loadFormats();
        loadImports();
        loadUnknown();
        loadAccounts();
    }

    private void loadFormats() {
        if (format.getItemCount() > 0) return;

        format.displayMember(x -> ((EbFormat) x).formatName);
        for (var f : session.ebImport.listFormats()) format.addItems(f);
        if (format.getItemCount() > 0) format.setSelectedIndex(0);
    }

    private EbFormat selectedFormat() {
        return format.getSelectedItem() instanceof EbFormat f ? f : null;
    }

    private void loadImports() {
        importRows = Ui.busyResult(this,
                () -> session.ebImport.listImports(from.getValue(), to.getValue()));

        imports.rows.clear();
        for (var i : importRows) {
            var ri = Ui.addRow(imports,
                    i.importNo,
                    Fmt.d(i.importedAt, "yyyy/MM/dd HH:mm"),
                    i.formatName,
                    i.fileName,
                    i.selfAccountText(),
                    i.totalCount,
                    i.totalAmount,
                    "自動 " + i.autoCount + " / 確定 " + i.confirmedCount + " / 不明 " + i.unknownCount
                    + " / 対象外 " + i.ignoredCount + " / 入金済 " + i.doneCount,
                    i.statusName());
            imports.rows.get(ri).tag = i;
        }

        summary.setText(importRows.isEmpty()
                ? "この期間の取込はありません。"
                : importRows.size() + " 回 ／ " + Fmt.n0(importRows.stream().mapToInt(i -> i.totalCount).sum()) + " 件 ／ "
                  + Fmt.n0(Dec.sum(importRows, i -> i.totalAmount)) + " 円");

        if (imports.rows.count() > 0) imports.selectRow(0);
        loadLines();
    }

    /**
     * 選んでいる取込。
     * C# 版の不具合を修正: C# は行番号で一覧を引くため、見出しで並べ替えると別の取込を指していた。行に結び付けた値で引く。
     */
    private EbImport selectedImport() {
        return imports.currentTag() instanceof EbImport i ? i : null;
    }

    private void loadLines() {
        lines.rows.clear();
        lineRows = new ArrayList<>();

        var imp = selectedImport();
        if (imp == null) {
            lineSummary.setText("");
            return;
        }

        lineRows = session.ebImport.listLines(imp.importId);
        fillLineGrid(lines, lineRows);

        var canMake = lineRows.stream().filter(EbLine::canCreateReceipt).count();
        lineSummary.setText(canMake > 0
                ? "入金伝票を作れる行が " + canMake + " 件あります。"
                : "入金伝票を作れる行はありません。");
    }

    private void loadUnknown() {
        unknownRows = session.ebImport.listUnknown();
        fillLineGrid(unknown, unknownRows);
    }

    private void fillLineGrid(DataGridView grid, List<EbLine> rows) {
        grid.rows.clear();
        for (var l : rows) {
            var index = Ui.addRow(grid,
                    l.lineNo,
                    l.valueDate != null ? Fmt.d(l.valueDate, "yyyy/MM/dd") : null,
                    l.amount,
                    l.payerName,
                    l.remitBankName,
                    l.matchStatusName(),
                    l.partnerCode == null ? "" : l.partnerCode + " " + Objects.toString(l.partnerName, ""),
                    l.matchReason,
                    l.receiptNo);

            grid.rows.get(index).tag = l;

            /* 不明は目に付くように。対象外と入金済は落ち着いた色にする */
            grid.rows.get(index).defaultCellStyle.foreColor = switch (l.matchStatus) {
                case EbCodes.MatchUnknown -> Ui.Danger;
                case EbCodes.MatchIgnored, EbCodes.MatchDone -> Ui.TextSub;
                default -> Ui.TextMain;
            };
        }
        grid.refresh();
    }

    private void loadAccounts() {
        accountRows = session.ebImport.listAccounts();

        accounts.rows.clear();
        for (var a : accountRows) {
            var ri = Ui.addRow(accounts,
                    a.partnerCode, a.partnerName, a.payerName, a.normalizedName,
                    a.accountText(), a.sourceName(), a.matchCount,
                    a.lastMatchedAt != null ? Fmt.d(a.lastMatchedAt, "yyyy/MM/dd") : null);
            accounts.rows.get(ri).tag = a;
        }
    }

    /** 選んでいる明細 (C# 版の不具合を修正: 並べ替えても正しい行を指すよう、行に結び付けた値で引く)。 */
    EbLine selectedLine(DataGridView grid) {
        return grid.currentTag() instanceof EbLine l ? l : null;
    }

    /*================================================================
     * 取込
     *==============================================================*/

    private void importFile() {
        var f = selectedFormat();
        if (f == null) {
            Ui.warn(this, "取込形式を選んでください。");
            return;
        }

        var path = FileDialogs.open(this, "EB データを選ぶ",
                f.isFixedLength()
                        ? "EB データ (*.txt;*.dat;*.*)|*.txt;*.dat;*.*"
                        : "CSV ファイル (*.csv;*.txt)|*.csv;*.txt|すべてのファイル (*.*)|*.*",
                importFolder());
        if (path == null) return;

        importFile(f, path.toString());
    }

    /** ファイルを決めたあとの取込 (テストからも呼ぶ)。 */
    void importFile(EbFormat f, String fileName) {
        try {
            var result = Ui.busyResult(this,
                    () -> session.ebImport.importFile(session.currentUser(), fileName, f.formatCode));

            var nl = "\r\n";
            var message = new StringBuilder();
            message.append(result.importNo).append(" として取り込みました。").append(nl);
            message.append(nl);
            message.append("読んだ明細 : ").append(result.totalCount).append(" 件").append(nl);
            message.append("入金として取り込んだ : ").append(result.depositCount).append(" 件 / ")
                   .append(Fmt.n0(result.totalAmount)).append(" 円").append(nl);
            message.append("  自動で取引先が決まった : ").append(result.autoCount).append(" 件").append(nl);
            message.append("  相手が分からない       : ").append(result.unknownCount).append(" 件").append(nl);
            if (result.skippedCount > 0) message.append("取り込まなかった行 : ").append(result.skippedCount).append(" 件").append(nl);

            if (!result.warnings.isEmpty()) {
                message.append(nl);
                message.append("注記").append(nl);
                for (var w : result.warnings.stream().limit(10).toList()) message.append("  ").append(w).append(nl);
                if (result.warnings.size() > 10)
                    message.append("  ほか ").append(result.warnings.size() - 10).append(" 件").append(nl);
            }

            Ui.info(this, message.toString());
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private String importFolder() {
        var folder = session.master.getConfig("EB_IMPORT_FOLDER");
        return NetParse.isBlank(folder) ? session.settings.exportFolder : folder;
    }

    /**
     * 未入金の請求書から、取り込みの見本になるファイルを作る。
     * 銀行のファイルが手元に無くても、動きを確かめられるようにするためのもの。
     */
    private void makeSample() {
        var f = selectedFormat();
        if (f == null) {
            Ui.warn(this, "取込形式を選んでください。");
            return;
        }

        if (!Ui.confirm(this,
                "いまの未入金の請求書から、取り込みの見本になるファイルを作ります。\n"
                + "実際の入金データではありません。動作確認のためだけに使ってください。\n\n"
                + "続けますか?")) return;

        var path = FileDialogs.save(this, "見本の保存先",
                f.isFixedLength() ? "テキスト (*.txt)|*.txt" : "CSV ファイル (*.csv)|*.csv",
                "EB見本_" + f.formatCode + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd")
                        + (f.isFixedLength() ? ".txt" : ".csv"),
                importFolder());
        if (path == null) return;

        makeSample(f, path.toString());
    }

    /** 保存先を決めたあとの見本作り (テストからも呼ぶ)。 */
    void makeSample(EbFormat f, String fileName) {
        try {
            Ui.busy(this, () -> {
                var sampleLines = session.ebImport.buildSample(f);
                var encoding = EbFileReader.resolveEncoding(f.fileEncoding);
                // C# の File.WriteAllLines : 各行の後ろに改行 (\r\n)。BOM は付けない
                var sb = new StringBuilder();
                for (var l : sampleLines) sb.append(l).append("\r\n");
                try {
                    Files.write(java.nio.file.Path.of(fileName), sb.toString().getBytes(encoding));
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });

            Ui.info(this, "見本を作りました。\n" + fileName + "\n\n"
                    + "[ファイルを選んで取込] から、このファイルを取り込んで動きを確かめられます。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*================================================================
     * 明細の操作
     *==============================================================*/

    private void confirmSelected(DataGridView grid) {
        var line = selectedLine(grid);
        if (line == null) {
            Ui.warn(this, "明細を選んでください。");
            return;
        }

        if (line.receiptId != null) {
            Ui.warn(this, "入金伝票を作成済みのため、取引先を変えられません。");
            return;
        }

        var form = new EbCandidateForm(session, line);
        if (form.showDialog(this) != DialogResult.OK) return;

        try {
            Ui.busy(this, () -> session.ebImport.confirm(
                    session.currentUser(), line.lineId, form.partnerCode(), form.learn()));

            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void ignoreSelected(DataGridView grid) {
        var line = selectedLine(grid);
        if (line == null) {
            Ui.warn(this, "明細を選んでください。");
            return;
        }

        if (!Ui.confirm(this,
                Objects.toString(line.payerName, "") + " / " + Fmt.n0(line.amount) + " 円 を取り込みの対象外にします。\n"
                + "自社間の移動や利息など、売掛金の入金でないものに使います。\n\nよろしいですか?")) return;

        try {
            Ui.busy(this, () -> session.ebImport.ignore(session.currentUser(), line.lineId));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void resetSelected(DataGridView grid) {
        var line = selectedLine(grid);
        if (line == null) {
            Ui.warn(this, "明細を選んでください。");
            return;
        }

        try {
            Ui.busy(this, () -> session.ebImport.reset(session.currentUser(), line.lineId));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    void createReceipt(DataGridView grid) {
        var line = selectedLine(grid);
        if (line == null) {
            Ui.warn(this, "明細を選んでください。");
            return;
        }

        try {
            Ui.busyResult(this, () -> session.ebImport.createReceipt(session.currentUser(), line.lineId));
            reloadData();

            Ui.info(this, "入金伝票を作りました (未確定)。\n"
                    + "仕訳を立てるかどうかは、入金の画面で確定するときに決めます。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    void createReceipts() {
        var imp = selectedImport();
        if (imp == null) {
            Ui.warn(this, "取込を選んでください。");
            return;
        }

        var count = lineRows.stream().filter(EbLine::canCreateReceipt).count();
        if (count == 0) {
            Ui.warn(this, "入金伝票を作れる行がありません。");
            return;
        }

        if (!Ui.confirm(this, "取引先の決まっている " + count + " 件から、入金伝票をまとめて作ります。\n"
                + "伝票は未確定で作られます。よろしいですか?")) return;

        try {
            var result = Ui.busyResult(this,
                    () -> session.ebImport.createReceipts(session.currentUser(), imp.importId));

            reloadData();

            var message = result.created() + " 件の入金伝票を作りました。";
            if (!result.errors().isEmpty()) {
                message += "\n\n作れなかったもの (" + result.errors().size() + " 件)\n"
                        + String.join("\n", result.errors().stream().limit(10).toList());
            }

            Ui.info(this, message);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /**
     * 作った入金伝票を取り消して、行を「確定」に戻す。
     * 入金の画面から消そうとすると、この行との結び付きで止まるため、ここから消す。
     */
    private void cancelReceipt(DataGridView grid) {
        var line = selectedLine(grid);
        if (line == null || line.receiptId == null) {
            Ui.warn(this, "入金伝票のある明細を選んでください。");
            return;
        }

        if (!Ui.confirm(this, "入金伝票 " + line.receiptNo + " を取り消します。\n"
                + "この行は「確定」に戻り、入金を作り直せます。\n\nよろしいですか?")) return;

        try {
            Ui.busy(this, () -> session.ebImport.cancelReceipt(session.currentUser(), line.lineId));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void openReceipt(DataGridView grid) {
        var line = selectedLine(grid);
        if (line == null || line.receiptId == null) {
            Ui.warn(this, "入金伝票のある明細を選んでください。");
            return;
        }

        requestNavigate(Codes.Features.ArReceipt);
    }

    /*================================================================
     * 名義
     *==============================================================*/

    private void editAccount(boolean isNew) {
        PartnerAccount account = null;

        if (!isNew) {
            if (!(accounts.currentTag() instanceof PartnerAccount a)) {
                Ui.warn(this, "名義を選んでください。");
                return;
            }
            account = a;
        }

        var form = new EbAccountEditForm(session, account);
        if (form.showDialog(this) != DialogResult.OK) return;

        reloadData();
    }

    private void deleteAccount() {
        if (!(accounts.currentTag() instanceof PartnerAccount account)) {
            Ui.warn(this, "名義を選んでください。");
            return;
        }

        if (!Ui.confirm(this, Objects.toString(account.partnerName, "") + " の名義「" + account.payerName + "」を削除します。\nよろしいですか?"))
            return;

        try {
            Ui.busy(this, () -> session.ebImport.deleteAccount(session.currentUser(), account.accountId));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    void selectTab(int index) {
        tabs.setSelectedIndex(index);
    }

    List<EbLine> lineRows() {
        return lineRows;
    }
}
