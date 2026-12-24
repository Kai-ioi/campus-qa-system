package cn.edu.campus.feedback;

import cn.edu.campus.security.Accounts.Identity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.edu.campus.feedback.FeedbackModels.*;

/** 反馈接口（T25–T29），路径与角色对齐 docs/design/openapi.json 及 SecurityConfig。 */
@RestController
@RequestMapping("/api/v1/feedback")
public class FeedbackController {
    private final FeedbackService service;

    FeedbackController(FeedbackService service) { this.service = service; }

    @PostMapping
    Receipt submit(@AuthenticationPrincipal Identity u, @RequestBody FeedbackInput input, HttpServletRequest req) {
        return service.submit(u, trace(req), input);
    }

    @GetMapping("/mine")
    List<Receipt> mine(@AuthenticationPrincipal Identity u) { return service.mine(u); }

    @GetMapping("/unassigned")
    List<Dispatch> unassigned() { return service.unassigned(); }

    @PostMapping("/{id}/assign")
    Assignment assign(@AuthenticationPrincipal Identity u, @PathVariable String id,
                      @RequestBody Assign a, HttpServletRequest req) {
        return service.assign(u, id, a, trace(req));
    }

    @GetMapping("/work")
    List<Work> work(@AuthenticationPrincipal Identity u) { return service.work(u); }

    @PostMapping("/{id}/start")
    Work start(@AuthenticationPrincipal Identity u, @PathVariable String id,
               @RequestBody Start s, HttpServletRequest req) {
        return service.start(u, id, s, trace(req));
    }

    @PostMapping("/{id}/resolve")
    Work resolve(@AuthenticationPrincipal Identity u, @PathVariable String id,
                 @RequestBody Resolution r, HttpServletRequest req) {
        return service.resolve(u, id, r, trace(req));
    }

    private static String trace(HttpServletRequest req) {
        return String.valueOf(req.getAttribute("trace"));
    }
}
