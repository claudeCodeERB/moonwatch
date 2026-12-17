package ca.evan.moonwatch.reference;

import ca.evan.moonwatch.config.Workspace;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

public record ReferenceData(List<Design> designs, List<Comp> comps, Set<Integer> owned) {

    public static ReferenceData load(Workspace workspace) {
        List<Design> designs = new ArrayList<>();
        for (Map<String, String> row : Csv.read(workspace.reference("designs.csv"))) {
            String tier = row.getOrDefault("premium_tier", "");
            designs.add(new Design(Integer.parseInt(row.get("stevenson_no")), row.get("title_en"),
                    row.getOrDefault("title_romaji", ""), row.getOrDefault("title_ja", ""),
                    Arrays.stream(row.getOrDefault("aliases", "").split("[|;]")).map(String::strip).filter(s -> !s.isEmpty()).toList(),
                    tier.isBlank() ? 2 : Integer.parseInt(tier), row.getOrDefault("number_source", "")));
        }
        List<Comp> comps = new ArrayList<>();
        int index = 1;
        for (Map<String, String> row : Csv.read(workspace.reference("comps.csv"))) {
            index++;
            try {
                comps.add(new Comp(index, Integer.parseInt(row.get("stevenson_no")), row.get("sale_date"), row.get("venue"),
                        new BigDecimal(row.get("price")), row.get("currency"), row.get("premium_included"),
                        row.get("edition"), row.get("condition_summary"), row.get("backed"), row.get("trimmed"), row.get("url")));
            } catch (RuntimeException ignored) {
                continue;
            }
        }
        Set<Integer> owned = new TreeSet<>();
        for (Map<String, String> row : Csv.read(workspace.reference("owned.csv"))) {
            try {
                owned.add(Integer.parseInt(row.get("stevenson_no")));
            } catch (RuntimeException ignored) {
                continue;
            }
        }
        return new ReferenceData(designs, comps, owned);
    }

    public Optional<Design> design(int number) {
        return designs.stream().filter(d -> d.number() == number).findFirst();
    }

    public List<Comp> compsFor(int design) {
        return comps.stream().filter(c -> c.design() == design).sorted(Comparator.comparing(Comp::row)).toList();
    }
}
