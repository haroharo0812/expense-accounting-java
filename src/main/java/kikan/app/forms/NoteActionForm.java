package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Note;
import kikan.core.models.NoteTarget;
import kikan.core.models.Partner;

import javax.swing.JComponent;
import java.awt.Container;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 証書に対する操作 — 決済・割引・裏書譲渡・ファクタリング・不渡・期日の延期。
 *
 * やることごとに聞く項目が違うだけで流れは同じなので、1 つの画面にまとめ、
 * 必要な入力だけを出す。
 */
public final class NoteActionForm extends FormBase {
    public enum Mode { Settle, Discount, Endorse, Factor, Dishonor, Jump }

    private final Session session;
    private final Note note;
    private final Mode mode;

    private final DatePicker eventDate = Ui.datePicker();
    private final ComboBox bank = Ui.combo(220);
    private final NumericUpDown fee = Ui.money(150);
    private final ComboBox counter = Ui.combo(260);
    private final ComboBox payable = Ui.combo(320);
    private final DatePicker newDueDate = Ui.datePicker();
    private final TextBox remarks = Ui.text(420);

    private List<Account> bankAccounts = new ArrayList<>();
    private List<Partner> partners = new ArrayList<>();
    private List<NoteTarget> payables = new ArrayList<>();

    public NoteActionForm(Session session, Note note, Mode mode) {
        this.session = session;
        this.note = note;
        this.mode = mode;

        setText(switch (mode) {
            case Settle -> "決済";
            case Discount -> "割引";
            case Endorse -> "裏書譲渡";
            case Factor -> "ファクタリング (債権譲渡)";
            case Dishonor -> "不渡";
            case Jump -> "期日の延期";
        });

        sizable(false);
        clientSize(620, 330);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        build();
        /* C# の Load (表示の直前) で読み込む */
        loadLists();
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private void build() {
        var head = Ui.card();
        Win.bounds(head, 14, 12, 590, 66);

        var title = Ui.label(
                note.noteNo + "　" + note.kindName() + note.instrumentName() + "　" +
                (note.partnerName == null ? "" : note.partnerName) + "　" + Fmt.n0(note.amount) + " 円　期日 " + Fmt.d(note.dueDate, "yyyy-MM-dd"),
                Ui.FontBold, Ui.PrimaryDark);
        Win.add(head, title, 14, 22);
        add(head);

        var card = Ui.card("入力");
        Win.bounds(card, 14, 88, 590, 190);

        int x = 14, y = 44;

        add(card, Ui.caption("日付"), x, y + 4);
        eventDate.setValue(mode == Mode.Settle ? note.dueDate : LocalDate.now());
        add(card, eventDate, x + 110, y);
        y += 36;

        if (mode == Mode.Settle || mode == Mode.Discount || mode == Mode.Factor) {
            add(card, Ui.caption("入出金の口座"), x, y + 4);
            add(card, bank, x + 110, y);
            y += 36;
        }

        if (mode == Mode.Discount || mode == Mode.Factor) {
            add(card, Ui.caption(mode == Mode.Discount ? "割引料" : "手数料"), x, y + 4);
            add(card, fee, x + 110, y);
            y += 36;
        }

        if (mode == Mode.Endorse || mode == Mode.Factor) {
            add(card, Ui.caption(mode == Mode.Endorse ? "裏書の相手先" : "譲渡先"), x, y + 4);
            add(card, counter, x + 110, y);
            y += 36;
        }

        if (mode == Mode.Endorse) {
            add(card, Ui.caption("消し込む債務"), x, y + 4);
            add(card, payable, x + 110, y);
            y += 36;
        }

        if (mode == Mode.Jump) {
            add(card, Ui.caption("新しい期日"), x, y + 4);
            newDueDate.setValue(note.dueDate.plusMonths(1));
            add(card, newDueDate, x + 110, y);
            y += 36;
        }

        add(card, Ui.caption("備考"), x, y + 4);
        add(card, remarks, x + 110, y);

        /* C# はカードの高さが 190 で固定のため、項目が 5 つになるファクタリングでは
           備考がカードの下で切れていた。Java 版では項目の数に合わせて伸ばし、ボタンと画面も下げる。 */
        int cardHeight = Math.max(190, y + 26 + 14);
        Win.height(card, cardHeight);
        int buttonY = 88 + cardHeight + 10;
        clientSize(620, buttonY + 42);

        add(card);

        var ok = Ui.primaryButton("実行", 110);
        Win.location(ok, 374, buttonY);
        ok.addActionListener(e -> execute());

        var cancel = Ui.normalButton("やめる", 110);
        Win.location(cancel, 492, buttonY);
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
            /* 入出金に使う口座 (現金・普通預金・当座預金) */
            bankAccounts = new ArrayList<>(session.master.listAccounts().stream()
                    .filter(a -> "1110".equals(a.accountCode) || "1120".equals(a.accountCode) || "1130".equals(a.accountCode))
                    .toList());

            bank.clearItems();
            for (var a : bankAccounts) bank.addItems(a.accountCode + " " + a.accountName);
            if (!bankAccounts.isEmpty()) bank.setSelectedIndex(0);

            if (mode == Mode.Endorse || mode == Mode.Factor) {
                partners = session.master.listPartners();
                counter.clearItems();
                for (var p : partners) counter.addItems(p.partnerCode + " " + p.partnerName);
                if (!partners.isEmpty()) counter.setSelectedIndex(0);

                if (mode == Mode.Endorse) {
                    counter.onSelectedIndexChanged(this::loadPayables);
                    loadPayables();
                }
            }
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void loadPayables() {
        try {
            var code = counter.getSelectedIndex() >= 0 ? partners.get(counter.getSelectedIndex()).partnerCode : null;
            payables = session.notes.openPayables(code);

            payable.clearItems();
            payable.addItems("消し込まない");
            for (var p : payables)
                payable.addItems(p.targetNo + " " + Fmt.d(p.dueDate, "yyyy-MM-dd") + " " + Fmt.n0(p.outstanding()) + "円");
            payable.setSelectedIndex(0);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*================================================================
     * 実行
     *==============================================================*/

    /** 「実行」の処理 (テストからも呼ぶ)。 */
    public void execute() {
        var bankCode = bank.getSelectedIndex() >= 0 ? bankAccounts.get(bank.getSelectedIndex()).accountCode : null;
        var counterCode = counter.getSelectedIndex() >= 0 && !partners.isEmpty()
                ? partners.get(counter.getSelectedIndex()).partnerCode : null;
        Integer payableId = mode == Mode.Endorse && payable.getSelectedIndex() > 0
                ? Integer.valueOf(payables.get(payable.getSelectedIndex() - 1).targetId)
                : null;
        var remark = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();
        var user = session.currentUser();
        var date = eventDate.getValue();

        try {
            Ui.busy(this, () -> {
                switch (mode) {
                    case Settle -> session.notes.settle(user, note.noteId, date, bankCode, remark);
                    case Discount -> session.notes.discount(user, note.noteId, date, bankCode, fee.getValue(), remark);
                    case Endorse -> session.notes.endorse(user, note.noteId, date, counterCode != null ? counterCode : "", payableId, remark);
                    case Factor -> session.notes.factor(user, note.noteId, date, bankCode, fee.getValue(), counterCode, remark);
                    case Dishonor -> session.notes.dishonor(user, note.noteId, date, remark);
                    case Jump -> session.notes.jump(user, note.noteId, date, newDueDate.getValue(), remark);
                }
            });

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    /** 日付・手数料・相手先・期日を入れる (テスト用)。null の項目は変えない。 */
    public void fill(LocalDate date, BigDecimal feeAmount, String counterPartnerCode, LocalDate newDue, String remark) {
        if (date != null) eventDate.setValue(date);
        if (feeAmount != null) fee.setValue(feeAmount);
        if (counterPartnerCode != null) {
            for (int i = 0; i < partners.size(); i++)
                if (partners.get(i).partnerCode.equals(counterPartnerCode)) counter.setSelectedIndex(i);
        }
        if (newDue != null) newDueDate.setValue(newDue);
        if (remark != null) remarks.setText(remark);
    }

    /** 選んでいる入出金の口座 (テスト用)。 */
    public String selectedBank() {
        return bank.getSelectedIndex() >= 0 ? bankAccounts.get(bank.getSelectedIndex()).accountCode : null;
    }
}
