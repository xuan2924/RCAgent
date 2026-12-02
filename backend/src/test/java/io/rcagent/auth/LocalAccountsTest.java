package io.rcagent.auth;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class LocalAccountsTest {
    static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(4);

    static AuthProperties.Account account(String name, String password, String role) {
        return new AuthProperties.Account(name, ENCODER.encode(password), role);
    }

    @Test void fourAccountsAuthenticateWithTheirOwnSingleRole() {
        var properties = new AuthProperties("local", List.of(
                account("viewer1", "pw-v", "VIEWER"), account("operator1", "pw-o", "OPERATOR"),
                account("approver1", "pw-a", "APPROVER"), account("admin1", "pw-d", "ADMIN")));
        var users = new LocalAccountBackend(properties).userDetailsService();
        for (var expected : new String[][] {{"viewer1", "VIEWER"}, {"operator1", "OPERATOR"}, {"approver1", "APPROVER"}, {"admin1", "ADMIN"}}) {
            var user = users.loadUserByUsername(expected[0]);
            assertThat(user.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_" + expected[1]);
        }
        assertThat(ENCODER.matches("pw-a", users.loadUserByUsername("approver1").getPassword())).isTrue();
    }

    @Test void unknownRoleOrDuplicateUsernameFailsFastWithoutEchoingHashes() {
        var bad = account("x", "pw", "SUPERUSER");
        assertThatThrownBy(() -> new LocalAccountBackend(new AuthProperties("local", List.of(bad))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("SUPERUSER").hasMessageNotContaining(bad.passwordHash());
        var one = account("dup", "pw", "VIEWER");
        assertThatThrownBy(() -> new LocalAccountBackend(new AuthProperties("local", List.of(one, one))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("dup");
    }

    @Test void emptyAccountListIsRejectedForLocalProvider() {
        assertThatThrownBy(() -> new LocalAccountBackend(new AuthProperties("local", List.of())))
                .isInstanceOf(IllegalStateException.class);
    }
}
