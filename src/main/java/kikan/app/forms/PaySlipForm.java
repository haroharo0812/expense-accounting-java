package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Payroll;
import kikan.core.models.PayrollDetail;

import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.print.PageFormat;
import java.awt.print.Printable;
import java.awt.print.PrinterJob;

/**
 * 給与明細書。支給と控除を左右に並べ、差引支給額で締める。
 * 印刷は既定のプリンタへ 1 枚で出す。
 */
public final class PaySlipForm extends FormBase {
    private final Session session;
    private final Payroll payroll;
    private final PayrollDetail detail;

    private final DataGridView earnings = Ui.grid();
    private final DataGridView deductions = Ui.grid();

    public PaySlipForm(Session session, Payroll payroll, PayrollDetail detail) {
        this.session = session;
        this.payroll = payroll;
        this.detail = detail;

        setText("給与明細 - " + payroll.periodText() + " " + detail.employeeName);
        size(860, 640);
        minimumSize(760, 560);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(buildHeader());
        add(Ui.pageHeader("給与明細書",
                session.config().getOrDefault(Codes.CfgCompanyName, "") + " " + payroll.periodText()
                        + " (支給日 " + Fmt.d(payroll.payDate, "yyyy年M月d日") + ")"));

        load();
    }

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(76).back(Color.WHITE).padding(14, 10, 14, 10);
        top.border(Ui.Border);

        java.util.function.BiConsumer<JComponent, int[]> add = (c, xy) -> Win.add(top, c, xy[0], xy[1]);

        add.accept(Ui.caption("社員番号"), new int[] {16, 14});
        add.accept(Ui.value(detail.employeeNo != null ? detail.employeeNo : ""), new int[] {90, 14});
        add.accept(Ui.caption("氏名"), new int[] {210, 14});
        add.accept(Ui.value(detail.employeeName != null ? detail.employeeName : ""), new int[] {260, 14});
        add.accept(Ui.caption("所属"), new int[] {430, 14});
        add.accept(Ui.value(detail.deptName != null ? detail.deptName : ""), new int[] {480, 14});

        add.accept(Ui.caption("勤務日数"), new int[] {16, 42});
        add.accept(Ui.value(Fmt.n(detail.workDays, "0.#") + " 日"), new int[] {90, 42});
        add.accept(Ui.caption("時間外"), new int[] {210, 42});
        add.accept(Ui.value(Fmt.n(detail.overtimeHours, "0.#") + " 時間"), new int[] {260, 42});
        add.accept(Ui.caption("標準報酬月額"), new int[] {430, 42});
        add.accept(Ui.value(Fmt.n0(detail.insuranceBase) + " 円"), new int[] {520, 42});

        return top;
    }

    private WPanel buildBody() {
        // 支給と控除を左右に半分ずつ並べる (C# 版は割合の決まった TableLayoutPanel)
        var split = new WPanel(new BulletinView.PercentColumns(50f, 50f));
        Win.dock(split, Dock.FILL);
        split.setBackground(Ui.Surface);

        var earnCard = Ui.card("支給");
        earnCard.dock(Dock.FILL);
        earnings.columns.addRange(
                Ui.col("Item", "項目", 200),
                Ui.moneyCol("Amount", "金額", 140));
        earnCard.add(earnings);

        var dedCard = Ui.card("控除");
        dedCard.dock(Dock.FILL);
        deductions.columns.addRange(
                Ui.col("Item", "項目", 200),
                Ui.moneyCol("Amount", "金額", 140));
        dedCard.add(deductions);

        split.add(earnCard);
        split.add(dedCard);
        return split;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(86).back(Ui.Surface).padding(0, 8, 0, 0);

        var total = Ui.label("差引支給額 " + Fmt.n0(detail.netPay) + " 円", Ui.FontBigNum, Ui.Primary);
        Win.location(total, 4, 4);

        var breakdown = Ui.label("支給合計 " + Fmt.n0(detail.totalEarning) + " 円 (うち課税 " + Fmt.n0(detail.taxableEarning)
                + " 円 / 非課税 " + Fmt.n0(detail.nonTaxableEarning()) + " 円) "
                + "− 控除合計 " + Fmt.n0(detail.totalDeduction) + " 円 (うち社会保険料 " + Fmt.n0(detail.socialInsurance()) + " 円)",
                Ui.FontBase, Ui.TextSub);
        Win.location(breakdown, 6, 42);

        var print = Ui.normalButton("印刷", 90);
        print.addActionListener(e -> print());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(print, close);

        bottom.add(flow);
        bottom.add(breakdown);
        bottom.add(total);
        return bottom;
    }

    private void load() {
        for (var l : detail.earnings()) earnings.rows.add(l.payItemName != null ? l.payItemName : l.payItemCode, l.amount);
        var i = earnings.rows.add("支給合計", detail.totalEarning);
        earnings.rows.get(i).defaultCellStyle.font = Ui.FontBold;

        for (var l : detail.deductions()) deductions.rows.add(l.payItemName != null ? l.payItemName : l.payItemCode, l.amount);
        var j = deductions.rows.add("控除合計", detail.totalDeduction);
        deductions.rows.get(j).defaultCellStyle.font = Ui.FontBold;

        earnings.refresh();
        deductions.refresh();
    }

    /*================================================================
     * 印刷 (C# の PrintDocument + PrintPreviewDialog)
     *==============================================================*/

    private void print() {
        try {
            var preview = new SlipPrintPreview(this::draw);
            preview.showDialog(this);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 印刷で描く処理 (プレビューに渡す)。 */
    java.util.function.BiConsumer<Graphics2D, Rectangle> drawer() {
        return this::draw;
    }

    /** 1 ページを画像にする (撮影・確認用)。 */
    BufferedImage renderPage(double zoom) {
        return SlipPrintPreview.renderPage(this::draw, zoom);
    }

    /** 1 枚に収まる形で明細を描く。 */
    private void draw(Graphics2D g, Rectangle bounds) {
        var title = SlipPrintPreview.pointFont(16f, Font.BOLD);
        var head = SlipPrintPreview.pointFont(10f, Font.BOLD);
        var body = SlipPrintPreview.pointFont(10f, Font.PLAIN);

        var y = (float) bounds.y;
        var company = session.config().getOrDefault(Codes.CfgCompanyName, "");

        text(g, "給 与 明 細 書", title, bounds.x, y);
        y += 34;
        text(g, company + "   " + payroll.periodText() + "   支給日 " + Fmt.d(payroll.payDate, "yyyy年M月d日"), body, bounds.x, y);
        y += 26;
        text(g, "社員番号 " + nz(detail.employeeNo) + "   氏名 " + nz(detail.employeeName) + "   所属 " + nz(detail.deptName), body, bounds.x, y);
        y += 22;
        text(g, "勤務日数 " + Fmt.n(detail.workDays, "0.#") + " 日   時間外 " + Fmt.n(detail.overtimeHours, "0.#")
                + " 時間   標準報酬月額 " + Fmt.n0(detail.insuranceBase) + " 円", body, bounds.x, y);
        y += 30;

        var colWidth = bounds.width / 2f - 20;
        var leftX = (float) bounds.x;
        var rightX = bounds.x + colWidth + 40;

        text(g, "支給", head, leftX, y);
        text(g, "控除", head, rightX, y);
        y += 20;

        var lineY = y;
        for (var l : detail.earnings()) {
            text(g, l.payItemName, body, leftX, lineY);
            textRight(g, Fmt.n0(l.amount), body, leftX, lineY, colWidth);
            lineY += 20;
        }
        SlipPrintPreview.line(g, leftX, lineY, leftX + colWidth, lineY);
        lineY += 4;
        text(g, "支給合計", head, leftX, lineY);
        textRight(g, Fmt.n0(detail.totalEarning), head, leftX, lineY, colWidth);

        var dedY = y;
        for (var l : detail.deductions()) {
            text(g, l.payItemName, body, rightX, dedY);
            textRight(g, Fmt.n0(l.amount), body, rightX, dedY, colWidth);
            dedY += 20;
        }
        SlipPrintPreview.line(g, rightX, dedY, rightX + colWidth, dedY);
        dedY += 4;
        text(g, "控除合計", head, rightX, dedY);
        textRight(g, Fmt.n0(detail.totalDeduction), head, rightX, dedY, colWidth);

        var bottomY = Math.max(lineY, dedY) + 40;
        text(g, "差引支給額", title, leftX, bottomY);
        textRight(g, Fmt.n0(detail.netPay) + " 円", title, leftX, bottomY, bounds.width);
    }

    private static void text(Graphics2D g, String s, Font f, float x, float y) {
        SlipPrintPreview.text(g, s, f, x, y);
    }

    private static void textRight(Graphics2D g, String s, Font f, float x, float y, float width) {
        SlipPrintPreview.textRight(g, s, f, x, y, width);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /*--- テスト用 ---*/

    int earningRows() { return earnings.rows.count(); }
    int deductionRows() { return deductions.rows.count(); }
}
