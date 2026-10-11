package kikan.core.models;

import java.math.BigDecimal;

/*====================================================================
 * 人事
 *==================================================================*/

/** 役職。役職手当の月額と、管理監督者かどうかを持つ。 */
public class Position {
    public String positionCode = "";
    public String positionName = "";
    public BigDecimal allowance = BigDecimal.ZERO;

    /** 管理監督者。時間外手当の対象にしない。 */
    public boolean isManager;

    public int displayOrder = 100;
    public boolean isActive = true;

    @Override
    public String toString() {
        return positionName;
    }
}
