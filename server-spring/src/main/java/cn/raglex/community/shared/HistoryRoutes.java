package cn.raglex.community.shared;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class HistoryRoutes {
    private final QuestionHistory history;
    public HistoryRoutes(QuestionHistory history){ this.history=history; }

    @GetMapping("/api/me/questions")
    public ResponseEntity<Map<String,Object>> mine(@RequestAttribute("userId") Long user){
        return residentResponse(history.mine(user));
    }

    @GetMapping("/api/me/questions/{id}")
    public ResponseEntity<Map<String,Object>> detail(@RequestAttribute("userId") Long user,@PathVariable("id") long id){
        return residentResponse(history.mine(user,id));
    }

    private ResponseEntity<Map<String,Object>> residentResponse(Object data){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(Map.of("success",true,"data",data));
    }

    @GetMapping("/api/staff/qa-history")
    public Map<String,Object> staff(@RequestAttribute("staffId") Long staff,@RequestParam(name="notice_id",required=false) Long notice){
        return Map.of("success",true,"data",history.staff(notice));
    }
}
