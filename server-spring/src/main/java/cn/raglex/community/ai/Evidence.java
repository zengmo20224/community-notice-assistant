package cn.raglex.community.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.regex.Pattern;

final class Evidence {
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");
    private Evidence() {}

    @SuppressWarnings("unchecked")
    static List<Map<String,Object>> maps(Object value) {
        return value instanceof List<?> ? (List<Map<String,Object>>) value : List.of();
    }

    static long number(Map<String,Object> map, String key) {
        return ((Number)map.get(key)).longValue();
    }

    static String string(Map<String,Object> map, String key) {
        return Objects.toString(map.get(key), "");
    }

    static Map<String,Object> citation(Map<String,Object> source, long paragraph, String quote) {
        return Map.of("notice_id", number(source, "id"), "version", number(source, "version"),
            "title", string(source, "title"), "paragraph", paragraph, "text", quote);
    }

    static List<Map<String,Object>> citations(JsonNode raw, List<Map<String,Object>> sources) {
        if (!raw.isArray() || raw.isEmpty() || raw.size() > 12) throw new IllegalArgumentException();
        var citations = new ArrayList<Map<String,Object>>();
        for (JsonNode item : raw) {
            var id = item.path("notice_id");
            var version = item.path("version");
            var paragraph = item.path("paragraph");
            var quote = item.path("text");
            if (!id.isIntegralNumber() || !id.canConvertToLong() || !version.isIntegralNumber()
                || !version.canConvertToInt() || !paragraph.isIntegralNumber() || !paragraph.canConvertToInt()
                || !quote.isTextual() || quote.asText().isBlank()) throw new IllegalArgumentException();
            var source = sources.stream().filter(d -> number(d,"id") == id.longValue()
                && number(d,"version") == version.longValue()
                && maps(d.get("paragraphs")).stream().anyMatch(part ->
                    number(part,"number") == paragraph.longValue() && string(part,"text").contains(quote.asText())))
                .findFirst().orElseThrow(IllegalArgumentException::new);
            citations.add(citation(source, paragraph.longValue(), quote.asText()));
        }
        return List.copyOf(citations);
    }

    static String supported(JsonNode node, List<Map<String,Object>> citations, int limit, String building) {
        if (!node.isTextual() || node.asText().isBlank() || node.asText().length() > limit)
            throw new IllegalArgumentException();
        var quotedNumbers = new HashSet<String>();
        citations.forEach(citation -> NUMBER.matcher(string(citation,"text")).results()
            .forEach(match -> quotedNumbers.add(match.group())));
        String value = node.asText().strip();
        String checked = building.isEmpty() ? value : value.replace(building, "");
        if (NUMBER.matcher(checked).results().anyMatch(match -> !quotedNumbers.contains(match.group())))
            throw new IllegalArgumentException();
        return value;
    }
}
