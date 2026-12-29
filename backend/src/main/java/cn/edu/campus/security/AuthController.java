package cn.edu.campus.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import java.time.Instant;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/v1")
class AuthController {
    private final Accounts accounts;
    private final Tokens tokens;
    private volatile boolean ready;

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void ready() { ready = true; }
    AuthController(Accounts accounts,Tokens tokens) {this.accounts=accounts;this.tokens=tokens;}
    record Login(@NotBlank @Size(max=60) String username,@NotBlank @Size(max=72) String password) {}
    @PostMapping("/auth/login")
    Object login(@Valid @RequestBody Login data,HttpServletRequest req) {
        var u=accounts.login(data.username(),data.password());
        accounts.audit(u,"LOGIN",u==null?"DENIED":"OK",req.getAttribute("trace").toString());
        if(u==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var end=Instant.now().plusSeconds(3600);
        return Map.of("accessToken",tokens.issue(u.username(),end),"expiresAt",end,"user",u);
    }
    @GetMapping("/auth/me") Accounts.Identity me(@AuthenticationPrincipal Accounts.Identity u){return u;}
    @GetMapping("/health") Object health(){return Map.of("version","0.1.0","status",ready?"UP":"STARTING");}
}
