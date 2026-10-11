package kikan.core.services;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * PBKDF2-HMAC-SHA256 によるパスワードハッシュ。
 * ソルト 16 バイト / 鍵長 32 バイト / 反復 100,000 回。
 *
 * C# 版 (Rfc2898DeriveBytes.Pbkdf2 + Encoding.UTF8) と同じ値になる。DB の m_user.PasswordHash /
 * PasswordSalt (VARBINARY) をそのまま検証できる。
 * JCE の PBKDF2WithHmacSHA256 は空のパスワードを受け付けない実装があるため、
 * HMAC-SHA256 を MessageDigest で直接組んでいる (RFC 2898 / RFC 2104 のとおり)。
 */
public final class PasswordHasher {
    private PasswordHasher() { }

    public static final int Iterations = 100_000;
    public static final int SaltSize = 16;
    public static final int KeySize = 32;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** ハッシュとソルトの組 (C# のタプル (byte[] Hash, byte[] Salt))。 */
    public record HashAndSalt(byte[] hash, byte[] salt) { }

    public static HashAndSalt create(String password) {
        var salt = new byte[SaltSize];
        RANDOM.nextBytes(salt);
        return new HashAndSalt(derive(password, salt), salt);
    }

    public static byte[] derive(String password, byte[] salt) {
        return pbkdf2Sha256(utf8(password == null ? "" : password), salt, Iterations, KeySize);
    }

    public static boolean verify(String password, byte[] expectedHash, byte[] salt) {
        if (expectedHash == null || salt == null) return false;
        var actual = derive(password, salt);
        return MessageDigest.isEqual(actual, expectedHash);
    }

    /** パスワードの強度チェック。問題がなければ null。 */
    public static String validateStrength(String password) {
        if (password == null || password.isEmpty()) return "パスワードを入力してください。";
        if (password.length() < 8) return "パスワードは8文字以上にしてください。";
        if (password.length() > 128) return "パスワードは128文字以内にしてください。";

        boolean hasUpper = false, hasLower = false, hasDigit = false, hasSymbol = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isUpperCase(c)) hasUpper = true;
            if (Character.isLowerCase(c)) hasLower = true;
            if (Character.isDigit(c)) hasDigit = true;
            if (!Character.isLetterOrDigit(c)) hasSymbol = true;
        }

        var kinds = (hasUpper ? 1 : 0) + (hasLower ? 1 : 0) + (hasDigit ? 1 : 0) + (hasSymbol ? 1 : 0);
        return kinds < 3
                ? "英大文字・英小文字・数字・記号のうち3種類以上を含めてください。"
                : null;
    }

    /*----------------------------------------------------------------
     * PBKDF2-HMAC-SHA256
     *--------------------------------------------------------------*/

    /** C# の Encoding.UTF8.GetBytes と同じ (不正なサロゲートは U+FFFD に置き換える)。 */
    private static byte[] utf8(String s) {
        try {
            var enc = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .replaceWith(new byte[] {(byte) 0xEF, (byte) 0xBF, (byte) 0xBD});
            ByteBuffer bb = enc.encode(CharBuffer.wrap(s));
            var out = new byte[bb.remaining()];
            bb.get(out);
            return out;
        } catch (CharacterCodingException ex) {
            return s.getBytes(StandardCharsets.UTF_8);
        }
    }

    private static byte[] pbkdf2Sha256(byte[] password, byte[] salt, int iterations, int keyLength) {
        try {
            final int blockSize = 64;
            final int hLen = 32;
            var md = MessageDigest.getInstance("SHA-256");

            // HMAC の鍵 : ブロック長を超えるならハッシュしてから使う
            var key = password.length > blockSize ? md.digest(password) : password;
            var ipad = new byte[blockSize];
            var opad = new byte[blockSize];
            for (int i = 0; i < blockSize; i++) {
                byte k = i < key.length ? key[i] : 0;
                ipad[i] = (byte) (k ^ 0x36);
                opad[i] = (byte) (k ^ 0x5c);
            }
            var inner = MessageDigest.getInstance("SHA-256");
            inner.update(ipad);
            var outer = MessageDigest.getInstance("SHA-256");
            outer.update(opad);

            var result = new byte[keyLength];
            int blocks = (keyLength + hLen - 1) / hLen;
            int pos = 0;
            for (int block = 1; block <= blocks; block++) {
                var i1 = (MessageDigest) inner.clone();
                i1.update(salt);
                i1.update(new byte[] {(byte) (block >>> 24), (byte) (block >>> 16), (byte) (block >>> 8), (byte) block});
                var o1 = (MessageDigest) outer.clone();
                var u = o1.digest(i1.digest());
                var t = Arrays.copyOf(u, hLen);
                for (int it = 1; it < iterations; it++) {
                    var ii = (MessageDigest) inner.clone();
                    var oo = (MessageDigest) outer.clone();
                    u = oo.digest(ii.digest(u));
                    for (int j = 0; j < hLen; j++) t[j] ^= u[j];
                }
                int n = Math.min(hLen, keyLength - pos);
                System.arraycopy(t, 0, result, pos, n);
                pos += n;
            }
            return result;
        } catch (NoSuchAlgorithmException | CloneNotSupportedException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
