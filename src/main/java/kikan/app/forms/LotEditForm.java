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
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.Lot;
import kikan.core.models.LotMaterial;
import kikan.core.models.Product;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * 製造ロットの発行と進行。
 * 新規のときは製品と数量から標準工順・構成品を写し、
 * 発行後は材料の払出・工程の完了・完成入庫をこの画面から行う。
 */
public final class LotEditForm extends FormBase {
    private final Session session;
    private int lotId;

    private final ComboBox product = Ui.combo(300);
    private final ComboBox dept = Ui.combo(180);
    private final TextBox qty = Ui.text(100);
    private final DatePicker planDate = Ui.datePicker();
    private final TextBox remarks = Ui.text(420);
    private final JLabel lotNo = Ui.value("(保存時に採番)");
    private final JLabel status = Ui.label("", Ui.FontBold, Ui.TextMain);
    private final JLabel cost = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private final DataGridView processes = Ui.grid();
    private final DataGridView materials = Ui.grid();

    private Lot lot;

    /** テスト用 : 入力欄 (Prompt) の代わりに答えを返す関数 (メッセージ, 初期値 → 入力値。null はキャンセル)。 */
    public static volatile BiFunction<String, String, String> testPrompt;

    /** テスト用 : 工程完了の画面を出す代わりに呼ぶ関数 (作った画面を受け取り、OK なら true)。 */
    public static volatile Predicate<ProcessCompleteForm> testProcessDialog;

    public LotEditForm(Session session, Integer lotId) {
        this.session = session;
        this.lotId = lotId == null ? 0 : lotId;

        setText(lotId == null ? "製造ロットの発行" : "製造ロット");
        size(1180, 780);
        minimumSize(1000, 680);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(buildHeader());
        add(Ui.pageHeader("製造ロット",
                "材料の払出と工程の完了で原価が積み上がります。すべての工程が終わったら完成入庫を行ってください。"));

        loadMasters();
        loadLot();
    }

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(108).back(Color.WHITE).padding(14, 10, 14, 10).border(Ui.Border);

        var y = 12;
        add(top, Ui.caption("ロット番号"), 16, y + 4);
        add(top, lotNo, 100, y + 4);
        add(top, Ui.caption("状態"), 280, y + 4);
        add(top, status, 330, y + 4);
        add(top, Ui.caption("製造予定日"), 460, y + 4);
        add(top, planDate, 540, y);
        y += 32;

        add(top, Ui.caption("製品"), 16, y + 4);
        product.onSelectedIndexChanged(this::rebuildFromProduct);
        add(top, product, 100, y);
        add(top, Ui.caption("計画数量"), 420, y + 4);
        qty.alignRight();
        qty.setText("1");
        qty.onTextChanged(this::rebuildFromProduct);
        add(top, qty, 490, y);
        add(top, Ui.caption("部門"), 610, y + 4);
        add(top, dept, 660, y);
        y += 32;

        add(top, Ui.caption("備考"), 16, y + 4);
        add(top, remarks, 100, y);

        return top;
    }

    private JComponent buildBody() {
        // C# の TableLayoutPanel (2 列 52% / 48%、各セルの余白 3)
        var layout = new WPanel(new GridBagLayout()).back(Ui.Surface);
        Win.dock(layout, Dock.FILL);

        var processCard = Ui.card("工程");
        processes.columns.addRange(
                Ui.col("No", "順", 44, true),
                Ui.col("Process", "工程", 130),
                Ui.col("Plan", "標準時間", 88, true),
                Ui.col("Actual", "実績時間", 88, true),
                Ui.moneyCol("Labor", "労務費", 104),
                Ui.moneyCol("Overhead", "製造経費", 104),
                Ui.col("Worker", "作業者", 100),
                Ui.col("Output", "完了時の状態", 100),
                Ui.col("Status", "状態", 72));
        processes.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) completeProcess();
        });
        processCard.add(processes);

        var materialCard = Ui.card("材料");
        materials.columns.addRange(
                Ui.col("No", "順", 44, true),
                Ui.col("Product", "材料", 200),
                Ui.col("Qty", "数量", 80, true),
                Ui.col("Unit", "単位", 60),
                Ui.moneyCol("UnitCost", "払出単価", 110),
                Ui.moneyCol("Amount", "金額", 110),
                Ui.col("Issued", "払出日", 96));
        materialCard.add(materials);

        // 割合どおりに分けるため、推奨サイズは 0 にして余りを重みで配る
        processCard.setPreferredSize(new Dimension(0, 0));
        materialCard.setPreferredSize(new Dimension(0, 0));

        var c = new GridBagConstraints();
        c.fill = GridBagConstraints.BOTH;
        c.weighty = 1;
        c.insets = new Insets(3, 3, 3, 3);
        c.gridx = 0;
        c.weightx = 0.52;
        layout.add(processCard, c);
        c.gridx = 1;
        c.weightx = 0.48;
        layout.add(materialCard, c);
        return layout;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(92).back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.primaryButton("保存", 100);
        save.addActionListener(e -> save());

        var release = Ui.normalButton("製造指示", 100);
        release.addActionListener(e -> release());

        var issue = Ui.normalButton("材料を払い出す", 140);
        issue.addActionListener(e -> issueMaterials());

        var complete = Ui.normalButton("工程を完了", 110);
        complete.addActionListener(e -> completeProcess());

        var finish = Ui.normalButton("完成入庫", 100);
        finish.addActionListener(e -> completeLot());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.OK));

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(save, release, issue, complete, finish, close);
        bottom.add(flow);

        // C# は幅 620 だが、既定の画面幅 (1180) ではボタンの列と重なり「完成入庫」「閉じる」が隠れるため、
        // ボタンの右に収まる幅にする。原価の文字が長いときは 2 行目まで使えるよう折り返す。
        var right = new WPanel().dock(Dock.RIGHT).width(480).back(Ui.Surface);
        Win.add(right, cost, 0, 16);
        bottom.add(right);

        return bottom;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadMasters() {
        for (var p : session.product.listProducts()) product.addItems(p);
        for (var d : session.master.listDepartments()) dept.addItems(d);

        for (var item : dept.items())
            if (item instanceof Department d && Objects.equals(d.deptCode, session.currentUser().deptCode)) dept.setSelectedItem(item);

        if (dept.getSelectedIndex() < 0 && dept.itemCount() > 0) dept.setSelectedIndex(0);
        planDate.setValue(LocalDate.now());
    }

    private void loadLot() {
        if (lotId == 0) {
            if (product.itemCount() > 0) product.setSelectedIndex(0);
            status.setText("新規");
            status.setForeground(Ui.TextMain);
            return;
        }

        lot = session.manufacturing.getLot(lotId);
        if (lot == null) {
            Ui.warn(this, "ロットが見つかりません。");
            close();
            return;
        }

        setText("製造ロット - " + lot.lotNo);
        lotNo.setText(lot.lotNo);
        status.setText(lot.statusName());
        status.setForeground(switch (lot.status) {
            case Codes.LotFinished -> Ui.Accent;
            case Codes.LotWip, Codes.LotSemi -> Ui.Warning;
            case Codes.LotCanceled -> Ui.TextSub;
            default -> Ui.TextMain;
        });

        for (var item : product.items())
            if (item instanceof Product p && Objects.equals(p.productCode, lot.productCode)) product.setSelectedItem(item);
        for (var item : dept.items())
            if (item instanceof Department d && Objects.equals(d.deptCode, lot.deptCode)) dept.setSelectedItem(item);

        qty.setText(Fmt.n(lot.plannedQty, "0.##"));
        planDate.setValue(lot.planDate);
        remarks.setText(lot.remarks == null ? "" : lot.remarks);

        var editable = lot.isEditable();
        product.setEnabled(editable);
        qty.setReadOnly(!editable);
        dept.setEnabled(editable);
        planDate.setEnabled(editable);

        bindGrids();
    }

    private void bindGrids() {
        processes.rows.clear();
        materials.rows.clear();

        if (lot == null) return;

        for (var p : lot.processes) {
            var i = processes.rows.add(
                    p.lineNo, p.processName != null ? p.processName : p.processCode, p.planHours, p.actualHours,
                    p.laborCost, p.overheadCost, p.userName == null ? "" : p.userName, p.outputStateName(), p.statusName());
            processes.rows.get(i).tag = p.lotProcessId;

            processes.rows.get(i).cells("Status").style().foreColor = switch (p.status) {
                case Codes.ProcDone -> Ui.Accent;
                case Codes.ProcRunning -> Ui.Warning;
                default -> Ui.TextMain;
            };
            if (Codes.ProcDone.equals(p.status) && p.hourDifference().signum() > 0)
                processes.rows.get(i).cells("Actual").style().foreColor = Ui.Warning;
        }

        for (var m : lot.materials) {
            var i = materials.rows.add(
                    m.lineNo, m.productCode + " " + (m.productName == null ? "" : m.productName), m.quantity,
                    m.unitName == null ? "" : m.unitName,
                    m.unitCost, m.amount, m.issuedDate == null ? "" : Fmt.d(m.issuedDate, "yyyy/MM/dd"));
            materials.rows.get(i).tag = m.lotMaterialId;

            if (!m.isIssued()) materials.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }

        updateCost();
    }

    private void updateCost() {
        if (lot == null) {
            cost.setText("");
            return;
        }

        var text = "材料費 " + Fmt.n0(lot.materialCost) + " + 労務費 " + Fmt.n0(lot.laborCost) + " + 製造経費 " + Fmt.n0(lot.overheadCost)
                + " = 原価 " + Fmt.n0(lot.totalCost) + " 円"
                + (lot.completedQty.signum() > 0 ? "   完成単価 " + Fmt.n2(lot.unitCost) + " 円" : "");
        cost.setText(Ui.toHtml(text, 470));
        cost.setToolTipText(text);
    }

    /** 製品や数量を変えたとき、標準工順と構成品を組み直す (新規のときだけ)。 */
    private void rebuildFromProduct() {
        if (lotId != 0 || !(product.getSelectedItem() instanceof Product p)) return;

        var q = parseDecimal(qty.getText());
        if (q.signum() <= 0) return;

        try {
            var d = dept.getSelectedItem() instanceof Department dd ? dd.deptCode : session.currentUser().deptCode;
            lot = session.manufacturing.buildLot(p.productCode, q, d, planDate.getValue());
            bindGrids();
        } catch (Exception ex) {
            // 組み立てられない製品 (構成も工順も無い) は空のままにする
            lot = null;
            processes.rows.clear();
            materials.rows.clear();
        }
    }

    /*================================================================
     * 操作
     *==============================================================*/

    /** 「保存」(テストからも呼ぶ)。 */
    public void save() {
        try {
            if (!(product.getSelectedItem() instanceof Product p)) {
                Ui.warn(this, "製品を選択してください。");
                return;
            }

            var d = dept.getSelectedItem() instanceof Department dd ? dd.deptCode : session.currentUser().deptCode;
            var q = parseDecimal(qty.getText());

            if (lotId == 0) {
                if (lot == null) lot = session.manufacturing.buildLot(p.productCode, q, d, planDate.getValue());

                if (lot.processes.isEmpty()) {
                    Ui.warn(this, "この製品には標準工順が登録されていません。工程マスタで登録してください。");
                    return;
                }
            }

            if (lot == null) return;

            lot.productCode = p.productCode;
            lot.deptCode = d;
            lot.plannedQty = q;
            lot.planDate = planDate.getValue();
            lot.remarks = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();

            Ui.busy(this, () -> lotId = session.manufacturing.saveLot(session.currentUser(), lot));

            loadLot();
            Ui.info(this, "保存しました。ロット番号 : " + (lot == null ? "" : lot.lotNo));
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 「製造指示」(テストからも呼ぶ)。 */
    public void release() {
        if (lotId == 0) {
            Ui.warn(this, "先に保存してください。");
            return;
        }

        if (!Ui.confirm(this, "製造指示を出します。よろしいですか?")) return;

        run(() -> {
            session.manufacturing.releaseLot(session.currentUser(), lotId);
            loadLot();
        });
    }

    /** 「材料を払い出す」(テストからも呼ぶ)。 */
    public void issueMaterials() {
        if (lotId == 0) {
            Ui.warn(this, "先に保存してください。");
            return;
        }

        List<LotMaterial> pending = lot == null ? new ArrayList<>() : lot.materials.stream().filter(m -> !m.isIssued()).toList();
        if (pending.isEmpty()) {
            Ui.warn(this, "払い出す材料がありません。");
            return;
        }

        var detail = String.join("\n", pending.stream().map(m ->
                "　" + m.productCode + " " + (m.productName == null ? "" : m.productName) + " : " + Fmt.n2(m.quantity) + " "
                        + (m.unitName == null ? "" : m.unitName)).toList());

        if (!Ui.confirm(this,
                "次の材料を在庫から払い出します。" + "\n\n" + detail
                        + "\n\n"
                        + "払出単価は在庫の移動平均単価を使います。よろしいですか?")) return;

        run(() -> {
            session.manufacturing.issueMaterials(session.currentUser(), lotId, LocalDate.now());
            loadLot();
            Ui.info(this, "材料を払い出しました。");
        });
    }

    /** 「工程を完了」(テストからも呼ぶ。選択中の工程)。 */
    public void completeProcess() {
        if (lotId == 0) {
            Ui.warn(this, "先に保存してください。");
            return;
        }

        if (!(processes.currentTag() instanceof Integer lotProcessId)) {
            Ui.warn(this, "完了する工程を選択してください。");
            return;
        }

        var process = lot == null ? null
                : lot.processes.stream().filter(p -> p.lotProcessId == lotProcessId).findFirst().orElse(null);
        if (process == null) return;

        if (Codes.ProcDone.equals(process.status)) {
            Ui.warn(this, "この工程は既に完了しています。");
            return;
        }

        var dlg = new ProcessCompleteForm(session, process);
        var hook = testProcessDialog;
        var ok = hook != null ? hook.test(dlg) : dlg.showDialog(this) == DialogResult.OK;
        if (!ok) return;

        run(() -> {
            session.manufacturing.completeProcess(session.currentUser(), lotProcessId,
                    dlg.actualHours(), dlg.workerUserId(), dlg.remarks());
            loadLot();
        });
    }

    /** 「完成入庫」(テストからも呼ぶ)。 */
    public void completeLot() {
        if (lotId == 0) {
            Ui.warn(this, "先に保存してください。");
            return;
        }
        if (lot == null) return;

        var remaining = lot.processes.stream()
                .filter(p -> Codes.ProcWaiting.equals(p.status) || Codes.ProcRunning.equals(p.status)).count();
        if (remaining > 0) {
            Ui.warn(this, "未完了の工程が " + remaining + " 件あります。先に工程を完了してください。");
            return;
        }

        var input = prompt("完成数量を入力してください", Fmt.n(lot.plannedQty, "0.##"));
        if (input == null) return;

        var completed = parseDecimal(input);
        if (completed.signum() <= 0) {
            Ui.warn(this, "完成数量は 0 より大きい値にしてください。");
            return;
        }

        var defect = lot.plannedQty.subtract(completed);
        if (defect.signum() < 0) defect = BigDecimal.ZERO;
        var defectQty = defect;

        if (!Ui.confirm(this,
                "完成数量 " + Fmt.n2(completed) + " / 不良 " + Fmt.n2(defect) + "\n"
                        + "原価 " + Fmt.n0(lot.totalCost) + " 円 → 完成単価 "
                        + Fmt.n2(completed.signum() > 0 ? Dec.div(lot.totalCost, completed) : BigDecimal.ZERO) + " 円"
                        + "\n\n"
                        + "製品在庫へ受け入れ、仕掛品から製品への振替仕訳を起票します。よろしいですか?")) return;

        run(() -> {
            session.manufacturing.completeLot(session.currentUser(), lotId, completed, defectQty,
                    LocalDate.now(), true);
            loadLot();
            Ui.info(this, "完成入庫しました。");
        });
    }

    private void run(Runnable action) {
        try {
            Ui.busy(this, action);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private String prompt(String message, String initial) {
        var hook = testPrompt;
        if (hook != null) return hook.apply(message, initial);

        var dlg = new FormBase();
        dlg.setText("入力");
        dlg.sizable(false);
        dlg.size(460, 180);
        dlg.backColor(Ui.Surface);
        dlg.font(Ui.FontBase);

        var label = Ui.label(message, Ui.FontBase, Ui.TextMain);
        var text = Ui.text(400);
        text.setText(initial);
        text.alignRight();

        var ok = Ui.primaryButton("OK", 100);
        ok.addActionListener(e -> dlg.setDialogResult(DialogResult.OK));

        var cancel = Ui.normalButton("キャンセル", 100);
        cancel.addActionListener(e -> dlg.setDialogResult(DialogResult.CANCEL));

        Win.add(dlg.content(), label, 16, 16);
        Win.add(dlg.content(), text, 16, 46);
        Win.add(dlg.content(), ok, 212, 92);
        Win.add(dlg.content(), cancel, 320, 92);
        dlg.acceptButton(ok);
        dlg.cancelButton(cancel);

        return dlg.showDialog(this) == DialogResult.OK ? text.getText().strip() : null;
    }

    private static BigDecimal parseDecimal(String s) {
        try {
            return new BigDecimal((s == null ? "" : s).replace(",", "").strip());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*--- テスト用 ---*/

    public int lotId() {
        return lotId;
    }

    public Lot lot() {
        return lot;
    }

    public DataGridView processesGrid() {
        return processes;
    }

    public DataGridView materialsGrid() {
        return materials;
    }

    public ComboBox productCombo() {
        return product;
    }

    public TextBox qtyBox() {
        return qty;
    }

    /** 指定の工程の行を選ぶ (テスト用)。 */
    public boolean selectProcess(int lotProcessId) {
        for (var r : processes.rows) {
            if (r.tag instanceof Integer id && id == lotProcessId) {
                processes.selectRow(r.index());
                return true;
            }
        }
        return false;
    }
}
