package cn.raglex.community.ai;

import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.shared.ApiError;
import java.util.*;
import org.springframework.stereotype.Service;
import static cn.raglex.community.ai.QuestionLanguage.*;

@Service
class StatusQuestions {
    private final ServiceLifecycle lifecycle;
    StatusQuestions(ServiceLifecycle lifecycle){this.lifecycle=lifecycle;}

    String stamp(long id){return Objects.toString(lifecycle.lifecycleSignature(id),"");}
    void verify(long id,String expected){
        if(!stamp(id).equals(expected)) throw new ApiError(409,"办理安排刚刚更新，请重新查询。");
    }

    Map<String,Object> override(long id,String question,String selected,String date,String stamp){
        if(stamp.isEmpty()) return null;
        Set<String> mentioned=buildings(DATE.matcher(question).replaceAll(" "));
        if(mentioned.size()>1 || (!selected.isEmpty() && !mentioned.isEmpty() && !mentioned.contains(selected)))
            return clarify("请确认本次要查哪一栋。");
        if(RELATIVE.matcher(question).find() || !askedDate(question,date).equals(date))
            return clarify("请选定一个具体的办理日期再查。");
        String building=mentioned.isEmpty()?selected:mentioned.iterator().next();
        var state=lifecycle.resolve(id,building,"",date);
        if("select_item".equals(state.get("status")) && state.get("items") instanceof List<?> items){
            var named=items.stream().map(Object::toString).filter(item -> !item.isBlank() && question.contains(item)).toList();
            if(named.size()==1) state=lifecycle.resolve(id,building,named.get(0),date);
        }
        String status=Objects.toString(state.get("status"),"unconfirmed");
        String item=Objects.toString(state.get("item"),"");
        String subject=topic(question);
        if(!item.isBlank() && !question.isBlank() && !subject.isBlank()
            && !normalize(question).contains(normalize(item)) && !normalize(item).contains(subject)
            && !"unconfirmed".equals(status))
            return clarify("已登记的状态适用于“"+item+"”。请确认您问的是哪个事项。");
        if(building.isEmpty() && Set.of("paused","rescheduled","cancelled").contains(status))
            return clarify("各栋的安排可能不同，请告诉我您要查几号楼。");
        if(("unconfirmed".equals(status) && !Boolean.TRUE.equals(state.get("review_required")))
            || (Set.of("normal","resumed").contains(status) && !asksStatus(question))) return null;
        String message=Objects.toString(state.get("message"),"请先核对社区的最新办理安排。");
        if(("select_item".equals(status) || "select_building".equals(status)) || !(state.get("citation") instanceof Map<?,?> citation))
            return clarify(message);
        return Map.of("status","answered","answer",message,"citations",List.of(citation),
            "basis","service_status","target_date",date,"lifecycle_signature",stamp);
    }

    private static Map<String,Object> clarify(String message){
        return Map.of("status","needs_clarification","message",message,"citations",List.of());
    }
    static boolean asksStatus(String question){return question.matches(".*(?:还能去|能去吗|还要去|要不要去|还办吗|暂停|恢复|取消|改期).*");}
}
