package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Container;
import java.time.LocalDate;

/**
 * 導入残高の登録を始める。
 *
 * 基準日は「使い始める日の前日」。
 * 使い始める日そのものを入れると、初日の取引と残高が二重になる。
 */
public final class OpeningCreateForm extends FormBase {
    private final Session session;

    private final TextBox title = Ui.text(360);
    private final TextBox year = Ui.text(100);
    private final DatePicker date = Ui.datePicker();
    private final TextBox remarks = Ui.text(480);

    public OpeningCreateForm(Session session) {
        this.session = session;

        setText("導入残高の登録");
        size(700, 380);
        minimumSize(660, 360);
        backColor(Ui.Surface);
        font(Ui.FontBase);
        sizable(false);

        add(buildBody());
        add(buildBottom());
        add(Ui.pageHeader("導入残高の登録",
                "基準日は使い始める日の前日にしてください。その日の朝の残高を入れることになります。"));

        var today = LocalDate.now();
        year.setText(Integer.toString(today.getYear()));
        year.alignRight();
        date.setValue(LocalDate.of(today.getYear(), today.getMonthValue(), 1).plusDays(-1));
        title.setText(today.getYear() + " 年度 導入残高");
    }

    private WPanel buildBody() {
        var body = new WPanel().dock(Dock.FILL).back(Color.WHITE).padding(16);

        var y = 16;
        add(body, Ui.caption("名称"), 16, y + 4);
        add(body, title, 120, y);
        y += 40;

        add(body, Ui.caption("年度"), 16, y + 4);
        add(body, year, 120, y);
        add(body, Ui.caption("基準日"), 280, y + 4);
        add(body, date, 340, y);
        y += 40;

        add(body, Ui.caption("備考"), 16, y + 4);
        add(body, remarks, 120, y);
        y += 44;

        add(body, Ui.label("確定できる導入残高は、1 つの年度につき 1 本だけです。", Ui.FontSub, Ui.TextSub), 120, y);

        return body;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(60).back(Ui.Surface).padding(0, 10, 0, 0);

        var ok = Ui.primaryButton("作成", 100);
        ok.addActionListener(e -> create());

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> {
            setDialogResult(DialogResult.CANCEL);
            close();
        });

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(ok, cancel);
        bottom.add(flow);

        return bottom;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /** 「作成」の処理 (テストからも呼ぶ)。 */
    public void create() {
        int y;
        try {
            y = Integer.parseInt(year.getText().strip());
        } catch (NumberFormatException ex) {
            Ui.warn(this, "年度は数字で入力してください。");
            return;
        }

        try {
            Ui.busy(this, () -> session.opening.createBatch(
                    session.currentUser(), y, date.getValue(), title.getText().strip(),
                    remarks.getText().strip().isEmpty() ? null : remarks.getText().strip()));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
        close();
    }

    /*--- テスト用 ---*/

    /** 名称・年度・基準日・備考を入れる (テスト用)。 */
    public void fill(String titleText, String yearText, LocalDate baseDate, String remark) {
        title.setText(titleText);
        year.setText(yearText);
        date.setValue(baseDate);
        remarks.setText(remark == null ? "" : remark);
    }
}
