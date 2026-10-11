package kikan.core.services;

import kikan.TestDb;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.HexFormat;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** C# 版 DomainTests.cs の PasswordHasherTests と、C# 版が DB に入れたハッシュとの互換の確認。 */
class PasswordHasherTest {

    @Test
    void 作成したハッシュは同じパスワードで検証できる() {
        var hs = PasswordHasher.create("Pass#2026");

        assertEquals(PasswordHasher.KeySize, hs.hash().length);
        assertEquals(PasswordHasher.SaltSize, hs.salt().length);
        assertTrue(PasswordHasher.verify("Pass#2026", hs.hash(), hs.salt()));
    }

    @Test
    void 誤ったパスワードは検証に失敗する() {
        var hs = PasswordHasher.create("Pass#2026");

        assertFalse(PasswordHasher.verify("pass#2026", hs.hash(), hs.salt()));
        assertFalse(PasswordHasher.verify("", hs.hash(), hs.salt()));
        assertFalse(PasswordHasher.verify("Pass#2027", hs.hash(), hs.salt()));
    }

    @Test
    void ソルトが異なればハッシュも異なる() {
        var a = PasswordHasher.create("Pass#2026");
        var b = PasswordHasher.create("Pass#2026");

        assertFalse(Arrays.equals(a.salt(), b.salt()));
        assertFalse(Arrays.equals(a.hash(), b.hash()));
    }

    @ParameterizedTest
    @CsvSource(value = {
        "Pass#2026, NULL",
        "Abcd1234, NULL",
        "short1A, パスワードは8文字以上にしてください。",
        "'', パスワードを入力してください。",
        "alllowercase, 英大文字・英小文字・数字・記号のうち3種類以上を含めてください。",
        "12345678, 英大文字・英小文字・数字・記号のうち3種類以上を含めてください。",
    }, nullValues = "NULL")
    void パスワード強度を判定する(String password, String expected) {
        assertEquals(expected, PasswordHasher.validateStrength(password));
    }

    /*--- C# 版との互換 ---*/

    /**
     * RFC 7914 (scrypt) 11 章にある PBKDF2-HMAC-SHA256 の既知の値。
     * P="passwd", S="salt", c=1, dkLen=64 の先頭 32 バイト。
     */
    @Test
    void PBKDF2の既知の値と一致する() throws Exception {
        var m = PasswordHasher.class.getDeclaredMethod("pbkdf2Sha256", byte[].class, byte[].class, int.class, int.class);
        m.setAccessible(true);
        var dk = (byte[]) m.invoke(null, "passwd".getBytes(), "salt".getBytes(), 1, 64);
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc"
                   + "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783",
                HexFormat.of().formatHex(dk));
    }

    /**
     * C# 版がデータベースに入れたハッシュを、Java 版で検証できる。
     * デモデータの利用者 (yamada など) は C# 版の DbSetup がパスワード Pass#2026 で作っている。
     * 本番の複製 (テスト用 DB) から読むだけで、書き換えない。
     */
    @Test
    void CSharp版が保存したハッシュを検証できる() {
        var db = TestDb.database();
        record HashRow(String loginId, byte[] hash, byte[] salt) { }
        var rows = db.query(
                "SELECT LoginId, PasswordHash, PasswordSalt FROM dbo.m_user WHERE LoginId IN (@A, @B, @C, @D);",
                r -> new HashRow(r.getString(0), r.getBytes(1), r.getBytes(2)),
                p("@A", "yamada"), p("@B", "keiri"), p("@C", "kobayashi"), p("@D", "tanaka"));
        assumeTrue(!rows.isEmpty(), "デモデータの利用者がいないためスキップします。");

        var verified = 0;
        for (var row : rows) {
            assertEquals(PasswordHasher.KeySize, row.hash().length, row.loginId());
            assertEquals(PasswordHasher.SaltSize, row.salt().length, row.loginId());
            if (PasswordHasher.verify("Pass#2026", row.hash(), row.salt())) verified++;
            assertFalse(PasswordHasher.verify("Pass#2027", row.hash(), row.salt()), row.loginId());
        }
        // 利用者がパスワードを変えていることもあるので、少なくとも 1 人は既定のままであることを確かめる
        assertTrue(verified > 0, "デモの利用者が 1 人もパスワード Pass#2026 で検証できません");
    }
}
