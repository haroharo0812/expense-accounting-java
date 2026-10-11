package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.GridColumn;
import kikan.app.win.GridRow;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.ConstructionDemoPresets;
import kikan.core.models.Department;
import kikan.core.models.OpeningAccountLine;
import kikan.core.models.OpeningBatch;
import kikan.core.models.OpeningCheckResult;
import kikan.core.models.OpeningDetail;
import kikan.core.models.OpeningLotLine;
import kikan.core.models.OpeningNoteLine;
import kikan.core.models.OpeningPartnerLine;
import kikan.core.models.OpeningProjectLine;
import kikan.core.models.OpeningStockLine;
import kikan.core.models.Partner;
import kikan.core.models.Product;
import kikan.core.models.Store;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 導入残高登録。
 *
 * 前のシステムから移ってくるとき、使い始める日の朝の残高を入れる。
 * 科目 × 部門の残高だけでは足りないので、その下に補助明細を置く。
 *
 *   売掛金 1,000 万円 ── 誰にいくら請求中なのか
 *   在庫   500 万円   ── 何がいくつあるのか
 *   手形   300 万円   ── いつ期日が来るのか
 *   工事              ── 受注・実行予算・累計原価・出来高の 4 つ
 *   製造ロット        ── 材料費・労務費・経費の内訳
 *
 * 入れ終わったら [検算] で、科目残高と補助明細の合計が一致しているかを見る。
 * 合わないまま確定すると、移行後に原因を探すことになる。
 * 確定すると期首残高 (試算表が読む表) と在庫に反映される。
 */
public final class OpeningView extends ViewBase {
    private final DataGridView batches = Ui.grid();
    private final JTabbedPane tabs = new JTabbedPane();
    private final DataGridView check = Ui.grid();

    private final DataGridView accounts = Ui.grid();
    private final DataGridView ar = Ui.grid();
    private final DataGridView ap = Ui.grid();
    private final DataGridView stocks = Ui.grid();
    private final DataGridView notes = Ui.grid();
    private final DataGridView projects = Ui.grid();
    private final DataGridView lots = Ui.grid();

    private final JLabel state = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel balance = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel checkNote = Ui.label("", Ui.FontSub, Ui.TextMain);

    private List<OpeningBatch> batchList = new ArrayList<>();

    /** 一覧と検算のカード。高さを画面の高さに合わせて変える。 */
    private final WPanel batchCard;
    private final WPanel checkCard;
    private OpeningBatch current;
    private OpeningDetail detail = new OpeningDetail();

    private List<Account> accountMaster = new ArrayList<>();
    private List<Department> deptMaster = new ArrayList<>();
    private List<Partner> partnerMaster = new ArrayList<>();
    private List<Product> productMaster = new ArrayList<>();
    private List<Store> storeMaster = new ArrayList<>();

    public OpeningView(Session session) {
        super(session);
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);

        Win.dock(checkNote, Dock.TOP);
        Win.height(checkNote, 32);
        checkNote.setBorder(BorderFactory.createEmptyBorder(6, 2, 0, 2));
        checkNote.setVerticalAlignment(SwingConstants.TOP);

        var header = Ui.pageHeader("導入残高登録",
                "使い始める前の残高を入れます。科目 × 部門の残高と、売掛・買掛・在庫・手形・工事・仕掛の補助明細を"
                + "突き合わせてから確定してください。");

        /*--- 操作 ---*/
        var addBtn = Ui.primaryButton("新規作成", 110);
        addBtn.addActionListener(e -> create());

        var save = Ui.primaryButton("この表を保存", 130);
        save.addActionListener(e -> saveActiveTab());

        var checkBtn = Ui.normalButton("検算", 90);
        checkBtn.addActionListener(e -> runCheck());

        var fixBtn = Ui.normalButton("確定", 90);
        fixBtn.addActionListener(e -> fix());

        var unfixBtn = Ui.normalButton("確定を取消", 110);
        unfixBtn.addActionListener(e -> unfix());

        var deleteBtn = Ui.dangerButton("削除", 90);
        deleteBtn.addActionListener(e -> delete());

        var reload = Ui.normalButton("最新にする", 110);
        reload.addActionListener(e -> reloadData());

        var bar = new WPanel().dock(Dock.TOP).height(48).back(Color.WHITE).padding(0, 8, 0, 0);
        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Color.WHITE);
        flow.addAll(addBtn, save, checkBtn, fixBtn, unfixBtn, deleteBtn, reload);
        bar.add(flow);

        /* C# は状態の 2 行をボタンの段の右 (幅 420) に置いていたが、メイン画面が最小 (中の幅 約 890) だと
           ボタンと重なる。Java 版では「導入残高」の見出しの右に 1 行で出す (下の batchCard)。 */
        var info = new FlowPanel().wrap(false).back(Color.WHITE);
        Win.margin(state, 0, 0, 16, 0);
        Win.margin(balance, 0, 1, 0, 0);
        info.addAll(state, balance);

        /*--- 登録の一覧 ---*/
        batches.columns.addRange(
                Ui.col("No", "登録番号", 130),
                Ui.col("Title", "名称", 230),
                Ui.col("Year", "年度", 70, true),
                Ui.col("Date", "基準日", 100),
                Ui.col("Status", "状態", 80),
                Ui.col("Fixed", "確定日時", 140),
                Ui.col("User", "作成者", 110));
        batches.onSelectionChanged(this::showSelected);

        batchCard = Ui.card("導入残高");
        batchCard.dock(Dock.TOP);
        batchCard.height(190);
        batchCard.add(batches);
        Win.add(batchCard, info, 100, 10);

        /*--- タブ ---*/
        buildAccountsTab();
        buildPartnerTab(ar, "売掛金", "請求番号", "請求日");
        buildPartnerTab(ap, "買掛金", "仕入番号", "仕入日");
        buildStockTab();
        buildNoteTab();
        buildProjectTab();
        buildLotTab();

        var tabCard = Ui.card("明細");
        tabCard.dock(Dock.FILL);
        tabCard.add(tabs);

        /*--- 検算 ---*/
        check.columns.addRange(
                Ui.col("Section", "区分", 140),
                Ui.col("Account", "科目", 200),
                Ui.moneyCol("AccountAmount", "科目残高", 150),
                Ui.moneyCol("DetailAmount", "補助明細の合計", 160),
                Ui.col("Count", "明細数", 80, true, "#,##0"),
                Ui.moneyCol("Diff", "差", 150),
                Ui.col("Judge", "判定", 100));

        checkCard = Ui.card("検算 (科目残高と補助明細の突き合わせ)");
        checkCard.dock(Dock.BOTTOM);
        checkCard.height(230);

        checkCard.add(check);
        checkCard.add(checkNote);

        add(tabCard);
        add(checkCard);
        add(batchCard);
        add(bar);
        add(header);
    }

    /**
     * 高さに合わせて、一覧を 130〜190、検算を 170〜230 の間で縮める (C# は 190 / 230 で固定。
     * メイン画面が最小だと明細のタブがほとんど見えなくなるため)。
     */
    @Override
    public void doLayout() {
        if (batchCard != null && checkCard != null) {
            int extra = Math.clamp((getHeight() - 610) * 60 / 250, 0, 60);
            if (Win.heightOf(batchCard) != 130 + extra) Win.height(batchCard, 130 + extra);
            if (Win.heightOf(checkCard) != 170 + extra) Win.height(checkCard, 170 + extra);
        }
        super.doLayout();
    }

    /*================================================================
     * タブの組み立て
     *==============================================================*/

    private WPanel addTab(String title, DataGridView grid) {
        var page = new WPanel().back(Color.WHITE).padding(6);
        Win.dock(grid, Dock.FILL);
        grid.setReadOnly(false);
        grid.setAllowUserToAddRows(true);
        grid.setAllowUserToDeleteRows(true);
        // EditMode = EditOnEnter : セルを選ぶとすぐ入力できる
        grid.onCellClick(e -> {
            if (!grid.isReadOnly() && e.rowIndex >= 0 && e.columnIndex >= 0
                    && !grid.columns.get(e.columnIndex).readOnly)
                SwingUtilities.invokeLater(grid::beginEdit);
        });

        /* 選択肢に無い値がセルに入ると、DataGridView は既定でエラーのダイアログを出す。
           マスタから消された科目や取引先が残っている導入残高を開いただけで
           ダイアログが積み上がって操作できなくなるため、黙って受け取る。
           値そのものは SetComboValue が選択肢へ足しているので消えない。 */
        grid.onDataError(() -> { });

        page.add(grid);
        tabs.addTab(title, page);
        return page;
    }

    /**
     * 選択肢の列に値を入れる。選択肢に無ければ足してから入れる。
     * マスタから消されたコードが明細に残っていても、値を落とさずに出すため。
     */
    private static void setComboValue(DataGridView grid, GridRow row, String column, String value) {
        var text = value == null || value.isBlank() ? "" : value;

        if (grid.columns.contains(column)) {
            var col = grid.columns.get(column);
            if (col.kind == GridColumn.Kind.COMBO && !text.isEmpty() && !col.items().contains(text)) {
                col.items().add(text);
            }
        }

        row.cells(column).setValue(text);
    }

    private static GridColumn combo(String name, String header, int width) {
        return GridColumn.combo(name, header, width);
    }

    private void buildAccountsTab() {
        accounts.columns.addRange(
                combo("Account", "科目", 220), combo("Dept", "部門", 180),
                Ui.col("Debit", "借方", 140, true, "#,##0"),
                Ui.col("Credit", "貸方", 140, true, "#,##0"),
                Ui.col("Remarks", "備考", 280));
        addTab("科目残高", accounts);
    }

    private void buildPartnerTab(DataGridView grid, String title, String docLabel, String dateLabel) {
        grid.columns.addRange(
                combo("Partner", "取引先", 200), combo("Account", "科目", 180), combo("Dept", "部門", 160),
                Ui.col("DocNo", docLabel, 130),
                Ui.col("DocDate", dateLabel, 110),
                Ui.col("Due", "期日", 110),
                Ui.col("Amount", "金額", 140, true, "#,##0"),
                Ui.col("Remarks", "備考", 220));
        addTab(title, grid);
    }

    private void buildStockTab() {
        var stateCol = combo("State", "状態", 110);
        var names = new ArrayList<Object>();
        for (var s : new String[] { Codes.StockMaterial, Codes.StockWip, Codes.StockSemi, Codes.StockFinished })
            names.add(Codes.stockStateName(s));
        stateCol.items(names);

        stocks.columns.addRange(
                combo("Product", "品目", 240), stateCol, combo("Store", "置き場所", 160),
                combo("Account", "科目", 160), combo("Dept", "部門", 150),
                Ui.col("Qty", "数量", 110, true, "#,##0.###"),
                Ui.col("Cost", "単価", 120, true, "#,##0.00"),
                Ui.col("Amount", "金額", 140, true, "#,##0"),
                Ui.col("Remarks", "備考", 200));
        addTab("在庫", stocks);
    }

    private void buildNoteTab() {
        var dir = combo("Direction", "受取/支払", 100);
        dir.items(new ArrayList<Object>(List.of("受取", "支払")));

        var type = combo("Type", "種類", 130);
        type.items(new ArrayList<Object>(List.of("約束手形", "小切手", "電子記録債権")));

        notes.columns.addRange(
                dir, type,
                Ui.col("NoteNo", "証書番号", 150),
                combo("Partner", "取引先", 180), combo("Account", "科目", 170), combo("Dept", "部門", 150),
                Ui.col("Issue", "振出日", 110),
                Ui.col("Due", "期日", 110),
                Ui.col("Bank", "銀行", 150),
                Ui.col("Amount", "金額", 140, true, "#,##0"),
                Ui.col("Remarks", "備考", 180));
        addTab("手形・でんさい", notes);
    }

    private void buildProjectTab() {
        projects.columns.addRange(
                Ui.col("Code", "工事コード", 130),
                Ui.col("Name", "工事名", 240),
                combo("Partner", "発注者", 170), combo("Type", "業種", 170), combo("Dept", "部門", 150),
                Ui.col("Start", "着工", 100),
                Ui.col("End", "完成予定", 100),
                Ui.col("Contract", "受注金額", 140, true, "#,##0"),
                Ui.col("Budget", "実行予算", 140, true, "#,##0"),
                Ui.col("Cost", "累計原価", 140, true, "#,##0"),
                Ui.col("Progress", "計上済出来高", 150, true, "#,##0"),
                Ui.col("Billed", "うち請求済", 140, true, "#,##0"),
                Ui.col("Judge", "見かた", 200));
        projects.columns.get("Judge").readOnly = true;
        projects.onCellEndEdit(e -> {
            if (e.rowIndex >= 0) judgeProject(e.rowIndex);
        });
        addTab("工事", projects);
    }

    private void buildLotTab() {
        lots.columns.addRange(
                Ui.col("LotNo", "ロット番号", 150),
                combo("Product", "品目", 240), combo("Dept", "部門", 150),
                Ui.col("Planned", "計画数", 110, true, "#,##0.###"),
                Ui.col("Completed", "完成数", 110, true, "#,##0.###"),
                Ui.col("Material", "材料費", 130, true, "#,##0"),
                Ui.col("Labor", "労務費", 130, true, "#,##0"),
                Ui.col("Overhead", "経費", 130, true, "#,##0"),
                Ui.col("Total", "合計", 140, true, "#,##0"),
                Ui.col("Start", "着手日", 110),
                Ui.col("Remarks", "備考", 180));
        lots.columns.get("Total").readOnly = true;
        lots.onCellEndEdit(e -> {
            if (e.rowIndex >= 0) sumLot(e.rowIndex);
        });
        addTab("製造ロット", lots);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        run(() -> {
            accountMaster = session.master.listAccounts();
            deptMaster = session.master.listDepartments();
            partnerMaster = session.master.listPartners();
            productMaster = session.product.listProducts();
            storeMaster = session.spa.listStores();
            batchList = session.opening.listBatches();
        });

        fillComboItems();

        batches.rows.clear();
        for (var b : batchList) {
            Ui.addRow(batches,
                    b.openingNo, b.title, b.fiscalYear, Fmt.d(b.openingDate, "yyyy/MM/dd"),
                    b.statusName(),
                    b.fixedAt == null ? "" : Fmt.d(b.fixedAt, "yyyy/MM/dd HH:mm"),
                    b.createdByName == null ? "" : b.createdByName);
        }

        if (!batchList.isEmpty()) batches.rows.get(0).setSelected(true);
        showSelected();
    }

    private static void fill(DataGridView grid, String column, List<String> items, boolean withEmpty) {
        if (!grid.columns.contains(column)) return;
        var col = grid.columns.get(column);
        if (col.kind != GridColumn.Kind.COMBO) return;

        var list = new ArrayList<Object>();
        if (withEmpty) list.add("(指定しない)");
        list.addAll(items);
        col.items(list);
    }

    private static void fill(DataGridView grid, String column, List<String> items) {
        fill(grid, column, items, false);
    }

    private void fillComboItems() {
        var accountItems = accountMaster.stream().map(a -> a.accountCode + " " + a.accountName).toList();
        var deptItems = deptMaster.stream().map(d -> d.deptCode + " " + d.deptName).toList();
        var partnerItems = partnerMaster.stream().map(p -> p.partnerCode + " " + p.partnerName).toList();
        var productItems = productMaster.stream().map(p -> p.productCode + " " + p.productName).toList();
        var storeItems = storeMaster.stream().map(s -> s.storeCode + " " + s.storeName).toList();

        for (var g : new DataGridView[] { accounts, ar, ap, stocks, notes }) {
            fill(g, "Account", accountItems);
            fill(g, "Dept", deptItems);
            fill(g, "Partner", partnerItems);
        }

        fill(projects, "Dept", deptItems);
        fill(projects, "Partner", partnerItems, true);
        fill(lots, "Dept", deptItems);
        fill(stocks, "Product", productItems);
        fill(lots, "Product", productItems);
        fill(stocks, "Store", storeItems, true);

        if (projects.columns.contains("Type") && projects.columns.get("Type").kind == GridColumn.Kind.COMBO) {
            var type = projects.columns.get("Type");
            var list = new ArrayList<Object>();
            list.add("(指定しない)");
            for (var t : ConstructionDemoPresets.All)
                list.add(t.constTypeCode + " " + t.constTypeName);
            type.items(list);
        }
    }

    private void showSelected() {
        var row = batches.getCurrentRow();
        var index = row == null ? -1 : row.index();
        current = index >= 0 && index < batchList.size() ? batchList.get(index) : null;

        clearGrids();
        check.rows.clear();
        checkNote.setText("");

        if (current == null) {
            state.setText("導入残高はまだありません");
            balance.setText("[新規作成] から始めてください");
            return;
        }

        var id = current.openingId;
        run(() -> detail = session.opening.getDetail(id));

        fillAccounts();
        fillPartners(ar, detail.receivables);
        fillPartners(ap, detail.payables);
        fillStocks();
        fillNotes();
        fillProjects();
        fillLots();

        var editable = current.isEditable();
        for (var g : allGrids()) {
            g.setReadOnly(!editable);
            g.setAllowUserToAddRows(editable);
            g.setAllowUserToDeleteRows(editable);
        }
        if (editable) {
            projects.columns.get("Judge").readOnly = true;
            lots.columns.get("Total").readOnly = true;
        }

        /* 明細の件数は見出しの行には書かない。
           DataGridView はセルへの代入で選択が動くことがあり、
           SelectionChanged → ShowSelected → 代入 …… と止まらなくなる。
           件数は下の帯に出す。 */
        state.setText(current.openingNo + " " + current.title + " (" + current.statusName() + ")");
        balance.setText(current.fiscalYear + " 年度 ／ 基準日 " + Fmt.d(current.openingDate, "yyyy/MM/dd")
                + " ／ 明細 " + detail.totalLineCount() + " 行");

        runCheck();
    }

    private List<DataGridView> allGrids() {
        return List.of(accounts, ar, ap, stocks, notes, projects, lots);
    }

    private void clearGrids() {
        for (var g : allGrids()) g.rows.clear();
    }

    /*----------------------------------------------------------------
     * 表への流し込み
     *--------------------------------------------------------------*/

    private static String label(String code, String name) {
        return code == null || code.isBlank() ? "(指定しない)" : code + " " + (name == null ? "" : name);
    }

    private static String dateText(LocalDate d) {
        return d == null ? "" : Fmt.d(d, "yyyy/MM/dd");
    }

    private void fillAccounts() {
        for (var l : detail.accounts) {
            var i = accounts.rows.add();
            var row = accounts.rows.get(i);
            setComboValue(accounts, row, "Account", label(l.accountCode, l.accountName));
            setComboValue(accounts, row, "Dept", label(l.deptCode, l.deptName));
            row.cells("Debit").setValue(l.debitAmount);
            row.cells("Credit").setValue(l.creditAmount);
            row.cells("Remarks").setValue(l.remarks == null ? "" : l.remarks);
        }
    }

    private void fillPartners(DataGridView grid, List<OpeningPartnerLine> lines) {
        for (var l : lines) {
            var i = grid.rows.add();
            var row = grid.rows.get(i);
            setComboValue(grid, row, "Partner", label(l.partnerCode, l.partnerName));
            setComboValue(grid, row, "Account", label(l.accountCode, l.accountName));
            setComboValue(grid, row, "Dept", label(l.deptCode, l.deptName));
            row.cells("DocNo").setValue(l.documentNo == null ? "" : l.documentNo);
            row.cells("DocDate").setValue(dateText(l.documentDate));
            row.cells("Due").setValue(dateText(l.dueDate));
            row.cells("Amount").setValue(l.amount);
            row.cells("Remarks").setValue(l.remarks == null ? "" : l.remarks);
        }
    }

    private void fillStocks() {
        for (var l : detail.stocks) {
            var i = stocks.rows.add();
            var row = stocks.rows.get(i);
            setComboValue(stocks, row, "Product", label(l.productCode, l.productName));
            setComboValue(stocks, row, "State", l.stockStateName());
            setComboValue(stocks, row, "Store", l.storeCode == null || l.storeCode.isBlank()
                    ? "(指定しない)" : label(l.storeCode, l.storeName));
            setComboValue(stocks, row, "Account", label(l.accountCode, l.accountName));
            setComboValue(stocks, row, "Dept", label(l.deptCode, l.deptName));
            row.cells("Qty").setValue(l.quantity);
            row.cells("Cost").setValue(l.unitCost);
            row.cells("Amount").setValue(l.amount);
            row.cells("Remarks").setValue(l.remarks == null ? "" : l.remarks);
        }
    }

    private void fillNotes() {
        for (var l : detail.notes) {
            var i = notes.rows.add();
            var row = notes.rows.get(i);
            setComboValue(notes, row, "Direction", l.directionName());
            setComboValue(notes, row, "Type", noteTypeLabel(l.noteType));
            row.cells("NoteNo").setValue(l.noteNo);
            setComboValue(notes, row, "Partner", label(l.partnerCode, l.partnerName));
            setComboValue(notes, row, "Account", label(l.accountCode, l.accountName));
            setComboValue(notes, row, "Dept", label(l.deptCode, l.deptName));
            row.cells("Issue").setValue(dateText(l.issueDate));
            row.cells("Due").setValue(Fmt.d(l.dueDate, "yyyy/MM/dd"));
            row.cells("Bank").setValue(l.bankName == null ? "" : l.bankName);
            row.cells("Amount").setValue(l.amount);
            row.cells("Remarks").setValue(l.remarks == null ? "" : l.remarks);
        }
    }

    private void fillProjects() {
        for (var l : detail.projects) {
            var i = projects.rows.add();
            var row = projects.rows.get(i);
            row.cells("Code").setValue(l.projectCode);
            row.cells("Name").setValue(l.projectName);
            setComboValue(projects, row, "Partner", label(l.partnerCode, l.partnerName));
            setComboValue(projects, row, "Type", label(l.constTypeCode, l.constTypeName));
            setComboValue(projects, row, "Dept", label(l.deptCode, l.deptName));
            row.cells("Start").setValue(dateText(l.startDate));
            row.cells("End").setValue(dateText(l.endDate));
            row.cells("Contract").setValue(l.contractAmount);
            row.cells("Budget").setValue(l.budgetAmount);
            row.cells("Cost").setValue(l.costToDate);
            row.cells("Progress").setValue(l.progressAmount);
            row.cells("Billed").setValue(l.billedAmount);
            judgeProject(i);
        }
    }

    private void fillLots() {
        for (var l : detail.lots) {
            var i = lots.rows.add();
            var row = lots.rows.get(i);
            row.cells("LotNo").setValue(l.lotNo);
            setComboValue(lots, row, "Product", label(l.productCode, l.productName));
            setComboValue(lots, row, "Dept", label(l.deptCode, l.deptName));
            row.cells("Planned").setValue(l.plannedQty);
            row.cells("Completed").setValue(l.completedQty);
            row.cells("Material").setValue(l.materialCost);
            row.cells("Labor").setValue(l.laborCost);
            row.cells("Overhead").setValue(l.overheadCost);
            row.cells("Total").setValue(l.totalCost());
            row.cells("Start").setValue(dateText(l.startDate));
            row.cells("Remarks").setValue(l.remarks == null ? "" : l.remarks);
        }
    }

    /** 工事の 4 つの数字から、読みかたを 1 行添える。 */
    private void judgeProject(int rowIndex) {
        if (rowIndex >= projects.rows.count()) return;
        var row = projects.rows.get(rowIndex);
        if (row.isNewRow()) return;

        var line = new OpeningProjectLine();
        line.contractAmount = dec(row.cells("Contract").getValue());
        line.budgetAmount = dec(row.cells("Budget").getValue());
        line.costToDate = dec(row.cells("Cost").getValue());
        line.progressAmount = dec(row.cells("Progress").getValue());
        line.billedAmount = dec(row.cells("Billed").getValue());

        var text = line.isCostAhead()
                ? "原価 " + Fmt.n(line.costRate(), "0.0") + "% > 出来高 " + Fmt.n(line.progressRate(), "0.0") + "%"
                : "原価 " + Fmt.n(line.costRate(), "0.0") + "% / 出来高 " + Fmt.n(line.progressRate(), "0.0") + "%";

        if (line.unbilledAmount().signum() > 0) text += " / 未請求 " + Fmt.n0(line.unbilledAmount());

        row.cells("Judge").setValue(text);
        row.cells("Judge").style().foreColor = line.isCostAhead() ? Ui.Warning : Ui.TextSub;
    }

    private void sumLot(int rowIndex) {
        if (rowIndex >= lots.rows.count()) return;
        var row = lots.rows.get(rowIndex);
        if (row.isNewRow()) return;

        row.cells("Total").setValue(
                dec(row.cells("Material").getValue()).add(dec(row.cells("Labor").getValue())).add(dec(row.cells("Overhead").getValue())));
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「この表を保存」の処理 (テストからも呼ぶ)。 */
    public void saveActiveTab() {
        if (current == null) {
            Ui.warn(this, "導入残高を選んでください。");
            return;
        }
        if (!current.isEditable()) {
            Ui.warn(this, "確定した導入残高は変更できません。");
            return;
        }

        var id = current.openingId;
        var actor = session.currentUser();

        var ok = switch (tabs.getSelectedIndex()) {
            case 0 -> tryRun(() -> session.opening.saveAccounts(actor, id, readAccounts()));
            case 1 -> tryRun(() -> session.opening.savePartnerLines(actor, id, Codes.OpeningAr, readPartners(ar, Codes.OpeningAr)));
            case 2 -> tryRun(() -> session.opening.savePartnerLines(actor, id, Codes.OpeningAp, readPartners(ap, Codes.OpeningAp)));
            case 3 -> tryRun(() -> session.opening.saveStocks(actor, id, readStocks()));
            case 4 -> tryRun(() -> session.opening.saveNotes(actor, id, readNotes()));
            case 5 -> tryRun(() -> session.opening.saveProjects(actor, id, readProjects()));
            case 6 -> tryRun(() -> session.opening.saveLots(actor, id, readLots()));
            default -> false;
        };

        if (!ok) return;

        run(() -> detail = session.opening.getDetail(id));
        runCheck();
    }

    private List<OpeningAccountLine> readAccounts() {
        var list = new ArrayList<OpeningAccountLine>();
        for (var row : rows(accounts)) {
            var x = new OpeningAccountLine();
            x.accountCode = code(row, "Account");
            x.deptCode = code(row, "Dept");
            x.debitAmount = dec(row.cells("Debit").getValue());
            x.creditAmount = dec(row.cells("Credit").getValue());
            x.remarks = str(row, "Remarks");
            list.add(x);
        }
        return list;
    }

    private List<OpeningPartnerLine> readPartners(DataGridView grid, String section) {
        var list = new ArrayList<OpeningPartnerLine>();
        for (var row : rows(grid)) {
            var x = new OpeningPartnerLine();
            x.section = section;
            x.partnerCode = code(row, "Partner");
            x.accountCode = code(row, "Account");
            x.deptCode = code(row, "Dept");
            x.documentNo = str(row, "DocNo");
            x.documentDate = date(row, "DocDate");
            x.dueDate = date(row, "Due");
            x.amount = dec(row.cells("Amount").getValue());
            x.remarks = str(row, "Remarks");
            list.add(x);
        }
        return list;
    }

    private List<OpeningStockLine> readStocks() {
        var list = new ArrayList<OpeningStockLine>();
        for (var row : rows(stocks)) {
            var x = new OpeningStockLine();
            x.productCode = code(row, "Product");
            x.stockState = stockStateOf(str(row, "State"));
            x.storeCode = code(row, "Store");
            x.accountCode = code(row, "Account");
            x.deptCode = code(row, "Dept");
            x.quantity = dec(row.cells("Qty").getValue());
            x.unitCost = dec(row.cells("Cost").getValue());
            x.amount = dec(row.cells("Amount").getValue());
            x.remarks = str(row, "Remarks");
            list.add(x);
        }
        return list;
    }

    private List<OpeningNoteLine> readNotes() {
        var list = new ArrayList<OpeningNoteLine>();
        for (var row : rows(notes)) {
            var x = new OpeningNoteLine();
            x.noteDirection = "支払".equals(str(row, "Direction")) ? Codes.NotePay : Codes.NoteReceive;
            x.noteType = noteTypeCode(str(row, "Type"));
            var no = str(row, "NoteNo");
            x.noteNo = no != null ? no : "";
            x.partnerCode = code(row, "Partner");
            x.accountCode = code(row, "Account");
            x.deptCode = code(row, "Dept");
            x.issueDate = date(row, "Issue");
            var due = date(row, "Due");
            x.dueDate = due != null ? due : current.openingDate;
            x.bankName = str(row, "Bank");
            x.amount = dec(row.cells("Amount").getValue());
            x.remarks = str(row, "Remarks");
            list.add(x);
        }
        return list;
    }

    private List<OpeningProjectLine> readProjects() {
        var list = new ArrayList<OpeningProjectLine>();
        for (var row : rows(projects)) {
            var x = new OpeningProjectLine();
            var c = str(row, "Code");
            x.projectCode = c != null ? c : "";
            var n = str(row, "Name");
            x.projectName = n != null ? n : "";
            x.partnerCode = code(row, "Partner");
            x.constTypeCode = code(row, "Type");
            x.deptCode = code(row, "Dept");
            x.startDate = date(row, "Start");
            x.endDate = date(row, "End");
            x.contractAmount = dec(row.cells("Contract").getValue());
            x.budgetAmount = dec(row.cells("Budget").getValue());
            x.costToDate = dec(row.cells("Cost").getValue());
            x.progressAmount = dec(row.cells("Progress").getValue());
            x.billedAmount = dec(row.cells("Billed").getValue());
            x.accountCode = "1310";
            list.add(x);
        }
        return list;
    }

    private List<OpeningLotLine> readLots() {
        var list = new ArrayList<OpeningLotLine>();
        for (var row : rows(lots)) {
            var x = new OpeningLotLine();
            var no = str(row, "LotNo");
            x.lotNo = no != null ? no : "";
            x.productCode = code(row, "Product");
            x.deptCode = code(row, "Dept");
            x.plannedQty = dec(row.cells("Planned").getValue());
            x.completedQty = dec(row.cells("Completed").getValue());
            x.materialCost = dec(row.cells("Material").getValue());
            x.laborCost = dec(row.cells("Labor").getValue());
            x.overheadCost = dec(row.cells("Overhead").getValue());
            x.startDate = date(row, "Start");
            x.accountCode = "1330";
            list.add(x);
        }
        return list;
    }

    /*----------------------------------------------------------------
     * 表からの読み取り
     *--------------------------------------------------------------*/

    private static List<GridRow> rows(DataGridView grid) {
        return grid.rows.stream().filter(r -> !r.isNewRow()).toList();
    }

    private static String str(GridRow row, String column) {
        var text = row.cells(column).getValue() instanceof String s ? s : null;
        return text == null || text.isBlank() ? null : text.strip();
    }

    /** 「コード 名前」からコードだけ取り出す。「(指定しない)」は空。 */
    private static String code(GridRow row, String column) {
        var text = str(row, column);
        if (text == null || text.startsWith("(")) return "";
        var space = text.indexOf(' ');
        return space > 0 ? text.substring(0, space) : text;
    }

    private static BigDecimal dec(Object value) {
        if (value == null) return BigDecimal.ZERO;
        if (value instanceof BigDecimal d) return d;
        try {
            return new BigDecimal(value.toString().strip().replace(",", ""));
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /** C# の DateTime.TryParse (yyyy/MM/dd・yyyy-MM-dd・yyyy/M/d)。読めなければ null。 */
    private static LocalDate date(GridRow row, String column) {
        var text = str(row, column);
        if (text == null) return null;
        var parts = text.replace('-', '/').replace('.', '/').split("/");
        if (parts.length != 3) return null;
        try {
            return LocalDate.of(Integer.parseInt(parts[0].strip()), Integer.parseInt(parts[1].strip()),
                    Integer.parseInt(parts[2].strip().split(" ")[0]));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String stockStateOf(String name) {
        if (name == null) return Codes.StockFinished;
        return switch (name) {
            case "材料" -> Codes.StockMaterial;
            case "仕掛品" -> Codes.StockWip;
            case "半製品" -> Codes.StockSemi;
            default -> Codes.StockFinished;
        };
    }

    private static String noteTypeLabel(String code) {
        if (code == null) return "約束手形";
        return switch (code) {
            case "CHECK" -> "小切手";
            case "DENSAI" -> "電子記録債権";
            default -> "約束手形";
        };
    }

    private static String noteTypeCode(String label) {
        if (label == null) return "PROMISSORY";
        return switch (label) {
            case "小切手" -> "CHECK";
            case "電子記録債権" -> "DENSAI";
            default -> "PROMISSORY";
        };
    }

    /*================================================================
     * 検算・確定
     *==============================================================*/

    /** 「検算」の処理 (テストからも呼ぶ)。 */
    public void runCheck() {
        if (current == null) return;

        var id = current.openingId;
        var holder = new OpeningCheckResult[1];
        if (!tryRun(() -> holder[0] = session.opening.check(id))) return;
        var result = holder[0];

        check.rows.clear();
        for (var r : result.rows) {
            var matched = r.isMatched(result.tolerance);
            var index = Ui.addRow(check,
                    r.sectionName(), r.accountName, r.accountAmount, r.detailAmount, r.detailCount,
                    r.diff(), matched ? "一致" : "不一致");

            if (!matched) check.rows.get(index).cells("Judge").style().foreColor = Ui.Danger;
        }

        checkNote.setText("借方 " + Ui.yen(result.totalDebit) + " ／ 貸方 " + Ui.yen(result.totalCredit)
                + " ／ " + result.summary()
                + (result.tolerance.signum() > 0 ? " (許容差 " + Fmt.n0(result.tolerance) + " 円)" : ""));
        checkNote.setForeground(result.canFix() ? Ui.Accent : Ui.Danger);
    }

    private void create() {
        var form = new OpeningCreateForm(session);
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    /** 「確定」の処理 (テストからも呼ぶ)。 */
    public void fix() {
        if (current == null) {
            Ui.warn(this, "導入残高を選んでください。");
            return;
        }

        if (!Ui.confirm(this,
                current.openingNo + " を確定します。\n\n"
                + "・" + current.fiscalYear + " 年度の期首残高として試算表に出ます\n"
                + "・在庫の明細を在庫数量に反映します\n\n"
                + "よろしいですか。"))
            return;

        var id = current.openingId;
        var holder = new OpeningCheckResult[1];
        if (!tryRun(() -> holder[0] = session.opening.fix(session.currentUser(), id))) return;

        Ui.info(this, "確定しました。\n\n" + holder[0].summary());
        reloadData();
    }

    private void unfix() {
        if (current == null) {
            Ui.warn(this, "導入残高を選んでください。");
            return;
        }

        var form = new ReasonForm("確定の取消", "取消の理由",
                "期首残高は消しますが、在庫への反映は戻しません。\n"
                + "使い始めたあとの入出庫が乗っているため、戻すと帳簿と現物が合わなくなります。");

        if (form.showDialog(this) != DialogResult.OK) return;

        var id = current.openingId;
        if (tryRun(() -> session.opening.unfix(session.currentUser(), id, form.reason())))
            reloadData();
    }

    /** 「削除」の処理 (テストからも呼ぶ)。 */
    public void delete() {
        if (current == null) {
            Ui.warn(this, "導入残高を選んでください。");
            return;
        }
        if (!Ui.confirm(this, current.openingNo + " を削除しますか。明細もすべて消えます。")) return;

        var id = current.openingId;
        if (tryRun(() -> session.opening.deleteBatch(session.currentUser(), id)))
            reloadData();
    }

    /*--- テスト用 ---*/

    /** 登録の一覧 (テスト用)。 */
    public List<OpeningBatch> batchList() {
        return batchList;
    }

    /** 選んでいる登録 (テスト用)。 */
    public OpeningBatch current() {
        return current;
    }

    /** 登録を選ぶ (テスト用)。 */
    public void selectBatch(int openingId) {
        for (int i = 0; i < batchList.size(); i++) {
            if (batchList.get(i).openingId == openingId) batches.selectRow(i);
        }
    }

    /** タブを選ぶ (テスト用)。 */
    public void selectTab(int index) {
        tabs.setSelectedIndex(index);
    }

    /** タブ (テスト用)。 */
    public JTabbedPane tabs() {
        return tabs;
    }

    /** 明細の表 (テスト用)。0 = 科目残高 … 6 = 製造ロット。 */
    public DataGridView tabGrid(int index) {
        return allGrids().get(index);
    }

    /** 検算の表 (テスト用)。 */
    public DataGridView checkGrid() {
        return check;
    }

    /** 検算の説明 (テスト用)。 */
    public String checkNoteText() {
        return checkNote.getText();
    }

    /** 見出しの状態 (テスト用)。 */
    public String stateText() {
        return state.getText();
    }
}
