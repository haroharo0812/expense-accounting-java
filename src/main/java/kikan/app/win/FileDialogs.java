package kikan.app.win;

import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Component;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.Window;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * ファイルの保存先・読み込み元を選ぶ画面 (C# の SaveFileDialog / OpenFileDialog / FolderBrowserDialog)。
 * Windows の標準の画面 (java.awt.FileDialog) を使う。
 *
 * <pre>
 * C#: using var dlg = new SaveFileDialog { Title = "CSV出力", Filter = "CSV ファイル (*.csv)|*.csv",
 *         FileName = "一覧.csv", InitialDirectory = folder };
 *     if (dlg.ShowDialog(this) != DialogResult.OK) return;  … dlg.FileName
 * Java: var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv", "一覧.csv", folder);
 *     if (path == null) return;  … path
 * </pre>
 * 選ばなかったときは null。
 */
public final class FileDialogs {
    private FileDialogs() { }

    private static Window windowOf(Component owner) {
        if (owner == null) return null;
        return owner instanceof Window w ? w : SwingUtilities.getWindowAncestor(owner);
    }

    /** C# の Filter ("説明|*.csv;*.txt|すべて|*.*") から最初の拡張子を取り出す。 */
    static List<String> extensions(String filter) {
        var list = new ArrayList<String>();
        if (filter == null) return list;
        var parts = filter.split("\\|");
        for (int i = 1; i < parts.length; i += 2) {
            for (var p : parts[i].split(";")) {
                var t = p.trim();
                if (t.startsWith("*.") && !t.equals("*.*")) list.add(t.substring(2).toLowerCase());
            }
        }
        return list;
    }

    private static FileDialog create(Component owner, String title, int mode) {
        var w = windowOf(owner);
        if (w instanceof Frame f) return new FileDialog(f, title, mode);
        if (w instanceof java.awt.Dialog d) return new FileDialog(d, title, mode);
        return new FileDialog((Frame) null, title, mode);
    }

    /** 保存先を選ぶ。拡張子が無ければ Filter の最初の拡張子を付ける。 */
    public static Path save(Component owner, String title, String filter, String fileName, String initialDirectory) {
        var dlg = create(owner, title, FileDialog.SAVE);
        if (initialDirectory != null && !initialDirectory.isBlank()) dlg.setDirectory(initialDirectory);
        if (fileName != null) dlg.setFile(fileName);
        dlg.setVisible(true);
        if (dlg.getFile() == null) return null;
        var path = Path.of(dlg.getDirectory(), dlg.getFile());
        var exts = extensions(filter);
        var name = path.getFileName().toString();
        if (!exts.isEmpty() && !name.contains(".")) path = path.resolveSibling(name + "." + exts.get(0));
        return path;
    }

    public static Path save(Component owner, String title, String filter, String fileName, Path initialDirectory) {
        return save(owner, title, filter, fileName, initialDirectory == null ? null : initialDirectory.toString());
    }

    /** 読み込むファイルを 1 つ選ぶ。 */
    public static Path open(Component owner, String title, String filter, String initialDirectory) {
        var exts = extensions(filter);
        var dlg = create(owner, title, FileDialog.LOAD);
        if (initialDirectory != null && !initialDirectory.isBlank()) dlg.setDirectory(initialDirectory);
        if (!exts.isEmpty()) dlg.setFile(String.join(";", exts.stream().map(e -> "*." + e).toList()));
        dlg.setVisible(true);
        if (dlg.getFile() == null) return null;
        return Path.of(dlg.getDirectory(), dlg.getFile());
    }

    /** 読み込むファイルを複数選ぶ (C# の Multiselect = true)。 */
    public static List<Path> openMany(Component owner, String title, String filter, String initialDirectory) {
        var exts = extensions(filter);
        var dlg = create(owner, title, FileDialog.LOAD);
        dlg.setMultipleMode(true);
        if (initialDirectory != null && !initialDirectory.isBlank()) dlg.setDirectory(initialDirectory);
        if (!exts.isEmpty()) dlg.setFile(String.join(";", exts.stream().map(e -> "*." + e).toList()));
        dlg.setVisible(true);
        var list = new ArrayList<Path>();
        for (File f : dlg.getFiles()) list.add(f.toPath());
        return list;
    }

    /** フォルダを選ぶ (C# の FolderBrowserDialog)。 */
    public static Path folder(Component owner, String description, String initialDirectory) {
        var ch = new JFileChooser();
        ch.setDialogTitle(description);
        ch.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (initialDirectory != null && !initialDirectory.isBlank() && Files.isDirectory(Path.of(initialDirectory))) {
            ch.setCurrentDirectory(new File(initialDirectory));
        }
        if (ch.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) return null;
        return ch.getSelectedFile().toPath();
    }

    /** JFileChooser 用の絞り込み (必要な画面だけ)。 */
    public static FileNameExtensionFilter filterOf(String filter) {
        var exts = extensions(filter);
        var parts = filter == null ? new String[0] : filter.split("\\|");
        return exts.isEmpty() ? null : new FileNameExtensionFilter(parts.length > 0 ? parts[0] : "", exts.toArray(String[]::new));
    }
}
