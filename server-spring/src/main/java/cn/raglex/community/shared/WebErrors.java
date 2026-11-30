package cn.raglex.community.shared;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class WebErrors {
    private ResponseEntity<?> failure(int status,String message){return ResponseEntity.status(status).body(Map.of("success",false,"message",message));}
    @ExceptionHandler(ApiError.class) ResponseEntity<?> expected(ApiError e){return failure(e.status(),e.getMessage());}
    @ExceptionHandler({IllegalArgumentException.class,HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> invalid(Exception e){return failure(400,"请求格式不正确，请检查输入");}
    @ExceptionHandler(MaxUploadSizeExceededException.class) ResponseEntity<?> large(){return failure(413,"上传内容过大");}
    @ExceptionHandler(DataAccessException.class) ResponseEntity<?> persistence(DataAccessException e){
        org.slf4j.LoggerFactory.getLogger(getClass()).warn("Database operation failed: {}",e.getClass().getSimpleName());
        return failure(503,"暂时无法读写公告，请稍后重试");
    }
}
