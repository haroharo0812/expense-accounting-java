package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.printing.ReportOutput;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Note;
import kikan.core.models.NoteFilter;
import kikan.core.models.Partner;
import kikan.core.models.ReportCatalog;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 手形・債権管理。
 *
 * 受取手形・支払手形・でんさい・ファクタリングを 1 枚ずつ管理する。
 * 上に一覧、下に選んだ 1 枚の動き (履歴) と、行える操作を出す。
 *
 * 操作は状態によって変わる。保有中のものだけが動かせて、
 * 決済・裏書・割引が済んだものは記録を見るだけになる。
 */
public final class NoteView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView events = Ui.grid();

    private final ComboBox kind = Ui.combo(110);
    private final ComboBox instrument = Ui.combo(140);
    private final ComboBox status = Ui.combo(110);
    private final ComboBox partner = Ui.combo(200);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final JCheckBox openOnly = new JCheckBox("保有中だけ", true);
    private final TextBox keyword = Ui.text(160);

    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel detailHead = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private final JButton receive = Ui.primaryButton("受取を登録", 96);
    private final JButton issue = Ui.normalButton("振出を登録", 96);
    private final JButton settle = Ui.primaryButton("決済", 72);
    private final JButton discount = Ui.normalButton("割引", 72);
    private final JButton endorse = Ui.normalButton("裏書譲渡", 86);
    private final JButton factor = Ui.normalButton("ファクタリング", 104);
    private final JButton dishonor = Ui.dangerButton("不渡", 64);
    private final JButton jump = Ui.normalButton("期日の延期", 92);
    private final JButton cancel = Ui.dangerButton("取り消し", 84);

    private List<Note> rows = new ArrayList<>();
    private final WPanel bottom;
    private Note current;
    private List<Partner> partners = new ArrayList<>();

    public NoteView(Session session) {
        super(session);
        openOnly.setFont(Ui.FontBase);
        openOnly.setOpaque(false);

        var header = Ui.pageHeader("手形・債権管理",
                "受取手形・支払手形・でんさい・ファクタリングを 1 枚ずつ管理します。期日までの動きはすべて記録に残ります。");

        /*--- 検索条件 ---*/
        var filter = filterPanel();

        /*--- 一覧 ---*/
        grid.columns.addRange(
                Ui.col("NoteNo", "番号", 130),
                Ui.col("Kind", "区分", 50),
                Ui.col("Instrument", "種類", 100),
                Ui.col("Partner", "取引先", 170),
                Ui.col("DraftNo", "手形番号", 110),
                Ui.col("IssueDate", "振出日", 90),
                Ui.col("DueDate", "期日", 90),
                Ui.moneyCol("Amount", "金額"),
                Ui.col("Status", "状態", 80),
                Ui.col("JournalNo", "発生仕訳", 130));

        grid.onSelectionChanged(this::loadDetail);

        /*--- 履歴 ---*/
        events.columns.addRange(
                Ui.col("EventDate", "日付", 90),
                Ui.col("EventType", "できごと", 100),
                Ui.moneyCol("Amount", "金額"),
                Ui.moneyCol("Fee", "手数料", 90),
                Ui.col("Counter", "相手先", 150),
                Ui.col("Bank", "口座", 110),
                Ui.col("JournalNo", "仕訳", 130),
                Ui.col("Remarks", "備考", 220));

        /*--- 操作 ---*/
        var actions = actionPanel();

        var top = Ui.card();
        top.dock(Dock.FILL);
        top.add(grid);
        Win.dock(grid, Dock.FILL);

        bottom = Ui.card("この証書の動き");
        bottom.dock(Dock.BOTTOM);
        bottom.height(210);
        bottom.add(events);
        Win.dock(events, Dock.FILL);

        /* Dock=Fill は最初に足す。あとから足す Top/Bottom に隠されるため */
        add(top);
        add(bottom);
        add(outputBar(grid, ReportCatalog.NoteList,
                () -> "手形・債権一覧",
                () -> Fmt.d(from.getValue(), "yyyy/MM/dd") + " 〜 " + Fmt.d(to.getValue(), "yyyy/MM/dd")
                        + "　" + kind.getText() + "　" + instrument.getText() + "　" + status.getText()));
        add(actions);
        add(filter);
        add(header);

        wireActions();
    }

    /** 高さに合わせて、下の「この証書の動き」を 150〜210 の間で縮める (C# は 210 で固定)。 */
    @Override
    public void doLayout() {
        if (bottom != null) {
            int h = Math.clamp((getHeight() - 300) / 2, 150, 210);
            if (Win.heightOf(bottom) != h) Win.height(bottom, h);
        }
        super.doLayout();
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private WPanel filterPanel() {
        /* C# は 1 段に並べていて、幅が 1460 ほど要り「検索」ボタンが右端からはみ出していた。
           Java 版では 2 段に分け、メイン画面が最小 (中の幅 約 890) でも収まるようにする。 */
        var p = new WPanel().dock(Dock.TOP).height(98).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(p, Ui.caption("区分"), x, 14); x += 36;
        kind.addItems("すべて", "受取", "支払");
        kind.setSelectedIndex(0);
        Win.add(p, kind, x, 10); x += 120;

        Win.add(p, Ui.caption("種類"), x, 14); x += 36;
        instrument.addItems("すべて", "手形", "でんさい", "ファクタリング", "小切手");
        instrument.setSelectedIndex(0);
        Win.add(p, instrument, x, 10); x += 150;

        Win.add(p, Ui.caption("状態"), x, 14); x += 36;
        status.addItems("すべて", "保有", "裏書譲渡", "割引", "譲渡", "決済済", "不渡", "取消");
        status.setSelectedIndex(0);
        Win.add(p, status, x, 10); x += 120;

        Win.add(p, Ui.caption("取引先"), x, 14); x += 50;
        Win.add(p, partner, x, 10);

        /*--- 2 段目 ---*/
        x = 14;
        Win.add(p, Ui.caption("期日"), x, 50); x += 36;
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        Win.add(p, from, x, 46); x += 138;
        Win.add(p, Ui.value("〜"), x, 50); x += 22;
        to.setValue(LocalDate.now().plusYears(1));
        Win.add(p, to, x, 46); x += 142;

        Win.add(p, openOnly, x, 51); x += 100;

        keyword.setPlaceholderText("番号・振出人");
        Win.add(p, keyword, x, 46); x += 170;

        var search = Ui.primaryButton("検索", 80);
        Win.location(search, x, 45);
        search.addActionListener(e -> reloadData());
        p.add(search);

        return p;
    }

    private WPanel actionPanel() {
        /* C# はボタンの右に件数と金額を並べていたが、最小幅では収まらないので
           Java 版ではボタンを少し詰め、件数と金額は 2 段目に出す。 */
        var p = new WPanel().dock(Dock.TOP).height(72).back(Ui.Surface).padding(12, 7, 12, 7);

        var x = 14;
        for (var b : new JButton[] {
            receive, issue, settle, discount, endorse, factor, jump, dishonor, cancel,
        }) {
            Win.location(b, x, 7);
            p.add(b);
            x += Win.widthOf(b) + 6;
        }

        Win.location(summary, 16, 46);
        p.add(summary);

        Win.location(detailHead, 14, 26);
        return p;
    }

    /** Excel 出力・印刷・レイアウトのボタンを置く 1 段。 */
    private WPanel outputBar(DataGridView grid, String reportKey, Supplier<String> title, Supplier<String> note) {
        var p = new WPanel().dock(Dock.BOTTOM).height(46).back(Ui.Surface).padding(0, 8, 0, 0);

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll((JComponent[]) ReportOutput.buttons(this, session, grid, reportKey, title, note));

        p.add(flow);
        return p;
    }

    private void wireActions() {
        receive.addActionListener(e -> openNew(Codes.NoteReceivable));
        issue.addActionListener(e -> openNew(Codes.NotePayable));

        settle.addActionListener(e -> openAction(NoteActionForm.Mode.Settle));
        discount.addActionListener(e -> openAction(NoteActionForm.Mode.Discount));
        endorse.addActionListener(e -> openAction(NoteActionForm.Mode.Endorse));
        factor.addActionListener(e -> openAction(NoteActionForm.Mode.Factor));
        dishonor.addActionListener(e -> openAction(NoteActionForm.Mode.Dishonor));
        jump.addActionListener(e -> openAction(NoteActionForm.Mode.Jump));

        cancel.addActionListener(e -> cancelCurrent());
    }

    /** 「取り消し」の処理 (テストからも呼ぶ)。 */
    public void cancelCurrent() {
        if (current == null) return;
        if (!Ui.confirm(this,
                current.noteNo + " を取り消します。\n\n" +
                "発生の仕訳は赤伝で戻り、消し込みも元に戻ります。よろしいですか。",
                "証書の取り消し")) return;

        var id = current.noteId;
        if (tryRun(() -> session.notes.cancel(session.currentUser(), id, null)))
            reloadData();
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        run(() -> {
            if (partners.isEmpty()) {
                partners = session.master.listPartners();
                partner.clearItems();
                partner.addItems("すべて");
                for (var p : partners) partner.addItems(p.partnerCode + " " + p.partnerName);
                partner.setSelectedIndex(0);
            }

            var f = new NoteFilter();
            f.noteKind = switch (kind.getSelectedIndex()) {
                case 1 -> Codes.NoteReceivable;
                case 2 -> Codes.NotePayable;
                default -> null;
            };
            f.instrumentType = switch (instrument.getSelectedIndex()) {
                case 1 -> Codes.InstBill;
                case 2 -> Codes.InstDensai;
                case 3 -> Codes.InstFactoring;
                case 4 -> Codes.InstCheck;
                default -> null;
            };
            f.status = switch (status.getSelectedIndex()) {
                case 1 -> Codes.NoteHeld;
                case 2 -> Codes.NoteEndorsed;
                case 3 -> Codes.NoteDiscounted;
                case 4 -> Codes.NoteFactored;
                case 5 -> Codes.NoteSettled;
                case 6 -> Codes.NoteDishonored;
                case 7 -> Codes.NoteCanceled;
                default -> null;
            };
            f.partnerCode = partner.getSelectedIndex() > 0
                    ? partners.get(partner.getSelectedIndex() - 1).partnerCode : null;
            f.dueFrom = from.getValue();
            f.dueTo = to.getValue();
            f.keyword = keyword.getText() == null || keyword.getText().isBlank() ? null : keyword.getText().strip();
            f.openOnly = openOnly.isSelected();
            rows = session.notes.search(f);
        });

        grid.rows.clear();
        for (var n : rows) {
            var i = Ui.addRow(grid,
                    n.noteNo, n.kindName(), n.instrumentName(), n.partnerName, n.draftNo,
                    Fmt.d(n.issueDate, "yyyy-MM-dd"), Fmt.d(n.dueDate, "yyyy-MM-dd"),
                    n.amount, n.statusName(), n.journalNo);

            /* 期日が過ぎているものは目に付くようにする */
            if (n.isOverdue()) grid.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }

        var held = rows.stream().filter(Note::isOpen).toList();
        var inAmount = Dec.sum(held.stream().filter(Note::isReceivable).toList(), r -> r.amount);
        var outAmount = Dec.sum(held.stream().filter(r -> !r.isReceivable()).toList(), r -> r.amount);
        summary.setText(rows.size() + " 枚 (保有 " + held.size() + " 枚)   " +
                "受取 " + Fmt.n0(inAmount) + " 円 / 支払 " + Fmt.n0(outAmount) + " 円 / 差引 " + Fmt.n0(inAmount.subtract(outAmount)) + " 円");

        loadDetail();
    }

    private void loadDetail() {
        var row = grid.getCurrentRow();
        current = row != null && row.index() >= 0 && row.index() < rows.size() ? rows.get(row.index()) : null;

        events.rows.clear();

        if (current != null) {
            run(() -> {
                var n = session.notes.get(current.noteId);
                if (n != null) current = n;
            });

            for (var e : current.events) {
                Ui.addRow(events,
                        Fmt.d(e.eventDate, "yyyy-MM-dd"), e.eventTypeName(), e.amount, e.feeAmount,
                        e.counterPartnerName, e.bankAccountName, e.journalNo, e.remarks);
            }
        }

        updateButtons();
    }

    /** 状態に応じて、できる操作だけを押せるようにする。 */
    private void updateButtons() {
        var open = current != null && current.isOpen();
        var receivable = open && current.isReceivable();

        settle.setEnabled(open);
        jump.setEnabled(open);
        cancel.setEnabled(open);
        discount.setEnabled(receivable);
        endorse.setEnabled(receivable);
        factor.setEnabled(receivable);
        dishonor.setEnabled(receivable);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void openNew(String kind) {
        var f = new NoteEditForm(session, kind);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void openAction(NoteActionForm.Mode mode) {
        if (current == null) return;

        var f = new NoteActionForm(session, current, mode);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    /*--- テスト用 ---*/

    /** 一覧の行 (テスト用)。 */
    public List<Note> rows() {
        return rows;
    }

    /** 選んでいる証書 (テスト用)。 */
    public Note current() {
        return current;
    }

    /** 一覧の表 (テスト用)。 */
    public DataGridView grid() {
        return grid;
    }

    /** 履歴の表 (テスト用)。 */
    public DataGridView events() {
        return events;
    }

    /** 「保有中だけ」 (テスト用)。 */
    public JCheckBox openOnlyBox() {
        return openOnly;
    }

    /** 集計の文言 (テスト用)。 */
    public String summaryText() {
        return summary.getText();
    }

    /** 操作ボタンが押せるか (テスト用)。順に 決済・割引・裏書・ファクタリング・不渡・延期・取消。 */
    public boolean[] actionEnabled() {
        return new boolean[] {
            settle.isEnabled(), discount.isEnabled(), endorse.isEnabled(), factor.isEnabled(),
            dishonor.isEnabled(), jump.isEnabled(), cancel.isEnabled(),
        };
    }
}
