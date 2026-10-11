package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.WithholdingSlip;

import javax.swing.JLabel;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 源泉徴収票。その年に確定した給与を社員ごとに集計して作る。
 * 年末調整の各種控除 (生命保険料控除・住宅借入金等特別控除など) は扱わないため、
 * 所得控除は社会保険料・基礎控除・扶養控除だけで組み立てている。
 */
public final class WithholdingSlipView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox year = Ui.combo(100);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<WithholdingSlip> rows = new ArrayList<>();

    public WithholdingSlipView(Session session) {
        super(session);

        var header = Ui.pageHeader("源泉徴収票",
                "その年に確定した給与を集計して作ります。年末調整の控除は含みません (制約事項を参照)。");

        var card = Ui.card("源泉徴収票");
        card.dock(Dock.FILL);

        grid.columns.addRange(
                Ui.col("No", "社員番号", 90),
                Ui.col("Name", "氏名", 130),
                Ui.col("Position", "役職", 100),
                Ui.moneyCol("Payment", "支払金額", 130),
                Ui.moneyCol("EmpDed", "給与所得控除額", 140),
                Ui.moneyCol("After", "給与所得控除後", 140),
                Ui.moneyCol("Social", "社会保険料等", 130),
                Ui.moneyCol("DedTotal", "所得控除の合計", 140),
                Ui.moneyCol("Tax", "源泉徴収税額", 130),
                Ui.col("Dep", "扶養", 60, true),
                Ui.col("Spouse", "配偶者", 78),
                Ui.col("Status", "状態", 70));

        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) showSlip(); });
        card.add(grid);

        add(card);
        add(buildBottom());
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        Win.add(panel, Ui.caption("対象年"), 0, 14);

        var today = LocalDate.now();
        for (var y = today.getYear() - 3; y <= today.getYear(); y++) year.addItems(y);
        year.setSelectedItem(today.getYear());
        year.onSelectedIndexChanged(this::reloadData);
        Win.add(panel, year, 56, 10);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var create = Ui.primaryButton("集計して作成", 130);
        create.addActionListener(e -> create());

        var view = Ui.normalButton("表示・印刷", 110);
        view.addActionListener(e -> showSlip());

        var fix = Ui.normalButton("確定", 80);
        fix.addActionListener(e -> fix());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(create, view, fix, csv);

        var right = new WPanel().dock(Dock.RIGHT).width(560).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓ではボタンと件数の表示が重なっていた (C# 版の不具合を修正)。並びきらなければ表示を下の行へ回す
        G7Responsive.wrapInfo(bottom, flow, right, 560, 48, 36);
        return bottom;
    }

    private int selectedYear() {
        return year.getSelectedItem() instanceof Integer y ? y : LocalDate.now().getYear();
    }

    @Override
    public void reloadData() {
        var y = selectedYear();
        rows = Ui.busyResult(this, () -> session.payroll.listSlips(y));

        grid.rows.clear();
        for (var s : rows) {
            var i = grid.rows.add(
                    s.employeeNo != null ? s.employeeNo : "", s.employeeName != null ? s.employeeName : "",
                    s.positionName != null ? s.positionName : "",
                    s.paymentAmount, s.employmentDeduction, s.incomeAfterDeduction,
                    s.socialInsurance, s.deductionTotal, s.withholdingTax,
                    s.dependentCount, s.hasSpouse ? "有" : "無", s.statusName());

            grid.rows.get(i).tag = s.slipId;
        }

        summary.setText(rows.isEmpty()
                ? y + "年の源泉徴収票はまだありません。「集計して作成」を押します。"
                : rows.size() + " 名 / 支払金額 " + Fmt.n0(Dec.sum(rows, s -> s.paymentAmount))
                        + " 円 / 源泉徴収税額 " + Fmt.n0(Dec.sum(rows, s -> s.withholdingTax)) + " 円");
    }

    private WithholdingSlip selected() {
        if (!(grid.currentTag() instanceof Integer id)) return null;
        return rows.stream().filter(s -> s.slipId == id).findFirst().orElse(null);
    }

    private void create() {
        var y = selectedYear();

        if (!Ui.confirm(this, y + "年に確定した給与を集計して源泉徴収票を作ります。よろしいですか?")) return;

        try {
            var created = Ui.busyResult(this, () -> session.payroll.createWithholdingSlips(session.currentUser(), y));
            reloadData();
            Ui.info(this, created == 0
                    ? "新しく作る対象がありませんでした (すべて確定済みです)。"
                    : created + " 名分を作成しました。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void showSlip() {
        var s = selected();
        if (s == null) {
            Ui.warn(this, "表示する源泉徴収票を選んでください。");
            return;
        }

        var form = new WithholdingSlipForm(session, s);
        form.showDialog(this);
    }

    private void fix() {
        var s = selected();
        if (s == null) {
            Ui.warn(this, "確定する源泉徴収票を選んでください。");
            return;
        }

        if (Codes.SlipFixed.equals(s.status)) {
            Ui.warn(this, "この源泉徴収票は既に確定しています。");
            return;
        }

        if (!Ui.confirm(this, s.employeeName + " の源泉徴収票を確定します。以後、集計し直しの対象から外れます。よろしいですか?")) return;

        try {
            Ui.busy(this, () -> session.payroll.fixSlip(session.currentUser(), s.slipId));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void export() {
        if (rows.isEmpty()) {
            Ui.warn(this, "出力する源泉徴収票がありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "源泉徴収票_" + year.getSelectedItem() + ".csv", (String) null);

        if (path == null) return;

        Ui.exportGridToCsv(grid, path);
        Ui.info(this, "CSV に出力しました。");
    }

    /*--- テスト用 ---*/

    void setYear(int y) { year.setSelectedItem(y); }
    int rowCount() { return grid.rows.count(); }
    String summaryText() { return summary.getText(); }
    void clickCreate() { create(); }
    void clickFix() { fix(); }
    WithholdingSlip first() { return rows.isEmpty() ? null : rows.get(0); }
}
