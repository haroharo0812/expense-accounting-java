package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.GeneralRequest;
import kikan.core.models.GeneralRequestFilter;
import kikan.core.models.RequestType;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 稟議・購買・出張などの汎用申請の一覧。 */
public final class GeneralRequestListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox scope = Ui.combo(140);
    private final ComboBox type = Ui.combo(160);
    private final ComboBox status = Ui.combo(130);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final TextBox keyword = Ui.text(170);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<GeneralRequest> rows = new ArrayList<>();
    private List<RequestType> types = new ArrayList<>();

    public GeneralRequestListView(Session session) {
        super(session);
        var header = Ui.pageHeader("申請一覧 (稟議など)",
                "稟議・購買・出張・押印・休暇などの申請を確認します。種別ごとに入力項目と承認ルートが決まっています。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        add(filter, Ui.caption("対象"), x, 14); x += 40;
        scope.addItems("自分の申請", "部門の申請", "すべて");
        scope.setSelectedIndex(0);
        add(filter, scope, x, 10); x += 152;

        add(filter, Ui.caption("種別"), x, 14); x += 40;
        type.displayMember(o -> o instanceof RequestType t ? t.typeName : String.valueOf(o));
        add(filter, type, x, 10); x += 172;

        add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "下書き", "承認待ち", "差戻し", "却下", "取下げ", "承認済");
        status.setSelectedIndex(0);
        add(filter, status, x, 10); x += 142;

        add(filter, Ui.caption("申請日"), x, 14); x += 52;
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        add(filter, from, x, 10); x += 138;
        add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now());
        add(filter, to, x, 10); x += 142;

        add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("件名・本文");
        add(filter, keyword, x, 10); x += 180;

        var search = Ui.primaryButton("検索", 80);
        Win.add(filter, search, x, 9);
        search.addActionListener(e -> reloadData());

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("RequestNo", "申請番号", 130),
                Ui.col("Type", "種別", 130),
                Ui.col("RequestDate", "申請日", 90),
                Ui.col("Applicant", "申請者", 100),
                Ui.col("Dept", "部門", 100),
                Ui.col("Title", "件名", 300),
                Ui.moneyCol("Amount", "金額", 120),
                Ui.col("Status", "状態", 90),
                Ui.col("Step", "現在の承認", 120));
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) openDetail(); });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("新規申請", 110);
        newBtn.addActionListener(e -> newRequest());

        var editBtn = Ui.normalButton("編集", 90);
        editBtn.addActionListener(e -> editRequest());

        var detailBtn = Ui.normalButton("詳細表示", 100);
        detailBtn.addActionListener(e -> openDetail());

        var cancelBtn = Ui.normalButton("取下げ", 90);
        cancelBtn.addActionListener(e -> cancelRequest());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> deleteRequest());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, detailBtn, cancelBtn, deleteBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(320).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.ReqDraft;
            case 2 -> Codes.ReqPending;
            case 3 -> Codes.ReqReturned;
            case 4 -> Codes.ReqRejected;
            case 5 -> Codes.ReqCanceled;
            case 6 -> Codes.ReqApproved;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        if (type.itemCount() == 0) {
            types = session.general.listTypes(false);
            type.addItems("すべて");
            for (var t : types) type.addItems(t);
            type.setSelectedIndex(0);
        }

        var user = session.currentUser();
        var filter = new GeneralRequestFilter();
        filter.from = from.getValue();
        filter.to = to.getValue();
        filter.status = selectedStatus();
        filter.requestTypeCode = type.getSelectedItem() instanceof RequestType t ? t.requestTypeCode : null;
        filter.keyword = keyword.getText().strip();

        switch (scope.getSelectedIndex()) {
            case 0 -> filter.applicantUserId = user.userId;
            case 1 -> filter.deptCode = user.deptCode;
            default -> { }
        }

        rows = session.general.search(filter);

        grid.rows.clear();
        for (var r : rows) {
            var step = Codes.ReqPending.equals(r.status) ? "第" + r.currentStepNo + "段階" : "";
            var i = grid.rows.add(
                    r.requestNo, r.typeName != null ? r.typeName : "", Fmt.d(r.requestDate, "yyyy/MM/dd"),
                    r.applicantName != null ? r.applicantName : "", r.deptName != null ? r.deptName : "",
                    r.title, r.amount, r.statusName(), step);
            grid.rows.get(i).tag = r.requestId;

            grid.rows.get(i).cells("Status").style().foreColor = switch (r.status) {
                case Codes.ReqReturned -> Ui.Warning;
                case Codes.ReqRejected -> Ui.Danger;
                case Codes.ReqApproved -> Ui.Accent;
                default -> Ui.TextMain;
            };
        }
        grid.refresh();

        summary.setText(rows.size() + " 件   合計 " + Fmt.n0(Dec.sum(rows, r -> r.amount)) + " 円");
    }

    private GeneralRequest selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の申請を選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.requestId == id).findFirst().orElse(null);
    }

    private void newRequest() {
        run(() -> {
            var picker = new RequestTypePickerForm(session);
            if (picker.showDialog(this) != DialogResult.OK || picker.selectedType() == null) return;

            var req = newRequestOf(session, picker.selectedType());

            var f = new GeneralRequestEditForm(session, req, picker.selectedType());
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    /** 新規申請の初期値 (C# の NewRequest の中身)。 */
    static GeneralRequest newRequestOf(Session session, RequestType type) {
        var user = session.currentUser();
        var req = new GeneralRequest();
        req.requestTypeCode = type.requestTypeCode;
        req.typeName = type.typeName;
        req.applicantUserId = user.userId;
        req.applicantName = user.userName;
        req.deptCode = user.deptCode;
        req.deptName = user.deptName;
        req.requestDate = LocalDate.now();
        return req;
    }

    private void editRequest() {
        var r = selected();
        if (r == null) return;

        if (!r.isEditable()) {
            Ui.warn(this, "ステータスが「" + r.statusName() + "」の申請は編集できません。");
            return;
        }

        if (r.applicantUserId != session.currentUser().userId && !session.currentUser().isAdmin()) {
            Ui.warn(this, "他の利用者の申請は編集できません。");
            return;
        }

        run(() -> {
            var full = session.general.get(r.requestId);
            var t = session.general.getType(r.requestTypeCode);
            if (full == null || t == null) return;

            var f = new GeneralRequestEditForm(session, full, t);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void openDetail() {
        var r = selected();
        if (r == null) return;

        run(() -> {
            var f = new GeneralRequestDetailForm(session, r.requestId);
            f.showDialog(this);
            reloadData();
        });
    }

    private void cancelRequest() {
        var r = selected();
        if (r == null) return;

        var dlg = new CommentForm("申請の取下げ",
                r.requestNo + " " + r.title + "\n\n取下げの理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.general.cancel(session.currentUser(), r.requestId, dlg.comment()))) {
            Ui.info(this, "申請を取下げました。");
            reloadData();
        }
    }

    private void deleteRequest() {
        var r = selected();
        if (r == null) return;
        if (!Ui.confirm(this, r.requestNo + " " + r.title + "\n\nこの下書きを削除しますか? 元に戻せません。")) return;

        if (tryRun(() -> session.general.delete(session.currentUser(), r.requestId)))
            reloadData();
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) { Ui.warn(this, "出力する明細がありません。"); return; }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "申請一覧_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    public DataGridView grid() {
        return grid;
    }

    public String summaryText() {
        return summary.getText();
    }

    public void setScope(int index) {
        scope.setSelectedIndex(index);
    }
}
