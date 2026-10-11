package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.ConsolAccount;
import kikan.core.models.ConsolElimLine;
import kikan.core.models.ConsolElimination;
import kikan.core.services.BusinessException;

import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 消去仕訳の入力。 */
public final class ConsolEliminationForm extends FormBase {
    private final Session session;
    private final ConsolElimination elim;
    private final ComboBox type = Ui.combo(200);
    private final TextBox desc = Ui.text(420);
    private final DataGridView grid = Ui.grid();
    private final JLabel balance = Ui.label("", Ui.FontBold, Ui.TextMain);
    private List<ConsolAccount> accounts = new ArrayList<>();

    /** 種類の一覧 (C# のタプル (string Code, string Name)[])。 */
    private record TypeItem(String code, String name) { }

    private static final TypeItem[] Types = {
        new TypeItem(Codes.ElimInterco, "内部取引高の消去"),
        new TypeItem(Codes.ElimReceivable, "内部債権債務の消去"),
        new TypeItem(Codes.ElimCapital, "投資と資本の消去"),
        new TypeItem(Codes.ElimUnrealized, "未実現利益の消去"),
        new TypeItem(Codes.ElimDividend, "受取配当金の消去"),
        new TypeItem(Codes.ElimOther, "その他"),
    };

    public ConsolEliminationForm(Session session, ConsolElimination elim) {
        this.session = session;
        this.elim = elim;

        setText(elim.elimId > 0 ? "消去仕訳の編集 - No." + elim.elimNo : "消去仕訳の追加");
        font(Ui.FontBase);
        clientSize(900, 520);
        backColor(Color.WHITE);

        var y = 20;
        Win.add(content(), Ui.caption("種類"), 20, y + 4);
        Win.add(content(), type, 110, y);
        y += 38;

        Win.add(content(), Ui.caption("内容"), 20, y + 4);
        Win.add(content(), desc, 110, y);
        y += 40;

        grid.setAllowUserToAddRows(true);
        grid.setReadOnly(false);

        var drcr = GridColumn.combo("DrCr", "貸借", 70).items("借方", "貸方");
        var account = GridColumn.combo("Account", "連結科目", 260);
        grid.columns.add(drcr);
        grid.columns.add(account);
        grid.columns.add(Ui.moneyCol("Amount", "金額", 150));
        grid.columns.add(Ui.col("Desc", "摘要", 300));
        grid.columns.get("Amount").readOnly = false;
        grid.onCellValueChanged(e -> updateBalance());
        grid.onCurrentCellDirtyStateChanged(grid::commitEdit);
        kikan.app.win.Win.dock(grid, kikan.app.win.Dock.NONE);
        Win.add(content(), grid, 20, y, 860, 340);

        Win.add(content(), balance, 20, 520 - 42);

        var ok = Ui.primaryButton("保存", 110);
        Win.add(content(), ok, 900 - 240, 520 - 48);
        ok.addActionListener(e -> save());

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 900 - 124, 520 - 48);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        cancelButton(cancel);

        // C# の Load (表示の直前) で読み込む
        fill();
    }

    private void fill() {
        accounts = session.consolidation.listAccounts();
        var items = accounts.stream().map(a -> (Object) (a.consolAccountCode + " " + a.consolAccountName)).toList();
        grid.columns.get("Account").items(items);

        for (var t : Types) type.addItems(t.name());
        var ti = -1;
        for (int i = 0; i < Types.length; i++) if (Types[i].code().equals(elim.elimType)) ti = i;
        type.setSelectedIndex(ti >= 0 ? ti : Types.length - 1);

        desc.setText(elim.description);

        for (var l : elim.lines) {
            var acc = accounts.stream().filter(a -> a.consolAccountCode.equals(l.consolAccountCode)).findFirst().orElse(null);
            Ui.addRow(grid, l.isDebit() ? "借方" : "貸方",
                    acc == null ? null : acc.consolAccountCode + " " + acc.consolAccountName,
                    l.amount, l.description);
        }

        updateBalance();
    }

    /** C# の decimal.TryParse (桁区切りも読める)。読めなければ null。 */
    private static BigDecimal tryParse(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal d) return d;
        try {
            return new BigDecimal(value.toString().replace(",", "").strip());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private void updateBalance() {
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
        for (var row : grid.rows) {
            if (row.isNewRow()) continue;
            var amount = tryParse(row.cells("Amount").getValue());
            if (amount == null) continue;
            if ("貸方".equals(row.cells("DrCr").getValue())) cr = cr.add(amount);
            else dr = dr.add(amount);
        }

        balance.setText("借方 " + Fmt.n0(dr) + " / 貸方 " + Fmt.n0(cr) + (dr.compareTo(cr) == 0 ? "  (一致)" : "  ★不一致"));
        balance.setForeground(dr.compareTo(cr) == 0 && dr.signum() > 0 ? Ui.Accent : Ui.Danger);
        balance.revalidate();
    }

    /** 保存して閉じる (テストから呼べるように公開する)。 */
    public void save() {
        try {
            grid.commitEdit();
            elim.elimType = Types[Math.max(0, type.getSelectedIndex())].code();
            elim.description = desc.getText().strip();
            elim.lines.clear();

            for (var row : grid.rows) {
                if (row.isNewRow()) continue;
                var accText = row.cells("Account").getValue() instanceof String s ? s : null;
                if (accText == null || accText.isBlank()) continue;
                var amount = tryParse(row.cells("Amount").getValue());
                if (amount == null || amount.signum() <= 0) continue;

                var line = new ConsolElimLine();
                line.drCr = "貸方".equals(row.cells("DrCr").getValue()) ? 'C' : 'D';
                line.consolAccountCode = accText.split(" ")[0];
                line.amount = amount;
                line.description = row.cells("Desc").getValue() == null ? null : row.cells("Desc").getValue().toString();
                elim.lines.add(line);
            }

            session.consolidation.saveElimination(session.currentUser(), elim);
            setDialogResult(DialogResult.OK);
        } catch (BusinessException ex) {
            Ui.warn(this, ex.getMessage());
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    public DataGridView linesGrid() {
        return grid;
    }

    public TextBox descBox() {
        return desc;
    }

    public String balanceText() {
        return balance.getText();
    }
}
