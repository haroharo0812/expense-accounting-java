package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.Partner;
import kikan.core.models.TaxClass;

import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import java.awt.Color;
import java.awt.Component;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 仕訳の入力・修正。転記済みの場合は参照のみ。 */
public final class JournalEditForm extends FormBase {
    private final Session session;
    private final Journal journal;
    private final boolean readOnly;

    private final List<Account> accounts;
    private final List<Department> departments;
    private final List<Partner> partners;
    private final List<TaxClass> taxes;

    private final JLabel journalNo = Ui.value("(新規)");
    private final JLabel statusLabel = Ui.value("");
    private final DatePicker date = Ui.datePicker(140);
    private final ComboBox type = Ui.combo(150);
    private final TextBox description = Ui.text(520);
    private final JLabel periodInfo = Ui.label("", Ui.FontSub, Ui.TextSub);

    private final DataGridView grid = new DataGridView();
    private final JLabel totals = new JLabel();

    private static final String ColDrCr = "DrCr";
    private static final String ColAccount = "Account";
    private static final String ColDept = "Dept";
    private static final String ColPartner = "Partner";
    private static final String ColAmount = "Amount";
    private static final String ColTax = "Tax";
    private static final String ColTaxAmount = "TaxAmount";
    private static final String ColDesc = "Description";

    public JournalEditForm(Session session, Journal journal, boolean readOnly) {
        this.session = session;
        this.journal = journal;
        this.readOnly = readOnly;

        accounts = session.master.listAccounts(true, true);
        departments = session.master.listDepartments(true, true);
        partners = session.master.listPartners();
        taxes = session.master.listTaxClasses();

        setText(journal.journalId == 0 ? "仕訳の新規入力" : "仕訳 " + journal.journalNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        minimumSize(1080, 640);
        clientSize(1120, 680);
        padding(16, 12, 16, 12);

        Win.dock(totals, Dock.BOTTOM);
        Win.height(totals, 34);
        totals.setFont(Ui.FontBold);
        totals.setForeground(Ui.PrimaryDark);
        totals.setOpaque(true);
        totals.setBackground(Ui.PrimaryLight);
        totals.setBorder(BorderFactory.createEmptyBorder(8, 12, 6, 12));
        totals.setVerticalAlignment(SwingConstants.TOP);

        buildLayout();
        loadValues();
    }

    private void buildLayout() {
        var header = Ui.pageHeader(readOnly ? "仕訳の参照" : "仕訳の入力",
                readOnly
                        ? "転記済み・取消済みの仕訳は変更できません。修正が必要な場合は取消 (赤伝) を作成してください。"
                        : "借方・貸方の合計が一致するように入力してください。金額は税込・税抜のどちらで入力するかを運用で統一してください。");

        var top = new WPanel().dock(Dock.TOP).height(108).back(Color.WHITE).padding(14, 10, 14, 8).border(Ui.Border);

        var y = 12;
        Win.add(top, Ui.caption("仕訳番号"), 14, y + 4);
        journalNo.setFont(Ui.FontBold);
        Win.add(top, journalNo, 90, y + 4);
        Win.add(top, Ui.caption("状態"), 260, y + 4);
        statusLabel.setFont(Ui.FontBold);
        Win.add(top, statusLabel, 310, y + 4);
        Win.add(top, Ui.caption("計上日"), 420, y + 4);
        Win.add(top, date, 480, y);
        Win.add(top, Ui.caption("種別"), 640, y + 4);
        Win.add(top, type, 690, y);
        y += 34;

        Win.add(top, periodInfo, 480, y + 4);
        y += 24;

        Win.add(top, Ui.caption("摘要"), 14, y + 4);
        Win.add(top, description, 90, y);

        /*--- 明細グリッド ---*/
        var card = Ui.card("仕訳明細");
        card.dock(Dock.FILL);

        buildGrid();
        card.add(grid);
        card.add(totals);

        /*--- ボタン ---*/
        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 12, 0, 0);

        var save = Ui.primaryButton("保存", 100);
        save.addActionListener(e -> save(false));

        var savePost = Ui.primaryButton("保存して転記", 120);
        savePost.addActionListener(e -> save(true));

        var deleteRow = Ui.normalButton("行削除", 90);
        deleteRow.addActionListener(e -> deleteRow());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        if (readOnly) flow.add(close);
        else flow.addAll(deleteRow, save, savePost, close);
        bottom.add(flow);

        add(card);
        add(bottom);
        add(top);
        add(header);

        date.onValueChanged(this::updatePeriodInfo);
    }

    private void buildGrid() {
        Win.dock(grid, Dock.FILL);
        grid.setFont(Ui.FontBase);
        grid.setBackgroundColor(Color.WHITE);
        grid.setCellBorderStyle(DataGridView.CellBorder.SINGLE_HORIZONTAL);
        grid.setGridColor(Ui.Border);
        grid.setAllowUserToAddRows(!readOnly);
        grid.setAllowUserToDeleteRows(!readOnly);
        grid.setReadOnly(readOnly);
        grid.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        grid.setColumnHeadersHeight(32);
        grid.columnHeadersDefaultCellStyle.backColor = Ui.PrimaryLight;
        grid.columnHeadersDefaultCellStyle.foreColor = Ui.PrimaryDark;
        grid.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        grid.alternatingRowsDefaultCellStyle.backColor = Ui.GridAlt;
        grid.setRowHeight(26);
        grid.setAutoSizeColumnsMode(DataGridView.AutoSizeColumns.NONE);

        var drcr = GridColumn.combo(ColDrCr, "貸借", 64).items("借方", "貸方");

        var account = GridColumn.combo(ColAccount, "勘定科目", 190)
                .items(accounts.stream().map(a -> a.accountCode + " " + a.accountName).toList());

        var dept = GridColumn.combo(ColDept, "部門", 120)
                .items(departments.stream().map(d -> d.deptCode + " " + d.deptName).toList());

        var partnerItems = new ArrayList<String>();
        partnerItems.add("");
        partnerItems.addAll(partners.stream().map(p -> p.partnerCode + " " + p.partnerName).toList());
        var partner = GridColumn.combo(ColPartner, "取引先", 150).items(partnerItems);

        var amount = Ui.moneyCol(ColAmount, "金額", 120);
        var taxAmount = Ui.moneyCol(ColTaxAmount, "うち消費税", 100);

        var taxItems = new ArrayList<String>();
        taxItems.add("");
        taxItems.addAll(taxes.stream().map(t -> t.taxCode + " " + t.taxName).toList());
        var tax = GridColumn.combo(ColTax, "税区分", 150).items(taxItems);

        var desc = Ui.col(ColDesc, "摘要", 240);

        grid.columns.addRange(drcr, account, dept, partner, amount, tax, taxAmount, desc);

        // プルダウンでもコードを直接入力できるようにし、候補を絞り込んで表示する
        installTypableCombo(account);
        installTypableCombo(dept);
        installTypableCombo(partner);
        installTypableCombo(tax);
        installTypableCombo(drcr);

        // EditMode = EditOnEnter : セルを選ぶとすぐ入力できる
        grid.onCellClick(e -> {
            if (!readOnly && e.rowIndex >= 0) SwingUtilities.invokeLater(grid::beginEdit);
        });

        grid.onDataError(() -> { });
        grid.onCellValueChanged(e -> {
            if (e.rowIndex >= 0) updateTotals();
        });
        grid.onUserDeletedRow(r -> updateTotals());
    }

    /**
     * C# の EditingControlShowing で DropDownStyle = DropDown + AutoCompleteMode.SuggestAppend にしていたもの。
     * コンボの列に、文字を打って候補を補完できる編集部品を付ける。
     */
    private void installTypableCombo(GridColumn col) {
        var cm = grid.table().getColumnModel();
        for (int i = 0; i < cm.getColumnCount(); i++) {
            var tc = cm.getColumn(i);
            if (tc.getModelIndex() != col.index()) continue;

            var combo = new JComboBox<Object>(col.items().toArray());
            combo.setEditable(true);
            combo.setFont(Ui.FontBase);
            combo.setMaximumRowCount(20);
            combo.setPrototypeDisplayValue("X".repeat(30));
            var editor = (JTextComponent) combo.getEditor().getEditorComponent();
            editor.addKeyListener(new KeyAdapter() {
                @Override
                public void keyReleased(KeyEvent e) {
                    char ch = e.getKeyChar();
                    if (ch == KeyEvent.CHAR_UNDEFINED || Character.isISOControl(ch)) return;
                    var typed = editor.getText().substring(0, Math.min(editor.getCaretPosition(), editor.getText().length()));
                    if (typed.isEmpty()) return;
                    for (var it : col.items()) {
                        var s = Objects.toString(it, "");
                        if (s.regionMatches(true, 0, typed, 0, typed.length())) {
                            if (combo.isShowing() && !combo.isPopupVisible()) combo.showPopup();
                            combo.setSelectedItem(it);
                            editor.setText(s);
                            editor.setCaretPosition(s.length());
                            editor.moveCaretPosition(typed.length());
                            break;
                        }
                    }
                }
            });
            var ed = new DefaultCellEditor(combo) {
                @Override
                public Component getTableCellEditorComponent(JTable t, Object value, boolean isSelected, int row, int column) {
                    combo.setSelectedItem(value == null ? "" : value);
                    return combo;
                }

                @Override
                public Object getCellEditorValue() {
                    var v = combo.getEditor().getItem();
                    var s = v == null ? "" : v.toString();
                    // 一覧にある項目なら一覧の文字そのもの (大文字小文字の違いを吸収)
                    for (var it : col.items()) {
                        if (Objects.toString(it, "").equalsIgnoreCase(s)) return it;
                    }
                    return s;
                }
            };
            ed.setClickCountToStart(1);
            tc.setCellEditor(ed);
        }
    }

    private void loadValues() {
        type.addItems("通常仕訳", "決算整理", "経費精算", "支払", "損益振替", "次期繰越");
        type.setSelectedIndex(switch (journal.journalType) {
            case Codes.JnlAdjust -> 1;
            case Codes.JnlExpense -> 2;
            case Codes.JnlPayment -> 3;
            case Codes.JnlTransfer -> 4;
            case Codes.JnlCarry -> 5;
            default -> 0;
        });

        // 自動起票された仕訳の種別は変更させない
        type.setEnabled(!readOnly && journal.sourceType == null);

        journalNo.setText(journal.journalNo == null || journal.journalNo.isEmpty() ? "(保存時に採番)" : journal.journalNo);
        statusLabel.setText(journal.statusName());
        statusLabel.setForeground(Codes.JnlPosted.equals(journal.status) ? Ui.Accent
                : Codes.JnlReversed.equals(journal.status) ? Ui.Danger : Ui.Warning);

        date.setValue(journal.journalDate == null ? LocalDate.now() : journal.journalDate);
        description.setText(journal.description);
        date.setEnabled(!readOnly);
        description.setReadOnly(readOnly);

        grid.rows.clear();
        for (var l : journal.lines) {
            var i = grid.rows.add();
            var row = grid.rows.get(i);
            row.cells(ColDrCr).setValue(l.isDebit() ? "借方" : "貸方");
            row.cells(ColAccount).setValue(findItem(accounts.stream().map(a -> a.accountCode + " " + a.accountName).toList(), l.accountCode));
            row.cells(ColDept).setValue(findItem(departments.stream().map(d -> d.deptCode + " " + d.deptName).toList(), l.deptCode));
            row.cells(ColPartner).setValue(l.partnerCode == null ? "" : findItem(partners.stream().map(p -> p.partnerCode + " " + p.partnerName).toList(), l.partnerCode));
            row.cells(ColAmount).setValue(l.amount);
            row.cells(ColTax).setValue(l.taxCode == null ? "" : findItem(taxes.stream().map(t -> t.taxCode + " " + t.taxName).toList(), l.taxCode));
            row.cells(ColTaxAmount).setValue(l.taxAmount);
            row.cells(ColDesc).setValue(l.description == null ? "" : l.description);
        }

        updateTotals();
        updatePeriodInfo();
    }

    private static String findItem(List<String> items, String code) {
        return items.stream().filter(x -> x.regionMatches(true, 0, code + " ", 0, code.length() + 1)).findFirst().orElse(null);
    }

    private void updatePeriodInfo() {
        var period = session.master.findPeriodByDate(date.getValue());
        if (period == null) {
            periodInfo.setText("この日付を含む会計期間が登録されていません。");
            periodInfo.setForeground(Ui.Danger);
        } else {
            periodInfo.setText(period.displayName() + " : " + (period.isClosed() ? "締め済み" : "オープン"));
            periodInfo.setForeground(period.isClosed() ? Ui.Danger : Ui.TextSub);
        }
    }

    private void updateTotals() {
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;

        for (var row : grid.rows) {
            if (row.isNewRow()) continue;
            var amount = parseDecimal(row.cells(ColAmount).getValue());
            if (Objects.equals(row.cells(ColDrCr).getValue(), "貸方")) cr = cr.add(amount);
            else dr = dr.add(amount);
        }

        var diff = dr.subtract(cr);
        totals.setText("借方合計 " + Fmt.n0(dr) + " 円      貸方合計 " + Fmt.n0(cr) + " 円      差額 " + Fmt.n0(diff) + " 円");
        totals.setForeground(diff.signum() == 0 ? Ui.PrimaryDark : Ui.Danger);
        totals.setBackground(diff.signum() == 0 ? Ui.PrimaryLight : new Color(253, 235, 235));
    }

    private static BigDecimal parseDecimal(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof BigDecimal d) return d;
        try {
            return new BigDecimal(v.toString().replace(",", "").trim());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    private static String codeOf(Object cellValue) {
        var s = cellValue == null ? null : cellValue.toString();
        if (s == null || s.isBlank()) return null;
        var idx = s.indexOf(' ');
        return idx > 0 ? s.substring(0, idx) : s;
    }

    private void deleteRow() {
        var cur = grid.getCurrentRow();
        if (cur == null || cur.isNewRow()) return;
        grid.rows.remove(cur);
        updateTotals();
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「保存」「保存して転記」の処理 (テストからも呼ぶ)。 */
    public void save(boolean post) {
        grid.endEdit();

        journal.journalDate = date.getValue();
        journal.description = description.getText().strip();
        journal.journalType = switch (type.getSelectedIndex()) {
            case 1 -> Codes.JnlAdjust;
            case 2 -> Codes.JnlExpense;
            case 3 -> Codes.JnlPayment;
            case 4 -> Codes.JnlTransfer;
            case 5 -> Codes.JnlCarry;
            default -> Codes.JnlNormal;
        };

        var lines = new ArrayList<JournalLine>();
        for (var row : grid.rows) {
            if (row.isNewRow()) continue;

            var accountCode = codeOf(row.cells(ColAccount).getValue());
            var amount = parseDecimal(row.cells(ColAmount).getValue());
            if (accountCode == null && amount.signum() == 0) continue;

            if (accountCode == null) {
                Ui.warn(this, (row.index() + 1) + " 行目 : 勘定科目を選択してください。");
                return;
            }

            var l = new JournalLine();
            l.drCr = Objects.equals(row.cells(ColDrCr).getValue(), "貸方") ? Codes.Credit : Codes.Debit;
            l.accountCode = accountCode;
            var dept = codeOf(row.cells(ColDept).getValue());
            l.deptCode = dept != null ? dept : Codes.DeptCommon;
            l.partnerCode = codeOf(row.cells(ColPartner).getValue());
            l.amount = amount;
            l.taxCode = codeOf(row.cells(ColTax).getValue());
            l.taxAmount = parseDecimal(row.cells(ColTaxAmount).getValue());
            var d = row.cells(ColDesc).getValue();
            l.description = d == null ? null : d.toString();
            lines.add(l);
        }

        journal.lines = lines;
        journal.recalculate();

        try {
            Ui.busy(this, () -> {
                if (journal.journalId == 0) {
                    var id = session.journal.create(session.currentUser(), journal);
                    journal.journalId = id;
                } else {
                    session.journal.update(session.currentUser(), journal);
                }

                if (post) session.journal.post(session.currentUser(), journal.journalId);
            });
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        Ui.info(this, post ? "仕訳を保存して転記しました。" : "仕訳を保存しました。(未転記)");
        setDialogResult(DialogResult.OK);
    }

    /** 明細の表 (テスト用)。 */
    public DataGridView grid() {
        return grid;
    }

    /** 摘要の欄 (テスト用)。 */
    public TextBox descriptionBox() {
        return description;
    }

    /** 合計の表示 (テスト用)。 */
    public String totalsText() {
        return totals.getText();
    }
}
