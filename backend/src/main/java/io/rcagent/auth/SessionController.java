package io.rcagent.auth;

import io.swagger.v3.oas.annotations.Parameter;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api/session")
public class SessionController {
    public record SessionView(String username, List<String> roles) {}
    public record CsrfView(String headerName, String token) {}
    @GetMapping public SessionView session(Principal principal) {
        var roles = principal instanceof Authentication authentication
                ? authentication.getAuthorities().stream()
                        .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                        .sorted().toList()
                : List.<String>of();
        return new SessionView(principal.getName(), roles);
    }
    @GetMapping("/csrf") public CsrfView csrf(@Parameter(hidden = true) CsrfToken token) { return new CsrfView(token.getHeaderName(), token.getToken()); }
}
