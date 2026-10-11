package kikan.core.services;

import kikan.TestDb;
import kikan.core.models.Evidence;
import kikan.core.models.EvidenceSource;
import kikan.core.models.EvidenceStorage;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static kikan.core.services.G1aTestData.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 証憑の登録・検証・フォルダのロック (EvidenceService)。
 * C# の FeatureAndRequestTests.EvidenceTests と DatabaseIntegrationTests の証憑の部分、
 * およびテスト用 DB (保管先は一時フォルダ) での登録 → 検証 → ロック → 解除 → 登録解除。
 */
class EvidenceServiceTest {

    /*================================================================
     * C# FeatureAndRequestTests.EvidenceTests
     *==============================================================*/

    @Nested
    class EvidenceTests {
        @Test
        void 保管フォルダはシステムフォルダでなければロックできる() throws Exception {
            var dir = Path.of(System.getProperty("java.io.tmpdir"), "evidence_lock_" + UUID.randomUUID().toString().replace("-", ""));
            Files.createDirectories(dir);
            try {
                assertNull(EvidenceService.validateLockTarget(dir.toString()));
            } finally {
                deleteTree(dir);
            }
        }

        @Test
        void 存在しないフォルダはロックできない() {
            var dir = Path.of(System.getProperty("java.io.tmpdir"), "no_such_" + UUID.randomUUID().toString().replace("-", ""));
            assertNotNull(EvidenceService.validateLockTarget(dir.toString()));
        }

        @Test
        void 空のパスはロックできない() {
            assertNotNull(EvidenceService.validateLockTarget(""));
            assertNotNull(EvidenceService.validateLockTarget("   "));
        }

        /** C# の [InlineData(SpecialFolder.UserProfile / Desktop / MyDocuments / Windows)]。 */
        @ParameterizedTest
        @ValueSource(ints = {4, 5, 6, 0})
        void 個人やシステムの標準フォルダはロックできない(int index) {
            var path = EvidenceService.forbiddenFolders().get(index);
            Assumptions.assumeTrue(path != null && Files.isDirectory(Path.of(path)), "対象フォルダが存在しません。");

            var error = EvidenceService.validateLockTarget(path);
            assertNotNull(error);
            assertTrue(error.startsWith("システムまたは個人の標準フォルダはロックできません。"), error);
        }

        @Test
        void ドライブ直下はロックできない() {
            var root = Path.of("").toAbsolutePath().getRoot();
            Assumptions.assumeTrue(root != null, "ドライブを特定できません。");
            assertEquals("ドライブ直下のフォルダはロックできません。", EvidenceService.validateLockTarget(root.toString()));
        }

        @Test
        void 同じ内容のファイルは同じハッシュになる() throws Exception {
            var a = Files.createTempFile("ev", ".txt");
            var b = Files.createTempFile("ev", ".txt");
            try {
                Files.writeString(a, "領収書 1,580円", StandardCharsets.UTF_8);
                Files.writeString(b, "領収書 1,580円", StandardCharsets.UTF_8);
                assertEquals(EvidenceService.computeSha256(a.toString()), EvidenceService.computeSha256(b.toString()));

                Files.writeString(b, "領収書 1,590円", StandardCharsets.UTF_8);
                assertNotEquals(EvidenceService.computeSha256(a.toString()), EvidenceService.computeSha256(b.toString()));
            } finally {
                Files.deleteIfExists(a);
                Files.deleteIfExists(b);
            }
        }

        @Test
        void ハッシュは大文字の16進64桁() throws Exception {
            var a = Files.createTempFile("ev", ".txt");
            try {
                Files.writeString(a, "abc", StandardCharsets.UTF_8);
                // C# の Convert.ToHexString(SHA256.HashData(...)) と同じ
                assertEquals("BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD", EvidenceService.computeSha256(a.toString()));
            } finally {
                Files.deleteIfExists(a);
            }
        }

        @Test
        void ファイルサイズの表示を単位付きで整形する() {
            assertEquals("512 B", ev(512).sizeText());
            assertEquals("1.5 KB", ev(1536).sizeText());
            assertEquals("2.5 MB", ev(1024 * 1024 * 5 / 2).sizeText());
        }

        @Test
        void 登録方法の表示名を返す() {
            var c = new Evidence();
            c.storageMode = EvidenceStorage.Copy;
            assertEquals("保管フォルダへ取込", c.storageModeName());
            var l = new Evidence();
            l.storageMode = EvidenceStorage.Link;
            assertEquals("元の場所を参照", l.storageModeName());
        }

        private static Evidence ev(long size) {
            var e = new Evidence();
            e.fileSize = size;
            return e;
        }
    }

    /*================================================================
     * C# DatabaseIntegrationTests (本番 DB を読むだけ)
     *==============================================================*/

    @Test
    void 証憑の登録内容に矛盾がない() {
        var broken = TestDb.production().query("""
                SELECT FileName FROM dbo.t_evidence
                WHERE FileSize <= 0 OR LEN(Sha256) <> 64 OR LEN(FilePath) = 0 OR LEN(FolderPath) = 0;""",
                r -> r.getString(0));
        assertEquals(List.of(), broken);
    }

    /*================================================================
     * テスト用 DB : 登録 → 検証 → ロック → 解除 → 登録解除
     *==============================================================*/

    @Test
    void 取り込んだ証憑は読み取り専用になり改ざんを検知できる() throws Exception {
        var store = tempDir("g1a_store");
        var src = tempDir("g1a_src");
        try {
            var file = src.resolve("領収書:1.pdf".replace(":", "_"));
            Files.writeString(file, "receipt", StandardCharsets.UTF_8);
            var reqId = newExpenseDraft("G1a 証憑", 1100);
            var svc = evidence(store);
            var yamada = user("yamada");

            var e = svc.register(yamada, EvidenceSource.ExpenseRequest, reqId, null, file.toString());
            assertEquals("領収書_1.pdf", e.fileName);
            assertEquals(EvidenceStorage.Copy, e.storageMode);
            assertEquals(7, e.fileSize);
            assertEquals(64, e.sha256.length());
            assertEquals(store.resolve("expense").resolve(String.format("%08d", reqId)).toString(), e.folderPath);
            assertTrue(Path.of(e.filePath).getFileName().toString().matches("\\d{17}_領収書_1\\.pdf"), e.filePath);
            assertFalse(Files.isWritable(Path.of(e.filePath)), "読み取り専用になっていない");
            assertEquals("山田 一郎", e.registeredByName);
            assertEquals(1, svc.countFor(EvidenceSource.ExpenseRequest, reqId));

            var ok = svc.verify(e);
            assertTrue(ok.isHealthy());
            assertEquals("登録時と同一のファイルです。", ok.message);

            // 中身を書き換える → 不一致
            Path.of(e.filePath).toFile().setWritable(true);
            Files.writeString(Path.of(e.filePath), "changed", StandardCharsets.UTF_8);
            var bad = svc.verifyAll(EvidenceSource.ExpenseRequest, reqId).get(0);
            assertFalse(bad.isHealthy());
            assertEquals("登録時からファイルの内容が変わっています。", bad.message);

            // 消す → 見つからない
            Files.delete(Path.of(e.filePath));
            var missing = svc.verify(svc.get(e.evidenceId));
            assertFalse(missing.fileExists);
            assertEquals("ファイルが見つかりません。移動または削除された可能性があります。", missing.message);

            svc.remove(yamada, e.evidenceId);
            assertEquals(0, svc.countFor(EvidenceSource.ExpenseRequest, reqId));
        } finally {
            deleteTree(store);
            deleteTree(src);
        }
    }

    @Test
    void 元の場所を参照する登録と入力チェック() throws Exception {
        var store = tempDir("g1a_store");
        var src = tempDir("g1a_src");
        try {
            var file = src.resolve("invoice.png");
            Files.write(file, new byte[] {1, 2, 3});
            var reqId = newRingiDraft("G1a 証憑 LINK", 10_000);
            var svc = evidence(store);
            var yamada = user("yamada");

            var e = svc.register(yamada, EvidenceSource.GeneralRequest, reqId, null, file.toString(), EvidenceStorage.Link, "原本は共有フォルダ");
            assertEquals(file.toAbsolutePath().toString(), e.filePath);
            assertEquals(src.toAbsolutePath().toString(), e.folderPath);
            assertEquals("原本は共有フォルダ", e.remarks);
            assertEquals("general", Path.of(svc.getStorageFolder(EvidenceSource.GeneralRequest, reqId)).getParent().getFileName().toString());
            assertEquals(List.of(e.evidenceId), svc.list(EvidenceSource.GeneralRequest, reqId).stream().map(x -> x.evidenceId).toList());

            var empty = src.resolve("empty.txt");
            Files.createFile(empty);
            var ex = assertThrows(BusinessException.class, () -> svc.register(yamada, EvidenceSource.GeneralRequest, reqId, null, empty.toString()));
            assertEquals("サイズが 0 バイトのファイルは登録できません。", ex.getMessage());

            var none = src.resolve("none.pdf").toString();
            var ex2 = assertThrows(BusinessException.class, () -> svc.register(yamada, EvidenceSource.GeneralRequest, reqId, null, none));
            assertEquals("ファイルが見つかりません。\n" + none, ex2.getMessage());
        } finally {
            deleteTree(store);
            deleteTree(src);
        }
    }

    @Test
    void フォルダをロックすると拒否ACLが付き解除で外れる() throws Exception {
        var store = tempDir("g1a_store");
        var src = tempDir("g1a_src");
        String folder = null;
        var svc = evidence(store);
        Evidence e = null;
        try {
            var file = src.resolve("lock.pdf");
            Files.writeString(file, "lock", StandardCharsets.UTF_8);
            var reqId = newExpenseDraft("G1a 証憑 ロック", 1100);
            var yamada = user("yamada");

            e = svc.register(yamada, EvidenceSource.ExpenseRequest, reqId, 1, file.toString());
            folder = e.folderPath;
            assertEquals(1, e.lineNo);
            assertFalse(EvidenceService.isFolderLockedOnDisk(folder));

            // ロックは登録した本人でもできる
            svc.lockFolder(yamada, e.evidenceId);
            var locked = svc.get(e.evidenceId);
            assertTrue(locked.isFolderLocked);
            assertNotNull(locked.lockedAt);
            assertTrue(EvidenceService.isFolderLockedOnDisk(folder), "拒否 ACL が付いていない");

            var ex = assertThrows(BusinessException.class, () -> svc.lockFolder(yamada, locked.evidenceId));
            assertEquals("このフォルダは既にロックされています。", ex.getMessage());
            var ex2 = assertThrows(BusinessException.class, () -> svc.remove(yamada, locked.evidenceId));
            assertEquals("フォルダがロックされています。先にロックを解除してください。", ex2.getMessage());

            // 解除は経理・管理者だけ。理由が必要
            var ex3 = assertThrows(BusinessException.class, () -> svc.unlockFolder(yamada, locked.evidenceId, "理由"));
            assertEquals("証憑フォルダのロックを操作する権限がありません。経理担当者に依頼してください。", ex3.getMessage());
            var ex4 = assertThrows(BusinessException.class, () -> svc.unlockFolder(user("keiri"), locked.evidenceId, " "));
            assertEquals("ロック解除の理由を入力してください。", ex4.getMessage());

            svc.unlockFolder(user("keiri"), locked.evidenceId, "差し替えのため");
            var unlocked = svc.get(e.evidenceId);
            assertFalse(unlocked.isFolderLocked);
            assertNull(unlocked.lockedAt);
            assertFalse(EvidenceService.isFolderLockedOnDisk(folder), "拒否 ACL が残っている");

            var ex5 = assertThrows(BusinessException.class, () -> svc.unlockFolder(user("keiri"), locked.evidenceId, "再度"));
            assertEquals("このフォルダはロックされていません。", ex5.getMessage());
        } finally {
            if (folder != null && EvidenceService.isFolderLockedOnDisk(folder)) {
                new ProcessBuilder("icacls", folder, "/remove:d", "*S-1-5-32-545").start().waitFor();
            }
            deleteTree(store);
            deleteTree(src);
        }
    }
}
