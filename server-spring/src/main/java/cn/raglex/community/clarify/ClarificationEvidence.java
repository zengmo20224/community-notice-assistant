package cn.raglex.community.clarify;

import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.shared.ApiError;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class ClarificationEvidence {
    private ClarificationEvidence() {}

    static List<Map<String, Object>> verify(Object raw, List<Map<String, Object>> documents,
                                             String building, String date) {
        if (!(raw instanceof List<?> citations) || citations.isEmpty() || citations.size() > 12) {
            throw invalid();
        }
        List<Map<String, Object>> applicable = applicable(documents, building, date);
        List<Map<String, Object>> verified = new ArrayList<>();
        for (Object entry : citations) {
            if (!(entry instanceof Map<?, ?> citation) ||
                    !(citation.get("text") instanceof String text) || text.isBlank() ||
                    Clarifications.hasPrivateText(text)) {
                throw invalid();
            }
            long id = citationNumber(citation.get("notice_id"));
            long version = citationNumber(citation.get("version"));
            long paragraph = citationNumber(citation.get("paragraph"));
            Map<String, Object> doc = documents.stream()
                    .filter(item -> same(item.get("id"), id) && same(item.get("version"), version))
                    .findFirst().orElseThrow(ClarificationEvidence::invalid);
            if (!quoted(rows(doc.get("paragraphs")), paragraph, text)) {
                throw invalid();
            }
            boolean ordinary = doc.get("parent_notice_id") == null && rows(doc.get("rules")).stream()
                    .noneMatch(rule -> same(rule.get("paragraph"), paragraph));
            boolean currentRule = applicable.stream().anyMatch(row -> row.get("citation") instanceof Map<?, ?> source
                    && same(source.get("notice_id"), id) && same(source.get("version"), version)
                    && same(source.get("paragraph"), paragraph)
                    && row.get("value") instanceof String value && value.contains(text));
            if (!ordinary && !currentRule) {
                throw invalid();
            }
            verified.add(Map.of("notice_id", id, "version", version, "paragraph", paragraph,
                    "text", text, "title", Objects.toString(doc.get("title"), ""),
                    "href", "/notices/" + id + "?version=" + version + "&paragraph=" + paragraph));
        }
        return verified;
    }

    private static List<Map<String, Object>> applicable(List<Map<String, Object>> documents, String building,
                                                         String date) {
        if (building.isEmpty() || date.isEmpty()) {
            return List.of();
        }
        Map<String, Object> result = NoticeRules.resolve(documents, building, date);
        return "matched".equals(result.get("status")) ? rows(result.get("rows")) : List.of();
    }

    private static boolean quoted(List<Map<String, Object>> paragraphs, long number, String text) {
        return paragraphs.stream().anyMatch(part -> same(part.get("number"), number)
                && part.get("text") instanceof String source && source.contains(text));
    }

    private static long citationNumber(Object value) {
        if (value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        throw invalid();
    }

    private static boolean same(Object value, long expected) {
        return value instanceof Number number && number.longValue() == expected;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object value) {
        return value instanceof List<?> ? (List<Map<String, Object>>) value : List.of();
    }

    private static ApiError invalid() {
        return new ApiError(400, "引文须逐字对应当前公告及适用条件下的原文段落");
    }
}
