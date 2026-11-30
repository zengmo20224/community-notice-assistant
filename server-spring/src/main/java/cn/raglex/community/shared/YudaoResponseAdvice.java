package cn.raglex.community.shared;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** Use the project's upstream result contract while the resident clients also read success/message. */
@RestControllerAdvice(basePackages="cn.raglex.community")
public class YudaoResponseAdvice implements ResponseBodyAdvice<Object> {
    @Override
    public boolean supports(MethodParameter method, Class<? extends HttpMessageConverter<?>> type) { return true; }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter method, MediaType type,
            Class<? extends HttpMessageConverter<?>> converter, ServerHttpRequest request, ServerHttpResponse response) {
        if (!(body instanceof Map<?,?> source) || !(source.get("success") instanceof Boolean ok)) return body;
        CommonResult<?> result;
        if (ok) {
            result = CommonResult.success(source.get("data"));
        } else {
            int status = response instanceof org.springframework.http.server.ServletServerHttpResponse servlet
                ? servlet.getServletResponse().getStatus() : 500;
            result = CommonResult.error(status, String.valueOf(source.get("message")));
        }
        var payload = new LinkedHashMap<>(source.size()+3);
        source.forEach((key,value) -> payload.put(String.valueOf(key),value));
        payload.put("code",result.getCode());
        payload.put("msg",result.getMsg());
        payload.put("data",result.getData());
        return payload;
    }
}
