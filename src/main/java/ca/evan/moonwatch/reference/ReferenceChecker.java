package ca.evan.moonwatch.reference;

import ca.evan.moonwatch.config.Workspace;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ReferenceChecker {

    private ReferenceChecker() {
    }

    public static List<String> check(Workspace workspace) {
        List<String> errors = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        int line = 1;
        for (Map<String, String> row : Csv.read(workspace.reference("designs.csv"))) {
            line++;
            Integer number = number(row.get("stevenson_no"), "designs.csv", line, errors);
            if (number != null && !seen.add(number)) {
                errors.add("designs.csv:" + line + " duplicate stevenson_no " + number);
            }
            if (row.getOrDefault("title_en", "").isBlank()) {
                errors.add("designs.csv:" + line + " missing title_en");
            }
            String tier = row.getOrDefault("premium_tier", "");
            if (!tier.isBlank() && !tier.matches("[123]")) {
                errors.add("designs.csv:" + line + " premium_tier must be 1, 2 or 3");
            }
        }
        if (seen.size() != 100) {
            errors.add("designs.csv has " + seen.size() + " designs, expected 100");
        }
        line = 1;
        for (Map<String, String> row : Csv.read(workspace.reference("comps.csv"))) {
            line++;
            number(row.get("stevenson_no"), "comps.csv", line, errors);
            try {
                if (new BigDecimal(row.getOrDefault("price", "")).signum() <= 0) {
                    errors.add("comps.csv:" + line + " price must be positive");
                }
            } catch (NumberFormatException e) {
                errors.add("comps.csv:" + line + " price is not a number");
            }
            if (!row.getOrDefault("currency", "").matches("[A-Z]{3}")) {
                errors.add("comps.csv:" + line + " currency must be a 3-letter code");
            }
        }
        line = 1;
        for (Map<String, String> row : Csv.read(workspace.reference("owned.csv"))) {
            line++;
            number(row.get("stevenson_no"), "owned.csv", line, errors);
        }
        return errors;
    }

    private static Integer number(String value, String file, int line, List<String> errors) {
        try {
            int number = Integer.parseInt(value == null ? "" : value.strip());
            if (number < 1 || number > 100) {
                errors.add(file + ":" + line + " stevenson_no " + number + " is outside 1 to 100");
            }
            return number;
        } catch (NumberFormatException e) {
            errors.add(file + ":" + line + " stevenson_no is not a number");
            return null;
        }
    }
}
