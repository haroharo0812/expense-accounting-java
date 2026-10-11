package kikan.core.models;

import java.time.LocalDate;

/** 証書の検索条件。 */
public final class NoteFilter {
    public String noteKind;
    public String instrumentType;
    public String status;
    public String partnerCode;
    public LocalDate dueFrom;
    public LocalDate dueTo;
    public String keyword;

    /** true なら、まだ手元にあるものだけを返す。 */
    public boolean openOnly;
}
