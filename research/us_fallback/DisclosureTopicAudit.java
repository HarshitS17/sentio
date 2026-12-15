import com.fasterxml.jackson.databind.ObjectMapper;
import com.sentio.market.FinancialEventClassifier;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/** Offline comparison with the production classifier. Receives metadata only. */
class DisclosureTopicAudit {
    public static void main(String[] args) throws Exception {
        var engine = new FinancialEventClassifier();
        var json = new ObjectMapper();
        var counts = new TreeMap<String, Integer>();
        try (var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                var row = json.readTree(line);
                for (var category : row.required("categories")) {
                    FinancialEventClassifier.Category.valueOf(category.textValue());
                }
                var topic = engine.disclosureTopic(row.required("description").textValue());
                counts.merge(topic.name(), 1, Integer::sum);
            }
        }
        System.out.println(json.writeValueAsString(Map.of(
                "engine", FinancialEventClassifier.VERSION, "disclosure_topics", counts)));
    }
}
