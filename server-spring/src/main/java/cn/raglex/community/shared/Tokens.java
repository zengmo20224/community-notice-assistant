package cn.raglex.community.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import java.security.*;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/** Tokens belong to this process. After a restart clients sign in or refresh their source. */
@Service
public class Tokens {
    private static final Base64.Encoder B64=Base64.getUrlEncoder().withoutPadding();
    private final ObjectMapper json;
    private final byte[] key=new byte[32];
    public Tokens(ObjectMapper json){this.json=json;new SecureRandom().nextBytes(key);}
    public String sign(String purpose,Map<String,Object> payload,Duration ttl){
        try{
            String encoded=B64.encodeToString(json.writeValueAsBytes(Map.of("p",purpose,"exp",Instant.now().plus(ttl).getEpochSecond(),"d",payload)));
            return encoded+"."+B64.encodeToString(mac(encoded));
        } catch(Exception e){throw new IllegalStateException("无法生成凭证",e);}
    }
    public Map<String,Object> verify(String purpose,String token){
        try {
            if(token==null||token.length()>32000)throw new IllegalArgumentException();
            String[] parts=token.split("\\.",-1);
            var decoder=Base64.getUrlDecoder();
            if(parts.length!=2||!MessageDigest.isEqual(mac(parts[0]),decoder.decode(parts[1])))throw new IllegalArgumentException();
            var node=json.readTree(decoder.decode(parts[0]));
            if(!purpose.equals(node.path("p").asText())||Instant.now().getEpochSecond()>=node.path("exp").asLong()||!node.path("d").isObject())throw new IllegalArgumentException();
            return json.convertValue(node.get("d"),new TypeReference<Map<String,Object>>(){});
        } catch(Exception e){throw new ApiError(409,"凭证已失效，请刷新页面或重新提问");}
    }
    private byte[] mac(String encoded) throws GeneralSecurityException {
        var hmac=Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(key,"HmacSHA256"));
        return hmac.doFinal(encoded.getBytes(StandardCharsets.US_ASCII));
    }
}
