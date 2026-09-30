package com.aistock.gateway;
import com.aistock.common.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class UserApiProxyController {
    private final UserPublicClient client;private final ObjectMapper mapper;
    public UserApiProxyController(UserPublicClient client,ObjectMapper mapper){this.client=client;this.mapper=mapper;}
    @RequestMapping({"/api/v1/auth/**","/api/v1/users/**","/api/v1/admin/**"})
    public ResponseEntity<byte[]> proxy(HttpServletRequest request,@RequestParam Map<String,String> query,@RequestBody(required=false)byte[] body){
        String path=request.getRequestURI();String method=request.getMethod();
        if(!ProxyHeaderPolicy.allowed(method,path))throw new BusinessException("RESOURCE_NOT_FOUND","接口不存在",HttpStatus.NOT_FOUND);
        var safeQuery=new LinkedHashMap<String,String>();
        for(String name:new String[]{"q","status","page","size"})if(query.containsKey(name))safeQuery.put(name,query.get(name));
        var headers=ProxyHeaderPolicy.request(request);String relative=path.substring("/api/v1/".length());
        byte[] payload=body==null?new byte[0]:body;
        try{
            ResponseEntity<byte[]> response=switch(method){
                case "GET" -> client.get(relative,safeQuery,headers);
                case "POST" -> client.post(relative,safeQuery,headers,payload);
                case "PATCH" -> client.patch(relative,safeQuery,headers,payload);
                case "PUT" -> client.put(relative,safeQuery,headers,payload);
                case "OPTIONS" -> client.options(relative,headers);
                default -> throw new IllegalStateException("Unsupported public method");
            };
            return ResponseEntity.status(response.getStatusCode()).headers(ProxyHeaderPolicy.response(response.getHeaders())).body(response.getBody());
        }catch(feign.FeignException error){
            int status=error.status();
            if(status>=400&&status<500){
                try{
                    var json=mapper.readTree(error.contentUTF8());
                    if(json.hasNonNull("code")&&json.hasNonNull("message")&&json.path("data").isNull()){
                        byte[] safe=mapper.writeValueAsBytes(ApiResponse.failure(json.path("code").asText(),json.path("message").asText(),TraceIds.normalize(request.getHeader("X-Trace-Id"))));
                        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).header("Cache-Control","no-store").body(safe);
                    }
                }catch(java.io.IOException invalidResponse){/* Return controlled service error below. */}
            }
            throw unavailable();
        }catch(RuntimeException unreachable){throw unavailable();}
    }
    private BusinessException unavailable(){return new BusinessException("USER_SERVICE_UNAVAILABLE","账号服务暂不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);}
}
