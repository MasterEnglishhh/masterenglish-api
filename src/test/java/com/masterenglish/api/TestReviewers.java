package com.masterenglish.api;

import com.masterenglish.api.common.security.RoleCode;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.RoleRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Người duyệt thứ hai: tác giả không được tự duyệt nội dung của mình. */
public final class TestReviewers {

    private TestReviewers() {}

    public static UUID insert(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, first_name, last_name, status,"
                        + " email_verified_at) VALUES (?, ?, 'x', 'Content', 'Reviewer', 'ACTIVE',"
                        + " NOW())",
                id,
                "reviewer-" + id + "@example.com");
        jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES (?,2)", id);
        return id;
    }

    public static UserPrincipal principal(UserRepository users, RoleRepository roles) {
        User reviewer =
                new User("reviewer-" + UUID.randomUUID() + "@example.com", "x", "Re", "Viewer");
        reviewer.addRole(roles.findByCode(RoleCode.CONTENT_ADMIN).orElseThrow());
        reviewer.markEmailVerified(Instant.now());
        return UserPrincipal.create(users.saveAndFlush(reviewer));
    }
}
