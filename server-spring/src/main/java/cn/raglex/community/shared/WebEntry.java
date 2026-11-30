package cn.raglex.community.shared;

import java.sql.SQLException;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

@Controller
public class WebEntry {
    private final DataSource database;
    public WebEntry(DataSource database){this.database=database;}

    @GetMapping({"/","/account","/me/questions","/me/help","/me/family-follows","/senior","/senior/notices/{id:[0-9]+}",
        "/staff","/staff/login","/staff/users","/staff/qa-history","/staff/questions","/notices/{id:[0-9]+}"})
    public String frontend(){return "forward:/index.html";}

    @GetMapping("/api/health") @ResponseBody
    public Map<String,Object> health() throws SQLException {
        try(var connection=database.getConnection()){
            return Map.of("success",true,"data",Map.of("status","ok","backend","spring-boot",
                "database",connection.getMetaData().getDatabaseProductName()));
        }
    }
}
