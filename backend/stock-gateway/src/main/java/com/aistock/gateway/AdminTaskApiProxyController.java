package com.aistock.gateway;
import com.aistock.common.*;import com.fasterxml.jackson.databind.ObjectMapper;import jakarta.servlet.http.*;import java.util.Map;import org.springframework.http.*;import org.springframework.util.MultiValueMap;import org.springframework.web.bind.annotation.*;
@RestController public class AdminTaskApiProxyController {
 private final SchedulerPublicClient client;private final ObjectMapper mapper;
 private static final Map<String,String> SAFE=Map.of("TASK_QUERY_INVALID","任务查询参数不正确，请检查筛选条件","AUTH_REQUIRED","请先登录","ACCESS_DENIED","仅管理员可以查看任务","TASK_NOT_FOUND","任务不存在","USER_SERVICE_UNAVAILABLE","账号服务暂不可用，请稍后重试");
 public AdminTaskApiProxyController(SchedulerPublicClient client,ObjectMapper mapper){this.client=client;this.mapper=mapper;}
 @RequestMapping({"/api/v1/admin/tasks","/api/v1/admin/tasks/**"})public ResponseEntity<byte[]> proxy(HttpServletRequest r,HttpServletResponse s,@RequestParam MultiValueMap<String,String> query){
  s.setHeader("Cache-Control","no-store");var path=r.getRequestURI();var method=r.getMethod();if(!ProxyHeaderPolicy.allowed(method,path))throw new BusinessException("RESOURCE_NOT_FOUND","接口不存在",HttpStatus.NOT_FOUND);
  var headers=ProxyHeaderPolicy.request(r);
  try{var reply="GET".equals(method)?client.get(path.substring(8),query,headers):client.options(path.substring(8),headers);return ResponseEntity.status(reply.getStatusCode()).headers(ProxyHeaderPolicy.response(reply.getHeaders())).body(reply.getBody());}
  catch(feign.FeignException e){
   try{var n=mapper.readTree(e.contentUTF8());var code=n.path("code").asText();var expected=switch(code){case "AUTH_REQUIRED"->401;case "ACCESS_DENIED"->403;case "TASK_QUERY_INVALID"->400;case "TASK_NOT_FOUND"->404;case "USER_SERVICE_UNAVAILABLE"->503;default->-1;};if(e.status()==expected&&SAFE.containsKey(code)&&n.path("data").isNull())return failure(r,e.status(),code,SAFE.get(code));}catch(java.io.IOException ignored){}
   if(e.status()==403)return failure(r,403,"ACCESS_DENIED",SAFE.get("ACCESS_DENIED"));throw unavailable();
  }catch(RuntimeException e){throw unavailable();}
 }
 private ResponseEntity<byte[]> failure(HttpServletRequest r,int status,String code,String message){try{return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).header("Cache-Control","no-store").body(mapper.writeValueAsBytes(ApiResponse.failure(code,message,TraceIds.normalize(r.getHeader("X-Trace-Id")))));}catch(java.io.IOException e){throw unavailable();}}
 private BusinessException unavailable(){return new BusinessException("SCHEDULER_SERVICE_UNAVAILABLE","任务服务暂不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);}
}
