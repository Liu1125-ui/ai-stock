package com.aistock.scheduler.security;
import com.aistock.common.*;import com.fasterxml.jackson.databind.ObjectMapper;import jakarta.servlet.*;import jakarta.servlet.http.*;import java.io.IOException;import java.util.Set;import org.springframework.web.filter.OncePerRequestFilter;
public final class AdminTaskAccessFilter extends OncePerRequestFilter {
 private final SessionIdentityClient client;private final String token;private final ObjectMapper mapper;
 public AdminTaskAccessFilter(SessionIdentityClient client,String token,ObjectMapper mapper){this.client=client;this.token=token;this.mapper=mapper;}
 @Override protected boolean shouldNotFilter(HttpServletRequest r){return !(r.getRequestURI().equals("/api/v1/admin/tasks")||r.getRequestURI().startsWith("/api/v1/admin/tasks/"));}
 @Override protected void doFilterInternal(HttpServletRequest r,HttpServletResponse s,FilterChain chain)throws IOException,ServletException {
  s.setHeader("Cache-Control","no-store");
  if(!"GET".equals(r.getMethod())){error(r,s,404,"RESOURCE_NOT_FOUND","接口不存在");return;}
  String session=null;int count=0;if(r.getCookies()!=null)for(var c:r.getCookies())if("AISTOCK_SESSION".equals(c.getName())){count++;session=c.getValue();}
  if(count!=1||session==null||session.isBlank()||session.length()>4096){error(r,s,401,"AUTH_REQUIRED","请先登录");return;}
  if(token==null||token.isBlank()){unavailable(r,s);return;}
  try{
   var reply=client.resolve(new SessionIdentityClient.ResolveInput(session),token);
   if(reply!=null&&"AUTH_REQUIRED".equals(reply.code())){error(r,s,401,"AUTH_REQUIRED","请重新登录");return;}
   if(reply==null||!"OK".equals(reply.code())||reply.data()==null||reply.data().userId()==null||reply.data().role()==null||!Set.of("ADMIN","USER").contains(reply.data().role())){unavailable(r,s);return;}
   if(!"ADMIN".equals(reply.data().role())){error(r,s,403,"ACCESS_DENIED","仅管理员可以查看任务");return;}
  }catch(feign.FeignException e){if(e.status()==401)error(r,s,401,"AUTH_REQUIRED","请重新登录");else unavailable(r,s);return;}
  catch(RuntimeException e){unavailable(r,s);return;}
  chain.doFilter(r,s);
 }
 private void unavailable(HttpServletRequest r,HttpServletResponse s)throws IOException{error(r,s,503,"USER_SERVICE_UNAVAILABLE","账号服务暂不可用，请稍后重试");}
 private void error(HttpServletRequest r,HttpServletResponse s,int status,String code,String message)throws IOException{s.setStatus(status);s.setContentType("application/json;charset=UTF-8");mapper.writeValue(s.getOutputStream(),ApiResponse.failure(code,message,TraceIds.normalize(r.getHeader("X-Trace-Id"))));}
}
