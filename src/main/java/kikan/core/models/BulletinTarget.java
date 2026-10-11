package kikan.core.models;

import java.util.Objects;

/** 掲示の宛先。 */
public class BulletinTarget {
    public int bulletinTargetId;
    public int bulletinId;
    public String targetType = Codes.TargetAll;
    public String targetKey;

    /** 表示用の名称 (部門名・ロール名・利用者名)。 */
    public String targetName;

    public String typeName() {
        return Codes.targetTypeName(targetType);
    }

    public String displayName() {
        if (Codes.TargetAll.equals(targetType)) return "全社";
        return targetName != null ? targetName : typeName() + " " + Objects.toString(targetKey, "");
    }

    @Override
    public String toString() {
        return displayName();
    }
}
