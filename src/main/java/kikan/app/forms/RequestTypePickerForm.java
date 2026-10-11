package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.LabelText;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.Win;
import kikan.core.models.ApprovalRule;
import kikan.core.models.RequestType;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import java.awt.Color;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 申請種別 (稟議・購買・出張・押印・休暇など) を選ぶダイアログ。 */
public final class RequestTypePickerForm extends FormBase {
    private final DefaultListModel<RequestType> model = new DefaultListModel<>();
    private final JList<RequestType> list = new JList<>(model);
    private final JLabel description = new JLabel();
    private final JLabel route = new JLabel();

    private final Session session;

    public RequestType selectedType() {
        return list.getSelectedValue();
    }

    public RequestTypePickerForm(Session session) {
        this.session = session;

        setText("申請種別の選択");
        font(Ui.FontBase);
        backColor(Color.WHITE);
        sizable(false);
        clientSize(660, 420);

        var head = Ui.heading("申請種別の選択");
        Win.add(content(), head, 20, 16);

        var hint = Ui.label("作成する申請の種類を選んでください。種類ごとに入力項目と承認ルートが決まっています。", Ui.FontSub, Ui.TextSub);
        Win.add(content(), hint, 20, 50, 620, 20);

        list.setFont(Ui.FontBase);
        list.setFixedCellHeight(26);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                var text = value instanceof RequestType t ? t.typeName : String.valueOf(value);
                return super.getListCellRendererComponent(l, text, index, isSelected, cellHasFocus);
            }
        });
        list.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) showDetail(); });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) commit();
            }
        });
        var scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Color.GRAY));
        Win.add(content(), scroll, 20, 78, 260, 250);

        description.setFont(Ui.FontSub);
        description.setForeground(Ui.TextMain);
        description.setOpaque(true);
        description.setBackground(Ui.PrimaryLight);
        description.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        description.setVerticalAlignment(JLabel.TOP);
        Win.add(content(), description, 296, 78, 344, 140);

        route.setFont(Ui.FontSub);
        route.setForeground(Ui.TextSub);
        route.setVerticalAlignment(JLabel.TOP);
        Win.add(content(), route, 296, 228, 344, 100);

        var ok = Ui.primaryButton("この種別で作成", 140);
        Win.add(content(), ok, 378, 348);
        ok.addActionListener(e -> commit());

        var cancel = Ui.normalButton("キャンセル", 100);
        Win.add(content(), cancel, 528, 348);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);

        loadTypes();
    }

    private void loadTypes() {
        try {
            for (var t : session.general.listTypes(true, true))
                model.addElement(t);

            if (model.size() > 0) list.setSelectedIndex(0);
            else setDescription("利用できる申請種別が登録されていません。マスタ保守で登録してください。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void setDescription(String text) {
        description.setText(LabelText.wrap(text, 344 - 24 - 4));
    }

    private void setRoute(String text) {
        route.setText(LabelText.wrap(text, 344 - 4));
        routeText = text == null ? "" : text;
    }

    private String routeText = "";

    private record RuleKey(String ruleName, BigDecimal minAmount, BigDecimal maxAmount) { }

    private void showDetail() {
        var t = selectedType();
        if (t == null) {
            setDescription("");
            setRoute("");
            return;
        }

        setDescription(t.description != null ? t.description : "");

        try {
            var rules = session.master.listApprovalRules(true, t.ruleGroup);

            // C# の GroupBy (最初に出てきた順) → OrderBy(MinAmount)
            Map<RuleKey, List<ApprovalRule>> groups = new LinkedHashMap<>();
            for (var r : rules) {
                var key = new RuleKey(r.ruleName, r.minAmount.stripTrailingZeros(), r.maxAmount.stripTrailingZeros());
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
            }

            var lines = groups.entrySet().stream()
                    .sorted(Comparator.comparing(g -> g.getKey().minAmount()))
                    .map(g -> {
                        var steps = g.getValue().stream()
                                .sorted(Comparator.comparingInt(r -> r.stepNo))
                                .map(r -> r.stepName)
                                .collect(Collectors.joining(" → "));
                        return "・" + g.getKey().ruleName() + "\r\n　　" + steps;
                    })
                    .toList();

            var fields = t.fields.isEmpty()
                    ? "(追加入力項目なし)"
                    : t.fields.stream()
                        .sorted(Comparator.comparingInt(f -> f.displayOrder))
                        .map(f -> f.fieldName + (f.isRequired ? "*" : ""))
                        .collect(Collectors.joining("、"));

            setRoute("入力項目 : " + fields + "\r\n\r\n承認ルート\r\n" + String.join("\r\n", lines));
        } catch (Exception ex) {
            setRoute("承認ルートを取得できませんでした : " + ex.getMessage());
        }
    }

    /** 作成ボタンの処理 (テストからも呼ぶ)。 */
    public void commit() {
        if (selectedType() == null) {
            Ui.warn(this, "申請種別を選択してください。");
            return;
        }
        setDialogResult(DialogResult.OK);
    }

    /*--- テスト用 ---*/

    public int typeCount() {
        return model.size();
    }

    public void selectIndex(int index) {
        list.setSelectedIndex(index);
    }

    public String routeText() {
        return routeText;
    }
}
