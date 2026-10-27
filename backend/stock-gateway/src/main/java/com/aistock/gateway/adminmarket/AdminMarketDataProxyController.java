package com.aistock.gateway.adminmarket;

import com.aistock.common.*;
import com.aistock.common.adminmarket.AdminMarketQuery;
import com.aistock.gateway.*;
import com.aistock.gateway.security.AdminReadAccess;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Clock;
import java.util.*;
import org.springframework.http.*;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/api/v1/admin/market-data","/api/v1/admin/market-data/{instrumentId}/versions","/api/v1/admin/market-data/{instrumentId}/versions/{versionId}"})
public class AdminMarketDataProxyController {
    static final int MAX_RESPONSE_BYTES=256*1024;
    private final MarketPublicClient market;
    private final AdminReadAccess access;
    private final ObjectMapper mapper;
    private final Clock clock;
    public AdminMarketDataProxyController(MarketPublicClient market,AdminReadAccess access,ObjectMapper mapper,Clock clock) {
        this.market=market;this.access=access;this.mapper=mapper;this.clock=clock;
    }
    @RequestMapping
    public ResponseEntity<byte[]> get(HttpServletRequest request,HttpServletResponse response,@RequestParam MultiValueMap<String,String> query)throws IOException {
        response.setHeader("Cache-Control","no-store");
        String path=request.getRequestURI();
        if(!"GET".equals(request.getMethod())||!AdminMarketQuery.readPath(path))
            throw new BusinessException("RESOURCE_NOT_FOUND","接口不存在",HttpStatus.NOT_FOUND);
        access.requireAdmin(request);
        if(request.getInputStream().read()!=-1)throw AdminMarketQuery.invalid();
        if(path.equals(AdminMarketQuery.BASE))AdminMarketQuery.listing(query);
        else if(path.endsWith("/versions"))AdminMarketQuery.history(query);
        else AdminMarketQuery.detail(query,clock);
        var params=new LinkedHashMap<String,String>();query.forEach((key,values)->params.put(key,values.get(0)));
        try {
            var reply=market.get(path.substring("/api/v1/".length()),params,ProxyHeaderPolicy.request(request));
            if(reply==null||reply.getBody()==null||reply.getBody().length>MAX_RESPONSE_BYTES)throw unavailable();
            if(!reply.getStatusCode().is2xxSuccessful())throw upstream(reply.getStatusCode().value(),reply.getBody());
            var json=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(reply.getBody());
            if(json==null||!"OK".equals(json.path("code").asText())||!json.path("data").isObject())throw unavailable();
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore()).body(reply.getBody());
        } catch(feign.FeignException e) {throw upstream(e.status(),e.content());}
        catch(BusinessException e){throw e;}
        catch(RuntimeException|IOException e){throw unavailable();}
    }
    private BusinessException upstream(int status,byte[] bytes) {
        if(status==401)return new BusinessException("AUTH_REQUIRED","请重新登录",HttpStatus.UNAUTHORIZED);
        if(status==403)return new BusinessException("ACCESS_DENIED","仅管理员可以访问此功能",HttpStatus.FORBIDDEN);
        try {
            if(bytes!=null&&bytes.length<=MAX_RESPONSE_BYTES) {
                var json=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
                String code=json==null?"":json.path("code").asText();
                if(status==400&&"MARKET_ADMIN_QUERY_INVALID".equals(code))return AdminMarketQuery.invalid();
                if(status==404&&"MARKET_ADMIN_RESOURCE_NOT_FOUND".equals(code))return new BusinessException(code,"未找到该股票或所属行情版本",HttpStatus.NOT_FOUND);
                if(status==503&&"USER_SERVICE_UNAVAILABLE".equals(code))return new BusinessException(code,"账号服务暂不可用",HttpStatus.SERVICE_UNAVAILABLE);
            }
        }catch(IOException|RuntimeException ignored){/* Never expose upstream error details. */}
        return unavailable();
    }
    private static BusinessException unavailable(){return new BusinessException("MARKET_ADMIN_UNAVAILABLE","行情管理暂不可用，请稍后刷新",HttpStatus.SERVICE_UNAVAILABLE);}
}
