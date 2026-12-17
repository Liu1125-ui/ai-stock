package com.aistock.user.announcement;

import static com.aistock.user.announcement.AnnouncementRecords.*;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * H 批 37 用户公告接口：仅 GET，需本人会话；只返回已发布公告，不接受任何 query 参数。
 * 草稿与下线公告不会出现在用户接口；管理操作由 /api/v1/admin/announcements 提供。
 */
@RestController
@RequestMapping("/api/v1/announcements")
public class AnnouncementController {
    private final AnnouncementService announcements;

    public AnnouncementController(AnnouncementService announcements) {
        this.announcements = announcements;
    }

    @GetMapping
    public ApiResponse<PublishedAnnouncementList> list(Authentication auth, HttpServletRequest request) {
        Identity who = AnnouncementHttp.owner(auth);
        AnnouncementHttp.noQuery(request);
        return ApiResponse.success(announcements.listPublished(who.userId()),
                TraceIds.normalize(AnnouncementHttp.traceHeader(request)));
    }

    /** 用户公告接口只读；写操作在管理员接口，且不提供物理删除。 */
    @RequestMapping(method = {RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public ApiResponse<Void> readOnly() {
        throw new BusinessException("METHOD_NOT_ALLOWED", "公告仅支持查询，管理操作请使用管理员公告接口", HttpStatus.METHOD_NOT_ALLOWED);
    }
}
