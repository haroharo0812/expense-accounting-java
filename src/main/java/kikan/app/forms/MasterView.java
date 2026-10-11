package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.GridColumn;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.ExpenseCategory;
import kikan.core.models.FeatureVisibility;
import kikan.core.models.FieldTypes;
import kikan.core.models.Partner;
import kikan.core.models.RequestType;
import kikan.core.models.User;
import kikan.core.services.FeatureService;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.ListSelectionModel;
import java.awt.Color;
import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** マスタ保守 (システム管理者)。 */
public final class MasterView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();

    private final DataGridView users = Ui.grid();
    private final DataGridView depts = Ui.grid();
    private final DataGridView accounts = Ui.grid();
    private final DataGridView categories = Ui.grid();
    private final DataGridView partners = Ui.grid();
    private final DataGridView taxes = Ui.grid();
    private final DataGridView rules = Ui.grid();
    private final DataGridView config = new DataGridView();

    /*--- 機能表示設定 ---*/
    private final DefaultListModel<Object> featureUserModel = new DefaultListModel<>();
    private final JList<Object> featureUsers = new JList<>(featureUserModel);
    private final DataGridView features = new DataGridView();
    private final JLabel featureInfo = Ui.label("", Ui.FontSub, Ui.TextSub);

    /*--- 申請種別 ---*/
    private final DataGridView requestTypes = Ui.grid();
    private final DataGridView requestFields = Ui.grid();

    public MasterView(Session session) {
        super(session);
        var header = Ui.pageHeader("マスタ保守", "利用者・部門・勘定科目・経費費目・取引先などの基礎情報を管理します。");

        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);

        addPage(buildUserTab());
        addPage(buildDeptTab());
        addPage(buildAccountTab());
        addPage(buildCategoryTab());
        addPage(buildPartnerTab());
        addPage(buildTaxTab());
        addPage(buildRuleTab());
        addPage(buildRequestTypeTab());
        addPage(buildFeatureTab());
        addPage(buildConfigTab());

        add(tabs);
        add(header);
    }

    /** タブの見出しと中身 (C# の TabPage)。 */
    private record Page(String title, WPanel panel) { }

    private void addPage(Page page) {
        tabs.addTab(page.title(), page.panel());
    }

    /** 指定したタブを表示する。 */
    public boolean selectTab(String title) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (!tabs.getTitleAt(i).equals(title)) continue;
            tabs.setSelectedIndex(i);
            return true;
        }
        return false;
    }

    private static WPanel tabPage() {
        return new WPanel().back(Ui.Surface).padding(10, 10, 10, 10);
    }

    private static Page page(String title, DataGridView grid, JComponent... buttons) {
        var page = tabPage();

        var card = Ui.card();
        Win.dock(card, Dock.FILL);
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);
        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(buttons);
        bottom.add(flow);

        page.add(card);
        page.add(bottom);
        return new Page(title, page);
    }

    /*================================================================
     * 利用者
     *==============================================================*/

    private Page buildUserTab() {
        users.columns.addRange(
                Ui.col("UserId", "ID", 50, true),
                Ui.col("LoginId", "ログインID", 110),
                Ui.col("UserName", "氏名", 140),
                Ui.col("Role", "ロール", 120),
                Ui.col("Dept", "部門", 120),
                Ui.col("Email", "メール", 200),
                Ui.col("Bank", "振込先", 240),
                Ui.col("Active", "有効", 60));
        users.onCellDoubleClick(e -> { if (e.rowIndex >= 0) editUser(false); });

        var add = Ui.primaryButton("新規登録", 110);
        add.addActionListener(e -> editUser(true));
        var edit = Ui.normalButton("編集", 80);
        edit.addActionListener(e -> editUser(false));
        var reset = Ui.normalButton("パスワード初期化", 140);
        reset.addActionListener(e -> resetPassword());
        var unlock = Ui.normalButton("ロック解除", 110);
        unlock.addActionListener(e -> unlock());

        return page("利用者", users, add, edit, reset, unlock);
    }

    private void loadUsers() {
        var list = session.master.listUsers(false);
        users.rows.clear();
        for (var u : list) {
            var bank = u.bankAccountNo == null || u.bankAccountNo.isBlank()
                    ? "(未登録)"
                    : u.bankCode + "-" + u.branchCode + " " + u.bankAccountNo + " " + u.bankAccountKana;

            var i = users.rows.add(u.userId, u.loginId, u.userName, u.roleName(), u.deptName != null ? u.deptName : "",
                    u.email != null ? u.email : "", bank, u.isActive ? "○" : "×");
            users.rows.get(i).tag = u;
            if (!u.isActive) users.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }
        users.refresh();
    }

    private void editUser(boolean isNew) {
        User target = null;
        if (!isNew) {
            target = users.currentTag() instanceof User u ? u : null;
            if (target == null) {
                Ui.warn(this, "対象の利用者を選択してください。");
                return;
            }
        }

        var f = new UserEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) loadUsers();
    }

    private void resetPassword() {
        if (!(users.currentTag() instanceof User u)) {
            Ui.warn(this, "対象の利用者を選択してください。");
            return;
        }

        var dlg = new PasswordInputForm(u.userName + " (" + u.loginId + ") のパスワードを初期化します。");
        if (dlg.showDialog(this) != DialogResult.OK) return;

        String[] error = {null};
        if (!tryRun(() -> error[0] = session.auth.resetPassword(session.currentUser(), u.userId, dlg.password()))) return;

        if (error[0] != null) Ui.warn(this, error[0]);
        else Ui.info(this, "パスワードを初期化しました。本人に通知してください。");
    }

    private void unlock() {
        if (!(users.currentTag() instanceof User u)) {
            Ui.warn(this, "対象の利用者を選択してください。");
            return;
        }
        if (!Ui.confirm(this, u.userName + " (" + u.loginId + ") のロックを解除しますか?")) return;

        if (tryRun(() -> session.auth.unlock(session.currentUser(), u.userId)))
            Ui.info(this, "ロックを解除しました。");
    }

    /*================================================================
     * 部門
     *==============================================================*/

    private Page buildDeptTab() {
        depts.columns.addRange(
                Ui.col("DeptCode", "コード", 90),
                Ui.col("DeptName", "部門名", 200),
                Ui.col("Parent", "上位部門", 140),
                Ui.col("Manager", "部門長", 140),
                Ui.col("Order", "表示順", 70, true),
                Ui.col("Active", "有効", 60));
        depts.onCellDoubleClick(e -> { if (e.rowIndex >= 0) editDept(false); });

        var add = Ui.primaryButton("新規登録", 110);
        add.addActionListener(e -> editDept(true));
        var edit = Ui.normalButton("編集", 80);
        edit.addActionListener(e -> editDept(false));

        return page("部門", depts, add, edit);
    }

    private void loadDepts() {
        var list = session.master.listDepartments(false, true);
        var userMap = new LinkedHashMap<Integer, User>();
        for (var u : session.master.listUsers(false)) {
            if (userMap.putIfAbsent(u.userId, u) != null)
                throw new IllegalArgumentException("同じキーを持つ項目が既に追加されています: " + u.userId);
        }

        depts.rows.clear();
        for (var d : list) {
            var parentDept = list.stream().filter(x -> x.deptCode.equals(d.parentDeptCode)).findFirst().orElse(null);
            var parent = parentDept != null ? parentDept.deptName : "";
            var manager = d.managerUserId != null && userMap.containsKey(d.managerUserId)
                    ? userMap.get(d.managerUserId).userName : "(未設定)";
            var i = depts.rows.add(d.deptCode, d.deptName, parent, manager, d.displayOrder, d.isActive ? "○" : "×");
            depts.rows.get(i).tag = d;
        }
        depts.refresh();
    }

    private void editDept(boolean isNew) {
        Department target = null;
        if (!isNew) {
            target = depts.currentTag() instanceof Department d ? d : null;
            if (target == null) {
                Ui.warn(this, "対象の部門を選択してください。");
                return;
            }
        }

        var f = new DeptEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) {
            loadDepts();
            loadUsers();
        }
    }

    /*================================================================
     * 勘定科目
     *==============================================================*/

    private Page buildAccountTab() {
        accounts.columns.addRange(
                Ui.col("AccountCode", "コード", 80),
                Ui.col("AccountName", "勘定科目", 200),
                Ui.col("Type", "区分", 70),
                Ui.col("NormalBalance", "正常残高", 80),
                Ui.col("Statement", "帳票", 60),
                Ui.col("Category", "表示区分", 180),
                Ui.col("Order", "表示順", 70, true),
                Ui.col("Flags", "属性", 200),
                Ui.col("Active", "有効", 60));
        accounts.onCellDoubleClick(e -> { if (e.rowIndex >= 0) editAccount(false); });

        var add = Ui.primaryButton("新規登録", 110);
        add.addActionListener(e -> editAccount(true));
        var edit = Ui.normalButton("編集", 80);
        edit.addActionListener(e -> editAccount(false));

        return page("勘定科目", accounts, add, edit);
    }

    private void loadAccounts() {
        var list = session.master.listAccounts(false, true);
        accounts.rows.clear();
        for (var a : list) {
            var flags = new ArrayList<String>();
            if (a.requiresDept) flags.add("部門必須");
            if (a.requiresPartner) flags.add("取引先必須");
            if (a.isTaxAccount) flags.add("消費税");
            if (a.isControl) flags.add("集計専用");

            var category = Codes.StBs.equals(a.statementType)
                    ? Codes.bsCategoryName(a.bsCategory)
                    : Codes.plCategoryName(a.plCategory);

            var i = accounts.rows.add(a.accountCode, a.accountName, a.accountTypeName(),
                    a.normalBalance == Codes.Debit ? "借方" : "貸方", a.statementType, category,
                    a.displayOrder, String.join(" / ", flags), a.isActive ? "○" : "×");
            accounts.rows.get(i).tag = a;
            if (!a.isActive) accounts.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }
        accounts.refresh();
    }

    private void editAccount(boolean isNew) {
        Account target = null;
        if (!isNew) {
            target = accounts.currentTag() instanceof Account a ? a : null;
            if (target == null) {
                Ui.warn(this, "対象の勘定科目を選択してください。");
                return;
            }
        }

        var f = new AccountEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) loadAccounts();
    }

    /*================================================================
     * 経費費目
     *==============================================================*/

    private Page buildCategoryTab() {
        categories.columns.addRange(
                Ui.col("Code", "コード", 80),
                Ui.col("Name", "費目", 160),
                Ui.col("Account", "勘定科目", 180),
                Ui.col("Tax", "既定税区分", 110),
                Ui.moneyCol("Limit", "1件上限", 110),
                Ui.moneyCol("Receipt", "領収書必須超過額", 140),
                Ui.col("Requires", "必須項目", 160),
                Ui.col("Description", "運用ルール", 300),
                Ui.col("Active", "有効", 60));
        categories.onCellDoubleClick(e -> { if (e.rowIndex >= 0) editCategory(false); });

        var add = Ui.primaryButton("新規登録", 110);
        add.addActionListener(e -> editCategory(true));
        var edit = Ui.normalButton("編集", 80);
        edit.addActionListener(e -> editCategory(false));

        return page("経費費目", categories, add, edit);
    }

    private void loadCategories() {
        var list = session.master.listCategories(false);
        categories.rows.clear();
        for (var c : list) {
            var requires = new ArrayList<String>();
            if (c.requiresPartner) requires.add("取引先");
            if (c.requiresAttendees) requires.add("参加者");

            var i = categories.rows.add(c.categoryCode, c.categoryName,
                    c.accountCode + " " + c.accountName, c.defaultTaxCode,
                    c.limitPerLine != null ? c.limitPerLine : (Object) "", c.receiptRequiredOver, String.join(" / ", requires),
                    c.description != null ? c.description : "", c.isActive ? "○" : "×");
            categories.rows.get(i).tag = c;
            if (!c.isActive) categories.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }
        categories.refresh();
    }

    private void editCategory(boolean isNew) {
        ExpenseCategory target = null;
        if (!isNew) {
            target = categories.currentTag() instanceof ExpenseCategory c ? c : null;
            if (target == null) {
                Ui.warn(this, "対象の費目を選択してください。");
                return;
            }
        }

        var f = new CategoryEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) loadCategories();
    }

    /*================================================================
     * 取引先
     *==============================================================*/

    private Page buildPartnerTab() {
        partners.columns.addRange(
                Ui.col("Code", "コード", 80),
                Ui.col("Name", "取引先名", 220),
                Ui.col("Kana", "カナ", 180),
                Ui.col("Invoice", "登録番号", 140),
                Ui.col("Bank", "振込先", 260),
                Ui.col("Terms", "支払条件", 160),
                Ui.col("Active", "有効", 60));
        partners.onCellDoubleClick(e -> { if (e.rowIndex >= 0) editPartner(false); });

        var add = Ui.primaryButton("新規登録", 110);
        add.addActionListener(e -> editPartner(true));
        var edit = Ui.normalButton("編集", 80);
        edit.addActionListener(e -> editPartner(false));

        return page("取引先", partners, add, edit);
    }

    /** C# の (d == 31 ? "末日" : d + "日")。null は C# と同じく "日" になる。 */
    private static String dayText(Integer day) {
        if (day == null) return "日";
        return day == 31 ? "末日" : day + "日";
    }

    private void loadPartners() {
        var list = session.master.listPartners(false);
        partners.rows.clear();
        for (var p : list) {
            var bank = p.bankAccountNo == null || p.bankAccountNo.isBlank()
                    ? "(未登録)"
                    : p.bankCode + "-" + p.branchCode + " " + p.bankAccountNo + " " + p.bankAccountKana;

            var terms = p.closingDay == null
                    ? ""
                    : dayText(p.closingDay) + "締 " + (p.paymentMonthOffset == null ? "" : p.paymentMonthOffset) + "ヶ月後 "
                      + dayText(p.paymentDay) + "払";

            var i = partners.rows.add(p.partnerCode, p.partnerName, p.partnerKana != null ? p.partnerKana : "",
                    p.invoiceRegNo != null ? p.invoiceRegNo : "(なし)", bank, terms, p.isActive ? "○" : "×");
            partners.rows.get(i).tag = p;

            if (!p.hasInvoiceReg()) partners.rows.get(i).cells("Invoice").style().foreColor = Ui.Warning;
            if (!p.isActive) partners.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }
        partners.refresh();
    }

    private void editPartner(boolean isNew) {
        Partner target = null;
        if (!isNew) {
            target = partners.currentTag() instanceof Partner p ? p : null;
            if (target == null) {
                Ui.warn(this, "対象の取引先を選択してください。");
                return;
            }
        }

        var f = new PartnerEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) loadPartners();
    }

    /*================================================================
     * 税区分 (参照のみ)
     *==============================================================*/

    private Page buildTaxTab() {
        taxes.columns.addRange(
                Ui.col("Code", "コード", 90),
                Ui.col("Name", "税区分", 200),
                Ui.col("Type", "種別", 120),
                Ui.col("Rate", "税率", 80, true),
                Ui.col("Deductible", "仕入税額控除", 120),
                Ui.col("Active", "有効", 60));

        return page("税区分", taxes);
    }

    private void loadTaxes() {
        var list = session.master.listTaxClasses(false);
        taxes.rows.clear();
        for (var t : list) {
            taxes.rows.add(t.taxCode, t.taxName,
                    switch (t.taxType) {
                        case 0 -> "対象外";
                        case 1 -> "課税仕入";
                        case 2 -> "課税売上";
                        case 3 -> "非課税";
                        default -> "免税";
                    },
                    Fmt.p(t.taxRate, 1), t.isDeductible ? "対象" : "対象外", t.isActive ? "○" : "×");
        }
        taxes.refresh();
    }

    /*================================================================
     * 承認ルート (参照のみ)
     *==============================================================*/

    private Page buildRuleTab() {
        rules.columns.addRange(
                Ui.col("RuleGroup", "系統", 110),
                Ui.col("RuleName", "ルール", 200),
                Ui.moneyCol("Min", "下限金額", 130),
                Ui.moneyCol("Max", "上限金額", 130),
                Ui.col("StepNo", "段階", 60, true),
                Ui.col("StepName", "ステップ名", 160),
                Ui.col("Approver", "承認者", 220),
                Ui.col("Active", "有効", 60));

        return page("承認ルート", rules);
    }

    private void loadRules() {
        var list = session.master.listApprovalRules(false);
        var userMap = new LinkedHashMap<Integer, User>();
        for (var u : session.master.listUsers(false)) userMap.put(u.userId, u);

        rules.rows.clear();
        for (var r : list) {
            String approver;
            if (Codes.ApproverDeptManager.equals(r.approverType)) {
                approver = "申請者の部門長";
            } else if (Codes.ApproverRole.equals(r.approverType)) {
                approver = Codes.roleName(r.approverRole != null ? r.approverRole : "") + " ロールの担当者";
            } else if (Codes.ApproverUser.equals(r.approverType)) {
                var u = r.approverUserId != null ? userMap.get(r.approverUserId) : null;
                approver = u != null ? u.userName + " (" + u.loginId + ")" : "(未設定)";
            } else {
                approver = r.approverType;
            }

            rules.rows.add(r.ruleGroup, r.ruleName, r.minAmount, r.maxAmount, r.stepNo, r.stepName, approver,
                    r.isActive ? "○" : "×");
        }
        rules.refresh();
    }

    /*================================================================
     * 申請種別 (参照のみ)
     *==============================================================*/

    private Page buildRequestTypeTab() {
        var page = tabPage();

        requestTypes.columns.addRange(
                Ui.col("Code", "コード", 100),
                Ui.col("Name", "申請種別", 150),
                Ui.col("Prefix", "番号接頭辞", 90),
                Ui.col("Amount", "金額欄", 140),
                Ui.col("RuleGroup", "承認ルート系統", 130),
                Ui.col("Body", "本文の見出し", 110),
                Ui.col("Description", "説明", 420),
                Ui.col("Active", "有効", 60));
        requestTypes.onSelectionChanged(this::loadRequestFields);

        requestFields.columns.addRange(
                Ui.col("FieldNo", "No", 44, true),
                Ui.col("FieldName", "項目名", 160),
                Ui.col("FieldType", "種類", 110),
                Ui.col("Required", "必須", 60),
                Ui.col("Choices", "選択肢", 300),
                Ui.col("Hint", "入力の案内", 380));

        var typeCard = Ui.card("申請種別");
        Win.dock(typeCard, Dock.FILL);
        typeCard.add(requestTypes);

        var fieldCard = Ui.card("入力項目");
        Win.dock(fieldCard, Dock.FILL);
        fieldCard.add(requestFields);

        var panel1 = new WPanel().back(Ui.Surface);
        panel1.add(typeCard);
        var panel2 = new WPanel().back(Ui.Surface);
        panel2.add(fieldCard);

        var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, panel1, panel2);
        Win.dock(split, Dock.FILL);
        split.setDividerLocation(240);
        split.setDividerSize(8);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setBackground(Ui.Surface);
        split.setContinuousLayout(true);

        var note = Ui.label("申請種別と入力項目は m_request_type / m_request_field で定義します。承認ルートは「承認ルート」タブの系統と対応します。",
                Ui.FontSub, Ui.TextSub);
        Win.dock(note, Dock.BOTTOM);
        Win.height(note, 34);
        Win.padding(note, 2, 10, 0, 0);
        note.setVerticalAlignment(JLabel.TOP);

        page.add(split);
        page.add(note);
        return new Page("申請種別", page);
    }

    private void loadRequestTypes() {
        var types = session.general.listTypes(false);

        requestTypes.rows.clear();
        for (var t : types) {
            var i = requestTypes.rows.add(
                    t.requestTypeCode, t.typeName, t.numberPrefix,
                    t.hasAmount ? t.amountCaption() : "(なし)",
                    t.ruleGroup, t.bodyCaption(), t.description != null ? t.description : "", t.isActive ? "○" : "×");
            requestTypes.rows.get(i).tag = t;
            if (!t.isActive) requestTypes.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }
        requestTypes.refresh();

        /* C# の DataGridView は行を入れると先頭行が現在行になる */
        if (requestTypes.getCurrentRow() == null && requestTypes.rows.count() > 0) requestTypes.selectRow(0);

        loadRequestFields();
    }

    private void loadRequestFields() {
        requestFields.rows.clear();
        if (!(requestTypes.currentTag() instanceof RequestType t)) return;

        for (var f : session.general.listFields(t.requestTypeCode)) {
            requestFields.rows.add(
                    f.fieldNo, f.fieldName,
                    switch (f.fieldType) {
                        case FieldTypes.Text -> "1行テキスト";
                        case FieldTypes.Multiline -> "複数行テキスト";
                        case FieldTypes.Number -> "数値";
                        case FieldTypes.Amount -> "金額";
                        case FieldTypes.Date -> "日付";
                        case FieldTypes.Choice -> "選択";
                        default -> f.fieldType;
                    },
                    f.isRequired ? "必須" : "任意",
                    String.join(" / ", f.choiceList()),
                    f.hintText != null ? f.hintText : "");
        }
        requestFields.refresh();
    }

    /*================================================================
     * 機能表示設定 (アカウントごと)
     *==============================================================*/

    private static final String ColOverride = "Override";

    private Page buildFeatureTab() {
        var page = tabPage();

        var note = Ui.multiline("利用者ごとにメニューの表示・非表示を設定します。「(既定)」はロールに応じた標準の表示です。\n"
                + "表示を有効にしても、実際に操作できるかどうかは各機能の権限判定に従います。", Ui.FontSub, Ui.TextSub, 0);
        Win.dock(note, Dock.TOP);
        Win.height(note, 40);
        Win.padding(note, 2, 2, 0, 0);

        featureUsers.setFont(Ui.FontBase);
        featureUsers.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        featureUsers.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                return super.getListCellRendererComponent(list, value instanceof User u ? u.userName : value, index, isSelected, cellHasFocus);
            }
        });
        featureUsers.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) loadFeatureVisibility();
        });
        var userScroll = new JScrollPane(featureUsers);
        userScroll.setBorder(BorderFactory.createLineBorder(new Color(122, 122, 122)));
        Win.dock(userScroll, Dock.FILL);

        buildFeatureGrid();

        var split = new WPanel().dock(Dock.FILL).back(Ui.Surface);

        var userCard = Ui.card("利用者");
        Win.dock(userCard, Dock.FILL);
        userCard.add(userScroll);
        /* TableLayoutPanel の 1 列目 (幅 260)。カードの Margin は右に 10 */
        var leftCell = new WPanel().dock(Dock.LEFT).width(260).back(Ui.Surface).padding(0, 0, 10, 0);
        leftCell.add(userCard);

        var featureCard = Ui.card("表示する機能");
        Win.dock(featureCard, Dock.FILL);
        featureCard.add(features);
        /* 2 列目 (残り全部)。カードの Margin は既定の 3 */
        var rightCell = new WPanel().dock(Dock.FILL).back(Ui.Surface).padding(3, 3, 3, 3);
        rightCell.add(featureCard);

        split.add(rightCell);
        split.add(leftCell);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.primaryButton("設定を保存", 120);
        save.addActionListener(e -> saveFeatureVisibility());

        var reset = Ui.normalButton("ロール既定に戻す", 140);
        reset.addActionListener(e -> resetFeatureVisibility());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(save, reset);

        var right = new WPanel().dock(Dock.RIGHT).width(420).back(Ui.Surface);
        Win.add(right, featureInfo, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        page.add(split);
        page.add(bottom);
        page.add(note);
        return new Page("機能表示設定", page);
    }

    private void buildFeatureGrid() {
        Win.dock(features, Dock.FILL);
        features.setFont(Ui.FontBase);
        features.setBackgroundColor(Color.WHITE);
        features.setCellBorderStyle(DataGridView.CellBorder.SINGLE_HORIZONTAL);
        features.setGridColor(Ui.Border);
        features.setAllowUserToAddRows(false);
        features.setAllowUserToDeleteRows(false);
        features.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        features.setColumnHeadersHeight(32);
        features.columnHeadersDefaultCellStyle.backColor = Ui.PrimaryLight;
        features.columnHeadersDefaultCellStyle.foreColor = Ui.PrimaryDark;
        features.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        features.alternatingRowsDefaultCellStyle.backColor = Ui.GridAlt;
        features.setRowHeight(26);
        features.setReadOnly(false);

        var category = Ui.col("Category", "分類", 90);
        category.readOnly = true;
        var name = Ui.col("Name", "機能", 200);
        name.readOnly = true;
        var def = Ui.col("Default", "ロール既定", 90);
        def.readOnly = true;

        var over = GridColumn.combo(ColOverride, "個別設定", 100);
        over.items("(既定)", "表示", "非表示");

        var effective = Ui.col("Effective", "実際の表示", 90);
        effective.readOnly = true;
        var desc = Ui.col("Description", "説明", 420);
        desc.readOnly = true;

        features.columns.addRange(category, name, def, over, effective, desc);

        features.onDataError(() -> { });
        features.onCurrentCellDirtyStateChanged(features::commitEdit);
        features.onCellValueChanged(e -> {
            /* 「実際の表示」を書き換えると、また CellValueChanged が起きる。
               C# は同じ値なら起きないので、個別設定の列だけを見る */
            if (e.rowIndex >= 0 && e.columnIndex == features.columns.indexOf(ColOverride)) updateEffective(e.rowIndex);
        });
    }

    private User selectedFeatureUser() {
        return featureUsers.getSelectedValue() instanceof User u ? u : null;
    }

    private void loadFeatureUsers() {
        var current = selectedFeatureUser();
        Integer selected = current != null ? current.userId : null;

        featureUserModel.clear();
        for (var u : session.master.listUsers(false)) featureUserModel.addElement(u);

        if (featureUserModel.isEmpty()) return;

        var idx = 0;
        if (selected != null) {
            idx = -1;
            for (int i = 0; i < featureUserModel.size(); i++) {
                if (((User) featureUserModel.get(i)).userId == selected) {
                    idx = i;
                    break;
                }
            }
        }
        featureUsers.setSelectedIndex(idx >= 0 ? idx : 0);
    }

    private void loadFeatureVisibility() {
        features.rows.clear();
        var user = selectedFeatureUser();
        if (user == null) {
            featureInfo.setText("");
            return;
        }

        List<FeatureVisibility> list;
        try {
            list = session.features.getVisibilityList(user);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        for (var v : list) {
            var i = features.rows.add(
                    v.feature.categoryName, v.feature.featureName,
                    v.defaultVisible ? "表示" : "非表示",
                    v.overrideName(),
                    v.effective() ? "表示" : "非表示",
                    v.feature.description != null ? v.feature.description : "");
            features.rows.get(i).tag = v.feature.featureKey;
            updateEffective(i);
        }
        features.refresh();

        var overrides = list.stream().filter(v -> v.override != null).count();
        featureInfo.setText(user.userName + " (" + user.roleName() + ")   個別設定 " + overrides + " 件 / 全 " + list.size() + " 機能");
    }

    private void updateEffective(int rowIndex) {
        var row = features.rows.get(rowIndex);
        var def = Objects.equals(row.cells("Default").getValue(), "表示");
        var overValue = row.cells(ColOverride).getValue();
        var over = overValue != null ? overValue.toString() : null;

        boolean eff;
        if ("表示".equals(over)) eff = true;
        else if ("非表示".equals(over)) eff = false;
        else eff = def;

        var text = eff ? "表示" : "非表示";
        if (!Objects.equals(row.cells("Effective").getValue(), text)) row.cells("Effective").setValue(text);
        row.cells("Effective").style().foreColor = eff ? Ui.Accent : Ui.TextSub;
        row.cells("Effective").style().font = over == null || over.equals("(既定)") ? Ui.FontBase : Ui.FontBold;

        // ロールが許可していない機能を表示する設定は注意喚起する
        row.cells(ColOverride).style().foreColor = ("表示".equals(over) && !def) ? Ui.Warning : Ui.TextMain;
        features.refresh();
    }

    private void saveFeatureVisibility() {
        var user = selectedFeatureUser();
        if (user == null) {
            Ui.warn(this, "対象の利用者を選択してください。");
            return;
        }

        features.endEdit();

        var settings = new ArrayList<FeatureService.FeatureOverride>();
        var beyondRole = new ArrayList<String>();

        for (var row : features.rows) {
            if (!(row.tag instanceof String key)) continue;

            var overValue = row.cells(ColOverride).getValue();
            var over = overValue != null ? overValue.toString() : null;
            Boolean value = "表示".equals(over) ? Boolean.TRUE : "非表示".equals(over) ? Boolean.FALSE : null;
            settings.add(new FeatureService.FeatureOverride(key, value));

            if (Boolean.TRUE.equals(value) && !Objects.equals(row.cells("Default").getValue(), "表示")) {
                var n = row.cells("Name").getValue();
                beyondRole.add(n != null ? n.toString() : key);
            }
        }

        if (!beyondRole.isEmpty()) {
            if (!Ui.confirm(this,
                    user.userName + " のロール (" + user.roleName() + ") では標準で表示されない機能を表示する設定になっています。\n\n"
                            + String.join("\n", beyondRole.stream().map(x -> "・" + x).toList())
                            + "\n\nメニューには表示されますが、実際の操作は各機能の権限判定で拒否されます。\nこの内容で保存しますか?",
                    "権限の確認")) return;
        }

        if (!tryRun(() -> session.features.saveOverrides(session.currentUser(), user.userId, settings))) return;

        if (user.userId == session.currentUser().userId) {
            session.reloadFeatures();
            Ui.info(this, "設定を保存しました。自分自身の設定を変更したため、メニューは次回ログイン時に反映されます。");
        } else {
            Ui.info(this, "設定を保存しました。対象の利用者が次回ログインしたときに反映されます。");
        }

        loadFeatureVisibility();
    }

    private void resetFeatureVisibility() {
        var user = selectedFeatureUser();
        if (user == null) {
            Ui.warn(this, "対象の利用者を選択してください。");
            return;
        }

        if (!Ui.confirm(this, user.userName + " の個別設定をすべて削除し、ロール既定に戻しますか?")) return;

        if (tryRun(() -> session.features.resetToDefault(session.currentUser(), user.userId))) {
            if (user.userId == session.currentUser().userId) session.reloadFeatures();
            loadFeatureVisibility();
        }
    }

    /*================================================================
     * システム設定
     *==============================================================*/

    private Page buildConfigTab() {
        Win.dock(config, Dock.FILL);
        config.setFont(Ui.FontBase);
        config.setBackgroundColor(Color.WHITE);
        config.setCellBorderStyle(DataGridView.CellBorder.SINGLE_HORIZONTAL);
        config.setGridColor(Ui.Border);
        config.setAllowUserToAddRows(false);
        config.setAllowUserToDeleteRows(false);
        config.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        config.setColumnHeadersHeight(32);
        config.columnHeadersDefaultCellStyle.backColor = Ui.PrimaryLight;
        config.columnHeadersDefaultCellStyle.foreColor = Ui.PrimaryDark;
        config.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        config.alternatingRowsDefaultCellStyle.backColor = Ui.GridAlt;
        config.setRowHeight(26);
        config.setReadOnly(false);

        var key = Ui.col("Key", "設定キー", 220);
        key.readOnly = true;
        var value = Ui.col("Value", "設定値", 260);
        var desc = Ui.col("Description", "説明", 480);
        desc.readOnly = true;

        config.columns.addRange(key, value, desc);

        var save = Ui.primaryButton("変更を保存", 120);
        save.addActionListener(e -> saveConfig());

        return page("システム設定", config, save);
    }

    private record ConfigRow(String key, String value, String desc) { }

    private void loadConfig() {
        var list = session.db.query(
                "SELECT ConfigKey, ConfigValue, Description FROM dbo.m_system_config ORDER BY ConfigKey;",
                r -> new ConfigRow(r.getString(0), r.getString(1), r.isDBNull(2) ? "" : r.getString(2)));

        config.rows.clear();
        for (var c : list) config.rows.add(c.key(), c.value(), c.desc());
        config.refresh();
    }

    private record Change(String key, String value) { }

    private void saveConfig() {
        config.endEdit();

        var changes = new ArrayList<Change>();
        Map<String, String> current = session.master.loadConfig();

        for (var row : config.rows) {
            var k = row.cells("Key").getValue();
            var v = row.cells("Value").getValue();
            var key = k != null ? k.toString() : null;
            var value = v != null ? v.toString() : "";
            if (key == null) continue;
            if (current.containsKey(key) && Objects.equals(current.get(key), value)) continue;
            changes.add(new Change(key, value));
        }

        if (changes.isEmpty()) {
            Ui.info(this, "変更はありません。");
            return;
        }

        if (!Ui.confirm(this, changes.size() + " 件の設定を変更します。\n\n"
                + String.join("\n", changes.stream().map(c -> "・" + c.key() + " = " + c.value()).toList()))) return;

        if (!tryRun(() -> {
            for (var c : changes) session.master.setConfig(session.currentUser(), c.key(), c.value());
        })) return;

        session.reloadConfig();
        Ui.info(this, "設定を保存しました。");
        loadConfig();
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        loadUsers();
        loadDepts();
        loadAccounts();
        loadCategories();
        loadPartners();
        loadTaxes();
        loadRules();
        loadRequestTypes();
        loadFeatureUsers();
        loadConfig();
    }

    /*--- テストから使う ---*/

    /** 表 (テストから使う)。名前は C# のフィールド名から先頭の _ を除いたもの。 */
    public DataGridView grid(String name) {
        return switch (name) {
            case "users" -> users;
            case "depts" -> depts;
            case "accounts" -> accounts;
            case "categories" -> categories;
            case "partners" -> partners;
            case "taxes" -> taxes;
            case "rules" -> rules;
            case "config" -> config;
            case "features" -> features;
            case "requestTypes" -> requestTypes;
            case "requestFields" -> requestFields;
            default -> throw new IllegalArgumentException(name);
        };
    }

    /** 機能表示設定の利用者一覧 (テストから使う)。 */
    public JList<Object> featureUserList() {
        return featureUsers;
    }

    /** 機能表示設定を保存する (テストから使う)。 */
    public void saveFeatureVisibilityForTest() {
        saveFeatureVisibility();
    }

    /** ロール既定に戻す (テストから使う)。 */
    public void resetFeatureVisibilityForTest() {
        resetFeatureVisibility();
    }

    /** システム設定を保存する (テストから使う)。 */
    public void saveConfigForTest() {
        saveConfig();
    }

    /** 機能表示設定の下の文 (テストから使う)。 */
    public String featureInfoText() {
        return featureInfo.getText();
    }
}
