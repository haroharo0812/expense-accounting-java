package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.WithholdingSlip;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;

/** 源泉徴収票 1 枚の表示と印刷。 */
public final class WithholdingSlipForm extends FormBase {
    private final Session session;
    private final WithholdingSlip slip;

    public WithholdingSlipForm(Session session, WithholdingSlip slip) {
        this.session = session;
        this.slip = slip;

        setText("源泉徴収票 - " + slip.targetYear + "年 " + slip.employeeName);
        size(760, 560);
        minimumSize(700, 500);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(Ui.pageHeader(slip.targetYear + "年分 給与所得の源泉徴収票",
                session.config().getOrDefault(Codes.CfgCompanyName, "")));
    }

    private WPanel buildBody() {
        var card = Ui.card("内容");
        card.dock(Dock.FILL);

        var grid = Ui.grid();
        grid.columns.addRange(
                Ui.col("Item", "項目", 260),
                Ui.moneyCol("Amount", "金額", 160),
                Ui.col("Note", "説明", 300));

        grid.rows.add("支払金額", slip.paymentAmount, "課税対象の支給の年間合計");
        grid.rows.add("給与所得控除額", slip.employmentDeduction, "支払金額から自動で求めた額");
        grid.rows.add("給与所得控除後の金額", slip.incomeAfterDeduction, "支払金額 − 給与所得控除額");
        grid.rows.add("社会保険料等の金額", slip.socialInsurance, "健康保険・厚生年金・雇用保険の本人負担分");
        grid.rows.add("所得控除の額の合計額", slip.deductionTotal, "社会保険料 + 基礎控除 + 扶養控除");
        grid.rows.add("課税される所得金額", slip.taxableIncome(), "給与所得控除後 − 所得控除の合計");
        var last = grid.rows.add("源泉徴収税額", slip.withholdingTax, "毎月徴収した源泉所得税の合計");

        grid.rows.get(last).defaultCellStyle.font = Ui.FontBold;
        grid.refresh();

        card.add(grid);

        var info = new WPanel().dock(Dock.TOP).height(62).back(Color.WHITE);
        Win.add(info, Ui.caption("氏名"), 12, 10);
        Win.add(info, Ui.value(slip.employeeName + "  (" + slip.employeeKana + ")"), 70, 10);
        Win.add(info, Ui.caption("役職"), 380, 10);
        Win.add(info, Ui.value(slip.positionName != null ? slip.positionName : ""), 430, 10);
        Win.add(info, Ui.caption("住所"), 12, 34);
        Win.add(info, Ui.value(slip.address != null ? slip.address : ""), 70, 34);
        Win.add(info, Ui.caption("控除対象扶養親族"), 380, 34);
        Win.add(info, Ui.value(slip.dependentCount + " 人 / 配偶者 " + (slip.hasSpouse ? "有" : "無")), 500, 34);

        card.add(info);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);

        var print = Ui.normalButton("印刷", 90);
        print.addActionListener(e -> print());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(print, close);
        bottom.add(flow);
        return bottom;
    }

    private void print() {
        try {
            var preview = new SlipPrintPreview(this::draw);
            preview.showDialog(this);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 1 ページを画像にする (撮影・確認用)。 */
    BufferedImage renderPage(double zoom) {
        return SlipPrintPreview.renderPage(this::draw, zoom);
    }

    private void draw(Graphics2D g, Rectangle bounds) {
        var title = SlipPrintPreview.pointFont(15f, Font.BOLD);
        var head = SlipPrintPreview.pointFont(10f, Font.BOLD);
        var body = SlipPrintPreview.pointFont(10f, Font.PLAIN);

        var y = new float[] {bounds.y};
        SlipPrintPreview.text(g, slip.targetYear + "年分  給与所得の源泉徴収票", title, bounds.x, y[0]);
        y[0] += 34;

        SlipPrintPreview.text(g, "支払を受ける者   " + slip.employeeName + "   (" + slip.employeeKana + ")", body, bounds.x, y[0]);
        y[0] += 20;
        SlipPrintPreview.text(g, "住所   " + (slip.address != null ? slip.address : ""), body, bounds.x, y[0]);
        y[0] += 20;
        SlipPrintPreview.text(g, "支払者   " + session.config().getOrDefault(Codes.CfgCompanyName, ""), body, bounds.x, y[0]);
        y[0] += 30;

        interface Line { void draw(String label, BigDecimal amount, Font font); }
        Line line = (label, amount, font) -> {
            SlipPrintPreview.text(g, label, font, bounds.x, y[0]);
            SlipPrintPreview.textRight(g, Fmt.n0(amount) + " 円", font, bounds.x, y[0], bounds.width);
            y[0] += 24;
        };

        line.draw("支払金額", slip.paymentAmount, body);
        line.draw("給与所得控除額", slip.employmentDeduction, body);
        line.draw("給与所得控除後の金額", slip.incomeAfterDeduction, body);
        line.draw("社会保険料等の金額", slip.socialInsurance, body);
        line.draw("所得控除の額の合計額", slip.deductionTotal, body);
        line.draw("課税される所得金額", slip.taxableIncome(), body);

        SlipPrintPreview.line(g, bounds.x, y[0], bounds.x + bounds.width, y[0]);
        y[0] += 6;
        line.draw("源泉徴収税額", slip.withholdingTax, head);

        y[0] += 20;
        SlipPrintPreview.text(g, "控除対象扶養親族の数 " + slip.dependentCount + " 人   控除対象配偶者 " + (slip.hasSpouse ? "有" : "無"),
                body, bounds.x, y[0]);
    }
}
