package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.Company;
import kikan.core.services.BusinessException;
import kikan.core.services.EntraSignIn;
import kikan.core.services.LoginResult;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * ログイン画面。
 *
 * C# 版では最初に出る独立した画面 (Form.Show)。Java ではタスクバーに出るよう JFrame にしている。
 * 閉じたときの結果は {@link #getDialogResult()} (OK ならログイン成功)。
 */
public final class LoginForm extends JFrame {

    private final Session session;

    /**
     * 会社の選択。業務データは会社ごとに別のデータベースにあるため、
     * ここで選んだ会社の接続に切り替えてから認証する。
     */
    private final ComboBox company = Ui.combo(240);
    private List<Company> companies = new ArrayList<>();

    private final TextBox loginId = Ui.text(240);
    private final JPasswordField password = new JPasswordField();
    private final JLabel error = new JLabel();
    private final WPanel content = new WPanel();
    private JButton entraButton;
    private DialogResult dialogResult = DialogResult.NONE;
    private final List<Runnable> closedHandlers = new ArrayList<>();
    private boolean closed;

    public LoginForm(Session session) {
        this.session = session;

        setTitle("ログイン - ワークフロー型基幹システム");
        setContentPane(content);
        content.setFont(Ui.FontBase);
        content.setBackground(Color.WHITE);
        setResizable(false);
        Ui.applyIcon(this);
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (dialogResult == DialogResult.NONE) dialogResult = DialogResult.CANCEL;
                closeWindow();
            }
        });

        error.setFont(Ui.FontSub);
        error.setForeground(Ui.Danger);
        error.setVerticalAlignment(JLabel.TOP);
        password.setFont(Ui.FontBase);
        Win.size(password, 240, 25);

        int clientHeight = 460;

        /*--- 左側のブランドパネル ---*/
        var brand = new WPanel().dock(Dock.LEFT).width(300).back(Ui.Primary);
        var brandFont = Ui.font("Yu Gothic UI", 15f, Font.BOLD);
        brand.onPaint((p, g) -> {
            g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            g.setColor(Color.WHITE);
            g.setFont(brandFont);
            var fm = g.getFontMetrics();
            g.drawString("ワークフロー型", 28, 96 + fm.getAscent());
            g.drawString("基幹システム", 28, 124 + fm.getAscent());

            g.setColor(new Color(180, 210, 235));
            g.setFont(Ui.FontSub);
            var fs = g.getFontMetrics();
            g.drawString("Workflow-driven Core Business System", 28, 168 + fs.getAscent());
            g.drawString("申請 → 承認 → 購買・販売 → 会計", 28, 186 + fs.getAscent());

            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(255, 255, 255, 90));
            g.setStroke(new BasicStroke(2));
            g.drawLine(28, 84, 120, 84);
        });
        content.add(brand);

        /*--- 右側の入力 ---*/
        int y = 70;

        var title = Ui.heading("ログイン");
        Win.add(content, title, 340, y);
        y += 46;

        Win.add(content, Ui.caption("会社"), 342, y);
        y += 20;
        Win.add(content, company, 340, y);
        y += 40;

        Win.add(content, Ui.caption("ログインID"), 342, y);
        y += 20;
        Win.add(content, loginId, 340, y);
        y += 40;

        Win.add(content, Ui.caption("パスワード"), 342, y);
        y += 20;
        Win.add(content, password, 340, y);
        y += 40;

        Win.add(content, error, 340, y, 280, 56);
        y += 56;

        var login = Ui.primaryButton("ログイン", 240);
        Win.add(content, login, 340, y);
        login.addActionListener(e -> tryLogin());

        /*--- Entra ID サインイン (設定されている場合のみ表示) ---*/
        if (session.entra.isConfigured()) {
            entraButton = Ui.normalButton("Microsoft アカウントでサインイン", 240);
            Win.add(content, entraButton, 340, y + 38);
            entraButton.addActionListener(e -> tryEntraLogin());

            if (!session.entra.allowPasswordLogin()) {
                login.setEnabled(false);
                loginId.setEnabled(false);
                password.setEnabled(false);
                setError("このシステムは Microsoft アカウントでのサインインのみ有効です。", Ui.TextSub);
            }

            clientHeight = 508;
            y += 38;
        } else if (session.entra.isEnabledButIncomplete()) {
            // 有効にしたのに設定が足りない場合、黙って隠さず理由を出す
            var hint = Ui.multiline("Entra ID サインインは設定が未完了です。\n" + session.entra.configurationProblem(),
                    Ui.FontSub, Ui.Warning, 0);
            Win.add(content, hint, 340, y + 40, 300, 34);

            clientHeight = 500;
            y += 30;
        }

        var cancel = link("終了");
        Win.add(content, cancel, 340, y + 42);
        cancel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                dialogResult = DialogResult.CANCEL;
                closeWindow();
            }
        });

        var settingsLink = link("接続設定");
        Win.add(content, settingsLink, 530, y + 42);
        settingsLink.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                var f = new ConnectionSettingsForm(session.settings, null);
                if (f.showDialog(LoginForm.this) == DialogResult.OK)
                    Ui.info(LoginForm.this, "接続設定を保存しました。アプリケーションを再起動してください。");
            }
        });

        getRootPane().setDefaultButton(login);
        content.setPreferredSize(new Dimension(720, clientHeight));
        pack();
        setLocationRelativeTo(null);
        loadCompanies();

        boolean focusCompany = companies.size() > 1;
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                if (entraButton != null && !session.entra.allowPasswordLogin()) entraButton.requestFocusInWindow();
                else if (focusCompany) company.requestFocusInWindow();
                else loginId.requestFocusInWindow();
            }
        });
    }

    private static JLabel link(String text) {
        var l = new JLabel(text);
        l.setFont(Ui.FontSub);
        l.setForeground(Ui.TextSub);
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                l.setText("<html><u>" + text + "</u></html>");
            }

            @Override
            public void mouseExited(MouseEvent e) {
                l.setText(text);
            }
        });
        return l;
    }

    private void setError(String text, Color color) {
        error.setForeground(color);
        error.setText(text == null || text.isEmpty() ? "" : Ui.toHtml(text, 270));
    }

    /** 結果 (OK ならログイン成功)。 */
    public DialogResult getDialogResult() {
        return dialogResult;
    }

    /** 閉じたとき (C# の FormClosed)。 */
    public void onFormClosed(Runnable handler) {
        closedHandlers.add(handler);
    }

    /** 画面を出す (C# の Show)。 */
    public void showWindow() {
        setVisible(true);
        toFront();
    }

    /** 閉じる (C# の Close)。 */
    public void closeWindow() {
        if (closed) return;
        closed = true;
        setVisible(false);
        dispose();
        for (var h : List.copyOf(closedHandlers)) h.run();
    }

    /**
     * 統制データベースから会社の一覧を読む。
     * 読めない場合は、いま繋がっているデータベースを 1 社として扱い、
     * グループ会社を使わない従来どおりの動きにする。
     */
    private void loadCompanies() {
        try {
            companies = session.companies.listCompanies();
        } catch (Exception ex) {
            companies = new ArrayList<>();
            setError("会社の一覧を読めませんでした。単独のデータベースとして開きます。\n" + ex.getMessage(), Ui.Warning);
        }

        company.clearItems();
        for (var c : companies) company.addItems(c.companyName + (c.isParent ? "  (親会社)" : ""));

        if (companies.isEmpty()) {
            company.addItems("(既定のデータベース)");
            company.setSelectedIndex(0);
            company.setEnabled(false);
            return;
        }

        var defaultCode = session.settings.defaultCompanyCode;
        int index = -1;
        for (int i = 0; i < companies.size(); i++) {
            if (companies.get(i).companyCode.equalsIgnoreCase(defaultCode == null ? "" : defaultCode)) {
                index = i;
                break;
            }
        }

        company.setSelectedIndex(index >= 0 ? index : 0);
        company.setEnabled(companies.size() > 1);
    }

    /** 選ばれている会社。単独運用のときは null。 */
    private Company selectedCompany() {
        int i = company.getSelectedIndex();
        return !companies.isEmpty() && i >= 0 && i < companies.size() ? companies.get(i) : null;
    }

    /**
     * 認証の前に、選ばれた会社のデータベースへ接続を切り替える。
     * 切り替えに失敗したら、その理由を画面に出して認証へ進まない。
     */
    private boolean switchToSelectedCompany() {
        var c = selectedCompany();
        if (c == null) return true;

        if (session.currentCompany != null && session.currentCompany.companyCode.equals(c.companyCode)) return true;

        var err = session.companies.testCompany(c);
        if (err != null) {
            setError(c.companyName + " のデータベースに接続できません。\n" + err, Ui.Danger);
            return false;
        }

        session.switchCompany(c);
        return true;
    }

    /** Entra ID でサインインし、対応する利用者に突き合わせる。 */
    private void tryEntraLogin() {
        setError("", Ui.Danger);

        if (entraButton != null) {
            entraButton.setEnabled(false);
            entraButton.setText("サインインしています...");
        }

        if (!switchToSelectedCompany()) {
            resetEntraButton();
            return;
        }

        // サインイン (ブラウザが開く) は時間がかかるので、画面を止めないよう別スレッドで待つ
        new SwingWorker<EntraSignIn, Void>() {
            @Override
            protected EntraSignIn doInBackground() {
                return session.entra.signIn();
            }

            @Override
            protected void done() {
                try {
                    var signIn = get();
                    var result = session.auth.loginWithEntra(signIn, session.entra.autoLinkByEmail());

                    // 対応する利用者がいない場合は、その場で紐づけられるようにする
                    if (result.needsLink) {
                        setError(result.errorMessage, Ui.Danger);

                        var link = new EntraLinkForm(session, signIn);
                        if (link.showDialog(LoginForm.this) == DialogResult.OK && link.linkedUser() != null) {
                            setError("", Ui.Danger);
                            session.setUser(link.linkedUser());
                            dialogResult = DialogResult.OK;
                            closeWindow();
                        }
                        return;
                    }

                    loginResultHandler(result);
                } catch (Exception ex) {
                    Throwable cause = ex instanceof java.util.concurrent.ExecutionException && ex.getCause() != null ? ex.getCause() : ex;
                    if (cause instanceof BusinessException) setError(cause.getMessage(), Ui.Danger);
                    else setError("サインインに失敗しました : " + cause.getMessage(), Ui.Danger);
                } finally {
                    resetEntraButton();
                }
            }
        }.execute();
    }

    private void resetEntraButton() {
        if (entraButton != null && isDisplayable()) {
            entraButton.setEnabled(true);
            entraButton.setText("Microsoft アカウントでサインイン");
        }
    }

    /** ログインボタンの処理 (テストからも呼ぶ)。 */
    public void tryLogin() {
        setError("", Ui.Danger);

        try {
            if (!switchToSelectedCompany()) return;

            loginResultHandler(session.auth.login(loginId.getText(), new String(password.getPassword())));
        } catch (Exception ex) {
            setError("接続エラー : " + ex.getMessage(), Ui.Danger);
        }
    }

    private void loginResultHandler(LoginResult result) {
        if (!result.success || result.user == null) {
            setError(result.errorMessage, Ui.Danger);
            password.setText("");
            password.requestFocusInWindow();
            return;
        }

        session.setUser(result.user);
        dialogResult = DialogResult.OK;
        closeWindow();
    }

    /*--- テスト用 ---*/

    public void setCredentials(String id, String pw) {
        loginId.setText(id);
        password.setText(pw);
    }

    public void selectCompany(int index) {
        company.setSelectedIndex(index);
    }

    public String errorText() {
        return error.getText();
    }

    JComponent contentForTest() {
        return content;
    }
}
