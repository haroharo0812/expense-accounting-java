package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Payroll;

import javax.swing.JLabel;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 給与計算。左に年月ごとの給与、右に社員ごとの計算結果を出す。
 *
 *   年月を作る → 計算する → 勤務日数と時間外時間を直して再計算する → 確定する
 *
 * 確定すると金額が固定され、給与仕訳が起票される。
 */
public final class PayrollView extends ViewBase {
    private final DataGridView payrolls = Ui.grid();
    private final DataGridView details = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel status = Ui.label("", Ui.FontBold, Ui.TextMain);

    private List<Payroll> rows = new ArrayList<>();
    private Payroll current;

    public PayrollView(Session session) {
        super(session);

        var header = Ui.pageHeader("給与計算",
                "月ごとに給与を計算します。勤務日数と時間外時間を入れて再計算し、確定すると給与仕訳が起票されます。");

        var listCard = Ui.card("対象年月");
        listCard.dock(Dock.LEFT);
        listCard.width(420);

        payrolls.columns.addRange(
                Ui.col("Period", "対象", 110),
                Ui.col("PayDate", "支給日", 96),
                Ui.col("Count", "人数", 56, true),
                Ui.moneyCol("Net", "差引支給額", 120),
                Ui.col("Status", "状態", 70));
        payrolls.onSelectionChanged(this::loadDetails);
        listCard.add(payrolls);

        var detailCard = Ui.card("社員ごとの計算結果");
        detailCard.dock(Dock.FILL);

        details.columns.addRange(
                Ui.col("No", "社員番号", 90),
                Ui.col("Name", "氏名", 120),
                Ui.col("Dept", "所属", 100),
                Ui.col("Days", "勤務日数", 84, true),
                Ui.col("Hours", "時間外", 72, true),
                Ui.moneyCol("Earning", "支給合計", 110),
                Ui.moneyCol("Base", "標準報酬", 110),
                Ui.moneyCol("Health", "健康保険", 100),
                Ui.moneyCol("Pension", "厚生年金", 100),
                Ui.moneyCol("EmpIns", "雇用保険", 90),
                Ui.moneyCol("Tax", "源泉所得税", 105),
                Ui.moneyCol("ResTax", "住民税", 95),
                Ui.moneyCol("Deduction", "控除合計", 110),
                Ui.moneyCol("Net", "差引支給額", 115));

        details.onCellDoubleClick(e -> { if (e.rowIndex >= 0) showSlip(); });
        detailCard.add(details);

        add(detailCard);
        add(listCard);
        add(buildBottom());
        add(header);
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("対象年月を作成", 130);
        newBtn.addActionListener(e -> createPayroll());

        var calc = Ui.normalButton("計算", 80);
        calc.addActionListener(e -> calculate());

        var input = Ui.normalButton("勤怠を入力", 110);
        input.addActionListener(e -> editInput());

        var slip = Ui.normalButton("給与明細", 100);
        slip.addActionListener(e -> showSlip());

        var fix = Ui.normalButton("確定して仕訳", 130);
        fix.addActionListener(e -> fix());

        var del = Ui.normalButton("削除", 80);
        del.addActionListener(e -> delete());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, calc, input, slip, fix, del, csv);

        var right = new WPanel().dock(Dock.RIGHT).width(520).back(Ui.Surface);
        Win.add(right, status, 0, 2);
        Win.add(right, summary, 0, 22);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓ではボタンと件数の表示が重なっていた (C# 版の不具合を修正)。並びきらなければ表示を下の行へ回す
        G7Responsive.wrapInfo(bottom, flow, right, 520, 48, 42);
        return bottom;
    }

    @Override
    public void reloadData() {
        rows = Ui.busyResult(this, () -> session.payroll.listPayrolls());

        payrolls.rows.clear();
        for (var p : rows) {
            var i = payrolls.rows.add(
                    p.periodText(), Fmt.d(p.payDate, "yyyy/MM/dd"), p.employeeCount, p.totalNet, p.statusName());
            payrolls.rows.get(i).tag = p.payrollId;

            if (p.isFixed()) payrolls.rows.get(i).defaultCellStyle.foreColor = Ui.Accent;
        }
        payrolls.refresh();

        loadDetails();
    }

    private void loadDetails() {
        details.rows.clear();
        current = null;

        if (!(payrolls.currentTag() instanceof Integer id)) {
            status.setText("");
            summary.setText(rows.isEmpty() ? "給与計算がまだありません。「対象年月を作成」から始めます。" : "");
            return;
        }

        current = session.payroll.get(id);
        if (current == null) return;

        for (var d : current.details) {
            var i = details.rows.add(
                    d.employeeNo != null ? d.employeeNo : "", d.employeeName != null ? d.employeeName : "",
                    d.deptName != null ? d.deptName : "", d.workDays, d.overtimeHours,
                    d.totalEarning, d.insuranceBase, d.healthInsurance, d.pensionInsurance,
                    d.employmentInsurance, d.incomeTax, d.residentTax, d.totalDeduction, d.netPay);

            details.rows.get(i).tag = d.payrollDetailId;
        }

        status.setText(current.periodText() + " : " + current.statusName()
                + (current.journalNo == null ? "" : " / 仕訳 " + current.journalNo));

        summary.setText("支給計 " + Fmt.n0(current.totalEarning) + " 円 − 控除計 " + Fmt.n0(current.totalDeduction) + " 円 "
                + "= 差引支給額 " + Fmt.n0(current.totalNet) + " 円 (" + current.employeeCount + " 名)");
    }

    private void createPayroll() {
        var form = new PayrollCreateForm(session);
        if (form.showDialog(this) != DialogResult.OK) return;

        reloadData();
        selectPayroll(form.createdPayrollId());
        calculate();
    }

    void selectPayroll(int payrollId) {
        for (var row : payrolls.rows) {
            if (row.tag instanceof Integer id && id == payrollId) {
                payrolls.selectRow(row.index());
                return;
            }
        }
    }

    private void calculate() {
        if (current == null) {
            Ui.warn(this, "対象年月を選んでください。");
            return;
        }

        if (current.isFixed()) {
            Ui.warn(this, "確定済みの給与は再計算できません。");
            return;
        }

        try {
            var id = current.payrollId;
            Ui.busy(this, () -> session.payroll.calculate(session.currentUser(), id));
            reloadData();
            selectPayroll(id);
            Ui.info(this, "計算しました。勤務日数と時間外時間を入れる場合は「勤怠を入力」から直して、もう一度計算してください。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void editInput() {
        if (current == null || !(details.currentTag() instanceof Integer detailId)) {
            Ui.warn(this, "勤怠を入力する社員を選んでください。");
            return;
        }

        if (current.isFixed()) {
            Ui.warn(this, "確定済みの給与は変更できません。");
            return;
        }

        var detail = current.details.stream().filter(d -> d.payrollDetailId == detailId).findFirst().orElse(null);
        if (detail == null) return;

        var form = new PayrollInputForm(session, current, detail);
        if (form.showDialog(this) != DialogResult.OK) return;

        var id = current.payrollId;
        Ui.busy(this, () -> session.payroll.calculate(session.currentUser(), id));
        reloadData();
        selectPayroll(id);
    }

    private void showSlip() {
        if (!(details.currentTag() instanceof Integer detailId)) {
            Ui.warn(this, "給与明細を見る社員を選んでください。");
            return;
        }

        var detail = session.payroll.getDetail(detailId);
        if (detail == null || current == null) return;

        var form = new PaySlipForm(session, current, detail);
        form.showDialog(this);
    }

    private void fix() {
        if (current == null) {
            Ui.warn(this, "対象年月を選んでください。");
            return;
        }

        if (current.isFixed()) {
            Ui.warn(this, "この給与は既に確定しています。");
            return;
        }

        if (current.details.isEmpty()) {
            Ui.warn(this, "先に計算を実行してください。");
            return;
        }

        if (!Ui.confirm(this,
                current.periodText() + " を確定します。\n\n"
                        + "支給計 " + Fmt.n0(current.totalEarning) + " 円 / 控除計 " + Fmt.n0(current.totalDeduction) + " 円 / "
                        + "差引支給額 " + Fmt.n0(current.totalNet) + " 円\n\n"
                        + "確定すると金額は変更できなくなり、給与仕訳が起票されます。よろしいですか?")) {
            return;
        }

        try {
            var id = current.payrollId;
            var journalId = Ui.busyResult(this, () -> session.payroll.fix(session.currentUser(), id));
            reloadData();
            selectPayroll(id);
            Ui.info(this, "確定しました。給与仕訳 (仕訳ID " + journalId + ") を起票しています。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void delete() {
        if (current == null) {
            Ui.warn(this, "削除する対象年月を選んでください。");
            return;
        }

        if (!Ui.confirm(this, current.periodText() + " を削除します。よろしいですか?")) return;

        try {
            var id = current.payrollId;
            Ui.busy(this, () -> session.payroll.delete(session.currentUser(), id));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void export() {
        if (details.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "給与_" + (current != null ? current.periodYm : Fmt.d(LocalDate.now(), "yyyyMM")) + ".csv", (String) null);

        if (path == null) return;

        Ui.exportGridToCsv(details, path);
        Ui.info(this, "CSV に出力しました。");
    }

    /*--- テスト用 ---*/

    Payroll current() { return current; }
    int detailCount() { return details.rows.count(); }
    String statusText() { return status.getText(); }
    String summaryText() { return summary.getText(); }
    void clickCalculate() { calculate(); }
    void clickFix() { fix(); }
    void clickDelete() { delete(); }

    void selectDetail(int detailId) {
        for (var row : details.rows) {
            if (row.tag instanceof Integer id && id == detailId) {
                details.selectRow(row.index());
                return;
            }
        }
    }
}
