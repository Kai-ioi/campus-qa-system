package cn.edu.campus.qa;

import cn.edu.campus.security.Accounts.Identity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 维护端推荐管理接口（T16 步骤 5）。
 * 路由在 SecurityConfig 中单独以 MAINTAINER 角色开放；类别隔离由 RecommendationService 按数据权限校验。
 */
@RestController
@RequestMapping("/api/v1/recommendations")
public class RecommendationController {
    private final RecommendationService service;

    RecommendationController(RecommendationService service) {
        this.service = service;
    }

    @GetMapping("/manage")
    List<RecommendationService.Manage> list(@AuthenticationPrincipal Identity u) {
        return service.manageList(u);
    }

    @PostMapping("/manage")
    RecommendationService.Manage create(@AuthenticationPrincipal Identity u,
                                        @RequestBody RecommendationService.Create input, HttpServletRequest req) {
        return service.create(u, input, trace(req));
    }

    @PostMapping("/manage/{id}/verify")
    RecommendationService.Manage verify(@AuthenticationPrincipal Identity u, @PathVariable String id,
                                        HttpServletRequest req) {
        return service.verify(u, id, trace(req));
    }

    @PostMapping("/manage/{id}/disable")
    RecommendationService.Manage disable(@AuthenticationPrincipal Identity u, @PathVariable String id,
                                         HttpServletRequest req) {
        return service.disable(u, id, trace(req));
    }

    private static String trace(HttpServletRequest req) {
        return String.valueOf(req.getAttribute("trace"));
    }
}
