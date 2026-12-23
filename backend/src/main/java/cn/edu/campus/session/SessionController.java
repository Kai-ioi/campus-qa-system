package cn.edu.campus.session;

import cn.edu.campus.qa.SessionService;
import cn.edu.campus.security.Accounts.Identity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

/** 会话历史与推荐（对齐 docs/design/openapi.json）。 */
@RestController
@RequestMapping("/api/v1")
public class SessionController {
    private final SessionService sessions;

    public SessionController(SessionService sessions) {
        this.sessions = sessions;
    }

    @GetMapping("/sessions")
    List<SessionService.Session> list(@AuthenticationPrincipal Identity u) {
        return sessions.sessions(u);
    }

    @GetMapping("/sessions/{id}")
    SessionService.History history(@PathVariable long id, @AuthenticationPrincipal Identity u) {
        return sessions.history(u, id);
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @AuthenticationPrincipal Identity u,
                @RequestHeader("X-Request-Id") String requestId) {
        requireRequestId(requestId);
        sessions.delete(u, id);
    }

    private static void requireRequestId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}"))
            throw new ResponseStatusException(BAD_REQUEST);
    }

    @GetMapping("/recommendations")
    List<SessionService.Suggestion> recommendations() {
        return sessions.recommendations();
    }
}
