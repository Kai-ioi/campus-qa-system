package cn.edu.campus.qa;

import cn.edu.campus.security.Accounts.Identity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

/** 学生问答接口（对齐 docs/design/openapi.json）。持久化由 SessionService 统一负责。 */
@RestController
@RequestMapping("/api/v1/questions")
public class QuestionsController {
    private final SessionService sessions;

    public QuestionsController(SessionService sessions) {
        this.sessions = sessions;
    }

    record QuestionInput(String text, String sessionId, String recommendationId) {}

    record SupplementInput(String text) {}

    private static String requireRequestId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}"))
            throw new ResponseStatusException(BAD_REQUEST);
        return id;
    }

    @PostMapping
    SessionService.Answer ask(@RequestBody QuestionInput input,
                              @AuthenticationPrincipal Identity u,
                              @RequestHeader("X-Request-Id") String requestId) {
        return sessions.ask(u, requireRequestId(requestId), input.text(), input.sessionId(), input.recommendationId());
    }

    @PostMapping("/{id}/supplements")
    SessionService.Answer supplement(@PathVariable long id, @RequestBody SupplementInput input,
                                     @AuthenticationPrincipal Identity u,
                                     @RequestHeader("X-Request-Id") String requestId) {
        return sessions.supplement(u, requireRequestId(requestId), id, input.text());
    }

    @PostMapping("/{id}/cancel")
    SessionService.Answer cancel(@PathVariable long id, @AuthenticationPrincipal Identity u,
                                 @RequestHeader("X-Request-Id") String requestId) {
        return sessions.cancel(u, requireRequestId(requestId), id);
    }

    @PostMapping("/{id}/retry")
    SessionService.Answer retry(@PathVariable long id, @AuthenticationPrincipal Identity u,
                                @RequestHeader("X-Request-Id") String requestId) {
        return sessions.retry(u, requireRequestId(requestId), id);
    }
}
