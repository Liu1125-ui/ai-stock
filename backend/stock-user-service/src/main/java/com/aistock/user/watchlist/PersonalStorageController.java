package com.aistock.user.watchlist;
import com.aistock.common.*;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users/me")
public class PersonalStorageController {
 private final PersonalStorage store;
 public PersonalStorageController(PersonalStorage store){this.store=store;}
 @GetMapping("/watchlist-labels")
 public ApiResponse<?> labels(Authentication a){return ApiResponse.success(store.labels(a),TraceIds.normalize(null));}
 @PostMapping("/watchlist-labels")
 public ApiResponse<?> update(Authentication a,@RequestBody List<PersonalStorage.Label> input){return ApiResponse.success(store.update(a,input),TraceIds.normalize(null));}
 @GetMapping("/simulation-trades")
 public ApiResponse<?> trades(Authentication a){return ApiResponse.success(store.trades(a),TraceIds.normalize(null));}
 @PostMapping("/simulation-trades")
 public ApiResponse<?> append(Authentication a,@RequestBody PersonalStorage.Batch input){return ApiResponse.success(store.append(a,input),TraceIds.normalize(null));}
}
