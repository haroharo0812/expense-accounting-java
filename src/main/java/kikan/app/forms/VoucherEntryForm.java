package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.CodeItem;
import kikan.app.controls.CodePickerBox;
import kikan.app.win.CellStyle;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.TaxCodes;
import kikan.core.services.VoucherTaxResult;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.KeyboardFocusManager;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 紙の振替伝票と同じ形式の仕訳入力画面。
 *
 * 1行に「借方科目・借方金額・摘要・貸方金額・貸方科目」を並べ、
 * 借方だけ / 貸方だけの行も入力できるため、複合仕訳 (多対多) をそのまま起票できる。
 */
public final class VoucherEntryForm extends FormBase {
    private static final int RowHeight = 26;
    private static final int RowGap = 3;
    private static final int InitialRows = 6;
    private static final int MaxRows = 40;

    /** 列の位置と幅 (ヘッダと行で共有する)。 */
    private record Col(String caption, int x, int width, CellStyle.Align align) { }

    private static final Col[] Columns = {
        new Col("借方科目",   0,    186, CellStyle.Align.LEFT),
        new Col("部門",       188,  120, CellStyle.Align.LEFT),
        new Col("取引先",     310,  130, CellStyle.Align.LEFT),
        new Col("税区分",     442,  125, CellStyle.Align.LEFT),
        new Col("借方金額",   569,  114, CellStyle.Align.RIGHT),
        new Col("摘　　要",   685,  216, CellStyle.Align.CENTER),
        new Col("貸方金額",   903,  114, CellStyle.Align.RIGHT),
        new Col("税区分",     1019, 125, CellStyle.Align.LEFT),
        new Col("取引先",     1146, 130, CellStyle.Align.LEFT),
        new Col("部門",       1278, 120, CellStyle.Align.LEFT),
        new Col("貸方科目",   1400, 186, CellStyle.Align.LEFT),
    };
    private static final int SheetWidth = 1588;

    private final Session session;
    private final Journal journal;
    private final boolean readOnly;
    /** 開いた時点の消費税の計算方法 (伝票単位で保存された明細の税額には調整額が含まれている)。 */
    private final String loadedTaxCalcMode;

    private final List<CodeItem> accounts;
    private final List<CodeItem> departments;
    private final List<CodeItem> partners;
    private final List<CodeItem> taxes;
    /** 税区分ごとの税率 (明細の消費税額を求めるため。大文字小文字を区別しない)。 */
    private final java.util.Map<String, BigDecimal> taxRates = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private final JLabel journalNo = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel statusLabel = Ui.label("", Ui.FontBold, Ui.TextMain);
    private final DatePicker date = Ui.datePicker(130);
    private final ComboBox type = Ui.combo(140);
    private final TextBox description = Ui.text(430);
    private final JLabel periodInfo = Ui.label("", Ui.FontSub, Ui.TextSub);
    private final JLabel taxInfo = Ui.label("", Ui.FontSub, Ui.Warning);

    /** 伝票本体 (C# の Panel { Dock = Fill, AutoScroll = true, Padding = (16, 8, 16, 8) })。 */
    private final WPanel sheet = new WPanel() {
        @Override
        public Dimension getPreferredSize() {
            // AutoScroll : 中の伝票の右下 + 余白までをスクロールできる大きさ
            var s = Win.sizeOf(rowHost);
            var p = Win.locationOf(rowHost);
            return new Dimension(p.x + s.width + 16, p.y + s.height + 8);
        }
    };
    private final JScrollPane sheetScroll = new JScrollPane(sheet);
    private final WPanel rowHost = new WPanel().back(Color.WHITE);

    private final JLabel totalDebit = Ui.label("", Ui.FontNumber, Ui.PrimaryDark);
    private final JLabel totalCredit = Ui.label("", Ui.FontNumber, Ui.PrimaryDark);
    private final JLabel diff = Ui.label("", Ui.FontBold, Ui.TextMain);

    private final List<VoucherRow> rows = new ArrayList<>();

    public VoucherEntryForm(Session session, Journal journal, boolean readOnly) {
        this.session = session;
        this.journal = journal;
        this.readOnly = readOnly;
        this.loadedTaxCalcMode = journal.taxCalcMode;

        totalDebit.setHorizontalAlignment(SwingConstants.RIGHT);
        totalCredit.setHorizontalAlignment(SwingConstants.RIGHT);
        diff.setHorizontalAlignment(SwingConstants.CENTER);

        accounts = new ArrayList<>(session.master.listAccounts(true, true).stream()
                .filter(a -> !a.isControl).map(CodeItem::from).toList());
        departments = new ArrayList<>(session.master.listDepartments(true, true).stream().map(CodeItem::from).toList());
        partners = new ArrayList<>(session.master.listPartners().stream().map(CodeItem::from).toList());
        var taxClasses = session.master.listTaxClasses();
        taxes = new ArrayList<>(taxClasses.stream().map(CodeItem::from).toList());
        for (var t : taxClasses) taxRates.put(t.taxCode, t.taxRate);

        setText(journal.journalId == 0 ? "振替伝票 - 新規" : "振替伝票 - " + journal.journalNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        minimumSize(1100, 640);
        clientSize(1660, 780);
        padding(14, 10, 14, 10);

        buildLayout();
        loadJournal();

        // KeyPreview : Ctrl+Enter で保存、F2 で行追加
        onKey(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK), () -> {
            if (readOnly) return;
            save(false);
        });
        onKey(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), () -> {
            if (readOnly) return;
            addRow();
        });
    }

    /*================================================================
     * レイアウト
     *==============================================================*/

    private void buildLayout() {
        var header = Ui.pageHeader("振替伝票",
                readOnly
                        ? "転記済み・取消済みの伝票は変更できません。"
                        : "1行に借方と貸方を並べて入力します。借方だけ・貸方だけの行も使えるので、複合仕訳もそのまま起票できます。");

        /*--- 伝票ヘッダ ---*/
        var top = new WPanel().dock(Dock.TOP).height(84).back(Color.WHITE).padding(14, 10, 14, 8).border(Ui.Border);

        var y = 12;
        Win.add(top, Ui.caption("伝票番号"), 14, y + 3);
        Win.add(top, journalNo, 86, y + 3);
        Win.add(top, Ui.caption("状態"), 260, y + 3);
        Win.add(top, statusLabel, 306, y + 3);
        Win.add(top, Ui.caption("計上日"), 400, y + 3);
        Win.add(top, date, 456, y);
        Win.add(top, Ui.caption("種別"), 604, y + 3);
        Win.add(top, type, 646, y);
        Win.add(top, periodInfo, 800, y + 3);
        Win.add(top, taxInfo, 800, y + 21);
        y += 34;

        Win.add(top, Ui.caption("伝票摘要"), 14, y + 3);
        Win.add(top, description, 86, y);

        /*--- 伝票本体 ---*/
        sheet.setBackground(Color.WHITE);
        Win.add(sheet, rowHost, 16, 8);
        Win.dock(sheetScroll, Dock.FILL);
        sheetScroll.setBorder(BorderFactory.createEmptyBorder());
        sheetScroll.getViewport().setBackground(Color.WHITE);
        sheetScroll.getVerticalScrollBar().setUnitIncrement(RowHeight + RowGap);
        sheetScroll.getHorizontalScrollBar().setUnitIncrement(40);

        /*--- 操作 ---*/
        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 12, 0, 0);

        var addRowBtn = Ui.normalButton("行追加 (F2)", 110);
        addRowBtn.addActionListener(e -> addRow());

        var clearRow = Ui.normalButton("行クリア", 90);
        clearRow.addActionListener(e -> clearFocusedRow());

        var balance = Ui.normalButton("差額を入れる", 120);
        balance.addActionListener(e -> fillDifference());

        var voucherTax = Ui.normalButton("消費税を伝票単位で計算", 190);
        voucherTax.addActionListener(e -> toggleVoucherTax());

        var save = Ui.primaryButton("保存 (Ctrl+Enter)", 150);
        save.addActionListener(e -> save(false));

        var savePost = Ui.primaryButton("保存して転記", 130);
        savePost.addActionListener(e -> save(true));

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        if (readOnly) flow.add(close);
        else flow.addAll(addRowBtn, clearRow, balance, voucherTax, save, savePost, close);
        bottom.add(flow);

        add(sheetScroll);
        add(bottom);
        add(top);
        add(header);

        date.onValueChanged(this::updatePeriodInfo);
        date.setEnabled(!readOnly);
        description.setReadOnly(readOnly);
    }

    /** 伝票の枠 (見出し行・合計行) を描く。 */
    private void buildSheetFrame() {
        rowHost.removeAll();

        var head = new WPanel().back(Ui.PrimaryLight);
        Win.bounds(head, 0, 0, SheetWidth, RowHeight);
        head.onPaint((p, g) -> drawCellBorders(p, g, Ui.Primary));

        for (var c : Columns) {
            var l = Ui.label(c.caption(), Ui.FontBold, Ui.PrimaryDark);
            l.setHorizontalAlignment(alignOf(c.align()));
            // 隣の見出しと文字がくっつかないよう左右に 3px 空ける (「貸方金額」と「税区分」など)
            l.setBorder(BorderFactory.createEmptyBorder(0, 3, 0, 3));
            Win.bounds(l, c.x(), 0, c.width(), RowHeight);
            head.add(l);
        }
        rowHost.add(head);
    }

    private static int alignOf(CellStyle.Align a) {
        return switch (a) {
            case RIGHT -> SwingConstants.RIGHT;
            case CENTER -> SwingConstants.CENTER;
            default -> SwingConstants.LEFT;
        };
    }

    private static void drawCellBorders(WPanel panel, Graphics2D g, Color color) {
        g.setColor(color);
        g.drawRect(0, 0, panel.getWidth() - 1, panel.getHeight() - 1);
        for (var c : Columns) {
            if (c.x() == 0) continue;
            g.drawLine(c.x() - 1, 0, c.x() - 1, panel.getHeight());
        }
        var last = Columns[Columns.length - 1];
        g.drawLine(last.x() + last.width(), 0, last.x() + last.width(), panel.getHeight());
    }

    private void relayoutRows() {
        var top = RowHeight + RowGap;
        for (var row : rows) {
            Win.location(row.panel, 0, top);
            top += RowHeight + RowGap;
        }

        /*--- 合計行 ---*/
        var totalTop = top + 4;
        Win.size(rowHost, SheetWidth, totalTop + RowHeight + 8);

        if (totalRow.getParent() == rowHost) rowHost.remove(totalRow);
        Win.location(totalRow, 0, totalTop);
        rowHost.add(totalRow);

        rowHost.revalidate();
        sheet.revalidate();
        sheet.repaint();
    }

    private final WPanel totalRow = new WPanel().back(new Color(245, 248, 252));

    private void buildTotalRow() {
        totalRow.removeAll();
        Win.size(totalRow, SheetWidth, RowHeight);
        totalRow.onPaint((p, g) -> drawCellBorders(p, g, Ui.Primary));

        var label = Ui.label("合　計", Ui.FontBold, Ui.PrimaryDark);
        label.setHorizontalAlignment(SwingConstants.RIGHT);
        label.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
        Win.bounds(label, Columns[0].x(), 0, Columns[3].x() + Columns[3].width() - 2, RowHeight);
        totalRow.add(label);

        Win.bounds(totalDebit, Columns[4].x(), 0, Columns[4].width() - 4, RowHeight);
        Win.bounds(totalCredit, Columns[6].x(), 0, Columns[6].width() - 4, RowHeight);
        Win.bounds(diff, Columns[5].x(), 0, Columns[5].width(), RowHeight);

        totalRow.add(totalDebit);
        totalRow.add(totalCredit);
        totalRow.add(diff);
    }

    /*================================================================
     * 行
     *==============================================================*/

    /** 伝票の 1 行。 */
    public static final class VoucherRow {
        final WPanel panel = new WPanel().back(Color.WHITE);

        final CodePickerBox debitAccount = new CodePickerBox();
        final CodePickerBox debitDept = new CodePickerBox();
        final CodePickerBox debitPartner = new CodePickerBox();
        final CodePickerBox debitTax = new CodePickerBox();
        final TextBox debitAmount = amountBox();

        final TextBox description = plainBox(Ui.FontBase);

        final TextBox creditAmount = amountBox();

        /*--- 読み込んだ仕訳の消費税額 (科目・税区分・金額が変わらなければそのまま使う) ---*/
        String debitTaxKey;
        BigDecimal debitTaxAmount;
        String creditTaxKey;
        BigDecimal creditTaxAmount;
        final CodePickerBox creditTax = new CodePickerBox();
        final CodePickerBox creditPartner = new CodePickerBox();
        final CodePickerBox creditDept = new CodePickerBox();
        final CodePickerBox creditAccount = new CodePickerBox();

        VoucherRow() {
            Win.size(panel, SheetWidth, RowHeight);
        }

        private static TextBox plainBox(java.awt.Font font) {
            var t = new TextBox();
            t.setBorder(BorderFactory.createEmptyBorder());
            t.setFont(font);
            return t;
        }

        private static TextBox amountBox() {
            var t = plainBox(Ui.FontNumber);
            t.setHorizontalAlignment(SwingConstants.RIGHT);
            return t;
        }

        List<CodePickerBox> pickers() {
            return List.of(debitAccount, debitDept, debitPartner, debitTax,
                    creditTax, creditPartner, creditDept, creditAccount);
        }

        /*--- テスト・他の画面から操作するため ---*/
        public CodePickerBox debitAccount() { return debitAccount; }
        public CodePickerBox debitDept() { return debitDept; }
        public CodePickerBox debitPartner() { return debitPartner; }
        public CodePickerBox debitTax() { return debitTax; }
        public TextBox debitAmount() { return debitAmount; }
        public TextBox description() { return description; }
        public TextBox creditAmount() { return creditAmount; }
        public CodePickerBox creditTax() { return creditTax; }
        public CodePickerBox creditPartner() { return creditPartner; }
        public CodePickerBox creditDept() { return creditDept; }
        public CodePickerBox creditAccount() { return creditAccount; }
    }

    /** 行を足す (F2 / 「行追加」)。 */
    public VoucherRow addRow() {
        return addRow(true);
    }

    private VoucherRow addRow(boolean relayout) {
        if (rows.size() >= MaxRows) {
            Ui.warn(this, "1伝票あたりの行数は " + MaxRows + " 行までです。");
            return rows.get(rows.size() - 1);
        }

        var row = new VoucherRow();
        var p = row.panel;
        p.onPaint((panel, g) -> drawCellBorders(panel, g, Ui.Border));

        row.debitAccount.setSource(accounts);
        row.debitDept.setSource(departments);
        row.debitPartner.setSource(partners);
        row.debitTax.setSource(taxes);
        row.creditAccount.setSource(accounts);
        row.creditDept.setSource(departments);
        row.creditPartner.setSource(partners);
        row.creditTax.setSource(taxes);

        row.debitDept.selectByCode(Codes.DeptCommon);
        row.creditDept.selectByCode(Codes.DeptCommon);

        place(p, row.debitAccount, 0);
        place(p, row.debitDept, 1);
        place(p, row.debitPartner, 2);
        place(p, row.debitTax, 3);
        placeText(p, row.debitAmount, 4);
        placeText(p, row.description, 5);
        placeText(p, row.creditAmount, 6);
        place(p, row.creditTax, 7);
        place(p, row.creditPartner, 8);
        place(p, row.creditDept, 9);
        place(p, row.creditAccount, 10);

        for (var t : new TextBox[] {row.debitAmount, row.creditAmount}) {
            t.onTextChanged(this::updateTotals);
            t.addFocusListener(new FocusAdapter() {
                @Override
                public void focusLost(FocusEvent e) {
                    formatAmount(t);
                    updateTotals();
                }

                @Override
                public void focusGained(FocusEvent e) {
                    t.setText(t.getText().replace(",", ""));
                    t.selectAll();
                }
            });
            t.addKeyListener(new KeyAdapter() {
                @Override
                public void keyTyped(KeyEvent e) {
                    char c = e.getKeyChar();
                    if (!Character.isISOControl(c) && !(c >= '0' && c <= '9')) e.consume();
                }
            });
        }

        // 科目を選ぶと既定の税区分を補完する
        row.debitAccount.onSelectionChanged(() -> applyDefaultTax(row.debitAccount, row.debitTax));
        row.creditAccount.onSelectionChanged(() -> applyDefaultTax(row.creditAccount, row.creditTax));

        if (readOnly) {
            for (var c : p.getComponents()) c.setEnabled(false);
        }

        rows.add(row);
        rowHost.add(p);
        if (relayout) relayoutRows();
        return row;
    }

    private static void place(WPanel p, JComponent c, int col) {
        var cc = Columns[col];
        Win.bounds(c, cc.x(), 0, cc.width() - 2, RowHeight);
        p.add(c);
    }

    private static void placeText(WPanel p, TextBox t, int col) {
        var cc = Columns[col];
        int h = t.getFontMetrics(t.getFont()).getHeight() + 1;
        Win.bounds(t, cc.x() + 4, (RowHeight - h) / 2, cc.width() - 10, h);
        p.add(t);
    }

    /** 費用・収益科目を選んだときに、費目マスタの既定税区分をヒントとして補完する。 */
    private void applyDefaultTax(CodePickerBox account, CodePickerBox tax) {
        if (tax.selectedCode() != null) return;
        if (account.selectedCode() == null) return;

        var acc = session.master.getAccount(account.selectedCode());
        if (acc == null) return;

        String code = switch (acc.accountType) {
            case Codes.TypeExpense -> "T10";
            case Codes.TypeRevenue -> "T10S";
            default -> null;
        };
        if (code != null) tax.selectByCode(code);
    }

    /** 「行クリア」: フォーカスのある行 (無ければ最後の行) を空にする。 */
    public void clearFocusedRow() {
        var focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        var row = rows.stream().filter(r -> focus != null && SwingUtilities.isDescendingFrom(focus, r.panel)).findFirst()
                .orElse(rows.isEmpty() ? null : rows.get(rows.size() - 1));
        if (row == null) return;

        for (var picker : row.pickers()) picker.clear();
        row.debitDept.selectByCode(Codes.DeptCommon);
        row.creditDept.selectByCode(Codes.DeptCommon);
        row.debitAmount.setText("");
        row.creditAmount.setText("");
        row.description.setText("");
        updateTotals();
    }

    /** 貸借の差額を、金額が空いている側の先頭行に入れる (「差額を入れる」)。 */
    public void fillDifference() {
        var s = sum();
        var d = s[0].subtract(s[1]);
        if (d.signum() == 0) {
            Ui.info(this, "貸借は一致しています。");
            return;
        }

        if (d.signum() > 0) {
            var target = rows.stream().filter(r -> r.creditAccount.selectedCode() != null && parseAmount(r.creditAmount.getText()).signum() == 0)
                    .findFirst().orElse(null);
            if (target == null) {
                Ui.warn(this, "差額を入れる貸方の行がありません。貸方科目を入力してください。");
                return;
            }
            target.creditAmount.setText(Fmt.n0(d.longValue()));
        } else {
            var target = rows.stream().filter(r -> r.debitAccount.selectedCode() != null && parseAmount(r.debitAmount.getText()).signum() == 0)
                    .findFirst().orElse(null);
            if (target == null) {
                Ui.warn(this, "差額を入れる借方の行がありません。借方科目を入力してください。");
                return;
            }
            target.debitAmount.setText(Fmt.n0(d.negate().longValue()));
        }
        updateTotals();
    }

    /*================================================================
     * 集計
     *==============================================================*/

    private static BigDecimal parseAmount(String text) {
        var s = (text == null ? "" : text).replace(",", "").strip();
        if (s.isEmpty()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    private static void formatAmount(TextBox t) {
        var v = parseAmount(t.getText());
        var text = v.signum() == 0 ? "" : Fmt.n0(v.longValue());
        if (!text.equals(t.getText())) t.setText(text);
    }

    /** [借方合計, 貸方合計]。 */
    private BigDecimal[] sum() {
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
        for (var r : rows) {
            dr = dr.add(parseAmount(r.debitAmount.getText()));
            cr = cr.add(parseAmount(r.creditAmount.getText()));
        }
        return new BigDecimal[] {dr, cr};
    }

    /**
     * 消費税の端数処理を、明細単位と伝票単位で切り替える。
     *
     * 取引先の請求書が「税抜の合計に税率を掛けて 1 回だけ端数処理する」形の場合、
     * 明細ごとに切り捨てた合計と 1 円ずれることがある。その差をここで吸収する。
     */
    public void toggleVoucherTax() {
        var j = buildJournalForTax();
        if (j == null) return;

        if (TaxCodes.CalcVoucher.equals(journal.taxCalcMode)) {
            journal.taxCalcMode = TaxCodes.CalcLine;
            journal.taxAdjustment = BigDecimal.ZERO;
            updateTaxInfo(null);
            Ui.info(this, "消費税を明細単位の計算に戻しました。");
            return;
        }

        try {
            // 明細単位 (金額 × 税率 の切り捨て) の税額を基準に、伝票単位との差を求める
            session.journal.resetLineTax(j);
            var result = session.journal.previewVoucherTax(j);

            if (result.groups().isEmpty()) {
                Ui.warn(this, "税区分が設定された明細がありません。");
                return;
            }

            var detail = String.join("\n", result.groups().stream().map(g ->
                    "　" + g.taxName() + " : 税抜 " + Fmt.n0(g.netAmount()) + " 円 → 消費税 " + Fmt.n0(g.voucherTax()) + " 円"
                            + " (明細単位の合計 " + Fmt.n0(g.lineTax()) + " 円 / 差 " + Fmt.n0(g.difference()) + " 円)").toList());

            if (!Ui.confirm(this,
                    "消費税を伝票単位で計算し直します。\n\n" + detail
                            + "\n\n合計の調整額 : " + Fmt.n0(result.adjustment()) + " 円\n\n"
                            + "差額は、その税区分で金額が最も大きい明細に寄せます。よろしいですか?")) {
                return;
            }

            session.journal.applyVoucherTax(j);

            journal.taxCalcMode = TaxCodes.CalcVoucher;
            journal.taxAdjustment = result.adjustment();
            updateTaxInfo(result);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private static String taxKey(String account, String taxCode, BigDecimal amount) {
        return account + "|" + (taxCode == null ? "" : taxCode.toUpperCase(java.util.Locale.ROOT)) + "|" + amount.stripTrailingZeros().toPlainString();
    }

    /**
     * 明細の消費税額。C# 版の不具合を修正: C# 版は振替伝票の明細を消費税額 0 で保存していたため、
     * 伝票単位で計算すると税額全体が「調整額」になっていた。
     * 読み込んだ明細で科目・税区分・金額が変わっていなければ元の税額を、そうでなければ
     * 明細単位の計算 (金額 × 税率 の切り捨て。VoucherTaxCalculator.reset と同じ) で求める。
     */
    private BigDecimal lineTax(JournalLine l, String loadedKey, BigDecimal loadedTax) {
        if (l.taxCode == null || l.taxCode.isBlank()) return BigDecimal.ZERO;
        if (loadedTax != null && taxKey(l.accountCode, l.taxCode, l.amount).equals(loadedKey)) return loadedTax;
        var rate = taxRates.get(l.taxCode);
        if (rate == null || rate.signum() <= 0) return BigDecimal.ZERO;
        return kikan.core.Dec.floor(l.amount.multiply(rate));
    }

    /** 税計算のために、入力中の内容から仮の仕訳を組み立てる (検証はしない)。 */
    private Journal buildJournalForTax() {
        var j = new Journal();
        j.journalDate = date.getValue();
        var no = 1;

        for (var r : rows) {
            var drAmount = parseAmount(r.debitAmount.getText());
            var drAcc = r.debitAccount.selectedCode();
            if (drAcc != null && drAmount.signum() > 0) {
                var l = new JournalLine();
                l.lineNo = no++;
                l.drCr = Codes.Debit;
                l.accountCode = drAcc;
                l.deptCode = r.debitDept.selectedCode() != null ? r.debitDept.selectedCode() : Codes.DeptCommon;
                l.taxCode = r.debitTax.selectedCode();
                l.amount = drAmount;
                l.taxAmount = lineTax(l, r.debitTaxKey, r.debitTaxAmount);
                j.lines.add(l);
            }

            var crAmount = parseAmount(r.creditAmount.getText());
            var crAcc = r.creditAccount.selectedCode();
            if (crAcc != null && crAmount.signum() > 0) {
                var l = new JournalLine();
                l.lineNo = no++;
                l.drCr = Codes.Credit;
                l.accountCode = crAcc;
                l.deptCode = r.creditDept.selectedCode() != null ? r.creditDept.selectedCode() : Codes.DeptCommon;
                l.taxCode = r.creditTax.selectedCode();
                l.amount = crAmount;
                l.taxAmount = lineTax(l, r.creditTaxKey, r.creditTaxAmount);
                j.lines.add(l);
            }
        }

        if (j.lines.isEmpty()) {
            Ui.warn(this, "明細が入力されていません。");
            return null;
        }

        return j;
    }

    /** 伝票単位で計算したときの調整額を画面に出す。 */
    private void updateTaxInfo(VoucherTaxResult result) {
        if (!TaxCodes.CalcVoucher.equals(journal.taxCalcMode)) {
            taxInfo.setText("");
            return;
        }

        var adjustment = result != null ? result.adjustment() : journal.taxAdjustment;
        taxInfo.setText("消費税 : 伝票単位で計算 (調整額 " + Fmt.n0(adjustment) + " 円)");
        taxInfo.setForeground(adjustment.signum() == 0 ? Ui.TextSub : Ui.Warning);
    }

    private void updateTotals() {
        var s = sum();
        var dr = s[0];
        var cr = s[1];
        totalDebit.setText(Fmt.n0(dr));
        totalCredit.setText(Fmt.n0(cr));

        var d = dr.subtract(cr);
        if (d.signum() == 0) {
            diff.setText(dr.signum() == 0 ? "" : "貸借一致");
            diff.setForeground(Ui.Accent);
        } else {
            diff.setText("差額 " + Fmt.n0(d));
            diff.setForeground(Ui.Danger);
        }
    }

    private void updatePeriodInfo() {
        var period = session.master.findPeriodByDate(date.getValue());
        if (period == null) {
            periodInfo.setText("この日付を含む会計期間が登録されていません。");
            periodInfo.setForeground(Ui.Danger);
        } else {
            periodInfo.setText(period.displayName() + " : " + (period.isClosed() ? "締め済み" : "オープン"));
            periodInfo.setForeground(period.isClosed() ? Ui.Danger : Ui.TextSub);
        }
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadJournal() {
        buildSheetFrame();
        buildTotalRow();

        type.addItems("通常仕訳", "決算整理", "経費精算", "支払", "損益振替", "次期繰越");
        type.setSelectedIndex(switch (journal.journalType) {
            case Codes.JnlAdjust -> 1;
            case Codes.JnlExpense -> 2;
            case Codes.JnlPayment -> 3;
            case Codes.JnlTransfer -> 4;
            case Codes.JnlCarry -> 5;
            default -> 0;
        });
        type.setEnabled(!readOnly && journal.sourceType == null);

        journalNo.setText(journal.journalNo == null || journal.journalNo.isEmpty() ? "(保存時に採番)" : journal.journalNo);
        statusLabel.setText(journal.statusName());
        statusLabel.setForeground(switch (journal.status) {
            case Codes.JnlPosted -> Ui.Accent;
            case Codes.JnlReversed -> Ui.Danger;
            default -> Ui.Warning;
        });
        date.setValue(journal.journalDate == null ? LocalDate.now() : journal.journalDate);
        description.setText(journal.description);

        /*--- 明細を借方・貸方に振り分けて行に並べる ---*/
        var debits = journal.lines.stream().filter(JournalLine::isDebit).toList();
        var credits = journal.lines.stream().filter(l -> !l.isDebit()).toList();
        var rowCount = Math.max(Math.max(debits.size(), credits.size()), InitialRows);

        for (var i = 0; i < rowCount; i++) {
            var row = addRow(false);

            if (i < debits.size()) {
                var l = debits.get(i);
                row.debitAccount.selectByCode(l.accountCode);
                row.debitDept.selectByCode(l.deptCode);
                row.debitPartner.selectByCode(l.partnerCode);
                row.debitTax.selectByCode(l.taxCode);
                row.debitAmount.setText(Fmt.n0(l.amount.longValue()));
                row.debitTaxKey = taxKey(l.accountCode, l.taxCode, l.amount);
                row.debitTaxAmount = l.taxAmount;
                row.description.setText(l.description == null ? "" : l.description);
            }

            if (i < credits.size()) {
                var l = credits.get(i);
                row.creditAccount.selectByCode(l.accountCode);
                row.creditDept.selectByCode(l.deptCode);
                row.creditPartner.selectByCode(l.partnerCode);
                row.creditTax.selectByCode(l.taxCode);
                row.creditAmount.setText(Fmt.n0(l.amount.longValue()));
                row.creditTaxKey = taxKey(l.accountCode, l.taxCode, l.amount);
                row.creditTaxAmount = l.taxAmount;
                if (row.description.getText().isEmpty()) row.description.setText(l.description == null ? "" : l.description);
            }
        }

        relayoutRows();
        updateTotals();
        updatePeriodInfo();
        updateTaxInfo(null);   // 伝票単位で保存された伝票は、開いた時点でその旨を出す
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「保存」(post = false) /「保存して転記」(post = true)。 */
    public void save(boolean post) {
        var lines = new ArrayList<JournalLine>();

        for (var i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            var no = i + 1;

            var drAmount = parseAmount(r.debitAmount.getText());
            var crAmount = parseAmount(r.creditAmount.getText());
            var desc = r.description.getText().isBlank() ? null : r.description.getText().strip();

            var drAcc = r.debitAccount.selectedCode();
            if (drAcc != null) {
                if (drAmount.signum() <= 0) {
                    Ui.warn(this, no + " 行目 : 借方科目が入力されていますが、借方金額がありません。");
                    r.debitAmount.requestFocusInWindow();
                    return;
                }
                var l = new JournalLine();
                l.drCr = Codes.Debit;
                l.accountCode = drAcc;
                l.deptCode = r.debitDept.selectedCode() != null ? r.debitDept.selectedCode() : Codes.DeptCommon;
                l.partnerCode = r.debitPartner.selectedCode();
                l.taxCode = r.debitTax.selectedCode();
                l.amount = drAmount;
                l.taxAmount = lineTax(l, r.debitTaxKey, r.debitTaxAmount);
                l.description = desc;
                lines.add(l);
            } else if (drAmount.signum() > 0) {
                Ui.warn(this, no + " 行目 : 借方金額が入力されていますが、借方科目が未選択です。");
                r.debitAccount.focus();
                return;
            }

            var crAcc = r.creditAccount.selectedCode();
            if (crAcc != null) {
                if (crAmount.signum() <= 0) {
                    Ui.warn(this, no + " 行目 : 貸方科目が入力されていますが、貸方金額がありません。");
                    r.creditAmount.requestFocusInWindow();
                    return;
                }
                var l = new JournalLine();
                l.drCr = Codes.Credit;
                l.accountCode = crAcc;
                l.deptCode = r.creditDept.selectedCode() != null ? r.creditDept.selectedCode() : Codes.DeptCommon;
                l.partnerCode = r.creditPartner.selectedCode();
                l.taxCode = r.creditTax.selectedCode();
                l.amount = crAmount;
                l.taxAmount = lineTax(l, r.creditTaxKey, r.creditTaxAmount);
                l.description = desc;
                lines.add(l);
            } else if (crAmount.signum() > 0) {
                Ui.warn(this, no + " 行目 : 貸方金額が入力されていますが、貸方科目が未選択です。");
                r.creditAccount.focus();
                return;
            }
        }

        if (description.getText().isBlank()) {
            Ui.warn(this, "伝票摘要を入力してください。");
            description.requestFocusInWindow();
            return;
        }

        journal.journalDate = date.getValue();
        journal.description = description.getText().strip();
        journal.journalType = switch (type.getSelectedIndex()) {
            case 1 -> Codes.JnlAdjust;
            case 2 -> Codes.JnlExpense;
            case 3 -> Codes.JnlPayment;
            case 4 -> Codes.JnlTransfer;
            case 5 -> Codes.JnlCarry;
            default -> Codes.JnlNormal;
        };
        journal.lines = lines;
        journal.recalculate();

        // 伝票単位を選んでいる場合は、保存する明細に対してもう一度計算し直す
        // (C# 版の不具合を修正: 明細の税額を 0 のまま計算していたため、税額全体が調整額になっていた。
        //  明細単位の税額に戻してから伝票単位で計算し直し、調整額を端数の差だけにする)
        if (TaxCodes.CalcVoucher.equals(journal.taxCalcMode)) {
            session.journal.resetLineTax(journal);
            var result = session.journal.applyVoucherTax(journal);
            journal.taxAdjustment = result.adjustment();
        } else if (TaxCodes.CalcVoucher.equals(loadedTaxCalcMode)) {
            // 伝票単位から明細単位へ戻した : 寄せた調整額を外して明細単位の税額にする
            session.journal.resetLineTax(journal);
        }

        try {
            Ui.busy(this, () -> {
                if (journal.journalId == 0)
                    journal.journalId = session.journal.create(session.currentUser(), journal);
                else
                    session.journal.update(session.currentUser(), journal);

                if (post) session.journal.post(session.currentUser(), journal.journalId);
            });
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        Ui.info(this, post
                ? "伝票 " + journal.journalNo + " を保存して転記しました。"
                : "伝票 " + journal.journalNo + " を保存しました。(未転記)");

        setDialogResult(DialogResult.OK);
    }

    /*--- テスト用 ---*/

    /** 行 (0 始まり)。 */
    public VoucherRow row(int index) {
        return rows.get(index);
    }

    public int rowCount() {
        return rows.size();
    }

    public TextBox descriptionBox() {
        return description;
    }

    public DatePicker datePicker() {
        return date;
    }

    /** 合計行の表示 [借方合計, 貸方合計, 差額の表示]。 */
    public String[] totalsText() {
        return new String[] {totalDebit.getText(), totalCredit.getText(), diff.getText()};
    }

    public String taxInfoText() {
        return taxInfo.getText();
    }

    public Journal journal() {
        return journal;
    }
}
