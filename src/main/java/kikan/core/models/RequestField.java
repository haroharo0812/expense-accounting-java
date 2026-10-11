package kikan.core.models;

import java.util.Arrays;
import java.util.regex.Pattern;

/** 申請種別ごとの入力項目。 */
public class RequestField {
    public String requestTypeCode = "";
    public int fieldNo;
    public String fieldName = "";
    public String fieldType = FieldTypes.Text;
    public boolean isRequired;

    /** CHOICE の選択肢。'|' 区切りで保持する。 */
    public String choices;

    public String hintText;
    public int displayOrder;

    public String[] choiceList() {
        if (choices == null || choices.isBlank()) return new String[0];
        return Arrays.stream(choices.split(Pattern.quote("|")))
            .map(String::strip)
            .filter(x -> !x.isEmpty())
            .toArray(String[]::new);
    }

    @Override
    public String toString() {
        return fieldName;
    }
}
