package com.aistock.market.calendar;
import com.aistock.common.*;import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/internal/v1/market/calendar") public class CalendarController {
 private final CalendarService service;public CalendarController(CalendarService service){this.service=service;}
 @PostMapping("/refresh") public ApiResponse<CalendarRecords.Snapshot> refresh(@RequestBody com.fasterxml.jackson.databind.JsonNode body,@RequestHeader(value="X-Trace-Id",required=false)String trace){var fields=new java.util.HashSet<String>();if(body==null||!body.isObject())throw invalid();body.fieldNames().forEachRemaining(fields::add);if(!fields.equals(java.util.Set.of("operationId","start","end"))||!body.get("operationId").isTextual()||!body.get("start").isTextual()||!body.get("end").isTextual())throw invalid();CalendarRecords.Request request;try{request=new CalendarRecords.Request(body.get("operationId").textValue(),java.time.LocalDate.parse(body.get("start").textValue()),java.time.LocalDate.parse(body.get("end").textValue()));}catch(java.time.format.DateTimeParseException bad){throw invalid();}return ApiResponse.success(service.refresh(request),TraceIds.normalize(trace));}
 private static BusinessException invalid(){return new BusinessException("VALIDATION_FAILED","日历请求格式不正确",org.springframework.http.HttpStatus.BAD_REQUEST);}
 @GetMapping public ApiResponse<CalendarRecords.Snapshot> current(@RequestHeader(value="X-Trace-Id",required=false)String trace){return ApiResponse.success(service.current(),TraceIds.normalize(trace));}
}
