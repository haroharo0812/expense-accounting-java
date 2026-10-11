package kikan.core.models;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** EDI 連携インターフェースの定義。 */
public final class EdiInterface {
    public String interfaceCode = "";
    public String interfaceName = "";
    public String description;
    public String direction = EdiCodes.Inbound;
    public String dataType = EdiCodes.DataPurchaseOrder;
    public String partnerCode;
    public String partnerName;

    /*--- ファイル形式 ---*/
    public String fileFormat = EdiCodes.FormatCsv;
    public String fileEncoding = EdiCodes.EncodingUtf8;
    public String delimiter;
    public String quoteChar;
    public boolean hasHeaderLine = true;
    public int skipLines;
    public int skipFooterLines;

    /*--- 取得方法 ---*/
    public String sourceType = EdiCodes.SourceLocalFolder;
    public String sourcePath = "";
    public String filePattern = "*.csv";
    public String afterAction = EdiCodes.AfterMove;
    public String archivePath;

    /*--- スケジュール ---*/
    public String scheduleType = EdiCodes.ScheduleManual;
    public Integer intervalMinutes;
    public Duration dailyTime;
    public LocalDateTime nextRunAt;
    public LocalDateTime runningSince;

    /*--- 取込後の処理 ---*/
    public boolean autoPost;
    public boolean autoPlaceOrder;
    public int runAsUserId;
    public String runAsUserName;

    /*--- 通知 ---*/
    public String notifyEmail;
    public boolean notifyOnSuccess;

    public boolean isActive = true;
    public int displayOrder;
    public LocalDateTime lastRunAt;
    public String lastStatus;

    public List<EdiField> fields = new ArrayList<>();

    public String dataTypeName() { return EdiCodes.dataTypeName(dataType); }
    public String sourceTypeName() { return EdiCodes.sourceTypeName(sourceType); }
    public String scheduleTypeName() { return EdiCodes.scheduleTypeName(scheduleType); }
    public String lastStatusName() { return lastStatus == null ? "" : EdiCodes.statusName(lastStatus); }

    /** 区切り文字 (TSV はタブ、CSV は既定でカンマ)。 */
    public char effectiveDelimiter() {
        if (EdiCodes.FormatTsv.equals(fileFormat)) return '\t';
        return delimiter == null || delimiter.isEmpty() ? ',' : delimiter.charAt(0);
    }

    public char effectiveQuote() { return quoteChar == null || quoteChar.isEmpty() ? '"' : quoteChar.charAt(0); }

    public boolean isFixedLength() { return EdiCodes.FormatFixed.equals(fileFormat); }

    public List<String> notifyAddresses() {
        return Arrays.stream((notifyEmail == null ? "" : notifyEmail).split("[,;]"))
            .map(String::strip)
            .filter(s -> !s.isEmpty())
            .toList();
    }

    public String scheduleText() {
        return switch (scheduleType) {
            case EdiCodes.ScheduleInterval -> (intervalMinutes == null ? "" : intervalMinutes.toString()) + " 分ごと";
            case EdiCodes.ScheduleDaily -> dailyTime != null
                ? "毎日 " + String.format("%02d:%02d", dailyTime.toHoursPart(), dailyTime.toMinutesPart())
                : "毎日";
            case null, default -> "手動のみ";
        };
    }

    /** この設定で実際に実行できるか。できない場合は理由を返す。 */
    public String unsupported() {
        if (!EdiCodes.Inbound.equals(direction))
            return "送信 (OUTBOUND) は拡張枠のため、まだ実行できません。";
        if (!EdiCodes.isSourceImplemented(sourceType))
            return "取得方法 '" + EdiCodes.sourceTypeName(sourceType) + "' は拡張枠のため、まだ実行できません。";
        if (!EdiCodes.isDataTypeImplemented(dataType))
            return "データ種別 '" + dataType + "' に対応する取込処理がありません。";
        return null;
    }

    @Override
    public String toString() { return interfaceCode + " " + interfaceName; }
}
