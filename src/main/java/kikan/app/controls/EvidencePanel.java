package kikan.app.controls;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.forms.CommentForm;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.GridColumn;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Evidence;
import kikan.core.models.EvidenceStorage;
import kikan.core.services.EvidenceService;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.Color;
import java.awt.Desktop;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * 証憑 (領収書・請求書などの添付) の一覧と操作。
 *
 * 申請がまだ保存されていない (SourceId = 0) 状態でも追加操作を受け付け、
 * 保存後に {@link #commitPending(int)} でまとめて登録する。
 */
public final class EvidencePanel extends WPanel {

    private final Session session;
    private final String sourceType;

    private final DataGridView grid = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontSub, Ui.TextSub);

    private final JButton add;
    private final JButton open;
    private final JButton openFolder;
    private final JButton remove;
    private final JButton lock;
    private final JButton unlock;
    private final JButton verify;

    private int sourceId;
    private final List<PendingEvidence> pending = new ArrayList<>();

    private record PendingEvidence(String filePath, String storageMode, boolean lockAfter, String remarks) { }

    public EvidencePanel(Session session, String sourceType) {
        this.session = session;
        this.sourceType = sourceType;

        dock(Dock.FILL);
        setBackground(Color.WHITE);

        grid.columns.addRange(
                Ui.col("FileName", "ファイル名", 220),
                Ui.col("Mode", "登録方法", 130),
                Ui.col("Size", "サイズ", 80, true),
                Ui.col("Lock", "フォルダ", 90),
                Ui.col("RegisteredBy", "登録者", 90),
                Ui.col("RegisteredAt", "登録日時", 130),
                Ui.col("Path", "保存先", 300),
                Ui.col("State", "状態", 200));
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) openFile(); });

        add = Ui.primaryButton("証憑を添付", 110);
        add.addActionListener(e -> addEvidence());

        open = Ui.normalButton("開く", 80);
        open.addActionListener(e -> openFile());

        openFolder = Ui.normalButton("フォルダを開く", 120);
        openFolder.addActionListener(e -> openFolder());

        remove = Ui.normalButton("登録解除", 90);
        remove.addActionListener(e -> removeEvidence());

        lock = Ui.normalButton("フォルダをロック", 130);
        lock.addActionListener(e -> lockFolder());

        unlock = Ui.normalButton("ロック解除", 100);
        unlock.addActionListener(e -> unlockFolder());

        verify = Ui.normalButton("整合性チェック", 120);
        verify.addActionListener(e -> verify());

        // ボタン列は幅に合わせて折り返し、行数に合わせて高さが伸びる (C# は高さ 84 固定で、狭いと 3 行目が切れていた)
        buttons = new WrapFlowPanel().dock(Dock.BOTTOM).back(Color.WHITE).padding(0, 8, 0, 0);
        buttons.addAll(add, open, openFolder, remove, lock, unlock, verify);

        summaryPanel = new WPanel().dock(Dock.BOTTOM).height(22).back(Color.WHITE);
        Win.add(summaryPanel, summary, 2, 3);

        buildCompactBar();

        add(grid);
        add(summaryPanel);
        add(buttons);
        add(compactBar);
        compactBar.setVisible(false);

        // C# 版の不具合を修正: ボタンの有効・無効が再読込のときしか更新されず、行を選び直しても変わらなかった
        grid.onSelectionChanged(this::updateButtons);
    }

    /*================================================================
     * 小さな枠に入れたとき (高さが足りないとき) の 1 行の操作列
     *==============================================================*/

    /** 一覧に最低限残す高さ (見出し + 2 行)。 */
    static final int MinGridHeight = 32 + 26 * 2;

    private final WrapFlowPanel buttons;
    private final WPanel summaryPanel;
    private final FlowPanel compactBar = new FlowPanel().dock(Dock.BOTTOM).wrap(false).back(Color.WHITE).padding(0, 2, 0, 0);
    private final JButton compactAdd = Ui.primaryButton("証憑を添付", 96);
    private final JButton compactOpen = Ui.normalButton("開く", 56);
    private final JButton compactMore = Ui.normalButton("操作 ▼", 76);
    private final JLabel compactSummary = Ui.label("", Ui.FontSub, Ui.TextSub);
    private boolean compactMode;

    private void buildCompactBar() {
        for (var b : new JButton[] {compactAdd, compactOpen, compactMore}) {
            Win.height(b, 24);
            Win.margin(b, 0, 0, 4, 0);
        }
        Win.margin(compactSummary, 6, 4, 0, 0);
        compactAdd.addActionListener(e -> addEvidence());
        compactOpen.addActionListener(e -> openFile());
        compactMore.setToolTipText("フォルダを開く・登録解除・フォルダのロック・整合性チェック");
        compactMore.addActionListener(e -> {
            var menu = new JPopupMenu();
            for (var b : new JButton[] {openFolder, remove, lock, unlock, verify}) {
                var item = new JMenuItem(b.getText());
                item.setFont(Ui.FontBase);
                item.setEnabled(b.isEnabled());
                item.addActionListener(ev -> b.doClick());
                menu.add(item);
            }
            menu.show(compactMore, 0, compactMore.getHeight());
        });
        compactBar.addAll(compactAdd, compactOpen, compactMore, compactSummary);
    }

    /**
     * 高さが足りないとき (小さなカードに入れたとき) は、ボタン列と件数を 1 行の操作列にまとめて一覧の高さを確保する。
     * C# 版はボタン列 (84) と件数 (22) が一覧を覆い、高さ 132 程度のカードでは一覧が見えなかった。
     */
    @Override
    public void doLayout() {
        if (getHeight() > 0) {
            var in = getInsets();
            int inner = getHeight() - in.top - in.bottom;
            boolean compact = inner < Win.heightOf(buttons) + 22 + MinGridHeight;
            if (compact != compactMode) {
                compactMode = compact;
                buttons.setVisible(!compact);
                summaryPanel.setVisible(!compact);
                compactBar.setVisible(compact);
                // 狭い枠では横スクロールの帯で一覧が隠れないよう、ファイル名とフォルダの状態だけを出し、見出しも低くする
                for (var name : new String[] {"Mode", "Size", "RegisteredBy", "RegisteredAt", "Path", "State"})
                    grid.columns.get(name).setVisible(!compact);
                grid.columns.get("FileName").autoSizeMode = compact ? GridColumn.AutoSize.FILL : GridColumn.AutoSize.NONE;
                grid.setColumnHeadersHeight(compact ? 24 : 32);
                grid.columns.get("FileName").setWidth(220);
            }
        }
        super.doLayout();
    }

    /** 1 行の操作列にまとめているか (テスト用)。 */
    public boolean isCompactMode() {
        return compactMode;
    }

    /** 編集不可にする (承認済みの申請など)。 */
    public boolean readOnlyMode;

    public boolean hasPending() {
        return !pending.isEmpty();
    }

    /** 表示対象を設定する。保存前は 0 を渡す。 */
    public void bind(int sourceId) {
        this.sourceId = sourceId;
        reload();
    }

    /** 保存後に、保留中の添付をまとめて登録する。 */
    public void commitPending(int sourceId) {
        this.sourceId = sourceId;
        if (pending.isEmpty()) return;

        var failures = new ArrayList<String>();

        for (var p : List.copyOf(pending)) {
            try {
                var ev = session.evidence.register(
                        session.currentUser(), sourceType, sourceId, null, p.filePath(), p.storageMode(), p.remarks());

                if (p.lockAfter()) session.evidence.lockFolder(session.currentUser(), ev.evidenceId);
            } catch (Exception ex) {
                failures.add(Path.of(p.filePath()).getFileName() + " : " + ex.getMessage());
            }
        }

        pending.clear();

        if (!failures.isEmpty())
            Ui.warn(this, "一部の証憑を登録できませんでした。\n\n" + String.join("\n", failures));

        reload();
    }

    /*================================================================
     * 表示
     *==============================================================*/

    public void reload() {
        grid.rows.clear();

        List<Evidence> registered = new ArrayList<>();
        if (sourceId > 0) {
            try {
                registered = session.evidence.list(sourceType, sourceId);
            } catch (Exception ex) {
                Ui.showException(this, ex);
            }
        }

        for (var e : registered) {
            var state = e.exists() ? "" : "ファイルが見つかりません";
            var i = grid.rows.add(
                    e.fileName, e.storageModeName(), e.sizeText(),
                    e.isFolderLocked ? "ロック中" : "―",
                    e.registeredByName != null ? e.registeredByName : "", Fmt.d(e.registeredAt, "yyyy/MM/dd HH:mm"),
                    e.filePath, state);
            grid.rows.get(i).tag = e;

            if (e.isFolderLocked) grid.rows.get(i).cells("Lock").style().foreColor = Ui.Accent;
            if (!e.exists()) grid.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }

        for (var p : pending) {
            var info = new File(p.filePath());
            var i = grid.rows.add(
                    info.getName(),
                    EvidenceStorage.Copy.equals(p.storageMode()) ? "保管フォルダへ取込" : "元の場所を参照",
                    info.isFile() ? Fmt.n(info.length() / 1024.0, "0.#") + " KB" : "",
                    p.lockAfter() ? "保存後にロック" : "―",
                    session.currentUser().userName, "(保存時に登録)",
                    p.filePath(), "保存すると登録されます");
            grid.rows.get(i).tag = p;
            grid.rows.get(i).defaultCellStyle.foreColor = Ui.Warning;
        }

        var locked = registered.stream().filter(e -> e.isFolderLocked).count();
        var summaryText = (sourceId == 0 && !pending.isEmpty()
                ? "添付予定 " + pending.size() + " 件 (申請を保存すると登録されます)"
                : "登録済み " + registered.size() + " 件" +
                  (locked > 0 ? " / フォルダロック " + locked + " 件" : "") +
                  (!pending.isEmpty() ? " / 添付予定 " + pending.size() + " 件" : ""));
        summary.setText(summaryText);
        compactSummary.setText(summaryText);
        compactSummary.setToolTipText(summaryText);
        grid.refresh();

        updateButtons();
    }

    private void updateButtons() {
        var selected = grid.currentTag();
        var evidence = selected instanceof Evidence ev ? ev : null;

        add.setEnabled(!readOnlyMode);
        compactAdd.setEnabled(!readOnlyMode);
        open.setEnabled(selected != null);
        compactOpen.setEnabled(selected != null);
        openFolder.setEnabled(selected != null);
        remove.setEnabled(!readOnlyMode && selected != null);
        lock.setEnabled(evidence != null && !evidence.isFolderLocked);
        unlock.setEnabled(evidence != null && evidence.isFolderLocked && session.currentUser().isAccountingStaff());
        verify.setEnabled(sourceId > 0);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void addEvidence() {
        var files = FileDialogs.openMany(this, "証憑ファイルの選択",
                "証憑ファイル (*.pdf;*.jpg;*.jpeg;*.png;*.tif;*.tiff;*.xlsx;*.docx)|"
                        + "*.pdf;*.jpg;*.jpeg;*.png;*.tif;*.tiff;*.xlsx;*.docx|すべてのファイル (*.*)|*.*", null);
        if (files.isEmpty()) return;

        var fileNames = files.stream().map(Path::toString).toArray(String[]::new);
        var opt = new EvidenceAddForm(session, fileNames);
        if (opt.showDialog(this) != DialogResult.OK) return;

        addFiles(fileNames, opt.storageMode(), opt.lockFolder(), opt.remarks());
    }

    /**
     * 選ばれたファイルを登録する (保存前なら保留にする)。
     * C# では AddEvidence の後半。ファイル選択の画面を通さずにテストから呼べるよう分けた。
     */
    public void addFiles(String[] fileNames, String storageMode, boolean lockFolder, String remarks) {
        for (var path : fileNames) {
            if (sourceId > 0) {
                try {
                    var ev = session.evidence.register(
                            session.currentUser(), sourceType, sourceId, null, path, storageMode, remarks);

                    if (lockFolder) session.evidence.lockFolder(session.currentUser(), ev.evidenceId);
                } catch (Exception ex) {
                    Ui.showException(this, ex);
                }
            } else {
                pending.add(new PendingEvidence(path, storageMode, lockFolder, remarks));
            }
        }

        reload();
    }

    private void removeEvidence() {
        var tag = grid.currentTag();

        if (tag instanceof PendingEvidence p) {
            pending.remove(p);
            reload();
            return;
        }

        if (!(tag instanceof Evidence e)) {
            Ui.warn(this, "対象の証憑を選択してください。");
            return;
        }

        if (!Ui.confirm(this, e.fileName + "\n\nこの証憑の登録を解除しますか?\n(ファイルの実体は削除しません)")) return;

        try {
            session.evidence.remove(session.currentUser(), e.evidenceId);
            reload();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void openFile() {
        var tag = grid.currentTag();
        String path = tag instanceof Evidence e ? e.filePath
                : tag instanceof PendingEvidence p ? p.filePath()
                : null;

        if (path == null) { Ui.warn(this, "対象の証憑を選択してください。"); return; }
        if (!isFile(path)) { Ui.warn(this, "ファイルが見つかりません。\n" + path); return; }

        try {
            Desktop.getDesktop().open(new File(path));
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void openFolder() {
        var tag = grid.currentTag();
        String path = tag instanceof Evidence e ? e.folderPath
                : tag instanceof PendingEvidence p ? parentOf(p.filePath())
                : null;

        if (path == null || path.isEmpty() || !isDirectory(path)) {
            Ui.warn(this, "フォルダが見つかりません。");
            return;
        }

        try {
            Desktop.getDesktop().open(new File(path));
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void lockFolder() {
        if (!(grid.currentTag() instanceof Evidence e)) { Ui.warn(this, "対象の証憑を選択してください。"); return; }

        var error = EvidenceService.validateLockTarget(e.folderPath);
        if (error != null) { Ui.warn(this, error); return; }

        var count = isDirectory(e.folderPath) ? countFiles(e.folderPath) : 0;

        if (!Ui.confirm(this,
                "次のフォルダをロックします。\n\n" + e.folderPath + "\n(このフォルダ内 " + count + " ファイル)\n\n" +
                "・Users グループに対して、書き込み・削除・属性変更を拒否します\n" +
                "・フォルダ内のファイルも同じ設定を継承します\n" +
                "・解除は経理・システム管理者のみ行えます\n\n実行してよろしいですか?", "フォルダのロック")) return;

        try {
            session.evidence.lockFolder(session.currentUser(), e.evidenceId);
            Ui.info(this, "フォルダをロックしました。");
            reload();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void unlockFolder() {
        if (!(grid.currentTag() instanceof Evidence e)) { Ui.warn(this, "対象の証憑を選択してください。"); return; }

        var dlg = new CommentForm("フォルダのロック解除",
                e.folderPath + "\n\nロックを解除する理由を入力してください。(監査ログに記録されます)",
                true, "解除する");
        if (dlg.showDialog(this) != DialogResult.OK) return;

        try {
            session.evidence.unlockFolder(session.currentUser(), e.evidenceId, dlg.comment());
            Ui.info(this, "ロックを解除しました。");
            reload();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void verify() {
        if (sourceId == 0) return;

        try {
            var results = session.evidence.verifyAll(sourceType, sourceId);
            if (results.isEmpty()) { Ui.info(this, "登録されている証憑がありません。"); return; }

            for (var row : grid.rows) {
                if (!(row.tag instanceof Evidence e)) continue;
                var r = results.stream().filter(x -> x.evidence.evidenceId == e.evidenceId).findFirst().orElse(null);
                if (r == null) continue;

                row.cells("State").setValue(r.message);
                row.cells("State").style().foreColor = r.isHealthy() ? Ui.Accent : Ui.Danger;
            }
            grid.refresh();

            var bad = results.stream().filter(r -> !r.isHealthy()).count();
            if (bad == 0) Ui.info(this, results.size() + " 件すべて、登録時と同一のファイルであることを確認しました。");
            else Ui.warn(this, results.size() + " 件中 " + bad + " 件に問題があります。一覧の「状態」列を確認してください。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    /** 一覧 (テストで中身を確かめるため)。 */
    public DataGridView grid() {
        return grid;
    }

    /** 一覧の下の件数表示。 */
    public String summaryText() {
        return summary.getText();
    }

    /** 整合性チェックのボタンの処理 (テストから呼ぶ)。 */
    public void runVerify() {
        verify();
    }

    /*--- 補助 ---*/

    private static boolean isFile(String path) {
        try {
            return Files.isRegularFile(Path.of(path));
        } catch (Exception ex) {
            return false;
        }
    }

    static boolean isDirectory(String path) {
        try {
            return path != null && Files.isDirectory(Path.of(path));
        } catch (Exception ex) {
            return false;
        }
    }

    static String parentOf(String path) {
        try {
            var parent = Path.of(path).getParent();
            return parent == null ? null : parent.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    /** C# の Directory.GetFiles(folder).Length (直下のファイルの数)。 */
    static int countFiles(String folder) {
        try (Stream<Path> s = Files.list(Path.of(folder))) {
            return (int) s.filter(Files::isRegularFile).count();
        } catch (Exception ex) {
            return 0;
        }
    }
}
