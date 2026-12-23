package cn.edu.campus.common;

import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import cn.edu.campus.security.Accounts;
import org.springframework.security.core.context.SecurityContextHolder;

@RestControllerAdvice
public class Errors {
    private final Accounts accounts;
    Errors(Accounts accounts){this.accounts=accounts;}
    public static Map<String,Object> body(int status,HttpServletRequest req) {
        String message=switch(status) {
            case 401 -> "身份验证失败，请重新登录";
            case 403 -> "当前账号没有此操作权限";
            case 404 -> "记录不存在或已失效";
            case 409 -> "状态已变化，请刷新重试";
            case 400 -> "请检查输入内容";
            default -> "服务暂不可用，请稍后再试";
        };
        return Map.of("code","HTTP_"+status,"message",message,"requestId",String.valueOf(req.getAttribute("trace")),"retryable",status>=500);
    }
    public static void send(ObjectMapper mapper,HttpServletRequest req,HttpServletResponse res,int status) throws IOException {
        res.setStatus(status); res.setContentType("application/json;charset=UTF-8");
        mapper.writeValue(res.getOutputStream(),body(status,req));
    }
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> handle(ResponseStatusException e,HttpServletRequest req) {
        int status=e.getStatusCode().value();
        if(status==403) {
            var a=SecurityContextHolder.getContext().getAuthentication();
            if(a!=null && a.getPrincipal() instanceof Accounts.Identity id)
                accounts.audit(id,"ACCESS_DENIED",Accounts.DENIED,String.valueOf(req.getAttribute("trace")));
        }
        Map<String,Object> b=new LinkedHashMap<>(body(status,req));
        if(e.getReason()!=null && !e.getReason().isBlank()) b.put("message",e.getReason());
        return ResponseEntity.status(e.getStatusCode()).body(b);
    }
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class})
    ResponseEntity<?> invalid(HttpServletRequest req) {return ResponseEntity.badRequest().body(body(400,req));}
}
