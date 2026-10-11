package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.ConstructionDemoPreset;
import kikan.core.models.ConstructionDemoProject;
import kikan.core.models.DemoHistory;
import kikan.core.models.DemoState;
import kikan.core.models.DemoSwitchResult;
import kikan.core.services.DemoDataService;

import javax.swing.JLabel;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * デモデータ切替。
 *
 * できることは 2 つ。
 *   ・建設業 29 業種から選んで、その業種のデモに入れ替える
 *   ・伝票データを全部消して、本番として使い始める状態にする
 *
 * 消す操作は取り返しがつかないので、
 *   1. 何がどれだけ消えるかを先に一覧で見せる
 *   2. 決められた語を入力させる
 * の 2 段にしてある。確認のダイアログだけでは、押し慣れた人ほど素通りする。
 *
 * マスタ (科目・部門・取引先・商品・利用者) は消さない。
 * 消してしまうと、次にデモを入れることも本番を始めることもできなくなる。
 */
public final class DemoDataView extends ViewBase {
    private final DataGridView counts = Ui.grid();
    private final DataGridView types = Ui.grid();
    private final DataGridView history = Ui.grid();

    private final JLabel state = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel rows = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel warning = Ui.label("", Ui.FontSub, Ui.Warning);

    private final TextBox note = Ui.text(320);

    private WPanel historyCard;

    private DemoState current = new DemoState();
    private List<DemoDataService.PresetEntry> presets = new ArrayList<>();

    /** テストのとき、デモデータを消す前の確認画面で何を入れるか (null なら画面を出す)。 */
    public java.util.function.Function<DemoClearForm, DialogResult> clearFormHandler;

    public DemoDataView(Session session) {
        super(session);
        var header = Ui.pageHeader("デモデータ切替",
                "建設業 29 業種から選んでデモを入れ替えます。"
                        + "データ無し (本番開始) への切替もここで行います。マスタは消しません。");

        Win.dock(warning, Dock.TOP);
        Win.height(warning, 34);
        Win.padding(warning, 2, 6, 2, 0);
        warning.setVerticalAlignment(JLabel.TOP);

        /*--- 操作 ---*/
        var apply = Ui.primaryButton("この業種のデモにする", 190);
        apply.addActionListener(e -> applyConstruction());

        var clear = Ui.dangerButton("データ無しにする", 160);
        clear.addActionListener(e -> clear());

        var reload = Ui.normalButton("最新にする", 110);
        reload.addActionListener(e -> reloadData());

        var bar = new WPanel().dock(Dock.TOP).height(48).back(Color.WHITE).padding(0, 8, 0, 0);
        var flow = new FlowPanel().back(Color.WHITE);
        flow.addAll(apply, clear, cap("メモ"), note, reload);
        bar.add(flow);

        var right = new WPanel().dock(Dock.RIGHT).width(400).back(Color.WHITE);
        Win.add(right, state, 0, 4);
        Win.add(right, rows, 0, 24);
        bar.add(right);
        /* C# 版の不具合を修正: 幅が足りないと右の集計が最後のボタンに重なっていた。狭いときは下の段へ移す */
        relayouts.add(G9bLayout.responsiveBar(bar, flow, right, 48, 400, 46, 8));

        /*--- 業種 ---*/
        types.columns.addRange(
                Ui.col("Code", "業種", 60),
                Ui.col("Name", "業種名", 220),
                Ui.col("Projects", "工事", 60, true, "#,##0"),
                Ui.moneyCol("Contract", "受注金額の合計", 150),
                Ui.col("Sample", "作る工事の例", 320),
                Ui.col("Master", "マスタ", 80));

        var typeCard = Ui.card("建設業 29 業種 (建設業法の許可業種)");
        Win.dock(typeCard, Dock.FILL);
        typeCard.add(types);

        /*--- いまの件数 ---*/
        counts.columns.addRange(
                Ui.col("Feature", "機能", 220),
                Ui.col("Table", "テーブル", 200),
                Ui.col("Rows", "行数", 110, true, "#,##0"));

        var countCard = Ui.card("いま入っている伝票データ (切り替えると、ここが消えます)");
        /* 狭い画面では件数の欄を細くして、業種の一覧が読めるようにする (広いときは C# と同じ 560) */
        relayouts.add(width -> {
            int w = Math.min(560, width * 45 / 100);
            if (Win.widthOf(countCard) != w) Win.width(countCard, w);
        });
        Win.dock(countCard, Dock.RIGHT);
        Win.width(countCard, 560);
        countCard.add(counts);

        var top = new WPanel().dock(Dock.FILL).back(Ui.Surface);
        top.add(typeCard);
        top.add(countCard);

        /*--- 記録 ---*/
        history.columns.addRange(
                Ui.col("At", "日時", 140),
                Ui.col("Action", "操作", 70),
                Ui.col("Mode", "内容", 160),
                Ui.col("Type", "業種", 180),
                Ui.col("Deleted", "削除", 100, true, "#,##0"),
                Ui.col("Inserted", "投入", 100, true, "#,##0"),
                Ui.col("Note", "メモ", 260),
                Ui.col("User", "実施者", 110));

        historyCard = Ui.card("切り替えた記録");
        Win.dock(historyCard, Dock.BOTTOM);
        Win.height(historyCard, 200);
        historyCard.add(history);

        add(top);
        add(historyCard);
        add(warning);
        add(bar);
        add(header);
    }

    /** 幅に合わせて組み替える処理 (doLayout の前に呼ぶ)。 */
    private final java.util.List<java.util.function.IntConsumer> relayouts = new java.util.ArrayList<>();

    @Override
    public void doLayout() {
        var in = getInsets();
        if (relayouts != null) for (var r : relayouts) r.accept(getWidth() - in.left - in.right);
        /* 高さが足りないとき (メイン画面が最小のとき) は、上の段を縮めて下の一覧が見えるようにする */
        if (relayouts != null) {
            int h = getHeight() - in.top - in.bottom;
            G9bLayout.setHeight(historyCard, G9bLayout.scale(h, 578, 130, 828, 200));
        }
        super.doLayout();
    }

    private static JLabel cap(String text) {
        var l = Ui.label(text, Ui.FontBase, Ui.TextSub);
        Win.margin(l, 8, 9, 4, 0);
        return l;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        run(() -> {
            current = session.demoData.getState();
            presets = session.demoData.listConstructionTypes();
        });

        fillTypes();
        fillCounts();
        fillHistory();

        state.setText(current.label());
        rows.setText(current.isEmpty()
                ? "伝票データはありません (本番として使い始められます)"
                : "伝票データ " + Fmt.n0(current.transactionRows) + " 行"
                  + (current.lastAppliedAt != null ? " ／ 最終切替 " + Fmt.d(current.lastAppliedAt, "yyyy/MM/dd HH:mm") : ""));

        warning.setText(session.currentUser().isAdmin()
                ? "切り替えると、いま入っている伝票データは消えます。元に戻すことはできません。"
                : "デモデータの切替はシステム管理者だけが行えます。");
        warning.setForeground(session.currentUser().isAdmin() ? Ui.Warning : Ui.Danger);
    }

    private void fillTypes() {
        types.rows.clear();

        var selected = -1;
        for (var entry : presets) {
            var preset = entry.preset();
            var index = Ui.addRow(types,
                    preset.constTypeCode, preset.constTypeName, preset.projects.length,
                    preset.totalContract(),
                    String.join(" / ", Arrays.stream(preset.projects).limit(2).map(ConstructionDemoProject::name).toList()),
                    entry.hasMaster() ? "あり" : "なし");

            if (preset.constTypeCode.equals(current.constTypeCode)) {
                types.rows.get(index).defaultCellStyle.backColor = Ui.PrimaryLight;
                selected = index;
            }

            // マスタに無い業種はデモを入れられない
            if (!entry.hasMaster()) types.rows.get(index).cells("Master").style().foreColor = Ui.Danger;
        }
        types.refresh();
        if (selected >= 0) types.selectRow(selected);
    }

    private void fillCounts() {
        counts.rows.clear();

        for (var c : current.counts) {
            if (c.rowCount > 0) Ui.addRow(counts, c.featureName, c.tableName, c.rowCount);
        }

        if (counts.rows.count() == 0)
            Ui.addRow(counts, "(伝票データはありません)", "", 0);
        counts.refresh();
    }

    private void fillHistory() {
        history.rows.clear();

        List<DemoHistory>[] list = new List[] {new ArrayList<DemoHistory>()};
        run(() -> list[0] = session.demoData.listHistory());

        for (var h : list[0]) {
            Ui.addRow(history,
                    Fmt.d(h.appliedAt, "yyyy/MM/dd HH:mm"), h.actionName(), h.modeName(),
                    h.constTypeName != null ? h.constTypeName : "", h.deletedRows, h.insertedRows,
                    h.note != null ? h.note : "", h.appliedByName != null ? h.appliedByName : "");
        }
        history.refresh();
    }

    /*================================================================
     * 切替
     *==============================================================*/

    private ConstructionDemoPreset selected() {
        var row = types.getCurrentRow();
        var index = row != null ? row.index() : -1;
        return index >= 0 && index < presets.size() ? presets.get(index).preset() : null;
    }

    private void applyConstruction() {
        var preset = selected();
        if (preset == null) {
            Ui.warn(this, "業種を選んでください。");
            return;
        }

        if (!Ui.confirm(this,
                "デモデータを「" + preset.constTypeName + "」に入れ替えます。\n\n"
                        + "・いま入っている伝票データ " + Fmt.n0(current.transactionRows) + " 行を消します\n"
                        + "・" + preset.constTypeName + " の工事 " + preset.projects.length + " 件と実行予算・原価・出来高を作ります\n\n"
                        + "元に戻すことはできません。よろしいですか。"))
            return;

        DemoSwitchResult[] result = {null};
        if (!tryRun(() -> result[0] = session.demoData.applyConstruction(
                session.currentUser(), preset.constTypeCode, note())))
            return;

        showResult(result[0], "「" + preset.constTypeName + "」のデモに入れ替えました。");
        note.setText("");
        reloadData();
    }

    private void clear() {
        var k = session.config().get(Codes.CfgDemoClearKeyword);
        var keyword = k != null && k.length() > 0 ? k : "削除";

        var form = new DemoClearForm(current, keyword);
        var answer = clearFormHandler != null ? clearFormHandler.apply(form) : form.showDialog(this);
        if (answer != DialogResult.OK) return;

        DemoSwitchResult[] result = {null};
        if (!tryRun(() -> result[0] = session.demoData.clear(
                session.currentUser(), form.confirmation(), note(), form.clearAuditLog())))
            return;

        showResult(result[0], "伝票データを消しました。本番として使い始められます。");
        note.setText("");
        reloadData();
    }

    private String note() {
        return note.getText().strip().isEmpty() ? null : note.getText().strip();
    }

    private void showResult(DemoSwitchResult result, String title) {
        var text = title + "\n\n" + result.summary();

        if (!result.created.isEmpty())
            text += "\n\n作ったもの\n" + String.join("\n", result.created.stream().limit(10).toList());

        if (!result.warnings.isEmpty())
            text += "\n\n注意\n" + String.join("\n", result.warnings.stream().limit(10).toList());

        Ui.info(this, text);
    }

    /*--- テストから使う ---*/

    public DataGridView typeGrid() { return types; }

    public DataGridView countGrid() { return counts; }

    public DataGridView historyGrid() { return history; }

    public TextBox noteBox() { return note; }

    public String stateText() { return state.getText(); }

    public String rowsText() { return rows.getText(); }

    /** この業種のデモにする (テストから使う)。 */
    public void applyConstructionForTest() { applyConstruction(); }

    /** データ無しにする (テストから使う)。 */
    public void clearForTest() { clear(); }
}
