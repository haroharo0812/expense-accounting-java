package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Company;
import kikan.core.services.BusinessException;

import javax.swing.JButton;
import javax.swing.JLabel;
import java.util.ArrayList;
import java.util.List;

/*====================================================================
 * グループ会社
 *==================================================================*/

/**
 * グループ会社の一覧。会社ごとにデータベースが分かれているので、
 * どの会社がどのデータベースを使っていて、いま繋がるかどうかを出す。
 */
public final class GroupCompanyView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private List<Company> rows = new ArrayList<>();

    private WPanel bottomRow;
    private List<List<RowWrap.Item>> bottomGroups;

    /** 狭い画面では、会社数の説明をボタンの下の段へ回す (C# は固定位置で、狭いと右端が切れていた)。 */
    @Override
    public void doLayout() {
        var in = getInsets();
        var width = getWidth() - in.left - in.right;
        var lines = RowWrap.place(0, 6, width, 38, 0, bottomGroups);
        RowWrap.height(bottomRow, 10 + lines * 38);
        super.doLayout();
    }

    public GroupCompanyView(Session session) {
        super(session);
        var header = Ui.pageHeader("グループ会社",
                "業務データは会社ごとに別のデータベースに分かれています。ここではその対応と、接続できるかどうかを確認します。");

        var card = Ui.card("会社一覧");
        card.dock(Dock.FILL);

        grid.columns.addRange(
                Ui.col("Code", "会社コード", 90),
                Ui.col("Name", "会社名", 220),
                Ui.col("Parent", "親会社", 90),
                Ui.col("Ratio", "持株比率", 80, true),
                Ui.col("Scope", "連結", 70),
                Ui.col("Db", "データベース", 220),
                Ui.col("Fiscal", "決算月", 70, true),
                Ui.col("State", "接続", 260));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit();
        });
        card.add(grid);

        add(card);
        add(buildBottom());
        add(header);
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var add = Ui.primaryButton("会社を追加", 110);
        add.addActionListener(e -> edit(true));

        var edit = Ui.normalButton("編集", 90);
        edit.addActionListener(e -> edit());

        var test = Ui.normalButton("接続を確認", 110);
        test.addActionListener(e -> reloadData());

        var create = Ui.normalButton("データベースを作成", 150);
        create.addActionListener(e -> createDatabase());

        var x = 0;
        var groups = new ArrayList<List<RowWrap.Item>>();
        for (JButton b : new JButton[] {add, edit, test, create}) {
            Win.add(bottom, b, x, 6);
            x += Win.widthOf(b) + 8;
            groups.add(List.of(RowWrap.Item.of(b, Win.widthOf(b) + 8, 0)));
        }

        Win.add(bottom, summary, x + 12, 14);
        // 説明は最後のボタンの 12px 右 (C# と同じ)。狭いと次の段へ回す
        groups.add(List.of(RowWrap.Item.of(new JLabel(), 12, 0), RowWrap.Item.of(summary, 0, 8)));
        bottomGroups = groups;
        bottomRow = bottom;
        return bottom;
    }

    @Override
    public void reloadData() {
        rows = session.companies.listWithStatus();
        grid.rows.clear();

        for (var c : rows) {
            var i = Ui.addRow(grid,
                    c.companyCode, c.companyName,
                    c.isParent ? "親会社" : c.parentCompanyCode != null ? c.parentCompanyCode : "",
                    Fmt.n(c.ownershipRatio, "0.##") + "%", c.scopeName(), c.databaseName,
                    c.fiscalMonth + "月",
                    c.connectionError == null ? "接続できます" : c.connectionError);

            grid.rows.get(i).tag = c.companyCode;

            if (c.connectionError != null)
                grid.rows.get(i).cells("State").style().foreColor = Ui.Danger;
            else
                grid.rows.get(i).cells("State").style().foreColor = Ui.Accent;

            if (c.isParent) grid.rows.get(i).cells("Parent").style().font = Ui.FontBold;
            if (!c.isActive) grid.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }

        var ok = rows.stream().filter(c -> c.connectionError == null).count();
        summary.setText(session.companies.groupName() + " : " + rows.size() + " 社 / 接続できる会社 " + ok + " 社"
                + (session.currentCompany != null ? " ／ いま開いている会社 : " + session.currentCompany.companyName : ""));
        summary.revalidate();
    }

    private Company selected() {
        return grid.currentTag() instanceof String code
                ? rows.stream().filter(c -> c.companyCode.equals(code)).findFirst().orElse(null)
                : null;
    }

    /**
     * 選んでいる会社のデータベースを作る。
     *
     * 会社を足しただけでは中身が無い。ここで同じスキーマと初期マスタを入れて、
     * ログインできる状態にする。DbSetup (setup-database.cmd) と同じ手順を通る。
     */
    private void createDatabase() {
        var company = selected();
        if (company == null) {
            Ui.warn(this, "会社を選んでください。");
            return;
        }

        var provisioner = session.provisioner;

        var missing = provisioner.missingScripts();
        if (!missing.isEmpty()) {
            Ui.warn(this,
                    "データベースを作るスクリプトが見つかりません。\n\n"
                    + "探した場所 : " + provisioner.scriptsDirectory() + "\n"
                    + "足りないもの : " + String.join(" / ", missing));
            return;
        }

        var ready = provisioner.isReady(company);
        if (ready) {
            if (!Ui.confirm(this,
                    company.companyCode + " " + company.companyName + " のデータベース\n"
                    + "'" + company.databaseName + "' には、もうテーブルがあります。\n\n"
                    + "作り直すと、この会社の業務データはすべて消えます。\n"
                    + "続けますか。")) {
                return;
            }
        } else {
            if (!Ui.confirm(this,
                    company.companyCode + " " + company.companyName + " のデータベースを作ります。\n\n"
                    + "サーバー     : " + (company.serverName != null ? company.serverName : "(いまの接続と同じ)") + "\n"
                    + "データベース : " + company.databaseName + "\n\n"
                    + "初期マスタ (勘定科目・部門・利用者など) まで入ります。\n"
                    + "デモデータは入りません。")) {
                return;
            }
        }

        try {
            Ui.busy(this, () -> provisioner.provision(company, ready));
            Ui.info(this,
                    company.companyCode + " " + company.companyName + " のデータベースを作りました。\n"
                    + "ログイン画面で会社を選べるようになります。");
        } catch (BusinessException ex) {
            Ui.warn(this, ex.getMessage());
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }

        reloadData();
    }

    private void edit() {
        edit(false);
    }

    private void edit(boolean isNew) {
        Company company;
        if (isNew) {
            company = new Company();
            company.displayOrder = (rows.size() + 1) * 10;
        } else {
            company = selected();
        }
        if (company == null) {
            Ui.warn(this, "会社を選んでください。");
            return;
        }

        var f = new CompanyEditForm(session, company, isNew);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    /*--- テスト用 ---*/

    public DataGridView companiesGrid() {
        return grid;
    }
}
