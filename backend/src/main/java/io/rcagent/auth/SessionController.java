package io.rcagent.auth;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;

@RestController
@RequestMapping("/api/session")
public class SessionController {
    public record SessionView(String username) {}
    public record CsrfView(String headerName, String token) {}
    @GetMapping public SessionView session(Principal principal) { return new SessionView(principal.getName()); }
    @GetMapping("/csrf") public CsrfView csrf(CsrfToken token) { return new CsrfView(token.getHeaderName(), token.getToken()); }
}
