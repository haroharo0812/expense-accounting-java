package kikan.core.data;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/**
 * 結果セットの現在行 (C# の SqlDataReader と Database.GetXxx(r, "列名") にあたる)。
 *
 * 列番号は C# と同じく 0 始まり。
 * 日付は DATE / DATETIME / DATETIME2 のどれからでも {@link #getDate} (日付だけ) と
 * {@link #getDateTime} (日時) の両方で読める。
 */
public final class Row {
    private final ResultSet rs;

    public Row(ResultSet rs) {
        this.rs = rs;
    }

    public ResultSet resultSet() {
        return rs;
    }

    private int ord(String name) throws SQLException {
        return rs.findColumn(name);
    }

    /** 列番号 (0 始まり)。C# の GetOrdinal。 */
    public int getOrdinal(String name) throws SQLException {
        return rs.findColumn(name) - 1;
    }

    public int getFieldCount() throws SQLException {
        return rs.getMetaData().getColumnCount();
    }

    /** 列名 (0 始まり)。 */
    public String getName(int i) throws SQLException {
        return rs.getMetaData().getColumnLabel(i + 1);
    }

    public boolean isDBNull(int i) throws SQLException {
        rs.getObject(i + 1);
        return rs.wasNull();
    }

    public boolean isDBNull(String name) throws SQLException {
        return isDBNull(ord(name) - 1);
    }

    /** 列の値 (JDBC の型を Java の扱いやすい型に直したもの)。NULL は null。 */
    public Object getValue(int i) throws SQLException {
        return normalize(rs.getObject(i + 1));
    }

    public Object getValue(String name) throws SQLException {
        return normalize(rs.getObject(ord(name)));
    }

    static Object normalize(Object v) {
        if (v instanceof Timestamp t) return t.toLocalDateTime();
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        if (v instanceof java.sql.Time t) return t.toLocalTime();
        if (v instanceof microsoft.sql.DateTimeOffset o) return o.getOffsetDateTime();
        return v;
    }

    private SQLException nullError(int i) throws SQLException {
        return new SQLException("列 " + getName(i) + " が NULL です。");
    }

    /*--- 文字列 ---*/

    public String getString(int i) throws SQLException {
        var v = rs.getString(i + 1);
        if (v == null) throw nullError(i);
        return v;
    }

    public String getString(String name) throws SQLException {
        return getString(ord(name) - 1);
    }

    public String getStringOrNull(int i) throws SQLException {
        return rs.getString(i + 1);
    }

    public String getStringOrNull(String name) throws SQLException {
        return rs.getString(ord(name));
    }

    public char getChar(String name) throws SQLException {
        var s = getString(name);
        return s.isEmpty() ? ' ' : s.charAt(0);
    }

    public char getChar(int i) throws SQLException {
        var s = getString(i);
        return s.isEmpty() ? ' ' : s.charAt(0);
    }

    /*--- 数値 ---*/

    private Number number(int i) throws SQLException {
        var v = rs.getObject(i + 1);
        if (v == null) return null;
        if (v instanceof Number n) return n;
        if (v instanceof Boolean b) return b ? 1 : 0;
        return new BigDecimal(v.toString().trim());
    }

    public int getInt(int i) throws SQLException {
        var v = number(i);
        if (v == null) throw nullError(i);
        return v.intValue();
    }

    public int getInt(String name) throws SQLException {
        return getInt(ord(name) - 1);
    }

    /** C# の GetInt32。 */
    public int getInt32(int i) throws SQLException {
        return getInt(i);
    }

    public Integer getIntOrNull(int i) throws SQLException {
        var v = number(i);
        return v == null ? null : v.intValue();
    }

    public Integer getIntOrNull(String name) throws SQLException {
        return getIntOrNull(ord(name) - 1);
    }

    public long getLong(int i) throws SQLException {
        var v = number(i);
        if (v == null) throw nullError(i);
        return v.longValue();
    }

    public long getLong(String name) throws SQLException {
        return getLong(ord(name) - 1);
    }

    public Long getLongOrNull(int i) throws SQLException {
        var v = number(i);
        return v == null ? null : v.longValue();
    }

    public Long getLongOrNull(String name) throws SQLException {
        return getLongOrNull(ord(name) - 1);
    }

    /** TINYINT (0〜255)。Java の byte は符号付きなので int で返す。 */
    public int getByte(int i) throws SQLException {
        return getInt(i);
    }

    public int getByte(String name) throws SQLException {
        return getInt(name);
    }

    public short getShort(int i) throws SQLException {
        return (short) getInt(i);
    }

    public short getShort(String name) throws SQLException {
        return (short) getInt(name);
    }

    public BigDecimal getDecimal(int i) throws SQLException {
        var v = rs.getBigDecimal(i + 1);
        if (v == null) throw nullError(i);
        return v;
    }

    public BigDecimal getDecimal(String name) throws SQLException {
        return getDecimal(ord(name) - 1);
    }

    public BigDecimal getDecimalOrNull(int i) throws SQLException {
        return rs.getBigDecimal(i + 1);
    }

    public BigDecimal getDecimalOrNull(String name) throws SQLException {
        return rs.getBigDecimal(ord(name));
    }

    public double getDouble(int i) throws SQLException {
        var v = number(i);
        if (v == null) throw nullError(i);
        return v.doubleValue();
    }

    public double getDouble(String name) throws SQLException {
        return getDouble(ord(name) - 1);
    }

    public Double getDoubleOrNull(int i) throws SQLException {
        var v = number(i);
        return v == null ? null : v.doubleValue();
    }

    public Double getDoubleOrNull(String name) throws SQLException {
        return getDoubleOrNull(ord(name) - 1);
    }

    /*--- 真偽 ---*/

    public boolean getBool(int i) throws SQLException {
        var v = rs.getObject(i + 1);
        if (v == null) throw nullError(i);
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        return Boolean.parseBoolean(v.toString());
    }

    public boolean getBool(String name) throws SQLException {
        return getBool(ord(name) - 1);
    }

    /** C# の GetBoolean。 */
    public boolean getBoolean(int i) throws SQLException {
        return getBool(i);
    }

    public Boolean getBoolOrNull(int i) throws SQLException {
        return isDBNull(i) ? null : getBool(i);
    }

    public Boolean getBoolOrNull(String name) throws SQLException {
        return getBoolOrNull(ord(name) - 1);
    }

    /*--- 日付 ---*/

    private static LocalDateTime toDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof Timestamp t) return t.toLocalDateTime();
        if (v instanceof java.sql.Date d) return d.toLocalDate().atStartOfDay();
        if (v instanceof LocalDateTime l) return l;
        if (v instanceof LocalDate l) return l.atStartOfDay();
        if (v instanceof OffsetDateTime o) return o.toLocalDateTime();
        if (v instanceof microsoft.sql.DateTimeOffset o) return o.getOffsetDateTime().toLocalDateTime();
        if (v instanceof java.util.Date d) return new Timestamp(d.getTime()).toLocalDateTime();
        throw new IllegalArgumentException("日付ではない値です: " + v);
    }

    public LocalDateTime getDateTime(int i) throws SQLException {
        var v = toDateTime(rs.getObject(i + 1));
        if (v == null) throw nullError(i);
        return v;
    }

    public LocalDateTime getDateTime(String name) throws SQLException {
        return getDateTime(ord(name) - 1);
    }

    public LocalDateTime getDateTimeOrNull(int i) throws SQLException {
        return toDateTime(rs.getObject(i + 1));
    }

    public LocalDateTime getDateTimeOrNull(String name) throws SQLException {
        return toDateTime(rs.getObject(ord(name)));
    }

    public LocalDate getDate(int i) throws SQLException {
        return getDateTime(i).toLocalDate();
    }

    public LocalDate getDate(String name) throws SQLException {
        return getDateTime(name).toLocalDate();
    }

    public LocalDate getDateOrNull(int i) throws SQLException {
        var v = getDateTimeOrNull(i);
        return v == null ? null : v.toLocalDate();
    }

    public LocalDate getDateOrNull(String name) throws SQLException {
        var v = getDateTimeOrNull(name);
        return v == null ? null : v.toLocalDate();
    }

    /*--- バイナリ ---*/

    public byte[] getBytes(int i) throws SQLException {
        return rs.getBytes(i + 1);
    }

    public byte[] getBytes(String name) throws SQLException {
        return rs.getBytes(ord(name));
    }

    public java.util.UUID getGuid(String name) throws SQLException {
        var s = rs.getString(ord(name));
        return s == null ? null : java.util.UUID.fromString(s);
    }
}
