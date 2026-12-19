package com.berthline.railway.infrastructure;

import java.util.Locale;

final class LikeEscape {

    private LikeEscape() {
    }

    /**
     * Builds a "contains" pattern from user input. The characters % and _ are wildcards in SQL
     * LIKE, so they are escaped, otherwise searching for "%" would match every row.
     * Use with escape character '\'.
     */
    static String contains(String text) {
        String escaped = text.strip().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
