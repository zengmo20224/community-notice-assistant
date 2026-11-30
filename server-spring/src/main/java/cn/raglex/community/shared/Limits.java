package cn.raglex.community.shared;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class Limits {
    private final Map<String,Integer> counts = new HashMap<>();
    private long window;
    public synchronized void check(String action,String identity,int perMinute) {
        long now=Instant.now().getEpochSecond()/60;
        if(window!=now){counts.clear();window=now;}
        String key=action+"\u0000"+identity;
        int count=counts.getOrDefault(key,0);
        if(count>=perMinute)throw new ApiError(429,"操作频繁，请稍后再试");
        counts.put(key,count+1);
    }
}
