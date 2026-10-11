package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.ConsolElimination;
import kikan.core.models.Consolidation;
import kikan.core.services.BusinessException;
import kikan.core.services.ClusterService;
import kikan.core.services.DistributedJobRunner;
import kikan.core.services.ShardOutcome;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/*====================================================================
 * 連結パッケージ
 *==================================================================*/

/**
 * 連結決算の本体。各社の残高を取り込み、内部取引を照合し、
 * 消去仕訳を作るところまでを 1 つの画面で行う。
 *
 * 各社の取込は分散処理のジョブとして流すので、会社が増えても
 * 同じ手順のまま速さを保てる。
 */
public final class ConsolidationView extends ViewBase {
    private final DataGridView list = Ui.grid();
    private final DataGridView companies = Ui.grid();
    private final DataGridView interco = Ui.grid();
    private final DataGridView elims = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel progress = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<Consolidation> rows = new ArrayList<>();
    private Consolidation current;

    private WPanel left;
    private WPanel bottomRow;
    private List<List<RowWrap.Item>> buttonGroups;

    /**
     * 狭い画面への対応 (C# は左の一覧を 820px に固定していて、狭いと右の内訳が潰れ、
     * ボタンも右端で切れていた)。一覧は幅の 55% までにし、ボタンは折り返す。
     */
    @Override
    public void doLayout() {
        var in = getInsets();
        var width = getWidth() - in.left - in.right;
        RowWrap.width(left, Math.max(360, Math.min(820, width * 55 / 100)));
        var lines = RowWrap.place(0, 4, width, 34, 0, buttonGroups);
        var top = 4 + lines * 34;
        RowWrap.move(progress, 0, top);
        RowWrap.move(summary, 0, top + 20);
        RowWrap.height(bottomRow, top + 40);
        super.doLayout();
    }

    public ConsolidationView(Session session) {
        super(session);
        Win.size(progress, 420, 18);

        var header = Ui.pageHeader("連結パッケージ",
                "各社の残高を取り込み、内部取引を消去して連結を組みます。取込は会社ごとに分けて並行で流します。");

        list.columns.addRange(
                Ui.col("No", "連結番号", 130),
                Ui.col("Period", "対象", 140),
                Ui.col("Title", "件名", 220),
                Ui.col("Base", "決算日", 100),
                Ui.col("Status", "状態", 100),
                Ui.col("Companies", "対象会社", 80, true));
        list.onSelectionChanged(this::showDetail);

        left = Ui.card("連結パッケージ");
        left.dock(Dock.LEFT);
        left.width(820);
        left.add(list);

        companies.columns.addRange(
                Ui.col("Code", "会社", 80),
                Ui.col("Name", "会社名", 190),
                Ui.col("Ratio", "持株", 60, true),
                Ui.col("Status", "取込", 80),
                Ui.col("Count", "科目数", 70, true),
                Ui.moneyCol("Debit", "借方", 120),
                Ui.moneyCol("Credit", "貸方", 120),
                Ui.col("Error", "メモ", 200));

        interco.columns.addRange(
                Ui.col("Type", "種類", 90),
                Ui.col("From", "計上", 70),
                Ui.col("To", "相手", 70),
                Ui.col("Account", "科目", 160),
                Ui.moneyCol("Amount", "自社計上", 120),
                Ui.moneyCol("Counter", "相手計上", 120),
                Ui.moneyCol("Diff", "差額", 110));

        elims.columns.addRange(
                Ui.col("No", "No", 50, true),
                Ui.col("Type", "種類", 150),
                Ui.col("Desc", "内容", 300),
                Ui.moneyCol("Debit", "借方計", 120),
                Ui.moneyCol("Credit", "貸方計", 120),
                Ui.col("Auto", "作成", 70));
        elims.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) editElimination(false);
        });

        var tabs = new JTabbedPane();
        tabs.setFont(Ui.FontBase);
        Win.dock(tabs, Dock.FILL);
        tabs.addTab("対象会社と取込", tab(companies));
        tabs.addTab("内部取引の照合", tab(interco));
        tabs.addTab("消去仕訳", tab(elims));

        var right = Ui.card("内訳");
        right.dock(Dock.FILL);
        right.add(tabs);

        add(right);
        add(left);
        add(buildBottom());
        add(header);
    }

    private static WPanel tab(JComponent content) {
        var page = new WPanel().back(Color.WHITE).padding(6);
        Win.dock(content, Dock.FILL);
        page.add(content);
        return page;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(78).back(Ui.Surface).padding(0, 8, 0, 0);

        var create = Ui.primaryButton("新規作成", 100);
        create.addActionListener(e -> createPackage());

        var importBtn = Ui.primaryButton("各社の残高を取込", 150);
        importBtn.addActionListener(e -> importBalances());

        var intercoBtn = Ui.normalButton("内部取引を抽出", 130);
        intercoBtn.addActionListener(e -> extractInterco());

        var auto = Ui.normalButton("消去仕訳を自動作成", 150);
        auto.addActionListener(e -> generateAuto());

        var add = Ui.normalButton("消去仕訳を追加", 130);
        add.addActionListener(e -> editElimination(true));

        var fix = Ui.normalButton("確定", 90);
        fix.addActionListener(e -> fix());

        var del = Ui.dangerButton("削除", 90);
        del.addActionListener(e -> deletePackage());

        var x = 0;
        var groups = new ArrayList<List<kikan.app.forms.RowWrap.Item>>();
        for (JButton b : new JButton[] {create, importBtn, intercoBtn, auto, add, fix, del}) {
            Win.add(bottom, b, x, 4);
            x += Win.widthOf(b) + 8;
            groups.add(List.of(RowWrap.Item.of(b, Win.widthOf(b) + 8, 0)));
        }

        Win.add(bottom, progress, 0, 38);
        Win.add(bottom, summary, 0, 58);
        buttonGroups = groups;
        bottomRow = bottom;
        return bottom;
    }

    @Override
    public void reloadData() {
        var keep = current != null ? current.consolidationId : null;
        rows = session.consolidation.listConsolidations();
        list.rows.clear();

        for (var c : rows) {
            var i = Ui.addRow(list, c.consolNo, c.periodText(), c.title,
                    Fmt.d(c.baseDate, "yyyy/MM/dd"), c.statusName(), "");
            list.rows.get(i).tag = c.consolidationId;

            list.rows.get(i).cells("Status").style().foreColor = switch (c.status) {
                case Codes.CnsFixed -> Ui.Accent;
                case Codes.CnsDraft -> Ui.TextSub;
                case null, default -> Ui.Primary;
            };
        }

        if (keep != null) {
            for (var row : list.rows) {
                if (row.tag instanceof Integer t && t.equals(keep)) {
                    list.selectRow(row.index());
                    break;
                }
            }
        } else if (list.rows.count() > 0) {
            list.selectRow(0);
        }

        showDetail();
        summary.setText("連結パッケージ " + rows.size() + " 件");
        summary.revalidate();
    }

    private void showDetail() {
        current = list.currentTag() instanceof Integer id ? session.consolidation.get(id) : null;

        companies.rows.clear();
        interco.rows.clear();
        elims.rows.clear();

        if (current == null) return;

        for (var c : current.companies) {
            var i = Ui.addRow(companies, c.companyCode, c.companyName, Fmt.n(c.ownershipRatio, "0.##") + "%",
                    c.importStatusName(), c.accountCount, c.totalDebit, c.totalCredit,
                    c.errorMessage != null ? c.errorMessage : (c.accountCount > 0 && !c.isBalanced() ? "借方と貸方が一致していません" : ""));

            companies.rows.get(i).cells("Status").style().foreColor = switch (c.importStatus) {
                case Codes.ImpDone -> Ui.Accent;
                case Codes.ImpFailed -> Ui.Danger;
                case null, default -> Ui.TextSub;
            };
            if (c.isParent) companies.rows.get(i).cells("Name").style().font = Ui.FontBold;
        }

        for (var x : session.consolidation.listInterco(current.consolidationId)) {
            var i = Ui.addRow(interco, x.typeName(), x.companyCode, x.counterCompanyCode,
                    x.consolAccountName != null ? x.consolAccountName : x.consolAccountCode, x.amount, x.counterAmount, x.difference);
            if (x.needsCheck()) interco.rows.get(i).cells("Diff").style().foreColor = Ui.Danger;
        }

        for (var e : session.consolidation.listEliminations(current.consolidationId)) {
            var i = Ui.addRow(elims, e.elimNo, e.typeName(), e.description,
                    e.totalDebit, e.totalCredit, e.isAuto ? "自動" : "手入力");
            elims.rows.get(i).tag = e.elimId;
            if (!e.isBalanced()) elims.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }

        for (var row : list.rows)
            if (row.tag instanceof Integer t && t == current.consolidationId)
                row.cells("Companies").setValue(current.companies.size());
    }

    private void createPackage() {
        var f = new ConsolidationCreateForm(session);
        if (f.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.consolidation.create(
                session.currentUser(), f.fiscalYear(), f.periodNo(), f.entryTitle(), f.baseDate()))) {
            reloadData();
        }
    }

    private List<ClusterService.KeyLabel> targetsOf(Consolidation c) {
        return c.companies.stream()
                .filter(x -> !Codes.ConsolNone.equals(x.consolidationScope))
                .map(x -> new ClusterService.KeyLabel(x.companyCode, x.companyName))
                .toList();
    }

    /**
     * 各社の残高を取り込む。会社ごとに 1 シャードのジョブにして、
     * この PC の空いている分だけ並行して処理する。
     * 他の PC で同じジョブを開いていれば、そちらも一緒に処理する。
     */
    private void importBalances() {
        var c = current;
        if (c == null) {
            Ui.warn(this, "連結パッケージを選んでください。");
            return;
        }
        if (!c.isEditable()) {
            Ui.warn(this, "確定済みの連結は取り込み直せません。");
            return;
        }

        var targets = targetsOf(c);

        if (targets.isEmpty()) {
            Ui.warn(this, "取り込む会社がありません。");
            return;
        }

        run(() -> {
            var runner = new DistributedJobRunner(session.cluster);
            runner.progress = (done, total, label) -> updateProgress("取込 " + done + "/" + total + " : " + label);

            var result = runner.createAndRun(
                    Codes.JobConsolImport,
                    c.consolNo + " 各社残高の取込",
                    null, targets,
                    shard -> ShardOutcome.rows(
                            session.consolidation.importOneCompany(c.consolidationId, shard.shardKey)),
                    session.currentUser().loginId, null);

            session.consolidation.finishImport(session.currentUser(), c.consolidationId);
            updateProgress(result.summary());

            if (!result.success())
                throw new BusinessException("取り込めなかった会社があります。"
                        + "\r\n" + String.join("\r\n", result.errors));
        });

        reloadData();
    }

    private void extractInterco() {
        var c = current;
        if (c == null) {
            Ui.warn(this, "連結パッケージを選んでください。");
            return;
        }

        var targets = targetsOf(c);

        run(() -> {
            var runner = new DistributedJobRunner(session.cluster);
            runner.progress = (done, total, label) -> updateProgress("内部取引 " + done + "/" + total + " : " + label);

            var result = runner.createAndRun(
                    Codes.JobConsolInterco,
                    c.consolNo + " 内部取引の抽出",
                    null, targets,
                    shard -> ShardOutcome.rows(
                            session.consolidation.extractIntercoFor(c.consolidationId, shard.shardKey)),
                    session.currentUser().loginId, null);

            session.consolidation.matchInterco(c.consolidationId);
            updateProgress(result.summary());
        });

        showDetail();
    }

    private void generateAuto() {
        var c = current;
        if (c == null) {
            Ui.warn(this, "連結パッケージを選んでください。");
            return;
        }

        if (!Ui.confirm(this, "自動で作った消去仕訳を作り直します。\n手で入力した消去仕訳はそのまま残ります。"))
            return;

        var made = new int[] {0};
        if (tryRun(() -> made[0] = session.consolidation.generateAutoEliminations(session.currentUser(), c.consolidationId))) {
            // 作れなかったものは黙って飲み込まない。数だけ出すと、
            // 足りていないことに気づかないまま連結を締めてしまう。
            var warnings = session.consolidation.lastWarnings();
            var note = warnings.isEmpty()
                    ? ""
                    : "\r\n" + "\r\n" + "作れなかったもの"
                      + "\r\n" + "  ・"
                      + String.join("\r\n" + "  ・", warnings);

            Ui.info(this, "消去仕訳を " + made[0] + " 件作成しました。" + note);
            reloadData();
        }
    }

    private void editElimination(boolean isNew) {
        var c = current;
        if (c == null) {
            Ui.warn(this, "連結パッケージを選んでください。");
            return;
        }
        if (!c.isEditable()) {
            Ui.warn(this, "確定済みの連結は変更できません。");
            return;
        }

        ConsolElimination target;
        if (isNew) {
            target = new ConsolElimination();
            target.consolidationId = c.consolidationId;
        } else {
            if (!(elims.currentTag() instanceof Integer elimId)) {
                Ui.warn(this, "消去仕訳を選んでください。");
                return;
            }
            target = session.consolidation.listEliminations(c.consolidationId).stream()
                    .filter(e -> e.elimId == elimId).findFirst().orElseThrow();
        }

        var f = new ConsolEliminationForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void fix() {
        var c = current;
        if (c == null) return;
        if (!Ui.confirm(this, c.consolNo + " を確定します。確定後は変更できません。")) return;

        if (tryRun(() -> session.consolidation.fix(session.currentUser(), c.consolidationId)))
            reloadData();
    }

    private void deletePackage() {
        var c = current;
        if (c == null) return;
        if (!Ui.confirm(this, c.consolNo + " を削除します。取り込んだ残高と消去仕訳もすべて消えます。")) return;

        if (tryRun(() -> session.consolidation.delete(session.currentUser(), c.consolidationId))) {
            current = null;
            reloadData();
        }
    }

    private void updateProgress(String text) {
        if (SwingUtilities.isEventDispatchThread()) {
            progress.setText(text);
            progress.paintImmediately(0, 0, progress.getWidth(), progress.getHeight());
        } else {
            SwingUtilities.invokeLater(() -> progress.setText(text));
        }
    }

    /*--- テスト用 ---*/

    public DataGridView packagesGrid() {
        return list;
    }

    public DataGridView companiesGrid() {
        return companies;
    }

    public DataGridView intercoGrid() {
        return interco;
    }

    public DataGridView eliminationsGrid() {
        return elims;
    }

    public Consolidation current() {
        return current;
    }

    /** 消去仕訳の自動作成 (テストから呼ぶ。確認の答えは Ui.testConfirmAnswer)。 */
    public void doGenerateAuto() {
        generateAuto();
    }

    /** 確定 (テストから呼ぶ)。 */
    public void doFix() {
        fix();
    }

    /** 指定の連結パッケージを選ぶ。 */
    public void select(int consolidationId) {
        for (var row : list.rows) {
            if (Objects.equals(row.tag, consolidationId)) {
                list.selectRow(row.index());
                break;
            }
        }
        showDetail();
    }
}
