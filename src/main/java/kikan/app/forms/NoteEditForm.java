package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Note;
import kikan.core.models.NoteApplication;
import kikan.core.models.NoteTarget;
import kikan.core.models.Partner;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Container;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 証書の登録 — 受取と振出。
 *
 * 上半分に券面の内容、下半分に消し込む請求書 / 債務を出す。
 * 消し込む額は一覧の中で直接入れる。
 * 受取と振出で聞く項目がわずかに違うだけなので、1 つの画面にしている。
 */
public final class NoteEditForm extends FormBase {
    private final Session session;
    private final String kind;
    private final boolean isReceive;

    private final ComboBox instrument = Ui.combo(180);
    private final ComboBox partner = Ui.combo(260);
    private final TextBox draftNo = Ui.text(160);
    private final DatePicker issueDate = Ui.datePicker();
    private final DatePicker dueDate = Ui.datePicker();
    private final NumericUpDown amount = Ui.money(150);
    private final TextBox drawer = Ui.text(200);
    private final TextBox bank = Ui.text(160);
    private final TextBox branch = Ui.text(140);
    private final TextBox remarks = Ui.text(520);

    private final DataGridView targets = Ui.grid();
    private final JLabel pickedTotal = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Partner> partners = new ArrayList<>();
    private List<NoteTarget> targetRows = new ArrayList<>();

    public NoteEditForm(Session session, String kind) {
        this.session = session;
        this.kind = kind;
        this.isReceive = Codes.NoteReceivable.equals(kind);

        setText(isReceive ? "受取の登録" : "振出の登録");
        sizable(false);
        clientSize(940, 620);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        buildHeader();
        buildTargets();
        buildButtons();

        /* C# の Load (表示の直前) で読み込む */
        loadLists();
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private void buildHeader() {
        var card = Ui.card("券面の内容");
        Win.bounds(card, 14, 12, 910, 190);

        int x = 14, y = 44;

        add(card, Ui.caption("種類"), x, y + 4);
        instrument.addItems("手形", "でんさい (電子記録債権)", "ファクタリング", "小切手");
        instrument.setSelectedIndex(0);
        add(card, instrument, x + 90, y);

        add(card, Ui.caption(isReceive ? "振出人 (得意先)" : "受取人 (仕入先)"), x + 300, y + 4);
        add(card, partner, x + 420, y);

        y += 38;
        add(card, Ui.caption("手形番号"), x, y + 4);
        draftNo.setPlaceholderText("券面の番号・記録番号");
        add(card, draftNo, x + 90, y);

        add(card, Ui.caption(isReceive ? "受取日" : "振出日"), x + 300, y + 4);
        issueDate.setValue(LocalDate.now());
        add(card, issueDate, x + 420, y);

        add(card, Ui.caption("支払期日"), x + 570, y + 4);
        dueDate.setValue(LocalDate.now().plusMonths(3));
        add(card, dueDate, x + 650, y);

        y += 38;
        add(card, Ui.caption("金額"), x, y + 4);
        add(card, amount, x + 90, y);

        if (isReceive) {
            add(card, Ui.caption("振出人名"), x + 300, y + 4);
            add(card, drawer, x + 420, y);

            y += 38;
            add(card, Ui.caption("支払場所"), x, y + 4);
            bank.setPlaceholderText("銀行名");
            add(card, bank, x + 90, y);
            branch.setPlaceholderText("支店名");
            add(card, branch, x + 260, y);

            add(card, Ui.caption("備考"), x + 420, y + 4);
            add(card, remarks, x + 470, y);
            Win.width(remarks, 400);
        } else {
            y += 38;
            add(card, Ui.caption("備考"), x, y + 4);
            add(card, remarks, x + 90, y);
        }

        add(card);
    }

    private void buildTargets() {
        var card = Ui.card(isReceive ? "消し込む請求書" : "消し込む債務");
        Win.bounds(card, 14, 212, 910, 340);

        targets.columns.addRange(
                Ui.col("No", "伝票番号", 150),
                Ui.col("Partner", "取引先", 190),
                Ui.col("DueDate", "期日", 100),
                Ui.moneyCol("Amount", "金額"),
                Ui.moneyCol("Outstanding", "残額"),
                Ui.moneyCol("Applied", "充当額"));

        /* 充当額だけ直接入力できるようにする */
        for (GridColumn c : targets.columns) c.readOnly = true;
        targets.columns.get("Applied").readOnly = false;
        targets.setReadOnly(false);
        // EditMode = EditOnEnter : セルを選ぶとすぐ入力できる
        targets.onCellClick(e -> {
            if (e.rowIndex >= 0 && !targets.columns.get(e.columnIndex).readOnly)
                SwingUtilities.invokeLater(targets::beginEdit);
        });

        targets.onCellEndEdit(e -> updateTotal());
        Win.dock(targets, Dock.FILL);

        card.add(targets);

        /* C# は (16, 316) に置いていて、表の 2 行目に重なっていた。
           Java 版では表の下 (登録ボタンの段の左) に置く。 */
        Win.location(pickedTotal, 16, 578);
        add(card);
        add(pickedTotal);
    }

    private void buildButtons() {
        var ok = Ui.primaryButton("登録", 110);
        Win.location(ok, 694, 570);
        ok.addActionListener(e -> save());

        var cancel = Ui.normalButton("やめる", 110);
        Win.location(cancel, 812, 570);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        add(ok);
        add(cancel);
        cancelButton(cancel);
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadLists() {
        try {
            partners = session.master.listPartners();
            partner.clearItems();
            for (var p : partners) partner.addItems(p.partnerCode + " " + p.partnerName);
            if (!partners.isEmpty()) partner.setSelectedIndex(0);

            partner.onSelectedIndexChanged(this::loadTargets);
            loadTargets();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void loadTargets() {
        try {
            var code = partner.getSelectedIndex() >= 0
                    ? partners.get(partner.getSelectedIndex()).partnerCode : null;

            targetRows = isReceive
                    ? session.notes.openInvoices(code)
                    : session.notes.openPayables(code);

            targets.rows.clear();
            for (var t : targetRows) {
                Ui.addRow(targets, t.targetNo, t.partnerName, Fmt.d(t.dueDate, "yyyy-MM-dd"),
                        t.amount, t.outstanding(), null);
            }

            updateTotal();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void updateTotal() {
        var total = Dec.sum(picked(), a -> a.appliedAmount);
        var face = amount.getValue();

        pickedTotal.setText("充当の合計 " + Fmt.n0(total) + " 円 / 券面 " + Fmt.n0(face) + " 円");
        pickedTotal.setForeground(total.compareTo(face) > 0 ? Ui.Danger : Ui.TextSub);
    }

    /** 一覧に入れた充当額を拾う。 */
    private List<NoteApplication> picked() {
        var list = new ArrayList<NoteApplication>();

        for (var i = 0; i < targets.rows.count() && i < targetRows.size(); i++) {
            var v = targets.rows.get(i).cells("Applied").getValue();
            if (v == null) continue;
            BigDecimal amt;
            try {
                amt = v instanceof BigDecimal b ? b : new BigDecimal(v.toString().strip().replace(",", ""));
            } catch (NumberFormatException ex) {
                continue;
            }
            if (amt.signum() <= 0) continue;

            var a = new NoteApplication();
            a.targetType = targetRows.get(i).targetType;
            a.targetId = targetRows.get(i).targetId;
            a.appliedAmount = amt;
            list.add(a);
        }

        return list;
    }

    /*================================================================
     * 登録
     *==============================================================*/

    /** 「登録」の処理 (テストからも呼ぶ)。 */
    public void save() {
        if (partner.getSelectedIndex() < 0) {
            Ui.warn(this, "取引先を選んでください。");
            return;
        }

        var note = new Note();
        note.noteKind = kind;
        note.instrumentType = switch (instrument.getSelectedIndex()) {
            case 1 -> Codes.InstDensai;
            case 2 -> Codes.InstFactoring;
            case 3 -> Codes.InstCheck;
            default -> Codes.InstBill;
        };
        note.partnerCode = partners.get(partner.getSelectedIndex()).partnerCode;
        note.draftNo = trim(draftNo.getText());
        note.issueDate = issueDate.getValue();
        note.dueDate = dueDate.getValue();
        note.amount = amount.getValue();
        note.drawerName = trim(drawer.getText());
        note.payerBankName = trim(bank.getText());
        note.payerBranchName = trim(branch.getText());
        note.remarks = trim(remarks.getText());

        var apps = picked();

        try {
            Ui.busy(this, () -> {
                if (isReceive) session.notes.receive(session.currentUser(), note, apps);
                else session.notes.issue(session.currentUser(), note, apps);
            });

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /*--- テスト用 ---*/

    /** 種類・取引先・券面などを入れる (テスト用)。partnerCode が一覧に無ければ何もしない。 */
    public void fill(int instrumentIndex, String partnerCode, String draft, LocalDate issue, LocalDate due,
                     BigDecimal faceAmount, String remark) {
        instrument.setSelectedIndex(instrumentIndex);
        for (int i = 0; i < partners.size(); i++) {
            if (partners.get(i).partnerCode.equals(partnerCode)) partner.setSelectedIndex(i);
        }
        draftNo.setText(draft == null ? "" : draft);
        issueDate.setValue(issue);
        dueDate.setValue(due);
        amount.setValue(faceAmount);
        remarks.setText(remark == null ? "" : remark);
        updateTotal();
    }

    /** 消し込む相手の一覧 (テスト用)。 */
    public List<NoteTarget> targetRows() {
        return targetRows;
    }

    /** 消し込む表 (テスト用)。 */
    public DataGridView targets() {
        return targets;
    }

    /** 充当額を入れる (テスト用)。 */
    public void setApplied(int row, BigDecimal value) {
        targets.rows.get(row).cells("Applied").setValue(value);
        updateTotal();
    }

    /** 充当の合計の文言 (テスト用)。 */
    public String pickedTotalText() {
        return pickedTotal.getText();
    }
}
