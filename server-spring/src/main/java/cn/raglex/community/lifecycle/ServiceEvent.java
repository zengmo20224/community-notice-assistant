package cn.raglex.community.lifecycle;

import java.util.LinkedHashMap;
import java.util.Map;

record ServiceEvent(long id, ServiceChange change, String evidence, boolean withdrawn) {
    String from() { return change.from(); }
    String building() { return change.building(); }
    String item() { return change.item(); }

    Map<String, Object> view(Map<String, Object> citation) {
        var result = new LinkedHashMap<String, Object>();
        result.put("id", id);
        result.put("item", item());
        result.put("building", building());
        result.put("status", change.status());
        result.put("effective_from", from());
        result.put("effective_to", change.through());
        result.put("rescheduled_to", change.rescheduledTo());
        result.put("citation", citation);
        return result;
    }
}
