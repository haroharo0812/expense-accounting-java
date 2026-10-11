package kikan.core.data;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 実行フォルダ (C# の AppContext.BaseDirectory にあたる)。
 *
 * 配布では JAR の置き場所 (jpackage の app フォルダ)。
 * 開発中 (target/classes から動かす) はプロジェクトの直下。
 * システムプロパティ kikan.home で明示的に指定もできる。
 */
public final class AppPaths {
    private AppPaths() { }

    private static Path cached;

    public static synchronized Path baseDirectory() {
        if (cached != null) return cached;

        var prop = System.getProperty("kikan.home");
        if (prop != null && !prop.isBlank()) {
            cached = Path.of(prop).toAbsolutePath();
            return cached;
        }

        try {
            var src = AppPaths.class.getProtectionDomain().getCodeSource();
            if (src != null) {
                var loc = Path.of(src.getLocation().toURI()).toAbsolutePath();
                // target/classes (開発中) → プロジェクト直下
                if (Files.isDirectory(loc) && loc.getFileName() != null
                        && (loc.getFileName().toString().equals("classes") || loc.getFileName().toString().equals("test-classes"))) {
                    var target = loc.getParent();
                    cached = target != null && target.getParent() != null ? target.getParent() : loc;
                } else {
                    cached = Files.isDirectory(loc) ? loc : loc.getParent();
                }
                return cached;
            }
        } catch (Exception ignored) {
            // 取れなければ作業フォルダ
        }
        cached = Path.of("").toAbsolutePath();
        return cached;
    }
}
