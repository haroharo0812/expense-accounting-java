package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.models.Codes;
import kikan.core.models.Company;
import kikan.core.services.BusinessException;
import kikan.core.services.CompanyProvisioner;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** グループ会社の登録・編集。 */
public final class CompanyEditForm extends FormBase {
    private final Session session;
    private final Company company;
    private final boolean isNew;

    private final TextBox code = Ui.text(120);
    private final TextBox name = Ui.text(320);
    private final TextBox shortName = Ui.text(160);
    private final TextBox db = Ui.text(320);
    private final TextBox server = Ui.text(220);
    private final ComboBox parent = Ui.combo(220);
    private final JCheckBox isParent = check("この会社を連結の頂点 (親会社) にする", false);
    private final NumericUpDown ratio = new NumericUpDown();
    private final ComboBox scope = Ui.combo(140);
    private final NumericUpDown fiscal = new NumericUpDown();
    private final TextBox corp = Ui.text(180);
    private final TextBox invoice = Ui.text(180);
    private final NumericUpDown order = new NumericUpDown();
    private final JCheckBox active = check("使用する", true);
    private final JLabel state = Ui.label("", Ui.FontSub, Ui.TextMain);

    private List<Company> all = new ArrayList<>();

    /** データベース名を利用者が自分で直したか。直したら自動生成しない。 */
    private boolean dbEdited;

    private int y = 20;

    public CompanyEditForm(Session session, Company company, boolean isNew) {
        this.session = session;
        this.company = company;
        this.isNew = isNew;

        Win.width(ratio, 100);
        ratio.setDecimalPlaces(2);
        ratio.setMaximum(100);
        ratio.setMinimum(new BigDecimal("0.01"));
        ratio.setValue(100);
        ratio.setFont(Ui.FontBase);

        Win.width(fiscal, 70);
        fiscal.setMaximum(12);
        fiscal.setMinimum(1);
        fiscal.setValue(3);
        fiscal.setFont(Ui.FontBase);

        Win.width(order, 80);
        order.setMaximum(9999);
        order.setFont(Ui.FontBase);

        Win.size(state, 420, 34);
        state.setVerticalAlignment(JLabel.TOP);

        setText(isNew ? "グループ会社の追加" : "グループ会社の編集 - " + company.companyName);
        font(Ui.FontBase);
        sizable(false);
        clientSize(700, 560);
        backColor(Color.WHITE);

        row("会社コード", code, "登録後は変えないでください。連結や分散処理がこのコードで会社を指します。");

        // 新規のときは、会社コードからデータベース名を組み立てて入れておく。
        // 空のままだと命名がばらけ、規則から外れた名前になりやすい。
        if (isNew) {
            code.onTextChanged(() -> {
                if (dbEdited) return;
                var c = code.getText().strip();
                db.setText(c.isEmpty() ? "" : CompanyProvisioner.DefaultDatabaseName + "_" + c);
            });
            db.onTextChanged(() -> {
                // 利用者が自分で直したら、以降は上書きしない
                var expected = CompanyProvisioner.DefaultDatabaseName + "_" + code.getText().strip();
                if (!db.getText().strip().equals(expected) && !db.getText().strip().isEmpty()) dbEdited = true;
            });
        }
        row("会社名", name, null);
        row("略称", shortName, null);
        row("データベース", db,
                "この会社の業務データが入るデータベース。会社ごとに別の名前にします。"
                + " 保存したあと、一覧の [データベースを作成] で中身を作ります。");
        row("サーバー", server, "空欄なら、いまの接続と同じインスタンスを使います。");
        row("親会社", parent, null);
        row("", isParent, null);
        row("持株比率 (%)", ratio, "親会社から見た議決権の比率。100 未満だと非支配株主持分が計上されます。");
        row("連結の範囲", scope, null);
        row("決算月", fiscal, null);
        row("法人番号", corp, null);
        row("登録番号", invoice, null);
        row("表示順", order, null);
        row("", active, null);

        Win.add(content(), state, 160, y);

        var test = Ui.normalButton("接続を確認", 110);
        Win.add(content(), test, 24, y);
        test.addActionListener(e -> testConnection());

        // C# は ClientSize 700×560 固定だが、行を積むと [接続を確認] が下端からはみ出す。
        // はみ出す分だけ高さを足す (幅と並びは C# のまま)
        var height = Math.max(560, y + 40 + 56);
        clientSize(700, height);

        var ok = Ui.primaryButton("保存", 110);
        Win.add(content(), ok, 700 - 240, height - 48);
        ok.addActionListener(e -> save());

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 700 - 124, height - 48);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);

        // C# の Load (表示の直前) で読み込む
        fill();
    }

    private static JCheckBox check(String text, boolean checked) {
        var c = new JCheckBox(text, checked);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    private void row(String caption, JComponent c, String hint) {
        var l = Ui.caption(caption);
        Win.add(content(), l, 24, y + 4);
        Win.add(content(), c, 160, y);

        var h = Win.heightOf(c);
        if (hint != null) {
            var hl = Ui.label(hint, Ui.FontSub, Ui.TextSub);
            Win.add(content(), hl, 160, y + h + 2, 500, 16);
            y += h + 22;
        } else {
            y += h + 12;
        }
    }

    private void fill() {
        all = session.companies.listCompanies(false);

        scope.addItems("連結 (全部連結)", "持分法", "連結対象外");
        parent.addItems("(なし)");
        for (var c : all.stream().filter(c -> !c.companyCode.equals(company.companyCode)).toList())
            parent.addItems(c.companyCode + " " + c.companyName);

        code.setText(company.companyCode);
        code.setEnabled(isNew);
        name.setText(company.companyName);
        shortName.setText(company.shortName);
        db.setText(company.databaseName);
        server.setText(company.serverName != null ? company.serverName : "");
        isParent.setSelected(company.isParent);
        ratio.setValue(Dec.min(Dec.max(company.ownershipRatio, new BigDecimal("0.01")), BigDecimal.valueOf(100)));
        fiscal.setValue(company.fiscalMonth);
        corp.setText(company.corporateNumber != null ? company.corporateNumber : "");
        invoice.setText(company.invoiceRegNo != null ? company.invoiceRegNo : "");
        order.setValue(Math.clamp(company.displayOrder, 0, 9999));
        active.setSelected(company.isActive);

        scope.setSelectedIndex(switch (company.consolidationScope) {
            case Codes.ConsolEquity -> 1;
            case Codes.ConsolNone -> 2;
            case null, default -> 0;
        });

        var pi = -1;
        for (int i = 0; i < all.size(); i++) if (all.get(i).companyCode.equals(company.parentCompanyCode)) pi = i;
        if (pi >= 0 && company.parentCompanyCode != null) {
            var others = all.stream().filter(c -> !c.companyCode.equals(company.companyCode)).toList();
            var idx = -1;
            for (int i = 0; i < others.size(); i++) if (others.get(i).companyCode.equals(company.parentCompanyCode)) idx = i;
            parent.setSelectedIndex(idx + 1);
        } else {
            parent.setSelectedIndex(0);
        }
        if (parent.getSelectedIndex() < 0) parent.setSelectedIndex(0);
    }

    private Company collect() {
        var others = all.stream().filter(c -> !c.companyCode.equals(company.companyCode)).toList();

        var c = new Company();
        c.companyCode = code.getText().strip();
        c.companyName = name.getText().strip();
        c.shortName = shortName.getText().isBlank() ? name.getText().strip() : shortName.getText().strip();
        c.databaseName = db.getText().strip();
        c.serverName = server.getText().isBlank() ? null : server.getText().strip();
        c.parentCompanyCode = parent.getSelectedIndex() > 0 && parent.getSelectedIndex() - 1 < others.size()
                ? others.get(parent.getSelectedIndex() - 1).companyCode : null;
        c.isParent = isParent.isSelected();
        c.ownershipRatio = ratio.getValue();
        c.consolidationScope = switch (scope.getSelectedIndex()) {
            case 1 -> Codes.ConsolEquity;
            case 2 -> Codes.ConsolNone;
            default -> Codes.ConsolFull;
        };
        c.corporateNumber = corp.getText().isBlank() ? null : corp.getText().strip();
        c.invoiceRegNo = invoice.getText().isBlank() ? null : invoice.getText().strip();
        c.fiscalMonth = fiscal.getValue().intValue();
        c.displayOrder = order.getValue().intValue();
        c.isActive = active.isSelected();
        return c;
    }

    private void testConnection() {
        try {
            var error = session.companies.testCompany(collect());
            state.setText(Ui.toHtml(error != null ? error : "接続できます。", 420));
            state.setForeground(error == null ? Ui.Accent : Ui.Danger);
        } catch (Exception ex) {
            state.setText(Ui.toHtml(ex.getMessage(), 420));
            state.setForeground(Ui.Danger);
        }
    }

    private void save() {
        try {
            session.companies.save(collect());
            setDialogResult(DialogResult.OK);
        } catch (BusinessException ex) {
            Ui.warn(this, ex.getMessage());
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    /** 接続を確認 (テストから呼ぶ。統制 DB には書き込まない)。 */
    public void doTestConnection() {
        testConnection();
    }

    public String stateText() {
        return state.getText();
    }

    public TextBox codeBox() {
        return code;
    }

    public TextBox dbBox() {
        return db;
    }
}
