package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.CodeItem;
import kikan.app.controls.CodePickerBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.EbCandidate;
import kikan.core.models.EbLine;
import kikan.core.services.NetParse;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 相手の分からない入金に、取引先を割り当てる。
 *
 * 上に明細の内容、下に候補を出す。候補は
 * <pre>
 *   ・登録済みの名義に似ているか
 *   ・取引先名・カナに似ているか
 *   ・同じ金額の未入金があるか
 * </pre>
 * の 3 つで並べる。候補に無ければ、下の欄から直接選べる。
 *
 * [次回から自動で一致させる] を入れたまま確定すると、
 * この名義を取引先に覚えさせる (m_partner_account)。
 */
public final class EbCandidateForm extends FormBase {
    private final Session session;
    private final EbLine line;

    final DataGridView grid = Ui.grid();
    final CodePickerBox partner;
    final JCheckBox learn = new JCheckBox("次回から自動で一致させる (この名義を取引先に覚える)", true);

    private List<EbCandidate> candidates = new ArrayList<>();

    private String partnerCode;

    /** 選ばれた取引先。閉じたあとに読む。 */
    public String partnerCode() {
        return partnerCode;
    }

    /** 名義を覚えるか。 */
    public boolean learn() {
        return learn.isSelected();
    }

    public EbCandidateForm(Session session, EbLine line) {
        this.session = session;
        this.line = line;

        setText("取引先を選ぶ");
        minimumSize(940, 560);
        size(1020, 620);
        backColor(Ui.Surface);
        font(Ui.FontBase);
        padding(16, 12, 16, 12);

        learn.setFont(Ui.FontBase);
        learn.setOpaque(false);

        partner = new CodePickerBox();
        Win.width(partner, 320);

        buildGrid();

        var card = Ui.card("候補 (似ている順)");
        Win.dock(card, Dock.FILL);
        card.add(grid);

        add(card);
        add(buildBottom());
        add(buildHeader());

        loadData();
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private WPanel buildHeader() {
        var panel = new WPanel().dock(Dock.TOP).height(92).back(Color.WHITE).padding(14, 10, 14, 10).border(Ui.Border);

        put(panel, "勘定日", line.valueDate != null ? Fmt.d(line.valueDate, "yyyy/MM/dd") : "—", 14, 8, null);
        put(panel, "入金額", Fmt.n0(line.amount) + " 円", 130, 8, Ui.FontBigNum);
        put(panel, "振込依頼人名", line.payerName != null ? line.payerName : "—", 330, 8, Ui.FontBold);
        put(panel, "仕向銀行", NetParse.trim(Objects.toString(line.remitBankName, "") + " " + Objects.toString(line.remitBranchName, "")), 620, 8, null);

        var normalized = Ui.label("突合に使う形 : " + Objects.toString(line.normalizedName, ""), Ui.FontSub, Ui.TextSub);
        Win.add(panel, normalized, 330, 62);

        return panel;
    }

    private static void put(WPanel panel, String caption, String value, int x, int y, Font font) {
        var c = Ui.caption(caption);
        Win.add(panel, c, x, y);

        var v = Ui.label(value, font != null ? font : Ui.FontBase, Ui.TextMain);
        Win.add(panel, v, x, y + 18);
    }

    private void buildGrid() {
        grid.columns.addRange(
                Ui.col("Score", "似ている度", 90, true),
                Ui.col("PartnerCode", "取引先", 90),
                Ui.col("PartnerName", "取引先名", 230),
                Ui.col("KnownName", "登録済みの名義", 200),
                Ui.moneyCol("OpenAmount", "未入金の残額", 130),
                Ui.col("AmountMatch", "同額", 60),
                Ui.col("Reason", "根拠", 300));

        grid.onSelectionChanged(() -> {
            // C# 版の不具合を修正: 並べ替えても正しい候補を指すよう、行に結び付けた値で引く
            if (grid.currentTag() instanceof EbCandidate c)
                partner.selectByCode(c.partnerCode);
        });

        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) accept();
        });
    }

    private WPanel buildBottom() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(96).back(Ui.Surface).padding(0, 10, 0, 0);

        var caption = Ui.caption("取引先");
        Win.location(caption, 0, 16);
        Win.location(partner, 56, 12);

        Win.location(learn, 400, 16);

        JLabel note = Ui.label("候補に無い場合は、上の欄から直接選べます。"
                + "覚えさせると、次回以降は同じ名義の入金が自動で一致します。", Ui.FontSub, Ui.TextSub);
        Win.location(note, 0, 44);

        var ok = Ui.primaryButton("この取引先で確定", 150);
        Win.location(ok, 0, 62);
        ok.addActionListener(e -> accept());

        var cancel = Ui.normalButton("閉じる", 100);
        Win.location(cancel, 160, 62);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        panel.add(caption);
        panel.add(partner);
        panel.add(learn);
        panel.add(note);
        panel.add(ok);
        panel.add(cancel);

        cancelButton(cancel);
        return panel;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadData() {
        partner.setSource(session.master.listPartners().stream().map(CodeItem::from));

        try {
            candidates = Ui.busyResult(this, () -> session.ebImport.candidates(line));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            candidates = new ArrayList<>();
        }

        grid.rows.clear();
        for (var c : candidates) {
            var index = Ui.addRow(grid,
                    c.score, c.partnerCode, c.partnerName, c.knownName,
                    c.openAmount.signum() == 0 ? null : c.openAmount,
                    c.amountMatches ? "○" : "", c.reason);

            grid.rows.get(index).tag = c;

            if (c.score >= 80 || c.amountMatches)
                grid.rows.get(index).defaultCellStyle.font = Ui.FontBold;
        }
        grid.refresh();

        if (grid.rows.count() > 0) {
            grid.selectRow(0);
            partner.selectByCode(candidates.get(0).partnerCode);
        } else {
            partner.focus();
        }
    }

    /*================================================================
     * 確定
     *==============================================================*/

    void accept() {
        var code = partner.selectedCode();
        if (NetParse.isBlank(code)) {
            Ui.warn(this, "取引先を選んでください。");
            return;
        }

        partnerCode = code;
        setDialogResult(DialogResult.OK);
    }

    /** 表示している候補 (テスト用)。 */
    List<EbCandidate> candidates() {
        return candidates;
    }
}
